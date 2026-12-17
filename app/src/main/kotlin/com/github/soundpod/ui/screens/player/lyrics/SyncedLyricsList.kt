package com.github.soundpod.ui.screens.player.lyrics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.github.betterlyrics.BetterLyricLine
import com.github.betterlyrics.BetterLyricWord
import com.github.core.ui.LocalAppearance
import com.github.soundpod.utils.verticalFadingEdge
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds

private data class LyricWordGroup(
    val tokens: List<BetterLyricWord>,
) {
    val startTimeMs: Long get() = tokens.first().startTimeMs
    val endTimeMs: Long get() = tokens.last().endTimeMs.coerceAtLeast(startTimeMs + 140L)
}

private val CenterScrollEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val DimWordMaskColor = Color.Black.copy(alpha = 0.36f)

@Composable
fun SyncedLyricsList(
    lines: List<BetterLyricLine>,
    isWordSynced: Boolean,
    player: Player?,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Center,
    onLineClick: (Long) -> Unit = {},
) {
    val (colorPalette) = LocalAppearance.current
    val lazyListState = rememberLazyListState()

    var positionMs by remember(player, lines) {
        mutableLongStateOf(player?.currentPosition?.coerceAtLeast(0L) ?: 0L)
    }
    var discontinuitySignal by remember(player, lines) { mutableIntStateOf(0) }

    DisposableEffect(player, lines) {
        if (player == null) return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
                discontinuitySignal++
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
                discontinuitySignal++
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    val wordGroupsByLine = remember(lines, isWordSynced) {
        if (isWordSynced) lines.map { line -> buildWordGroupsForLine(line) } else emptyList()
    }

    val playbackIndicesState = remember(lines, isWordSynced) {
        derivedStateOf { resolvePlaybackIndices(lines, isWordSynced, positionMs) }
    }
    val [activeIndex, interludeAfterIndex, isBeforeFirstLine] = playbackIndicesState.value

    // Smooth frame-interpolated playback clock for word-sync & interludes; 50ms polling for line-only sync
    LaunchedEffect(player, lines, isWordSynced, discontinuitySignal) {
        if (player == null) return@LaunchedEffect
        var lastRawPos = -1L
        var anchorPos = 0L
        var anchorFrameNanos = 0L

        while (isActive) {
            if (player.isPlaying) {
                val needsFrameRate = isWordSynced || (playbackIndicesState.value.interludeAfterIndex >= -1)
                if (needsFrameRate) {
                    withFrameNanos { frameNanos ->
                        val rawPos = player.currentPosition.coerceAtLeast(0L)
                        val speed = player.playbackParameters.speed.coerceAtLeast(0.1f)
                        if ((anchorFrameNanos == 0L) || (lastRawPos < 0L)) {
                            lastRawPos = rawPos
                            anchorPos = rawPos
                            anchorFrameNanos = frameNanos
                            positionMs = rawPos
                        } else {
                            val elapsedMs = ((frameNanos - anchorFrameNanos) / 1_000_000.0 * speed)
                                .toLong()
                                .coerceIn(0L, 1_000L)
                            val predicted = anchorPos + elapsedMs
                            if (rawPos != lastRawPos) {
                                val prevRawPos = lastRawPos
                                lastRawPos = rawPos
                                if (rawPos < prevRawPos - 30L || abs(rawPos - predicted) > 180L) {
                                    anchorPos = rawPos
                                    anchorFrameNanos = frameNanos
                                    positionMs = rawPos
                                } else {
                                    val blended = (predicted * 0.8 + rawPos * 0.2).toLong()
                                    anchorPos = blended
                                    anchorFrameNanos = frameNanos
                                    positionMs = blended
                                }
                            } else if (predicted > positionMs) {
                                positionMs = predicted
                            }
                        }
                    }
                } else {
                    val rawPos = player.currentPosition.coerceAtLeast(0L)
                    lastRawPos = rawPos
                    anchorPos = rawPos
                    anchorFrameNanos = 0L
                    positionMs = rawPos
                    delay(50.milliseconds)
                }
            } else {
                val rawPos = player.currentPosition.coerceAtLeast(0L)
                lastRawPos = rawPos
                anchorPos = rawPos
                anchorFrameNanos = 0L
                positionMs = rawPos
                delay(120.milliseconds)
            }
        }
    }

    var isUserDragging by remember(lines) { mutableStateOf(value = false) }
    var userScrolledRecently by remember(lines) { mutableStateOf(value = false) }

    LaunchedEffect(lazyListState) {
        lazyListState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    isUserDragging = true
                    userScrolledRecently = true
                }

                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    isUserDragging = false
                }
            }
        }
    }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    userScrolledRecently = true
                }
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(userScrolledRecently, isUserDragging, lazyListState.isScrollInProgress) {
        if (userScrolledRecently && !isUserDragging && !lazyListState.isScrollInProgress) {
            delay(2200.milliseconds)
            userScrolledRecently = false
        }
    }

    val scrollTargetIndex = when {
        activeIndex >= 0 -> activeIndex
        interludeAfterIndex >= 0 -> (interludeAfterIndex + 1).coerceAtMost(lines.lastIndex.coerceAtLeast(0))
        else -> 0
    }

    val density = LocalDensity.current
    var hasInitialPositioned by remember(lines) { mutableStateOf(value = false) }

    LaunchedEffect(scrollTargetIndex, activeIndex, interludeAfterIndex, lines, userScrolledRecently) {
        if (lines.isEmpty() || scrollTargetIndex < 0 || scrollTargetIndex >= lines.size || userScrolledRecently) {
            return@LaunchedEffect
        }

        if (lazyListState.layoutInfo.viewportSize.height <= 0) {
            snapshotFlow { lazyListState.layoutInfo.viewportSize.height }
                .first { it > 0 }
        }

        val estimatedHalfItemPx = with(density) { 26.dp.roundToPx() }

        fun computeCenterDelta(): Float? {
            val info = lazyListState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == scrollTargetIndex }
                ?: return null
            val viewportCenter = (info.viewportStartOffset + info.viewportEndOffset) / 2
            val itemCenter = item.offset + (item.size / 2)
            return (itemCenter - viewportCenter).toFloat()
        }

        if (!hasInitialPositioned) {
            hasInitialPositioned = true
            val info = lazyListState.layoutInfo
            val viewportCenter = (info.viewportStartOffset + info.viewportEndOffset) / 2
            val initialDelta = computeCenterDelta()
            if (initialDelta != null) {
                if (abs(initialDelta) > 1f) {
                    lazyListState.scrollBy(initialDelta)
                }
            } else {
                lazyListState.scrollToItem(
                    index = scrollTargetIndex,
                    scrollOffset = estimatedHalfItemPx - viewportCenter
                )
                withFrameNanos {}
                computeCenterDelta()?.let { delta ->
                    if (abs(delta) > 2f) {
                        lazyListState.scrollBy(delta)
                    }
                }
            }
            return@LaunchedEffect
        }

        // Wait one frame so newly activated items (e.g. FlowRow/interlude) reflect updated layout bounds
        withFrameNanos {}

        val visibleDelta = computeCenterDelta()
        if (visibleDelta != null) {
            if (abs(visibleDelta) > 1f) {
                lazyListState.animateScrollBy(
                    value = visibleDelta,
                    animationSpec = tween(
                        durationMillis = 520,
                        easing = CenterScrollEasing
                    )
                )
            }
            withFrameNanos {}
            computeCenterDelta()?.let { residualDelta ->
                if (abs(residualDelta) > 3f) {
                    lazyListState.animateScrollBy(
                        value = residualDelta,
                        animationSpec = tween(
                            durationMillis = 180,
                            easing = FastOutSlowInEasing
                        )
                    )
                }
            }
        } else {
            val info = lazyListState.layoutInfo
            val viewportCenter = (info.viewportStartOffset + info.viewportEndOffset) / 2
            lazyListState.animateScrollToItem(
                index = scrollTargetIndex,
                scrollOffset = estimatedHalfItemPx - viewportCenter
            )
            withFrameNanos {}
            computeCenterDelta()?.let { fineDelta ->
                if (abs(fineDelta) > 2f) {
                    lazyListState.animateScrollBy(
                        value = fineDelta,
                        animationSpec = tween(
                            durationMillis = 240,
                            easing = FastOutSlowInEasing
                        )
                    )
                }
            }
        }
    }

    val horizontalAlignment = when (textAlign) {
        TextAlign.Start, TextAlign.Left -> Alignment.Start
        TextAlign.End, TextAlign.Right -> Alignment.End
        else -> Alignment.CenterHorizontally
    }
    val transformOriginX = when (textAlign) {
        TextAlign.Start, TextAlign.Left -> 0f
        TextAlign.End, TextAlign.Right -> 1f
        else -> 0.5f
    }

    val activeLiftPx = with(density) { -2.dp.toPx() }
    val interludeProgressProvider = remember(lines, isWordSynced) {
        { resolveInterludeProgress(lines, isWordSynced, positionMs) }
    }
    val positionProvider = remember { { positionMs } }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize()
    ) {
        val halfViewportDp = (maxHeight / 2).coerceAtLeast(56.dp)

        LazyColumn(
            state = lazyListState,
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(nestedScrollConnection)
                .verticalFadingEdge(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = halfViewportDp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            itemsIndexed(
                items = lines,
                key = { index, [_, startTimeMs] -> "${index}_$startTimeMs" }
            ) { index, line ->
                val isActive = index == activeIndex
                val distance = if (activeIndex >= 0) abs(index - activeIndex) else abs(index - scrollTargetIndex)

                val targetAlpha = when {
                    isActive -> 1f
                    distance == 1 -> 0.48f
                    distance == 2 -> 0.30f
                    else -> 0.20f
                }
                val targetScale = when {
                    isActive -> 1.04f
                    distance == 1 -> 0.95f
                    else -> 0.91f
                }

                val animatedAlpha by animateFloatAsState(
                    targetValue = targetAlpha,
                    animationSpec = spring(
                        dampingRatio = 0.85f,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    label = "BetterLyricLineAlpha"
                )
                val animatedScale by animateFloatAsState(
                    targetValue = targetScale,
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    label = "BetterLyricLineScale"
                )
                val animatedLineLiftPx by animateFloatAsState(
                    targetValue = if (isActive) activeLiftPx else 0f,
                    animationSpec = spring(
                        dampingRatio = 0.80f,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    label = "BetterLyricLineLift"
                )

                Column(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (index == 0) {
                        BetterLyricsInterludeIndicator(
                            visible = interludeAfterIndex == -1 && isBeforeFirstLine,
                            progressProvider = interludeProgressProvider,
                            textColor = colorPalette.text,
                            horizontalAlignment = horizontalAlignment
                        )
                    }

                    Column(
                        horizontalAlignment = horizontalAlignment,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                alpha = animatedAlpha
                                translationY = animatedLineLiftPx
                                scaleX = animatedScale
                                scaleY = animatedScale
                                transformOrigin = TransformOrigin(transformOriginX, 0.5f)
                            }
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                userScrolledRecently = false
                                onLineClick(line.startTimeMs)
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        val wordGroups = wordGroupsByLine.getOrNull(index).orEmpty()

                        if (isActive && isWordSynced && wordGroups.isNotEmpty()) {
                            BetterLyricsActiveLine(
                                wordGroups = wordGroups,
                                positionProvider = positionProvider,
                                textColor = colorPalette.text,
                                horizontalAlignment = horizontalAlignment
                            )
                        } else {
                            Text(
                                text = line.text,
                                color = colorPalette.text,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 30.sp,
                                textAlign = textAlign,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (!line.backgroundText.isNullOrBlank()) {
                            Text(
                                text = line.backgroundText!!,
                                color = colorPalette.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Normal,
                                fontStyle = FontStyle.Italic,
                                lineHeight = 22.sp,
                                textAlign = textAlign,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 3.dp)
                                    .graphicsLayer {
                                        alpha = if (isActive) 0.72f else 0.65f
                                    }
                            )
                        }
                    }

                    BetterLyricsInterludeIndicator(
                        visible = interludeAfterIndex == index && !isBeforeFirstLine,
                        progressProvider = interludeProgressProvider,
                        textColor = colorPalette.text,
                        horizontalAlignment = horizontalAlignment
                    )
                }
            }
        }
    }
}

@Composable
private fun BetterLyricsActiveLine(
    wordGroups: List<LyricWordGroup>,
    positionProvider: () -> Long,
    textColor: Color,
    horizontalAlignment: Alignment.Horizontal
) {
    val density = LocalDensity.current
    val maxLiftPx = remember(density) { with(density) { 2.8.dp.toPx() } }

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp, horizontalAlignment),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        wordGroups.forEach { group ->
            val startMs = group.startTimeMs
            val endMs = group.endTimeMs
            val duration = (endMs - startMs).coerceAtLeast(1L)

            val fullText = remember(group) {
                if (group.tokens.size == 1) {
                    group.tokens[0].text
                } else {
                    group.tokens.joinToString("") { it.text }
                }
            }

            val syllableRanges = remember(group) {
                if (group.tokens.size <= 1) {
                    emptyList()
                } else {
                    var cursor = 0
                    group.tokens.map { token ->
                        val start = cursor
                        val end = start + token.text.length
                        cursor = end
                        start to end
                    }
                }
            }

            var syllableFractions by remember(group) {
                mutableStateOf<List<Pair<Float, Float>>?>(null)
            }
            var isRtlParagraph by remember(group) {
                mutableStateOf(false)
            }

            Text(
                text = fullText,
                color = textColor,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 30.sp,
                onTextLayout = if (group.tokens.size > 1) {
                    { layoutResult ->
                        if (layoutResult.lineCount == 1 && layoutResult.size.width > 0) {
                            val width = layoutResult.size.width.toFloat()
                            isRtlParagraph =
                                layoutResult.getParagraphDirection(0) == ResolvedTextDirection.Rtl
                            syllableFractions = syllableRanges.map { [charStart, charEnd] ->
                                val safeStart = charStart.coerceIn(0, fullText.length)
                                val safeEnd = charEnd.coerceIn(safeStart, fullText.length)
                                val x1 = layoutResult.getHorizontalPosition(
                                    offset = safeStart,
                                    usePrimaryDirection = true
                                )
                                val x2 = layoutResult.getHorizontalPosition(
                                    offset = safeEnd,
                                    usePrimaryDirection = true
                                )
                                val left = (minOf(x1, x2) / width).coerceIn(0f, 1f)
                                val right = (maxOf(x1, x2) / width).coerceIn(left, 1f)
                                left to right
                            }
                        } else {
                            syllableFractions = null
                        }
                    }
                } else {
                    null
                },
                modifier = Modifier
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                        val pos = positionProvider()
                        val rawProgress = when {
                            pos < startMs -> 0f
                            pos >= endMs -> 1f
                            else -> ((pos - startMs).toFloat() / duration).coerceIn(0f, 1f)
                        }
                        val settleProgress = if (pos >= endMs) {
                            ((pos - endMs).toFloat() / 240f).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        val liftFactor = when {
                            rawProgress <= 0f -> 0f
                            rawProgress < 1f -> sin(rawProgress * (PI / 2f)).toFloat()
                            else -> 1f - 0.55f * settleProgress
                        }
                        val popCurve = if (rawProgress in 0.001f..0.999f) {
                            sin(rawProgress * PI).toFloat()
                        } else {
                            0f
                        }
                        val wordScale = 1f + (0.055f * popCurve)
                        translationY = -maxLiftPx * liftFactor
                        scaleX = wordScale
                        scaleY = wordScale
                    }
                    .drawWithContent {
                        drawContent()
                        val pos = positionProvider()
                        val rawProgress = when {
                            pos < startMs -> 0f
                            pos >= endMs -> 1f
                            else -> ((pos - startMs).toFloat() / duration).coerceIn(0f, 1f)
                        }
                        if (rawProgress <= 0f) {
                            drawRect(
                                color = DimWordMaskColor,
                                blendMode = BlendMode.DstIn
                            )
                        } else if (rawProgress < 1f) {
                            val fracs = syllableFractions
                            val sweepProgress = if (
                                group.tokens.size > 1 &&
                                fracs != null &&
                                fracs.size == group.tokens.size
                            ) {
                                if (isRtlParagraph) {
                                    var minLeft = 1f
                                    for (i in group.tokens.indices) {
                                        val syl = group.tokens[i]
                                        val sylDur = (syl.endTimeMs - syl.startTimeMs).coerceAtLeast(1L)
                                        val sylProg = when {
                                            pos < syl.startTimeMs -> 0f
                                            pos >= syl.endTimeMs -> 1f
                                            else -> ((pos - syl.startTimeMs).toFloat() / sylDur).coerceIn(0f, 1f)
                                        }
                                        if (sylProg > 0f) {
                                            val [fStart, fEnd] = fracs[i]
                                            minLeft = minOf(minLeft, fEnd - (fEnd - fStart) * sylProg)
                                        }
                                    }
                                    minLeft.coerceIn(0f, 1f)
                                } else {
                                    var maxRight = 0f
                                    for (i in group.tokens.indices) {
                                        val syl = group.tokens[i]
                                        val sylDur = (syl.endTimeMs - syl.startTimeMs).coerceAtLeast(1L)
                                        val sylProg = when {
                                            pos < syl.startTimeMs -> 0f
                                            pos >= syl.endTimeMs -> 1f
                                            else -> ((pos - syl.startTimeMs).toFloat() / sylDur).coerceIn(0f, 1f)
                                        }
                                        if (sylProg > 0f) {
                                            val [fStart, fEnd] = fracs[i]
                                            maxRight = maxOf(maxRight, fStart + (fEnd - fStart) * sylProg)
                                        }
                                    }
                                    maxRight.coerceIn(0f, 1f)
                                }
                            } else {
                                rawProgress
                            }

                            if (isRtlParagraph && group.tokens.size > 1 && fracs != null) {
                                if (sweepProgress >= 1f) {
                                    drawRect(
                                        color = DimWordMaskColor,
                                        blendMode = BlendMode.DstIn
                                    )
                                } else if (sweepProgress > 0f) {
                                    val edgeStart = (sweepProgress - 0.10f).coerceIn(0f, 0.98f)
                                    val edgeEnd = (sweepProgress + 0.08f).coerceIn(edgeStart + 0.02f, 1f)
                                    drawRect(
                                        brush = Brush.horizontalGradient(
                                            0f to DimWordMaskColor,
                                            edgeStart to DimWordMaskColor,
                                            edgeEnd to Color.Black,
                                            1f to Color.Black
                                        ),
                                        blendMode = BlendMode.DstIn
                                    )
                                }
                            } else {
                                if (sweepProgress <= 0f) {
                                    drawRect(
                                        color = DimWordMaskColor,
                                        blendMode = BlendMode.DstIn
                                    )
                                } else if (sweepProgress < 1f) {
                                    val edgeStart = (sweepProgress - 0.08f).coerceIn(0f, 0.98f)
                                    val edgeEnd = (sweepProgress + 0.10f).coerceIn(edgeStart + 0.02f, 1f)
                                    drawRect(
                                        brush = Brush.horizontalGradient(
                                            0f to Color.Black,
                                            edgeStart to Color.Black,
                                            edgeEnd to DimWordMaskColor,
                                            1f to DimWordMaskColor
                                        ),
                                        blendMode = BlendMode.DstIn
                                    )
                                }
                            }
                        }
                    }
            )
        }
    }
}

