# Limusic iOS: six-feature implementation plan

## Current verified baseline — 14 December 2026

The owner confirms independently reviewed Codemagic build #3 artifacts at source
`e8e0c5b69aae05dac7108ff80928c286ee2122b6`, pipeline
`39ecff638c761f34c6b192dce58f895c67cff22b`: native compilation, seven Kotlin
simulator tests and two hosted Swift tests (zero failed/skipped), ARM64 iPhone build
and a 42.48 MB unsigned IPA. Xcode 26.0.1/iPhone 16e/iOS26.0 simulator. No Android
SDK installation was required. Build URL/ID and artifact SHA-256 were not supplied.

The owner then signed and sideloaded that IPA from Linux and launched it on an
**iPhone 17 Pro Max, iOS 27**. Sign-in/library loading, search, playback, skip/pause/
resume, locked-screen playback, lock-screen controls, background playback, playlists/
favourites and closing/reopening the app all passed manual baseline checks. Signing
method and exact iOS27 minor/build were not supplied. This is owner-reported physical
acceptance on that device, not a rerun by Codex or a claim of iOS16 hardware coverage.

The baseline source/main remain unchanged. No feature PR is validated by this pass.
Native test stages and dependency caching are prepared in draft PR #9; all builds
and merges still require owner approval. Next: one serial combined AirPlay+romaji
validation job, retaining separate immutable checkouts and individual results. Offline
and widgets follow independently, then a separate reviewed integration proposal.
Crossfade remains an isolated experiment; EQ/production graph changes require measured
native/physical audio feasibility. Downloads/storageStats remain disabled.

