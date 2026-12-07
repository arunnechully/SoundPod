package com.github.soundpod.github

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.core.ui.LocalAppearance
import com.github.soundpod.R
import com.github.soundpod.ui.components.common.UpdateStatus

@Composable
fun DownloadProgressBar(
    status: UpdateStatus.Downloading,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
    width: Dp = 120.dp
) {
    DownloadProgressBar(
        progress = status.progress,
        modifier = modifier,
        height = height,
        width = width
    )
}

@Composable
fun DownloadProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
    width: Dp = 120.dp,
    onClick: (() -> Unit)? = null
) {
    val (colorPalette) = LocalAppearance.current
    val clampedProgress = progress.coerceIn(0f, 1f)
    val progressAnimated by animateFloatAsState(
        targetValue = clampedProgress,
        label = "DownloadProgress"
    )

    val accentColor = colorPalette.accent
    val trackColor = colorPalette.accent.copy(alpha = 0.2f)
    val textColor by animateColorAsState(
        targetValue = if (progressAnimated > 0.5f) colorPalette.onAccent else colorPalette.text,
        label = "DownloadProgressTextColor"
    )

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (onClick != null && isPressed) 0.94f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "DownloadProgressScale"
    )

    val label = if (progress < 0f) {
        stringResource(id = R.string.downloading)
    } else {
        "${(clampedProgress * 100).toInt()}%"
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(height)
            .width(width)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(50))
            .background(trackColor)
            .drawBehind {
                drawRect(
                    color = accentColor,
                    size = Size(
                        width = size.width * progressAnimated,
                        height = size.height
                    )
                )
            }
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = ripple(color = colorPalette.text),
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 12.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = FontWeight.Medium
            ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}