# LiMusic iOS fork — account/session handoff

This document is the entry point for a new Codex session with NO conversation history.
Repository: https://github.com/extremofr4n/limusic-ios . Read this before acting.
This handoff branch is based on the latest offline feature source; it is NOT main.

## Non-negotiable instructions

- Implement exactly six features: (1) offline downloads/playback, (2) native AirPlay,
  (3) Japanese Hepburn-style romaji, (4) native iOS home screen widgets,
  (5) adjustable crossfade, (6) equalizer with presets and custom settings.
- Preserve existing UI, themes, settings, streaming, background audio, lock-screen
  commands, library/authentication and Android behavior. Maintain iOS 16; guard newer
  APIs. Reuse shared/Android implementations where practical. Preserve GPL-3.0 and
  all attribution. No unrelated features or credentials/signing data in source/logs.
- Keep separate feature branches and draft PRs. Claude Code independently reviews;
  user also supplies independent ChatGPT findings. Do NOT merge any PR without
  explicit owner approval. Do NOT change repository-wide security permissions.
- Do NOT launch duplicate macOS builds, cancel existing attempts, disable assertions
  or mask checks with continue-on-error. Check current run status before any future
  dispatch. No build dispatch was made during this handoff.
- Keep downloads/storageStats capability flags FALSE until Apple compilation and
  physical-device acceptance pass. Do not equate Linux tests, skipped jobs or an
  API-supported design with native success.
- Use existing isolated checkout; no worktree unless requested. Preserve user edits.
  The baseline branch must remain unchanged unless a separately reviewed proposal
  is explicitly approved. This handoff changes documentation only.

## Current repository and PR state (verified against GitHub)

All six PRs below are OPEN and DRAFT, none merged. Local/remote source heads matched
at handoff inspection; there were no tracked or untracked changes to rescue.
The local `work` branch is identical to origin/main, not unpushed feature work.

