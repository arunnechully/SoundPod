package com.github.soundpod.ui.components.common

import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import coil3.compose.AsyncImage
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.ui.components.MusicBars
import com.github.soundpod.utils.DisposableListener
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.forcePlayAtIndex
import com.github.soundpod.utils.forcePlayFromBeginning
import com.github.soundpod.utils.rememberThumbnailRequest
import com.github.soundpod.utils.shouldBePlaying
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val DeletePillRed = Color(0xFFE53935)

@Immutable
data class CommonSongItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val mediaItem: MediaItem,
    val key: String = id,
    val durationSeconds: Long = 0L,
)

@Immutable
data class PlaybackStatus(
    val currentMediaId: String?,
    val isPlaying: Boolean,
)

@OptIn(UnstableApi::class)
@Composable
fun CommonSongList(
    headerHeightDp: Dp,
    headerTitle: String,
    items: List<CommonSongItem>,
    listState: LazyListState,
    thumbSizePx: Int,
    modifier: Modifier = Modifier,
    headerSubtitle: String? = null,
    thumbnailUrl: String? = null,
    thumbnailCacheKey: String? = null,
    totalDurationSeconds: Long = remember(items) { items.sumOf(CommonSongItem::durationSeconds) },
    contentPadding: PaddingValues = PaddingValues(bottom = 28.dp),
    onItemClick: ((index: Int, item: CommonSongItem) -> Unit)? = null,
    onItemLongClick: ((index: Int, item: CommonSongItem) -> Unit)? = null,
    onItemMoreClick: ((index: Int, item: CommonSongItem) -> Unit)? = null,
    onItemRemove: ((item: CommonSongItem) -> Unit)? = null,
    onShuffleClick: (() -> Unit)? = null,
    onPlayClick: (() -> Unit)? = null,
    onDownloadClick: (() -> Unit)? = null,
    onLoadMore: (() -> Unit)? = null,
    loadMoreThreshold: Int = 5,
    footerContent: (LazyListScope.() -> Unit)? = null,
) {
    val (colorPalette) = LocalAppearance.current
    val binder = LocalPlayerServiceBinder.current
    val dividerColor = remember(colorPalette.text) { colorPalette.text.copy(alpha = 0.22f) }
    var revealedItemKey by remember { mutableStateOf<String?>(null) }

    val mediaItems = remember(items) { items.map(CommonSongItem::mediaItem) }
    val songIds = remember(items) { items.map(CommonSongItem::id) }
    val downloadedSongIds = rememberDownloadedSongIds()
    val allSongsDownloaded = remember(songIds, downloadedSongIds) {
        songIds.isNotEmpty() && songIds.all { it in downloadedSongIds }
    }
    val playbackStatus = rememberCurrentPlayingState()

    val resolvedOnShuffle = onShuffleClick ?: remember(mediaItems, binder) {
        {
            if (mediaItems.isNotEmpty()) {
                binder?.stopRadio()
                binder?.player?.forcePlayFromBeginning(mediaItems.shuffled())
            }
        }
    }
    val resolvedOnPlay = onPlayClick ?: remember(mediaItems, binder) {
        {
            if (mediaItems.isNotEmpty()) {
                binder?.stopRadio()
                binder?.player?.forcePlayFromBeginning(mediaItems)
            }
        }
    }
    val resolvedOnDownload = onDownloadClick ?: remember(mediaItems, binder) {
        {
            val downloadManager = binder?.downloadManager
            if (downloadManager != null) {
                mediaItems.forEach { mediaItem ->
                    if (!downloadManager.isDownloaded(mediaItem.mediaId)) {
                        downloadManager.download(mediaItem)
                    }
                }
            }
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = contentPadding,
        modifier = modifier.fillMaxSize(),
    ) {
        item(
            key = "header",
            contentType = "header",
        ) {
            NewScreenHeader(
                headerHeightDp = headerHeightDp,
                headerTitle = headerTitle,
                headerSubtitle = headerSubtitle,
                headerSummary = songListSummaryText(
                    songCount = items.size,
                    totalDurationSeconds = totalDurationSeconds,
                ),
                thumbnailUrl = thumbnailUrl,
                thumbnailCacheKey = thumbnailCacheKey,
            )
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (items.isNotEmpty()) {
            item(
                key = "actions_row",
                contentType = "actions",
            ) {
                SongListActionsRow(
                    allSongsDownloaded = allSongsDownloaded,
                    dividerColor = dividerColor,
                    onShuffle = resolvedOnShuffle,
                    onPlay = resolvedOnPlay,
                    onDownload = resolvedOnDownload,
                )
            }
        }

        itemsIndexed(
            items = items,
            key = { _, item -> item.key },
            contentType = { _, _ -> "song" },
        ) { index, item ->
            if ((onLoadMore != null) && (index >= (items.size - loadMoreThreshold))) {
                LaunchedEffect(index, items.size) {
                    onLoadMore()
                }
            }

            Column(modifier = Modifier.animateItem()) {
                SongListItemRow(
                    songId = item.id,
                    title = item.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                    thumbSizePx = thumbSizePx,
                    isDownloaded = item.id in downloadedSongIds,
                    isRevealed = revealedItemKey == item.key,
                    isPlaying = playbackStatus.isPlaying && (playbackStatus.currentMediaId == item.id),
                    onRevealChange = if (onItemRemove != null) {
                        { revealed ->
                            revealedItemKey = when {
                                revealed -> item.key
                                revealedItemKey == item.key -> null
                                else -> revealedItemKey
                            }
                        }
                    } else {
                        null
                    },
                    onClick = {
                        revealedItemKey = null
                        if (onItemClick != null) {
                            onItemClick(index, item)
                        } else {
                            binder?.stopRadio()
                            binder?.player?.forcePlayAtIndex(mediaItems, index)
                        }
                    },
                    onLongClick = onItemLongClick?.let { handler ->
                        {
                            revealedItemKey = null
                            handler(index, item)
                        }
                    },
                    onMoreClick = onItemMoreClick?.let { handler ->
                        {
                            revealedItemKey = null
                            handler(index, item)
                        }
                    },
                    onRemove = onItemRemove?.let { handler ->
                        {
                            if (revealedItemKey == item.key) {
                                revealedItemKey = null
                            }
                            handler(item)
                        }
                    },
                )
                if (index < items.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 76.dp, end = 16.dp),
                        thickness = 0.8.dp,
                        color = dividerColor,
                    )
                }
            }
        }

        footerContent?.invoke(this)
    }
}

