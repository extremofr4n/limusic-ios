# Six-feature integration plan (proposal, no merges authorized)

All six feature requirements remain scoped to offline downloads, AirPlay, Japanese
romaji, home screen widgets, crossfade and EQ. Existing UI/themes, Android, iOS 16,
GPL attribution and user data remain constraints. A source change or an unsigned
IPA is not device acceptance. No native test success is currently established.

## Merge dependencies and sequencing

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