See the live [validation record and sequence](https://github.com/extremofr4n/limusic-ios/blob/ci/native-validation/NATIVE-VALIDATION-STATUS.md)
and [draft CI proposal](https://github.com/extremofr4n/limusic-ios/pull/9). The remainder
of this document is the original architecture audit: its unrun/blocker descriptions
are historical, superseded by the exact-SHA evidence above where applicable.

Audit date: 2026-12-14. Source baseline: 0faaf48297d4abf40d51fa204c8b7ffd0922ffa3.
This plan implements exactly six requested features. No feature implementation is included in this foundation change.

## Evidence and baseline

Verified by source inspection: README.md, IOS-PORT.md, Gradle module/target declarations, platform implementations, native shell, and all five workflow definitions were inspected. Architecture coverage is by module and feature call paths, not a claim that every source line was reviewed.

Executed in Cloud: repository initially clean; GitHub read access works; Debian OpenJDK 21.0.13 is installed; Gradle 9.8.1 downloaded with the wrapper's pinned SHA-256 verification and --version passed. The checkout has no installed Android SDK discovered in the standard inspected paths. Linux has no Xcode, XcodeGen or Apple SDK.

The representative :common:testAndroidHostTest attempt failed BEFORE tests/project configuration: the Gradle daemon requires Microsoft JDK 21 and its api.foojay.io download returned HTTP 403. No host tests passed. Direct Java networking initially failed DNS; forwarding inherited HTTP(S) proxy properties through the local Cloud helper fixed the wrapper download. A network-domain draft was saved during onboarding but has not made the failed request succeed in this instance. Do not change checksums, TLS verification or toolchain pins to hide this.

GitHub API reports main as default branch and repository push permission. Run listing returned no runs; workflow listing returned no registered workflows. Dispatching ios-foundation.yml at main returned HTTP 404. Reading Actions permissions returned HTTP 403, “Resource not accessible by integration.” The exact cause (fork Actions activation, workflow registration or connector authorization) is not established. The owner must inspect the fork's Actions page/settings and enable the existing workflows if necessary; retry registration/dispatch afterward. No CI success for this fork is verified. IOS-PORT.md's historical green/device claims remain unverified here.

## Repository architecture

| Area | Responsibility and integration boundary |
| --- | --- |
| settings.gradle.kts, build.gradle.kts, gradle/libs.versions.toml | Module mapping, repositories, plugins, dependency/version pins; physical core module paths differ from Gradle task names |
| core/common (:common) | Shared configuration, logging, connectivity, AudioFiles/DownloadTwins helpers; Android download-folder integration |
| core/domain (:domain) | Room entities, download state/queue, settings/repository/player contracts, platform-neutral models |
| core/data (:data) | Room/KSP database and migrations, DataStore, repositories, Koin DI, shared MediaServiceHandlerImpl and LinkAwareMediaPlayerHandler |
| core/service/ktorExt (:ktorExt) | Platform Ktor engines and content decoding, Darwin on Apple |
| core/service/kotlinYtmusicScraper (:kotlinYtmusicScraper) | YouTube API/extraction, QuickJS signature solver, platform stream capability choices |
| core/service/lyricsService (:lyricsService) | Providers, lyrics and line romanization; platform analyzers/dictionaries |
| core/service/autoEqService (:autoEqService) | AutoEq profile retrieval/models, separate from actual audio processing |
| core/service/listenTogether, discord; lastfm | Shared linked playback/rooms, Discord and scrobbling; retain existing behavior |
| core/media/media3 (:media3), media3-ui | Android ExoPlayer backend, audio processors, downloads/cache/services, video surface |
| composeApp | Shared Compose screens/themes/resources/view models; Android/iOS expect/actual bridges and native startup |
| androidApp | Android host, application/services/workers and Glance widget |
| iosApp | SwiftUI host embedding ComposeUIViewController, Info.plist and XcodeGen project; currently one app target, no WidgetKit target |
| cast-empty, crashlytics-empty | Android compatibility stubs; not AirPlay implementations |
| scripts, .github | Release/announcement tooling and CI/PR automation; no backend service required |

Primary playback path: shared view models → MediaPlayerHandler / MediaServiceHandlerImpl → MediaPlayerInterface → Android CrossfadeExoPlayerAdapter or iOS AvPlayerMediaPlayer. iOS data DI is in core/data/src/iosMain/kotlin/com/simohypers/limusic/data/di/loader/Loader.ios.kt. Compose startup and command/metadata integration are in composeApp/src/iosMain/kotlin/com/simohypers/limusic/MainViewController.kt and nowplaying/NowPlayingBridge.kt.

The iOS backend owns one AVPlayer. It resolves video IDs through StreamRepository, reuses unexpired URL metadata and pre-resolves two following entries. This is not a persistent audio cache. resolveUri accepts file:// but does not discover downloads by media ID. IosPlayback exposes the player to the video UI; a replacement backend must preserve that integration.

## Feature inventory and implementation design

Paths below are relative to the repository. Where a package prefix is stated, filenames are relative to that prefix.

### 1. Offline downloads and playback

Existing contracts: core/domain/src/commonMain/kotlin/com/simohypers/limusic/domain/mediaservice/handler/DownloadHandler.kt; data/entities/DownloadState.kt and data/model/download/DownloadProgress.kt under the same domain prefix; repository/CacheRepository.kt. Existing shared entry points: composeApp/.../viewModel/LibraryDownloader.kt, ui/component/CollectionDownloadButton.kt and ui/navigation/destination/library/DownloadsDestination.kt (all below composeApp/src/commonMain/kotlin/com/simohypers/limusic).

Android reference: core/media/media3/src/main/java/com/simohypers/limusic/media3/service/download/{DownloadUtils,MusicDownloadService,AudioFileSaver,ChunkedDataSource}.kt and repository/CacheRepositoryImpl.kt. Reuse queue/state, collection ownership and duplicate-recording semantics from DownloadTwins; do not port ExoPlayer caches or bundled ffmpeg assumptions.

iOS stubs: core/data/src/iosMain/kotlin/com/simohypers/limusic/data/mediaservice/IosDownloadHandler.kt refuses every requested ID, exposes an empty queue, and ignores removal/pause/resume. data/repository/IosCacheRepository.kt under the same iosMain package returns zero/empty data. Loader.ios.kt binds both. PlatformCapabilities.ios.kt below composeApp/src/iosMain/kotlin/com/simohypers/limusic/expect disables downloads.

Plan: implement a persistent file/manifest store keyed by stable media IDs, use background URLSession transfers with app lifecycle completion handoff, validate response/completion and supported AAC/MP4 media before atomic promotion, and publish existing Room states only after the file is usable. Reuse stream resolution with isDownloading semantics while preserving expiry/auth handling. Resolve valid local downloads BEFORE network access in AvPlayerMediaPlayer; reconcile interrupted transfers and missing/corrupt files on restart. Separate partial files, temporary streaming buffers and retained downloads. Keep sandbox-relative paths portable; mark reproducible audio as excluded from device backups. Respect collection references during deletion and avoid deleting a playing file until safe.

Native background-session callbacks may require a Swift app delegate bridge in iosApp/Limusic/LimusicApp.swift; verify Kotlin/Native delegate lifetime/threading before selecting the final boundary. Downloaded lyrics/artwork needed for offline display require explicit retained metadata, not reliance on an incidental image cache. No offline promise for unsupported video/HLS formats.

Acceptance: airplane-mode cold launch plays/seeks a downloaded song without stream resolution; album/playlist states survive restart; pause/resume/cancel/retry and interrupted background completion reconcile correctly; partial HTTP responses and disk-full never mark success; delete/shared collection ownership/twins work; expired URLs refresh online; logout leaves no leaked credentials in files/logs. Test denied network with an expired stream row, not just warm in-memory playback. Physical iPhone required for background/suspension tests.

### 2. Native AirPlay

Existing iOS surface: composeApp/src/iosMain/kotlin/com/simohypers/limusic/expect/ui/CastButton.ios.kt is a no-op; common CastButton.kt and Android actual already isolate the platform control. The current backend configures AVAudioSession category Playback in AvPlayerMediaPlayer.kt; NowPlayingBridge.kt handles interruptions and old-device-unavailable changes. There is no explicit native route picker implementation found. System-level routing may already work, but that has not been tested.

Plan: host AVRoutePickerView in the existing player control location through the iOS Compose bridge, matching existing styling/accessibility without relabeling Google Cast as AirPlay. Inspect the common control's visibility logic so a hidden Cast state does not hide the native picker. Keep Android actual unchanged. Centralize audio-session category/activation/error handling and route observation; distinguish audio routing from AVPlayer external video playback. Preserve lock-screen controls, volume policy and queue state; use system route selection rather than arbitrary AudioOutput IDs.

Acceptance: select/deselect a receiver, change tracks, background/lock, reconnect after Wi-Fi loss, route back to speaker/Bluetooth and interrupt with a call without duplicates or queue reset. Verify streaming and downloaded AAC. Check existing video behavior. Actual AirPlay receiver plus signed iPhone build required; simulator or picker visibility is insufficient.

### 3. Japanese lyrics romanization

Service prefix: core/service/lyricsService/src. commonMain/.../lyrics/romanization/{LyricsRomanizer,PlatformRomanizer,KanaRomanizer,RomanizationLanguage,RomanizationDictionaryPack}.kt already provides script dispatch, null fallback, kana rules and dictionary contracts. Android PlatformRomanizer.android.kt uses Kuromoji/IPADIC readings then KanaRomanizer, with a downloaded dictionary; inspect KuromojiDictionary and pack integrity/licensing before reuse. iOS PlatformRomanizer.ios.kt returns null for Japanese/Chinese and RomanizationDictionaryPack.ios.kt falsely needs no real pack (ready=true, immediate success by design for the current unsupported platform). Existing orchestration is core/data/src/commonMain/kotlin/com/simohypers/limusic/data/lyrics/LyricsRomanizerRepositoryImpl.kt.

Plan: compare native Japanese tokenization/transforms against an iOS-compatible morphological analyzer with redistributed dictionary. A generic kana or Latin transform is not accepted as verified contextual kanji reading. Prefer a local, offline analyzer that returns kana readings for reuse by KanaRomanizer; do not add a network lyrics service. Choose based on contextual accuracy, footprint, startup time, Kotlin/Native integration and license. Warm/cache off the UI thread, retain null/original fallback, and wire true readiness/progress if a pack is downloaded. Preserve Chinese's current behavior.

Known shared limitation: detectScript in RomanizationLanguage.kt routes all-Han lines to Chinese; Japanese lines containing only kanji need explicit song/user-language context or a conservative Japanese preference rule with regression tests. Do not silently classify every Han line as Japanese or break existing Chinese behavior.

Acceptance: curated Japanese readings with human-reviewed expected romaji, context-dependent kanji, pure-kanji lines, kana, small tsu, long vowels, mixed English/numbers, punctuation and unknown names; toggle off preserves originals and timestamps; no duplicate line; dictionary missing/corrupt/download retry remains responsive; repeated lyrics work offline. Run same shared fixtures on Android and iOS, allowing documented analyzer differences.

### 4. Native home screen widgets

Android reference: androidApp/src/main/java/com/simohypers/limusic/widget/MediaWidget.kt (Glance, shared handler state and saved queue). Reuse semantics and sanitized metadata, not Android RemoteViews/Glance/PendingIntent APIs. iosApp/project.yml currently defines only Limusic; no widget extension or App Group entitlements are present.

Plan: add a Swift WidgetKit extension target, small/medium layouts aligned with existing artwork/themes, App Group entitlement for app and extension, versioned atomic snapshot + bounded artwork files, and a narrow Kotlin-to-Swift publisher tied to shared handler state. Publish track/title/artist/artwork/playback state and permitted deep-link identifiers, never cookies or stream URLs. Reload timelines on meaningful state changes within system budgets; do not promise continuous live progress.

iOS 16 baseline uses timeline display plus deep links to the app through the existing limusic:// route (LimusicApp.swift / handleOpenUrl); it cannot offer iOS 17-style interactive playback buttons. Add AppIntent controls only behind iOS 17 availability and verify cold-process command handling, room restrictions and no accidental autoplay. Handle placeholder/privacy states and stale/missing snapshots. Signing/App Group provisioning is a device-test prerequisite; unsigned CI packaging does not validate it.

Acceptance: add/remove each size, fresh install/no queue, playing/paused/linked-device state, stale snapshots, app killed, protected/locked data and deep-link navigation on iOS 16. Test interactive controls separately on iOS 17+. Check the extension is embedded in the unsigned IPA and both targets use compatible deployment/signing settings.

### 5. Adjustable crossfade

Android reference: core/media/media3/src/main/java/com/simohypers/limusic/media3/exoplayer/CrossfadeExoPlayerAdapter.kt uses dual players and equal-power ramps. Shared settings already live in core/domain/.../manager/DataStoreManager.kt, core/data/.../dataStore/DataStoreManagerImpl.kt and composeApp/.../ui/screen/home/SettingScreen.kt / viewModel/SettingsViewModel.kt. MediaServiceHandlerImpl.kt owns event/queue policy, sleep fade and suppression. iOS AvPlayerMediaPlayer.kt carries interface state but no real crossfade; its capability remains false.

Plan after the audio gate: reuse duration/enabled/skip-album preferences and suppression rules. Use two prepared sources with equal-power envelopes, deterministic promotion/event timing and cancellable transitions. Treat master volume, sleep fade and overlap gain separately. Preserve zero-duration behavior, seek/skip/repeat/shuffle/radio/queue edits, linked playback restrictions, playback speed and local-first sources. Never advance the shared queue twice or scrobble both sides as separate starts.

Acceptance: disabled/zero behaves as baseline; duration bounds and persistence; measured overlap within documented tolerance; no clipping/abrupt discontinuities on test signals; cancellation on seek/skip/pause/queue edit; short tracks, failed/slow next stream and repeat boundaries; sleep timer and route/interruption changes during overlap; both local and streamed audio. Physical-device audio captures and CPU/memory/battery observations required.

### 6. Equalizer with presets and custom settings

Android reference: core/media/media3/src/main/java/com/simohypers/limusic/media3/audio/EqualizerAudioProcessor.kt implements ten peaking biquads, octave centers 31–16000 Hz, Q=1.41, curve + preamp and per-player state. Shared UI: composeApp/.../ui/screen/home/{EqualizerSection,EqualizerPresets}.kt; settings already persist enabled/bands/preamp. Shared MediaPlayerInterface.setEqualizer has a default no-op, which iOS currently inherits. OpenEq.ios.kt does nothing and should remain distinct from the built-in processor.

Plan after the audio gate: reuse presets/custom gains/settings and AutoEq values; implement real PCM processing with matching centers, gain/preamp conventions and validated response. AVAudioUnitEQ is a candidate, but its bandwidth/octave parameters and response must be mapped/measured, not assumed equal to Android Q. Apply processing to both crossfade sources (or the final mix where equivalent), preserve headroom, smooth live parameter changes, handle Nyquist limits/sample-rate changes and avoid allocation/locks on render callbacks. Keep the system-EQ capability false on iOS.

Acceptance: Flat/bypass identity within numerical tolerance, swept-frequency response vs Android reference, presets/custom save/restore, safe preamp on boosted curves, no click when editing, mono/stereo and output sample-rate changes, background/route recovery, both crossfade decks affected. Physical capture must prove EQ is audible and retained on AirPlay; displaying sliders is not completion.

## Audio architecture gate: AirPlay × crossfade × EQ

This is the principal technical risk and blocks final backend selection. An AVPlayer cannot simply be connected to AVAudioEngine as an AVAudioPlayerNode. Engine nodes can play decoded local PCM, but progressive YouTube streams require a bounded decoder/buffering pipeline; moving everything into an engine is substantially more than adding an EQ node.

Candidate A: retain AVPlayer for streaming/AirPlay/video, prototype dual AVPlayers for fades and MTAudioProcessingTap on supported AVPlayerItem audio tracks for EQ. Verify tap support for actual progressive AAC assets, local assets, HLS and remote/external rendering. Two player volumes do not prove sample-synchronized output or AirPlay overlap.

Candidate B: one local PCM graph with two decoder/player sources → per-source ramp → mix → EQ/preamp → output (or per-source EQ where required). Prototype buffering, seek, speed, route latency and background behavior before selecting it. Keep AVPlayer video/unsupported-format fallback with explicit capability behavior; do not silently bypass enabled effects.

Gate deliverable: short recorded decision on the relevant feature branch, measured feasibility matrix on iOS 16 and a current iOS release, one network AAC and one local AAC source, speaker/headphones/Bluetooth/AirPlay, EQ on/off and crossfade on/off. Verify rendered audio, interruption recovery and callback/event ordering. Distinguish local AirPlay audio output from receiver-side external playback: remote decoding may bypass app-local processing. Check current Apple documentation and receiver behavior before claiming otherwise.

Keep a single audio-session coordinator shared by playback and NowPlayingBridge. Changing routes can invalidate sample rate/graph format and overlap timing. Do not use category MixWithOthers merely to combine two app sources. Do not invent an unsupported direct-device routing API. If no backend meets all three features on supported routes, record the limitation and obtain an explicit product decision before declaring any feature complete.

## Milestones, branches and exit gates

1. Foundation — docs/development-foundation: this audit + persistent instructions; resolve Cloud Java/SDK access and fork Actions availability. No feature code. Exit: record a fresh baseline foundation run and unsigned Debug IPA run at an exact SHA, or explicitly retain the external blocker.
2. Romaji — feat/ios-romaji: analyzer/license decision, fixtures and real iOS actual; independent of audio work.
3. Offline — feat/ios-offline: persistent transfers/store/recovery/local-first playback; foundation for decoded local-source audio tests.
4. AirPlay — feat/ios-airplay: native picker, session/route ownership and physical baseline; include the focused audio gate findings before selecting later backend work.
5. Widgets — feat/ios-widgets: extension/snapshot/deep links/iOS 16 fallback; can follow the stable shared playback bridge independently of DSP.
6. Crossfade — feat/ios-crossfade: chosen audio-source/mixer infrastructure plus transitions, regression evidence for AirPlay. Any required audio foundation belongs explicitly in this PR's scope, not an unrelated seventh feature.
7. Equalizer — feat/ios-equalizer: reuse the proven graph, presets/custom processing and measured response. Re-test full routing/crossfade matrix before enabling the capability.

Each feature gets a separate PR based on main after its dependencies merge. Claude Code independently reviews each PR. Include changed paths, decision rationale, CI URLs for the exact head, executed tests/device matrix and remaining limitations. Do not mark milestone checkboxes complete based on a plan or historical claims.

## CI review and build blockers

- ios-foundation.yml: workflow_dispatch only, macos-15, Temurin 21, Android SDK path, Apple device/simulator klib compilation across shared modules and composeApp. It does NOT run tests, link an app, launch a simulator or prove audio behavior. Header comments describing a nonexistent shell/four modules are stale.
- ios-ipa.yml: workflow_dispatch only, macos-15-intel, XcodeGen, unsigned device app packaging. Debug is the initial gate. Release prelinks with 10 GB heap, two workers and limusic.leanReleaseLink=true; iosApp/project.yml's build phase uses 6 GB and matching lean flag. Whether the prelinked output is reused must be verified in logs. Historical release OOM is documented, not reproduced here.
- Release flag skips DevirtualizationAnalysis and RemoveRedundantCallsToStaticInitializersPhase in composeApp/build.gradle.kts. Preserve this baseline until a separate measured reason supports change. Do not infer the Release configuration passes.
- Both workflows install Temurin while gradle/gradle-daemon-jvm.properties explicitly requires MICROSOFT 21; auto-download access can still be required. Both need SDK platform 37 although neither explicitly provisions it. Runner images/Xcode versions and current plugin availability must be checked in real run logs.
- Dependency pins include AGP 9.4.1, Kotlin 2.4.20 and Gradle 9.8.1. Google/Maven Central/Plugin Portal/JitPack/JogAmp/raw GitHub and Kotlin/Native toolchain downloads are relevant destinations. No dependency/plugin mismatch has been diagnosed because configuration has not completed.
- android-release.yml builds/signs tagged releases and requires signing credentials even for its dry-run path. Do not use it as a secret-free debug regression gate or trigger it for this audit. Use local :androidApp:assembleDebug and affected module host tests once SDK/toolchain access works; list task names first to confirm them.
- pr-gate.yml uses pull_request_target metadata only, exemptions for owner/member/collaborator/bot, accepted/triaged issue checks and two-PR/size constraints. Preserve its no-PR-code-execution property. needs-info.yml handles issue lifecycle; it is not a build gate.
- No automatic PR iOS compile trigger exists. Use existing manual workflows on each branch and attach evidence; any later trigger adjustment needs an explicit scoped CI change.
- README/IOS-PORT include upstream repository links, old runner/memory descriptions and past verification statements. The current files/workflow bodies control planning; don't rewrite unrelated history during this task.

## Validation protocol and remaining external actions

Required baseline commands after toolchain/SDK access is restored:

```sh
# Cloud only: invoke wrapper through the prepared proxy helper if needed.
python3 /workspace/.setup/limusic-gradle.py --version
python3 /workspace/.setup/limusic-gradle.py --no-daemon --max-workers=2 :common:testAndroidHostTest
# Discover available tasks before choosing further host tests.
./gradlew :composeApp:tasks --all
# On macOS, use the existing workflow task lists for both Apple targets.
gh workflow run ios-foundation.yml --ref <branch>
gh workflow run ios-ipa.yml --ref <branch> -f configuration=Debug
```

These are intended next checks, not passing results. Run affected module suites (including :lyricsService:testAndroid where exposed), :composeApp:testAndroidHostTest and Android debug assembly after confirming task names. Provider tests may use live network; isolate deterministic feature fixtures and report external-service failures separately.

Before feature merge: compare the existing three player styles/themes, account/library/lyrics behavior, queue/scrobbling, linked playback, lock-screen controls and background/interruption handling. Compile Android and both Apple targets. Use simulator checks for lifecycle/UI where meaningful; use physical iOS 16 hardware (or explicitly report absence), a current iPhone and an AirPlay receiver for audio/widget acceptance. Signed extension entitlement tests require user-controlled provisioning, never secrets in source.

External blockers now: enable/authorize fork Actions registration/dispatch as needed, apply required Cloud network configuration and complete Microsoft JDK/Android SDK setup, and provide macOS CI plus signed-device testing access. No feature is accepted and no current build/test baseline is green.
