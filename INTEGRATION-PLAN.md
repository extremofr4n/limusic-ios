# Six-feature integration candidate

All six feature requirements remain scoped to offline downloads, AirPlay, Japanese
romaji, home screen widgets, crossfade and EQ. Existing UI/themes, Android, iOS 16,
GPL attribution and user data remain constraints. A source change or an unsigned
IPA is not device acceptance. The native evidence below distinguishes the baseline
from the integrated candidate.

## Candidate and release gates

- The integration branch `integration/ios-six-features` descends from the verified
  rollback source `e8e0c5b69aae05dac7108ff80928c286ee2122b6` on `fix/ios-baseline`.
  The AirPlay, Japanese romanization, offline downloads and widgets branch heads
  are all ancestors of the integration branch. Crossfade and EQ use two AVPlayer
  decks with independent offline leases and per-item audio processing taps.
- The manual Codemagic workflow `integrated-native` uses one cached M2 runner and
  one source checkout. It runs the Kotlin simulator suites in a single Gradle graph,
  builds the simulator app and XCTest bundles once, and records the crossfade and EQ
  suites separately. Kotlin and Swift failures block the one unsigned device IPA.
  The device build compiles the arm64 framework and verifies the embedded widget,
  iOS 16 minimum versions and package integrity. The workflow needs the existing
  `limusic_ci_readonly` environment group for the duplicate-build guard.
- Linux integration verification executed 217 host tests across nine modules,
  46 CI fixtures, five portable DSP tests, the C address/undefined-behavior sanitizer
  fixture, and ten PR-gate fixtures. The Compose, data and scraper host suites were
  blocked before execution by HTTP 403 responses for the pinned PipePipe and BravePipe
  artifacts from JitPack/JogAmp. The later integrated Apple run is recorded below.
  The verified rollback baseline is recorded in
  [NATIVE-CI.md](NATIVE-CI.md).

## Codemagic audio investigation

