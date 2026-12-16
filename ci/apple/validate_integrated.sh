#!/usr/bin/env bash
# GPL-3.0. Run the independent audio probe before compiling the integrated app.
set -euo pipefail
source_dir="$(cd "${1:?integration checkout required}" && pwd)"
pipeline_dir="$source_dir/ci/apple"
mode="${2:-full}"
case "$mode" in
    full) default_output=/tmp/limusic-integrated-artifacts ;;
    development) default_output=/tmp/limusic-development-artifacts ;;
    *) printf 'Unknown integrated validation mode: %s\n' "$mode" >&2; exit 1 ;;
esac
# shellcheck source=ci/apple/ios-gradle-env.sh
source "$pipeline_dir/ios-gradle-env.sh"
# shellcheck source=ci/apple/integrated_xctest.sh
source "$pipeline_dir/integrated_xctest.sh"
output_dir="${LIMUSIC_NATIVE_OUTPUT:-$default_output}"
mkdir "$output_dir"
cd "$source_dir"
test "$(uname -s)" = Darwin
test "$(uname -m)" = arm64
source_sha="$(git rev-parse HEAD)"
if [ -n "${CM_COMMIT:-}" ]; then test "$source_sha" = "$CM_COMMIT"; fi
bounded=(python3 "$pipeline_dir/bounded_command.py")
workflow_deadline=$((SECONDS + 4800))

run_logged() {
    local seconds="$1" log="$2" started="$SECONDS" status=0 name remaining
    shift 2
    name="${log#"$output_dir"/}"
    remaining=$((workflow_deadline - SECONDS))
    if [ "$remaining" -le 0 ]; then
        printf 'The 80-minute script budget expired before %s.\n' "$name" | tee "$log" >&2
        return 124
    fi
    if [ "$seconds" -gt "$remaining" ]; then seconds="$remaining"; fi
    printf 'Starting %s (limit %ss)\n' "$name" "$seconds"
    "${bounded[@]}" "$seconds" "$@" 2>&1 | tee "$log" || status=$?
    printf '%s\t%s\t%s\n' "$name" "$((SECONDS - started))" "$status" >> "$output_dir/stages.tsv"
    if [ "$status" -ne 0 ]; then
        printf 'Stage %s exited %s. See %s\n' "$name" "$status" "$log" >&2
    fi
    return "$status"
}

printf 'source=%s\npipeline=%s\nworkflow_mode=%s\nupstream_base=4cba4dd3092b57c757bfaf096c81552ab80f8697\n' \
    "$source_sha" "$source_sha" "$mode" > "$output_dir/manifest.txt"
python3 "$pipeline_dir/verify_integrated.py" source "$source_dir"
run_logged 75 "$output_dir/github-admission.log" python3 "$pipeline_dir/validation.py" no-active extremofr4n/limusic-ios
run_logged 180 "$output_dir/prepare-tools.log" bash "$pipeline_dir/prepare-tools.sh"
run_logged 20 "$output_dir/xcresulttool-help.log" xcrun xcresulttool get test-results summary --help
if ! grep -Fq -- '--path' "$output_dir/xcresulttool-help.log"; then
    echo 'Selected Xcode lacks the xcresulttool summary --path interface.' >&2
    exit 1
fi
(cd iosApp && run_logged 60 "$output_dir/xcodegen.log" xcodegen generate)
# Keep Xcode's stderr in the console log and let the child shell redirect JSON stdout.
# shellcheck disable=SC2016
run_logged 45 "$output_dir/xcode-project.log" bash -c \
    'xcodebuild -project iosApp/Limusic.xcodeproj -list -json > "$1"' _ "$output_dir/xcode-project.json"
python3 - "$output_dir/xcode-project.json" <<'PY_PROJECT'
import json
import sys
with open(sys.argv[1]) as log:
    project = json.load(log)["project"]
    if "Limusic" not in project["schemes"]:
        raise SystemExit("Generated project is missing the Limusic scheme")
PY_PROJECT
run_logged 30 "$output_dir/portable-dsp.log" python3 -m unittest discover -s scripts/tests -p "test_*_dsp.py"
run_logged 60 "$output_dir/widget-foundation-compile.log" swiftc \
    iosApp/SharedWidget/WidgetSnapshot.swift iosApp/SharedWidget/WidgetReloadGate.swift \
    iosApp/WidgetTests/WidgetSnapshotChecks.swift -o "$output_dir/widget-checks"
run_logged 15 "$output_dir/widget-foundation.log" "$output_dir/widget-checks"

