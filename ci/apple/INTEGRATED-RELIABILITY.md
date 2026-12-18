# Integrated iOS reliability audit

The uploaded artifact archive for `4b59971b` records Xcode 26.0.1 (17A400),
XcodeGen 2.44.1, Zulu JDK 21.0.8, and an arm64 iPhone 16e simulator. It contains
138 passing Kotlin simulator tests and six passing non-rendering Swift tests.
The simulator app and native test bundles compiled and linked. Device linking
and packaging were behind the failing audio gate. The archive has no device IPA.

The plain AVPlayer phase hung after AVAudioSession successfully activated with
the Speaker route and a reported 48 kHz rate. The outer deadline returned 124.
The interrupted result bundle contains staging diagnostics and no root Info.plist.
The other XCTest suites produced usable summary JSON with the same xcresulttool
command. The host log shows repeated AudioServerDriver messages about a zero
starting channel and lacks the exact HALC timeout signature from the earlier
attempt. The evidence localizes a stall to independent AVPlayer playback on
that runner. It does not pinpoint the CoreAudio cause.
[Codemagic run 6b21334750f74aa3957760b2](https://codemagic.io/app/6b20669e46c67fcdf4b9d9cd/build/6b21334750f74aa3957760b2)

The earlier integrated run at `c694b419` reported 144 passed and three playback
failures, zero skips and the two HALC startup codes in the owner's artifact
review. Earlier repository records cover hosted macOS allocation and PR event
policy failures, GitHub API rate limiting, Android SDK auto-installation on
macOS, Release-link memory exhaustion, and the widget bundle name required for
installation. Other historical raw Codemagic artifacts were unavailable for
this review. The branch retains the existing fixes and manual build policy.
[Earlier integrated run](https://codemagic.io/app/6b20669e46c67fcdf4b9d9cd/build/6b21205f2a030e9b85b1578b) · [Native CI history](../../NATIVE-CI.md) · [SDK availability](SDK-AVAILABILITY.md)

## Changes and gate behavior

- Audio was gated behind Kotlin compilation and a full app link. The separate
  AudioPreflight scheme compiles only the SwiftUI test host, fixture and
  Objective-C passthrough tap. Full validation exits on failed, timed-out or
  unavailable preflight evidence before running Gradle.
- A killed test was passed to xcresulttool with only a staging directory. The
  runner checks the documented summary interface first, records XCTest’s exit
  code, skips extraction on a timeout or incomplete bundle, and preserves
  extraction errors separately. A usable pass requires the exact test count
  and a successful xcodebuild exit.
- The previous unverified workflow required one specific HAL signature, and
  `18611f09` still failed development packaging if the stand-alone probe could
  not build or its test-run file was missing. The probe now has its own XcodeGen
  project and runs only in full validation. Development records it, EQ and
  crossfade rendering as `not_run`. The app and widget still build for both
  targets, with the same required non-rendering and portable DSP gates.
  Release acceptance still requires full validation and physical iPhone tests.
- Earlier tools, simulator boot, compilation and individual XCTest commands
  lacked consistent deadlines and timing output. The new logs include stage
  names, elapsed seconds, exit codes, and timeout diagnostics. Project generation,
  the plan interface, portable DSP and widget fixtures run before Gradle.
  An 80-minute script deadline leaves margin for Codemagic to publish evidence
  under the 90-minute workflow cap. The timeout wrapper also covers a child
  retaining a log pipe after its parent exits. Admission is checked once and
  shares the bounded timeline with tool preparation.
- Cache paths previously excluded Gradle's Maven resolution metadata. They now
  include it alongside artifact bodies, the checksum-pinned wrapper, and
  Kotlin/Native dependencies. Cache inventories show the actual paths and sizes
  before Kotlin, after Kotlin and after the device build. No project build
  outputs, credentials, DerivedData, or test evidence are cached.
- Packaging now verifies source App Groups, the deep-link scheme, background
  audio declaration, app and widget identities, executable permissions, matching
  versions and iOS 16 minimums. The app and widget executable headers must
  specify arm64 and the iOS device platform. The previous ARM64-only check
  would also accept an ARM64 simulator slice. The earlier simulator log shows
  a separate widget debug dylib. Both the app and widget now opt out of this
  split, and packaging rejects those extra development binaries and embedded
  profiles. The validated IPA, checksum and manifest are exposed together
  under `ipa/` only after successful ZIP validation. Source entitlement checks
  do not certify sideload signing.
- Device Kotlin compilation now happens in the first Gradle pass. Development
  links the iPhone app before Swift XCTest execution, and Xcode and its Gradle
  subprocess receive bounded worker counts. Full validation still waits for
  the rendering gates before linking the device package.
- A speculative stream miss could make an immediate Next fail without a
  foreground attempt. Next now tries once for a transient miss, keeping existing
  handling for known refusals and global blocking. The offline resolver also
  drops a redundant nullable access reported by the artifact's Kotlin compiler.

## Timing and cache evidence

The earlier integrated step took 33m12s. The unverified attempt at `4b59971b` took
41m08s in validation and 46m26s end-to-end. Its Gradle build reported 21m52s, and the
simulator app’s Gradle link phase took 3m17s. Gradle downloaded its wrapper
and Kotlin/Native downloaded LLVM and libffi. The compiler reported overwriting
a nonempty native bundle. The cache restore step took one second, which does not
establish which entries were restored.

Codemagic documents cache creation after a successful workflow, 14-day expiry
and a 3 GB personal limit per workflow. Repeated failures do not seed a new
workflow cache; a new development workflow may start cold. The former
artifact-only path also omitted the repository metadata Gradle uses to
revalidate resolutions. The inventories make missing roots, cold caches and
the provider size limit visible. No cache-hit rate or saved minutes have been
measured on the new workflow.
[Codemagic caching documentation](https://docs.codemagic.io/knowledge-codemagic/caching/)

The development run at `1c3e6f49` exited 124 after 48 seconds in the
validation step. The reported failure was the 20-second deadline on the
first `simctl list devices available --json`, before boot or compilation.
The `4b59971b` archive timestamps place simulator inventory at 12:39:06 and the
end of the 21m52s Gradle run at 13:11:28. The roughly 10m30s gap before
Gradle's measured run includes simulator boot, the admission check and wrapper
startup/download. It does not isolate boot time. The owner reported a previous
boot taking more than eight minutes.
[Failed discovery run](https://codemagic.io/app/6b20669e46c67fcdf4b9d9cd/build/6b21472750f74aa395776bf4)

Discovery now has 120 seconds per attempt. A timeout or recognizable
CoreSimulator service connection error allows one retry after five seconds,
within the shared deadline. Other command failures and a valid inventory with
no eligible simulator stop immediately. Attempt logs and timings are recorded
separately. Boot has a 15-minute limit.

The completed hosted Swift suites in the archive took roughly 9–30 seconds
each, compared with their 90-second limit. The Kotlin run took roughly 22
minutes against 45, and the simulator app build took roughly 4m20s overall
against 40. The latter includes the 3m17s Gradle link phase. The old audio
preflight hung in plain AVPlayer playback, so its 60-second run deadline still
serves as a deliberate fail-fast gate in full validation. The standalone
preflight compile limit (150 seconds) and iPhone build limit (40 minutes) have
no successful stage timing in these artifacts. The 80-minute shared script
budget and 90-minute Codemagic cap remain in place. A cold development IPA
attempt may still take about 45–65 minutes, pending the unmeasured iPhone link
and package steps.

## Remaining Apple checks

The previous simulator linker warned that QuickJS objects were built for
iOS 26.5 and an ICU data object for simulator 18.5 while the app targets 16.0.
Inspection of the published QuickJS 1.0.15 cinterop archives found a 26.5
minimum in both device and simulator slices. Sampled iOS device archives
from 1.0.8 through 1.0.14 had the same marker. The successful simulator link
does not establish the old-iOS runtime behavior. The dependency is unchanged
pending a compatible upstream binary or an independently validated rebuild.
Verify stream extraction, background transfers, widget signing, real routes,
crossfade, EQ, and latency on an iPhone, including the oldest supported iOS.

The latest uploaded build confirms the earlier Kotlin/Native and Swift
interop compiled under Xcode 26.0.1. Linux checks cannot compile the new
standalone target against Apple SDKs, link the integrated iPhone executable,
or verify Apple code signing. Linux Android compilation remains partially
blocked by HTTP 403 responses for the pinned PipePipe and BravePipe artifacts.
Those JVM dependencies are distinct from the iOS distribution.

## Adversarial review of `18611f09`

Both modes check the source revision, GitHub build admission, installed Apple
tools and SDKs, the generated app project, portable DSP and widget fixtures
before starting the simulator. Full validation alone generates the separate
probe project and requires PCM evidence. Development proceeds directly to the
shared Kotlin gates and device link, then runs the required Swift suites.
The final package is copied, revalidated, zipped, integrity-checked and
checksummed before the IPA, checksum and status record are published together.

The baseline timeout wrapper returned zero after 3.06 seconds against a
one-second deadline when a command had already exited and its child still
held the log pipe. Regression tests exercise that case and the reverse case,
a live process that has closed both streams. The deadline covers the process
group and its pipes. Simulator services and processes launched independently of
that group still depend on the platform and Codemagic's outer deadline.

The prior Xcode log contains both `LimusicWidget.debug.dylib` and
`__preview.dylib` simulator link commands. The app already disabled the debug
dylib, but the widget setting was missing. The iPhone artifact now rejects
either extra development binary and checks its copied executables' platform
load commands rather than accepting ARM64 alone. This intervention does not
substitute for actual device linking or sideload signing.

The ARM64 QuickJS archive's unresolved-symbol table contains C library,
math, pthread, time and compiler-runtime symbols. This inspection found
no direct Apple framework imports in that archive. The vendor object files
still declare iOS 26.5, and symbol inspection does not certify Xcode 26.0.1
device linking or execution on iOS 16. The published dependency, deployment
target and physical acceptance criteria remain unchanged.
