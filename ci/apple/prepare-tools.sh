#!/usr/bin/env bash
# GPL-3.0. Noninteractive native CI tool preparation; never print the environment/secrets.
set -euo pipefail
test "$(uname -s)" = Darwin
test "$(uname -m)" = arm64
java -version
if ! java -version 2>&1 | grep -Eq 'version "21([.]|")'; then
    echo 'JDK 21 required; select java: 21 in the CI environment.' >&2
    exit 1
fi
xcodebuild -version
xcrun --find swiftc
export HOMEBREW_NO_AUTO_UPDATE=1
if ! command -v xcodegen >/dev/null 2>&1; then brew install xcodegen; fi
xcodegen --version
# Apple tasks use Apple's SDK. Do not install an Android platform/build-tools here.
# Full configuration-only probes and limitations are documented in SDK-AVAILABILITY.md.
printf 'Native tools ready; iOS-only validation requests no Android SDK packages.\n'
