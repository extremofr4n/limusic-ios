package com.simohypers.limusic.domain.mediaservice.queue

import com.simohypers.limusic.common.LOCAL_PLAYLIST_ID
import com.simohypers.limusic.domain.data.model.browse.album.Track
import com.simohypers.limusic.domain.data.model.browse.album.TwinSegment
import com.simohypers.limusic.domain.mediaservice.handler.RepeatState
import com.simohypers.limusic.domain.mediaservice.handler.ShuffleMode
import com.simohypers.limusic.domain.utils.MusicVideoType

/**
 * The play queue, ported from Limusic desktop (`QueueState` and its helpers in
 * src-tauri/src/state.rs). One flat list in play order and a pointer into it. Shuffle reorders the
 * list itself and keeps the real order aside for un-shuffle, so the player's playlist can simply
 * mirror [items]: there is no second index space.
 *
 * Plain state and plain functions, no player and no network: the handler does those and calls in
 * here for every decision about where a track goes.
 */
class QueueState {
    var items: MutableList<Track> = mutableListOf()
    var current = 0

    /** Pre-shuffle order. Non-null exactly while shuffle is on. */
    var shuffleOrig: MutableList<Track>? = null

    /**
     * Dynamic shuffle: shuffle, plus suggestions from the playlist's radio lined up between its
     * tracks ([interleaveSuggestions]). Only ever true while [shuffleOrig] is non-null.
     */
    var dynamic = false

    /** The queue ([epoch]) a suggestion fetch is out for, so a track start doesn't send a second. */
    var suggestInflight: Long? = null

    /**
     * The anchor whose radio page had nothing new for this queue ([epoch] to video id). Asking again
     * from the same anchor returns the same page, so the next fetch waits for a new one.
     */
    var suggestDry: Pair<Long, String>? = null

    /**
     * Autoplay's seed: `RDAMPL<id>` when the queue came from a playlist or album, null for a single
     * song, where autoplay seeds `RDAMVM<last track>` instead and drifts with what is playing.
     */
    var radioSeed: String? = null

    /** What the queue plays from ("<song> Radio", a playlist title), for "Playing from". */
    var sourceName: String? = null

    /** The playlist this queue was started from, exactly as the page passed it. */
    var sourceId: String? = null

    /** YouTube generated every upcoming track, so Add to queue goes ahead of them ([enqueueAt]). */
    var radio = false

    /**
     * The play whose own radio is being fetched right now. Autoplay's early trigger holds off
     * meanwhile, or both would ask for the same page and the queue would hold it twice.
     */
    var hydrating: Long? = null

    /** The queue this one replaced, for Previous at the head of a fresh queue. */
    var prev: PrevContext? = null

    /** Bumped only when a different queue replaces this one, never by a skip within it. */
    var epoch = 0L

    val shuffled get() = shuffleOrig != null

    val shuffleMode
        get() =
            when {
                shuffleOrig == null -> ShuffleMode.Off
                dynamic -> ShuffleMode.Dynamic
                else -> ShuffleMode.On
            }

    /** Move the play pointer within this queue. Past the head, Previous has a track of its own. */
    fun seekTo(index: Int) {
        current = index
        if (index > 0) prev = null
    }

    /**
     * Set this queue aside so Previous can come back to it. Takes [items], [shuffleOrig] and
     * [dynamic] rather than copying them: only a caller that replaces them right after may call
     * this, and anything that reads them (sticky shuffle) reads them first.
     */
    fun keepContext(positionMs: Long) {
        if (items.isEmpty()) return
        prev =
            PrevContext(
                items = items,
                current = current.coerceAtMost(items.lastIndex),
                shuffleOrig = shuffleOrig,
                dynamic = dynamic,
                radioSeed = radioSeed,
                sourceName = sourceName,
                sourceId = sourceId,
                radio = radio,
                positionMs = positionMs,
            )
        items = mutableListOf()
        shuffleOrig = null
        dynamic = false
        radioSeed = null
        sourceName = null
        sourceId = null
    }

    /** Put a kept queue back. Returns the track to start and where to resume it. */
    fun restoreContext(p: PrevContext): Pair<String, Long> {
        items = p.items
        epoch++
        current = p.current
        shuffleOrig = p.shuffleOrig
        dynamic = p.dynamic
        radioSeed = p.radioSeed
        sourceName = p.sourceName
        sourceId = p.sourceId
        radio = p.radio
        hydrating = null
        return items[current].videoId to p.positionMs
    }
}

/**
 * What was playing before a click replaced the whole queue.
 *
 * ponytail: one level deep, like desktop. Two presses don't walk back two contexts.
 */
