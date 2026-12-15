#!/usr/bin/env bash
# GPL-3.0. One reviewed source checkout, one native test invocation per target, one unsigned IPA.
set -euo pipefail
source_dir="$(cd "${1:?integration checkout required}" && pwd)"
pipeline_dir="$source_dir/ci/apple"
mode="${2:-full}"
case "$mode" in
    full)
        default_output=/tmp/limusic-integrated-artifacts
        ;;
    device-validation-unverified)
        default_output=/tmp/limusic-device-validation-artifacts
        blocker_reference="${LIMUSIC_HOST_AUDIO_BLOCKER:-}"
        if [[ ! "$blocker_reference" =~ ^[[:alnum:]][[:alnum:].:/_#-]{3,159}$ ]]; then
            echo 'Supply the Codemagic build ID or support ticket confirming the host audio blocker.' >&2
            exit 1
        fi
        ;;
    *)
        echo "Unknown integrated validation mode: $mode" >&2
        exit 1
        ;;
esac
source "$pipeline_dir/ios-gradle-env.sh"
output_dir="${LIMUSIC_NATIVE_OUTPUT:-$default_output}"
# A previous attempt's xcresults or IPA cannot count as evidence for this run.
mkdir "$output_dir"
cd "$source_dir"
test "$(uname -s)" = Darwin
test "$(uname -m)" = arm64
source_sha="$(git rev-parse HEAD)"
if [ -n "${CM_COMMIT:-}" ]; then test "$source_sha" = "$CM_COMMIT"; fi
python3 "$pipeline_dir/verify_integrated.py" source "$source_dir"
{
    printf 'source=%s\npipeline=%s\nrollback=e8e0c5b69aae05dac7108ff80928c286ee2122b6\n' "$source_sha" "$source_sha"
    printf 'workflow_mode=%s\n' "$mode"
    uname -m
    xcodebuild -version
    xcodegen --version
    java -version
} > "$output_dir/manifest.txt" 2>&1
export LIMUSIC_GRADLE_HEAP=4g
xcrun simctl list devices available --json > "$output_dir/simulators.json"
simulator="$(python3 "$pipeline_dir/validation.py" simulator "$output_dir/simulators.json")"
xcrun simctl bootstatus "$simulator" -b
python3 "$pipeline_dir/validation.py" no-active extremofr4n/limusic-ios
# Gradle keeps the shared graph in this checkout; dependency tasks are not rerun between suites.
kotlin_status=0
./gradlew --no-daemon --no-configuration-cache --no-parallel --max-workers=2 --continue \
    '-Dorg.gradle.jvmargs=-Xmx4g -XX:+UseParallelGC -Dfile.encoding=UTF-8' \
    -PiosTestDeviceId="$simulator" \
    :common:iosSimulatorArm64Test \
    :domain:iosSimulatorArm64Test \
    :lyricsService:iosSimulatorArm64Test --tests '*JapaneseRomanizationTest*' --tests '*JapaneseNativeReadingTest*' \
    :data:iosSimulatorArm64Test --tests '*IosOffline*Test*' --tests '*IosRestoreInventoryTest*' \
    :composeApp:iosSimulatorArm64Test --tests '*AudioRoutePickerTest*' \
    2>&1 | tee "$output_dir/kotlin-native.log" || kotlin_status=$?
python3 "$pipeline_dir/verify_integrated.py" results "$source_dir" "$output_dir"
test "$kotlin_status" -eq 0
python3 "$pipeline_dir/validation.py" kotlin core/domain/build/test-results/iosSimulatorArm64Test > "$output_dir/domain-summary.json"
python3 - "$output_dir/domain-summary.json" <<'PY_DOMAIN'
import json,sys
if json.load(open(sys.argv[1]))['skipped']: raise SystemExit('Skipped domain tests cannot pass')
PY_DOMAIN
# Foundation fixtures exercise snapshot privacy, expiry, mailbox and reload throttling.
swiftc iosApp/SharedWidget/WidgetSnapshot.swift iosApp/SharedWidget/WidgetReloadGate.swift \
    iosApp/WidgetTests/WidgetSnapshotChecks.swift -o "$output_dir/widget-checks"
"$output_dir/widget-checks" 2>&1 | tee "$output_dir/widget-foundation.log"
(cd iosApp && xcodegen generate)
# Compile app and both native test bundles once. Runtime suites reuse these products.
xcodebuild -project iosApp/Limusic.xcodeproj -scheme Limusic -configuration Debug \
    -destination "platform=iOS Simulator,id=$simulator" -derivedDataPath "$output_dir/simulator-build" \
    CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" build-for-testing \
    2>&1 | tee "$output_dir/xcode-test-build.log"
sim_app="$output_dir/simulator-build/Build/Products/Debug-iphonesimulator/Limusic.app"
python3 "$pipeline_dir/verify_integrated.py" widget-plist "$sim_app/PlugIns/LimusicWidget.appex/Info.plist"
python3 "$pipeline_dir/swift_feature_results.py" plan "$output_dir/swift-test-plan.txt"
test -s "$output_dir/swift-test-plan.txt"
swift_status=0
audio_preflight_passed=false
host_audio_blocker=false
bounded=(python3 "$pipeline_dir/bounded_command.py")
xctest=(xcodebuild -project iosApp/Limusic.xcodeproj -scheme Limusic -configuration Debug
    -destination "platform=iOS Simulator,id=$simulator" -derivedDataPath "$output_dir/simulator-build"
    -parallel-testing-enabled NO -maximum-concurrent-test-simulator-destinations 1
    CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="")
unset TEST_RUNNER_LIMUSIC_AUDIO_TEST_HOST
while read -r bundle suite; do
    results="$output_dir/swift-features/$suite"
    mkdir -p "$results"
    launch=(env)
    case "$suite" in
        EqualizerTests|CrossfadeTests)
            if [ "$audio_preflight_passed" != true ]; then
                printf 'not_run: audio rendering preflight failed or did not complete\n' | tee "$results/status.txt"
                if [ "$host_audio_blocker" != true ]; then swift_status=1; fi
                continue
            fi
            launch=(env TEST_RUNNER_LIMUSIC_AUDIO_TEST_HOST=1 "${bounded[@]}" 75)
            ;;
        AudioRenderingPreflightTests|EqualizerDSPTests)
            launch=(env TEST_RUNNER_LIMUSIC_AUDIO_TEST_HOST=1 "${bounded[@]}" 60)
            ;;
    esac
    if [ "$suite" = AudioRenderingPreflightTests ]; then
        audio_log_start="$(date '+%Y-%m-%d %H:%M:%S')"
        {
            sw_vers
            pgrep -x coreaudiod || true
            if launchctl print "gui/$(id -u)" >/dev/null 2>&1; then
                echo "GUI launchd domain available"
            else
                echo "GUI launchd domain unavailable"
            fi
            "${bounded[@]}" 12 system_profiler SPAudioDataType || true
        } > "$results/host-audio.log" 2>&1
    fi
    suite_status=0
    "${launch[@]}" "${xctest[@]}" -only-testing:"$bundle/$suite" \
        -resultBundlePath "$results/Results.xcresult" test-without-building \
        2>&1 | tee "$results/test.log" || suite_status=$?
    test_exit="$suite_status"
    if [ "$suite_status" -eq 124 ]; then
        "${bounded[@]}" 10 xcrun simctl terminate "$simulator" com.simohypers.limusic \
            >> "$results/test.log" 2>&1 || true
    fi
    if ! "${bounded[@]}" 15 xcrun xcresulttool get test-results summary --path "$results/Results.xcresult" \
        > "$results/summary.json" || \
        ! python3 "$pipeline_dir/swift_feature_results.py" check "$suite" "$results/summary.json"; then
        if [ "$suite_status" -eq 0 ]; then suite_status=1; fi
    fi
    if [ "$suite_status" -eq 0 ]; then
        echo passed > "$results/status.txt"
    else
        printf 'failed (exit %s)\n' "$suite_status" > "$results/status.txt"
    fi
    if [ "$suite" = AudioRenderingPreflightTests ]; then
        if [ "$suite_status" -eq 0 ]; then audio_preflight_passed=true; fi
        predicate='eventMessage CONTAINS[c] "HALC_ProxyIOContext" OR (process == "coreaudiod" AND (messageType == error OR messageType == fault))'
        "${bounded[@]}" 12 /usr/bin/log show --start "$audio_log_start" --style compact --predicate "$predicate" \
            > "$results/host-coreaudio.log" 2>&1 || true
        "${bounded[@]}" 12 xcrun simctl spawn "$simulator" log show --start "$audio_log_start" --style compact --predicate "$predicate" \
            > "$results/simulator-coreaudio.log" 2>&1 || true
        if [ "$mode" = device-validation-unverified ] && [ "$suite_status" -ne 0 ] &&
            blocker_stage="$(python3 "$pipeline_dir/swift_feature_results.py" confirm-host-blocker "$results" "$test_exit")"; then
            printf 'stage=%s\nxctest_exit=%s\n' "$blocker_stage" "$test_exit" > "$results/confirmed-host-blocker.txt"
            preflight_status=failed_confirmed_host_blocker
            if [ "$test_exit" -eq 124 ]; then preflight_status=timed_out_confirmed_host_blocker; fi
            host_audio_blocker=true
            continue
        fi
    fi
    if [ "$suite_status" -ne 0 ]; then swift_status=1; fi
