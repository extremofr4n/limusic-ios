# Phase 3 implementation and acceptance

Branch `integration/phase-3` starts at `e4aa271f56a41332f69d8b29d669612dba88d4d4`.
Keep that commit and its IPA available for rollback. The owner passed all ten offline
download acceptance tests on iPhone 17 Pro Max running iOS 27 and reconfirmed nearly
instant skipping and crossfade. This is the Phase 2 physical baseline.

| # | Feature | Implementation status |
|---|---|---|
| 1 | Siri and Shortcuts | Transport routing from Phase 2 is the foundation. |
| 2 | Lock screen widgets | Home Screen snapshots and App Group are the foundation. |
| 3 | Enhanced haptics | Existing Compose interactions are the foundation. |
| 4 | CarPlay | Requires Apple approval and isolated provisioning. |
| 5 | AutoMix | Existing two-deck crossfade and gapless paths are the foundation. |
| 6 | Full loudness normalization | Existing provider-relative attenuation is the foundation. |
| 7 | Audio quality controls | Existing provider rendition selection is the foundation. |
| 8 | Smart audio caching | Existing verified downloads and leases are the foundation. |
| 9 | Playlist folders | Pending. |
| 10 | Custom smart playlists | Existing dynamic library lists are the foundation. |
| 11 | Playlist export | Existing import and native document sharing are the foundation. |
| 12 | Advanced queue management | Existing queue editing and persistence are the foundation. |
| 13 | Yearly recap | Existing listening history and charts are the foundation. |
| 14 | Offline lyrics | Existing download metadata retention is the foundation. |
| 15 | Player gestures | Existing Compose gestures are the foundation. |
| 16 | Improved search | Existing search providers and UI are the foundation. |
| 17 | Settings backup and restore | Pending. |

## Build and acceptance

Select `integration/phase-3` and `integrated-development-unverified` in Codemagic
after approval. Use `integrated-native` for the rendering gate. Keep the standard
IPA installable with ordinary app and widget provisioning. Verify the SHA-256
manifest before installation. Repeat the Phase 2 offline and playback tests on each
candidate and retain the baseline IPA for rollback.
