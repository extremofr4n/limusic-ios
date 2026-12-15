# Phase 2 iOS development candidate

The branch is `integration/phase-2` and the app version is 0.2.0 (build 3).
`b9fb709b019f3bd6c92b240e672aa62b64876cbe` is the rollback source for the installed IPA.
The owner reported successful installation on an iPhone 17 Pro Max running iOS 27, with
account, playlist playback, background and lock-screen playback, Japanese romanization,
EQ and display widgets working. Offline, AirPlay and rapid skips were still awaiting
acceptance. The owner observed about 3 s for first play, 4 s for both manual and natural
transitions, and no working crossfade. The Phase 2 device findings are below.

| Feature | Implementation and limits |
| --- | --- |
| Crossfade | Uses one prepared deck. It starts at the configured rate, waits for the incoming clock to advance, applies both gains, and promotes that item at its actual position. Fade policy respects repeat-one, album exclusions, routes, text-independent preparation and queue edits. Each item retains its own EQ tap and offline lease. |
| Startup and skipping | Reuses the existing signed format cache, matching extraction jobs and prepared items. Local AAC takes priority, and selections and cancellations remain generation-bound. A readiness failure no longer automatically discards a usable item or resolved URL. |
| Gapless | With crossfade off, reliable audio sources can advance on one AVQueuePlayer when continuous playback is enabled. Adaptive streams, incompatible sources, inconsistent durations and per-deck normalization use the prepared-player fallback. Sample continuity depends on source encoding, route, trimming and AVFoundation. Verify contiguous albums by recording PCM before calling a combination gapless. |
| Loudness | Optional attenuation uses trustworthy provider-relative loudness with a configurable offset from the provider reference. It is applied per deck and never amplifies input. Unknown and out-of-range values play at unity. Fresh downloaded-file analysis, independent ReplayGain imports and calibrated absolute LUFS are unresolved. Retained provider metadata is used for downloaded audio when available. |
| Interactive widgets | iOS 17 and later can route explicit Play, Pause, Next and Previous App Intents to the existing playback handler. Small and medium widgets display playback state and bounded artwork. iOS 16 keeps display and deep links. A command without an active app playback session reports that the user should open LiMusic. |
| Now Playing Live Activity | Opt-in ActivityKit on iOS 16.1 and later. The same Now Playing publisher supplies compact, minimal and expanded presentations, artwork, rate, progress and state. Controls require iOS 17. Start occurs during foreground playback when the OS permits. The app ends its activity on cleared playback or setting disable. iOS owns availability, presentation, staleness and lifecycle when the app is terminated. |
| Lyrics translation | Opt-in Apple on-device Translation on iOS 18 and later, with a choice of languages, a bounded in-memory cache, duplicate request avoidance and cancellation. The OS may ask to install language assets. Missing or unsupported pairs retain the original. Translation uses the source line timestamps and never changes the original word timestamps. |
| Word-synced lyrics | Provider timestamps remain authoritative. The compact player uses original timed words when the romanized segments cannot be aligned one-to-one. The full lyrics view retains original lines, translations and Japanese reading. |
| Listening statistics | Added Today using the existing daily, weekly, monthly, yearly and all-time aggregation. Actual audible elapsed time accounts for rate and seeks. A new listening record increments the song counter once in the same database transaction. |
| Playback speed | Persists via the existing settings. Both iOS items use time-domain pitch preservation. Changes during overlap apply to both players. Independent pitch shifting is outside the iOS AVFoundation implementation. |
| Smart shuffle | Reuses Dynamic Shuffle and prefers suggestions from a different artist than neighboring entries when possible, without moving manually queued tracks. |
| Persistent queue | Reuses existing queue, shuffle, repeat and speed persistence. A newer selection wins over pending restoration. Position writes use the active item ID and captured position, including native/crossfade handoffs. Normal reopening stays paused. Saved items are resolved again against valid URLs or verified local leases. |
| Lyrics timing | Retains global and per-song offsets and reset controls. Translation copies the original line timestamps so offsets and seeks apply through the existing player views. |
| AMOLED | Preserved the existing pure-black palette, appearance preferences and UI. Physical contrast and modal presentation remain in the acceptance checklist. |
| Last.fm | Uses audible seconds and snapshots track metadata before delivery. A bounded account-scoped queue persists offline plays and retries explicit transient server rejections. An ambiguous transport result is left out of retries to avoid duplicate scrobbles. The app does not expose credentials in its queue or diagnostics. |

