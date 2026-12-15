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
