#!/usr/bin/env bash
# GPL-3.0. One reviewed source checkout, one native test invocation per target, one unsigned IPA.
set -euo pipefail
source_dir="$(cd "${1:?integration checkout required}" && pwd)"
pipeline_dir="$source_dir/ci/apple"
source "$pipeline_dir/ios-gradle-env.sh"
output_dir="${LIMUSIC_NATIVE_OUTPUT:-/tmp/limusic-integrated-artifacts}"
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
while read -r bundle suite; do
    results="$output_dir/swift-features/$suite"
    mkdir -p "$results"
    xcodebuild -project iosApp/Limusic.xcodeproj -scheme Limusic -configuration Debug \
        -destination "platform=iOS Simulator,id=$simulator" -derivedDataPath "$output_dir/simulator-build" \
        -only-testing:"$bundle/$suite" -resultBundlePath "$results/Results.xcresult" \
        -parallel-testing-enabled NO -maximum-concurrent-test-simulator-destinations 1 \
        CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" test-without-building \
        2>&1 | tee "$results/test.log" || swift_status=1
    if xcrun xcresulttool get test-results summary --path "$results/Results.xcresult" > "$results/summary.json"; then
        python3 "$pipeline_dir/swift_feature_results.py" check "$suite" "$results/summary.json" || swift_status=1
    else
        swift_status=1
    fi
done < "$output_dir/swift-test-plan.txt"
test "$swift_status" -eq 0
# Device app and extension link once, only after every test/feasibility fixture passes.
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
(cd "$output_dir/package" && zip -qry ../Limusic-integrated-unsigned.ipa Payload)
unzip -tq "$output_dir/Limusic-integrated-unsigned.ipa"
shasum -a 256 "$output_dir/Limusic-integrated-unsigned.ipa" > "$output_dir/ipa-sha256.txt"
printf 'Native integrated tests and packaging passed for %s\n' "$source_sha" > "$output_dir/SUCCESS.txt"
