# Offline downloads: first implementation draft

Branch feature/offline-downloads starts at the unchanged baseline e8e0c5b. This is separate
from AirPlay/Japanese and implements none of the other features. No PR is merged and existing
CI jobs were not cancelled or redispatched. Native behavior is NOT verified; downloads and
storageStats capability flags remain false until the acceptance gates below pass. This is
initial implementation for review, not a finished offline feature.

## Reused integration

IosDownloadHandler implements the existing DownloadHandler contract. Shared LibraryDownloader,
song/album/playlist download buttons, Room downloadState/collection ownership queries and
quality preferences remain the integration points; no new parallel library/UI is introduced.
SongRepository inserts rows, marks preparing/downloading, reconciles completed files and resets
missing/corrupt completed rows on reconciliation. releaseDownloads honors keptVideoIds so a
retained collection keeps its files. The shared StreamRepository resolves only permitted
progressive audio, using downloadQuality and the existing iOS AAC selection. HLS/video/WebM
and unknown lengths are refused; this draft does not claim download support for those formats.
No extractors, streaming renditions or premium access rules were changed.

## Native transport and storage

IosBackgroundDownloads owns a stable background URLSession with a serial main delegate queue,
taskDescription identifiers and durable pending task-ID/length records. NSURLSession persists
transfers across ordinary process suspension/relaunch; Swift UIApplicationDelegate forwards
background-session completion through MainViewController to the native manager. The session
reconnects to tasks, while IosDownloadHandler requeues stale Room preparing/downloading entries
when the app starts. Force-quit behavior is controlled by iOS and is not guaranteed to continue.

Progress feeds the existing DownloadQueue; pause/resume uses native task suspension, cancellation
removes the task and pending file, and re-requesting a failed song resolves a fresh stream URL.
This initial retry path is user-driven, not a new automatic retry scheduler. Wi-Fi-only prevents
cellular use on new requests; changing that preference mid-transfer is not implemented yet.
Initial stream resolution is app-owned work and may require the foreground. Queued work should
survive leaving a screen via the handler scope; actual lifecycle behavior needs device testing.

Temporary files are moved out of the OS callback location before return. HTTP 200, known exact
byte count, playable asset, an audio track and positive finite duration are required before
promotion. Data is atomically renamed, then a size/SHA-256 receipt is atomically committed LAST.
Only files with matching receipts resolve offline. Partial/range/error/unknown-length files
cannot complete; interrupted promotion without a receipt is ignored. Receipt hashing detects
later bit changes but is not a trusted publisher checksum or a complete decode of every frame.
A damaged asset that passes AVAsset metadata checks still requires stronger validation testing.
Cancellation/task-generation checks prevent stale transfers from promoting a new request's file.
Signed URLs/cookies are not written to application receipts or logs; the system URLSession
necessarily persists its own request metadata in its managed storage.

AvPlayerMediaPlayer checks a verified local audio path by media ID before resolving streaming
URLs. Local digest verification runs off the main dispatcher. If no valid file exists it keeps
the existing network resolution path. No second player, audio graph, session category or remote
command implementation is added; local AAC is a reusable input for future AirPlay/crossfade/EQ,
not proof that those effects work together.

IosCacheRepository reports the download store's actual footprint (including partial files),
lists verified completed IDs and delegates clearing to the handler. Remove-all includes orphan
partial/receipt files; collection release respects retained ownership. No quota, eviction,
backup-exclusion policy, user folder export or full storage-stats screen is implemented here.
Those must be resolved before enabling the UI capability. The draft uses Documents/offline-audio
and stable sanitized IDs, avoiding absolute paths in receipts.

## Evidence and remaining gates

Executed locally: :common:testAndroidHostTest --tests '*OfflineTransferPolicyTest*' PASSED on
Temurin 21, 2 tests, no failures/errors/skips; eight Gradle tasks (seven executed). Tests cover
partial/error responses, unknown/zero/mismatched lengths, unplayable audio and unsafe IDs.
This validates common policy only, not the native implementation or Swift bridge.

Added native IosOfflineStoreTest (unrun) verifies partial files do not resolve, a receipt survives
lookup, later corruption is rejected and deletion invalidates the path. It deliberately tests
storage integrity with a fixture, not media decoding. Apple compile, native tests, URLSession
background delivery and playable AAC need macOS/signed-device evidence. No success is claimed.

Required before enabling downloads/storage UI or marking complete:

- Compile both Apple targets and the Swift shell; execute native receipt tests and shared tests.
- Real AAC download of an individual song, album and playlist; verify byte progress, collection
  completion, unsupported/refused items, persisted quality choice and Wi-Fi behavior.
- Airplane-mode cold launch after app/process restart, library lookup, playback, seek, artwork/
  lyrics availability (currently not retained by this draft), and no stream resolution.
- Cancellation during resolution/transfer/promotion, retry with expired URL, disk-full and HTTP
  failures; no receipt/Room success for partial or corrupt media. Fault-inject manifest writes,
  receipt corruption, missing files and restart recovery with real native transfers.
- Shared-collection deletion, remove-all, partial/orphan cleanup and deletion while the file is
  playing. Current code unlinks immediately; verify AVAsset behavior and defer deletion if needed.
- Move hashing/reconciliation and AVAsset validation away from the main delegate where needed;
  measure UI responsiveness for large libraries. Do not enable this draft until validated.
- Background completion on lock/suspend/relaunch, main-thread delivery, force-quit limitations,
  interruption/headphone safety and unchanged ordinary streaming.
- Decide backup exclusion, storage limits and enable only the completed UI controls; verify iOS 16
  and current iOS. Android keeps its existing downloader and needs regression compilation/tests.

These are outstanding work/verification gates, not passing acceptance claims. Use existing
workflows on this branch when capacity permits, without cancelling other runs. Keep the PR
in draft for Claude Code review; preserve GPL-3.0 attribution and never commit signing data.
