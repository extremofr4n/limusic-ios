# What can be tested, and where

No macOS build was launched for this review. Downloads/storageStats stay false.

| Check | Linux | macOS runner/Mac | Physical iPhone |
| --- | --- | --- | --- |
| Shared request-state transitions, pre-restore barrier, duplicate suppression, stale retry completion | 5 OfflineRecoveryTest tests (including metadata cases) executed successfully | Can repeat common/native tests | Full integration still required |
| Three-try per-component metadata policy, independent success, exception/cancellation, fake-clock 2s/10s backoff | Executed in OfflineRecoveryTest | Native HTTP/timeout integration unrun | Network/suspend/deletion acceptance required |
| Transfer admission, quota/free-space/reservations, task identity, resume policy | 5 OfflineTransferPolicyTest tests passed | Can repeat | Native storage/network acceptance required |
| PR gate condition and inline JS, including OWNER with six drafts | Node test on ci/recover-baseline; no GitHub write APIs | No Apple host needed | Not applicable |
| Workflow YAML/schema/expression lint | actionlint; shellcheck/pyflakes unavailable | No Apple host needed | Not applicable |
| Full Android app compilation/host regressions | Possible with SDK/JDK/dependency access; NOT run here; previous dependency 403 not rechecked | Optional | Android device for playback regression |
| Kotlin iOS device/simulator compilation and Swift generated protocol/bridge | Impossible here: no Apple SDK/toolchain | REQUIRED; no successful run yet | Signed app install follows compilation |
| Scripted native relaunch inventories with running/suspended tasks, no duplicate resolve/create; receipt crash/corruption/retry fixtures; backup flag and lease lifetime | Cannot execute Apple tests | Added to data iosTest; NOT executed | Does not replace OS lifecycle tests |
| Real background URLSession process death/relaunch, force quit, completion exactly once/main, retry/cancel/promote races | Cannot verify | Simulator/local-server checks possible, not equivalent to iOS daemon behavior | REQUIRED, unrun |
| Hard-link deletion during actual AVPlayer playback, stop/clear/replacement/resolver cancellation | Cannot verify | AVPlayer/simulator integration possible, unrun | REQUIRED, unrun |
| Cold offline song/album/playlist playback, metadata/timestamps, quality/Wi-Fi/disk-full, lock screen/headphone safety, iOS 16/current OS | Cannot verify | Partial simulator UI/media checks possible | REQUIRED, unrun |

Local command on this feature branch:

```sh
./gradlew :common:testAndroidHostTest --tests '*Offline*Test*'
```

Cloud additionally needs the existing proxy helper, full Temurin 21, writable Android
state and system trust store recorded in BASELINE.md. The above successful run proves
common JVM code only; it does not compile iosMain or the Swift shell.

On an Apple Silicon Mac with dependencies and a booted simulator, discover targets
then run `:data:iosSimulatorArm64Test` filtered for IosRestoreInventoryTest and
IosOfflineStoreTest, and the existing Apple compile/IPA workflows when capacity
recovers. No Apple command in this document is presented as executed or passing.
Do not launch parallel duplicate macOS attempts or weaken assertions to get a pass.

Follow-up executed evidence: 15 common offline tests now pass (the prior 10 plus
5 OfflineRestorationControllerTest fixtures). Error-state observation and fresh-cycle
scheduling are deterministic Linux checks. Native failure propagation, UI visibility
while the feature is enabled, and actual user Resume still require Apple/device
integration. Flags stay disabled. The six-feature merge/conflict plan is in
INTEGRATION-PLAN.md; it proposes no merge or CI dispatch.

Account migration follow-up: the filtered host run now executed 19 tests with zero
failures, errors or skips. The four added fixtures cover admission of the entire
batch before resolution, releasing claims after a persistence failure, and both
background drain/registration orderings without a duplicate drain fulfilling the
next cycle. These fixtures do not execute Room on relaunch or the iOS delegate.
