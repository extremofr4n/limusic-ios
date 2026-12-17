<div align="center">

<img src="./assets/banner.webp" alt="Limusic Banner" width="100%">

# Limusic for iOS

**A native iOS YouTube Music client. Kotlin Multiplatform + Compose Multiplatform, ad-free.**

<p align="center">
  <a href="https://github.com/extremofr4n/limusic-ios/releases/tag/v0.3.1"><img alt="GitHub prerelease" src="https://img.shields.io/badge/prerelease-v0.3.1-a10935?style=for-the-badge"></a>
  <img alt="License" src="https://img.shields.io/github/license/extremofr4n/limusic-ios?style=for-the-badge&color=1881cc">
  <img alt="iOS 16.0+" src="https://img.shields.io/badge/iOS_16.0+-000000?style=for-the-badge&logo=apple&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white">
  <img alt="Compose Multiplatform" src="https://img.shields.io/badge/Compose_Multiplatform-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white">
</p>

LiMusic for iOS is an unofficial YouTube Music client for iPhone and iPad. It shares the Kotlin and
Compose codebase of [LiMusic for Android](https://github.com/SimoHypers/limusic-android) and uses
AVPlayer and Apple media controls on iOS.

</div>

## Current release

**[LiMusic iOS v0.3.1](https://github.com/extremofr4n/limusic-ios/releases/tag/v0.3.1)** is the current
prerelease on this fork. It fixes inflated track durations and trailing silence on affected AAC
audio, improves cold and foreground playback startup, and keeps cached artwork visible while it
refreshes. The maintainer passed **19 of 19 physical iPhone acceptance checks** on the released
build. The deployment target is **iOS 16.0**. [Validated source](https://github.com/extremofr4n/limusic-ios/commit/3263460d8925d6ae04fc42bf21f3cbded318c141) · [Intel build and validation](https://github.com/extremofr4n/limusic-ios/actions/runs/49937993320)

## Features

### Playback and audio

- Stream ad-free in the foreground, background, or with the screen locked. Control playback from
  Now Playing, Control Center, AirPods and compatible headsets.
- Use AirPlay, Bluetooth or speaker output through Apple's route picker.
- Skip quickly with stream URL reuse and next-track preparation. Crossfade and gapless transitions
  are available for eligible tracks and depend on the source, route and settings.
- Adjust a ten-band equalizer with AutoEq presets and preamp, change playback speed with pitch
  preservation, or use the sleep timer with fade-out.
- Enable optional loudness normalization, ReplayGain tag support and silence-aware AutoMix on
  eligible analyzed downloads. Wi-Fi streaming, cellular streaming and downloads have separate
  audio quality settings.
- Preserve the queue, repeat, shuffle and position across launches. Use radio, autoplay, Dynamic
  Shuffle or named saved queues that can be restored paused or converted to playlists.

### Downloads, lyrics and library

- Download songs, albums, playlists and liked songs for offline AAC playback. Background transfers
  can recover after interruption, and completed audio is verified before it is marked available.
  Wi-Fi-only downloads are optional.
- Follow synchronized lyrics with word timings where the provider supplies them, Japanese and
  other supported romanization, and global or per-song timing adjustments. Retain lyrics for
  downloaded tracks and use optional on-device translation on **iOS 18+** with supported languages.
- Sign in to YouTube Music, switch accounts, browse and search, and find saved or downloaded tracks
  in local search. Organize playlists with folders and smart rules.
- Import compatible JSON playlists and export playlists as JSON, CSV or M3U8. Back up supported
  settings through the native share sheet and restore them with a preview.
- Explore listening statistics, share a yearly recap, and use Listen Together or Play Anywhere.

### Appearance and iPhone integration

- Choose Classic, Material 3 Expressive or Immersive player layouts, with animated covers,
  artwork gestures, configurable haptics, and themes including AMOLED and cover-derived colours.
- Use Now Playing Home Screen widgets. Interactive widget controls require **iOS 17+**.
- Enable the optional Now Playing Live Activity on **iOS 16.1+**, with Dynamic Island on compatible
  hardware. Interactive controls require **iOS 17+**.
- Start playback, control transport, shuffle favorites, or open a named queue from the Shortcuts app.

## Known limitations

| Area | Current status |
| --- | --- |
| Lock Screen widgets | The Lock Screen widget issue remains open. System Now Playing controls and Home Screen widgets are separate. |
| Siri | Siri voice commands remain inconsistent. Playback actions are available from the Shortcuts app. |
| CarPlay | The opt-in source configuration is available. Apple entitlement approval, provisioning and head-unit validation remain outstanding. |
| Audio processing | Persistent smart audio caching, beat-aligned AutoMix and true-peak limiting are unfinished. Explicit offline downloads and silence-aware AutoMix are available. |
| Last.fm | Scrobbling is optional and requires a build configured with API credentials. The public prerelease ships unconfigured. |
| Other iOS differences | Chromecast and picture-in-picture are unavailable. Downloads are stored in the app sandbox. Join Listen Together rooms by entering the room code. |

## Install

The [v0.3.1 release](https://github.com/extremofr4n/limusic-ios/releases/tag/v0.3.1) provides an
unsigned IPA for sideloading on **iOS 16.0 or later**.

1. Download `Limusic-iOS-v0.3.1.ipa` from **Assets**.
2. Sign and sideload it with [Sideloadly](https://sideloadly.io), [AltStore](https://altstore.io) or
   your Apple development setup. Widget support requires matching App Group capabilities for the
   app and widget extension.
3. Enable Developer Mode or trust the developer profile in **Settings → General → VPN & Device
   Management** if prompted. Free Apple account signing generally requires renewal after seven days.

The in-app updater can tell you when an update is available and open its release page. Install the
new IPA through your sideloading tool.

## Development status

See the [changelog](https://github.com/extremofr4n/limusic-ios/blob/v0.3.1/CHANGELOG.md), [roadmap](https://github.com/extremofr4n/limusic-ios/blob/v0.3.1/ROADMAP.md), [Phase 2 status](https://github.com/extremofr4n/limusic-ios/blob/v0.3.1/PHASE-2.md) and
[Phase 3 status](https://github.com/extremofr4n/limusic-ios/blob/v0.3.1/PHASE-3.md) for implementation history, testing and remaining work. For v0.3.1,
see the [hotfix notes](https://github.com/extremofr4n/limusic-ios/blob/v0.3.1/docs/IOS-0.3.1.md) and
[duration and startup investigation](https://github.com/extremofr4n/limusic-ios/blob/v0.3.1/docs/IOS-DURATION-INVESTIGATION.md).

## Community

Limusic for iOS is meant to grow with the people using it, not stay a one-person project.

- [CONTRIBUTING.md](CONTRIBUTING.md) — how to build, test, and open a pull request; the house rules
  for this port.
- [docs/ARCHITECTURE.md](https://github.com/extremofr4n/limusic-ios/blob/v0.3.1/docs/ARCHITECTURE.md) — the module map and one song's trip from the queue
  to the lock screen.
- [Good first issues](https://github.com/exlgame/limusic-ios/issues?q=is%3Aissue+is%3Aopen+label%3A%22good+first+issue%22)
  and [help wanted](https://github.com/exlgame/limusic-ios/issues?q=is%3Aissue+is%3Aopen+label%3A%22help+wanted%22)
  are the easiest ways in.
- [Code of Conduct](https://github.com/extremofr4n/limusic-ios/blob/v0.3.1/CODE_OF_CONDUCT.md) and the [security policy](https://github.com/extremofr4n/limusic-ios/blob/v0.3.1/SECURITY.md).
- Bug reports and ideas go through the issue forms; [Discord](https://discord.gg/jWWydPV3FF) is
  for questions and music talk.
- No Mac? Open a PR and ask for the `ci:smoke` label: the Simulator build and the startup logs run
  on GitHub Actions, so you can contribute from Linux or Windows.

---

## How it works

- **One codebase, two platforms.** The UI, the YouTube client, the library, lyrics, Last.fm,
  Listen Together and the playback state machine live in `commonMain`. Android binds them to
  Media3; iOS binds them to AVPlayer.
- **YouTube on the phone.** Streams are resolved the way the Android app does it: InnerTube
  identities, a signature/`n` solver running in QuickJS, and BotGuard PO tokens where the web
  client needs them. Nothing goes through a third-party server.
- **iOS substitutes**, in `*iosMain` source sets: `AVPlayer` + `AVAudioSession` for playback,
  `MPNowPlayingInfoCenter`/`MPRemoteCommandCenter` for the lock screen, NSURLSession/Ktor Darwin
  for networking and background downloads, Room's KMP driver for storage, and Coil for artwork.
- **The queue stays platform-neutral.** Items carry a `videoId`; the iOS player resolves it to a
  signed URL just before loading, prefers AAC in MP4 (AVPlayer has no WebM demuxer) and reuses a
  cached format row until it expires. A downloaded track short-circuits that lookup: the file on
  disk always wins, even when its format row has expired.

Repository layout for the iOS side:

```
composeApp/            Compose Multiplatform app (commonMain + iosMain actuals)
core/data/             KMP data layer, AvPlayerMediaPlayer, Room, downloads
core/domain/           models, repositories, the playback handler contract
core/common/           shared utilities (config, logging, i18n helpers)
iosApp/                XcodeGen shell: SwiftUI host + ComposeUIViewController
.github/workflows/     iOS compilation, unsigned IPA and Intel validation workflows
ci/apple/              Validation, packaging and bundle checks
```

---

## Build from source

Build on macOS with Xcode, JDK 21, the Android SDK for Gradle configuration and
[XcodeGen](https://github.com/yonaskolb/XcodeGen). Build from the `v0.3.1` tag to use the validated source, which was built with Xcode 26.0.1.

```bash
git switch --detach v0.3.1

# 1. Compile check for device ARM64 and Apple Silicon simulator ARM64
./gradlew :composeApp:compileKotlinIosArm64 :composeApp:compileKotlinIosSimulatorArm64

# 2. Generate the Xcode project and build an unsigned app
(cd iosApp && xcodegen generate)
xcodebuild -project iosApp/Limusic.xcodeproj -scheme Limusic \
  -configuration Debug -sdk iphoneos -destination 'generic/platform=iOS' \
  -derivedDataPath build CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO build

# 3. Package it as an IPA
mkdir -p Payload && cp -R build/Build/Products/Debug-iphoneos/Limusic.app Payload/
zip -qry Limusic-unsigned.ipa Payload
```

GitHub Actions has manual workflows for iOS compilation and unsigned IPA generation. The
**iOS IPA** workflow also offers Intel validation. The Intel path builds an ARM64 device IPA and
exports validation evidence. Physical acceptance remains a separate check.

Last.fm requires an API key and shared secret. The integration appears in Settings → Integrations
and displays a setup message if credentials are missing. For local builds, add both to the
git-ignored `local.properties`:

```
LASTFM_API_KEY=your_key
LASTFM_SECRET=your_secret
```

For Codemagic, add both variables to the private `limusic_ci_readonly` environment group.
Gradle reads the pair from the build environment and the same variables reach the Xcode
build phase. Use credentials authorized for this app. A distributed app binary contains
the signing material for the Last.fm API, so keep repository, build logs and artifacts
within the intended distribution scope.

---

## Diagnostics

If the app fails to launch, open **Files → On My iPhone → Limusic → logs**:

- `boot.log` — one line per startup step, written synchronously, so a crash still names the last
  step it reached
- `app.log` — the normal log (player errors, stream resolution, network failures)
- `crash.log` — the last uncaught Kotlin or Objective-C exception; it is folded into `app.log` at
  the next launch, then removed

Use **Settings → About → Report a bug** to copy a report, then review it before posting.
For inflated durations or playback that runs past the audio, use **Settings → About →
Playback duration diagnostics** to copy or share a sanitized timing report.

The same lines also go to Apple's unified log, under the `com.simohypers.limusic` subsystem and
one category per area (`boot`, `player`, `network`, `ui`). On a Mac, connect the iPhone and run:

```bash
log stream --predicate 'subsystem == "com.simohypers.limusic"' --level debug
```

Or open **Console.app**, select the phone, and filter on that subsystem. Signed URLs, cookies and
tokens are stripped from these public entries. Review any raw files and redact account data,
signed URLs and device identifiers before sharing. On Windows or Linux, `idevicesyslog` from
libimobiledevice reads the same stream. Signal-level crashes
(segfault, watchdog kill, out of memory) do not run the exception hooks: `boot.log` is the trail
there.

---

## Credits

- [Upstream LiMusic for iOS](https://github.com/exlgame/limusic-ios) by exlgame and its contributors.
- [Limusic for Android](https://github.com/SimoHypers/limusic-android) and
  [Limusic](https://github.com/SimoHypers/limusic) by SimoHypers — the app this is a port of, and
  the source of nearly all of its code
- [SimpMusic](https://github.com/maxrave-dev/SimpMusic) by maxrave-dev and its contributors — the
  project Limusic for Android grew from
- [NewPipe](https://github.com/TeamNewPipe/NewPipe) — the PoToken minter, ported into the app

Limusic for iOS is distributed under the **GPL-3.0**, like its upstream. If you fork it or ship a
modified build, keep the source available and keep this attribution.

---

## Disclaimer

This project is not affiliated with, funded, authorized, endorsed by, or in any way associated with
YouTube, Google LLC, or any of their affiliates and subsidiaries. All trademarks and intellectual
property referenced here belong to their respective owners. Sideloading voids nothing you own, but
follow the laws and terms that apply to you.

[GPL-3.0](LICENSE)
