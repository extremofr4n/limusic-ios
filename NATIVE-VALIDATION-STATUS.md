# Native validation status and approved-build sequence

## First successful baseline — 14 December 2026

The owner confirms Codemagic build **#3** succeeded and that downloaded validation
artifacts were independently reviewed by ChatGPT. This Codex session has **not**
re-opened those artifacts or rerun that build. The evidence source is explicitly
recorded in [the machine-readable record](ci/apple/evidence/baseline-39ecff6.json).

| Field | Confirmed result |
| --- | --- |
| Application source | e8e0c5b69aae05dac7108ff80928c286ee2122b6 |
| Pipeline | 39ecff638c761f34c6b192dce58f895c67cff22b |
| Kotlin/Native compilation | Successful |
| Kotlin simulator tests | 7 passed, zero failed/skipped |
| Hosted Swift XCTest | 2 passed, zero failed/skipped |
| Device build | ARM64 iPhone build successful |
| Artifact | Limusic-unsigned.ipa, reported 42.48 MB; owner retained the file |
| Tools/runtime | Xcode 26.0.1; iPhone 16e simulator; iOS 26.0 |
| Android SDK installation | Not required |

The owner subsequently signed and sideloaded the baseline IPA from Linux and passed
manual acceptance on **iPhone 17 Pro Max, iOS 27**: sign-in/library loading, search,
playback, skip/pause/resume, locked-screen playback, lock-screen media controls,
background playback, playlists/favourites and closing/reopening the application.
This is owner-reported physical validation of that baseline/device. Exact iOS minor/
build and signing method were not supplied; no claim of iOS16 hardware coverage.

The build URL/ID, exact artifact bytes and SHA-256 were not supplied. Do not invent
those identifiers or a public download link. Keep the original test/manifest/IPA
artifacts because provider retention is finite. This establishes a native **baseline**,
not compatibility across all iPhones, an iOS 16 runtime pass, Release validation
or acceptance of any feature PR. The separate owner-reported signed/device result
is scoped to the device/checks listed above. Prior GitHub allocation failures remain
infrastructure evidence, not compiler failures or evidence against this Codemagic run.

## Prepared feature stages — NOT executed or authorized to launch

All use the working JDK21/Xcode26.0/M2 Codemagic configuration, authenticated fail-closed
API guard, no Android SDK installs, fixed source SHAs, common native tests, hosted Swift
smoke tests and unsigned IPA packaging gated by real test results. Each is manual,
independent, with no merge into baseline/main. The new stage/caching changes themselves
have only Linux/static validation; the successful baseline did not test this revision.

| Order / workflow | Source / PR | Additional native gates |
| --- | --- | --- |
| **1 airplay-native** | 4c909cdce0007d4f4cc04c25af3e46b49d94088b / #3 | AudioRoutePickerTest: two real UIKit/theme conversion tests; selected simulator UDID passed to the feature's existing test runner. |
| **2 romaji-native** | 2a470cb511735ce7a8d0e859938b7fdb36715757 / #4 | JapaneseRomanizationTest (four shared fixtures) and JapaneseNativeReadingTest (three Apple lexicon fixtures). Require the actual suites, spacing, particles, contextual kanji/kana/mixed text; never weaken readings to make Apple CI green. |
| **3 offline-native** | 2c2f92702f842df566b3d685313bb68aabfd4208 / #5 | IosOfflineStoreTest (five), IosRestoreInventoryTest (two); compile/run the existing 19 shared recovery/policy/controller JVM fixtures on Native via a CI-only iosTest copy; one extra hosted Swift DownloadCompletion once-on-main fixture. Downloads/storageStats remain false. |
| **4 widgets-native** | 9f995bfb949f57ae62687b894c5ec7801842ba0c / #7 | Foundation snapshot/reload/mailbox checks, UIKit artwork XCTest, app+WidgetKit extension compilation; optional IPA verifies extension embedding. |

Expected minimum common native counts are seven for baseline/AirPlay/romaji/widgets,
and 26 for offline (seven plus the reused 19). Hosted Swift minima are two except
offline/widgets, which require three. These are **future admission requirements**,
not passing results. Native XML is checked for each named feature suite; skipped,
failed, missing or empty test evidence cannot be hidden by unrelated passing tests.

Feature workflows default `LIMUSIC_PACKAGE_IPA=false` to obtain the first test artifact
without a second device app link. Baseline retains its successful `true` default.
After approval, set the feature variable true for a run that needs a device IPA;
packaging still occurs only after its tests pass. Device app linking must pass before
feature acceptance even if the first simulator-only run succeeds. No signing keys,
App Store credentials, capability flags or settings changes are introduced.

