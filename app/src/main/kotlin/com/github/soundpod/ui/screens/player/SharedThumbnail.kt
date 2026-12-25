package com.github.soundpod.ui.screens.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import coil3.compose.AsyncImage
import coil3.imageLoader
import coil3.size.Size
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.utils.PlayerLayout
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.playerlayout
import com.github.soundpod.utils.rememberPreference
import com.github.soundpod.utils.rememberThumbnailRequest
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private data class QueueNeighbors(
    val current: MediaItem?,
    val currentIndex: Int,
    val prevItem: MediaItem?,
    val prevIndex: Int,
    val nextItem: MediaItem?,
    val nextIndex: Int,
    val mediaItemCount: Int,
)

private data class VisibleThumbnailSlot(
    val slotId: Int,
    val artworkUrl: String?,
    val artworkCacheKey: String?,
    val offsetX: Float,
    val isCurrent: Boolean,
)

private fun resolveQueueNeighbors(player: Player): QueueNeighbors {
    val count = player.mediaItemCount
    val current = player.currentMediaItem
    val currentIndex = player.currentMediaItemIndex
    if (count <= 1) {
        return QueueNeighbors(
            current = current,
            currentIndex = currentIndex,
            prevItem = null,
            prevIndex = C.INDEX_UNSET,
            nextItem = null,
            nextIndex = C.INDEX_UNSET,
            mediaItemCount = count,
        )
    }

    val timeline = player.currentTimeline

    val rawNext = player.nextMediaItemIndex
    val nextIdx = if (rawNext != C.INDEX_UNSET) {
        rawNext
    } else if (!timeline.isEmpty) {
        timeline.getFirstWindowIndex(player.shuffleModeEnabled)
    } else {
        0
    }.takeIf { (it in 0 until count) && (it != currentIndex) } ?: C.INDEX_UNSET

    val rawPrev = player.previousMediaItemIndex
    val prevIdx = if (rawPrev != C.INDEX_UNSET) {
        rawPrev
    } else if (!timeline.isEmpty) {
        timeline.getLastWindowIndex(player.shuffleModeEnabled)
    } else {
        count - 1
    }.takeIf { (it in 0 until count) && (it != currentIndex) } ?: C.INDEX_UNSET

    return QueueNeighbors(
        current = current,
        currentIndex = currentIndex,
        prevItem = if (prevIdx != C.INDEX_UNSET) player.getMediaItemAt(prevIdx) else null,
        prevIndex = prevIdx,
        nextItem = if (nextIdx != C.INDEX_UNSET) player.getMediaItemAt(nextIdx) else null,
        nextIndex = nextIdx,
        mediaItemCount = count,
    )
}

private fun applyEdgeResistance(
    rawOffset: Float,
    canSwipeLeft: Boolean,
    canSwipeRight: Boolean,
): Float = when {
    rawOffset < 0f && !canSwipeLeft -> rawOffset * 0.25f
    rawOffset > 0f && !canSwipeRight -> rawOffset * 0.25f
    else -> rawOffset
}