class PrevContext(
    val items: MutableList<Track>,
    val current: Int,
    val shuffleOrig: MutableList<Track>?,
    val dynamic: Boolean,
    val radioSeed: String?,
    val sourceName: String?,
    val sourceId: String?,
    val radio: Boolean,
    val positionMs: Long,
)

/** Desktop's queue settings, as DataStore string keys holding "true" or "false" (default off). */
const val STICKY_SHUFFLE_KEY = "sticky_shuffle"
const val SHUFFLE_WHOLE_QUEUE_KEY = "shuffle_whole_queue"
const val PREVENT_DUPLICATES_KEY = "prevent_duplicates"

/** How many played rows an endlessly extending queue keeps behind the playing one. */
const val KEEP_PLAYED = 200

/** Autoplay tops the queue up with at most this many tracks per fetch. */
const val AUTOPLAY_BATCH = 20

fun Track.unmarked(): Track =
    if (queued || queuedEnd || queuedFrom != null || autoplay || suggested) {
        copy(queued = false, queuedEnd = false, queuedFrom = null, autoplay = false, suggested = false)
    } else {
        this
    }

/**
 * A song clicked outside the queue replaces it: the old queue is kept for Previous and the unplayed
 * manual adds follow the new song. [radio] is false when Autoplay is off: then nothing is hydrated
 * behind the song and the header promises no radio.
 */
fun QueueState.startSong(
    seed: Track,
    positionMs: Long,
    radio: Boolean,
    sticky: Boolean,
    gen: Long,
) {
    val carried = upcomingQueued(items, current)
    val wasShuffled = shuffled
    keepContext(positionMs)
    sourceName = if (radio) "${seed.title} Radio" else null
    items = (listOf(seed.unmarked()) + carried).toMutableList()
    epoch++
    current = 0
    radioSeed = null
    sourceId = null
    this.radio = false
    hydrating = if (radio) gen else null
    shuffleOrig = if (sticky && wasShuffled) items.toMutableList() else null
}

/**
 * The clicked song's radio arrived. It goes behind the song and the carried adds, deduped against
 * the queue; a track already there stays put but takes the album the radio's row knows.
 */
fun QueueState.absorbSongRadio(
    page: List<Track>,
    whole: Boolean,
) {
    // The other versions count as seen: after a Song/Video switch the radio still names the seed's
    // first version, which must not come back as the next track.
    val seen = items.flatMapTo(HashSet()) { listOfNotNull(it.videoId, it.counterpart?.videoId) }
    for (track in page) {
        if (seen.add(track.videoId)) {
            items.add(track.unmarked())
        } else {
            val i = items.indexOfFirst { it.videoId == track.videoId }
            if (i >= 0) {
                val have = items[i].let { if (it.album == null) it.copy(album = track.album) else it }
                items[i] = have.adoptTwin(track) ?: have
            }
        }
    }
    if (shuffled) {
        shuffleOrig = items.toMutableList()
        shuffleUpcoming(items, current, whole)
    }
}

/**
 * This row on its other version (desktop #442): it trades its id, kind, art and length with
 * [Track.counterpart], which keeps the old ones as the way back. Title, artists, album and the queue
 * marks stay the row's. Null when it has no other version.
 */
fun Track.swappedVersion(): Track? {
    val twin = counterpart ?: return null
    return copy(
        videoId = twin.videoId,
        videoType = twin.videoType,
        // A twin known without art keeps the row's own rather than losing it.
        thumbnails = twin.thumbnails?.takeIf { it.isNotEmpty() } ?: thumbnails,
        duration = twin.duration,
        durationSeconds = twin.durationSeconds,
        counterpart = twin.copy(videoId = videoId, videoType = videoType, thumbnails = thumbnails, duration = duration, durationSeconds = durationSeconds),
        twinSegments = twinSegments.map { TwinSegment(it.twinStartMs, it.startMs, it.durationMs) }.sortedBy { it.startMs },
    )
}

/**
 * The song this music video row is the other version of, as the row would be on it: the song's id
 * and length, and [Track.twinSegments] taking the song's moments to the video's. Null for anything
 * but a video YouTube paired with a song.
 */
fun Track.songOfVideo(): Track? = takeIf { MusicVideoType.isVideoSong(videoType) }?.swappedVersion()

/**
 * Where [ms] into one version falls in the other, through the stretch playing. A video's intro or
 * break has no moment in the song, so it lands where the song picks up again; past the last
 * stretch, at its end. No map: the same time.
 */
