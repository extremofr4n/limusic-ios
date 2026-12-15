package com.simohypers.limusic.ui.component

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import com.simohypers.limusic.viewModel.SharedViewModel
import limusic.composeapp.generated.resources.named_queues
import limusic.composeapp.generated.resources.named_queue_name
import limusic.composeapp.generated.resources.named_queue_save
import limusic.composeapp.generated.resources.named_queue_restore
import limusic.composeapp.generated.resources.named_queue_delete
import limusic.composeapp.generated.resources.named_queue_to_playlist
import limusic.composeapp.generated.resources.close
import limusic.composeapp.generated.resources.cancel
import androidx.compose.material3.LocalContentColor
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.Crossfade
import limusic.composeapp.generated.resources.drag_to_reorder
import com.simohypers.limusic.ui.icon.Lock
import com.simohypers.limusic.ui.icon.LockOpen
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.runtime.saveable.rememberSaveable
import com.simohypers.limusic.ui.theme.rounded
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import com.simohypers.limusic.domain.data.model.browse.album.Track
import com.simohypers.limusic.domain.manager.DataStoreManager
import com.simohypers.limusic.domain.data.model.listentogether.LinkRemote
import com.simohypers.limusic.domain.mediaservice.handler.MediaPlayerHandler
import com.simohypers.limusic.domain.repository.DeviceLinkRepository
import com.simohypers.limusic.domain.mediaservice.handler.RepeatState
import com.simohypers.limusic.domain.mediaservice.queue.queueView
import com.simohypers.limusic.domain.utils.toSongEntity
import com.simohypers.limusic.expect.ui.isLyricsBlurSupported
import com.simohypers.limusic.ui.icon.AllInclusive
import com.simohypers.limusic.ui.icon.Favorite
import com.simohypers.limusic.ui.icon.FavoriteBorder
import com.simohypers.limusic.ui.icon.KeyboardArrowDown
import com.simohypers.limusic.ui.icon.MoreVert
import com.simohypers.limusic.ui.icon.PlaylistAdd
import com.simohypers.limusic.ui.icon.LimusicIcons
import com.simohypers.limusic.ui.icon.Undo
import com.simohypers.limusic.ui.screen.player.content.FrostedCover
import com.simohypers.limusic.ui.screen.player.content.immersive.immersiveFadeBetween
import com.simohypers.limusic.ui.screen.player.content.immersive.immersiveVerticalFadeEdges
import com.simohypers.limusic.ui.theme.AppThemeContent
import com.simohypers.limusic.ui.theme.typo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import multiplatform.network.cmptoast.ToastGravity
import multiplatform.network.cmptoast.showToast
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import limusic.composeapp.generated.resources.Res
import limusic.composeapp.generated.resources.back_to
import limusic.composeapp.generated.resources.clear_queue
import limusic.composeapp.generated.resources.duration_hours_short
import limusic.composeapp.generated.resources.duration_minutes_short
import limusic.composeapp.generated.resources.empty_queue
import limusic.composeapp.generated.resources.endless_queue
import limusic.composeapp.generated.resources.now_playing
import limusic.composeapp.generated.resources.queue
import limusic.composeapp.generated.resources.queue_ends
import limusic.composeapp.generated.resources.queue_move_below_playing
import limusic.composeapp.generated.resources.queue_unlock_to_reorder
import limusic.composeapp.generated.resources.songs_left
import limusic.composeapp.generated.resources.songs_left_one