@Composable
fun SharedThumbnail(
    expandProgress: Float,
    isLandscape: Boolean = false
) {
    val binder = LocalPlayerServiceBinder.current
    val player = binder?.player ?: return

    var neighbors by remember(player) { mutableStateOf(resolveQueueNeighbors(player)) }
    var playWhenReady by remember(player) { mutableStateOf(player.playWhenReady) }
    var playbackState by remember(player) { mutableIntStateOf(player.playbackState) }
    var playerError by remember(player) { mutableStateOf<PlaybackException?>(player.playerError) }

    var optimisticMediaItem by remember(player) { mutableStateOf<MediaItem?>(null) }
    var optimisticTargetIndex by remember(player) { mutableIntStateOf(C.INDEX_UNSET) }
    var slotCounter by remember(player) { mutableIntStateOf(3) }
    var activeSlotId by remember(player) { mutableIntStateOf(0) }
    var prevSlotId by remember(player) { mutableIntStateOf(1) }
    var nextSlotId by remember(player) { mutableIntStateOf(2) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(newItem: MediaItem?, reason: Int) {
                neighbors = resolveQueueNeighbors(player)
                if (optimisticTargetIndex != C.INDEX_UNSET &&
                    player.currentMediaItemIndex == optimisticTargetIndex
                ) {
                    optimisticMediaItem = null
                    optimisticTargetIndex = C.INDEX_UNSET
                }
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                neighbors = resolveQueueNeighbors(player)
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                neighbors = resolveQueueNeighbors(player)
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                neighbors = resolveQueueNeighbors(player)
            }

            override fun onPlayWhenReadyChanged(playWhenReadyState: Boolean, reason: Int) {
                playWhenReady = playWhenReadyState
            }

            override fun onPlaybackStateChanged(state: Int) {
                playbackState = state
                if (state != Player.STATE_IDLE) {
                    playerError = null
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                playerError = error
            }
        }
        neighbors = resolveQueueNeighbors(player)
        playWhenReady = player.playWhenReady
        playbackState = player.playbackState
        playerError = player.playerError
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    val context = LocalContext.current
    val density = LocalDensity.current
    val playerLayout by rememberPreference(playerlayout, PlayerLayout.SamsungMusic)
    val isEffectivelyPlaying = playWhenReady && playbackState != Player.STATE_ENDED
    val shrinkWhenPaused = playerLayout != PlayerLayout.YoutubeMusic

    val playingScale by animateFloatAsState(
        targetValue = if (!shrinkWhenPaused || isEffectivelyPlaying) 1f else 0.7f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "playingScale"
    )

    val finalScale = lerp(1f, playingScale, expandProgress)
    val isSwipeEnabled = expandProgress > 0.9f

    val swipeOffset = remember(player) { Animatable(0f) }

    LaunchedEffect(isSwipeEnabled) {
        if (!isSwipeEnabled) {
            swipeOffset.snapTo(0f)
        }
    }

    val displayedMediaItem = optimisticMediaItem ?: neighbors.current
    val artworkUrl = remember(displayedMediaItem) {
        displayedMediaItem?.mediaMetadata?.artworkUri?.toString()
    }
    val artworkCacheKey = remember(displayedMediaItem) {
        displayedMediaItem?.mediaId?.takeIf { it.isNotBlank() }?.let(ThumbnailCache::songKey)
    }
    val prevArtworkUrl = remember(neighbors.prevItem) {
        neighbors.prevItem?.mediaMetadata?.artworkUri?.toString()
    }
    val prevArtworkCacheKey = remember(neighbors.prevItem) {
        neighbors.prevItem?.mediaId?.takeIf { it.isNotBlank() }?.let(ThumbnailCache::songKey)
    }
    val nextArtworkUrl = remember(neighbors.nextItem) {
        neighbors.nextItem?.mediaMetadata?.artworkUri?.toString()
    }
    val nextArtworkCacheKey = remember(neighbors.nextItem) {
        neighbors.nextItem?.mediaId?.takeIf { it.isNotBlank() }?.let(ThumbnailCache::songKey)
    }

    LaunchedEffect(
        prevArtworkUrl,
        prevArtworkCacheKey,
        nextArtworkUrl,
        nextArtworkCacheKey,
        isSwipeEnabled
    ) {
        if (!isSwipeEnabled) return@LaunchedEffect
        val imageLoader = context.imageLoader
        listOf(
            prevArtworkUrl to prevArtworkCacheKey,
            nextArtworkUrl to nextArtworkCacheKey,
        ).forEach { entry ->
            ThumbnailCache.request(
                context = context,
                url = entry.first,
                cacheKey = entry.second,
                size = Size.ORIGINAL,
            )?.let(imageLoader::enqueue)
        }
    }

    LaunchedEffect(optimisticMediaItem, optimisticTargetIndex) {
        if (optimisticMediaItem != null) {
            delay(1500.milliseconds)
            optimisticMediaItem = null
            optimisticTargetIndex = C.INDEX_UNSET
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val containerWidth = maxWidth
        val containerHeight = maxHeight

        val expandedSize = if (isLandscape) {
            (containerHeight * 0.8f).coerceAtMost(containerWidth * 0.45f)
        } else {
            containerWidth * 0.85f
        }
        val collapsedSize = 40.dp

        val expandedRadius = 32.dp
        val collapsedRadius = 20.dp

        val expandedX = if (isLandscape) {
            (containerWidth * 0.5f - expandedSize) / 2
        } else {
            (containerWidth - expandedSize) / 2
        }
        val collapsedX = 10.dp

        val expandedY = if (isLandscape) {
            (containerHeight - expandedSize) / 2
        } else {
            PlayerMetrics.expandedThumbnailTop
        }
        val collapsedY = 10.dp

        val currentSize = lerp(collapsedSize, expandedSize, expandProgress)
        val currentCornerRadiusPx = with(density) { lerp(collapsedRadius, expandedRadius, expandProgress).toPx() }
        val dynamicIconSize = lerp(24.dp, 180.dp, expandProgress)

        val baseXPx = with(density) { lerp(collapsedX, expandedX, expandProgress).toPx() }
        val baseYPx = with(density) { lerp(collapsedY, expandedY, expandProgress).toPx() }

        val viewportWidth = if (isLandscape) containerWidth * 0.5f else containerWidth
        val viewportWidthPx = with(density) { viewportWidth.toPx() }
        val expandedSizePx = with(density) { expandedSize.toPx() }
        val expandedXPx = with(density) { expandedX.toPx() }
        val minOffscreenStep = viewportWidthPx - expandedXPx + with(density) { 8.dp.toPx() }
        val slideStepPx = maxOf(minOffscreenStep, expandedSizePx + with(density) { 24.dp.toPx() })
        val velocityThresholdPx = with(density) { 400.dp.toPx() }

        val latestNeighbors by rememberUpdatedState(neighbors)
        val latestSlideStepPx by rememberUpdatedState(slideStepPx)
        val latestExpandedSizePx by rememberUpdatedState(expandedSizePx)
        val latestVelocityThresholdPx by rememberUpdatedState(velocityThresholdPx)

        val (colorPalette) = LocalAppearance.current
        val isDarkTheme = colorPalette.background2.luminance() < 0.5f
        val glassColor = if (isDarkTheme) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f)

        val activeSwipeOffset = if (isSwipeEnabled) swipeOffset.value else 0f

        val containerModifier = if (isSwipeEnabled) {
            Modifier
                .width(viewportWidth)
                .fillMaxHeight()
                .clipToBounds()
        } else {
            Modifier.fillMaxSize()
        }

        val visibleSlots = buildList {
            add(
                VisibleThumbnailSlot(
                    slotId = activeSlotId,
                    artworkUrl = artworkUrl,
                    artworkCacheKey = artworkCacheKey,
                    offsetX = activeSwipeOffset,
                    isCurrent = true,
                )
            )
            if (isSwipeEnabled && activeSwipeOffset > 0f && prevArtworkUrl != null) {
                add(
                    VisibleThumbnailSlot(
                        slotId = prevSlotId,
                        artworkUrl = prevArtworkUrl,
                        artworkCacheKey = prevArtworkCacheKey,
                        offsetX = activeSwipeOffset - slideStepPx,
                        isCurrent = false,
                    )
                )
            }
            if (isSwipeEnabled && activeSwipeOffset < 0f && nextArtworkUrl != null) {
                add(
                    VisibleThumbnailSlot(
                        slotId = nextSlotId,
                        artworkUrl = nextArtworkUrl,
                        artworkCacheKey = nextArtworkCacheKey,
                        offsetX = activeSwipeOffset + slideStepPx,
                        isCurrent = false,
                    )
                )
            }
        }

        Box(modifier = containerModifier) {
            visibleSlots.forEach { slot ->
                key(slot.slotId) {
                    ThumbnailCard(
                        artworkUrl = slot.artworkUrl,
                        artworkCacheKey = slot.artworkCacheKey,
                        dynamicIconSize = dynamicIconSize,
                        cornerRadiusPx = currentCornerRadiusPx,
                        scale = finalScale,
                        glassColor = glassColor,
                        error = if (slot.isCurrent && expandProgress > 0.8f) playerError else null,
                        onDismissError = { player.prepare() },
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = (baseXPx + slot.offsetX).roundToInt(),
                                    y = baseYPx.roundToInt()
                                )
                            }
                            .size(currentSize)
                    )
                }
            }
        }

        // Stationary gesture hitbox aligned with the resting thumbnail bounds so pointer
        // coordinates stay stable while the thumbnail moves horizontally.
        if (isSwipeEnabled) {
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = expandedXPx.roundToInt(),
                            y = with(density) { expandedY.toPx() }.roundToInt()
                        )
                    }
                    .size(expandedSize)
                    .pointerInput(player) {
                        coroutineScope {
                            val dragScope = this
                            val velocityTracker = VelocityTracker()
                            while (isActive) {
                                var dragStarted = false
                                var dragCancelled = false
                                var accumulatedRawOffset = swipeOffset.value

                                awaitPointerEventScope {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    velocityTracker.resetTracking()
                                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                                    var totalDx = 0f
                                    var totalDy = 0f
                                    var prevPos = down.position
                                    val touchSlop = viewConfiguration.touchSlop
                                    var lockedHorizontal = false

                                    while (!lockedHorizontal) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                        if (change == null || !change.pressed || change.isConsumed) {
                                            break
                                        }
                                        val delta = change.position - prevPos
                                        prevPos = change.position
                                        totalDx += delta.x
                                        totalDy += delta.y

                                        if (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx)) {
                                            break
                                        } else if (abs(totalDx) > touchSlop && abs(totalDx) >= abs(
                                                totalDy
                                            )
                                        ) {
                                            lockedHorizontal = true
                                            dragStarted = true
                                            change.consume()
                                            velocityTracker.addPosition(
                                                change.uptimeMillis,
                                                change.position
                                            )

                                            val currentNeighbors = latestNeighbors
                                            val canLeft =
                                                currentNeighbors.nextIndex != C.INDEX_UNSET
                                            val canRight =
                                                currentNeighbors.prevIndex != C.INDEX_UNSET
                                            val step = latestSlideStepPx.coerceAtLeast(1f)
                                            accumulatedRawOffset =
                                                (swipeOffset.value + totalDx).coerceIn(-step, step)
                                            val visualOffset = applyEdgeResistance(
                                                accumulatedRawOffset,
                                                canLeft,
                                                canRight
                                            )
                                            dragScope.launch { swipeOffset.snapTo(visualOffset) }
                                        }
                                    }

                                    if (lockedHorizontal) {
                                        val completed = horizontalDrag(down.id) { change ->
                                            val dx = change.positionChange().x
                                            if (dx != 0f) {
                                                change.consume()
                                                velocityTracker.addPosition(
                                                    change.uptimeMillis,
                                                    change.position
                                                )
                                                val currentNeighbors = latestNeighbors
                                                val canLeft =
                                                    currentNeighbors.nextIndex != C.INDEX_UNSET
                                                val canRight =
                                                    currentNeighbors.prevIndex != C.INDEX_UNSET
                                                val step = latestSlideStepPx.coerceAtLeast(1f)
                                                accumulatedRawOffset =
                                                    (accumulatedRawOffset + dx).coerceIn(
                                                        -step,
                                                        step
                                                    )
                                                val visualOffset = applyEdgeResistance(
                                                    accumulatedRawOffset,
                                                    canLeft,
                                                    canRight
                                                )
                                                dragScope.launch { swipeOffset.snapTo(visualOffset) }
                                            }
                                        }
                                        dragCancelled = !completed
                                    }
                                }

                                if (!dragStarted) continue

                                val currentOffset = swipeOffset.value
                                val velocityX =
                                    if (dragCancelled) 0f else velocityTracker.calculateVelocity().x
                                val step = latestSlideStepPx.coerceAtLeast(1f)
                                val sizePx = latestExpandedSizePx.coerceAtLeast(1f)
                                val velocityThreshold = latestVelocityThresholdPx
                                val currentNeighbors = latestNeighbors

                                val distanceThreshold = sizePx * 0.25f

                                val goNext = !dragCancelled &&
                                        currentNeighbors.nextIndex != C.INDEX_UNSET &&
                                        (currentOffset < -distanceThreshold || (velocityX < -velocityThreshold && currentOffset < 0f))

                                val goPrev = !dragCancelled &&
                                        currentNeighbors.prevIndex != C.INDEX_UNSET &&
                                        (currentOffset > distanceThreshold || (velocityX > velocityThreshold && currentOffset > 0f))

                                when {
                                    goNext -> {
                                        val targetIndex = currentNeighbors.nextIndex
                                        val targetItem = currentNeighbors.nextItem
                                        swipeOffset.animateTo(
                                            targetValue = -step,
                                            initialVelocity = velocityX,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMedium,
                                                visibilityThreshold = 0.5f
                                            )
                                        )
                                        swipeOffset.snapTo(0f)
                                        if (targetItem != null) {
                                            prevSlotId = activeSlotId
                                            activeSlotId = nextSlotId
                                            nextSlotId = slotCounter++
                                            optimisticMediaItem = targetItem
                                            optimisticTargetIndex = targetIndex
                                        }
                                        if (player.playbackState == Player.STATE_IDLE) {
                                            player.prepare()
                                        }
                                        if (player.nextMediaItemIndex == targetIndex) {
                                            player.seekToNextMediaItem()
                                        } else {
                                            player.seekTo(targetIndex, C.TIME_UNSET)
                                        }
                                        neighbors = resolveQueueNeighbors(player)
                                        if (player.currentMediaItemIndex == targetIndex) {
                                            optimisticMediaItem = null
                                            optimisticTargetIndex = C.INDEX_UNSET
                                        }
                                    }

                                    goPrev -> {
                                        val targetIndex = currentNeighbors.prevIndex
                                        val targetItem = currentNeighbors.prevItem
                                        swipeOffset.animateTo(
                                            targetValue = step,
                                            initialVelocity = velocityX,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMedium,
                                                visibilityThreshold = 0.5f
                                            )
                                        )
                                        swipeOffset.snapTo(0f)
                                        if (targetItem != null) {
                                            nextSlotId = activeSlotId
                                            activeSlotId = prevSlotId
                                            prevSlotId = slotCounter++
                                            optimisticMediaItem = targetItem
                                            optimisticTargetIndex = targetIndex
                                        }
                                        if (player.playbackState == Player.STATE_IDLE) {
                                            player.prepare()
                                        }
                                        if (player.previousMediaItemIndex == targetIndex) {
                                            player.seekToPreviousMediaItem()
                                        } else {
                                            player.seekTo(targetIndex, C.TIME_UNSET)
                                        }
                                        neighbors = resolveQueueNeighbors(player)
                                        if (player.currentMediaItemIndex == targetIndex) {
                                            optimisticMediaItem = null
                                            optimisticTargetIndex = C.INDEX_UNSET
                                        }
                                    }

                                    else -> {
                                        swipeOffset.animateTo(
                                            targetValue = 0f,
                                            initialVelocity = velocityX,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioLowBouncy,
                                                stiffness = Spring.StiffnessMediumLow,
                                                visibilityThreshold = 0.5f
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
            )
        }
    }
}

