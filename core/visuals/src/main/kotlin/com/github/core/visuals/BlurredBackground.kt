package com.github.core.visuals

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade

@Composable
fun BlurredBackground(
    thumbnailUrl: String?,
    modifier: Modifier = Modifier,
    cacheKey: String? = null,
) {
    AnimatedContent(
        targetState = thumbnailUrl to cacheKey,
        transitionSpec = {
            fadeIn(animationSpec = tween(1200)) togetherWith
            fadeOut(animationSpec = tween(1200))
        },
        label = "BlurredBackgroundTransition",
        modifier = modifier.fillMaxSize()
    ) { state ->
        val targetUrl = state.first
        val targetCacheKey = state.second
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current)
                .data(targetUrl)
                .apply {
                    if (!targetCacheKey.isNullOrBlank() &&
                        targetUrl != null &&
                        (targetUrl.startsWith("http://") || targetUrl.startsWith("https://"))
                    ) {
                        diskCacheKey(targetCacheKey)
                        memoryCacheKey(targetCacheKey)
                    }
                }
                .size(128)
                .crossfade(true)
                .build(),
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .blur(80.dp)
                .alpha(0.45f),
            contentScale = ContentScale.Crop
        )
    }
}