fun List<TwinSegment>.twinPositionMs(ms: Long): Long {
    val seg = firstOrNull { ms < it.startMs + it.durationMs } ?: return lastOrNull()?.let { it.twinStartMs + it.durationMs } ?: ms
    return seg.twinStartMs + (ms - seg.startMs).coerceAtLeast(0)
}

/**
 * [from]'s other version, with its map, on this row of the same track when it has none; or the map
 * it lacks for that same version. Null when there is nothing to learn.
 */
fun Track.adoptTwin(from: Track): Track? {
    val twin = from.counterpart ?: return null
    val have = counterpart
    return when {
        have == null -> copy(counterpart = twin, twinSegments = from.twinSegments)
        have.videoId == twin.videoId && twinSegments.isEmpty() && from.twinSegments.isNotEmpty() -> copy(twinSegments = from.twinSegments)
        else -> null
    }
}

/** The playing row on its other version. False when it has none. */
fun QueueState.switchVersion(): Boolean {
    val row = items.getOrNull(current) ?: return false
    items[current] = row.swappedVersion() ?: return false
    // Un-shuffling rebuilds the queue from this copy, which would bring the old version back.
    shuffleOrig?.let { orig ->
        val i = orig.indexOfFirst { it.videoId == row.videoId }
        if (i >= 0) orig[i] = orig[i].swappedVersion() ?: orig[i]
    }
    return true
}

/** Every row of [row]'s track takes the other version YouTube paired it with. True when one learned it. */
fun QueueState.learnTwin(row: Track): Boolean {
    var learned = false
    for (list in listOfNotNull(items, shuffleOrig)) {
        for (i in list.indices) {
            if (list[i].videoId != row.videoId) continue
            list[i].adoptTwin(row)?.let {
                list[i] = it
                learned = true
            }
        }
    }
    return learned
}

/**
 * Play a finite list (a playlist, an album). [start] is the clicked track; null means the header's
 * Play, which starts anywhere while shuffled. Carried manual adds keep their meaning: Play next
 * right after the clicked track, Add to queue behind the new list. [dynamic] is the page shuffle
 * menu's pick, which implies shuffle either way; null leaves it to sticky shuffle. The suggestions
 * themselves come with the handler's first top-up.
 */
fun QueueState.startTracks(
    tracks: List<Track>,
    start: Int?,
    sourceId: String?,
    sourceName: String?,
    shuffle: Boolean,
    sticky: Boolean,
    whole: Boolean,
    positionMs: Long,
    dynamic: Boolean? = null,
) {
    if (tracks.isEmpty()) return
    val keepShuffled = shuffle || dynamic != null || (sticky && shuffled)
    // Asked for, or sticking under the same rule as shuffle. Checked against the new queue below:
    // it needs a radio to draw on.
    val keepDynamic = dynamic ?: (sticky && this.dynamic)
    val first =
        when {
            start != null -> start.coerceIn(0, tracks.lastIndex)
            keepShuffled -> tracks.indices.random()
            else -> 0
        }
    val carried = upcomingQueued(items, current)
    keepContext(positionMs)
    items = tracks.mapTo(mutableListOf()) { it.unmarked() }
    epoch++
    current = first
    this.sourceId = sourceId
    radioSeed = radioSeedFor(sourceId)
    this.sourceName = sourceName
    radio = false
    hydrating = null
    if (keepShuffled) {
        shuffleOrig = items.toMutableList()
        current = shuffleNewQueue(items, current)
    } else {
        shuffleOrig = null
    }
    this.dynamic = keepShuffled && keepDynamic && dynamicAllowed()
    val (next, added) = carried.partition { it.queued }
    items.addAll(current + 1, next)
    items.addAll(added)
    if (keepShuffled && added.isNotEmpty() && whole) shuffleUpcoming(items, current, true)
}

/**
 * Install a radio behind the playing track: history and the current song stay, everything after
 * them becomes the radio, unplayed manual adds are carried. Not marked autoplay: this queue is what
 * the user asked for.
 */
fun QueueState.spliceRadio(
    page: List<Track>,
    seed: String,
    title: String?,
) {
    if (items.isEmpty()) return
    val carried = upcomingQueued(items, current)
    items = (items.subList(0, current + 1) + carried).toMutableList()
    val seen = items.mapTo(HashSet()) { it.videoId }
    page.filter { seen.add(it.videoId) }.mapTo(items) { it.unmarked() }
    radioSeed = seed
    sourceName = title
    sourceId = null
    radio = true
    // A radio is all suggestions already ([dynamicAllowed]).
    dynamic = false
    if (shuffled) {
        shuffleOrig = items.toMutableList()
        // A radio's adds already sit right behind the playing track, pinned either way.
        shuffleUpcoming(items, current, false)
    }
}