/**
 * The queue sheet, the mini player's way into the queue: [QueueTopBar], the song playing
 * ([SongHeader]), [QueueActions] and [QueueList] on the frosted cover. The Classic player shows the
 * same parts as its own Queue view.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueBottomSheet(
    onDismiss: () -> Unit,
    navController: NavController,
    /** Closes whatever screen hosts this sheet, before a row's sheet opens an artist or album page. */
    onNavigateToOtherScreen: () -> Unit,
    musicServiceHandler: MediaPlayerHandler = koinInject<MediaPlayerHandler>(),
) {
    AppThemeContent {
        val scope = rememberCoroutineScope()
        val colors = rememberSurfaceDarkColors()
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val nowPlaying by musicServiceHandler.nowPlaying.collectAsStateWithLifecycle()
        val control by musicServiceHandler.controlState.collectAsStateWithLifecycle()
        var nowPlayingMore by remember { mutableStateOf(false) }
        var reordering by rememberSaveable { mutableStateOf(false) }
        // The row whose ⋮ was tapped, as its queue position and the track that was there.
        var moreFor by remember { mutableStateOf<Pair<Int, Track>?>(null) }

        if (nowPlayingMore) {
            NowPlayingBottomSheet(
                onDismiss = { nowPlayingMore = false },
                navController = navController,
                song = null, // the song playing, as the player's own menu
                onNavigateToOtherScreen = onNavigateToOtherScreen,
            )
        }
        moreFor?.let { (index, track) ->
            NowPlayingBottomSheet(
                onDismiss = { moreFor = null },
                navController = navController,
                song = track.toSongEntity(),
                queuePosition = QueuePosition(index, track.videoId),
                onNavigateToOtherScreen = onNavigateToOtherScreen,
            )
        }

        ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = colors.container,
            contentColor = colors.content,
            dragHandle = {},
            sheetState = sheetState,
            modifier = Modifier.fillMaxHeight(),
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
            shape = RectangleShape,
        ) {
            Box(Modifier.fillMaxSize()) {
                if (isLyricsBlurSupported()) FrostedCover(nowPlaying?.metadata?.artworkUri, wash = colors.container, washFrom = 0.62f, washTo = 0.85f)
                Column(Modifier.fillMaxSize().padding(WindowInsets.statusBars.asPaddingValues())) {
                    QueueTopBar(
                        onClose = {
                            scope.launch {
                                sheetState.hide()
                                onDismiss()
                            }
                        },
                        reordering = reordering,
                        onReorderingChange = { reordering = it },
                    )
                    QueueActions()
                    QueueList(
                        onMore = { index, track -> moreFor = index to track },
                        bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                        // Over the frosted cover where there is one; otherwise the plain sheet.
                        overCover = isLyricsBlurSupported(),
                        reordering = reordering,
                        modifier = Modifier.weight(1f),
                    ) {
                        nowPlaying?.takeIf { it.mediaId.isNotEmpty() }?.let { item ->
                            SongHeader(
                                thumbnail = item.metadata.artworkUri,
                                title = item.metadata.title.orEmpty(),
                                artist = item.metadata.artist.orEmpty(),
                                liked = control.isLiked,
                                onLike = musicServiceHandler::toggleLike,
                                onMore = { nowPlayingMore = true },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The chevron ([onClose]), "Queue" over where it plays from and what is left, then the lock
 * ([reordering] when open: the rows can be dragged, by their handles or a long press) and the
 * Autoplay switch.
 */
@Composable
internal fun QueueTopBar(
    onClose: () -> Unit,
    reordering: Boolean,
    onReorderingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    musicServiceHandler: MediaPlayerHandler = koinInject(),
    dataStoreManager: DataStoreManager = koinInject(),
) {
    val scope = rememberCoroutineScope()
    val colors = rememberSurfaceDarkColors()
    val queueData by musicServiceHandler.queueData.collectAsStateWithLifecycle()
    val current by musicServiceHandler.currentSongIndex.collectAsStateWithLifecycle()
    val ownAutoplay by dataStoreManager.endlessQueue.map { it == DataStoreManager.TRUE }.collectAsStateWithLifecycle(true)
    // The switch is the playing device's: the computer's own while this phone controls it.
    val deviceLink = koinInject<DeviceLinkRepository>()
    val link by deviceLink.link.collectAsStateWithLifecycle()
    val remoteAutoplay = link.playerQueue?.autoplay?.takeIf { link.controlling }
    val autoplay = remoteAutoplay ?: ownAutoplay
    val items = queueData?.data?.listTracks.orEmpty()
    val view = remember(items, current) { queueView(items, current) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.padding(start = 4.dp, end = 8.dp)) {
        IconButton(onClick = onClose) {
            Icon(LimusicIcons.KeyboardArrowDown, contentDescription = null, tint = colors.content)
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(Res.string.queue), style = typo().titleMedium, color = colors.content)
            val summary = queueSummary(queueData?.data?.playlistName?.ifBlank { null }, view.leftCount, view.leftSecs)
            if (summary.isNotEmpty()) {
                Text(summary, style = typo().bodySmall, color = colors.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // A guest follows the host: no switch, no clearing, no reordering of its own.
        if (!musicServiceHandler.followingRoom && items.isNotEmpty()) {
            IconToggleButton(
                checked = reordering,
                onCheckedChange = onReorderingChange,
                colors =
                    IconButtonDefaults.iconToggleButtonColors(
                        contentColor = colors.subtitle,
                        checkedContentColor = MaterialTheme.colorScheme.primary,
                        checkedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    ),
            ) {
                QueueLockIcon(open = reordering, contentDescription = stringResource(Res.string.drag_to_reorder))
            }
            Text(stringResource(Res.string.endless_queue), style = typo().labelSmall, color = colors.subtitle)
            Switch(
                checked = autoplay,
                onCheckedChange = { on ->
                    if (remoteAutoplay != null) deviceLink.remote(LinkRemote.SetAutoplay(on)) else scope.launch { dataStoreManager.setEndlessQueue(on) }
                },
                modifier = Modifier.scale(0.75f),
            )
        }
    }
}

/**
 * The queue laid out like desktop's queue panel (QueueList.svelte): one list in play order. It opens
 * on the playing row with what comes next under it and what came before a scroll away above;
 * autoplay's upcoming tracks sit under their own divider, the part the switch takes away. The list
 * fades out at both ends. While the playing row is out of sight, [header] (the song playing) fades in
 * over the top of the list, and the rows under it fade out.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun QueueList(
    /** A row's ⋮: its queue position and the track there. */
    onMore: (Int, Track) -> Unit,
    /** Room kept under the list for the navigation bar, when the list runs to the screen's bottom. */
    bottomInset: Dp,
    /** The list is drawn over the cover (a blur or its colours), not on a solid surface: picks the dragged row's lift. */
    overCover: Boolean,
    /** Unlocked: the upcoming rows show their drag handles and a long press drags too. */
    reordering: Boolean,
    modifier: Modifier = Modifier,
    musicServiceHandler: MediaPlayerHandler = koinInject(),
    dataStoreManager: DataStoreManager = koinInject(),
    header: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val colors = rememberSurfaceDarkColors()
    val density = LocalDensity.current
    val queueData by musicServiceHandler.queueData.collectAsStateWithLifecycle()
    val current by musicServiceHandler.currentSongIndex.collectAsStateWithLifecycle()
    val repeat by musicServiceHandler.controlState.map { it.repeatState }.collectAsStateWithLifecycle(RepeatState.None)
    val autoplay by dataStoreManager.endlessQueue.map { it == DataStoreManager.TRUE }.collectAsStateWithLifecycle(true)
    val items = queueData?.data?.listTracks.orEmpty()
    val view = remember(items, current) { queueView(items, current) }
    val canEdit = !musicServiceHandler.followingRoom
    val hasAutoplay = view.autoplayFrom < items.size

    // Lazy rows are the queue rows plus the Autoplay divider in front of autoplay's tracks.
    fun lazyIndex(i: Int) = if (hasAutoplay && i >= view.autoplayFrom) i + 1 else i

    // Keyed by track and copy, never by position: history trimmed off the front must not
    // re-key every row, or the list loses its anchor and jumps.
    val keys =
        remember(items) {
            val seen = HashMap<String, Int>(items.size)
            items.map { t ->
                val n = seen.getOrElse(t.videoId) { 0 }
                seen[t.videoId] = n + 1
                "row:${t.videoId}#$n"
            }
        }
    // The lazy rows in order, the divider among them, so a dragged row can pass it like any other.
    val entries =
        remember(keys, view.autoplayFrom) {
            buildList {
                keys.forEachIndexed { i, key ->
                    if (i == view.autoplayFrom) add(QueueEntry(AUTOPLAY_KEY, -1))
                    add(QueueEntry(key, i))
                }
            }
        }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = lazyIndex(current.coerceAtLeast(0)))
    val belowPlaying = stringResource(Res.string.queue_move_below_playing)
    val unlockToReorder = stringResource(Res.string.queue_unlock_to_reorder)
    val dragDropState =
        rememberDragDropState(
            listState,
            // Only over the upcoming rows: the playing track and the history stay put. Pulled above
            // them, the row stops under the playing one and says why.
            canMoveTo = { lazy -> canEdit && lazy > lazyIndex(current) && lazy <= entries.lastIndex },
            onBlocked = { showToast(belowPlaying, ToastGravity.Bottom) },
        ) { from, to ->
            // Back from list positions to queue positions; the divider counts as autoplay's first row.
            fun queueIndex(i: Int) = if (hasAutoplay && i > view.autoplayFrom) i - 1 else i
            val src = queueIndex(from)
            val dst = if (hasAutoplay && to == view.autoplayFrom && src < to) to - 1 else queueIndex(to)
            musicServiceHandler.moveInQueue(src, dst)
        }
    val rows = dragDropState.arrange(entries)
    val currentKeys by rememberUpdatedState(keys)
    // colors.content is the rows' text colour (white under force-dark), colors.container the sheet's.
    val liftColor = if (overCover) translucentLift(colors.content) else tonalLift(colors.container, colors.content)
    // The row just tapped: it is already under the finger, so the list stays put for it.
    var clicked by remember { mutableStateOf<String?>(null) }

    // Follow the play pointer: the playing row keeps its place on screen, as long as it was on
    // screen; a different queue altogether opens on its playing row.
    val playingKey = keys.getOrNull(current)
    var followed by remember { mutableStateOf(playingKey) }
    LaunchedEffect(playingKey) {
        // The list and the play index come down two separate flows, so taking a song out above
        // the playing one shows for a moment the old index over the new list, which names the
        // next row as playing. Let that settle, or the list scrolls a row away and back by itself.
        delay(FOLLOW_SETTLE_MS)
        val from = followed
        followed = playingKey
        if (playingKey == null || from == null || from == playingKey) return@LaunchedEffect
        if (clicked == playingKey) {
            clicked = null
            return@LaunchedEffect
        }
        if (from !in keys) {
            listState.scrollToItem(lazyIndex(current))
            return@LaunchedEffect
        }
        withFrameNanos { } // this frame's layout first, so the offsets are the new list's
        val visible = listState.layoutInfo.visibleItemsInfo
        val old = visible.firstOrNull { it.key == from } ?: return@LaunchedEffect
        val new = visible.firstOrNull { it.key == playingKey }
        if (new != null) listState.animateScrollBy((new.offset - old.offset).toFloat()) else listState.scrollToItem(lazyIndex(current))
    }
    val playingLazy by rememberUpdatedState(lazyIndex(current))
    val currentPlayingKey by rememberUpdatedState(playingKey)
    val away by remember {
        derivedStateOf {
            val key = currentPlayingKey
            val visible = listState.layoutInfo.visibleItemsInfo
            // Not laid out yet isn't away: the list opens on the playing row.
            key != null && visible.isNotEmpty() && dragDropState.currentIndexOfDraggedItem == null &&
                visible.none { it.key == key }
        }
    }
    val awayAbove by remember { derivedStateOf { listState.firstVisibleItemIndex > playingLazy } }
    var headerHeight by remember { mutableStateOf(72.dp) }
    // How far down the rows are cleared for the header: they fade back in just under it.
    val clear by animateDpAsState(if (away) headerHeight else 0.dp, label = "queueHeaderClear")

    Box(modifier) {
        QuickLongPressBox(
            gesture =
                // Not keyed on the playing index: a song ending mid-drag mustn't drop the row in hand.
                Modifier.pointerInput(canEdit, reordering) {
                    if (!canEdit) return@pointerInput
                    if (!reordering) {
                        // Locked: a long press on a row that could move says where the lock is.
                        detectLockedLongPress { offset ->
                            val item = dragDropState.itemAt(offset)
                            val movable = item != null && (item.key as? String) in currentKeys && item.index > playingLazy
                            if (movable) showToast(unlockToReorder, ToastGravity.Bottom)
                            movable
                        }
                        return@pointerInput
                    }
                    detectDragGesturesAfterLongPress(
                        onDragStart = { offset ->
                            // Only songs, not the divider; canMoveTo keeps it to the upcoming ones.
                            val key = dragDropState.itemAt(offset)?.key as? String
                            if (key != null && key in currentKeys) dragDropState.onDragStart(offset)
                        },
                        onDrag = { change, offset ->
                            change.consume()
                            // Also scrolls the list while the row is held near its top or bottom.
                            dragDropState.onDrag(offset)
                        },
                        onDragEnd = { dragDropState.onDragInterrupted(true) },
                        onDragCancel = { dragDropState.onDragInterrupted() },
                    )
                },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                state = listState,
                // The top padding matches the top fade, so the playing row it opens on is clear
                // of it, with a faded glimpse of what played before above.
                contentPadding = PaddingValues(top = TOP_FADE, bottom = 72.dp + bottomInset),
                modifier =
                    Modifier
                        .fillMaxSize()
                        .immersiveVerticalFadeEdges(topFade = 0.dp, bottomFade = BOTTOM_FADE)
                        .immersiveFadeBetween(transparentAt = clear, opaqueAt = clear + TOP_FADE),
            ) {
                if (items.isEmpty()) {
                    item {
                        Text(
                            stringResource(Res.string.empty_queue),
                            style = typo().bodyMedium,
                            color = colors.subtitle,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
                // The songs and autoplay's divider in one run, so a row dragged past the divider
                // stays the same item (and keeps the drag going in its handle).
                itemsIndexed(rows, key = { _, entry -> entry.key }) { lazy, entry ->
                    val i = entry.index
                    val track = items.getOrNull(i)
                    if (track == null) {
                        Column(Modifier.animateItem()) {
                            HorizontalDivider(color = colors.handle.copy(alpha = 0.5f), modifier = Modifier.padding(top = 8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                            ) {
                                Icon(LimusicIcons.AllInclusive, contentDescription = null, tint = colors.subtitle, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(Res.string.endless_queue), style = typo().labelMedium, color = colors.subtitle)
                            }
                        }
                        return@itemsIndexed
                    }
                    val movable = canEdit && i > current
                    QueueRow(
                        index = i,
                        track = track,
                        playing = i == current,
                        dragDropState = dragDropState,
                        key = entry.key,
                        lazy = lazy,
                        liftColor = liftColor,
                        canRemove = canEdit && i != current,
                        movable = movable,
                        reordering = reordering,
                        onMoveUp = if (movable && i - 1 > current) ({ musicServiceHandler.moveInQueue(i, i - 1) }) else null,
                        onMoveDown = if (movable && i + 1 < items.size) ({ musicServiceHandler.moveInQueue(i, i + 1) }) else null,
                        onRemove = { musicServiceHandler.removeFromQueueIfStillThere(i, track.videoId) },
                        onPlay = {
                            clicked = keys[i]
                            musicServiceHandler.playMediaItemInMediaSource(i)
                        },
                        onMore = { onMore(i, track) },
                    )
                }
                // Said once, where the list stops, rather than leaving it to look unfinished.
                if (canEdit && items.isNotEmpty() && view.leftCount == 0 && !hasAutoplay && !autoplay && repeat == RepeatState.None) {
                    item(key = "ends") {
                        Text(
                            stringResource(Res.string.queue_ends),
                            style = typo().bodySmall,
                            color = colors.subtitle,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        }
        AnimatedVisibility(visible = away, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Box(Modifier.fillMaxWidth().onSizeChanged { headerHeight = with(density) { it.height.toDp() } }) { header() }
        }
        // The way back to the playing row once the list has scrolled it off screen.
        val pillAlpha by animateFloatAsState(if (away) 1f else 0f)
        if (pillAlpha > 0f) {
            Surface(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp + bottomInset)
                        .graphicsLayer { alpha = pillAlpha },
                onClick = { scope.launch { listState.animateScrollToItem(playingLazy) } },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 6.dp,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Icon(
                        LimusicIcons.KeyboardArrowDown,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp).rotate(if (awayAbove) 180f else 0f),
                    )
                    Text(stringResource(Res.string.now_playing), style = typo().labelLarge)
                }
            }
        }
    }
}

private val TOP_FADE = 24.dp
private const val FOLLOW_SETTLE_MS = 64L
private val BOTTOM_FADE = 64.dp
private const val AUTOPLAY_KEY = "autoplay"

/** A lazy row of the queue list: the song at queue position [index], or autoplay's divider (-1). */
private data class QueueEntry(
    val key: String,
    val index: Int,
)

/** The song playing: cover, title and artist, then add to playlist (when given), like and its menu. */
@Composable
internal fun SongHeader(
    thumbnail: String?,
    title: String,
    artist: String,
    liked: Boolean,
    onLike: () -> Unit,
    onMore: () -> Unit,
    onAddToPlaylist: (() -> Unit)? = null,
) {
    val colors = rememberSurfaceDarkColors()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 8.dp)) {
        AsyncImage(
            model = thumbnail,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            placeholder = rememberHolderPainter(),
            error = rememberHolderPainter(),
            modifier = Modifier.size(56.dp).clip(rounded(8.dp)),
        )
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = typo().titleSmall, fontWeight = FontWeight.SemiBold, color = colors.content, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(artist, style = typo().bodySmall, color = colors.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onAddToPlaylist != null) {
            IconButton(onClick = onAddToPlaylist, modifier = Modifier.size(40.dp)) {
                Icon(LimusicIcons.PlaylistAdd, contentDescription = null, tint = colors.content)
            }
        }
        IconButton(onClick = onLike, modifier = Modifier.size(40.dp)) {
            Icon(if (liked) LimusicIcons.Favorite else LimusicIcons.FavoriteBorder, contentDescription = null, tint = colors.content)
        }
        IconButton(onClick = onMore, modifier = Modifier.size(40.dp)) {
            Icon(LimusicIcons.MoreVert, contentDescription = null, tint = colors.content)
        }
    }
}

/** Where the queue plays from and what is left of it, as one line: "Liked songs · 12 songs left · 48 min". */
@Composable
private fun queueSummary(
    sourceName: String?,
    leftCount: Int,
    leftSecs: Int,
): String {
    val parts = mutableListOf<String>()
    sourceName?.let { parts += it }
    if (leftCount > 0) {
        parts += if (leftCount == 1) stringResource(Res.string.songs_left_one) else stringResource(Res.string.songs_left, leftCount)
        val mins = (leftSecs + 30) / 60
        val hours = mins / 60
        val time =
            listOfNotNull(
                if (hours > 0) stringResource(Res.string.duration_hours_short, hours) else null,
                if (mins % 60 > 0) stringResource(Res.string.duration_minutes_short, mins % 60) else null,
            ).joinToString(" ")
        if (time.isNotEmpty()) parts += time
    }
    return parts.joinToString(" · ")
}

/**
 * The queue's lock, open while the rows can be reordered. A change crossfades it and swings it a
 * little, the way a padlock gives when it clicks; the first frame shows it as it is.
 */
@Composable
internal fun QueueLockIcon(
    open: Boolean,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) {
    val swing = remember { Animatable(0f) }
    var shown by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        if (open == shown) return@LaunchedEffect
        shown = open
        swing.snapTo(if (open) -LOCK_SWING_DEGREES else LOCK_SWING_DEGREES)
        swing.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
    }
    Crossfade(open, animationSpec = tween(LOCK_FADE_MS), modifier = modifier.graphicsLayer { rotationZ = swing.value }, label = "queueLock") { isOpen ->
        Icon(if (isOpen) LimusicIcons.LockOpen else LimusicIcons.Lock, contentDescription = contentDescription, tint = tint)
    }
}

private const val LOCK_SWING_DEGREES = 10f
private const val LOCK_FADE_MS = 150

/** "Back to …" and Clear queue, only when one of them applies. */
@Composable
internal fun QueueActions(musicServiceHandler: MediaPlayerHandler = koinInject()) {
    val queueData by musicServiceHandler.queueData.collectAsStateWithLifecycle()
    val current by musicServiceHandler.currentSongIndex.collectAsStateWithLifecycle()
    val items = queueData?.data?.listTracks.orEmpty()
    val queued = remember(items, current) { queueView(items, current).queued }
    val prevTrack = queueData?.data?.prevTrack
    // Only what was added by hand: Play next and Add to queue, not the playlist.
    val canClear = !musicServiceHandler.followingRoom && queued > 0
    val showSaved = !musicServiceHandler.followingRoom
    if (prevTrack == null && !canClear && !showSaved) return
    val shared: SharedViewModel = koinInject()
    var saved by remember { mutableStateOf(false) }
    var toPlaylist by remember { mutableStateOf<List<Track>?>(null) }
    if (saved) {
        NamedQueuesDialog(shared, items.isNotEmpty(), onDismiss = { saved = false },
            onConvert = { toPlaylist = it })
    }
    toPlaylist?.let { SaveTracksSheet(it, onDismiss = { toPlaylist = null }) }
    val colors = rememberSurfaceDarkColors()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
        // Clicking a song throws the queue away; the one just played is in the queue kept.
        if (prevTrack != null) {
            TextButton(onClick = musicServiceHandler::backToPrevious, modifier = Modifier.weight(1f, fill = false)) {
                Icon(LimusicIcons.Undo, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.subtitle)
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(Res.string.back_to, prevTrack),
                    style = typo().labelLarge,
                    color = colors.subtitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showSaved) {
            TextButton(onClick = { saved = true }) { Text(stringResource(Res.string.named_queues)) }
        }
        Spacer(Modifier.weight(1f))
        if (canClear) {
            TextButton(onClick = musicServiceHandler::clearQueued) {
                Text(stringResource(Res.string.clear_queue), style = typo().labelLarge, color = colors.subtitle)
            }
        }
    }
}

@Composable
private fun NamedQueuesDialog(
    shared: SharedViewModel,
    canSave: Boolean,
    onDismiss: () -> Unit,
    onConvert: (List<Track>) -> Unit,
) {
    val queues by shared.namedQueues.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.named_queues)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (canSave) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(80) },
                        label = { Text(stringResource(Res.string.named_queue_name)) },
                        singleLine = true,
                    )
                    TextButton(
                        enabled = name.isNotBlank() && queues.size < 12 && queues.none { it.name.equals(name.trim(), true) },
                        onClick = { shared.saveNamedQueue(name); name = "" },
                    ) { Text(stringResource(Res.string.named_queue_save)) }
                }
                for (queue in queues) {
                    Text(queue.name, style = typo().labelLarge)
                    TextButton(onClick = {
                        if (shared.restoreNamedQueue(queue)) onDismiss()
                    }) { Text(stringResource(Res.string.named_queue_restore)) }
                    TextButton(onClick = {
                        onDismiss()
                        onConvert(queue.tracks)
                    }) { Text(stringResource(Res.string.named_queue_to_playlist)) }
                    TextButton(onClick = { shared.deleteNamedQueue(queue.name) }) {
                        Text(stringResource(Res.string.named_queue_delete))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.close)) } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LazyItemScope.QueueRow(
    index: Int,
    track: Track,
    playing: Boolean,
    dragDropState: DragDropState,
    key: String,
    lazy: Int,
    liftColor: Color,
    /** A leftward swipe may take it off the queue: false for the playing row and for a guest. */
    canRemove: Boolean,
    /** Has a drag handle: an upcoming row, and not for a guest. */
    movable: Boolean,
    /** The queue is unlocked: the handle shows. */
    reordering: Boolean,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onRemove: () -> Boolean,
    onPlay: () -> Unit,
    onMore: () -> Unit,
) {
    // Inset here rather than on the row, so the lifted card is inset and rounded like the row.
    DraggableItem(
        dragDropState = dragDropState,
        index = lazy,
        key = key,
        modifier = Modifier.padding(horizontal = 8.dp),
        liftColor = liftColor,
    ) {
        // The tint goes on a wrapper: the row applies the modifier it is given twice, so padding
        // and a background passed in there come out doubled, with strips down the sides.
        Box(
            Modifier
                .fillMaxWidth()
                .clip(rounded(8.dp))
                .then(if (playing) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) else Modifier),
        ) {
            // No swiping while a long-press drag reorders: a diagonal drag would otherwise do both.
            SwipeToRemoveQueueRow(
                index = index,
                videoId = track.videoId,
                enabled = canRemove && dragDropState.currentIndexOfDraggedItem == null,
                onRemove = onRemove,
            ) {
                SongFullWidthItems(
                    track = track,
                    isPlaying = playing,
                    suggested = track.suggested,
                    onClickListener = { onPlay() },
                    onMoreClickListener = { onMore() },
                    modifier = Modifier.fillMaxWidth(),
                    trailingView =
                        if (movable) {
                            { ReorderHandle(dragDropState, index = lazy, onMoveUp = onMoveUp, onMoveDown = onMoveDown, visible = reordering) }
                        } else {
                            null
                        },
                )
            }
        }
    }
}
