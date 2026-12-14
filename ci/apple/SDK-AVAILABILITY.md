# Android SDK availability and iOS-only validation

**Subsequent result:** the owner confirms Codemagic build #3 at pipeline 39ecff6
successfully compiled/tested the baseline and produced its IPA without an Android
SDK installation. See [the exact evidence record](../../NATIVE-VALIDATION-STATUS.md).
The configuration-only investigations below precede that successful run.

## Confirmed cause

The second Codemagic attempt (owner-reported) passed the authenticated GitHub guard
and license acceptance, then failed on `platforms;android-37`. The preparation script
had inferred an SDK Manager package name and filesystem path from `compileSdk = 37`.
That inference was wrong.

Read-only inspection of Google's official
[repository2-3.xml](https://dl.google.com/android/repository/repository2-3.xml),
14 December 2026, found:

| Package ID | Availability / channel |
| --- | --- |
| `platforms;android-37` | No entry |
| `platforms;android-37.0` | Stable, `channel-0`, revision 2, base SDK, API 37.0 |
| `build-tools;37.0.0` | Stable, `channel-0`; macOS archive available |
| `cmdline-tools;latest` | Stable, revision 24.0; native macOS ARM64 archive available |

Metadata SHA-256 at inspection:
`c1bd66511b4ecf20181810a5a63801265f17c971798c876a3addd45ac32718d5`.
The local installed official package has `path="platforms;android-37.0"` in
package.xml and `AndroidVersion.ApiLevel=37.0` in source.properties. Local command-line
tools are 24.0. The previously inspected Codemagic Xcode 26 image documentation
lists tools 19.0; this is image documentation, not a live check of the owner's Mac.

This is not evidence that SDK 37 requires a beta/canary channel. Raising `--channel`
cannot repair an incorrect package ID. Old command-line tools may also lag repository
schemas; updating them is relevant if an Android install is actually needed.

For a separate **Android** build that needs these packages, use current stable
command-line tools (update through Android Studio's SDK Manager or Google's official
command-line tools distribution), then:

```sh
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$ANDROID_HOME" \
  --channel=0 --list
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$ANDROID_HOME" \
  --channel=0 "platforms;android-37.0" "build-tools;37.0.0"
```

A supported SDK Manager update is `--channel=0 "cmdline-tools;latest"`, followed by
running the newly installed executable; if the old manager cannot parse the current
catalog, use the official tools distribution/Android Studio update instead. Do not
rename directories, fabricate SDK metadata or copy an older android.jar into SDK 37.
These installation/update commands were **not** executed for this fix and are not
part of the iOS pipeline. No SDK package was downloaded or installed in this revision.

## Why the iOS pipeline should not install Android packages

The production Gradle settings include both Android-only and multiplatform projects.
Their scripts specify `compileSdk = 37`; androidApp keeps `targetSdk = 36` and
`minSdk = 26`. AGP is 9.4.1, Kotlin 2.4.20, Gradle wrapper 9.8.1 and JDK 21.
Those settings are **unchanged**. Merely configuring the Android plugins does not
make an Android compilation/packaging task part of the selected Apple task graph.

Local Gradle configuration probes (all offline, no configuration cache, `--dry-run`):

1. With an **empty** temporary Android SDK directory and
   `-Pandroid.builder.sdkDownload=false`: configuration succeeded for
   `:composeApp:compileKotlinIosArm64`, `:composeApp:compileKotlinIosSimulatorArm64`,
   `:common:iosSimulatorArm64Test`.
2. With ANDROID_HOME/ANDROID_SDK_ROOT **unset**, no local.properties, and the same
   tasks: configuration succeeded. An init-script assertion verified the effective
   project property `android.builder.sdkDownload` was `false`.
3. Repeated the no-SDK probe using the **actual new ios-gradle-env.sh**, not a
   separately reconstructed flag: same configuration success and property assertion.

Each selected **127 tasks, zero Android tasks**, with every task SKIPPED because
this was a dry run. Application Gradle scripts/properties match the immutable
baseline commit. No Java/Android/Kotlin/Swift sources were compiled, no tests ran
in these probes, and no CI build was launched.

A separate configuration-only attempt to inspect
`:composeApp:embedAndSignAppleFrameworkForXcode` failed because the task is not
registered on this Linux host, despite supplying Xcode-style environment values.
It is not a native compilation failure. That task's real macOS graph, framework
link, cinterop, SwiftPM and hosted XCTest execution remain unverified. Linux disables
unsupported Apple targets; these probes establish configuration behavior and task
selection, **not** successful native execution.

## Changes

- `prepare-tools.sh` now checks only actual native prerequisites: ARM64 macOS,
  JDK 21, Xcode/swiftc and XcodeGen. It neither requires SDK Manager nor installs
  Android platforms/build-tools, accepts licenses or rewrites SDK environment files.
- `validate.sh` removes the false android-37 directory assertion, mandatory
  ANDROID_HOME requirement and generated local.properties. Existing provider SDK
  environment values are left alone; no fake SDK root is created.
- `ios-gradle-env.sh` appends
  `-Dorg.gradle.project.android.builder.sdkDownload=false` to GRADLE_OPTS. Gradle
  maps this to its project property (verified by the probes). It preserves existing
  options and is inherited by **both direct Gradle calls and xcodebuild's Gradle
  build phase**, without modifying the tracked baseline gradle.properties.
  The actual AGP 9.4.1 BooleanOption class contains this option.
- Authenticated API guard/token group, source SHAs, Kotlin test requirements,
  hosted Swift tests, fixture checks and unsigned Debug IPA packaging are unchanged.
- Android production builds do not source this CI helper; their compileSdk,
  targetSdk, minSdk, plugins, dependency pins and behavior are not downgraded.

If a later macOS action unexpectedly realizes an Android SDK dependency, the CI-only
no-download policy makes it fail rather than implicitly spending time on an SDK
install. Inspect that task/dependency before changing policy; do not lower compileSdk
or fake platform 37 to get a green result. Native acceptance remains pending.

## Remaining preparation/dependency audit

- Authenticated guard and its fail-closed tests are unchanged; the owner reports
  it passed. Keep the existing secure group/token; no new secret/permission needed.
- JDK 21/Xcode/swiftc/XcodeGen checks are retained. Reuse existing XcodeGen and
  suppress Homebrew auto-update; installing it if absent still requires Homebrew
  network access. No SDK Manager/channel upgrade is needed for iOS-only validation.
- The pinned public baseline is shallow-fetched and SHA-checked. No changing branch
  ref or source/dependency downgrade is substituted to conceal availability failures.
- First uncached native execution still needs Gradle plugin/Maven artifacts and the
  Kotlin/Native distribution. Linux cached/offline configuration is not proof of
  fresh Mac artifact resolution. No dependency pins were changed without such logs.
- Native task graphs contain SwiftPM/Xcode fingerprint/link tasks. Xcode/runtime,
  toolchain downloads, any SwiftPM resolution, generated bridge compatibility,
  framework memory use, XCTest launch/report paths and IPA device linking remain
  Apple-run validation gates, not locally verified successes.
- iOS deployment target 16, disabled downloads/storageStats and isolated crossfade
  stay unchanged. No production EQ/crossfade integration or PR merge.

## Executed checks and manual retry

**35 deterministic Linux tests passed:** 28 existing API/evidence tests plus seven
preparation fixtures (SDK absent/existing/missing paths, no SDK Manager call or
provider environment rewrite, JDK/tool failures, XcodeGen install path and inherited
no-download policy). Apple commands in these fixtures are fake executables; they
exercise shell control flow, not Mac tool compatibility.

Bash syntax, Python compilation, actionlint without shellcheck/pyflakes, YAML/policy
assertions and whitespace checks passed. The configuration-only Gradle probes and
Google metadata inspection above are separate evidence. No native test or IPA ran.

Keep the existing Codemagic secure variable/group. Start a **new manual build from
the updated ci/native-validation branch**, workflow baseline-native, M2/Xcode 26.0/
Java 21. No SDK variable, Android installation command or new credential is needed.
Do not rebuild the prior failed commit or run another provider in parallel.
