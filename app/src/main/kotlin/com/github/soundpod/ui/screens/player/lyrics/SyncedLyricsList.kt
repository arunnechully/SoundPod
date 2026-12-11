package com.github.soundpod.ui.screens.player.lyrics

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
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
                reason: Int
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

    // Frame-interpolated updates only when playing; throttle polling when only line-level timing is needed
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
                        if (anchorFrameNanos == 0L || (rawPos < lastRawPos - 30L) || (abs(rawPos - positionMs) > 150L)) {
                            lastRawPos = rawPos
                            anchorPos = rawPos
                            anchorFrameNanos = frameNanos
                            positionMs = rawPos
                        } else if (rawPos != lastRawPos) {
                            lastRawPos = rawPos
                            val smoothPos = if (rawPos >= positionMs) rawPos else positionMs
                            anchorPos = smoothPos
                            anchorFrameNanos = frameNanos
                            positionMs = smoothPos
                        } else {
                            val elapsedMs = ((frameNanos - anchorFrameNanos) / 1_000_000.0 * speed)
                                .toLong()
                                .coerceIn(0L, 60L)
                            val predicted = anchorPos + elapsedMs
                            if (predicted > positionMs) {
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

    var userScrolledRecently by remember { mutableStateOf(value = false) }

    LaunchedEffect(lazyListState.isScrollInProgress) {
        if (lazyListState.isScrollInProgress) {
            userScrolledRecently = true
        } else if (userScrolledRecently) {
            delay(2500.milliseconds)
            userScrolledRecently = false
        }
    }

    val scrollTargetIndex = when {
        activeIndex >= 0 -> activeIndex
        interludeAfterIndex >= 0 -> (interludeAfterIndex + 1).coerceAtMost(lines.lastIndex.coerceAtLeast(0))
        else -> 0
    }

    LaunchedEffect(scrollTargetIndex, lines) {
        if (lines.isEmpty() || scrollTargetIndex < 0 || scrollTargetIndex >= lines.size || userScrolledRecently) {
            return@LaunchedEffect
        }
        var viewportHeight = lazyListState.layoutInfo.viewportSize.height
        if (viewportHeight <= 0) {
            viewportHeight = snapshotFlow { lazyListState.layoutInfo.viewportSize.height }
                .first { it > 0 }
        }
        val targetOffset = -(viewportHeight / 3)
        lazyListState.animateScrollToItem(
            index = scrollTargetIndex,
            scrollOffset = targetOffset
        )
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

    val density = LocalDensity.current
    val activeLiftPx = with(density) { -2.dp.toPx() }
    val interludeProgressProvider = remember(lines, isWordSynced) {
        { resolveInterludeProgress(lines, isWordSynced, positionMs) }
    }
    val positionProvider = remember { { positionMs } }

    LazyColumn(
        state = lazyListState,
        modifier = modifier
            .fillMaxSize()
            .verticalFadingEdge(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 56.dp),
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
                distance == 1 -> 0.96f
                else -> 0.92f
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
                    dampingRatio = 0.80f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "BetterLyricLineScale"
            )
            val animatedLineLiftPx by animateFloatAsState(
                targetValue = if (isActive) activeLiftPx else 0f,
                animationSpec = spring(
                    dampingRatio = 0.78f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "BetterLyricLineLift"
            )

            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                if (index == 0 && interludeAfterIndex == -1 && isBeforeFirstLine) {
                    BetterLyricsInterludeIndicator(
                        visible = true,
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
                        .clickable { onLineClick(line.startTimeMs) }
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
                            style = TextStyle(
                                color = colorPalette.text,
                                fontSize = 19.sp,
                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                                lineHeight = 29.sp,
                                shadow = if (isActive) {
                                    Shadow(
                                        color = colorPalette.text.copy(alpha = 0.45f),
                                        blurRadius = 16f
                                    )
                                } else null
                            ),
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

                if (interludeAfterIndex == index && !isBeforeFirstLine) {
                    BetterLyricsInterludeIndicator(
                        visible = true,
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
    val positionMs = positionProvider()
    val density = LocalDensity.current
    val maxLiftPx = with(density) { 2.8.dp.toPx() }
    val dimColor = textColor.copy(alpha = 0.36f)

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp, horizontalAlignment),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        wordGroups.forEach { group ->
            val startMs = group.startTimeMs
            val endMs = group.endTimeMs
            val duration = (endMs - startMs).coerceAtLeast(1L)

            val rawProgress = when {
                positionMs < startMs -> 0f
                positionMs >= endMs -> 1f
                else -> ((positionMs - startMs).toFloat() / duration).coerceIn(0f, 1f)
            }

            val settleProgress = if (positionMs >= endMs) {
                ((positionMs - endMs).toFloat() / 240f).coerceIn(0f, 1f)
            } else {
                0f
            }

            val liftFactor = when {
                rawProgress <= 0f -> 0f
                rawProgress < 1f -> sin(rawProgress.coerceIn(0f, 1f) * (PI / 2f)).toFloat()
                else -> 1f - 0.55f * settleProgress
            }

            val popCurve = if (rawProgress in 0.001f..0.999f) {
                sin(rawProgress * PI).toFloat()
            } else {
                0f
            }

            val wordScale = 1f + (0.055f * popCurve)

            val wordModifier = Modifier.graphicsLayer {
                translationY = -maxLiftPx * liftFactor
                scaleX = wordScale
                scaleY = wordScale
            }

            if (group.tokens.size == 1) {
                val wordText = group.tokens[0].text
                val textStyle = when {
                    rawProgress <= 0f -> TextStyle(
                        color = dimColor,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 31.sp
                    )
                    rawProgress >= 1f -> TextStyle(
                        color = textColor,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 31.sp
                    )
                    else -> {
                        val edgeStart = (rawProgress - 0.08f).coerceIn(0f, 0.98f)
                        val edgeEnd = (rawProgress + 0.10f).coerceIn(edgeStart + 0.02f, 1f)
                        val brush = Brush.horizontalGradient(
                            0f to textColor,
                            edgeStart to textColor,
                            edgeEnd to dimColor,
                            1f to dimColor
                        )
                        TextStyle(
                            brush = brush,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 31.sp
                        )
                    }
                }

                Text(
                    text = wordText,
                    style = textStyle,
                    modifier = wordModifier
                )
            } else {
                val annotated = buildAnnotatedString {
                    group.tokens.forEach { syllable ->
                        val sylDur = (syllable.endTimeMs - syllable.startTimeMs).coerceAtLeast(1L)
                        val sylProgress = when {
                            positionMs < syllable.startTimeMs -> 0f
                            positionMs >= syllable.endTimeMs -> 1f
                            else -> ((positionMs - syllable.startTimeMs).toFloat() / sylDur).coerceIn(0f, 1f)
                        }
                        val sylAlpha = 0.36f + (0.64f * sylProgress)
                        withStyle(
                            SpanStyle(
                                color = textColor.copy(alpha = sylAlpha),
                                fontWeight = FontWeight.Bold
                            )
                        ) {
                            append(syllable.text)
                        }
                    }
                }

                Text(
                    text = annotated,
                    style = TextStyle(
                        fontSize = 21.sp,
                        lineHeight = 31.sp
                    ),
                    modifier = wordModifier
                )
            }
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

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(260)) + expandVertically(tween(260)),
        exit = fadeOut(tween(220)) + shrinkVertically(tween(220))
    ) {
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