The independent review of `limusic-ios_5_artifacts.zip` at
`c694b4191227a7062d3292ad4f96d2f8ad792a60` reported 144 passed, 3 failed,
and zero skipped. The three media-rendering cases saw zero PCM, no working
overlap/handoff, and CoreAudio `HALC_ProxyIOContext` startup failures
268451843 (`0x10004003`, Mach receive timeout) and 268435460
(`0x10000004`, Mach send timeout). The standalone EQ
frequency-response test passed. The hosted app starts Compose, its dependency
graph and media/background services before its old audio tests. The production
player calls `AVAudioSession.setCategory(.playback)` and `setActive(true)`, and
discards the returned errors. The old single-player EQ test did not explicitly
activate the session. These are potential confounders in the old results.
[Apple's Mach error definitions](https://github.com/apple-oss-distributions/xnu/blob/main/osfmk/mach/message.h)

Codemagic documents [iOS simulator testing](https://docs.codemagic.io/yaml-testing/testing/)
and [temporary access to the build VM](https://docs.codemagic.io/troubleshooting/accessing-builder-machine-via-ssh/).
Its public documentation does not establish that the specific M2/Xcode 26.0
VM image exposes a working CoreAudio output to an unattended simulator.
The failed run is an infrastructure suspect. The exact runner's rendering
capability and the cause of the HAL startup failures remain unverified.

The preflight uses a deterministic local 48 kHz mono PCM tone and two
independent AVPlayer checks in an isolated XCTest host. It checks the explicit
playback session setup, output route and bare player clock. A second player must
advance and deliver at least 1,024 frames through a test-only passthrough tap.
Each playback check permits five seconds, and a 60-second subprocess deadline
also covers test launch and any synchronous AVFoundation startup stalls.
Separate artifacts include the host audio inventory, host and simulator
CoreAudio logs, the session snapshots around activation and playback, and the
test result bundle. Successful PCM callbacks verify the simulator render path
for this fixture. Physical audibility and AirPlay still require device evidence.

On a local Mac with the test products already built, use
`TEST_RUNNER_LIMUSIC_AUDIO_TEST_HOST=1 xcodebuild ... -only-testing:IntegratedNativeTests/AudioRenderingPreflightTests test-without-building`
with the project's Limusic scheme and selected simulator destination. Use the same
environment for the two render suites. Run startup, offline and widget test
invocations with the normal app host.

- If setup fails or the plain player cannot advance on an output route and
  the HAL failure recurs, report simulator audio infrastructure as blocked on
  that image. Give Codemagic the build/image/runtime identifiers and ask
  whether CoreAudio output is supported for the unattended session, including
  whether a GUI session or different image is required.
- If plain playback advances and the passthrough tap fails, investigate
  simulator MediaToolbox tap support and its error separately from routing.
- If both checks pass, the EQ and crossfade suites run with their existing
  PCM/overlap/seek/handoff assertions. A failure at that point requires
  investigation of the feature or its test fixture.
- A failed, missing or timed-out preflight records both dependent suites as
  `not_run` and fails the normal IPA gate. The frequency-response and other
  feature suites still run. Neither a test that did not run nor an absent
  result bundle can count as a pass.

The manual `integrated-device-validation-unverified` workflow takes the Codemagic
build ID or support ticket for an already investigated host audio blocker. Its
own preflight must reproduce a session activation or plain AVPlayer failure
with a matching CoreAudio startup timeout in the runner logs. A bounded hang
needs the last preflight stage marker and the same HAL evidence. A launch or
fixture error, tap-only failure, passing preflight, or timeout without that
evidence blocks the workflow.

The workflow compiles the simulator app and all Swift test bundles, runs the
same Kotlin, startup, offline, DSP, widget, AirPlay picker and romaji gates, and
builds the same Debug arm64 iPhone app and widget as `integrated-native`.
It verifies both executable architectures, minimum OS, widget embedding and ZIP
integrity. Its separate output contains the unsigned
`Limusic-device-validation-UNVERIFIED-<short-sha>.ipa`, source SHA and checksum.
`UNVERIFIED.txt` records the failed or timed-out preflight and both render
suites as `not_run`, including the crossfade/standby tests. Physical acceptance
remains pending. Only `integrated-native` can write `SUCCESS.txt`.

The unverified IPA contains the same six features and playback changes. Sign
it and the widget with matching App Group entitlements for device acceptance.
The audio preflight and both workflows require a separately approved hosted run.

### One signed device acceptance pass

| Feature | Check with the combined IPA on iOS 16 and current iOS |
| --- | --- |
| AirPlay | Pair with an actual receiver. Verify streaming and downloaded playback, route changes and loss, lock-screen controls, and return to speaker/headphones. |
| Japanese romaji | Toggle it on timed lyrics with mixed kana and kanji. Check the original text, timing and offline display. |
| Offline downloads | Finish transfers in the background, relaunch after interruption, cold-start without network, and delete a download while the active deck holds a lease. |
| Widgets | Sign the app and widget extension with the matching App Group entitlement. Add both widget sizes and verify artwork, track updates, expiry, and the link back to the app. |
| Crossfade | Measure the overlap and gain envelope for local and streaming AAC on speaker, Bluetooth and AirPlay. Check pause/resume, seek, queue edits, route changes, speed, and exactly one metadata/scrobble transition. |
| Equalizer | Measure frequency response, clipping and both decks during overlap for local and streaming audio. Exercise HLS fallback and AirPlay, where the system may bypass the tap. Verify the app reports loss of processing rather than silently playing dry. |

The simulator's local PCM tap fixtures cannot establish rendered AirPlay audio,
HLS support, device resource use or background delivery. If a format or route stops
delivering frames to the tap, the candidate reports the loss and pauses playback.
Full audio feasibility remains open until the physical route/source matrix is measured.

## Original merge dependencies and sequencing

1. Review foundation instructions (#1), baseline/JDK proposal (#2) and CI recovery
   (#6). The baseline ref e8e0c5b stays unchanged until a separately reviewed owner-
   approved change. After baseline adoption, retarget/rebase #6 to main and retain
   only its CI changes. Do not silently merge it into the protected working baseline.
   First obtain executed Apple build steps; allocation failures are infrastructure.
2. Rebase/retarget the three stacked feature drafts from fix/ios-baseline to the
   approved main baseline. Preserve each feature's tests and inspect the resulting
   diff. Do not merge the baseline changes a second time through feature PRs.
3. Japanese (#4) is independent of audio architecture. Land only after offline
   lexicon accuracy/spacing/particle tests on Apple, Android regressions, timed lyric
   checks and independent review. It can precede or follow AirPlay/offline.
4. Stabilize AirPlay (#3) and offline (#5), separately reviewed. Neither requires the
   other to compile, but test BOTH merge orders and their combined device behavior.
   Recommended order: native route/session baseline, then verified local-file source
   and restoration. Leave flags off until the corresponding acceptance gates pass.
5. Widgets (future branch/PR) follows a stable shared playback-state/command bridge
   and safe artwork publication. It can precede DSP work; offline artwork enhances it
   but must have a placeholder fallback. iOS 16 uses display/deep links; iOS 17+
   interactions require availability guards. No widget implementation is in this plan.
6. Crossfade and EQ share an audio feasibility gate BEFORE backend selection. Prefer
   one scoped crossfade infrastructure PR followed by EQ on that proven graph, with
   distinct feature PRs/reviews. If processing architecture requires the opposite
   order, revise dependencies explicitly before implementation. Do not advertise
   either effect merely because its settings UI exists.

Every feature keeps its own branch/PR, evidence at exact SHAs and Claude Code review.
All PRs remain draft/unmerged until reviewed and approved. Contributor limits and
owner exemptions stay as defined; no repository security settings are weakened.

## Expected conflicts and resolutions

| Features/files | Conflict | Required resolution |
| --- | --- | --- |
| All: .github/workflows/ios-foundation.yml, composeApp/build.gradle.kts, native test device settings | Different native suites/device UDIDs and compile steps | Consolidate ALL UIKit/lyrics/data tests without dropping filters/suites. Use one selected compatible simulator, distinct reports, executed-test counts. Retain normal full compile mode, read-only gate and per-attempt non-cancelling groups. One macOS attempt at a time; no duplicate dispatches. |
| AirPlay + offline: AVPlayerMediaPlayer, session/route ownership | Streaming versus integrity-verified local source; route loss/background controls | Keep one playback session/queue/Now Playing authority. Route selection must not create another player. Test AAC network and local source, seek, lock, calls and headphone safety on real receivers/devices. |
| Offline + widgets: MainViewController.kt, LimusicApp.swift, project.yml, artwork | Background delegate completion, widget commands/deep links and separate processes | Preserve the download completion protocol/once-on-main drain. Extend the existing app delegate rather than replace it with a second conflicting adaptor. Publish sanitized snapshots and bounded artwork into an App Group; never expose audio URLs/cookies or share the live Room DB with the widget. |
| Offline + crossfade: IosOfflineStore leases, AvPlayerMediaPlayer source ownership | Two overlapping/preloaded decks instead of one active lease | Give EACH deck its own lease. Cancellation/seek/queue edits release only that deck; outgoing lease lasts through fade completion. Reconcile quota accounting for conservative hard-link charging. Library deletion must not stop either active deck. |
| AirPlay + crossfade + EQ: AVPlayer/AVAudioEngine, NowPlayingBridge | System/receiver rendering, decoded PCM access, latency and independent volume/fade gains | Measure supported route/backend combinations; AVPlayer is not directly an AVAudioPlayerNode. Audio taps/remote rendering may bypass local DSP. Do not silently disable advertised effects on AirPlay or change session options to MixWithOthers to solve graph mixing. |
| Crossfade + EQ: shared settings, events and audio graph | EQ on both sources versus mixed output, clipping, sleep fade, playback speed | Reuse existing Android ten-band/preset/preamp and duration semantics. Validate headroom/parameter smoothing, gain placement, sample-rate changes and speed. Emit one authoritative track transition/scrobble; keep lock screen and widget snapshots consistent with it. |
| Romaji + offline: LyricsRomanizer/lyrics cache | Retained original timed lyrics versus derived display text | Cache original lines/words/offsets unchanged. Romanize offline at display time; never replace source timestamps or persist transformed strings over originals. Preserve language settings, fallback and attribution. |

## Audio architecture decision gate

Compare existing AVPlayer/dual-player + supported audio-tap processing against an
explicit bounded PCM decode/mix/EQ pipeline. Local AAC alone does not solve streaming
or video decoding. Keep the existing video surface/IosPlayback contract working.
For iOS 16 and current iOS, measure speaker, Bluetooth/headphones and AirPlay with
network/local AAC, overlap on/off and EQ on/off. Verify rendered sound, gaps, timing,
seeks, interruption/route recovery, CPU/memory, sample rate and battery behavior.
Document unsupported combinations and obtain a product decision before declaring a
feature complete; do not infer support from API presence or a visible route picker.

## Integration acceptance and rollback

Linux: deterministic common/controller/metadata/ownership tests, gate fixtures and
workflow lint; Android builds/tests when SDK and dependencies are available. These
checks do not compile Apple source. Mac: both Apple targets, native scripted fixtures,
Swift/header/extension linking, simulator UI and tests, then a verified IPA artifact.
Physical iPhone: background daemon/relaunch, offline cold starts, real route/DSP
playback, lock-screen/remote/headphone behavior, widgets and iOS 16/current OS parity.
Re-run the combined matrix after each merge/rebase; attach exact run/artifact SHAs.
No merge solely on the basis of historic or local-only green checks.

Keep additive data/receipt migrations versioned and recoverable. Disabling a feature
must preserve downloads, lyric offsets and user preferences; fallback to streaming
where no valid local source exists. Do not auto-delete user files as rollback or
reset the audio/session architecture in unrelated PRs. Owner approval is required
for every merge; this document authorizes no merge, deployment or new CI attempt.
