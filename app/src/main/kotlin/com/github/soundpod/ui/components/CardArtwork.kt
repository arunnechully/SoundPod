package com.github.soundpod.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.github.core.ui.LocalAppearance
import com.github.core.ui.hsl

@Composable
fun HistoryCardArtwork(
    modifier: Modifier = Modifier,
    accentColor: Color = LocalAppearance.current.colorPalette.accent,
) {
    val baseHsl = accentColor.hsl
    val primaryHue = shiftHue(baseHsl.hue, -42f)
    val secondaryHue = shiftHue(baseHsl.hue, -84f)
    val baseSat = baseHsl.saturation.coerceIn(0.35f, 0.68f)

    val topColor = Color.hsl(
        hue = primaryHue,
        saturation = baseSat,
        lightness = 0.28f
    )
    val bottomColor = Color.hsl(
        hue = secondaryHue,
        saturation = (baseSat * 0.9f).coerceIn(0.28f, 0.62f),
        lightness = 0.14f
    )
    val arcHighlight = Color.hsl(
        hue = shiftHue(baseHsl.hue, -24f),
        saturation = (baseSat + 0.12f).coerceIn(0.42f, 0.85f),
        lightness = 0.68f
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                brush = Brush.linearGradient(
                    colors = listOf(topColor, bottomColor)
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val anchor = Offset(x = w * 0.14f, y = h * 0.88f)

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        arcHighlight.copy(alpha = 0.24f),
                        Color.Transparent
                    ),
                    center = anchor,
                    radius = w * 0.9f
                ),
                radius = w * 0.9f,
                center = anchor
            )

            val ringRadii = listOf(0.28f, 0.46f, 0.66f, 0.86f)
            ringRadii.forEachIndexed { index, factor ->
                val radius = w * factor
                val alpha = 0.26f - (index * 0.045f)
                drawArc(
                    color = arcHighlight.copy(alpha = alpha),
                    startAngle = -92f,
                    sweepAngle = 98f,
                    useCenter = false,
                    topLeft = Offset(anchor.x - radius, anchor.y - radius),
                    size = Size(radius * 2f, radius * 2f),
                    style = Stroke(
                        width = (2.5f - (index * 0.35f)).dp.toPx(),
                        cap = StrokeCap.Round
                    )
                )
            }

            // Timeline echo bars in upper-left corner
            val barWidths = listOf(0.30f, 0.20f, 0.12f)
            val barHeight = 5.dp.toPx()
            val startX = w * 0.12f
            val startY = h * 0.14f
            val spacing = 9.dp.toPx()
            barWidths.forEachIndexed { index, widthFactor ->
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.20f - index * 0.04f),
                    topLeft = Offset(startX, startY + index * spacing),
                    size = Size(w * widthFactor, barHeight),
                    cornerRadius = CornerRadius(barHeight / 2f, barHeight / 2f)
                )
            }
        }
    }
}

@Composable
fun HeavyRotationCardArtwork(
    modifier: Modifier = Modifier,
    accentColor: Color = LocalAppearance.current.colorPalette.accent
) {
    val baseHsl = accentColor.hsl
    val primaryHue = baseHsl.hue
    val secondaryHue = shiftHue(baseHsl.hue, 38f)
    val baseSat = baseHsl.saturation.coerceIn(0.48f, 0.82f)

    val topColor = Color.hsl(
        hue = primaryHue,
        saturation = baseSat,
        lightness = 0.34f
    )
    val bottomColor = Color.hsl(
        hue = secondaryHue,
        saturation = (baseSat * 0.92f).coerceIn(0.42f, 0.78f),
        lightness = 0.16f
    )
    val ringHighlight = Color.hsl(
        hue = shiftHue(baseHsl.hue, 18f),
        saturation = (baseSat + 0.10f).coerceIn(0.55f, 0.90f),
        lightness = 0.72f
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                brush = Brush.linearGradient(
                    colors = listOf(topColor, bottomColor)
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val center = Offset(x = w * 0.5f, y = h * 0.5f)

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ringHighlight.copy(alpha = 0.28f),
                        Color.Transparent
                    ),
                    center = Offset(x = w * 0.78f, y = h * 0.22f),
                    radius = w * 0.75f
                ),
                radius = w * 0.75f,
                center = Offset(x = w * 0.78f, y = h * 0.22f)
            )

            // Subtle vinyl grooves
            val grooveRadii = listOf(0.24f, 0.34f, 0.44f, 0.54f)
            grooveRadii.forEachIndexed { index, factor ->
                drawCircle(
                    color = Color.White.copy(alpha = 0.08f + (index % 2) * 0.04f),
                    radius = w * factor,
                    center = center,
                    style = Stroke(width = 1.25.dp.toPx())
                )
            }

            // Dual opposing rotation arcs
            val outerRadius = w * 0.39f
            val innerRadius = w * 0.29f
            drawArc(
                color = ringHighlight.copy(alpha = 0.48f),
                startAngle = -55f,
                sweepAngle = 115f,
                useCenter = false,
                topLeft = Offset(center.x - outerRadius, center.y - outerRadius),
                size = Size(outerRadius * 2f, outerRadius * 2f),
                style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = Color.White.copy(alpha = 0.32f),
                startAngle = 125f,
                sweepAngle = 115f,
                useCenter = false,
                topLeft = Offset(center.x - outerRadius, center.y - outerRadius),
                size = Size(outerRadius * 2f, outerRadius * 2f),
                style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = ringHighlight.copy(alpha = 0.30f),
                startAngle = 25f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(center.x - innerRadius, center.y - innerRadius),
                size = Size(innerRadius * 2f, innerRadius * 2f),
                style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = Color.White.copy(alpha = 0.22f),
                startAngle = 205f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(center.x - innerRadius, center.y - innerRadius),
                size = Size(innerRadius * 2f, innerRadius * 2f),
                style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
}

private fun shiftHue(hue: Float, delta: Float): Float =
    (((hue + delta) % 360f) + 360f) % 360f