## Diagnose playback on iPhone

Filter the existing app diagnostics by `PlaybackLatency`. Compare `selection`,
`stream_cache_hit`, `extraction_started` and `extraction_finished`, `active_item_created`,
`active_eq_ready`, `standby_preroll`, `native_gapless_queued`, `play_requested`,
`crossfade_attempt`, `crossfade_aborted` and `promotion`. Logs use elapsed time and
queue indices instead of signed URLs. The prior source dropped an otherwise valid
standby on a false or expired preroll and could ask AVPlayer to buffer again after
adopting a ready item. These defects explain ways to lose the prepared handoff.
Phone traces and audio captures are still needed to apportion the observed delays.

Downloaded media may lack reliable loudness metadata. A whole-file scan would need to
decode the verified local copy off the playback path and cache a gated loudness and
peak result against its integrity receipt. An RMS scan or an analysis of the current
playback tap would give a misleading target for partially played tracks. The candidate
uses provider-relative values when available and unity gain otherwise.

## Local validation

- Kotlin/Native compiled production and tests for iOS ARM64 and iOS simulator ARM64.
  The libraries for Compose, data, lyrics, common, domain and Last.fm report the
  expected native targets. The exported Kotlin function and protocol metadata was
  compared against the Swift call sites for both targets.
- 204 host tests across common, domain, lyrics, Last.fm, Listen Together and Discord,
  five portable DSP tests, the C address/undefined-behavior sanitizer,
  and 48 workflow and failure-path fixtures passed. Swift syntax, XcodeGen and
  Codemagic YAML, property lists, entitlements, workflow syntax and shell checks passed.
- Broader Android data, Compose and scraper tests hit HTTP 403 while fetching the
  existing `PipePipeExtractor:f8982ca9e7` and `BravePipeExtractor:0fcaf19ecc`
  dependencies from JitPack and JogAmp.
- Apple SDK type-checking, XcodeGen project generation, Apple framework and ARM64
  linking, simulator test execution, IPA packaging and iPhone acceptance require the
  macOS runner or a physical device. No hosted job was authorized for this candidate.

## Offline download follow-up

On iPhone 17 Pro Max and iOS 27, the owner confirmed that the tested Phase 2 commit
`d9a2a5d39060499ac1d5b75d05620b6990009f05` improved startup and made skips nearly
instant. Crossfade, gapless, normalization, interactive widgets, Dynamic Island,
lyrics translation and EQ worked. Offline transfers failed on both Wi-Fi and cellular.
Individual songs reverted to Download and playlists stayed at zero.

The download-only resolver now returns the signed progressive AAC URL with the metadata
from the same response, outside the playback format cache. A full HTTP response can
supply the length if the extractor and signed URL omit it. The background session uses
the upstream media request headers and the existing session identifier. There are at most
two native transfers and one extraction. A failed transfer releases its slot; selected
transient failures get one fresh extraction per app process. Terminal failures appear in
the app, with incomplete collections retaining Download missing. The file is staged as
M4A, checked against the exact length and AVFoundation, and committed with a hash receipt
before its database row can become downloaded. Existing downloads and leases are kept.

Filter diagnostics by `Offline` for `queue_admitted`, `extraction_started`,
`rendition_selected`, `task_scheduled`, `transfer_progress`, `http_rejected`,
`transport_failed`, `transfer_retry_queued`, `validation` and `receipt_committed`.
Logs use a track ID, stage, byte counts, or numeric status instead of URLs or credentials.

