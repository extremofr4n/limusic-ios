# Changelog

## 0.3.2 development candidate

- Integrate the upstream VISIONOS 1.02 fallback, long-stream ranges and fMP4 HLS, French locale, artist blocking, and stability fixes while retaining the fork's native integrations.
- Reuse prepared items during manual track selection, avoid starting an item before the intended position is established, and resume stall recovery at the last heard position.
- Preserve the existing iOS 16 deployment target, bundle identifiers and companion app group. Physical acceptance is pending.

## 0.3.1 hotfix candidate

- Keep cached iOS artwork visible while refreshing. Decouple artwork lookup and streaming selection from download integrity recovery.
- Carry the AAC rendition duration with the exact resolved URL and end playback at the corrected media boundary.
- Record foreground, library, artwork and playback timing without including stream URLs.

See the [iOS 0.3.1 device checks](docs/IOS-0.3.1.md).

## 0.3.0 development candidate

- Added Lock Screen widgets, native Shortcuts, configurable artwork gestures and iOS player haptics.
- Added downloaded-file loudness analysis, ReplayGain tag support, silence-aware AutoMix and an independent cellular streaming setting.
- Added local playlist folders, smart playlists, playlist export, named queues, yearly recap, offline lyric improvements, local search and settings backup.
- Restored the Last.fm entry in Integrations and documented private build credentials.
- Recorded the physically accepted Phase 2 offline baseline and isolated the entitlement-dependent CarPlay project.

See [Phase 3 status](PHASE-3.md) for implemented scope, outstanding features and acceptance.

## Phase 2 offline download fix

- Resolve AAC download URLs and their metadata together. Accept an authoritative length
  from the full HTTP response when extraction omits it.
- Show real transfer progress and actionable failures. Keep processing a collection
  after an individual track fails.
- Verify AAC before committing its receipt and retain existing downloads and playback
  leases. The hotfix still needs physical iPhone acceptance.

## 0.2.0 (Phase 2 candidate)

- Prepared-track playback, crossfade diagnostics and AVQueuePlayer continuity for compatible items.
- Optional per-track attenuation with a provider-relative loudness target.
- Interactive Now Playing widgets and an opt-in Now Playing Live Activity.
- On-device Apple lyric translation and preservation of provider word timestamps.
- Daily listening statistics, rate-aware history, artist spacing in Dynamic Shuffle, safer queue
  restoration and account-scoped Last.fm retries.
- iOS update checks use the fork's release feed and ignore UNVERIFIED assets.

See the [Phase 2 candidate notes](PHASE-2.md) for limitations, validation and rollback.
