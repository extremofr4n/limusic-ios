# Phase 3 implementation and acceptance

`integration/phase-3` starts at `e4aa271f56a41332f69d8b29d669612dba88d4d4`. Keep that
commit and its IPA available for rollback. The owner passed all ten offline download
acceptance tests on iPhone 17 Pro Max running iOS 27 and also confirmed nearly instant
skipping and working crossfade. Those results apply to the Phase 2 binary.

The Phase 3 iOS candidate is version 0.3.0, build 4, minimum iOS 16.

## Feature status

| # | Feature | Implementation and remaining acceptance |
|---|---|---|
| 1 | Siri and Shortcuts | Discoverable transport, resume, current track, shuffle favorites, library search and playback via local song, artist, album and playlist entities. Resume can use the existing saved playback queue. A separate action can start a named saved queue. Actions that require playback bring the app forward. Verify cold launch, entity disambiguation, Siri discovery and media playback; arbitrary remote catalogue queries are outside these library intents. |
| 2 | Lock Screen widgets | Circular, rectangular and inline layouts reuse the existing App Group, publisher and expiration policy. Rectangular shows progress; circular and rectangular expose play/pause on iOS 17 and later. iOS 16 uses display and deep links. Verify system privacy redaction and stale snapshot behavior. |
| 3 | Enhanced haptics | An iOS switch controls rate-limited UIKit feedback for transport, skips, favorites, seek commits, queue reordering, download actions and supported artwork long presses. Playlist creation and terminal download failures receive outcome feedback. Android retains its existing touch feedback. |
| 4 | CarPlay | Isolated template and scene source for favorites, history, playlists, albums, artists, downloads, search and system Now Playing. Apple approval, Apple SDK type-checking, provisioning and car tests remain required. |
| 5 | AutoMix | Optional two-deck overlap based on measured quiet boundaries and integrated loudness of verified downloads. It preserves the configured transition fallback and suppresses adaptive overlaps for continuous albums. Tempo, beat grids and beat alignment are still open. |
| 6 | Full loudness normalization | Measured integrated loudness uses BS.1770 K-weighting, overlapping blocks and two-stage gating on verified local mono/stereo files. Supports recognized track ReplayGain and optional album ReplayGain tags. Measurements bind to the offline receipt. The gain path attenuates only and uses sample peak headroom. True-peak limiting, amplification and album analysis from PCM are still open. |
| 7 | Audio quality controls | Independent iOS cellular streaming preference can inherit the normal streaming preference. Download quality remains independent. AVPlayer refreshes incompatible standby resolution and qualifies URL reuse by rendition when a separate cellular preference is set. Automatic-cache quality depends on item 8; a direct replace-download workflow and explicit automatic/highest selectors are still open. |
| 8 | Smart audio caching | Persistent automatic caching is pending. The current provider integration does not expose a reliable eligibility signal for unattended retention. Existing player preparation and the explicit, integrity-checked download store remain the available local media paths. |
| 9 | Playlist folders | Local creation, rename, delete, reorder, and exclusive membership across local and saved YouTube playlists. Deleted folders leave playlists intact. Flat folders use versioned preferences; nested folders are still open. |
| 10 | Custom smart playlists | Local AND/OR evaluation, favorites, artist, album, play count, listening time, recently played, never played, download status, duration and date rules, sorting, limits, previews, editing and deletion. Re-evaluates on demand against up to 10,000 local rows. Genre, release year and live refresh are still open. |
| 11 | Playlist export | iOS share sheet exports UTF-8 JSON, CSV and M3U8 for individual local or YouTube playlists. JSON matches the existing importer and preserves order and repeated entries. CSV and M3U8 use public watch URLs. Batch export and CSV/M3U8 import are still open. |
| 12 | Advanced queue management | Named saved queues add storage, paused restoration at the saved position, repeat and shuffle preservation, deletion and conversion to a playlist. Existing drag editing and next/later actions remain. A dedicated move-to-bottom or clear-all-upcoming action is still open. |
| 13 | Yearly recap | Calendar-year aggregation with history selection, swipeable cards, listening time, song/artist/album leaders, busiest month, longest day and active hour. Uses the existing shareable image sheet. Genre inference is excluded until reliable metadata exists. |
| 14 | Offline lyrics | Optional lyric retention for downloads, offline use of older saved lyrics, preservation of provider timestamps, and one saved on-device translation bound to the exact lyrics and its language for each downloaded track. Existing refresh and timing controls still apply. |
| 15 | Player gestures | Configurable artwork paging and supported double-tap/long-press and upward queue gestures. Existing drawer dismissal and seeking are preserved. Verify gesture precedence in every player style, including artwork/video and lyrics-heavy layouts. |
| 16 | Improved search | Cancellable and debounced autocomplete, bounded suggestion cache, offline library and downloaded-track tabs, and existing history management and remote filters. Local results are bounded and use literal title, artist and album matching; fuzzy transliteration and remote result caching are still open. |
| 17 | Settings backup and restore | Native share and document picker, validated version 1 whitelist, preview, confirmation and one atomic preferences write. Includes supported player, audio, appearance and lyric preferences; credentials, queues, history and media files are excluded. Existing app data is preserved. |

