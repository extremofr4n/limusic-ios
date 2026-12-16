#!/usr/bin/env bash
# GPL-3.0. Intel development validation. The app itself only links for an ARM64 iPhone.
set -euo pipefail
pipeline_dir="$(cd "$(dirname "$0")" && pwd)"
cd "$pipeline_dir/../.."
output_dir="${LIMUSIC_NATIVE_OUTPUT:?}"
mkdir "$output_dir"
# shellcheck source=ci/apple/ios-gradle-env.sh
source "$pipeline_dir/ios-gradle-env.sh"
# shellcheck source=ci/apple/integrated_xctest.sh
source "$pipeline_dir/integrated_xctest.sh"
bounded=(python3 "$pipeline_dir/bounded_command.py")
deadline=$((SECONDS + 6900))

run_logged() {
    local limit="$1" log="$2" remaining status=0
    shift 2
    remaining=$((deadline - SECONDS))
    if [ "$remaining" -le 0 ]; then
        printf 'Intel validation deadline expired before %s\n' "$log" | tee "$log" >&2
        return 124
    fi
    if [ "$limit" -gt "$remaining" ]; then limit="$remaining"; fi
    "${bounded[@]}" "$limit" "$@" 2>&1 | tee "$log" || status=$?
    printf '%s\t%s\n' "${log#"$output_dir"/}" "$status" >> "$output_dir/stages.tsv"
    return "$status"
}

source_sha="$(git rev-parse HEAD)"
status_file="$output_dir/validation-status.txt"
{
    printf 'status=UNVERIFIED\nsource=%s\nreviewed_source=%s\n' "$source_sha" "${LIMUSIC_REVIEWED_SOURCE:?}"
    printf 'iphone_arch=arm64\nsimulator_arch=x86_64\nmin_ios=16.0\n'
    printf 'integrated_app_xctest=not_run_missing_x86_64_dependencies\n'
    printf 'integrated_kotlin_data_tests=not_run_missing_x86_64_dependencies\n'
    printf 'equalizer_rendering=not_run\ncrossfade_rendering=not_run\nphysical_iphone_acceptance=required\n'
} > "$status_file"
run_logged 75 "$output_dir/github-admission.log" python3 "$pipeline_dir/validation.py" no-active \
    "${GITHUB_REPOSITORY:?}" --current-id "${GITHUB_RUN_ID:?}"
run_logged 360 "$output_dir/tools.log" bash "$pipeline_dir/prepare-tools.sh" x86_64
# Keep the hard process-group deadline. The suite also emits a stack snapshot at 30s.
run_logged 180 "$output_dir/portable-dsp.log" python3 -u "$pipeline_dir/portable_dsp.py"
run_logged 90 "$output_dir/widget-foundation-compile.log" swiftc \
    iosApp/SharedWidget/WidgetSnapshot.swift iosApp/SharedWidget/WidgetReloadGate.swift \
    iosApp/WidgetTests/WidgetSnapshotChecks.swift -o "$output_dir/widget-checks"
run_logged 30 "$output_dir/widget-foundation.log" "$output_dir/widget-checks"
printf 'portable_dsp=passed\nwidget_foundation=passed\n' >> "$status_file"
python3 "$pipeline_dir/verify_integrated.py" source .

export LIMUSIC_GRADLE_HEAP=6g LIMUSIC_GRADLE_MAX_WORKERS=2
(cd iosApp && run_logged 90 "$output_dir/xcodegen.log" xcodegen generate)
run_logged 3600 "$output_dir/device-build.log" xcodebuild -project iosApp/Limusic.xcodeproj \
    -scheme Limusic -configuration Debug -jobs 2 -sdk iphoneos -destination 'generic/platform=iOS' \
    -derivedDataPath "$output_dir/device-build" ARCHS=arm64 CODE_SIGNING_ALLOWED=NO \
    CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" DEVELOPMENT_TEAM="" build
app="$output_dir/device-build/Build/Products/Debug-iphoneos/Limusic.app"
python3 "$pipeline_dir/verify_integrated.py" device "$app"

