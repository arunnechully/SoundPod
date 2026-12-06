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
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.github.core.ui.LocalAppearance
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val DesignSize = 500f
private const val DotRadius = 52f
private const val MergedRadius = 82f
private const val OrbitRadius = 98f
private const val DotCount = 4
private const val BaseDurationMs = 1800
private const val SpreadHoldEnd = 0.20f
private const val MergeEnd = 0.45f
private const val BlobHoldEnd = 0.58f
private const val ExpandEnd = 0.83f

private val MoveEasing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
private val SpinEasing = CubicBezierEasing(0.45f, 0f, 0.25f, 1f)

private fun spreadAt(p: Float): Float = when {
    p < SpreadHoldEnd -> 1f
    p < MergeEnd -> 1f - MoveEasing.transform((p - SpreadHoldEnd) / (MergeEnd - SpreadHoldEnd))
    p < BlobHoldEnd -> 0f
    p < ExpandEnd -> MoveEasing.transform((p - BlobHoldEnd) / (ExpandEnd - BlobHoldEnd))
    else -> 1f
}

private fun companionColorOf(accent: Color): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(accent.toArgb(), hsv)
    hsv[0] = (hsv[0] + 35f) % 360f
    if (hsv[1] < 0.15f) return lerp(accent, Color.White, 0.5f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

@Composable
fun LoadingAnimation(
    modifier: Modifier = Modifier,
    speed: Float = 1f,
    isPlaying: Boolean = true
) {
    val accent = LocalAppearance.current.colorPalette.accent
    val secondary = remember(accent) { companionColorOf(accent) }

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

        val spread = spreadAt(progress)
        val rotation = SpinEasing.transform(progress) * 2.0 * PI
        val radius = (DotRadius + (MergedRadius - DotRadius) * (1f - spread)) * scale
        val orbit = OrbitRadius * spread * scale
        val blendedSecondary = lerp(accent, secondary, spread)

        for (i in 0 until DotCount) {
            val angle = -PI / 2.0 + i * (PI / 2.0) + rotation
            drawCircle(
                color = if (i % 2 == 0) accent else blendedSecondary,
                radius = radius,
                center = center + Offset(
                    x = cos(angle).toFloat() * orbit,
                    y = sin(angle).toFloat() * orbit
                )
            )
        }
    }
}