discover_simulators() {
    local attempt status log inventory
    for attempt in 1 2; do
        log="$output_dir/simulator-discovery-$attempt.log"
        inventory="$output_dir/simulator-discovery-$attempt.tmp"
        status=0
        # stderr belongs in the attempt log, even when simctl also writes partial JSON.
        # shellcheck disable=SC2016
        run_logged 120 "$log" bash -c 'exec xcrun simctl list devices available --json > "$1"' \
            _ "$inventory" || status=$?
        if [ "$status" -eq 0 ]; then
            mv "$inventory" "$output_dir/simulators.json"
            return
        fi

        if [ "$attempt" -eq 1 ] && [ "$((workflow_deadline - SECONDS))" -gt 5 ] &&
            { [ "$status" -eq 124 ] || grep -Eiq \
                -e 'CoreSimulatorService connection (became invalid|invalidated|was interrupted|is invalid)' \
                -e '(could not|failed to|unable to) connect to (the )?CoreSimulatorService' \
                -e 'CoreSimulatorService.*(connection refused|not responding|timed out)' "$log"; }; then
            printf 'Simulator discovery exited %s. Retrying once in 5s for CoreSimulator initialization.\n' "$status" >&2
            sleep 5
        else
            printf 'Simulator discovery failed after %s attempt(s). See %s.\n' "$attempt" "$log" >&2
            return "$status"
        fi
    done
}

discover_simulators
simulator="$(python3 "$pipeline_dir/validation.py" simulator "$output_dir/simulators.json")"
run_logged 900 "$output_dir/simulator-boot.log" xcrun simctl bootstatus "$simulator" -b
simulator_build=(xcodebuild -project iosApp/Limusic.xcodeproj -configuration Debug -jobs 2
    -destination "platform=iOS Simulator,id=$simulator"
    ARCHS=arm64 CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="")
unset TEST_RUNNER_LIMUSIC_AUDIO_TEST_HOST

probe="$output_dir/audio-preflight"
mkdir "$probe" "$output_dir/swift-features"
for suite in EqualizerTests CrossfadeTests; do
    mkdir "$output_dir/swift-features/$suite"
    printf 'not_run\n' > "$output_dir/swift-features/$suite/status.txt"
done
printf 'not_run\n' > "$probe/status.txt"
if [ "$mode" = full ]; then
    (cd iosApp && run_logged 60 "$probe/xcodegen.log" xcodegen generate --spec audio-preflight.yml)
    run_logged 150 "$probe/build.log" xcodebuild -project iosApp/LimusicAudioPreflight.xcodeproj \
        -scheme AudioPreflight -configuration Debug -destination "platform=iOS Simulator,id=$simulator" \
        -jobs 2 ARCHS=arm64 CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" \
        -derivedDataPath "$output_dir/preflight-build" build-for-testing
    preflight_run="$(test_run_file "$output_dir/preflight-build/Build/Products")"
    audio_log_start="$(date '+%Y-%m-%d %H:%M:%S')"
    preflight_status=0
    run_xctest "$probe" "$preflight_run" AudioPreflightTests AudioRenderingPreflightTests \
        60 normal || preflight_status=$?
    if [ "$preflight_status" -ne 0 ]; then
        "${bounded[@]}" 10 xcrun simctl terminate "$simulator" com.simohypers.limusic.audio-preflight \
            > "$probe/simulator-terminate.log" 2>&1 || true
        predicate='eventMessage CONTAINS[c] "HALC_ProxyIOContext" OR (process == "coreaudiod" AND (messageType == error OR messageType == fault))'
        "${bounded[@]}" 12 /usr/bin/log show --start "$audio_log_start" --style compact --predicate "$predicate" \
            > "$probe/host-coreaudio.log" 2>&1 || true
        "${bounded[@]}" 12 xcrun simctl spawn "$simulator" log show --start "$audio_log_start" --style compact --predicate "$predicate" \
            > "$probe/simulator-coreaudio.log" 2>&1 || true
        "${bounded[@]}" 12 system_profiler SPAudioDataType > "$probe/host-audio.log" 2>&1 || true
        printf 'Audio preflight %s. Full validation stopped before Kotlin compilation. See %s\n' \
            "$(cat "$probe/status.txt")" "$probe" >&2
        exit 1
    fi
fi

export LIMUSIC_GRADLE_HEAP=4g
export LIMUSIC_GRADLE_MAX_WORKERS=2
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$HOME/.gradle}"
export KONAN_DATA_DIR="${KONAN_DATA_DIR:-$HOME/.konan}"
record_cache_inventory() {
    local name="$1"
    if "${bounded[@]}" 40 python3 "$pipeline_dir/build_cache_inventory.py" "$source_dir" \
        > "$output_dir/$name.tmp" 2> "$output_dir/$name.log" &&
        mv "$output_dir/$name.tmp" "$output_dir/$name.json"; then
        return 0
    else
        printf 'Cache inventory unavailable. See %s.log\n' "$name" >&2
    fi
}
record_cache_inventory cache-before
# Stop on the first Gradle failure. Keep the existing named native suites and XML checks.
kotlin_status=0
run_logged 2700 "$output_dir/kotlin-native.log" ./gradlew \
    --no-daemon --no-configuration-cache --no-parallel --max-workers=2 \
    '-Dorg.gradle.jvmargs=-Xmx4g -XX:+UseParallelGC -Dfile.encoding=UTF-8' \
    -PiosTestDeviceId="$simulator" \
    :composeApp:compileKotlinIosArm64 :composeApp:compileKotlinIosSimulatorArm64 \
    :common:iosSimulatorArm64Test \
    :domain:iosSimulatorArm64Test \
    :lastfm:iosSimulatorArm64Test \
    :lyricsService:iosSimulatorArm64Test --tests '*JapaneseRomanizationTest*' --tests '*JapaneseNativeReadingTest*' \
    :data:iosSimulatorArm64Test --tests '*IosOffline*Test*' --tests '*IosRestoreInventoryTest*' \
    :composeApp:iosSimulatorArm64Test --tests '*AudioRoutePickerTest*' --tests '*LyricsTranslationTest*' --tests '*SpreadOverTest*' --tests '*ArtworkPersistenceTest*' || kotlin_status=$?