## Last.fm

Settings → Integrations always shows Last.fm. A build without both credentials shows
**API credentials required**. For a build that can authenticate, put `LASTFM_API_KEY` and
`LASTFM_SECRET` in the private Codemagic `limusic_ci_readonly` environment group, or in the
git-ignored `local.properties` for local builds. Complete the browser approval from
Settings on the candidate and check Now Playing and a completed scrobble. No Last.fm
credential values belong in this repository or its logs.

## Local verification

Linux Kotlin/Native compiled the changed production and test modules for iOS ARM64 and
iOS simulator ARM64. The library manifests identify the corresponding native targets.
Local regression runs passed 213 Kotlin host tests, 7 portable DSP tests, both C address
and undefined-behavior sanitizer runs, and 48 workflow fixtures. Static checks covered
Swift syntax, project and workflow YAML, property lists, entitlements, the CarPlay
generator and shell scripts.
The wider Android data, Compose, and scraper tests hit HTTP 403 while downloading
`PipePipeExtractor:f8982ca9e7` and `BravePipeExtractor:0fcaf19ecc` from JitPack
and JogAmp. Apple SDK type-checking, linking, IPA packaging, simulator rendering and
the iPhone checklist remain outstanding.

## Apple build and CarPlay

After approval, select branch **`integration/phase-3`** and
**`integrated-development-unverified`** in Codemagic. Compare the candidate commit against
the draft PR. The workflow retains checksums, compilation and linking, the non-rendering
native suites and integrity checks, and records the rendering checks and device
acceptance as unverified. Use **`integrated-native`** for the strict rendering gate.
Estimate roughly 35–80 minutes depending on runner initialization and cache warmth.
The script budget is 80 minutes and the Codemagic timeout is 90 minutes.

The standard workflow uses `iosApp/project.yml` and its normal app and widget entitlements.
For CarPlay only, request Apple's audio app entitlement `com.apple.developer.carplay-audio`
for the actual app ID, enable the capability on that app ID, and obtain an updated iOS
provisioning profile whose entitlements contain the approved value. Use the same App Group
provisioning for the app and widget. On a Mac with those approvals, run
`python3 iosApp/prepare-carplay.py` from the repository root, then run
`xcodegen generate --spec project-carplay.yml` from `iosApp`. Sign the resulting app and
widget with their approved profiles and verify the signed entitlements. Test connection
and disconnection, unavailable tracks, offline browsing, driving UI restrictions, and
system Now Playing on an approved device and head unit. The ordinary unsigned candidate
uses the normal project configuration.

## Device checklist

- Repeat the Phase 2 single-song, album, playlist, Wi-Fi, cellular, background, airplane-mode,
  restart and persistence checks. Verify existing downloads, per-deck leases, and account data.
- Measure uncached play, prepared skips and offline starts against the 2 s, 500 ms and 300 ms
  targets. Test ordinary crossfade and gapless with EQ, rate changes, AirPlay and Bluetooth.
- Try measured AutoMix with two previously analyzed AAC tracks and streaming-only fallback.
  Check a continuous album with AutoMix on and use the audio logs to identify selected strategy.
- Test Siri and Shortcuts from a cold launch, on-device item selection, saved-queue resume,
  widget controls and privacy on iOS 16/17+, and Dynamic Island and background playback.
- Check settings backup preview, rejection of malformed files, and restore after relaunch.
  Check folders, smart rule combinations, Unicode exports, named queues and recap cards.
- Test offline lyrics and translations, missing-language behavior, original timing, rapid search
  changes, both local search tabs, and switchable artwork gestures with accessibility enabled.

Roll back by retaining the installed Phase 2 IPA or selecting `integration/phase-2` and SHA
`e4aa271f56a41332f69d8b29d669612dba88d4d4`. Phase 3 uses existing Room tables and
versioned settings entries. It introduces no Room schema migration.
