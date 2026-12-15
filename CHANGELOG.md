# Changelog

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