/**
 * Play next ([next]) or Add to queue. Play next lands right after the playing track, behind earlier
 * Play next adds; Add to queue at [enqueueAt]. A copy already waiting among the manual adds is
 * moved, never doubled; with [dedupe] ("Prevent duplicates") every other copy goes too.
 */
fun QueueState.insertQueued(
    tracks: List<Track>,
    next: Boolean,
    from: String?,
    dedupe: Boolean,
    whole: Boolean,
) {
    if (tracks.isEmpty()) return
    // Queued by hand, so the user's: switching Autoplay off or dynamic shuffle back leaves it be.
    val adds = tracks.mapTo(mutableListOf()) { it.copy(queued = next, queuedEnd = !next, queuedFrom = from, autoplay = false, suggested = false) }
    val ids = adds.mapTo(HashSet()) { it.videoId }
    var removed = dedupe && dropDuplicates(ids)
    val before = items.size
    val cur = current
    items = items.filterIndexed { i, t -> i <= cur || !((t.queued || t.queuedEnd) && t.videoId in ids) }.toMutableList()
    removed = removed || items.size != before
    if (removed) {
        shuffleOrig?.let { orig ->
            val kept = items.mapTo(HashSet()) { it.videoId }
            orig.retainAll { it.videoId in kept }
        }
    }
    val at = if (next) playNextIndex(items, current) else enqueueAt()
    shuffleOrig?.let { orig ->
        // In their real order: that is what un-shuffle restores.
        orig.addAll(adds)
        // Shuffle is on, so a block added from an album or playlist joins it right away.
        if (from != null) adds.shuffle()
    }
    if (!next && shuffled && whole) {
        // Shuffling the whole queue: each add lands somewhere random between Play next and autoplay.
        val lo = playNextIndex(items, current)
        for (add in adds) items.add((lo..maxOf(enqueueAt(), lo)).random(), add)
    } else {
        items.addAll(at, adds)
    }
}

/** Remove an upcoming or played track. The playing one stays. */
fun QueueState.removeAt(index: Int): Boolean {
    if (index !in items.indices || index == current) return false
    val gone = items.removeAt(index)
    if (index < current) current--
    // Off the snapshot too, or turning shuffle off brings it back.
    shuffleOrig?.let { orig -> orig.indexOfFirst { it.videoId == gone.videoId }.takeIf { it >= 0 }?.let(orig::removeAt) }
    return true
}

/**
 * Drag to reorder: only upcoming tracks move, and only among themselves. A track you put somewhere
 * yourself is yours, so it stops counting as autoplay's.
 */
fun QueueState.move(
    from: Int,
    to: Int,
): Boolean {
    val first = current + 1
    if (from < first || from >= items.size || to < first || to >= items.size || from == to) return false
    items.add(to, items.removeAt(from).copy(autoplay = false))
    return true
}

/**
 * Dynamic shuffle draws on the radio of the playlist or album that's playing. A radio, a mix or a
 * queue started from one song is all suggestions already, and a playlist on the phone has no radio
 * to draw on, so those keep the two-state button. So does a podcast: its "radio" is no such thing.
 */
fun QueueState.dynamicAllowed(): Boolean = !radio && radioSeed != null && dynamicShuffleOffered(sourceId)

/** A page started from [sourceId] can play in dynamic shuffle: a YouTube playlist or album audio playlist, not a mix. */
fun dynamicShuffleOffered(sourceId: String?): Boolean = sourceId != null && radioSeedFor(sourceId) != null && !isMix(sourceId) && !sourceId.startsWith("MPSP")

/** The shuffle button: off, shuffle, dynamic shuffle, off again. Dynamic only where [dynamicAllowed]. */
fun QueueState.nextShuffleMode(): ShuffleMode =
    when (shuffleMode) {
        ShuffleMode.Off -> ShuffleMode.On
        ShuffleMode.On -> if (dynamicAllowed()) ShuffleMode.Dynamic else ShuffleMode.Off
        ShuffleMode.Dynamic -> ShuffleMode.Off
    }

/** One press of the shuffle button ([nextShuffleMode]). */
fun QueueState.toggleShuffle(whole: Boolean) = setShuffle(nextShuffleMode(), whole)

/**
 * Move shuffle to [next]. On snapshots the order and shuffles what is upcoming; on to dynamic only
 * marks the queue, the suggestions arrive with their fetch. Back to plain shuffle drops the upcoming
 * suggestions. Off restores the snapshot without offering again what the shuffle already played;
 * the snapshot never holds a suggestion, so they all go with it. Returns whether anything changed.
 */
