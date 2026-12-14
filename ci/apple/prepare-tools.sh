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
# Codemagic documents /usr/local/share/android-sdk; GitHub normally exports ANDROID_HOME.
sdk_root="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/share/android-sdk}}"
if [ ! -d "$sdk_root" ]; then
    echo 'Android SDK missing; set ANDROID_HOME to the installed SDK root.' >&2
    exit 1
fi
sdk_manager="$sdk_root/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "$sdk_manager" ]; then sdk_manager="$(command -v sdkmanager || true)"; fi
if [ ! -x "$sdk_manager" ]; then
    echo 'sdkmanager missing; install Android command-line tools or correct ANDROID_HOME.' >&2
    exit 1
fi
export ANDROID_HOME="$sdk_root"
export ANDROID_SDK_ROOT="$sdk_root"
# Persist only SDK paths, never the token, to the provider's next-step environment.
provider_env="${CM_ENV:-${GITHUB_ENV:-}}"
if [ -n "$provider_env" ]; then
    printf 'ANDROID_HOME=%s\nANDROID_SDK_ROOT=%s\n' "$sdk_root" "$sdk_root" >> "$provider_env"
fi
if [ ! -d "$sdk_root/platforms/android-37" ] || [ ! -d "$sdk_root/build-tools/37.0.0" ]; then
    # Finite input avoids `yes | sdkmanager` SIGPIPE failures under pipefail.
    python3 - "$sdk_manager" "$sdk_root" <<'PY'
import subprocess
import sys
subprocess.run([sys.argv[1], '--sdk_root=' + sys.argv[2], '--licenses'],
               input='y\n' * 100, text=True, check=True, timeout=120)
PY
    "$sdk_manager" --sdk_root="$sdk_root" "platforms;android-37" "build-tools;37.0.0" </dev/null
fi
test -d "$sdk_root/platforms/android-37"
test -d "$sdk_root/build-tools/37.0.0"
printf 'Native tools ready; Android SDK: %s\n' "$sdk_root"
