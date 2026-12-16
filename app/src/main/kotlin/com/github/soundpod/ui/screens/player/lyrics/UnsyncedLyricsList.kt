package com.github.soundpod.ui.screens.player.lyrics

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.github.core.ui.LocalAppearance
import com.github.soundpod.utils.verticalFadingEdge
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.exp
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun UnsyncedLyricsList(
    text: String,
    player: Player?,
    modifier: Modifier = Modifier,
    durationMs: Long? = null,
    contentPadding: PaddingValues = PaddingValues(24.dp),
    textAlign: TextAlign = TextAlign.Center,
) {
    val (colorPalette) = LocalAppearance.current

    key(text) {
        val scrollState = rememberScrollState()

        var positionMs by remember(player) {
            mutableLongStateOf(player?.currentPosition?.coerceAtLeast(0L) ?: 0L)
        }
        var resolvedDurationMs by remember(player, durationMs) {
            mutableLongStateOf(
                player?.duration?.takeIf { it > 0L }
                    ?: durationMs?.takeIf { it > 0L }
                    ?: 0L
            )
        }
        var discontinuitySignal by remember(player) { mutableIntStateOf(0) }

        LaunchedEffect(durationMs) {
            val paramDuration = durationMs?.takeIf { it > 0L }
            if (paramDuration != null && resolvedDurationMs <= 0L) {
                resolvedDurationMs = paramDuration
            }
        }

        DisposableEffect(player) {
            if (player == null) return@DisposableEffect onDispose {}
            val listener = object : Player.Listener {
                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int
                ) {
                    positionMs = player.currentPosition.coerceAtLeast(0L)
                    val updatedDuration = player.duration.takeIf { it > 0L }
                    if (updatedDuration != null) {
                        resolvedDurationMs = updatedDuration
                    }
                    discontinuitySignal++
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    positionMs = player.currentPosition.coerceAtLeast(0L)
                    val updatedDuration = player.duration.takeIf { it > 0L }
                    if (updatedDuration != null) {
                        resolvedDurationMs = updatedDuration
                    }
                    discontinuitySignal++
                }

                override fun onEvents(player: Player, events: Player.Events) {
                    val updatedDuration = player.duration.takeIf { it > 0L }
                    if (updatedDuration != null && updatedDuration != resolvedDurationMs) {
                        resolvedDurationMs = updatedDuration
                    }
                }
            }
            player.addListener(listener)
            onDispose { player.removeListener(listener) }
        }

        LaunchedEffect(player, discontinuitySignal) {
            if (player == null) return@LaunchedEffect
            var lastRawPos = -1L
            var anchorPos = 0L
            var anchorFrameNanos = 0L

            while (isActive) {
                if (player.isPlaying) {
                    withFrameNanos { frameNanos ->
                        val rawPos = player.currentPosition.coerceAtLeast(0L)
                        val speed = player.playbackParameters.speed.coerceAtLeast(0.1f)
                        if (anchorFrameNanos == 0L || lastRawPos < 0L) {
                            lastRawPos = rawPos
                            anchorPos = rawPos
                            anchorFrameNanos = frameNanos
                            positionMs = rawPos
                        } else {
                            val elapsedMs = ((frameNanos - anchorFrameNanos) / 1_000_000.0 * speed)
                                .toLong()
                                .coerceIn(0L, 2_000L)
                            val predicted = anchorPos + elapsedMs
                            if (rawPos != lastRawPos) {
                                lastRawPos = rawPos
                                if (abs(rawPos - predicted) > 250L) {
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
                    val updatedDuration = player.duration.takeIf { it > 0L }
                    if (updatedDuration != null && updatedDuration != resolvedDurationMs) {
                        resolvedDurationMs = updatedDuration
                    }
                    delay(120.milliseconds)
                }
            }
        }

        var isPointerDown by remember { mutableStateOf(value = false) }
        var isUserScrolling by remember { mutableStateOf(value = false) }
        var hasInitialSynced by remember { mutableStateOf(value = false) }
        var subPixelOffset by remember { mutableFloatStateOf(0f) }

        LaunchedEffect(isUserScrolling) {
            if (isUserScrolling) {
                subPixelOffset = 0f
            }
        }

        LaunchedEffect(isUserScrolling, isPointerDown, scrollState.isScrollInProgress) {
            if (isUserScrolling && !isPointerDown && !scrollState.isScrollInProgress) {
                delay(2500.milliseconds)
                isUserScrolling = false
            }
        }

        LaunchedEffect(player, isUserScrolling, resolvedDurationMs, discontinuitySignal) {
            if (player == null || isUserScrolling || resolvedDurationMs <= 0L) {
                return@LaunchedEffect
            }

            if (scrollState.maxValue <= 0) {
                snapshotFlow { scrollState.maxValue }.first { it > 0 }
            }

            if (!hasInitialSynced) {
                val initialTarget = computeTargetScrollPx(
                    positionMs = positionMs,
                    durationMs = resolvedDurationMs,
                    maxVal = scrollState.maxValue
                )
                val initialInt = initialTarget.toInt().coerceIn(0, scrollState.maxValue)
                if (initialInt != scrollState.value) {
                    scrollState.dispatchRawDelta((initialInt - scrollState.value).toFloat())
                }
                subPixelOffset = if (initialInt >= scrollState.maxValue) {
                    0f
                } else {
                    (initialTarget - initialInt).coerceIn(0f, 1f)
                }
                hasInitialSynced = true
                delay(1200.milliseconds)
            }

            var smoothedScrollPx = scrollState.value.toFloat() + subPixelOffset
            var lastFrameNanos = 0L

            while (isActive) {
                val currentMax = scrollState.maxValue
                val currentTarget = if (currentMax > 0) {
                    computeTargetScrollPx(
                        positionMs = positionMs,
                        durationMs = resolvedDurationMs,
                        maxVal = currentMax
                    )
                } else {
                    0f
                }

                if (!player.isPlaying && abs(currentTarget - smoothedScrollPx) < 0.05f) {
                    lastFrameNanos = 0L
                    delay(120.milliseconds)
                    continue
                }

                withFrameNanos { frameNanos ->
                    val maxVal = scrollState.maxValue
                    if (maxVal <= 0) {
                        smoothedScrollPx = 0f
                        subPixelOffset = 0f
                        lastFrameNanos = frameNanos
                        return@withFrameNanos
                    }

                    val dtSec = if (lastFrameNanos == 0L) {
                        1f / 60f
                    } else {
                        ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                    }
                    lastFrameNanos = frameNanos

                    val targetPx = computeTargetScrollPx(
                        positionMs = positionMs,
                        durationMs = resolvedDurationMs,
                        maxVal = maxVal
                    )
                    val delta = targetPx - smoothedScrollPx

                    smoothedScrollPx = if (abs(delta) < 0.05f) {
                        targetPx
                    } else {
                        val damping = if (abs(delta) > 12f) 6.5f else 10f
                        val alpha = 1f - exp(-damping * dtSec)
                        smoothedScrollPx + (delta * alpha)
                    }.coerceIn(0f, maxVal.toFloat())

                    val intScroll = smoothedScrollPx.toInt().coerceIn(0, maxVal)
                    val remainder = (smoothedScrollPx - intScroll).coerceIn(0f, 1f)

                    if (intScroll != scrollState.value) {
                        scrollState.dispatchRawDelta((intScroll - scrollState.value).toFloat())
                    }
                    subPixelOffset = if (intScroll >= maxVal) 0f else remainder
                }
            }
        }

        val nestedScrollConnection = remember {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source == NestedScrollSource.UserInput && available.y != 0f) {
                        isUserScrolling = true
                    }
                    return Offset.Zero
                }
            }
        }

        Box(
            modifier = modifier
                .fillMaxSize()
                .verticalFadingEdge()
                .nestedScroll(nestedScrollConnection)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.any { it.pressed }
                            isPointerDown = pressed
                            if (pressed) {
                                isUserScrolling = true
                            }
                        }
                    }
                }
                .verticalScroll(scrollState)
                .padding(contentPadding),
        ) {
            Text(
                text = text,
                color = colorPalette.text,
                fontSize = 18.sp,
                lineHeight = 32.sp,
                textAlign = textAlign,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationY = -subPixelOffset
                    }
            )
        }
    }
}

private fun computeTargetScrollPx(
    positionMs: Long,
    durationMs: Long,
    maxVal: Int,
): Float {
    if (maxVal <= 0 || durationMs <= 0L) return 0f
    val introDelayMs = (durationMs * 0.04f).toLong().coerceAtMost(7_000L)
    val outroDelayMs = (durationMs * 0.04f).toLong().coerceAtMost(6_000L)
    val activeDurationMs = (durationMs - introDelayMs - outroDelayMs).coerceAtLeast(1L)
    val progress = ((positionMs - introDelayMs).toFloat() / activeDurationMs.toFloat()).coerceIn(0f, 1f)
    return progress * maxVal.toFloat()
}
