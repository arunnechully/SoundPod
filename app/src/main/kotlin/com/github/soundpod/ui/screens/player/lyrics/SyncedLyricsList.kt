package com.github.soundpod.ui.screens.player.lyrics

import android.os.Build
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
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
    val tokens: List<BetterLyricWord>
) {
    val startTimeMs: Long get() = tokens.first().startTimeMs
    val endTimeMs: Long get() = tokens.last().endTimeMs.coerceAtLeast(startTimeMs + 140L)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SyncedLyricsList(
    lines: List<BetterLyricLine>,
    isWordSynced: Boolean,
    player: Player?,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Center,
    onLineClick: (Long) -> Unit = {}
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

    // Smooth monotonic 60/120fps frame-interpolated position tracking while playing
    LaunchedEffect(player, lines, discontinuitySignal) {
        if (player == null) return@LaunchedEffect
        var lastRawPos = -1L
        var anchorPos = 0L
        var anchorFrameNanos = 0L

        while (isActive) {
            if (player.isPlaying) {
                withFrameNanos { frameNanos ->
                    val rawPos = player.currentPosition.coerceAtLeast(0L)
                    val speed = player.playbackParameters.speed.coerceAtLeast(0.1f)
                    if (anchorFrameNanos == 0L || rawPos < lastRawPos - 30L || abs(rawPos - positionMs) > 150L) {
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
                delay(120.milliseconds)
            }
        }
    }

    val wordGroupsByLine = remember(lines, isWordSynced) {
        if (isWordSynced) lines.map { line -> buildWordGroupsForLine(line) } else emptyList()
    }

    val playbackState = remember(lines, isWordSynced, positionMs) {
        resolvePlaybackState(lines, isWordSynced, positionMs)
    }
    val activeIndex = playbackState.activeIndex
    val interludeAfterIndex = playbackState.interludeAfterIndex
    val interludeProgress = playbackState.interludeProgress

    var userScrolledRecently by remember { mutableStateOf(false) }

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
            key = { index, line -> "${index}_${line.startTimeMs}" }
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
            val targetBlurDp = when {
                isActive -> 0f
                distance == 1 -> 0.6f
                distance == 2 -> 1.4f
                else -> 2.2f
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
            val animatedBlur by animateFloatAsState(
                targetValue = targetBlurDp,
                animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
                label = "BetterLyricLineBlur"
            )

            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                if (index == 0 && interludeAfterIndex == -1 && playbackState.isBeforeFirstLine) {
                    BetterLyricsInterludeIndicator(
                        visible = true,
                        progress = interludeProgress,
                        textColor = colorPalette.text,
                        horizontalAlignment = horizontalAlignment
                    )
                }

                val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && animatedBlur > 0.1f) {
                    Modifier.blur(animatedBlur.dp)
                } else {
                    Modifier
                }

                val lineLiftTargetPx = with(LocalDensity.current) { if (isActive) -2.dp.toPx() else 0f }
                val animatedLineLiftPx by animateFloatAsState(
                    targetValue = lineLiftTargetPx,
                    animationSpec = spring(
                        dampingRatio = 0.78f,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    label = "BetterLyricLineLift"
                )

                Column(
                    horizontalAlignment = horizontalAlignment,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(blurModifier)
                        .graphicsLayer {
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
                            positionMs = positionMs,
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(animatedAlpha)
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
                                .alpha(if (isActive) 0.72f else animatedAlpha * 0.65f)
                        )
                    }
                }

                if (interludeAfterIndex == index && !playbackState.isBeforeFirstLine) {
                    BetterLyricsInterludeIndicator(
                        visible = true,
                        progress = interludeProgress,
                        textColor = colorPalette.text,
                        horizontalAlignment = horizontalAlignment
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BetterLyricsActiveLine(
    wordGroups: List<LyricWordGroup>,
    positionMs: Long,
    textColor: Color,
    horizontalAlignment: Alignment.Horizontal
) {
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

            // Better Lyrics gentle upward float + pop while active, settling softly after sung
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
            val glowAlpha = when {
                rawProgress <= 0f -> 0f
                rawProgress < 1f -> 0.62f * popCurve
                else -> 0.22f * (1f - settleProgress)
            }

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
                        lineHeight = 31.sp,
                        shadow = if (glowAlpha > 0.02f) {
                            Shadow(
                                color = textColor.copy(alpha = glowAlpha),
                                blurRadius = 14f
                            )
                        } else null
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
                            lineHeight = 31.sp,
                            shadow = Shadow(
                                color = textColor.copy(alpha = glowAlpha),
                                blurRadius = 16f
                            )
                        )
                    }
                }

                Text(
                    text = wordText,
                    style = textStyle,
                    modifier = wordModifier
                )
            } else {
                // Keep split syllables / Indic conjuncts inside one AnnotatedString so shaping never breaks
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
                        lineHeight = 31.sp,
                        shadow = if (glowAlpha > 0.02f) {
                            Shadow(
                                color = textColor.copy(alpha = glowAlpha),
                                blurRadius = 14f
                            )
                        } else null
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
    progress: Float,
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
                    val dotFill = ((progress - thresholdStart) / (thresholdEnd - thresholdStart))
                        .coerceIn(0f, 1f)
                    val dotAlpha = 0.28f + (0.72f * dotFill)
                    val dotScale = if (dotFill in 0.01f..0.99f) pulse else 0.9f + (0.15f * dotFill)

                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .graphicsLayer {
                                scaleX = dotScale
                                scaleY = dotScale
                            }
                            .clip(CircleShape)
                            .background(textColor.copy(alpha = dotAlpha))
                    )
                }
            }
        }
    }
}