For device acceptance, download a song, an album, and a playlist over Wi-Fi and cellular
with Wi-Fi only disabled. Check progress in the collection and Downloads tab, then verify
Wi-Fi only does not transfer on cellular. Remove or cancel a queued track, interrupt one
transfer, background and reopen the app, and verify that the remainder of the playlist
finishes or offers a retry. Play the downloaded tracks in airplane mode, including during
crossfade. The Linux native compilation covers the new Apple lifecycle test, which still
needs to run in the simulator. The test reopens Room, exercises cancellation and a rejected
truncated transfer, and validates and leases a real AAC fixture through the production store.

### Physical acceptance of the offline fix

The owner passed all ten offline download tests on iPhone 17 Pro Max running iOS 27
at `e4aa271f56a41332f69d8b29d669612dba88d4d4`. Individual tracks, albums,
full playlists, cellular downloads, background transfers, airplane-mode playback and
download persistence worked. Nearly instant skipping and crossfade also remained
functional. This commit is the Phase 3 starting point and rollback.

## Build and verify

1. After approval, open the LiMusic iOS project in Codemagic and select **Start new build**.
2. Select **Branch** and `integration/phase-2`. Confirm the SHA against the draft PR.
3. Select `integrated-development-unverified` (**LiMusic UNVERIFIED unsigned development IPA**).
   It checks Apple compilation and device linking, gated non-rendering tests, embedding,
   arm64 and iOS 16, and package integrity. The portable DSP check still runs.
   The rendering preflight, EQ rendering and crossfade rendering are recorded as `not_run`.
4. Download the single IPA, `ipa-sha256.txt`, and `UNVERIFIED.txt` from the build artifacts.
   Verify the SHA-256 before signing or installing. The full `integrated-native` workflow
   retains its strict simulator rendering probe and assertions.
5. For a planning estimate, allow roughly 35–80 minutes depending on cache warmth and runner
   startup. The pipeline has an 80-minute script budget and 90-minute Codemagic limit.
   These are estimates and caps, not measured durations for the Phase 2 branch.

The app and widget use matching provisioning for `group.com.simohypers.limusic`.
A sideloading tool and profile must preserve the main and widget bundle IDs and their App Group.
Free Apple ID methods vary. Interactive widgets and Live Activities must also be exercised on a
compatible device with those capabilities available.

### Physical acceptance

- Sign and install over a backup or use the existing signed IPA as a rollback. Confirm account,
  themes including AMOLED and sheets, playlist and queue restore, background and lock-screen controls.
- Measure cold play, prepared Next, natural transitions and airplane-mode playback with the same
  phone and source. Targets are under 2 s, 500 ms, no audible natural gap and 300 ms respectively.
  Record median and slow trials. Use the timestamps to separate extraction, item preparation,
  effects and audio output, and use an acoustic recording for the final measurement.
- Verify actual overlap and sample continuity with continuous-source tracks, crossfade both on and
  off, EQ and normalization independently and together, rate changes, repeat-one and repeat-all,
  rapid skips, pause/resume, queue edits, interruptions, wired/Bluetooth and AirPlay.
- Verify existing and new downloads, background transfer recovery, offline artwork and lyrics,
  and deletion while the outgoing or incoming item still holds its lease.
- On iOS 16 check normal playback and display widgets. On iOS 17 and later check app-group controls,
  stale snapshots, and no-session errors. On a Dynamic Island phone verify initial opt-in,
  artwork, progress, pause, lock-screen presentation, controls and teardown. Check iOS 18+
  translation with installed, disabled and unavailable language assets.
- Verify original, reading and translation on a word-synced song while seeking and changing speed.
  Compare listening history and a Last.fm test account across rapid skips, repeat, offline retry,
  and account sign-out.

### Rollback

Keep the tested IPA intact. To rebuild that version after approval, select
`integration/upstream-next` at `b9fb709b019f3bd6c92b240e672aa62b64876cbe` and the same
development workflow. If Codemagic only permits branch selection, verify the branch currently
points to that SHA first or create a dedicated rollback ref at that commit. Phase 2 adds preferences
and query behavior without changing the existing Room schema.
