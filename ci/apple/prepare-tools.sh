#!/usr/bin/env bash
# GPL-3.0. Noninteractive native CI tool preparation; never print the environment/secrets.
set -euo pipefail
test "$(uname -s)" = Darwin
expected_arch="${1:-arm64}"
case "$expected_arch" in arm64|x86_64) ;; *) exit 2 ;; esac
test "$(uname -m)" = "$expected_arch"
java -version
if ! java -version 2>&1 | grep -Eq 'version "21([.]|")'; then
    echo 'JDK 21 required; select java: 21 in the CI environment.' >&2
    exit 1
fi
xcodebuild -version
for tool in swiftc simctl xcresulttool lipo; do
    xcrun --find "$tool"
done
for sdk in iphoneos iphonesimulator; do
    xcrun --sdk "$sdk" --show-sdk-path
done
for tool in python3 zip unzip shasum ditto; do
    if ! command -v "$tool"; then
        printf 'Missing required macOS build tool: %s\n' "$tool" >&2
        exit 1
    fi
done
export HOMEBREW_NO_AUTO_UPDATE=1
if ! command -v xcodegen >/dev/null 2>&1; then brew install xcodegen; fi
xcodegen --version
# Apple tasks use Apple's SDK. Do not install an Android platform/build-tools here.
printf 'Native tools ready; iOS-only validation requests no Android SDK packages.\n'