private data class LyricsPlaybackState(
    val activeIndex: Int,
    val interludeAfterIndex: Int,
    val interludeProgress: Float,
    val isBeforeFirstLine: Boolean
)

private fun resolvePlaybackState(
    lines: List<BetterLyricLine>,
    isWordSynced: Boolean,
    positionMs: Long
): LyricsPlaybackState {
    if (lines.isEmpty()) {
        return LyricsPlaybackState(-1, -1, 0f, false)
    }

    val firstStart = lines.first().startTimeMs
    if (positionMs < firstStart) {
        val showIntro = firstStart > 3_000L
        val progress = if (firstStart > 0L) (positionMs.toFloat() / firstStart).coerceIn(0f, 1f) else 0f
        return LyricsPlaybackState(
            activeIndex = -1,
            interludeAfterIndex = if (showIntro) -1 else -2,
            interludeProgress = progress,
            isBeforeFirstLine = showIntro
        )
    }

    var candidate = 0
    for (i in lines.indices) {
        if (lines[i].startTimeMs <= positionMs) {
            candidate = i
        } else {
            break
        }
    }

    val current = lines[candidate]
    val next = lines.getOrNull(candidate + 1)
    if (next != null) {
        if (isWordSynced && current.words.isNotEmpty()) {
            val wordFinish = current.words.last().endTimeMs.coerceAtLeast(current.startTimeMs)
            val gapDuration = next.startTimeMs - wordFinish
            if (gapDuration > 4_000L && positionMs > wordFinish + 450L) {
                val interludeStart = wordFinish + 450L
                val interludeLen = (next.startTimeMs - interludeStart).coerceAtLeast(1L)
                val progress = ((positionMs - interludeStart).toFloat() / interludeLen).coerceIn(0f, 1f)
                return LyricsPlaybackState(
                    activeIndex = -1,
                    interludeAfterIndex = candidate,
                    interludeProgress = progress,
                    isBeforeFirstLine = false
                )
            }
        } else if (current.endTimeMs > current.startTimeMs && current.endTimeMs < next.startTimeMs) {
            // Line-synced LRC with an explicit blank break marker ([mm:ss.xx]) ending the vocal line
            val gapDuration = next.startTimeMs - current.endTimeMs
            if (gapDuration > 3_000L && positionMs > current.endTimeMs + 350L) {
                val interludeStart = current.endTimeMs + 350L
                val interludeLen = (next.startTimeMs - interludeStart).coerceAtLeast(1L)
                val progress = ((positionMs - interludeStart).toFloat() / interludeLen).coerceIn(0f, 1f)
                return LyricsPlaybackState(
                    activeIndex = -1,
                    interludeAfterIndex = candidate,
                    interludeProgress = progress,
                    isBeforeFirstLine = false
                )
            }
        }
    }

    return LyricsPlaybackState(
        activeIndex = candidate,
        interludeAfterIndex = -2,
        interludeProgress = 0f,
        isBeforeFirstLine = false
    )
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
