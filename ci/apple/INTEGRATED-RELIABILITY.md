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
- The previous unverified workflow required one specific HAL signature. The
  replacement development workflow attempts the independent probe, records its
  status, and leaves app EQ and crossfade rendering `not_run`. It compiles
  both the simulator and device products, requires all applicable native and
  portable DSP gates, and labels the IPA and manifest `UNVERIFIED`. Release
  acceptance still requires full integrated validation and physical iPhone tests.
- Earlier tools, simulator boot, compilation and individual XCTest commands
  lacked consistent deadlines and timing output. The new logs include stage
  names, elapsed seconds, exit codes, and timeout diagnostics. Project generation,
  the plan interface, portable DSP and widget fixtures run before Gradle.
  An 80-minute script deadline leaves margin for Codemagic to publish evidence
  under the 90-minute workflow cap.
- Cache paths previously excluded Gradle's Maven resolution metadata. They now
  include it alongside artifact bodies, the checksum-pinned wrapper, and
  Kotlin/Native dependencies. Cache inventories show the actual paths and sizes
  before Kotlin, after Kotlin and after the device build. No project build
  outputs, credentials, DerivedData, or test evidence are cached.
- Packaging now verifies source App Groups, the deep-link scheme, background
  audio declaration, app and widget identities, executable permissions, matching
  versions and iOS 16 minimums. Device binaries must contain arm64, no embedded
  provisioning profile, and pass ZIP integrity and checksum generation before
  the IPA is exposed. Source entitlement checks do not certify sideload signing.
- A speculative stream miss could make an immediate Next fail without a
  foreground attempt. Next now tries once for a transient miss, keeping existing
  handling for known refusals and global blocking. The offline resolver also
  drops a redundant nullable access reported by the artifact's Kotlin compiler.

## Timing and cache evidence

The previous integrated step took 33m12s; the latest unverified step took
41m08s, with 46m26s end-to-end. Its Gradle build reported 21m52s, and the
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

If the runner prepares normally, an unavailable audio path should stop full
validation in roughly 4–10 minutes including runner setup. Simulator boot is
capped at five minutes, the standalone compile at 150 seconds, and its test at
60 seconds. A cold development IPA attempt may still take about 45–65 minutes
because it adds the unmeasured iPhone link and package steps. These are planning
estimates from prior timings, not results from an executed build.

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