fun parseDurationSeconds(durationText: String?): Long {
    val raw = durationText?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
    val rawParts = raw.split(":")
    val parts = ArrayList<Long>(rawParts.size)
    for (part in rawParts) {
        val value = part.trim().toLongOrNull() ?: return 0L
        if (value < 0L) return 0L
        parts.add(value)
    }
    return when (parts.size) {
        1 -> parts[0]
        2 -> (parts[0] * 60L) + parts[1]
        3 -> (parts[0] * 3600L) + (parts[1] * 60L) + parts[2]
        else -> 0L
    }
}

@Composable
fun songListSummaryText(
    songCount: Int,
    totalDurationSeconds: Long,
): String? {
    if (songCount <= 0) return null
    val songCountText = pluralStringResource(
        id = R.plurals.number_of_songs,
        count = songCount,
        songCount,
    )
    val totalMinutes = if (totalDurationSeconds >= 60L) {
        (totalDurationSeconds + 30L) / 60L
    } else {
        0L
    }
    val hours = (totalMinutes / 60L).toInt()
    val minutes = (totalMinutes % 60L).toInt()
    val durationText = when {
        hours > 0 && minutes > 0 -> {
            val hoursPart = pluralStringResource(R.plurals.number_of_hours, hours, hours)
            val minutesPart = pluralStringResource(R.plurals.number_of_minutes, minutes, minutes)
            "$hoursPart $minutesPart"
        }

        hours > 0 -> pluralStringResource(R.plurals.number_of_hours, hours, hours)
        minutes > 0 -> pluralStringResource(R.plurals.number_of_minutes, minutes, minutes)
        totalDurationSeconds > 0L -> pluralStringResource(
            R.plurals.number_of_seconds,
            totalDurationSeconds.toInt(),
            totalDurationSeconds.toInt(),
        )

        else -> null
    }
    return if (durationText != null) "$songCountText, $durationText" else songCountText
}

@OptIn(UnstableApi::class)
@Composable
fun rememberDownloadedSongIds(): Set<String> {
    val binder = LocalPlayerServiceBinder.current
    var downloadedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(binder) {
        val downloadManager = binder?.downloadManager
        combine(
            db.downloadedSongIds(),
            binder?.downloadChanges?.onStart { emit(Unit) } ?: flowOf(Unit),
        ) { ids, _ ->
            if (downloadManager == null) {
                emptySet()
            } else {
                ids.filterTo(HashSet(ids.size)) { id -> downloadManager.isDownloaded(id) }
            }
        }.distinctUntilChanged().collect { downloadedIds = it }
    }

    return downloadedIds
}

