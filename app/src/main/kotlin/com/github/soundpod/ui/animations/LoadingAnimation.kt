package com.github.soundpod.ui.animations

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.github.core.ui.LocalAppearance
private const val DesignSize = 500f
private const val HalfSide = 57f
private const val OrbitRadius = 93f
private const val BaseDurationMs = 1030

private val Slots = arrayOf(
    Offset(0f, -OrbitRadius),
    Offset(OrbitRadius, 0f),
    Offset(0f, OrbitRadius),
    Offset(-OrbitRadius, 0f)
)

private val ShapeEasing = CubicBezierEasing(0.333f, 0f, 0.667f, 1f)

@Composable
fun LoadingAnimation(
    modifier: Modifier = Modifier,
    speed: Float = 1f,
    isPlaying: Boolean = true
) {
    val accent = LocalAppearance.current.colorPalette.accent
    val darkAccent = lerp(accent, Color.Black, 0.45f)

    val transition = rememberInfiniteTransition(label = "loading")
    val animated by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = (BaseDurationMs / speed.coerceAtLeast(0.1f)).toInt(),
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "loadingProgress"
    )
    val progress = if (isPlaying) animated else 0f

    Canvas(modifier = modifier.size(50.dp)) {
        val scale = size.minDimension / DesignSize
        val center = Offset(size.width / 2f, size.height / 2f)

        for (i in Slots.indices) {
            // First half: slot i -> i + 1, second half: i + 1 -> i + 2.
            val segment = if (progress < 0.5f) 0 else 1
            val t = ShapeEasing.transform(
                if (segment == 0) progress * 2f else (progress - 0.5f) * 2f
            )
            val from = Slots[(i + segment) % 4]
            val to = Slots[(i + segment + 1) % 4]
            val position = Offset(
                x = from.x + (to.x - from.x) * t,
                y = from.y + (to.y - from.y) * t
            )

            // Corner radius: 0 -> HalfSide (circle) -> 0
            val cornerFraction = if (segment == 0) t else 1f - t
            val side = HalfSide * 2f * scale
            val corner = HalfSide * scale * cornerFraction

            val topLeft = center + position * scale - Offset(side / 2f, side / 2f)

            rotate(degrees = 45f, pivot = center + position * scale) {
                drawRoundRect(
                    color = if (i % 2 == 0) darkAccent else accent,
                    topLeft = topLeft,
                    size = Size(side, side),
                    cornerRadius = CornerRadius(corner, corner)
                )
            }
        }
    }
}
