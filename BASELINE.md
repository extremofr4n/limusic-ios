# iOS build baseline

This work is limited to restoring and verifying the existing application build. None of the six planned features is implemented, and no PR is merged.

## Toolchain correction

Removed gradle/gradle-daemon-jvm.properties, which pinned a Microsoft-only daemon JDK and hard-coded Foojay download URLs. The checksum-verified Temurin 21 in Cloud and Temurin 21 already selected by the existing GitHub Actions workflows are supported Java 21 JDKs. Gradle now uses JAVA_HOME / the launcher JVM for its daemon; module jvmToolchain(21) declarations remain unchanged. No application code, dependency versions, compiler options, signing behavior or deployment target changed.

An intermediate attempt retaining only toolchainVersion=21 still failed daemon selection locally; later inspection confirmed the preinstalled Debian Java runtime lacked javac, so that attempt is not evidence that vendor-neutral criteria fail with a full JDK. Removing the generated criteria file let Gradle start the Java 21 daemon and begin project configuration without attempting the Microsoft download. This does not by itself prove a successful build or test run.

## Reproduction

Use JDK 21 (set JAVA_HOME to its installation) and the repository Gradle wrapper. CI already selects Temurin 21. Android SDK platform 37 and the dependencies configured by Gradle are also required. Apple compilation/linking requires macOS and Xcode; generate the shell with XcodeGen as in iosApp/project.yml.

Use the existing manual ios-foundation.yml and ios-ipa.yml workflows against fix/ios-baseline. The latter is run in Debug for the initial unsigned device artifact. Preserve the existing Release memory/lean-link settings. An unsigned IPA must be signed before installation; build success alone does not establish physical-device playback correctness.

## Evidence

At source commit b26998903302cf7b0132d089a53ae6b9f4ec230c:

- GitHub workflow registration verified: iOS foundation and iOS IPA are active. Android release and PR gate are also active; the scheduled Needs info workflow is disabled_fork (unrelated to builds).
- Local Gradle help/configuration PASSED on Debian OpenJDK 21.0.13: BUILD SUCCESSFUL, one task executed. This is a configuration check, not an application test. Set ANDROID_USER_HOME=/workspace/.android to avoid the Cloud home directory's read-only generated Android configuration path; keep this environment override out of tracked application code.
- Existing foundation workflow dispatched: https://github.com/extremofr4n/limusic-ios/actions/runs/49335210570
- Existing Debug IPA workflow dispatched: https://github.com/extremofr4n/limusic-ios/actions/runs/49335219346
- Both original runs FAILED after approximately 15 minutes without acquiring a hosted runner. Their check annotations say: “The job was not acquired by Runner of type hosted even after multiple attempts.” The ARM64 foundation job additionally reports: “Due to capacity constraints, jobs targeting macOS arm64 runners may experience longer queue times.” There were no checkout/compile steps and no artifact. This is a confirmed hosted-runner acquisition failure on both Intel and ARM64, not an application compilation failure. No IPA has been produced or validated by this work yet.
- :common:testAndroidHostTest PASSED: 10 tests, 0 failures, 0 errors, 0 skipped; 8 executed Gradle tasks. This is representative shared/Android coverage, not all app behavior.
- Cloud originally had the Debian Java 21 runtime but no javac. Broader Compose host tests exposed this missing compiler. Installed Temurin 21.0.13.1+2 from the official Adoptium GitHub release, validating its published SHA-256 before extraction; javac reports 21.0.13.1. No TLS/checksum checks were disabled.
- Temurin's bundled trust store did not contain the Cloud proxy CA. Local retry uses JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts, the system's configured Java trust store. This is a Cloud-only environment setting, not a workflow/application change.
- Android command-line tools were downloaded from Google's official repository and verified against its published archive checksum. Installed SDK prerequisites; Gradle successfully provisioned platform android-37.0 revision 2 and Build-Tools 36 after accepting the SDK license. The broader :composeApp:testAndroidHostTest attempt reached :kotlinYtmusicScraper:compileAndroidMain and failed dependency resolution: pinned PipePipeExtractor f8982ca9e7 / BravePipeExtractor 0fcaf19ecc returned HTTP 403 from JitPack and JogAmp in this Cloud instance. Compose host tests did not execute. Do not remove extraction fallbacks or change pinned versions to bypass this environment policy. Required domain additions were saved during onboarding but are not active in this runtime.
- The inherited PR gate run https://github.com/extremofr4n/limusic-ios/actions/runs/49335881531 ended startup_failure with zero jobs. No failure logs/check annotations were exposed through the inspected API; cause not established, unrelated to a compiler diagnostic.
- Initial superseded runs at 188f81b were cancelled by existing per-branch concurrency after dispatching the corrected commit; these are not compilation failures.

