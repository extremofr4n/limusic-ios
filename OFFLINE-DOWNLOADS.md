# Offline downloads — review status

Draft PR #5, feature/offline-downloads, based on the unchanged baseline e8e0c5b.
Downloads and storageStats flags remain FALSE. No native build, device acceptance,
or complete offline feature is claimed. No PR was merged and no CI job cancelled. Exactly one baseline probe is isolated
on ci/recover-baseline; no feature macOS jobs were dispatched.

## Threading and recovery changes

NSURLSession uses a dedicated serial NSOperationQueue, not the main queue. Transfer
validation (AVAsset, exact size, streaming SHA-256, atomic file/receipt promotion)
runs on that queue. Download handler, Room reconciliation, cache queries and optional
metadata use Dispatchers.IO. Store and transport use separate recursive locks with
one-way ownership (transport -> store); player I/O never takes the transport lock.
UIApplication completion registration is dispatched off main before taking locks.
Progress events update StateFlow only; they do not rescan/hash the library or write
Room on every received buffer. Native threading still requires runtime verification.

Restoration coalesces concurrent getAllTasks calls, preserves known progress and
observes matching durable task IDs. It does NOT resume/suspend existing tasks.
Restored suspended work surfaces a paused state; explicit user Resume resumes only
suspended tasks, never running ones. Pending receipts/generations reject cancelled
or superseded retry callbacks. No repeated task.resume() is used during restoration.
Actual OS delivery, process death and expired-URL behavior remain device tests.

The Swift/Kotlin bridge uses an exported completion protocol, not an ambiguous Unit
block or NSOperation.start. Kotlin drains the serial delegate events before posting
completion to main. Swift then clears its retained closure before calling it, also
on main, so duplicate drain notifications cannot call UIKit completion twice. The
closure/object is retained until drain. Native generated-header/Swift conformance,
unknown identifiers and relaunch timing are still unverified by Apple compilation.

## Storage and deletion contract

- 4 GiB download-store quota, including active reservations, partials and retained
  playback links; 512 MiB maximum per audio file; 512 MiB minimum remaining free
  space. Reservations are persisted atomically and retry replaces its old reservation.
- Public artwork sidecars are limited to 2 MiB each and also respect reservations.
  Quotas are deliberately conservative: hard links may count twice. Room metadata
  and existing streaming/image caches are outside this download-store quota.
- The complete generated-media directory is marked NSURLIsExcludedFromBackupKey.
  Failure to set it fails initialization rather than silently uploading media backups.
  User Room metadata/timing remains under the app's normal data policy.
- Completed audio requires HTTP 200, known exact length, an audio track, positive
  finite duration and a playable asset. Receipt (size/SHA-256) is committed last.
  A file without a receipt never resolves; later bit changes invalidate it. Metadata
  validation is NOT a full decode or trusted server checksum; fault tests are required.
- Playback acquires an independently named hard link after integrity validation.
  Removing a song revokes its receipt/canonical file immediately, while the current
  AVPlayer keeps its own link. Stop/clear/replacement/release removes that lease on
  an I/O worker; cancelled resolution also cleans up. New-process startup removes
  abandoned leases. Same-device AVPlayer behavior must still be verified physically.

## Existing functionality and optional metadata

The shared DownloadHandler, LibraryDownloader, Room song/album/playlist states,
keptVideoIds collection ownership and downloadQuality/Wi-Fi preferences remain the
integration points. iOS resolves permitted progressive AAC through the existing
StreamRepository, not a new extractor. HLS/video/WebM/unknown-size requests remain
unsupported. Retry is user-driven via existing requests; no endless auto-retry loop.
Streaming/network fallback, audio session and remote controls are retained. The
new lease protects future local AAC inputs without implementing AirPlay, crossfade
or EQ here.

After verified audio completes, the handler best-effort fetches lyrics through the
existing provider order/cache. Cached lyrics/word timestamps/offsets remain in Room;
its existing cleanup query already protects downloaded songs. User annotations are
not re-pinned or rewritten. Public ytimg/ggpht/googleusercontent thumbnails may be
retained separately through NSURLSession, without credentials/headers, under a timeout.
The iOS Coil interceptor awaits an I/O-worker URL -> local file lookup, including
initial index loading, avoiding a cold-start race without main-thread file I/O or
database thumbnail rewriting. Caller cache keys are preserved, and failed local decoding
falls back to the original request. The APIs were checked against Coil 3.6.3 source. Unknown hosts are skipped; optional failures
never invalidate audio. Missing metadata retries in-process under the bounded policy below; later startup or
explicit Resume can start another bounded cycle.
This does not guarantee every song has artwork/lyrics available offline. Deletion
cancels metadata work and verifies the audio receipt again before committing art.

## Executed evidence

Local Temurin 21 :common:testAndroidHostTest --tests '*OfflineTransferPolicyTest*'
PASSED after this refactor: 5 tests, zero failures/errors/skips; eight Gradle tasks
(six executed). Covers exact/partial/error/unknown-length admission, quota/free-space/
overflow/reservations, task identity after cancellation/retry, and explicit resume
policy. These common tests do NOT validate NSURLSession or Swift/Apple source code.
Actionlint 1.7.12 and diff whitespace checks pass; shellcheck/pyflakes were unavailable.