@OptIn(UnstableApi::class)
@Composable
fun rememberAllSongsDownloaded(songIds: List<String>): Boolean {
    val downloadedIds = rememberDownloadedSongIds()
    return remember(songIds, downloadedIds) {
        songIds.isNotEmpty() && songIds.all { it in downloadedIds }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun rememberCurrentPlayingState(): PlaybackStatus {
    val binder = LocalPlayerServiceBinder.current
    val player = binder?.player
    var currentMediaId by remember(player) { mutableStateOf(player?.currentMediaItem?.mediaId) }
    var isPlayerPlaying by remember(player) { mutableStateOf(player?.shouldBePlaying == true) }

    player?.DisposableListener {
        object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                currentMediaId = mediaItem?.mediaId
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                isPlayerPlaying = player.shouldBePlaying
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isPlayerPlaying = player.shouldBePlaying
            }
        }
    }

    return PlaybackStatus(currentMediaId = currentMediaId, isPlaying = isPlayerPlaying)
}

@Composable
fun SongListActionsRow(
    allSongsDownloaded: Boolean,
    dividerColor: Color,
    onShuffle: () -> Unit,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (colorPalette) = LocalAppearance.current
    val iconButtonColors = IconButtonDefaults.filledIconButtonColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = colorPalette.iconColor,
    )
    val playButtonColors = ButtonDefaults.buttonColors(
        containerColor = colorPalette.accent.copy(alpha = 0.8f),
        contentColor = colorPalette.iconColor,
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledIconButton(
                    onClick = onShuffle,
                    shape = CircleShape,
                    colors = iconButtonColors,
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.shuffle),
                        contentDescription = stringResource(id = R.string.shuffle),
                        modifier = Modifier.size(20.dp),
                    )
                }

                Button(
                    onClick = onPlay,
                    shape = CircleShape,
                    colors = playButtonColors,
                    elevation = null,
                    contentPadding = PaddingValues(horizontal = 32.dp),
                    modifier = Modifier.height(44.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.play_all),
                        style = typography.labelLarge,
                    )
                }

                FilledIconButton(
                    onClick = onDownload,
                    shape = CircleShape,
                    colors = iconButtonColors,
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        painter = painterResource(
                            id = if (allSongsDownloaded) {
                                R.drawable.check
                            } else {
                                R.drawable.download
                            },
                        ),
                        contentDescription = stringResource(
                            id = if (allSongsDownloaded) {
                                R.string.downloaded
                            } else {
                                R.string.download
                            },
                        ),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            thickness = 0.8.dp,
            color = dividerColor,
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
fun SongListItemRow(
    songId: String,
    title: String,
    subtitle: String,
    thumbnailUrl: String?,
    thumbSizePx: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    isRevealed: Boolean = false,
    onRevealChange: ((Boolean) -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    containerColor: Color = Color.Unspecified,
    isDownloaded: Boolean? = null,
    rowKey: Any = songId,
) {
    val (colorPalette) = LocalAppearance.current
    val density = LocalDensity.current
    val hapticFeedback = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val binder = LocalPlayerServiceBinder.current

    var showFallbackIcon by remember(thumbnailUrl) {
        mutableStateOf(thumbnailUrl == null)
    }
    val imageRequest = rememberThumbnailRequest(
        url = thumbnailUrl,
        cacheKey = songId.takeIf { it.isNotBlank() }?.let(ThumbnailCache::songKey),
        sizePx = thumbSizePx,
        crossfade = false,
    )

    val resolvedIsDownloaded: Boolean
    if (isDownloaded != null) {
        resolvedIsDownloaded = isDownloaded
    } else {
        var localIsDownloaded by remember(songId) { mutableStateOf(value = false) }
        LaunchedEffect(songId, binder) {
            val downloadManager = binder?.downloadManager
            combine(
                db.isDownloaded(songId),
                binder?.downloadChanges?.onStart { emit(Unit) } ?: flowOf(Unit),
            ) { downloadedInDb, _ ->
                downloadedInDb && downloadManager?.isDownloaded(songId) == true
            }.distinctUntilChanged().collect { localIsDownloaded = it }
        }
        resolvedIsDownloaded = localIsDownloaded
    }

    val rowContent: @Composable RowScope.() -> Unit = {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(46.dp)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            if (showFallbackIcon) {
                Icon(
                    painter = painterResource(R.drawable.app_icon),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
            if (imageRequest != null) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onSuccess = { showFallbackIcon = false },
                    onError = { showFallbackIcon = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = typography.bodyMedium,
                color = colorPalette.text,
                fontSize = 15.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (resolvedIsDownloaded) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                painter = painterResource(id = R.drawable.circle_check_filled),
                contentDescription = stringResource(id = R.string.downloaded),
                tint = colorPalette.iconColor,
                modifier = Modifier.size(18.dp),
            )
        }

        if (isPlaying) {
            Spacer(modifier = Modifier.width(8.dp))
            MusicBars(
                color = colorPalette.accent,
                modifier = Modifier.height(18.dp),
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        if (onMoreClick != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onMoreClick),
            ) {
                Icon(
                    imageVector = Icons.Outlined.MoreVert,
                    contentDescription = stringResource(id = R.string.more_settings),
                    tint = colorPalette.iconColor,
                    modifier = Modifier.size(22.dp),
                )
            }
        } else {
            Icon(
                imageVector = Icons.Outlined.MoreVert,
                contentDescription = null,
                tint = colorPalette.iconColor,
                modifier = Modifier.size(22.dp),
            )
        }
    }

    val endPadding = if (onMoreClick != null) 10.dp else 16.dp

    if (onRemove == null) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(start = 16.dp, end = endPadding, top = 5.dp, bottom = 5.dp),
        ) {
            rowContent()
        }
        return
    }

    val pillEndPaddingDp = 16.dp
    val pillGapDp = 10.dp
    val pillBaseWidthDp = 60.dp
    val revealWidthDp = pillEndPaddingDp + pillBaseWidthDp + pillGapDp
    val revealWidthPx = with(density) { revealWidthDp.toPx() }
    val reSwipeExtraPx = with(density) { 44.dp.toPx() }
    var rowWidthPx by remember { mutableFloatStateOf(0f) }

    val offsetX = remember(rowKey) { Animatable(0f) }
    var dragStartOffset by remember(rowKey) { mutableFloatStateOf(0f) }
    var isRemoving by remember(rowKey) { mutableStateOf(value = false) }
    var crossedDeleteThreshold by remember(rowKey) { mutableStateOf(value = false) }

    LaunchedEffect(isRevealed, revealWidthPx) {
        if (isRemoving) return@LaunchedEffect
        val target = if (isRevealed) -revealWidthPx else 0f
        if (abs(offsetX.value - target) > 1f) {
            offsetX.animateTo(
                targetValue = target,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        }
    }

    val animateToTarget: (Float) -> Unit = remember(scope, offsetX) {
        { target ->
            scope.launch {
                offsetX.animateTo(
                    targetValue = target,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                )
            }
        }
    }

    val triggerRemove: () -> Unit = {
        if (!isRemoving) {
            isRemoving = true
            scope.launch {
                val exitTarget = if (rowWidthPx > 0f) -rowWidthPx else -revealWidthPx * 4f
                offsetX.animateTo(
                    targetValue = exitTarget,
                    animationSpec = tween(durationMillis = 180),
                )
                onRevealChange?.invoke(false)
                onRemove()
            }
        }
    }

    val revealProgress = (-offsetX.value / revealWidthPx).coerceIn(0f, 1f)
    val baseContainerColor = if (containerColor == Color.Unspecified) {
        colorPalette.mainBackground
    } else {
        containerColor
    }
    val swipingSurfaceColor = if (revealProgress > 0f) {
        lerp(
            baseContainerColor,
            MaterialTheme.colorScheme.surfaceVariant,
            0.55f * revealProgress,
        )
    } else {
        baseContainerColor
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .onSizeChanged { rowWidthPx = it.width.toFloat() },
    ) {
        if (offsetX.value < -0.5f) {
            val revealedDp = with(density) { (-offsetX.value).toDp() }
            val pillWidthDp = (revealedDp - pillEndPaddingDp - pillGapDp).coerceAtLeast(0.dp)
            if (pillWidthDp > 0.dp) {
                Box(
                    contentAlignment = Alignment.CenterEnd,
                    modifier = Modifier
                        .matchParentSize()
                        .padding(end = pillEndPaddingDp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .width(pillWidthDp)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(DeletePillRed)
                            .clickable(enabled = !isRemoving) {
                                triggerRemove()
                            },
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = stringResource(id = R.string.delete),
                            tint = Color.White,
                            modifier = Modifier
                                .size(22.dp)
                                .graphicsLayer {
                                    val scale = if (crossedDeleteThreshold) {
                                        1.18f
                                    } else {
                                        0.8f + (0.2f * revealProgress)
                                    }
                                    scaleX = scale
                                    scaleY = scale
                                    alpha = revealProgress
                                },
                        )
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .graphicsLayer {
                    val cornerRadius = 28.dp * revealProgress
                    shape = RoundedCornerShape(cornerRadius)
                    clip = cornerRadius > 0.dp
                }
                .background(swipingSurfaceColor)
                .draggable(
                    orientation = Orientation.Horizontal,
                    enabled = !isRemoving,
                    onDragStarted = {
                        scope.launch { offsetX.stop() }
                        dragStartOffset = offsetX.value
                        crossedDeleteThreshold = false
                    },
                    state = rememberDraggableState { delta ->
                        if (isRemoving) return@rememberDraggableState
                        val maxDrag = if (rowWidthPx > 0f) -rowWidthPx else -revealWidthPx * 4f
                        val newOffset = (offsetX.value + delta).coerceIn(maxDrag, 0f)
                        scope.launch { offsetX.snapTo(newOffset) }

                        val startedRevealed = dragStartOffset <= (-revealWidthPx * 0.5f)
                        val threshold = if (startedRevealed) {
                            revealWidthPx + reSwipeExtraPx
                        } else if (rowWidthPx > 0f) {
                            (rowWidthPx * 0.70f).coerceAtLeast(revealWidthPx * 2.0f)
                        } else {
                            revealWidthPx * 2.2f
                        }

                        val pastThreshold = -newOffset >= threshold
                        if (pastThreshold && !crossedDeleteThreshold) {
                            crossedDeleteThreshold = true
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        } else if (!pastThreshold && crossedDeleteThreshold) {
                            crossedDeleteThreshold = false
                        }
                    },
                    onDragStopped = { velocity ->
                        if (isRemoving) return@draggable
                        val current = offsetX.value
                        val startedRevealed = dragStartOffset <= (-revealWidthPx * 0.5f)

                        if (startedRevealed) {
                            val reSwipeDeleteThreshold = revealWidthPx + reSwipeExtraPx
                            val swipedRightToClose =
                                (current - dragStartOffset > revealWidthPx * 0.2f) ||
                                        (velocity > 300f)
                            val swipedLeftToDelete = (-current >= reSwipeDeleteThreshold) ||
                                    (velocity < -700f)

                            when {
                                swipedLeftToDelete -> triggerRemove()
                                swipedRightToClose -> {
                                    onRevealChange?.invoke(false)
                                    animateToTarget(0f)
                                }

                                else -> {
                                    onRevealChange?.invoke(true)
                                    animateToTarget(-revealWidthPx)
                                }
                            }
                        } else {
                            val hardDeleteThreshold = if (rowWidthPx > 0f) {
                                (rowWidthPx * 0.70f).coerceAtLeast(revealWidthPx * 2.0f)
                            } else {
                                revealWidthPx * 2.2f
                            }
                            val hardSwipeDelete = (-current >= hardDeleteThreshold) ||
                                    ((velocity < -2200f) && (-current >= revealWidthPx * 1.25f))
                            val gentleReveal =
                                (-current >= revealWidthPx * 0.4f) || (velocity < -350f)

                            when {
                                hardSwipeDelete -> triggerRemove()
                                gentleReveal -> {
                                    onRevealChange?.invoke(true)
                                    animateToTarget(-revealWidthPx)
                                }

                                else -> {
                                    onRevealChange?.invoke(false)
                                    animateToTarget(0f)
                                }
                            }
                        }
                    },
                )
                .combinedClickable(
                    enabled = !isRemoving,
                    onClick = {
                        if (offsetX.value < -4f) {
                            onRevealChange?.invoke(false)
                            animateToTarget(0f)
                        } else {
                            onClick()
                        }
                    },
                    onLongClick = {
                        if (offsetX.value < -4f) {
                            onRevealChange?.invoke(false)
                            animateToTarget(0f)
                        } else {
                            onLongClick?.invoke()
                        }
                    },
                )
                .padding(start = 16.dp, end = endPadding, top = 5.dp, bottom = 5.dp),
        ) {
            rowContent()
        }
    }
}
