package com.github.soundpod.ui.animations

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import com.github.core.ui.LocalAppearance
import com.github.core.visuals.BlurredBackground
import com.github.core.visuals.ColorClusters
import com.github.core.visuals.LocalCoreBlurState
import com.github.core.visuals.ThemedLottieBackground
import com.github.core.visuals.adaptToTheme
import com.github.core.visuals.coreBlurSource
import com.github.core.visuals.extractColorClusters
import com.github.core.visuals.rememberCoreBlurState
import com.github.soundpod.utils.rememberPreference

const val PLAYER_BACKGROUND_STYLE_KEY = "player_background_style"

object BackgroundStyles {
    const val OFF = -1
    const val CROSS_FADE = 0
    const val ABSTRACT_1 = 1
    const val ABSTRACT_2 = 2
    const val ABSTRACT_3 = 3
    const val ABSTRACT_4 = 4
    const val BLURRED = 5
}

@Composable
fun PlayerBackground(
    thumbnailUrl: String?,
    modifier: Modifier = Modifier,
    thumbnailCacheKey: String? = null,
    expandProgress: Float = 0f,
    content: @Composable () -> Unit
) {
    val currentStyle by rememberPreference(PLAYER_BACKGROUND_STYLE_KEY, BackgroundStyles.CROSS_FADE)
    val (colorPalette) = LocalAppearance.current
    val context = LocalContext.current

    val fallbackColor = colorPalette.accent

    var clusters by remember { 
        mutableStateOf(ColorClusters(fallbackColor, fallbackColor, fallbackColor, fallbackColor, fallbackColor, fallbackColor))
    }

    LaunchedEffect(thumbnailUrl, thumbnailCacheKey, colorPalette) {
        clusters =
            extractColorClusters(context, thumbnailUrl, fallbackColor, cacheKey = thumbnailCacheKey)
    }

    val isDark = colorPalette.isDark
    val baseBackground = colorPalette.background0
    val targetBackgroundColorRaw = remember(clusters, isDark, currentStyle) {
        if (currentStyle == BackgroundStyles.OFF) {
            baseBackground
        } else {
            val adapted = clusters.surface.adaptToTheme(isDark)
            adapted.copy(alpha = if (isDark) 0.35f else 0.25f).compositeOver(baseBackground)
        }
    }
    val targetBackgroundColor by animateColorAsState(
        targetValue = targetBackgroundColorRaw,
        animationSpec = tween(1200),
        label = "targetBackgroundColor"
    )

    val blurState = rememberCoreBlurState(
        enabled = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) && (expandProgress > 0f),
        drawInvalidationReader = {
            targetBackgroundColor
            currentStyle
        },
    )

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .coreBlurSource(blurState)
                .background(targetBackgroundColor),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(expandProgress),
            ) {
                when (currentStyle) {
                    BackgroundStyles.OFF -> {
                        // Already handled by targetBackgroundColor
                    }

                    BackgroundStyles.CROSS_FADE -> {
                        val staticColor by animateColorAsState(
                            targetValue = clusters.c1,
                            animationSpec = tween(1000),
                            label = "staticColor"
                        )
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(baseBackground)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0f to staticColor.copy(alpha = if (isDark) 0.45f else 0.35f),
                                        0.5f to staticColor.copy(alpha = if (isDark) 0.45f else 0.35f),
                                        1f to Color.Transparent
                                    )
                                )
                        )
                    }

                    BackgroundStyles.BLURRED -> {
                        BlurredBackground(
                            thumbnailUrl = thumbnailUrl,
                            cacheKey = thumbnailCacheKey,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    else -> {
                        ThemedLottieBackground(
                            animationNumber = currentStyle,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
        CompositionLocalProvider(LocalCoreBlurState provides blurState) {
            content()
        }
    }
}