fun QueueState.setShuffle(
    next: ShuffleMode,
    whole: Boolean,
): Boolean {
    val cur = shuffleMode
    if (cur == next || items.isEmpty()) return false
    when {
        cur == ShuffleMode.Off -> {
            shuffleOrig = items.toMutableList()
            shuffleUpcoming(items, current, whole)
        }
        next == ShuffleMode.Off -> {
            val orig = shuffleOrig ?: mutableListOf()
            shuffleOrig = null
            val playing = items[current]
            // What's playing stays playing. A suggestion isn't in the snapshot, and without this the
            // queue would point at whichever row sits at its index there while the player carries
            // on with the suggestion. It goes in behind the last of the playlist's own tracks to
            // play, so the playlist carries on from there.
            if (orig.none { it.videoId == playing.videoId }) {
                val before = items.subList(0, current).lastOrNull { !it.suggested }
                val at = before?.let { b -> orig.indexOfFirst { it.videoId == b.videoId } }?.takeIf { it >= 0 }?.plus(1) ?: 0
                orig.add(at, playing)
            }
            val heard = items.subList(0, current + 1).mapTo(HashSet()) { it.videoId }
            val (restored, idx) = unshuffled(orig, heard, playing.videoId, current)
            items = restored
            current = idx
        }
        cur == ShuffleMode.Dynamic -> retainUpcoming { !it.suggested }
        // On to dynamic: nothing moves until the suggestions arrive.
    }
    dynamic = next == ShuffleMode.Dynamic
    // Turned on afresh: the queue may have changed since an anchor came back with nothing new.
    if (dynamic) suggestDry = null
    return true
}

/**
 * Autoplay's batch at the tail, marked, deduped against the queue as it is now. Returns how many
 * landed. Trims the played history too, except while shuffled: the snapshot would need rebasing.
 */
fun QueueState.absorbAutoplay(
    fresh: List<Track>,
    cap: Int = AUTOPLAY_BATCH,
): Int {
    val added = mergeRadio(items, fresh, items.mapTo(HashSet()) { it.videoId }, cap)
    if (added > 0 && !shuffled) current -= trimPlayed(items, current, KEEP_PLAYED)
    return added
}

/**
 * A page of the playing playlist ([playing]) or of one added with Add to queue, walked in the
 * background. The playing playlist's pages go in front of the user's adds at the tail; an added
 * one's go right behind its own block. While shuffled, a page of the playing list is mixed through
 * the unplayed tail, behind the next track, which the player has already started loading.
 *
 * Dynamic shuffle can have suggested a song from a page the walk hadn't reached yet. Upcoming, that
 * suggestion goes and the page's row takes over. Heard, playing or next, the suggestion becomes the
 * page's row in place and the page's copy (one: a playlist can hold a song twice) stays out, so the
 * song isn't queued twice. The snapshot keeps it: shuffle off restores the playlist whole.
 */
fun QueueState.appendPage(
    page: List<Track>,
    playing: Boolean,
    whole: Boolean,
) {
    shuffleOrig?.addAll(page)
    if (playing) {
        val pivot = (current + 1).coerceAtMost(items.lastIndex)
        val rest = page.toMutableList()
        if (items.any { it.suggested }) {
            val ids = page.mapTo(HashSet()) { it.videoId }
            items = items.filterIndexed { i, t -> i <= pivot || !t.suggested || t.videoId !in ids }.toMutableList()
            for (i in 0..pivot.coerceAtMost(items.lastIndex)) {
                if (!items[i].suggested) continue
                val at = rest.indexOfFirst { it.videoId == items[i].videoId }
                if (at >= 0) items[i] = rest.removeAt(at)
            }
        }
        items.addAll(contextEnd(), rest)
        if (shuffled) shuffleUpcoming(items, pivot, whole)
    } else {
        val from = page.firstOrNull()?.queuedFrom
        val last = items.indexOfLast { it.queuedEnd && it.queuedFrom == from }
        items.addAll(if (last > current) last + 1 else enqueueAt(), page)
    }
}

/**
 * Where Add to queue lands: the tail, behind the rest of the playing playlist and earlier adds,
 * ahead of autoplay's filler. In a radio, every upcoming track is filler, so behind the manual adds
 * right after the playing track.
 */
fun QueueState.enqueueAt(): Int {
    val start = (current + 1).coerceAtMost(items.size)
    if (radio) {
        var at = start
        while (at < items.size && (items[at].queued || items[at].queuedEnd)) at++
        return at
    }
    val p = items.subList(start, items.size).indexOfFirst { it.autoplay }
    return if (p < 0) items.size else start + p
}

