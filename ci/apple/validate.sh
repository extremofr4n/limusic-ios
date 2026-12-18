#!/usr/bin/env bash
# GPL-3.0. Shared by GitHub Actions and manual Codemagic validation.
set -euo pipefail
pipeline_dir="$(cd "$(dirname "$0")" && pwd)"
# Inherited by the Xcode app's Gradle build phase as well as direct Gradle calls.
source "$pipeline_dir/ios-gradle-env.sh"
source_dir="$(cd "${1:?source checkout required}" && pwd)"
stage="${2:-baseline}"
package_ipa="${3:-false}"
output_dir="${LIMUSIC_NATIVE_OUTPUT:-$source_dir/native-artifacts}"
mkdir -p "$output_dir"
expected="$(python3 "$pipeline_dir/validation.py" source "$stage")"
test "$(git -C "$source_dir" rev-parse HEAD)" = "$expected"
case "$package_ipa" in true|false) ;; *) exit 2 ;; esac
test "$(uname -s)" = Darwin
test "$(uname -m)" = arm64 # All configured Kotlin simulator targets are ARM64.
command -v xcodegen
{
    printf 'source=%s\nstage=%s\npipeline=%s\n' "$expected" "$stage" "$(git -C "$pipeline_dir" rev-parse HEAD)"
    uname -m
    xcodebuild -version
    xcodebuild -showsdks
    java -version
    xcodegen --version
    printf 'Android SDK downloads disabled for this iOS-only run; no Android packages requested.\n'
} > "$output_dir/toolchain.txt" 2>&1
export LIMUSIC_GRADLE_HEAP=4g
cd "$source_dir"
python3 "$pipeline_dir/native_stages.py" prepare "$stage" "$source_dir"
xcrun simctl list devices available --json > "$output_dir/simulators.json"
simulator="$(python3 "$pipeline_dir/validation.py" simulator "$output_dir/simulators.json")"
# bootstatus boots an unbooted device and also accepts an already booted one.
xcrun simctl bootstatus "$simulator" -b
./gradlew --no-daemon --no-configuration-cache --max-workers=2 \
    '-Dorg.gradle.jvmargs=-Xmx4g -XX:+UseParallelGC -Dfile.encoding=UTF-8' \
    :composeApp:compileKotlinIosArm64 :composeApp:compileKotlinIosSimulatorArm64 \
    :common:iosSimulatorArm64Test 2>&1 | tee "$output_dir/kotlin-native.log"
python3 "$pipeline_dir/native_stages.py" common "$stage" "$source_dir" \
    > "$output_dir/kotlin-test-summary.json"
cp -R core/common/build/test-results/iosSimulatorArm64Test "$output_dir/kotlin-test-results"
python3 "$pipeline_dir/native_stages.py" feature "$stage" "$source_dir" "$output_dir" "$simulator"
mkdir -p iosApp/NativeValidationTests
cp "$pipeline_dir/NativeIntegrationTests.swift" iosApp/NativeValidationTests/
cp "$pipeline_dir/test-overlay.yml" iosApp/native-validation.yml
minimum_swift_tests="$(python3 "$pipeline_dir/native_stages.py" minimum-swift "$stage")"
if [ "$stage" = widgets ]; then
    # Include the branch's real UIKit fixture in addition to the baseline hosted tests.
    printf '        - LimusicWidgetTests\n' >> iosApp/native-validation.yml
    swiftc iosApp/SharedWidget/WidgetSnapshot.swift iosApp/SharedWidget/WidgetReloadGate.swift \
        iosApp/WidgetTests/WidgetSnapshotChecks.swift -o "$output_dir/widget-checks"
    "$output_dir/widget-checks" 2>&1 | tee "$output_dir/widget-foundation.log"
fi
(cd iosApp && xcodegen generate --spec native-validation.yml)
xcodebuild -project iosApp/Limusic.xcodeproj -scheme Limusic -configuration Debug \
    -destination "platform=iOS Simulator,id=$simulator" \
    -derivedDataPath "$output_dir/simulator-build" -resultBundlePath "$output_dir/NativeTests.xcresult" \
    CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" test \
    2>&1 | tee "$output_dir/xcode-test.log"
xcrun xcresulttool get test-results summary --path "$output_dir/NativeTests.xcresult" \
    > "$output_dir/swift-test-summary.json"
python3 "$pipeline_dir/validation.py" swift "$output_dir/swift-test-summary.json" --minimum-passed "$minimum_swift_tests"
python3 - "$output_dir/swift-test-summary.json" <<'PY_CHECK'
import json, sys
if json.load(open(sys.argv[1])).get("skippedTests", 0):
    raise SystemExit("Skipped Swift tests are not accepted")
PY_CHECK
if [ "$package_ipa" = true ]; then
    xcodebuild -project iosApp/Limusic.xcodeproj -scheme Limusic -configuration Debug \
        -sdk iphoneos -destination 'generic/platform=iOS' \
        -derivedDataPath "$output_dir/device-build" \
        CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" DEVELOPMENT_TEAM="" build \
        2>&1 | tee "$output_dir/xcode-device.log"
    app="$output_dir/device-build/Build/Products/Debug-iphoneos/Limusic.app"
    test -x "$app/Limusic"
    if [ "$stage" = widgets ]; then
        extension="$app/PlugIns/LimusicWidget.appex"
        test -x "$extension/LimusicWidget"
        test "$(plutil -extract NSExtension.NSExtensionPointIdentifier raw -o - "$extension/Info.plist")" \
            = com.apple.widgetkit-extension
    fi
    mkdir -p "$output_dir/package/Payload"
    ditto "$app" "$output_dir/package/Payload/Limusic.app"
    (cd "$output_dir/package" && zip -qry ../Limusic-unsigned.ipa Payload)
    shasum -a 256 "$output_dir/Limusic-unsigned.ipa" > "$output_dir/ipa-sha256.txt"
fi
printf 'Validated source %s; stage=%s; packaged=%s\n' "$expected" "$stage" "$package_ipa" \
    > "$output_dir/SUCCESS.txt"
