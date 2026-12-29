# LiMusic iOS v0.3.2 (build 7)

This is the tested v0.3.2 prerelease of Francisco's LiMusic iOS fork. It integrates upstream iOS changes from [exlgame/limusic-ios](https://github.com/exlgame/limusic-ios) while retaining the fork's existing features. The unsigned IPA supports iOS 16.0 and later on ARM64 iPhones.

## Changelog

### Playback and streaming

- Faster cold-start playback and manual song selection, including reuse of prepared tracks and a shorter initial buffer.
- Fixed paths that could play a song's intro and then restart it. Playback now waits for the intended seek position before starting, promotes prepared tracks once, and resumes recovery near the last heard position.
- VISIONOS 1.02 stream fallback and bounded streaming for long DJ mixes, including fMP4 HLS byte-range playlists with a range-loader fallback.
- Refined loudness normalization using the upstream measured YouTube reference and corrected handling of invalid crossfade step intervals.

### Library and interface

- Artist blocking across recommendations, playlists, search and autoplay.
- French localization and application of the selected language across the iOS UI.
- Improved player layout controls, synchronized lyric timing, logging and stability.
- Deduplication of listening records received from linked devices.

### Existing features

Background offline downloads, AirPlay, the ten-band equalizer, crossfade, gapless playback, AutoMix, Home Screen widgets, Dynamic Island/Live Activities, Shortcuts, lyric translation, smart playlists, playlist folders, named queues and settings backup/restore remain included.

## Validation

**The maintainer reports that all features and playback fixes in the v0.3.2 iPhone acceptance checklist passed on their physical iPhone.** This includes first-song startup, manual song selection, the repeated-intro fix, transitions, long-mix streaming, normalization and the new UI/library features.

Build 7 also passed the ARM64 iPhone build and packaging checks, portable DSP and C sanitizer, Swift widget Foundation checks, Intel common/Last.fm native tests and independent audio rendering preflight. The two transition-test failures in build 6 were corrected and both passed in build 7.

The Apple Silicon simulator smoke job did not obtain a runner. Full integrated app XCTest and data-module tests cannot execute on the Intel simulator because some dependencies lack Intel variants. The physical-device acceptance above is reported by the maintainer.

## Installation

Download `LiMusic-iOS-v0.3.2-build7.ipa` and sign it using Sideloadly, AltStore or your usual Apple signing setup. Use the same Apple signing identity, app bundle identifier and widget App Group as your existing installation to preserve app data and companion integration. The IPA is unsigned; the GitHub prerelease does not install it directly through Safari.

## Build provenance

- Version: **0.3.2 (build 7)**
- Minimum iOS: **16.0**, ARM64 device and widget executables
- [Successful build and automated checks](https://github.com/extremofr4n/limusic-ios/actions/runs/52410935900)
- [Exact packaged source](https://github.com/extremofr4n/limusic-ios/commit/edd8cedf76d384069536a8be7dece26269933d60)
- SHA-256: `d6db88da856dcb609528b4157908885754f522d7b34a158711198ef095aa03e3`

GPL-3.0. Thanks to exlgame and the LiMusic iOS contributors, SimoHypers and the LiMusic Android contributors, and the other original contributors credited in the [fork's source README](https://github.com/extremofr4n/limusic-ios/blob/edd8cedf76d384069536a8be7dece26269933d60/README.md).