@Composable
private fun BetterLyricsInterludeIndicator(
    visible: Boolean,
    progressProvider: () -> Float,
    textColor: Color,
    horizontalAlignment: Alignment.Horizontal
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(260)) + expandVertically(tween(260)),
        exit = fadeOut(tween(220)) + shrinkVertically(tween(220))
    ) {
        val infiniteTransition = rememberInfiniteTransition(label = "InterludeDotsPulse")
        val pulse by infiniteTransition.animateFloat(
            initialValue = 0.85f,
            targetValue = 1.15f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "InterludeDotScale"
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = when (horizontalAlignment) {
                Alignment.Start -> Alignment.CenterStart
                Alignment.End -> Alignment.CenterEnd
                else -> Alignment.Center
            }
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (dot in 0 until 3) {
                    val thresholdStart = dot / 3f
                    val thresholdEnd = (dot + 1) / 3f
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .graphicsLayer {
                                val progress = progressProvider()
                                val dotFill = ((progress - thresholdStart) / (thresholdEnd - thresholdStart))
                                    .coerceIn(0f, 1f)
                                val dotScale = if (dotFill in 0.01f..0.99f) pulse else 0.9f + (0.15f * dotFill)
                                alpha = 0.28f + (0.72f * dotFill)
                                scaleX = dotScale
                                scaleY = dotScale
                            }
                            .clip(CircleShape)
                            .background(textColor)
                    )
                }
            }
        }
    }
}

