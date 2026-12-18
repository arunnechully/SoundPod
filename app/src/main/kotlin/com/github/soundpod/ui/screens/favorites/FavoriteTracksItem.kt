package com.github.soundpod.ui.screens.favorites

import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import coil3.compose.AsyncImage
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.ui.components.MusicBars
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.rememberThumbnailRequest
import com.github.soundpod.viewmodels.favorites.FavoriteSongUiItem
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val DeletePillRed = Color(0xFFE53935)

@OptIn(UnstableApi::class)
@Composable
fun FavoriteTracksItem(
    item: FavoriteSongUiItem,
    thumbSizePx: Int,
    isRevealed: Boolean,
    isPlaying: Boolean = false,
    onRevealChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (colorPalette) = LocalAppearance.current
    val density = LocalDensity.current
    val hapticFeedback = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val binder = LocalPlayerServiceBinder.current

    val pillEndPaddingDp = 16.dp
    val pillGapDp = 10.dp
    val pillBaseWidthDp = 60.dp
    val revealWidthDp = pillEndPaddingDp + pillBaseWidthDp + pillGapDp
    val revealWidthPx = with(density) { revealWidthDp.toPx() }
    val reSwipeExtraPx = with(density) { 44.dp.toPx() }
    var rowWidthPx by remember { mutableFloatStateOf(0f) }

    val offsetX = remember(item.song.id) { Animatable(0f) }
    var dragStartOffset by remember(item.song.id) { mutableFloatStateOf(0f) }
    var isRemoving by remember(item.song.id) { mutableStateOf(value = false) }
    var crossedDeleteThreshold by remember(item.song.id) { mutableStateOf(value = false) }

    var showFallbackIcon by remember(item.thumbnailUrl) {
        mutableStateOf(item.thumbnailUrl == null)
    }
    val imageRequest = rememberThumbnailRequest(
        url = item.thumbnailUrl,
        cacheKey = item.song.id.takeIf { it.isNotBlank() }?.let(ThumbnailCache::songKey),
        sizePx = thumbSizePx,
        crossfade = false,
    )

    var isDownloaded by remember(item.song.id) { mutableStateOf(false) }
    LaunchedEffect(item.song.id, binder) {
        val downloadManager = binder?.downloadManager
        combine(
            db.isDownloaded(item.song.id),
            binder?.downloadChanges?.onStart { emit(Unit) } ?: flowOf(Unit),
        ) { downloadedInDb, _ ->
            downloadedInDb && downloadManager?.isDownloaded(item.song.id) == true
        }.distinctUntilChanged().collect { isDownloaded = it }
    }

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
                onRevealChange(false)
                onRemove()
            }
        }
    }

    val revealProgress = (-offsetX.value / revealWidthPx).coerceIn(0f, 1f)
    val swipingSurfaceColor = if (revealProgress > 0f) {
        lerp(
            colorPalette.mainBackground,
            MaterialTheme.colorScheme.surfaceVariant,
            0.55f * revealProgress,
        )
    } else {
        colorPalette.mainBackground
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
                            val swipedLeftAgain = (-current >= reSwipeDeleteThreshold) ||
                                    ((velocity < -450f) && (-current > revealWidthPx * 1.15f))
                            val swipedRightToClose =
                                (velocity > 350f) || (-current < revealWidthPx * 0.6f)

                            when {
                                swipedLeftAgain -> triggerRemove()
                                swipedRightToClose -> {
                                    onRevealChange(false)
                                    animateToTarget(0f)
                                }

                                else -> {
                                    onRevealChange(true)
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
                                    onRevealChange(true)
                                    animateToTarget(-revealWidthPx)
                                }

                                else -> {
                                    onRevealChange(false)
                                    animateToTarget(0f)
                                }
                            }
                        }
                    },
                )
                .clickable(enabled = !isRemoving) {
                    if (offsetX.value < -4f) {
                        onRevealChange(false)
                        animateToTarget(0f)
                    } else {
                        onClick()
                    }
                }
                .padding(horizontal = 16.dp, vertical = 5.dp),
        ) {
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
                    text = item.song.title,
                    style = typography.bodyMedium,
                    fontSize = 15.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.subtitle.isNotEmpty()) {
                    Text(
                        text = item.subtitle,
                        style = typography.bodySmall,
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (isDownloaded) {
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

            Icon(
                imageVector = Icons.Outlined.MoreVert,
                contentDescription = null,
                tint = colorPalette.iconColor,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