/** Where the rest of the playing playlist goes: in front of the adds at the tail and of autoplay. */
fun QueueState.contextEnd(): Int {
    var at = (current + 1).coerceAtMost(items.size)
    while (at < items.size && items[at].queued) at++
    val p = items.subList(at, items.size).indexOfFirst { it.queuedEnd || it.autoplay }
    return if (p < 0) items.size else at + p
}

/** Where Play next goes: right after the playing track, behind earlier Play next adds (FIFO). */
fun playNextIndex(
    items: List<Track>,
    current: Int,
): Int {
    var at = (current + 1).coerceAtMost(items.size)
    while (at < items.size && items[at].queued) at++
    return at
}

/** Drop every copy of [ids] except the playing one; [QueueState.current] follows its own track. */
fun QueueState.dropDuplicates(ids: Set<String>): Boolean {
    var removed = false
    for (i in items.indices.reversed()) {
        if (i != current && items[i].videoId in ids) {
            items.removeAt(i)
            if (i < current) current--
            removed = true
        }
    }
    return removed
}

/** Keep only the upcoming tracks [keep] accepts; played and playing ones stay. The snapshot follows. */
fun QueueState.retainUpcoming(keep: (Track) -> Boolean): Boolean {
    val before = items.size
    val cur = current
    items = items.filterIndexed { i, t -> i <= cur || keep(t) }.toMutableList()
    if (items.size == before) return false
    shuffleOrig?.let { orig ->
        val left = items.mapTo(HashSet()) { it.videoId }
        orig.retainAll { keep(it) || it.videoId in left }
    }
    return true
}

/**
 * Autoplay's seed for a queue source: `RDAMPL<id>` for a YouTube playlist or album's audio
 * playlist, a mix as itself, nothing for a playlist on the phone.
 */
fun radioSeedFor(sourceId: String?): String? {
    if (sourceId == null || sourceId.startsWith(LOCAL_PLAYLIST_ID)) return null
    val id = sourceId.removePrefix("VL")
    return if (id.startsWith("RD")) id else "RDAMPL$id"
}

/** The track the "Back to …" line names, while Previous can still reach it. */
fun QueueState.prevTrackTitle(): String? = if (current != 0) null else prev?.let { it.items[it.current].title }

/** Drop played rows beyond [keep] from the front. Returns how many went. */
fun trimPlayed(
    items: MutableList<Track>,
    current: Int,
    keep: Int,
): Int {
    val drop = (current - keep).coerceAtLeast(0)
    if (drop > 0) items.subList(0, drop).clear()
    return drop
}

/**
 * Songs not heard lately keep YouTube's order and go first, then the heard ones, least recently
 * heard first. YouTube ranks a radio the same way every time, so every radio on a song used to open
 * on the same handful of tracks.
 */
fun <T : Comparable<T>> freshen(
    items: MutableList<Track>,
    heard: Map<String, T>,
) = items.sortBy { heard[it.videoId] }

/** Append autoplay tracks: deduped against [existing], at most [cap], marked [Track.autoplay]. */
fun mergeRadio(
    items: MutableList<Track>,
    fresh: List<Track>,
    existing: MutableSet<String>,
    cap: Int,
): Int {
    var added = 0
    for (track in fresh) {
        if (added >= cap) break
        if (!existing.add(track.videoId)) continue
        items.add(track.unmarked().copy(autoplay = true))
        added++
    }
    return added
}

/** The index that plays after [current]: wraps on repeat-all only. Repeat-one loops in the player. */
fun nextIndex(
    len: Int,
    current: Int,
    repeat: RepeatState,
): Int? =
    when {
        len == 0 -> null
        current + 1 < len -> current + 1
        repeat == RepeatState.All -> 0
        else -> null
    }

/** The index Previous steps back to: wraps on repeat-all only, like [nextIndex]. Null at the head. */
fun prevIndex(
    len: Int,
    current: Int,
    repeat: RepeatState,
): Int? =
    when {
        len == 0 -> null
        current > 0 -> current - 1
        repeat == RepeatState.All -> len - 1
        else -> null
    }

/**
 * Un-shuffle: the snapshot, the playing track found in it, and from what is still upcoming
 * everything the shuffle already played ([heard]). Manual adds go back where they belong: Play next
 * right after the playing track, Add to queue behind the playlist.
 */
fun unshuffled(
    orig: List<Track>,
    heard: Set<String>,
    playingId: String,
    fallback: Int,
): Pair<MutableList<Track>, Int> {
    val idx = orig.indexOfFirst { it.videoId == playingId }.takeIf { it >= 0 } ?: fallback.coerceIn(0, maxOf(orig.size - 1, 0))
    val kept = orig.filterIndexed { i, t -> i <= idx || t.videoId !in heard }
    val tail = kept.drop(idx + 1)
    val (next, rest) = tail.partition { it.queued }
    val (added, playlist) = rest.partition { it.queuedEnd }
    return (kept.take(idx + 1) + next + playlist + added).toMutableList() to idx
}