Native IosOfflineStoreTest adds receipt corruption, interrupted promotion, persisted
task replacement/cancellation and deletion-while-leased checks. They use file fixtures,
not decoded audio. They have NOT executed. No assertions were disabled and there is
no continue-on-error. Existing feature tests are intact.

## Remaining acceptance blockers

Apple compilation/generated interop and native tests; a full native recovery/cancel/
retry matrix with real NSURLSession callbacks; storage/backup resource-flag inspection;
AVPlayer deletion during playback; iOS 16/current-iOS parity; signed-device background
suspend/lock/relaunch; offline cold start with real song/album/playlist/audio metadata;
artwork/lyrics availability; timing alignment; streaming/interruption/headphone safety;
disk-full faults at every promotion stage; receipt corruption and orphan cleanup;
quality/Wi-Fi changes mid-transfer; performance with a large library. Main-thread work
has been removed by design, but responsiveness and completion ordering are unmeasured.
No capability flag may be enabled before these native/device acceptance gates pass.

## Independent review: restoration and optional retries

Public download requests now await the first native task inventory/reconciliation.
OfflineRequestState, used by the handler, prevents resolution before that barrier,
for running/suspended native IDs, completed audio and already-resolving IDs. A stale
resolution finishing after cancellation cannot change or clear a newer retry's state.
The native inventory adapter has no resolver/factory/resume capability: it only retains
owned task snapshots or cancels stale ones. Scripted iOS relaunch fixtures cover both
running and suspended inventories, repeated restoration, and stale task ownership.
These are native unit fixtures, NOT real OS relaunch tests; they are still unrun.

Optional lyrics and artwork have independent success state and a three-attempt budget
per cycle. Each missing component is tried at most three times with 2s/10s backoffs;
each fetch has a 20s timeout. Successful components are not re-fetched within the cycle.
Unsupported/no artwork or disabled lyrics providers are skipped, not retried forever.
Failures are returned as results instead of silently reported as retained. Deletion
cancels waits/fetches. Exhausted cycles stop; foreground Resume retries exhausted IDs
with one fresh bounded cycle, as does a new process. No infinite timer/retry loop.
Native background response/timeout behavior remains unverified.

Linux execution after this review: OfflineRecoveryTest (5) plus existing
OfflineTransferPolicyTest (5) PASSED: 10 tests, no failures/errors/skips; eight Gradle
tasks (seven executed). Retry tests inject a fake delay collector, so no wall-clock
wait or external API is required. Native lease tests additionally cover two independent
playback links and idempotent cleanup; real AVPlayer stop/cancel cleanup remains a
macOS/device acceptance gate. See OFFLINE-VALIDATION.md for platform boundaries.

Initial onChange reconciliation now waits for the restoration barrier, preserving stale Room rows long enough to retry missing tasks. A second reconciliation after the barrier catches completion events received during initial loading. Existing retained artwork is reused across bounded retry cycles instead of fetched again. These native integration paths still require Apple validation.

## Follow-up: explicit Resume and recoverable initialization

OfflineRestorationController replaces the one-shot deferred failure. Its WAITING /
RESTORING / READY / FAILED state is observed in the queue. Failed inventory, timeout
(30 seconds), or reconciliation closes the request barrier and exposes a localized
restoration-error row with Resume in the existing downloads view, even with zero
remaining tasks. The downloads feature is still disabled, so this row's actual
rendering/interaction has NOT been verified on a device.

Resume explicitly awaits the native inventory, reconciles, resets exhausted metadata
eligibility and directly reconciles/schedules a fresh bounded cycle. It does not
need a progress event. Overlapping Resume calls coalesce. Initialization failures
are reported by the native restore callback rather than an unconditional success
callback; a failed/late reconciliation cannot leave a ready request gate behind.
New requests received while restoration is failed are held by ID in memory (not
misreported as YouTube refusals), and retried after successful Resume. They are not
durable if the process exits before storage recovery; existing Room queued work is
recovered separately. No stream resolution or transfer creation bypasses the gate.
In-flight resolution rechecks readiness and ownership immediately before enqueue.

After restoration opens the gate, admission commits all eligible batch members in
one Room transaction as PREPARING before resolving the first URL. This commit is
the durable acknowledgement. Later members are still recoverable if the process
dies during the first resolution. Reconciliation preserves PREPARING rows and
requeues interrupted DOWNLOADING rows after inventory identifies transfers that are
no longer in the native session. Restored tasks and verified files still suppress
duplicate resolution. Removing a song invalidates its generation.

The app delegate installs its completion handler synchronously under a small lock,
independent of file validation. The serial URLSession delegate queue pairs handlers
with drains. A drain after fresh task events can wait for registration; a duplicate
drain alone creates no credit for the next wake. Matched callbacks run on main.
The deterministic tests cover these orderings; device tests must verify real wake
and callback delivery.

Executed on Linux: 15 offline tests passed, zero failures/errors/skips; eight Gradle
tasks (six executed). Five new deterministic fixtures cover event-independent fresh
metadata scheduling, visible failure state/retry, reconciliation failure, overlapping
Resume, and late failure re-closing the barrier. No fake-clock waits or external
services are required. These validate the production shared controller, not the
native adapter, Room integration or Compose error row. Apple/physical acceptance
remains blocked; no native pass, merge or new macOS attempt is claimed.