**Recommended next build:** request approval for **one airplay-romaji-native run**,
from this updated ci/native-validation branch. It allocates one M2, prepares native
tools once, then validates separate AirPlay and romaji checkouts serially, without
combining feature code. Each has its own XML/xcresult/logs/manifest directory.
batch-status.json records passed/failed/not_run and elapsed time per stage. Fail fast:
if AirPlay fails, romaji stays not_run; failure is never masked. No IPA packaging in
this batch. Common tests run for each source; no cached test result is reused.
The 90-minute cap is retained; combined native duration is not yet measured. If it
cannot fit, use the individual workflows after approval, benefiting from warmed
dependency downloads. Offline/widgets remain separate initially because of lifecycle/
entitlement risks. Do not re-run baseline merely to warm caches.
Do not launch another provider or parallel stage. Then inspect exact source/pipeline,
native XML/xcresult and failures before approving the next stage. Japanese can be
validated independently; the above order keeps route and offline/widget dependencies
clear. Native feature/lexicon failures are source/test findings, not allocation failures.

## Cache policy and conserving free minutes

Codemagic YAML anchors share the working configuration across five named workflows.
Cache only Gradle distribution downloads, Maven artifact files, Kotlin/Native external
dependencies and the version/host-specific 2.4.20 macOS ARM64 compiler distribution.
Do **not** cache the whole Gradle home, gradle.properties/credentials, API responses,
local.properties, test XML/xcresult, project build directories, Xcode DerivedData,
App Group snapshots, Room databases or application data. Fresh source/test outputs
are required on every attempt; no result is accepted because a cache was restored.

The first approved cached workflow may still be cold; build #3's config did not save
these caches. Cache hit rate/time savings have not been measured. Keep the same M2,
Xcode image and Kotlin pins for comparability. If Xcode/host/compiler changes or a
cache is suspect, clear it rather than relaxing integrity/test checks. No builds were
run to populate caches. Avoid artifact re-packaging until a device IPA is needed.

## Physical acceptance and integration sequence

1. Review baseline/CI proposals (#2/#9, with #6's read-only gate policy kept intact).
   Current evidence supports compile/test/unsigned packaging only. The owner has passed the original UI/account/library/streaming/background/remote
   baseline checks on iPhone17 ProMax/iOS27. Physical iOS16 coverage still remains. No PR is merged by this plan.
2. Validate each feature independently at the pinned commits above, then resolve
   compiler/test failures on its own branch and update its pin only after review.
   Re-run Android regressions separately where appropriate; no-Android native CI
   does not establish Android compatibility.
3. AirPlay device gate: actual receiver selection/presentation, tint/VoiceOver/themes,
   speaker/Bluetooth transitions, streaming/local media, calls, lock-screen/remote
   commands, old-device-unavailable headphone safety. UIKit fixture success alone
   does not prove wireless audio works.
4. Romaji gate: real timed lyrics, unchanged source timestamps/English/emoji/punctuation,
   settings/language precedence and iOS 16/current lexicon accuracy. Offline processing
   must remain API-free; contextual reading assertions must not be normalized away.
5. Offline gate: enabled **test-only acceptance** requires a separately reviewed
   proposal; production flags remain false. Real daemon/relaunch/force-quit behavior,
   background completion order, Room durable requests, integrity/disk-full/quota,
   cancellation/retry, local playback/artwork/lyrics and deleting active leased media
   require device tests. The scripted store/inventory tests are not process-death proof.
6. Widgets gate: signed matching App Groups/profiles, iOS 16/current devices, small/
   medium sizes, privacy/offline/stale placeholders, rapid changes, VoiceOver/theme,
   app opening and observer lifecycle. Unsigned embedding is not entitlement validation.
7. After separate native/review gates, propose a **new integration branch** from the
   unchanged baseline. Suggested order: AirPlay, independent romaji, offline, widgets.
   Test AirPlay+offline route/lease/session behavior before adding widgets. Preserve
   offline's DownloadAppDelegate/completion protocol and widget Coordinator ownership
   together; neither root may replace the other. Share one queue/Now Playing source.
   Preserve original timed lyrics and apply romaji to display text. Keep sensitive
   stream URLs/cookies out of widget snapshots. Obtain approval before builds/merges.
8. Keep crossfade PR #8 isolated. Next gate is its native envelope/probe tests, then
   measured local/network overlap, AirPlay, ownership, video/leases, interruption and
   performance tests. EQ feasibility must establish usable PCM access/rendered effects
   on required routes before any production graph decision or implementation. Baseline
   AVPlayer compilation does not establish dual-player or audio-tap feasibility.

All PRs remain draft. No new native/provider build, merge, signing, release, security
change or production crossfade/EQ integration is authorized by this preparation.

## Checks executed for the prepared revision

42 deterministic Linux tests passed: API guard/evidence/preparation tests plus stage
pin/suite/overlay and serial-batch isolation/fail-fast fixtures. Bash/Python syntax,
actionlint (without shellcheck/pyflakes), YAML merge/manual/cache/secure-group/result
path policy assertions and whitespace checks passed. The initial static YAML policy
check used BaseLoader, which does not resolve merge keys; it was corrected to the
merge-aware safe loader and passed. Native staged tests, new Swift fixtures, caching,
batch duration and standalone crossfade XCTest have NOT executed. No build or PR
merge was launched; successful baseline/device results above come from the owner's
reports and independent artifact review, not a rerun during this preparation.