@Composable
private fun ThumbnailCard(
    artworkUrl: String?,
    artworkCacheKey: String?,
    dynamicIconSize: Dp,
    cornerRadiusPx: Float,
    scale: Float,
    glassColor: Color,
    modifier: Modifier = Modifier,
    error: PlaybackException? = null,
    onDismissError: (() -> Unit)? = null
) {
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                shape = RoundedCornerShape(cornerRadiusPx)
                clip = true
            }
            .background(glassColor)
    ) {
        // Placeholder Layer
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(id = R.drawable.app_icon),
                contentDescription = null,
                modifier = Modifier.size(dynamicIconSize)
            )
        }

        // Animated Image Layer for smooth transitions (only animates when artworkUrl changes within the same slot)
        AnimatedContent(
            targetState = artworkUrl to artworkCacheKey,
            transitionSpec = {
                fadeIn(animationSpec = tween(600)) togetherWith
                    fadeOut(animationSpec = tween(600))
            },
            label = "ThumbnailTransition",
            modifier = Modifier.fillMaxSize()
        ) { target ->
            AsyncImage(
                model = rememberThumbnailRequest(
                    url = target.first,
                    cacheKey = target.second,
                    size = Size.ORIGINAL,
                    crossfade = false,
                ),
                contentDescription = "Album Art",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (error != null && onDismissError != null) {
            PlaybackError(
                error = error,
                onDismiss = onDismissError,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