record_cache_inventory cache-after-kotlin
if [ "$kotlin_status" -ne 0 ]; then
    python3 "$pipeline_dir/verify_integrated.py" results "$source_dir" "$output_dir" || true
    exit "$kotlin_status"
fi
python3 "$pipeline_dir/verify_integrated.py" results "$source_dir" "$output_dir"
python3 "$pipeline_dir/validation.py" kotlin core/domain/build/test-results/iosSimulatorArm64Test > "$output_dir/domain-summary.json"
python3 - "$output_dir/domain-summary.json" <<'PY_DOMAIN'
import json
import sys
with open(sys.argv[1]) as summary:
    if json.load(summary)["skipped"]:
        raise SystemExit("Skipped domain tests cannot pass")
PY_DOMAIN

build_device() {
    run_logged 2400 "$output_dir/xcode-device.log" xcodebuild -project iosApp/Limusic.xcodeproj \
        -scheme Limusic -configuration Debug -jobs 2 -sdk iphoneos -destination 'generic/platform=iOS' \
        -derivedDataPath "$output_dir/device-build" \
        ARCHS=arm64 CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" DEVELOPMENT_TEAM="" build
    record_cache_inventory cache-after-device
    app="$output_dir/device-build/Build/Products/Debug-iphoneos/Limusic.app"
    python3 "$pipeline_dir/verify_integrated.py" device "$app"
}
if [ "$mode" = development ]; then
    build_device
fi

run_logged 2400 "$output_dir/xcode-test-build.log" "${simulator_build[@]}" -scheme Limusic \
    -derivedDataPath "$output_dir/simulator-build" build-for-testing
sim_app="$output_dir/simulator-build/Build/Products/Debug-iphonesimulator/Limusic.app"
python3 "$pipeline_dir/verify_integrated.py" app "$sim_app"
integrated_run="$(test_run_file "$output_dir/simulator-build/Build/Products")"
python3 "$pipeline_dir/swift_feature_results.py" plan "$mode" "$output_dir/swift-test-plan.txt"
test -s "$output_dir/swift-test-plan.txt"
while read -r bundle suite; do
    host=normal
    case "$suite" in
        EqualizerDSPTests|EqualizerTests|CrossfadeTests) host=isolated ;;
    esac
    run_xctest "$output_dir/swift-features/$suite" "$integrated_run" "$bundle" "$suite" 90 "$host"
done < "$output_dir/swift-test-plan.txt"

if [ "$mode" = full ]; then
    build_device
fi
ipa_name=Limusic-integrated-unsigned.ipa
if [ "$mode" = development ]; then
    ipa_name="Limusic-development-UNVERIFIED-${source_sha:0:12}.ipa"
fi
package="$output_dir/package"
publish="$package/publish"
mkdir -p "$package/Payload" "$publish"
run_logged 60 "$output_dir/package-copy.log" ditto "$app" "$package/Payload/Limusic.app"
python3 "$pipeline_dir/verify_integrated.py" device "$package/Payload/Limusic.app"
(cd "$package" && run_logged 120 "$output_dir/package-zip.log" zip -qry "$ipa_name" Payload)
run_logged 60 "$output_dir/package-integrity.log" unzip -tq "$package/$ipa_name"
(cd "$package" && shasum -a 256 "$ipa_name" > ipa-sha256.txt)
mv "$package/ipa-sha256.txt" "$package/$ipa_name" "$publish/"
if [ "$mode" = development ]; then
    {
        printf 'status=UNVERIFIED\nsource=%s\nartifact=%s\n' "$source_sha" "$ipa_name"
        printf 'simulator_audio_preflight=%s\n' "$(cat "$probe/status.txt")"
        printf 'equalizer_rendering=not_run\ncrossfade_rendering=not_run\n'
        printf 'non_rendering_native_tests=passed\nportable_dsp=passed\nphysical_iphone_acceptance=required\nphase_2_device_acceptance=unverified\n'
    } > "$publish/UNVERIFIED.txt"
else
    printf 'Native integrated tests and packaging passed for %s\n' "$source_sha" > "$publish/SUCCESS.txt"
fi
mv "$publish" "$output_dir/ipa"