/** The unplayed manual adds, carried into a new queue on a context switch. */
fun upcomingQueued(
    items: List<Track>,
    current: Int,
): List<Track> = items.drop(current + 1).filter { it.queued || it.queuedEnd }

/**
 * Shuffle only what is upcoming. The leading Play next run keeps its place (an album queued that
 * way is shuffled within itself), then the playlist, then the Add to queue tracks in their order,
 * then autoplay, each group shuffled within itself. With [whole], the playlist and the adds are one
 * mix. Dynamic shuffle's suggestions come out first and are lined up again behind the new order
 * ([interleaveSuggestions]), so they stay spread through it instead of clumping.
 */
fun shuffleUpcoming(
    items: MutableList<Track>,
    current: Int,
    whole: Boolean,
) {
    val first = (current + 1).coerceAtMost(items.size)
    val upcoming = items.subList(first, items.size)
    val lifted = upcoming.filter { it.suggested }
    if (lifted.isNotEmpty()) upcoming.removeAll { it.suggested }
    var start = first
    while (start < items.size && (items[start].queued || (!whole && items[start].queuedEnd))) start++
    shuffleAddedRuns(items.subList(first, start))
    if (start < items.size) {
        val rest = items.subList(start, items.size)
        if (whole) {
            rest.shuffle()
            rest.sortBy { it.autoplay }
        } else {
            rest.sortWith(compareBy<Track>({ it.autoplay }, { it.queuedEnd }))
            val playlist = rest.takeWhile { !it.autoplay && !it.queuedEnd }.size
            val added = playlist + rest.drop(playlist).takeWhile { !it.autoplay }.size
            rest.subList(0, playlist).shuffle()
            shuffleAddedRuns(rest.subList(playlist, added))
            rest.subList(added, rest.size).shuffle()
        }
    }
    interleaveSuggestions(items, current, lifted, whole)
}

/** Dynamic shuffle's spacing: this many of the playlist's own tracks, then a suggestion. */
const val DYNAMIC_EVERY = 2

/** Dynamic shuffle asks for more suggestions once this few are left ahead. */
const val DYNAMIC_AHEAD = 3

/**
 * A row a suggestion may follow: one of the playlist's own tracks. Not a Play next row, and not an
 * Add to queue row either, unless the whole queue is shuffled as one mix.
 */
fun takesSuggestion(
    track: Track,
    whole: Boolean,
): Boolean = !track.suggested && !track.autoplay && !track.queued && (whole || !track.queuedEnd)

/**
 * Where suggestions go, as indices into [items] before any goes in: one after every [DYNAMIC_EVERY]
 * playlist tracks, carrying on after the last suggestion already there so nothing in place moves.
 * Only past [pivot] (the track after the playing one, which the player is already loading), and not
 * into autoplay. The count runs back from there to the last suggestion, so the tracks already heard
 * count: the playing one is the first of every three, not a free one before the count. A count that
 * comes due inside a Play next block waits for it to end: a suggestion only follows a playlist track.
 */
fun suggestionSlots(
    items: List<Track>,
    pivot: Int,
    whole: Boolean,
): List<Int> {
    val start = (pivot + 1).coerceIn(0, items.size)
    var at = items.subList(start, items.size).indexOfLast { it.suggested }.let { if (it < 0) start else start + it + 1 }
    var run = items.subList(0, at).asReversed().takeWhile { !it.suggested }.count { takesSuggestion(it, whole) }
    val slots = mutableListOf<Int>()
    while (true) {
        if (run >= DYNAMIC_EVERY && at > 0 && takesSuggestion(items[at - 1], whole)) {
            slots += at
            run = 0
        }
        if (at >= items.size || items[at].autoplay) return slots
        if (takesSuggestion(items[at], whole)) run++
        at++
    }
}

/** Line [fresh] up in [suggestionSlots], marked. What doesn't fit is dropped. Returns how many went in. */
fun interleaveSuggestions(
    items: MutableList<Track>,
    pivot: Int,
    fresh: List<Track>,
    whole: Boolean,
): Int {
    val remaining = fresh.toMutableList()
    fun artist(track: Track?): String? =
        track?.artists?.firstOrNull()?.let { it.id ?: it.name.lowercase() }
    val placed = suggestionSlots(items, pivot, whole).mapNotNull { at ->
        if (remaining.isEmpty()) return@mapNotNull null
        val adjacent = setOfNotNull(artist(items.getOrNull(at - 1)), artist(items.getOrNull(at)))
        val candidate = remaining.indexOfFirst { artist(it) !in adjacent }.coerceAtLeast(0)
        at to remaining.removeAt(candidate)
    }
    // Back to front, so each index is still the one it was computed against.
    for ((at, track) in placed.asReversed()) items.add(at, track.unmarked().copy(suggested = true))
    return placed.size
}

