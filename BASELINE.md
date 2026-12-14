# iOS build baseline

This work is limited to restoring and verifying the existing application build. None of the six planned features is implemented, and no PR is merged.

## Toolchain correction

Removed gradle/gradle-daemon-jvm.properties, which pinned a Microsoft-only daemon JDK and hard-coded Foojay download URLs. The installed Debian OpenJDK 21 in Cloud and Temurin 21 already selected by the existing GitHub Actions workflows are supported Java 21 JDKs. Gradle now uses JAVA_HOME / the launcher JVM for its daemon; module jvmToolchain(21) declarations remain unchanged. No application code, dependency versions, compiler options, signing behavior or deployment target changed.

An intermediate attempt retaining only toolchainVersion=21 still failed daemon selection locally. Removing the generated criteria file let Gradle start the Java 21 daemon and begin project configuration without attempting the Microsoft download. This does not by itself prove a successful build or test run.

## Reproduction

Use JDK 21 (set JAVA_HOME to its installation) and the repository Gradle wrapper. CI already selects Temurin 21. Android SDK platform 37 and the dependencies configured by Gradle are also required. Apple compilation/linking requires macOS and Xcode; generate the shell with XcodeGen as in iosApp/project.yml.

Use the existing manual ios-foundation.yml and ios-ipa.yml workflows against fix/ios-baseline. The latter is run in Debug for the initial unsigned device artifact. Preserve the existing Release memory/lean-link settings. An unsigned IPA must be signed before installation; build success alone does not establish physical-device playback correctness.

## Evidence

At source commit b26998903302cf7b0132d089a53ae6b9f4ec230c:

- GitHub workflow registration verified: iOS foundation and iOS IPA are active. Android release and PR gate are also active; the scheduled Needs info workflow is disabled_fork (unrelated to builds).
- Local Gradle help/configuration PASSED on Debian OpenJDK 21.0.13: BUILD SUCCESSFUL, one task executed. This is a configuration check, not an application test. Set ANDROID_USER_HOME=/workspace/.android to avoid the Cloud home directory's read-only generated Android configuration path; keep this environment override out of tracked application code.
- Existing foundation workflow dispatched: https://github.com/extremofr4n/limusic-ios/actions/runs/49335210570
- Existing Debug IPA workflow dispatched: https://github.com/extremofr4n/limusic-ios/actions/runs/49335219346
- Both runs initially queued with no runner assigned. Final build/artifact outcomes remain pending.
- Initial superseded runs at 188f81b were cancelled by existing per-branch concurrency after dispatching the corrected commit; these are not compilation failures.

Historical successes in README.md / IOS-PORT.md do not establish this fork's baseline.

Independent Claude Code review is pending. Reverting the toolchain correction restores the old criteria file and its Microsoft download requirement.
