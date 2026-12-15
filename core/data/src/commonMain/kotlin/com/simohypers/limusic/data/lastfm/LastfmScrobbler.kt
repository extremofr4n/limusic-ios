package com.simohypers.limusic.data.lastfm

import com.simohypers.limusic.common.Connectivity
import com.simohypers.limusic.domain.manager.DataStoreManager
import com.simohypers.limusic.lastfm.LASTFM_CONFIG_KEY
import com.simohypers.limusic.lastfm.LastfmOutcome
import com.simohypers.limusic.lastfm.LastfmTrack
import com.simohypers.limusic.lastfm.ScrobbleConfig
import com.simohypers.limusic.lastfm.ScrobbleTrack
import com.simohypers.limusic.lastfm.isLastfmAvailable
import com.simohypers.limusic.lastfm.resolve
import com.simohypers.limusic.lastfm.scrobble
import com.simohypers.limusic.lastfm.eligibleScrobble
import com.simohypers.limusic.lastfm.updateNowPlaying
import com.simohypers.limusic.logger.Logger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

private const val TAG = "LastfmScrobbler"
private const val PENDING_KEY = "lastfm_pending_plays"
private const val MAX_PENDING = 50
private const val MAX_PENDING_AGE_SECONDS = 7 * 24 * 60 * 60
private const val RETRY_DELAY_SECONDS = 60L

/** Tracks actual listening time for a queue entry and snapshots metadata before any network call. */
class LastfmScrobbler(private val dataStoreManager: DataStoreManager) {
    private val stateLock = Mutex()
    private val deliveryLock = Mutex()
    private var track: ScrobbleTrack? = null
    private var startedAt = 0L
    private var nowPlayingSent = false
    private var scrobbled = false
    private var retryAt = 0L

    suspend fun onTrackStarted(t: ScrobbleTrack, restart: Boolean = false) {
        stateLock.withLock {
            if (track?.videoId == t.videoId && !restart) return
            track = t
            startedAt = 0
            nowPlayingSent = false
            scrobbled = false
        }
    }

    suspend fun updateTrack(t: ScrobbleTrack) {
        stateLock.withLock {
            val current = track?.takeIf { it.videoId == t.videoId } ?: return
            track = current.copy(
                title = t.title.ifBlank { current.title },
                artists = t.artists.ifEmpty { current.artists },
                album = t.album?.takeIf { it.isNotBlank() } ?: current.album,
                isVideo = current.isVideo || t.isVideo,
            )
        }
    }

    suspend fun onProgress(videoId: String, heardSeconds: Double, durationMs: Long) {
        if (!isLastfmAvailable() || heardSeconds <= 0.0) return
        val cfg = ScrobbleConfig.parse(dataStoreManager.getString(LASTFM_CONFIG_KEY).first())
        val username = dataStoreManager.lastfmUsername.first()
        if (!cfg.enabled || username.isBlank()) return
        if (!deliveryLock.tryLock()) return
        try {
            val session = dataStoreManager.lastfmSessionKey.first().takeIf { it.isNotEmpty() } ?: return
            val now = Clock.System.now().epochSeconds
            val online = Connectivity.state.value.hasNetwork
            val duration = durationMs / 1000.0
            val result = stateLock.withLock {
                val current = track?.takeIf { it.videoId == videoId } ?: return
                if (startedAt == 0L) startedAt = now - heardSeconds.toLong()
                val metadata = resolve(current, cfg)
                if (metadata.skip != null) return
                val playing = online && cfg.nowPlaying && !nowPlayingSent
                if (playing) nowPlayingSent = true
                val eligible = !scrobbled && eligibleScrobble(heardSeconds, duration, cfg)
                if (eligible) scrobbled = true
                val snapshot = PendingScrobble(username, startedAt, metadata.artist, metadata.title,
                    metadata.album.ifBlank { null }, duration.toInt())
                snapshot to (playing to eligible)
            }
            val (snapshot, actions) = result
            var pending = readPending(username, now)
            if (actions.second && pending.none { it == snapshot }) {
                pending = (pending + snapshot).takeLast(MAX_PENDING)
                writePending(pending)
            }
            if (!online || now < retryAt) return
            if (actions.first && dataStoreManager.lastfmSessionKey.first() == session) {
                val outcome = updateNowPlaying(session, snapshot.asTrack())
                record(outcome, session)
                if (outcome is LastfmOutcome.Error && (outcome.needsReauth || outcome.retryable)) {
                    if (outcome.retryable) retryAt = now + RETRY_DELAY_SECONDS
                    return
                }
            }
            for (play in pending.take(4)) {
                if (dataStoreManager.lastfmSessionKey.first() != session ||
                    dataStoreManager.lastfmUsername.first() != username) return
                // An interrupted or ambiguous HTTP submission can already have been accepted.
                // Only an explicit retryable server rejection is safe to restore to the queue.
                pending = pending.drop(1)
                writePending(pending)
                val response = scrobble(session, play.asTrack(), play.startedAt)
                record(response, session)
                if (response is LastfmOutcome.Error && response.retryable) {
                    writePending(listOf(play) + pending)
                    retryAt = now + RETRY_DELAY_SECONDS
                    return
                }
                if (response is LastfmOutcome.Error && response.needsReauth) {
                    writePending(emptyList())
                    return
                }
            }
        } finally {
            deliveryLock.unlock()
        }
    }

    private suspend fun readPending(username: String, now: Long): List<PendingScrobble> {
        val raw = dataStoreManager.getString(PENDING_KEY).first() ?: return emptyList()
        val decoded = runCatching { Json.decodeFromString<List<PendingScrobble>>(raw) }.getOrDefault(emptyList())
        val recent = decoded.filter { it.username == username && now - it.startedAt in 0..MAX_PENDING_AGE_SECONDS }
        if (recent != decoded) writePending(recent)
        return recent
    }

    private suspend fun writePending(pending: List<PendingScrobble>) {
        dataStoreManager.putString(PENDING_KEY, Json.encodeToString(pending))
    }

    private suspend fun record(outcome: LastfmOutcome, usedKey: String) {
        when (outcome) {
            LastfmOutcome.Ok -> Logger.d(TAG, "Last.fm accepted playback update")
            is LastfmOutcome.Ignored -> Logger.w(TAG, "Last.fm ignored playback update (code=${outcome.code})")
            is LastfmOutcome.Error -> {
                Logger.w(TAG, "Last.fm playback update failed (code=${outcome.code})")
                if (outcome.needsReauth && dataStoreManager.lastfmSessionKey.first() == usedKey) {
                    dataStoreManager.setLastfmSession(sessionKey = "", username = "")
                }
            }
        }
    }
}

@Serializable
private data class PendingScrobble(
    val username: String,
    val startedAt: Long,
    val artist: String,
    val title: String,
    val album: String?,
    val seconds: Int,
) {
    fun asTrack() = LastfmTrack(artist, title, album, durationSeconds = seconds)
}