Historical successes in README.md / IOS-PORT.md do not establish this fork's baseline.

Independent Claude Code review is pending. Reverting the toolchain correction restores the old criteria file and its Microsoft download requirement.

## ARM64 runner investigation (2026-12-14)

The owner reports the Intel job is waiting for a hosted runner to come online, with no billing/policy/approval error. The original foundation and Intel IPA jobs were left intact for this experiment; both subsequently failed hosted-runner acquisition after approximately 15 minutes, without running any build steps.

Official sources checked:

- https://github.com/actions/runner-images/blob/main/README.md lists macos-15 as ARM64 and macos-15-intel as x64.
- https://github.com/actions/runner-images/blob/main/images/macos/macos-15-arm64-Readme.md lists Xcode 16.4 as default, with iOS SDKs. This meets the project's Xcode 16+ requirement; the deployment target remains iOS 16.
- https://kotlinlang.org/docs/native-target-support.html lists iosArm64 and iosSimulatorArm64 as supported Apple targets. composeApp already declares both. Host architecture does not change the device IPA's arm64 target; XcodeGen/Homebrew and setup-java support the native host.

Intel is not an architectural requirement for this Debug build. Its documented reason was the larger memory budget for Release whole-program linking. Actual compatibility of every pinned dependency and actual memory consumption remain to be verified by running CI.

Trial commit 89cef80e11e190b08510a9a8a0c057b6f575073c on ci/ios-baseline-arm64 changes only CI/project generation configuration: Debug uses macos-15, Release retains macos-15-intel and its 10 GB prelink; Debug's Xcode Gradle phase uses 4 GB instead of 6 GB, leaving space for LLVM on the smaller runner; native compiler caches include runner.arch to prevent cross-host restore. Local/default builds keep their previous 6 GB heap unless overridden. Added toolchain diagnostics report architecture, RAM, Java and Xcode/SDK versions in the job log.

Trial run: https://github.com/extremofr4n/limusic-ios/actions/runs/49337820837 (Debug, still queued at the last check, with no runner or steps; left running). This is an experiment, not yet a demonstrated working runner migration. Do not claim a working IPA until it completes and the artifact is inspected.

The :common suite was rerun with the checksum-verified full Temurin JDK: BUILD SUCCESSFUL, eight tasks executed; current XML results again show 10 tests, no failures/errors/skips.

## Current conclusion and next actions

JDK selection and representative Android/shared tests are verified. Apple compiler compatibility and a working baseline IPA remain UNVERIFIED because hosted runners have not executed the jobs. The ARM64 trial is source/support-document compatible but not build-proven. No physical iPhone test, simulator launch, Release build or full Android app regression pass is claimed.

When GitHub runner capacity recovers, inspect the existing ARM64 trial before retrying; do not cancel it unnecessarily. If it has failed acquisition too, rerun the existing workflows on the current PR head, record that SHA and investigate actual compiler diagnostics. The original source SHA b269989 and trial SHA 89cef80 are explicitly distinct from the PR head. Build files at the trial commit match the current PR; later commits change documentation only.

After a successful build: download Limusic-unsigned-ipa-Debug, verify the archive, inspect Payload/Limusic.app/Info.plist and the arm64 Mach-O executable/framework/resources, and record artifact/run IDs plus SHA-256. A signed device installation and smoke test remain necessary for playback behavior. This work has not reached that artifact stage.

For broader Cloud Android tests, apply the previously saved JitPack/JogAmp domain requirements in environment settings and retry the affected operation. Do not disable TLS, replace artifact checksums or remove extractors. The Cloud JDK's path is /workspace/.toolchains/jdk-21.0.13.1+2; use JAVA_HOME pointing there, ANDROID_HOME=/workspace/android-sdk, ANDROID_USER_HOME=/workspace/.android and the system Java trust store override described above. Keep these machine-specific paths out of portable Gradle project files.

PR #2 remains open for owner/Claude Code review; no PR was merged and no six-feature implementation was started.
