# Limusic iOS fork instructions

## Scope and compatibility

- This personal fork is extremofr4n/limusic-ios. The authorized feature scope is exactly: offline downloads/playback, native AirPlay, Japanese romaji, iOS home screen widgets, adjustable crossfade, and equalizer presets/custom settings.
- Read README.md, IOS-PORT.md and ROADMAP.md before architectural changes. Historical build/device claims in those documents are not current verification.
- Preserve existing Compose UI, themes, translations, player styles, queue behavior, library, authentication, lyrics, background playback and remote controls. Reuse shared logic and Android behavior wherever practical.
- Maintain iOS 16 deployment compatibility. Guard newer APIs and supply usable iOS 16 fallbacks. Preserve Android builds and behavior; keep Apple APIs in platform source sets or Swift targets.
- Preserve LICENSE (GPL-3.0) and upstream attribution. Review licensing and redistribution terms before adding libraries or dictionaries.
- Do not add unrelated capabilities (Chinese romanization, PiP, CarPlay, backup/restore, normalization, casting protocols or distribution changes).

## Development and review

- Use the existing isolated checkout. Do not create worktrees unless requested.
- Use a separate branch and PR for each feature. Foundation work belongs on docs/development-foundation; use feat/ios-offline, feat/ios-airplay, feat/ios-romaji, feat/ios-widgets, feat/ios-crossfade and feat/ios-equalizer.
- Base new branches on the verified current default branch (currently main), incorporating merged dependencies. CONTRIBUTING.md contains inherited Android dev/master instructions; the owner's fork-specific instructions take precedence.
- Keep commits and PRs scoped. Include relevant tests, limitations, migration/rollback notes and AI authorship disclosure. Claude Code independently reviews changes: provide a concrete review checklist and resolve findings before merge. Do not claim that review has occurred unless it has.
- Never automatically merge or publish releases. Preserve user edits. Never commit credentials, signing files, tokens, cookies, signed stream URLs, local.properties or raw credential-bearing logs.
- Use existing ios-foundation.yml and ios-ipa.yml workflows for Apple compilation. Record exact commit, run URL, configuration and outcome. Dispatch against the feature branch after pushing it; a default-branch run does not validate feature code.
- The inherited PR gate may close outside-contributor PRs without accepted/triaged issues. Inspect actual author association and fork policy; do not disable the gate or invent issue approvals.

## Architecture and implementation

- Shared contracts/models belong in core/domain; data persistence, repositories, DI and playback orchestration in core/data; feature UI/view models in composeApp. Native app/extension targets belong in iosApp.
- Respect DownloadHandler, MediaPlayerInterface, MediaPlayerHandler, Room and DataStore contracts. Android Media3 implementations are behavioral references, not directly reusable Apple libraries.
- Keep one authority for queue position, playback events and audio-session policy. Preserve NowPlayingBridge, Listen Together constraints, sleep fade, playback speed, shuffle/repeat and video integration.
- AirPlay route selection must use Apple's route picker. Do not emulate it with Android output IDs or Google Cast.
- Crossfade/EQ require the ROADMAP audio architecture gate. Do not promise that two AVPlayers, AVAudioEngine, AVPlayer audio taps or remote AirPlay rendering compose correctly without measurements on supported devices.
- Reuse existing UI/settings/presets and dictionary/romanization pipelines. Enable capability flags only after the complete feature works.
- Widgets use a minimal sanitized App Group snapshot, not shared live database access or embedded credentials. Newer interactive controls require availability checks.

## Validation and evidence

- Distinguish source inspection, executed passing checks, failed checks, unrun checks and assumptions. Zero tests is not a pass.
- On Linux, do not claim Apple compilation, simulator launch, audio quality or AirPlay/device success. macOS CI verifies compilation; a signed physical-iPhone build verifies background audio, routes, lock screen and widget lifecycle.
- Current Cloud helper: python3 /workspace/.setup/limusic-gradle.py forwards inherited proxy settings. It is local environment tooling, not a repository dependency. Keep TLS and Gradle checksum verification enabled.
- Baseline e8e0c5b/pipeline 39ecff6 now passed native compile, 7 Kotlin simulator tests, 2 hosted Swift tests and unsigned device IPA in Codemagic; the owner also passed baseline manual checks on iPhone 17 Pro Max/iOS 27 after Linux signing/sideloading. Preserve that source/UI/behavior. This does not validate feature PRs or iOS16 devices. The CI proposal uses JDK21 and disables Android SDK auto-download for iOS-only work; do not lower production compileSdk=37. See ROADMAP.md and draft PR #9 for exact evidence and prepared stages. No new build/merge without owner approval.
- Run affected shared/Android tests and relevant Apple compile gates. Confirm task names through Gradle when configuration works. Capture baseline failures separately from regressions.
- Update ROADMAP.md evidence and acceptance status per feature. Document known route-specific limitations explicitly; do not silently disable advertised functionality.
