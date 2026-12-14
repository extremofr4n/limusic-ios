# Account return checkpoint — 14 December 2026

## Repository reconciliation

The working tree was clean before synchronization. Fetched every remote branch and
inspected open draft PRs #1–#7. No remote commits newer than the two supplied account
handoff commits were found. Offline was fast-forwarded, never rebased or overwritten.
No merge, force push, repository security change or baseline edit was performed.

| PR | Branch | Verified commit before this session's updates |
| --- | --- | --- |
| #1 | docs/development-foundation | ea678e3446b663d05b807c5ec2271e4c003d8778 |
| #2 | fix/ios-baseline | e8e0c5b69aae05dac7108ff80928c286ee2122b6 |
| #3 | feature/airplay | 4c909cdce0007d4f4cc04c25af3e46b49d94088b |
| #4 | feature/japanese-romanization | 2a470cb511735ce7a8d0e859938b7fdb36715757 |
| #5 | feature/offline-downloads | 2c2f92702f842df566b3d685313bb68aabfd4208 |
| #6 | ci/recover-baseline | 5d844ece716b85a61ac20f99d6a44560f6ff41c1 |
| #7 | feature/ios-widgets | 924adb996c2db4c6247a2b90b97d1c2416190d5c |

All PRs remain draft. Main remains 0faaf48297d4abf40d51fa204c8b7ffd0922ffa3.

## Pushed preparation

Widget commits on PR #7:
- 39ded82267bb474f65fb284d8c666fa348a9303b: bounded thumbnail compression,
  latest-input coalescing, five-minute reload gate and observer ownership/teardown.
- 0534632116c948024d35631f98d12662b82d68f2: production/test shared latest-value
  mailbox, rapid replacement fixture and explicit CGFloat types.
- 8285173355b444467abd125ff4fedcc1bd19845b: main-actor UIKit artwork fixture and
  hosted simulator test target. See WIDGETS.md for execution commands.
- This checkpoint is committed after those changes; resolve its exact SHA with git.

Independent draft PR #8, experiment/dual-avplayer-crossfade:
314e23a006c034602cce4d564a4309f547beba82. Only files under
experiments/DualAVPlayerCrossfade are added to the unchanged baseline. The production
player, route/session, remote commands, video and offline lease paths are untouched.
Android uses a linear ramp; the isolated probe matches that formula. Its README
specifies measurable native acceptance and a separate EQ feasibility gate. There is
no validated production crossfade or EQ implementation.

## Executed checks

On offline commit 2c2f927, reran :common:testAndroidHostTest --tests '*Offline*Test*'
using /workspace/.setup/limusic-gradle.py. Gradle reported BUILD SUCCESSFUL.
XML reports: OfflineRestorationControllerTest 5, OfflineRecoveryTest 9,
OfflineTransferPolicyTest 5: **19 tests, zero failures/errors/skips**.
The selection includes deterministic completion-registration ordering fixtures.

On the widget branch, actionlint (shellcheck/pyflakes disabled) and git diff --check
passed. Python plistlib verified both App Group entitlement identifiers match and
the extension point is com.apple.widgetkit-extension. Static inspection is not
XcodeGen generation, Swift type checking or provisioning validation.

Swift/swiftc, Xcode, XcodeGen and an iOS SDK are unavailable here. No new Foundation
Swift fixture, UIKit XCTest, Kotlin/Native test, simulator app, IPA or device test
has executed in this session. Earlier account statements are not new execution
evidence. Downloads and storageStats remain false on iOS, including PR #5.

## One baseline probe

Only after verifying no active runs, dispatched ios-foundation.yml on
ci/recover-baseline with baseline_probe=true, once:
https://github.com/extremofr4n/limusic-ios/actions/runs/49398773857

Job 152042496199 requests macos-15. At this checkpoint it is queued, with no assigned
runner and an empty steps list. It has not reached checkout or compilation. This
is allocation evidence, not evidence that the source compiles or fails to compile.
Do not launch a duplicate or cancel it unnecessarily. Check its current API/logs
before any new attempt. The baseline and CI recovery branches were not edited.

## Next steps

1. Inspect the existing probe. If allocated, inspect executed logs and resolve
   concrete compiler errors on a separate reviewed branch; do not claim an IPA
   from this minimal compile probe. If still unallocated, record the exact
   allocation annotation and keep compiler/native acceptance blocked.
2. On PR #7 run XcodeGen, Foundation fixtures and hosted UIKit test on Apple tools.
   Review exported Kotlin observer signatures and coordinator teardown in generated
   headers. Test rapid track changes and cover identity after async artwork loads.
3. Sign app and widget with matched App Group provisioning; test both widget sizes
   on iOS 16/current iOS, VoiceOver, dark/light, stale/offline placeholders and tap.
   Check WidgetKit throttling empirically; scheduled refresh is not guaranteed.
4. Integrate offline's DownloadAppDelegate completion protocol with the SwiftUI
   root/coordinator only on an integration branch; do not replace either lifecycle.
   Keep native download capability flags disabled until Apple/device acceptance.
5. Run isolated PR #8 envelope checks and native tests; then measure linear ramps,
   stalls/cancellation, routes/AirPlay, background/lock-screen commands, streaming,
   local leases/video handoff and memory/battery per its acceptance table. No
   production backend replacement until feasibility passes review.
6. Investigate EQ PCM/tap support separately, especially remote AirPlay rendering;
   a volume-only dual-AVPlayer probe does not establish EQ feasibility.

Do not merge PRs, weaken security settings, or add features outside the agreed six.
