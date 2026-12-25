package com.github.soundpod.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.service.AudioVisualizer
import kotlin.math.exp

@Composable
fun MusicBars(
    color: Color,
    modifier: Modifier = Modifier,
    barWidth: Dp = 2.5.dp,
    @Suppress("UNUSED_PARAMETER") cornerRadius: Dp = 16.dp,
    columns: Int = AudioVisualizer.BAND_COUNT,
    dotsPerColumn: Int = 6,
    dotSpacing: Dp = 1.5.dp,
    columnSpacing: Dp = 1.5.dp,
) {
    val binder = LocalPlayerServiceBinder.current
    val colCount = columns.coerceAtLeast(1)
    val displayedLevels = remember(colCount) { FloatArray(colCount) { AudioVisualizer.MIN_LEVEL } }
    val targetScratch =
        remember { FloatArray(AudioVisualizer.BAND_COUNT) { AudioVisualizer.MIN_LEVEL } }
    val frameTick = remember { mutableLongStateOf(0L) }

    LaunchedEffect(colCount, binder) {
        var lastNanos = 0L
        var lastPlayerPosMs = -1L
        var smoothPosUs = -1L

        while (true) {
            withFrameNanos { nowNanos ->
                val dt = if (lastNanos == 0L) {
                    1f / 60f
                } else {
                    ((nowNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                }
                lastNanos = nowNanos

                val player = binder?.player
                if ((player != null) && !player.isPlaying) {
                    lastPlayerPosMs = -1L
                    smoothPosUs = -1L
                    targetScratch.fill(AudioVisualizer.MIN_LEVEL)
                } else {
                    val playbackPosUs = if (player != null) {
                        val rawPosMs = player.currentPosition.coerceAtLeast(0L)
                        val rawPosUs = rawPosMs * 1_000L
                        val speed = player.playbackParameters.speed.coerceAtLeast(0.1f)
                        if (rawPosMs != lastPlayerPosMs || smoothPosUs < 0L || kotlin.math.abs(
                                rawPosUs - smoothPosUs
                            ) > 120_000L
                        ) {
                            lastPlayerPosMs = rawPosMs
                            smoothPosUs = rawPosUs
                        } else {
                            smoothPosUs += (dt * 1_000_000f * speed).toLong()
                        }
                        smoothPosUs
                    } else {
                        -1L
                    }
                    AudioVisualizer.readLevelsAt(playbackPosUs, targetScratch)
                }

                for (i in 0 until colCount) {
                    val target = targetScratch.getOrElse(i) { AudioVisualizer.MIN_LEVEL }
                        .coerceIn(AudioVisualizer.MIN_LEVEL, 1f)
                    val current = displayedLevels[i]
                    val rate = if (target > current) 42f else 9.5f
                    val factor = 1f - exp(-rate * dt)
                    displayedLevels[i] = current + ((target - current) * factor)
                }
                frameTick.longValue = nowNanos
            }
        }
    }

    val totalWidth = (barWidth * colCount) + (columnSpacing * (colCount - 1))

    Canvas(
        modifier = modifier.width(totalWidth),
    ) {
        // Read inside draw scope only so the composable never recomposes per frame
        frameTick.longValue

        val rows = dotsPerColumn.coerceAtLeast(1)
        val dotSpacingPx = dotSpacing.toPx()
        val colSpacingPx = columnSpacing.toPx()
        val colWidthPx = barWidth.toPx()

        val totalVerticalSpacing = dotSpacingPx * (rows - 1)
        val dotDiameter = ((size.height - totalVerticalSpacing) / rows)
            .coerceAtMost(colWidthPx)
            .coerceAtLeast(1f)
        val radius = dotDiameter / 2f
        val stepY = if (rows > 1) (size.height - dotDiameter) / (rows - 1) else 0f

        for (colIndex in 0 until colCount) {
            val centerX = (colIndex * (colWidthPx + colSpacingPx)) + (colWidthPx / 2f)
            val activeValue = displayedLevels[colIndex] * rows
            val fullDots = activeValue.toInt()
            val partial = (activeValue - fullDots).coerceIn(0f, 1f)

            for (dotIndex in 0 until rows) {
                val intensity = when {
                    dotIndex < fullDots -> 1f
                    dotIndex == fullDots && partial > 0.02f -> partial
                    dotIndex == 0 -> 0.85f
                    else -> continue
                }
                val dotRadius = if (dotIndex < fullDots || dotIndex == 0) {
                    radius
                } else {
                    radius * (0.55f + 0.45f * intensity)
                }
                val centerY = size.height - radius - (dotIndex * stepY)
                drawCircle(
                    color = color.copy(alpha = color.alpha * intensity),
                    radius = dotRadius,
                    center = Offset(centerX, centerY),
                )
            }
        }
    }
}
