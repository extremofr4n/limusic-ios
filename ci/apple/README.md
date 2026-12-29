# Upstream integration validation

The Codemagic workflows are manual. Approve a run for a named commit after reviewing
the Linux results and confirming that another Codemagic run is inactive. The
`limusic_ci_readonly` environment group supplies the GitHub Actions read credential
for the existing duplicate-run guard. Both workflows use JDK 21, the selected Xcode
26.0 image and an ARM64 simulator. The project keeps iOS 16 as its minimum.

| Workflow | Gate and artifact |
| --- | --- |
| `integrated-native` | Runs the independent AVPlayer rendering probe before Kotlin compilation. Requires the complete native Kotlin and XCTest suites, portable DSP and device packaging checks. Produces an unsigned IPA after all gates pass. |
| `integrated-development-unverified` | Requires simulator and device compilation, non-rendering native tests, portable DSP, and arm64 app and widget packaging checks. Produces a checksummed unsigned `Limusic-development-UNVERIFIED-<revision>.ipa`. The rendering preflight, EQ rendering and crossfade rendering are recorded as `not_run`. Signed physical iPhone acceptance remains required. |

Simulator discovery has a 120-second deadline per attempt. A timeout or recognized
CoreSimulator initialization failure gets one retry after five seconds. Boot has a
15-minute stage limit under the 80-minute script and 90-minute Codemagic budgets.
Stage timing and cache inventories are retained in the artifacts. The dependency
and compiler caches reduce downloads on warm runners. Review the first approved
cold run's logs before estimating duration or changing its budget.

The integration branch is excluded from automatic push-based GitHub DSP runs.
The upstream GitHub macOS smoke job is separately available by manual dispatch or an
explicit `ci:smoke` label on a pull request. The upstream foundation and IPA workflows
use manual dispatch.

## Local Kotlin/Native preflight

With the repository’s Gradle setup and JDK 21, Linux can compile Kotlin libraries
against the iOS device and simulator platform bindings.

```bash
./gradlew -Pkotlin.native.enableKlibsCrossCompilation=true \
  :composeApp:compileKotlinIosArm64 :composeApp:compileKotlinIosSimulatorArm64 \
  :composeApp:compileTestKotlinIosArm64 :composeApp:compileTestKotlinIosSimulatorArm64 \
  :data:compileTestKotlinIosArm64 :data:compileTestKotlinIosSimulatorArm64 \
  :lyricsService:compileTestKotlinIosArm64 :lyricsService:compileTestKotlinIosSimulatorArm64
```

This checks Kotlin symbols and signatures using the native compiler and iOS
platform libraries. Apple-target KSP, Objective-C framework export and linking,
Swift compilation, and simulator or physical-device execution still require macOS
validation.

Before release, sign and test on iOS 16 and current iOS. Validate background download
delivery and recovery, existing download adoption, AirPlay routing, EQ and crossfade
on actual outputs, and the widget's App Group. Measure tap to audible start using
the [playback latency protocol](../../PLAYBACK-LATENCY.md).

## Intel GitHub Actions fallback for v0.3.2

Run **iOS IPA** with **Run the Intel native validation fallback** checked and branch `integration/upstream-0.3.1-playback` selected. The existing dispatch entry delegates to **Intel iOS development IPA**. The Intel workflow also exposes manual dispatch directly where GitHub has registered it. Both selectable runners are standard Intel images on the public fork. The default `macos-15-intel` uses Xcode 26.0.1. The `macos-26-intel` option pins Xcode 26.5 and uses its matching simulator runtime.

The job checks the reviewed application source at `e0aba92552c8da987d4661a6147fdc6382d79927` and uses the workflow and Gradle configuration on the selected branch. On macOS 15 it selects Xcode 26.0.1 and the matching iOS 26.0 SDK/runtime. The image defaults to Xcode 16.4 with the iOS 18.5 SDK. The workflow checksums the pinned universal XcodeGen binary so setup does not depend on Homebrew resolving and installing it. Both Xcodes provide SDK headers for ActivityKit, AppIntents and Translation, but only 26.0.1 is selected for this build. The app’s iOS 16 deployment target and existing API availability checks stay in effect. QuickJS 1.0.15 publishes both `ios_x64` and `ios_arm64` artifacts. Set `-PiosIntelSimulator=true` to select the Intel simulator for the compatible common, Ktor and Last.fm modules. The IPA still contains ARM64 iPhone and widget executables.

Compose Multiplatform 1.12.1, Coil 3.6.3 and AndroidX Paging 3.5.2 lack Intel iOS simulator variants. Their locked versions stay in the app. The job runs the compatible common and Last.fm Kotlin/Native suites on an Intel iPhone simulator when the installed runtime boots. Domain, data and integrated app XCTest cannot run on that simulator. The job also runs portable DSP and Swift widget Foundation checks, and records the independent AVPlayer probe separately from the integrated EQ and crossfade rendering tests. If the Intel simulator is unavailable, the job still compiles the compatible native test binaries and records their execution as `not_run`.

The job requires device linking, portable DSP and widget Foundation checks, and ARM64 app and widget packaging checks before producing an IPA. It records any later Intel test failure in `UNVERIFIED.txt` and fails the workflow while retaining the development artifact. The unsigned IPA, SHA-256 checksum, validation status and logs are Actions artifacts. Siri, Live Activities, Translation and final audio acceptance require a physical iPhone. The Codemagic workflows keep their existing acceptance criteria.