private data class LyricsPlaybackIndices(
    val activeIndex: Int,
    val interludeAfterIndex: Int,
    val isBeforeFirstLine: Boolean
)

private fun findActiveCandidateIndex(lines: List<BetterLyricLine>, positionMs: Long): Int {
    var low = 0
    var high = lines.lastIndex
    var candidate = 0
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (lines[mid].startTimeMs <= positionMs) {
            candidate = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return candidate
}

private fun resolvePlaybackIndices(
    lines: List<BetterLyricLine>,
    isWordSynced: Boolean,
    positionMs: Long
): LyricsPlaybackIndices {
    if (lines.isEmpty()) {
        return LyricsPlaybackIndices(
            activeIndex = -1,
            interludeAfterIndex = -1,
            isBeforeFirstLine = false
        )
    }

    val firstStart = lines.first().startTimeMs
    if (positionMs < firstStart) {
        val showIntro = firstStart > 3_000L
        return LyricsPlaybackIndices(
            activeIndex = -1,
            interludeAfterIndex = if (showIntro) -1 else -2,
            isBeforeFirstLine = showIntro
        )
    }

    val candidate = findActiveCandidateIndex(lines, positionMs)
    val current = lines[candidate]
    val next = lines.getOrNull(candidate + 1) ?: return LyricsPlaybackIndices(
        activeIndex = candidate,
        interludeAfterIndex = -2,
        isBeforeFirstLine = false
    )
    if (isWordSynced && current.words.isNotEmpty()) {
        val wordFinish = current.words.last().endTimeMs.coerceAtLeast(current.startTimeMs)
        val gapDuration = next.startTimeMs - wordFinish
        if (gapDuration > 4_000L && positionMs > wordFinish + 450L) {
            return LyricsPlaybackIndices(
                activeIndex = -1,
                interludeAfterIndex = candidate,
                isBeforeFirstLine = false
            )
        }
    } else if (current.endTimeMs > current.startTimeMs && current.endTimeMs < next.startTimeMs) {
        val gapDuration = next.startTimeMs - current.endTimeMs
        if (gapDuration > 3_000L && positionMs > current.endTimeMs + 350L) {
            return LyricsPlaybackIndices(
                activeIndex = -1,
                interludeAfterIndex = candidate,
                isBeforeFirstLine = false
            )
        }
    }

    return LyricsPlaybackIndices(
        activeIndex = candidate,
        interludeAfterIndex = -2,
        isBeforeFirstLine = false
    )
}

private fun resolveInterludeProgress(
    lines: List<BetterLyricLine>,
    isWordSynced: Boolean,
    positionMs: Long
): Float {
    if (lines.isEmpty()) return 0f

    val firstStart = lines.first().startTimeMs
    if (positionMs < firstStart) {
        return if (firstStart > 0L) (positionMs.toFloat() / firstStart).coerceIn(0f, 1f) else 0f
    }

    val candidate = findActiveCandidateIndex(lines, positionMs)
    val current = lines[candidate]
    val next = lines.getOrNull(candidate + 1) ?: return 0f

    if (isWordSynced && current.words.isNotEmpty()) {
        val wordFinish = current.words.last().endTimeMs.coerceAtLeast(current.startTimeMs)
        val gapDuration = next.startTimeMs - wordFinish
        if (gapDuration > 4_000L && positionMs > wordFinish + 450L) {
            val interludeStart = wordFinish + 450L
            val interludeLen = (next.startTimeMs - interludeStart).coerceAtLeast(1L)
            return ((positionMs - interludeStart).toFloat() / interludeLen).coerceIn(0f, 1f)
        }
    } else if (current.endTimeMs > current.startTimeMs && current.endTimeMs < next.startTimeMs) {
        val gapDuration = next.startTimeMs - current.endTimeMs
        if (gapDuration > 3_000L && positionMs > current.endTimeMs + 350L) {
            val interludeStart = current.endTimeMs + 350L
            val interludeLen = (next.startTimeMs - interludeStart).coerceAtLeast(1L)
            return ((positionMs - interludeStart).toFloat() / interludeLen).coerceIn(0f, 1f)
        }
    }
    return 0f
}

private fun buildWordGroupsForLine(line: BetterLyricLine): List<LyricWordGroup> {
    if (line.words.isEmpty()) return emptyList()
    val groups = mutableListOf<LyricWordGroup>()
    val currentTokens = mutableListOf<BetterLyricWord>()
    for (word in line.words) {
        currentTokens += word
        if (word.hasTrailingSpace) {
            groups += LyricWordGroup(currentTokens.toList())
            currentTokens.clear()
        }
    }
    if (currentTokens.isNotEmpty()) {
        groups += LyricWordGroup(currentTokens.toList())
    }
    return groups
}