/**
 * The track dynamic shuffle's next radio page should be anchored on, when it wants one: the playing
 * track. Null while more than [DYNAMIC_AHEAD] suggestions are lined up, or when there's nowhere left
 * to put another ([suggestionSlots]).
 */
fun QueueState.suggestionAnchor(whole: Boolean): String? {
    if (!dynamic) return null
    val playing = items.getOrNull(current) ?: return null
    val ahead = items.subList(current + 1, items.size).takeWhile { !it.autoplay }
    if (ahead.count { it.suggested } > DYNAMIC_AHEAD) return null
    if (suggestionSlots(items, current + 1, whole).isEmpty()) return null
    return playing.videoId
}

/**
 * A suggestion page for [anchor] arrived. The playlist's radio is mostly the playlist: what the queue
 * holds goes, and so do the pages a background walk hasn't reached in [QueueState.items] yet but has
 * in the snapshot. The rest is lined up behind the next track. An anchor whose page had nothing new
 * is marked dry; one with nowhere to put it isn't, since a page walked in later makes room. Returns
 * how many went in.
 */
fun QueueState.absorbSuggestions(
    fresh: List<Track>,
    anchor: String,
    whole: Boolean,
): Int {
    val have = (items + shuffleOrig.orEmpty()).flatMapTo(HashSet()) { listOfNotNull(it.videoId, it.counterpart?.videoId) }
    val left = fresh.filter { have.add(it.videoId) }
    if (left.isEmpty()) suggestDry = epoch to anchor
    return interleaveSuggestions(items, current + 1, left, whole)
}

/** Inside a run of manual adds, shuffle each block that came from one album or playlist. */
fun shuffleAddedRuns(items: MutableList<Track>) {
    var i = 0
    while (i < items.size) {
        val from = items[i].queuedFrom
        if (from == null) {
            i++
            continue
        }
        var end = i + 1
        while (end < items.size && items[end].queuedFrom == from) end++
        items.subList(i, end).shuffle()
        i = end
    }
}

/** A mix is an endless generated feed: autoplay tops it up, so its pages aren't walked. */
fun isMix(sourceId: String?): Boolean = sourceId?.removePrefix("VL")?.startsWith("RD") == true

/** A fresh queue shuffled around the clicked track: it plays first. Returns the new index, 0. */
fun shuffleNewQueue(
    items: MutableList<Track>,
    start: Int,
): Int {
    if (items.isNotEmpty()) {
        val i = start.coerceAtMost(items.lastIndex)
        items[0] = items[i].also { items[i] = items[0] }
        shuffleUpcoming(items, 0, false)
    }
    return 0
}

/**
 * How the queue sheet lays the queue out (desktop's queue.ts): one list in play order, split once,
 * where autoplay's upcoming tracks begin. Autoplay tracks already played are ordinary rows.
 */
class QueueView(
    /** First index drawn under the Autoplay divider; the list's size when there is none. */
    val autoplayFrom: Int,
    /** Upcoming Play next and Add to queue tracks: what Clear queue removes. */
    val queued: Int,
    /** What plays before the queue ends or autoplay takes over, and its length in seconds. */
    val leftCount: Int,
    val leftSecs: Int,
)

fun queueView(
    items: List<Track>,
    current: Int,
): QueueView {
    val upcoming = (current + 1).coerceAtLeast(0) until items.size
    // Once autoplay starts the rest goes with it: a row dragged in among its tracks plays there.
    val autoplayFrom = upcoming.firstOrNull { items[it].autoplay } ?: items.size
    val left = upcoming.first until autoplayFrom
    return QueueView(
        autoplayFrom = autoplayFrom,
        queued = upcoming.count { items[it].queued || items[it].queuedEnd },
        leftCount = left.count(),
        leftSecs = left.sumOf { items[it].durationSeconds ?: clockSecs(items[it].duration) },
    )
}

/** "3:45" or "1:02:03" in seconds; 0 for anything else. */
fun clockSecs(s: String?): Int {
    if (s == null || !Regex("""^\d+(:\d{1,2}){1,2}$""").matches(s)) return 0
    return s.split(':').fold(0) { acc, part -> acc * 60 + part.toInt() }
}