done < "$output_dir/swift-test-plan.txt"
test "$swift_status" -eq 0
ipa_name=Limusic-integrated-unsigned.ipa
if [ "$mode" = device-validation-unverified ]; then
    if [ "$host_audio_blocker" != true ]; then
        echo 'The unverified workflow requires a confirmed host playback blocker. Use full validation if the preflight passed.' >&2
        exit 1
    fi
    ipa_name="Limusic-device-validation-UNVERIFIED-${source_sha:0:12}.ipa"
fi
# Both workflows require the same arm64 app and widget build and package checks.
xcodebuild -project iosApp/Limusic.xcodeproj -scheme Limusic -configuration Debug \
    -sdk iphoneos -destination 'generic/platform=iOS' -derivedDataPath "$output_dir/device-build" \
    CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" DEVELOPMENT_TEAM="" build \
    2>&1 | tee "$output_dir/xcode-device.log"
app="$output_dir/device-build/Build/Products/Debug-iphoneos/Limusic.app"
test -x "$app/Limusic"
extension="$app/PlugIns/LimusicWidget.appex"
test -x "$extension/LimusicWidget"
python3 "$pipeline_dir/verify_integrated.py" widget-plist "$extension/Info.plist"
for product in "$app" "$extension"; do
    test "$(plutil -extract MinimumOSVersion raw -o - "$product/Info.plist")" = 16.0
done
lipo -verify_arch arm64 "$app/Limusic"
lipo -verify_arch arm64 "$extension/LimusicWidget"
mkdir -p "$output_dir/package/Payload"
ditto "$app" "$output_dir/package/Payload/Limusic.app"
(cd "$output_dir/package" && zip -qry "../$ipa_name" Payload)
unzip -tq "$output_dir/$ipa_name"
(cd "$output_dir" && shasum -a 256 "$ipa_name" > ipa-sha256.txt)
if [ "$mode" = device-validation-unverified ]; then
    {
        printf 'status=UNVERIFIED\nsource=%s\nartifact=%s\n' "$source_sha" "$ipa_name"
        printf 'host_blocker_reference=%s\n' "$blocker_reference"
        printf 'audio_rendering_preflight=%s\nequalizer_rendering=not_run\ncrossfade_rendering=not_run\n' "$preflight_status"
        printf 'remaining_native_gates=passed\nphysical_device_validation=pending\n'
    } > "$output_dir/UNVERIFIED.txt"
else
    printf 'Native integrated tests and packaging passed for %s\n' "$source_sha" > "$output_dir/SUCCESS.txt"
fi