package="$output_dir/package"
mkdir -p "$package/Payload" "$package/publish"
ipa="Limusic-iOS-v0.3.1-Intel-UNVERIFIED-${source_sha:0:12}.ipa"
run_logged 90 "$output_dir/package-copy.log" ditto "$app" "$package/Payload/Limusic.app"
python3 "$pipeline_dir/verify_integrated.py" device "$package/Payload/Limusic.app"
(cd "$package" && run_logged 120 "$output_dir/package-zip.log" zip -qry "publish/$ipa" Payload)
run_logged 90 "$output_dir/package-integrity.log" unzip -tq "$package/publish/$ipa"
(cd "$package/publish" && shasum -a 256 "$ipa" > ipa-sha256.txt)
printf 'device_package_integrity=passed\n' >> "$status_file"
cp "$status_file" "$package/publish/UNVERIFIED.txt"
mv "$package/publish" "$output_dir/ipa"
# An independently verified device IPA can be inspected even if Intel test execution fails.
# Recording the test status in the package never changes the failing workflow exit code.
trap 'cp "$status_file" "$output_dir/ipa/UNVERIFIED.txt"' EXIT

# Use the same numeric SDK/runtime family. One retry allows CoreSimulator's first startup.
simulator=''
for attempt in 1 2; do
    discovery_log="$output_dir/simulator-discovery-$attempt.log"
    status=0
    # shellcheck disable=SC2016
    run_logged 120 "$discovery_log" bash -c 'exec xcrun simctl list devices available --json > "$1"' \
        _ "$output_dir/simulators.json" || status=$?
    if [ "$status" -eq 0 ]; then
        simulator="$(python3 "$pipeline_dir/validation.py" simulator "$output_dir/simulators.json" \
            --sdk-version "${LIMUSIC_IOS_SDK:-26.0}" 2> "$output_dir/runtime-selection.log")" || simulator=''
        break
    fi
    if [ "$attempt" -eq 2 ] || { [ "$status" -ne 124 ] && ! grep -Eiq 'CoreSimulatorService|CoreSimulator initialization' "$discovery_log"; }; then break; fi
    sleep 5
done

gradle=(./gradlew --no-daemon --no-configuration-cache --no-parallel --max-workers=2
    '-Dorg.gradle.jvmargs=-Xmx6g -XX:+UseParallelGC -Dfile.encoding=UTF-8')
if [ -n "$simulator" ] && run_logged 900 "$output_dir/simulator-boot.log" xcrun simctl bootstatus "$simulator" -b; then
    if ! run_logged 2400 "$output_dir/kotlin-intel.log" "${gradle[@]}" -PiosIntelSimulator=true \
        "-PiosTestDeviceId=$simulator" :common:iosX64Test :lastfm:iosX64Test; then
        python3 "$pipeline_dir/verify_integrated.py" x64-results . "$output_dir" || true
        printf 'intel_core_native_tests=failed_or_incomplete\nindependent_audio_preflight=not_run\n' >> "$status_file"
        exit 1
    fi
    if ! python3 "$pipeline_dir/verify_integrated.py" x64-results . "$output_dir"; then
        printf 'intel_core_native_tests=failed_or_incomplete\nindependent_audio_preflight=not_run\n' >> "$status_file"
        exit 1
    fi
    printf 'intel_core_native_tests=passed\n' >> "$status_file"
    probe="$output_dir/audio-preflight"
    mkdir "$probe"
    if (cd iosApp && run_logged 90 "$probe/xcodegen.log" xcodegen generate --spec audio-preflight.yml) &&
        run_logged 300 "$probe/build.log" xcodebuild -project iosApp/LimusicAudioPreflight.xcodeproj \
            -scheme AudioPreflight -configuration Debug -destination "platform=iOS Simulator,id=$simulator" \
            -jobs 2 ARCHS=x86_64 CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" \
            -derivedDataPath "$output_dir/preflight-build" build-for-testing &&
        preflight_run="$(test_run_file "$output_dir/preflight-build/Build/Products")"; then
        if ! run_xctest "$probe" "$preflight_run" AudioPreflightTests AudioRenderingPreflightTests 90 normal; then
            printf 'Independent audio probe did not pass. See %s\n' "$probe" >&2
        fi
    else
        printf 'not_run_probe_build_unavailable\n' > "$probe/status.txt"
    fi
    printf 'independent_audio_preflight=%s\n' "$(cat "$probe/status.txt")" >> "$status_file"
else
    printf 'intel_core_native_tests=not_run_simulator_unavailable\nindependent_audio_preflight=not_run_simulator_unavailable\n' >> "$status_file"
    if ! run_logged 1800 "$output_dir/kotlin-intel.log" "${gradle[@]}" -PiosIntelSimulator=true \
        :common:compileTestKotlinIosX64 :lastfm:compileTestKotlinIosX64; then
        printf 'intel_core_test_compilation=failed\n' >> "$status_file"
        exit 1
    fi
    printf 'intel_core_test_compilation=passed\n' >> "$status_file"
fi