| PR | Branch | Full source HEAD | Base |
| --- | --- | --- | --- |
| [#1 foundation](https://github.com/extremofr4n/limusic-ios/pull/1) | docs/development-foundation | ea678e3446b663d05b807c5ec2271e4c003d8778 | main |
| [#2 baseline](https://github.com/extremofr4n/limusic-ios/pull/2) | fix/ios-baseline | e8e0c5b69aae05dac7108ff80928c286ee2122b6 | main |
| [#3 AirPlay](https://github.com/extremofr4n/limusic-ios/pull/3) | feature/airplay | 4c909cdce0007d4f4cc04c25af3e46b49d94088b | fix/ios-baseline |
| [#4 Japanese](https://github.com/extremofr4n/limusic-ios/pull/4) | feature/japanese-romanization | 2a470cb511735ce7a8d0e859938b7fdb36715757 | fix/ios-baseline |
| [#5 offline](https://github.com/extremofr4n/limusic-ios/pull/5) | feature/offline-downloads | ec8ad1d652e2fce2295cc9e65b81fe32dc9f1392 | fix/ios-baseline |
| [#6 CI recovery](https://github.com/extremofr4n/limusic-ios/pull/6) | ci/recover-baseline | 5d844ece716b85a61ac20f99d6a44560f6ff41c1 | fix/ios-baseline |

Additional refs: main = 0faaf48297d4abf40d51fa204c8b7ffd0922ffa3;
ci/ios-baseline-arm64 = 89cef80e11e190b08510a9a8a0c057b6f575073c (earlier runner trial,
no PR, do not treat as a successful build). docs/account-handoff contains THIS file
on top of ec8ad1d. Its documentation commit is discoverable with `git log -1`;
the table deliberately records source heads before the handoff documentation commit.

To resume from GitHub:

```sh
git clone https://github.com/extremofr4n/limusic-ios.git
cd limusic-ios
git fetch origin
git switch --track origin/docs/account-handoff
# Read HANDOFF.md, then switch to the task's actual feature branch, not main:
git switch --track origin/feature/offline-downloads
```

If already checked out, inspect `git status` first. Do not reset user work. Check
current remote/PR heads: tables and run status are historical observations, not live
readiness. Review branch-specific docs using `git show origin/BRANCH:FILE` when
not present in your active checkout. Do not combine feature source by accident.

## Architecture and documentation map

Read README.md and IOS-PORT.md, but their historical green/device/runner statements
are NOT validation of this fork. settings.gradle.kts maps physical core paths to
Gradle task names. core/common holds shared utilities; core/domain models/contracts;
core/data Room/KSP, DataStore, repositories, Koin DI and shared playback orchestration.
core/service contains lyricsService, ktorExt, YouTube scraper, AutoEq and linked
playback services. Android uses core/media/media3 ExoPlayer/audio processors/downloads.
composeApp is shared Compose UI with platform actuals; iosApp is SwiftUI + XcodeGen.

Branch-specific docs:
- docs/development-foundation: AGENTS.md and ROADMAP.md (persistent scope, architecture,
  all six feature paths, milestones and acceptance gates). They are NOT on main yet.
- fix/ios-baseline: BASELINE.md; JDK selection and initial runner investigation.
- feature/airplay: AIRPLAY.md.
- feature/japanese-romanization: JAPANESE-ROMANIZATION.md.
- feature/offline-downloads: OFFLINE-DOWNLOADS.md, OFFLINE-VALIDATION.md,
  INTEGRATION-PLAN.md. The latter covers all six features, merge order and conflicts.
- ci/recover-baseline: CI-RECOVERY.md, scripts/test-pr-gate.mjs.

## What is implemented versus accepted

No feature is accepted/production-proven on iOS. No native compile/test or IPA build
has succeeded in this work. Main and the baseline ref remain unchanged.

### Baseline / CI

PR #2 removes generated Microsoft-only Gradle daemon criteria. CI selects Temurin 21;
module Java 21 toolchains remain. Debug IPA trial uses macos-15 ARM64, Release retains
Intel/large heap and lean link settings. Native caches include host architecture.
Do not silently remove Release flags or downgrade repository dependency pins.

PR #6 proposes read-only pull_request metadata validation; no checkout, PR code
execution, comments, closing or approval. contents:none, pull-requests:read,
issues:read. Owner/member/collaborator/bot exemptions remain. Contributors keep
original limits: max two open PRs total (drafts count), >400 changed lines requires
accepted issue; otherwise accepted or p0/p1/p2 issue. No security settings changed.
Each compile/IPA attempt has run-ID-specific concurrency and cancel-in-progress=false;
feature branches carry those settings too. Normal compile/test paths remain intact.

### AirPlay (#3)

AVRoutePickerView in the existing player output sheet; native touch/accessibility,
audio preference, theme tint converted to sRGB, no duplicated generic iOS output row.
No second player or Google Cast state. Existing AVAudioSession Playback category,
background mode, NowPlayingBridge commands and headphone-loss pause remain intact.
Native tests are configured to run on selected ARM64 simulator/main thread but have
NOT executed. Picker presentation/VoiceOver/tints/audio/route/call safety need Apple
and signed-device validation. No AirPlay success claim.

### Japanese (#4)

Offline ja_JP CFStringTokenizer Latin readings with shared kana conversion; Android
retains Kuromoji/IPADIC. Small-kana/Hepburn fixes include matcha and shin'ya. Native
word joining preserves original gaps/punctuation/English/emoji and adds readable
boundaries. Standalone token particles after Japanese text map は/へ/を to wa/e/o;
this is not a full POS parser. Native fixtures now assert spaces and contextual
phrases, not space-stripped output. On iOS both-language/all-Han selection falls back
to supported Japanese; Android retains Chinese precedence. Original timed lyric
models/timestamps are not rewritten. Native accuracy/creative kanji/name readings
are UNVERIFIED. Do not adjust expected readings merely to make CI pass.

### Offline (#5)

Stable background URLSession with serial background delegate; handler/cache/store
I/O off main; streaming SHA-256 receipts and atomic promotion; exact length/HTTP 200/
playable audio/finite duration checks. Library deletion keeps a verified playback
hard link until player stop/clear/replacement/release; crash lease cleanup at startup.
4 GiB conservative store budget, 512 MiB audio max, 512 MiB free reserve, 2 MiB artwork;
reservations/partials/leases count. Generated media root excluded from iOS backup.
Room collection ownership, shared quality/AAC resolution and existing UI contracts
reused. Optional lyrics retain existing timestamp/cache behavior; public artwork
sidecars use Coil interception with local lookup and original-request fallback.

Restoration uses WAITING/RESTORING/READY/FAILED controller. Failed inventory/timeout
(30s)/reconciliation keeps creation closed and exposes localized restorationFailed
queue state + Resume row even with zero tasks. Resume directly schedules a fresh
metadata cycle AFTER inventory/reconciliation, not via a progress event. Concurrent
recovery coalesces. Requests recheck readiness/ownership before enqueue. Metadata
components have at most 3 tries/cycle, 2s/10s backoff and 20s fetch timeouts; successful
work reused; deletion cancels; explicit Resume/new process can retry exhausted work.
Flags downloads/storageStats remain false. Native bindings, Room/UI integration,
full-frame corruption detection, OS background behavior and real playback unverified.

### Widgets / crossfade / EQ

NOT started. No widget branch, extension, App Group entitlement, Swift widget source
or widget PR exists. No crossfade/EQ implementation branches exist. These tasks must
start independently from unchanged baseline when authorized by the task below.

## CI blockers: exact evidence

- Runs 49342432661 (AirPlay) and 49341917074 (Japanese) failed allocation. Jobs have
  runner_id 0, no runner, zero steps. Annotation: “The job was not acquired by Runner
  of type hosted even after multiple attempts”, plus ARM64 capacity notice.
- Exactly one isolated minimal baseline probe was launched after checking no active
  attempts: https://github.com/extremofr4n/limusic-ios/actions/runs/49362600203 at
  768c1ce. After 15 minutes: workflow failure/job cancelled, runner_id 0, zero steps,
  same allocation/capacity annotations. Not a compiler failure or manual cancellation.
- Intel and ARM64 labels are valid per official runner-images; both failed allocation.
  Switching CPU did not establish capacity. No native compile/IPA success exists.
- Owner supplied exact PR-gate startup annotation: “GitHub restricts
  pull_request_target on public repositories by default. To allow the event trigger,
  configure an Actions policy.” Settings: allow all actions/reusable workflows;
  full-SHA requirement off; default token reads contents/packages; PR create/approve
  disabled. These were NOT changed. Actions settings/inventory API access returned
  403 Resource not accessible by integration despite repo API reporting admin/push.
- PR #6 replaces the blocked event with read-only pull_request. Because it is unmerged,
  inspect the actual workflow/ref before assuming rollout. At handoff, newer gate
  run 49370426078 at 5d844ec is SKIPPED (gate job skipped, no steps), consistent with
  owner exemption; that is NOT contributor validation execution or a native pass.
- Original/proposed workflow YAML passes actionlint. Policy restrictions are separate
  from YAML validity. Do not diagnose missing accepted issues as zero-job startup cause.

## Executed tests (historical results checked in local XML/logs)

- Latest offline Linux/JVM suite: :common:testAndroidHostTest --tests '*Offline*Test*'
  PASSED: 15 tests, 0 failures/errors/skips; 8 Gradle tasks (6 executed).
  OfflineTransferPolicyTest 5 + OfflineRecoveryTest 5 +
  OfflineRestorationControllerTest 5. Covers admission/quota/ownership, retry bounds,
  cancellation, no duplicate requests, failure/retry barrier and explicit Resume.
- Japanese shared suite: :lyricsService:testAndroidHostTest filtered to
  JapaneseRomanizationTest passed 4 tests after spacing review (prior run had 3).
  This is shared/Android behavior, NOT native kanji accuracy.
- Baseline common suite earlier passed 10 tests. Do not add old counts to current
  filtered suite counts and present a fictional combined execution.
- ci/recover-baseline: node scripts/test-pr-gate.mjs PASSED 10 fixtures against actual
  job condition + inline script, including OWNER with six drafts. Live API confirmed
  PRs #1–#6 are draft with OWNER association. No write APIs exist in fixture mocks.
- Checksum-verified actionlint 1.7.12 passes all 5 workflows. Shellcheck/pyflakes were
  unavailable and were not run. Diff whitespace and changed strings XML validation pass.
- Broader Compose/Android compilation previously blocked by HTTP 403 JitPack/JogAmp
  PipePipe/BravePipe dependency downloads. Do not remove extractors or pins to bypass.
- NO native unit tests, simulator execution, signed-iPhone tests or complete app/IPA
  build passed. Added iosTest fixtures are unexecuted, including scripted inventory,
  receipt integrity, backup flags and independent lease cleanup. A scripted relaunch
  fixture is not a real OS process-kill test.

## Environment bootstrap (nothing in /tmp or /workspace/.setup is assumed retained)

Use a FULL supported JDK 21, not just a runtime. The original Debian Java 21 lacked
javac. Installed here: checksum-verified official Temurin 21.0.13.1+2 at
/workspace/.toolchains/jdk-21.0.13.1+2 . Future machine may use another supported full
21 patch; CI uses actions/setup-java Temurin 21. Verify java AND javac.

Use official Android tools and SDK licenses: compile SDK platform android-37.0
(revision 2 here), Build-Tools 36.0.0 used by Gradle (37.0.0/platform-tools also
installed). sdkmanager 'platforms;android-37' was not found with the current tools;
AGP provisioned 'android-37.0'. Do not change project compileSdk to work around setup.
Paths on this machine: /workspace/android-sdk and /workspace/.android . Set
ANDROID_USER_HOME to a writable path to avoid read-only home configuration errors.

Wrapper pins Gradle 9.8.1 and SHA-256
`dce76f55f8e251a3a1f130eb120f30b3d271de2b76c9b0729d316b5a1b6dc01f`.
Preserve TLS/signature/checksum verification. Repository pins include Kotlin 2.4.20
and AGP 9.4.1; inspect actual manifests, do not substitute versions from memory.

Cloud Java did not honor inherited HTTP(S) proxy env automatically. Recreate this
non-secret helper OUTSIDE the checkout as /workspace/.setup/limusic-gradle.py:

```python
import os, subprocess, sys
from urllib.parse import urlparse
args = []
for scheme in ('http', 'https'):
    value = os.environ.get(scheme.upper() + '_PROXY') or os.environ.get(scheme + '_proxy')
    if value:
        proxy = urlparse(value)
        if proxy.username or proxy.password:
            raise SystemExit('Use supported Java authentication configuration; never print credentials.')
        args += [f'-D{scheme}.proxyHost={proxy.hostname}', f'-D{scheme}.proxyPort={proxy.port or 80}']
os.chdir(os.environ.get('LIMUSIC_REPO', '/workspace/limusic-ios'))
os.environ.setdefault('GRADLE_USER_HOME', '/workspace/.gradle')
sys.exit(subprocess.call(['./gradlew', *args, *sys.argv[1:]]))
```

Example Linux test invocation after installing the full JDK/SDK and helper:

```sh
export JAVA_HOME=/workspace/.toolchains/jdk-21.0.13.1+2
export ANDROID_HOME=/workspace/android-sdk
export ANDROID_USER_HOME=/workspace/.android
# Only on this managed Cloud when the system Java store contains its proxy CA:
export JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts
python3 /workspace/.setup/limusic-gradle.py --no-daemon --no-configuration-cache \
  --max-workers=2 '-Dorg.gradle.jvmargs=-Xmx4g -XX:+UseParallelGC' \
  :common:testAndroidHostTest --tests '*Offline*Test*'
```

Temurin's bundled trust store lacked the managed proxy CA; use supported system
trust configuration, not -k or disabled verification. Network requirements include
Google/Maven/Gradle/Kotlin/Native downloads, JitPack and JogAmp. An onboarding draft
had domain additions, but they were not active in the runtime; new account must
inspect its own environment settings. Do not assume the old Cloud config migrated.
GitHub authentication can be supplied by platform HTTPS Git proxy; test
`git ls-remote origin HEAD` before asking for credentials. Do not dump environment
values or credential files. Last.fm keys are optional; signing is unnecessary for
unsigned compile artifacts, required for real device/App Groups.

For lint, install official actionlint 1.7.12 linux_amd64 release from
https://github.com/rhysd/actionlint/releases/tag/v1.7.12 , verify archive SHA-256
against the official checksums file before extracting to a writable tools directory.
Run `actionlint -shellcheck= -pyflakes= .github/workflows/*.yml` and report those two
integrations as unrun. /usr/bin/go on this machine was not the Go compiler, so
`go install` failed; do not rely on it. Node 24 was available for gate fixtures.

macOS needs Xcode 16+, XcodeGen, full JDK 21 and Android SDK even for Apple tasks.
Use existing workflows; compile both Apple targets, execute simulator tests and
inspect an actual artifact before claiming baseline readiness. Physical iOS 16/current
iPhone + receiver/signing required for real lifecycle/audio/widget acceptance.

## Latest interrupted work: resume here, not from assumptions

The owner asked for the following BEFORE switching accounts. The last turn only
inspected code; it wrote NO changes, started NO widget branch and dispatched NO CI.

### A. Finish PR #5 independent review

1. Document request durability precisely. Current deferredRequests map holds requests
   made while restoration is FAILED IN MEMORY ONLY. They are keyed by ID, no network
   starts, and Resume retries them. They are lost on process death before storage
   recovery; do not promise persistence for that interval. Existing durable Room
   PREPARING/DOWNLOADING rows are read during successful recovery, and active/restored
   task IDs and receipts suppress duplicate resolution/creation.
2. Important audit finding, NOT FIXED: downloadTracks currently inserts the batch,
   then marks PREPARING one song at a time immediately before its sequential network
   resolution. A process kill can lose intent for later, not-yet-prepared songs.
   Reconciliation can also reset untracked PREPARING IDs. Investigate persisting the
   whole eligible batch before resolving and tracking all queued generations so
   reconciliation preserves them. Define an explicit durable acknowledgement point;
   do not claim a guarantee before a Room transaction succeeds. Preserve collection
   keptVideoIds ownership and the restoration barrier. Add deterministic crash/batch
   fixtures; test real Room/native relaunch later. This is a suspected gap from source
   inspection, not an executed failing test.
3. Audit UIApplicationDelegate completion registration ordering. Current
   IosBackgroundDownloads.receiveEvents queues callback registration on an I/O worker;
   URLSessionDidFinishEventsForBackgroundURLSession drains current completions and
   posts them to main. If drain arrives BEFORE registration, the empty drain is lost
   and a later callback may never be invoked. NOT FIXED OR TESTED YET. Preserve the
   exported Swift completion protocol and once-on-main guard, but introduce a tested
   event/registration latch or generation-aware coordinator. Test BOTH registration-
   before-drain and drain-before-registration, repeated notifications and independent
   sessions/cycles; avoid firing a new cycle from stale drain state. Do not infer real
   iOS ordering from deterministic fixtures. No second session/player or force-resume.
4. Keep restoration controller, safety barriers, metadata retry policy and false flags.
   Update OFFLINE-DOWNLOADS/VALIDATION and PR body with verified versus unverified results.

### B. Start NEW independent widgets branch AFTER the offline review

Use `git switch -c feature/ios-widgets origin/fix/ios-baseline` (or another clearly
named NEW branch), never branch from offline/AirPlay/Japanese/handoff. Baseline must
remain e8e0c5b unless separately approved. Create a separate DRAFT widget PR stacked
against that baseline. Do not merge any PR or dispatch duplicate macOS builds.

Requirements: WidgetKit + SwiftUI, iOS 16, useful small/medium Now Playing display,
artwork/title/artist and app-opening actions; preserve LiMusic appearance/settings;
read a sanitized/versioned/atomic App Group snapshot, NEVER live Room. No stream
URLs, cookies, credentials, queue/account/history/private playback payloads. Treat
home-screen metadata as privacy-sensitive, minimize it and support redaction/stale
states; only the requested display information should cross the bridge. Placeholder/
offline artwork and missing/corrupt snapshot fallback. On iOS 16 use deep links/open-
app actions, not interactive playback controls. Guard any iOS 17+ interaction APIs.
Publish from the existing MediaPlayerHandler/NowPlayingBridge, never a second player.
Document matching app/extension App Group entitlements and real signing/provisioning;
unsigned CI does not prove App Group access. Keep Android actuals/behavior unchanged.
Add deterministic shared snapshot/expiry/privacy tests and native widget/bridge fixtures
where possible; report execution separately from blocked Apple/device tests.

Inspected integration points for widget preparation (NO edits made):
- iosApp/project.yml defines only Limusic app, no widget extension/entitlements yet.
- iosApp/Limusic/LimusicApp.swift baseline hosts Compose/onOpenURL. Offline branch
  additionally has DownloadAppDelegate; widgets must not overwrite that on integration.
- composeApp/src/iosMain/.../nowplaying/NowPlayingBridge.kt observes existing handler
  state; publish computes title, artist and isPlaying. refreshArtwork loads UIImage,
  guards stale URLs and then republishes. Reuse that data/lifecycle without exporting
  remote artwork/stream/auth URLs to the widget; write bounded local artwork instead.
- composeApp/src/iosMain/.../MainViewController.kt exposes Swift bridge functions and
  handles limusic:// links after startup. Widget open-app action must use a supported,
  tested route and not inject unrecognized playback commands or autostart music.
- Read INTEGRATION-PLAN.md for delegate, App Group, offline artwork and DSP conflicts.

### C. Validation and communication

Run affected deterministic Linux suites and gate lint/fixtures. Native Kotlin/Swift/
WidgetKit requires macOS; actual extension entitlements/background behavior/receiver
and iOS 16 acceptance require signed physical devices. Keep all PRs draft. Record
exact source SHA/run URL/test counts, no native-success claims. Do not launch macOS
attempts just to create activity while allocation is failing. If owner later authorizes
an attempt, inspect current runs and dispatch ONE relevant existing workflow.

## What is not transferred by switching accounts

No /tmp logs, ignored builds, JDK/SDK/tool binaries, proxy helper, caches, GitHub token,
Cloud draft/snapshot or live session/process is assumed available. Everything needed
to understand code/state is on GitHub in the branches/PRs above and this document;
recreate tools with the instructions here. Historical test results are recorded, not
new test runs performed during handoff. No credentials were copied into this file.
