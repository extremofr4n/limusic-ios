# Phase 2 feature audit

Upstream baseline `4cba4dd3092b57c757bfaf096c81552ab80f8697`. This is a source inventory for planning.

Status describes the inspected source. iPhone acceptance remains a separate gate.

| # | Planned feature | Upstream status and migration decision |
| --- | --- | --- |
| 1 | Gapless playback | Open on iOS. Upstream resolves the next URLs and still creates a fresh player item per load. Fork preroll and crossfade can reduce delay but do not establish gapless audio. Reuse standby work and measure sample continuity with crossfade off and known contiguous tracks. |
| 2 | Volume normalization | Open on iOS. `PlatformCapabilities.ios.kt` disables it and the README describes Android support. Reuse existing settings and evaluate gain placement and headroom with EQ and crossfade. |
| 3 | Word-by-word lyrics | Present where sources supply word timings. Keep `RichSyncParser` and existing player presentation. Check timed tracks with Japanese display in each supported player style. |
| 4 | Dynamic Island integration | Partial platform overlap. `NowPlayingBridge` publishes system media information and remote commands. No custom ActivityKit Live Activity target or Dynamic Island presentation found. Clarify desired behavior beyond system media UI and gate any custom UI at iOS 16.1 and supported hardware. |
| 5 | Interactive widgets | Open. The fork’s home-screen widget uses a deep link and upstream has no WidgetKit target. Reuse its snapshots and add controls only for iOS 17+ with audited app/extension command handling and iOS 16 display/deep links. |
| 6 | Listening statistics | Present through `StatsScreen`, `StatsViewModel` and `ListeningStats`. Retain shared collection and charts, and verify offline, recovery and crossfade produce one history transition. |
| 7 | Playback speed | Present in upstream iOS AVPlayer and shared UI. Retain rate semantics across seek, recovery, preloaded promotion and crossfade. |
| 8 | Smart shuffle | Present under Dynamic Shuffle, advertised as mixing songs you might like. Use the existing queue modes and insertion behavior. Treat further work as an explicit behavior delta. |
| 9 | Persistent queue | Present. `MediaServiceHandlerImpl` restores saved order/track and position, with a restore-and-play path. Reuse it and test relaunch, repeat/shuffle, offline inventory and a fast user Play during restore. |
| 10 | Lyrics translation | Partial scaffolding. Translation display fields and persistence types exist, but `SharedViewModel` explicitly reports the field has no producer after earlier providers were removed. Choose a provider and retain source attribution and timing before enabling. |
| 11 | Lyrics timing adjustment | Present as a global offset and per-track timing nudge. Retain both and verify original timestamps and provider switches. |
| 12 | Siri and Shortcuts | Open for app-defined actions. Existing Siri interruption handling, remote commands and deep links are usable foundations. Reuse the playback command entry point for new actions. |
| 13 | Lock screen widgets | Open for WidgetKit accessory families. System Now Playing already exists. Reuse the fork snapshot and verify lock-screen privacy, supported layouts and rendering. |
| 14 | Haptic feedback | Partial. Shared Compose haptics already exist for interactions including the like animation. Check physical behavior and scope any new iOS work to missing transport or other specified actions. |
| 15 | AMOLED theme | Present in shared appearance settings and documented for iOS. Retain the existing option and verify its appearance across the current player styles. |
| 16 | Last.fm integration | Present. Upstream iOS configures Last.fm and shared code provides settings, scrobbling and title cleaning. Reuse it, verify session configuration, exactly-once handoff and offline/retry behavior. |
| 17 | Yearly recap | Partial. Listening statistics include a year range and top lists. A dedicated calendar-year recap and sharing flow were not found. Reuse history aggregates and define date boundaries and privacy. |
| 18 | Smart playlists | Partial. Built-in dynamic library lists include Most Played, Downloaded and Liked. A general user-defined rule editor was not found. Reuse existing queries and playlist models if user-authored rules are in scope. |
| 19 | Playlist folders | Open. No playlist hierarchy or folder UI found in the library. Determine local grouping versus remote account sync before schema work. Download folders are a separate feature. |
| 20 | Playlist import/export | Import present. iOS Settings retains playlist import and has a native file picker backed by the common importer. A paired iOS playlist exporter was not found. Define an export format and round-trip behavior with the importer. |

[Upstream README and roadmap](https://github.com/exlgame/limusic-ios/blob/4cba4dd3092b57c757bfaf096c81552ab80f8697/README.md) · [Upstream shared UI](https://github.com/exlgame/limusic-ios/tree/4cba4dd3092b57c757bfaf096c81552ab80f8697/composeApp/src/commonMain/kotlin/com/simohypers/limusic) · [Upstream shared playback](https://github.com/exlgame/limusic-ios/tree/4cba4dd3092b57c757bfaf096c81552ab80f8697/core/data/src/commonMain/kotlin/com/simohypers/limusic/data/mediaservice)

## Phase 2 implementation

The selected implementation is tracked in the [Phase 2 candidate notes](PHASE-2.md).
The Phase 3 baseline is `e4aa271f56a41332f69d8b29d669612dba88d4d4`. The owner passed
all ten offline download acceptance tests on iPhone 17 Pro Max with iOS 27 and also
confirmed nearly instant skipping and working crossfade on this commit.

## Phase 3 scope

Phase 3 targets version 0.3.0 and iOS 16. The [implementation and acceptance record](PHASE-3.md)
tracks the 17 authorized features, local checks and physical acceptance.
