package com.github.soundpod.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.media3.common.util.UnstableApi
import coil3.compose.AsyncImage
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.ui.screens.album.AlbumScreen
import com.github.soundpod.ui.screens.artist.ArtistScreen
import com.github.soundpod.ui.screens.favorites.FavoriteTracksScreen
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.isLandscape
import com.github.soundpod.utils.rememberThumbnailRequest
import kotlin.math.roundToInt

sealed class FavoriteExpandTarget {
    data object FavoriteTracks : FavoriteExpandTarget()
    data class Album(val id: String) : FavoriteExpandTarget()
    data class Artist(val id: String) : FavoriteExpandTarget()
}

@Immutable
data class ActiveCardExpand(
    val target: FavoriteExpandTarget,
    val boundsInHost: Rect,
    val cornerRadius: Dp = 28.dp,
    val cardColor: Color,
    val title: String? = null,
    val label: String? = null,
    val subtitle: String? = null,
    val thumbnailUrl: String? = null,
    val thumbnailCacheKey: String? = null,
)

@Stable
class CardExpandController {
    var hostCoordinates: LayoutCoordinates? = null
    var activeExpand by mutableStateOf<ActiveCardExpand?>(null)
    var targetExpandProgress by mutableFloatStateOf(0f)
    var currentExpandProgress by mutableFloatStateOf(0f)

    fun boundsRelativeToHost(cardCoordinates: LayoutCoordinates?): Rect? {
        val card = cardCoordinates?.takeIf { it.isAttached } ?: return null
        val host = hostCoordinates?.takeIf { it.isAttached }
        return host?.localBoundingBoxOf(card, clipBounds = false) ?: card.boundsInRoot()
    }

    fun open(
        target: FavoriteExpandTarget,
        cardCoordinates: LayoutCoordinates?,
        cornerRadius: Dp = 28.dp,
        cardColor: Color,
        title: String? = null,
        label: String? = null,
        subtitle: String? = null,
        thumbnailUrl: String? = null,
        thumbnailCacheKey: String? = null,
    ): Boolean {
        val bounds = boundsRelativeToHost(cardCoordinates) ?: return false
        if ((bounds.width <= 0f) || (bounds.height <= 0f)) return false
        activeExpand = ActiveCardExpand(
            target = target,
            boundsInHost = bounds,
            cornerRadius = cornerRadius,
            cardColor = cardColor,
            title = title,
            label = label,
            subtitle = subtitle,
            thumbnailUrl = thumbnailUrl,
            thumbnailCacheKey = thumbnailCacheKey,
        )
        targetExpandProgress = 1f
        return true
    }

    fun close() {
        targetExpandProgress = 0f
    }

    fun clearImmediate() {
        targetExpandProgress = 0f
        currentExpandProgress = 0f
        activeExpand = null
    }
}

val LocalCardExpandController = staticCompositionLocalOf<CardExpandController?> { null }
val LocalDeferHeavyContent = compositionLocalOf { false }

@UnstableApi
@Composable
fun FavoriteCardExpandOverlay(
    controller: CardExpandController,
    isPlayerExpanded: Boolean,
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit,
    onSearchClick: () -> Unit,
    onSettingsClick: () -> Unit,
) {
    val active = controller.activeExpand ?: return

    // Always start from 0f when a new card opens so the full expansion plays cleanly.
    val expandAnimatable = remember(active) { Animatable(0f) }
    val expandState = expandAnimatable.asState()
    var hasSettledOnce by remember(active) { mutableStateOf(value = false) }

    DisposableEffect(active) {
        onDispose {
            controller.currentExpandProgress = 0f
        }
    }

    LaunchedEffect(active, controller.targetExpandProgress) {
        if (controller.targetExpandProgress >= 1f) {
            expandAnimatable.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.92f,
                    stiffness = 280f,
                    visibilityThreshold = 0.002f,
                ),
            ) {
                controller.currentExpandProgress = value
                if ((!hasSettledOnce) && (value >= 0.92f)) {
                    hasSettledOnce = true
                }
            }
            controller.currentExpandProgress = 1f
            if (!hasSettledOnce) {
                hasSettledOnce = true
            }
        } else {
            expandAnimatable.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = 0.94f,
                    stiffness = 320f,
                    visibilityThreshold = 0.002f,
                ),
            ) {
                controller.currentExpandProgress = value
            }
            controller.currentExpandProgress = 0f
            controller.activeExpand = null
        }
    }

    BackHandler(enabled = controller.targetExpandProgress > 0f && !isPlayerExpanded) {
        controller.close()
    }

    val (colorPalette) = LocalAppearance.current
    val density = LocalDensity.current
    val landscape = isLandscape
    val statusBarHeightPx = WindowInsets.statusBars.getTop(density).toFloat()

    val destinationBgColor = when (active.target) {
        is FavoriteExpandTarget.FavoriteTracks -> colorPalette.mainBackground
        is FavoriteExpandTarget.Album,
        is FavoriteExpandTarget.Artist ->
            colorPalette.background4
    }

    val deferHeavyContent = !hasSettledOnce

    val overlayViewModelStoreOwner = remember(active) {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(overlayViewModelStoreOwner) {
        onDispose {
            overlayViewModelStoreOwner.viewModelStore.clear()
        }
    }

    var hostSize by remember(active) {
        mutableStateOf(
            controller.hostCoordinates?.takeIf { it.isAttached }?.size ?: IntSize.Zero,
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { hostSize = it },
    ) {
        if ((hostSize.width <= 0) || (hostSize.height <= 0)) return@Box
        val screenWPx = hostSize.width.toFloat()
        val screenHPx = hostSize.height.toFloat()
        val startBounds = active.boundsInHost
        val startCornerPx = with(density) { active.cornerRadius.toPx() }

        val playerPaddingPx = with(density) { LocalPlayerPadding.current.toPx() }
        val targetHeaderHeightPx = remember(screenHPx, playerPaddingPx, landscape, density) {
            val contentHeightPx = (screenHPx - playerPaddingPx).coerceAtLeast(1f)
            if (landscape) {
                (contentHeightPx * 0.50f).coerceIn(
                    with(density) { 200.dp.toPx() },
                    with(density) { 280.dp.toPx() },
                )
            } else {
                (contentHeightPx * 0.50f).coerceIn(
                    with(density) { 380.dp.toPx() },
                    with(density) { 500.dp.toPx() },
                )
            }
        }
        val isFavoriteTracks = active.target is FavoriteExpandTarget.FavoriteTracks

        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val p = expandState.value.coerceIn(0f, 1f)
                    if (p > 0f) {
                        drawRect(Color.Black.copy(alpha = 0.40f * p))
                    }
                },
        )
        Box(
            modifier = Modifier
                .offset {
                    val p = expandState.value.coerceIn(0f, 1f)
                    IntOffset(
                        x = lerp(startBounds.left, 0f, p).roundToInt(),
                        y = lerp(startBounds.top, 0f, p).roundToInt(),
                    )
                }
                .layout { measurable, _ ->
                    val p = expandState.value.coerceIn(0f, 1f)
                    val w = lerp(startBounds.width, screenWPx, p).roundToInt().coerceAtLeast(1)
                    val h = lerp(startBounds.height, screenHPx, p).roundToInt().coerceAtLeast(1)
                    val placeable = measurable.measure(Constraints.fixed(w, h))
                    layout(w, h) {
                        placeable.placeRelative(0, 0)
                    }
                }
                .graphicsLayer {
                    val p = expandState.value.coerceIn(0f, 1f)
                    val radiusPx = lerp(startCornerPx, 0f, (p / 0.88f).coerceIn(0f, 1f))
                        .coerceAtLeast(0f)
                    val elevationFactor = (p / 0.15f).coerceIn(0f, 1f) *
                            (1f - ((p - 0.72f) / 0.28f).coerceIn(0f, 1f))
                    shadowElevation = 22.dp.toPx() * elevationFactor
                    shape = RoundedCornerShape(radiusPx)
                    clip = radiusPx > 0.5f
                }
                .drawBehind {
                    val p = expandState.value.coerceIn(0f, 1f)
                    val bg = lerp(
                        active.cardColor,
                        destinationBgColor,
                        (p / 0.42f).coerceIn(0f, 1f),
                    )
                    drawRect(bg)
                },
        ) {
            Box(
                modifier = Modifier
                    .layout { measurable, _ ->
                        val w = screenWPx.roundToInt().coerceAtLeast(1)
                        val h = screenHPx.roundToInt().coerceAtLeast(1)
                        val placeable = measurable.measure(Constraints.fixed(w, h))
                        layout(w, h) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                    .graphicsLayer {
                        val p = expandState.value.coerceIn(0f, 1f)
                        alpha = if (isFavoriteTracks) {
                            ((p - 0.05f) / 0.33f).coerceIn(0f, 1f)
                        } else {
                            ((p - 0.12f) / 0.65f).coerceIn(0f, 1f)
                        }
                    },
            ) {
                CompositionLocalProvider(
                    LocalDeferHeavyContent provides deferHeavyContent,
                    LocalViewModelStoreOwner provides overlayViewModelStoreOwner,
                ) {
                    when (val target = active.target) {
                        is FavoriteExpandTarget.FavoriteTracks -> FavoriteTracksScreen(
                            onBackClick = { controller.close() },
                            onGoToAlbum = { browseId ->
                                controller.clearImmediate()
                                onGoToAlbum(browseId)
                            },
                            onGoToArtist = { browseId ->
                                controller.clearImmediate()
                                onGoToArtist(browseId)
                            },
                        )

                        is FavoriteExpandTarget.Album -> AlbumScreen(
                            browseId = target.id,
                            onGoToArtist = { browseId ->
                                controller.clearImmediate()
                                onGoToArtist(browseId)
                            },
                            onBack = { controller.close() },
                            onSearchClick = onSearchClick,
                            onSettingsClick = onSettingsClick,
                        )

                        is FavoriteExpandTarget.Artist -> ArtistScreen(
                            browseId = target.id,
                            onBack = { controller.close() },
                            onSearchClick = onSearchClick,
                            onSettingsClick = onSettingsClick,
                            onAlbumClick = { browseId ->
                                controller.clearImmediate()
                                onGoToAlbum(browseId)
                            },
                            onArtistClick = { browseId ->
                                controller.clearImmediate()
                                onGoToArtist(browseId)
                            },
                        )
                    }
                }
            }

            // Card surface / hero-header morph layer dissolving smoothly into the expanded screen
            if (isFavoriteTracks && !active.thumbnailUrl.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .layout { measurable, constraints ->
                            val p = expandState.value.coerceIn(0f, 1f)
                            val h = lerp(startBounds.height, targetHeaderHeightPx, p)
                                .roundToInt()
                                .coerceAtLeast(1)
                            val placeable = measurable.measure(
                                Constraints.fixed(constraints.maxWidth.coerceAtLeast(1), h)
                            )
                            layout(constraints.maxWidth, h) {
                                placeable.placeRelative(0, 0)
                            }
                        }
                        .graphicsLayer {
                            val p = expandState.value.coerceIn(0f, 1f)
                            alpha = (1f - ((p - 0.40f) / 0.32f)).coerceIn(0f, 1f)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = rememberThumbnailRequest(
                            url = active.thumbnailUrl,
                            cacheKey = active.thumbnailCacheKey,
                            crossfade = false,
                        ),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val p = expandState.value.coerceIn(0f, 1f)
                                alpha = (1f - (p / 0.28f)).coerceIn(0f, 1f)
                            }
                            .background(Color.Black.copy(alpha = 0.4f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CardOverlayLabels(
                            label = active.label,
                            title = active.title,
                            subtitle = active.subtitle,
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = expandState.value.coerceIn(0f, 1f)
                            alpha = if (isFavoriteTracks) {
                                (1f - ((p - 0.35f) / 0.33f)).coerceIn(0f, 1f)
                            } else {
                                (1f - (p / 0.45f)).coerceIn(0f, 1f)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (active.thumbnailUrl.isNullOrBlank()) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = active.title,
                            tint = colorPalette.accent.copy(alpha = 0.25f),
                            modifier = Modifier.fillMaxSize(0.6f),
                        )
                        CardOverlayLabels(
                            label = active.label,
                            title = active.title,
                            subtitle = active.subtitle,
                        )
                    }
                }
            }
        }

        // SharedThumbnail-style floating artwork morph for Album & Artist cards
        if (!active.thumbnailUrl.isNullOrBlank() && active.target !is FavoriteExpandTarget.FavoriteTracks) {
            val peekHeightPx = if (landscape) {
                (screenHPx * 0.45f).coerceIn(
                    with(density) { 160.dp.toPx() },
                    with(density) { 240.dp.toPx() },
                )
            } else {
                (screenHPx * 0.42f).coerceIn(
                    with(density) { 320.dp.toPx() },
                    with(density) { 480.dp.toPx() },
                )
            }
            val expandedThumbSizePx = ((screenWPx * 0.55f) - with(density) { 64.dp.toPx() })
                .coerceAtLeast(with(density) { 100.dp.toPx() })
            val expandedThumbXPx = (screenWPx - expandedThumbSizePx) / 2f
            val expandedThumbYPx = (statusBarHeightPx + ((peekHeightPx - statusBarHeightPx - expandedThumbSizePx) * 0.35f))
                .coerceAtLeast(statusBarHeightPx + with(density) { 12.dp.toPx() })
            val expandedThumbRadiusPx = with(density) { 16.dp.toPx() }

            Box(
                modifier = Modifier
                    .offset {
                        val p = expandState.value.coerceIn(0f, 1f)
                        IntOffset(
                            x = lerp(startBounds.left, expandedThumbXPx, p).roundToInt(),
                            y = lerp(startBounds.top, expandedThumbYPx, p).roundToInt(),
                        )
                    }
                    .layout { measurable, _ ->
                        val p = expandState.value.coerceIn(0f, 1f)
                        val w = lerp(startBounds.width, expandedThumbSizePx, p).roundToInt()
                            .coerceAtLeast(1)
                        val h = lerp(startBounds.height, expandedThumbSizePx, p).roundToInt()
                            .coerceAtLeast(1)
                        val placeable = measurable.measure(Constraints.fixed(w, h))
                        layout(w, h) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                    .graphicsLayer {
                        val p = expandState.value.coerceIn(0f, 1f)
                        alpha = if (p > 0.72f) {
                            (1f - ((p - 0.72f) / 0.22f)).coerceIn(0f, 1f)
                        } else {
                            1f
                        }
                        shape = RoundedCornerShape(lerp(startCornerPx, expandedThumbRadiusPx, p))
                        clip = true
                    },
                contentAlignment = Alignment.Center,
            ) {
                val morphCacheKey = active.thumbnailCacheKey ?: when (val target = active.target) {
                    is FavoriteExpandTarget.Album -> ThumbnailCache.albumKey(target.id)
                    is FavoriteExpandTarget.Artist -> ThumbnailCache.artistKey(target.id)
                    FavoriteExpandTarget.FavoriteTracks -> null
                }
                AsyncImage(
                    model = rememberThumbnailRequest(
                        url = active.thumbnailUrl,
                        cacheKey = morphCacheKey,
                        crossfade = false,
                    ),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = expandState.value.coerceIn(0f, 1f)
                            alpha = (1f - (p / 0.45f)).coerceIn(0f, 1f)
                        }
                        .background(Color.Black.copy(alpha = 0.4f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CardOverlayLabels(
                        label = active.label,
                        title = active.title,
                        subtitle = active.subtitle,
                    )
                }
            }
        }
    }
}

@Composable
private fun CardOverlayLabels(
    label: String?,
    title: String?,
    subtitle: String?,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(horizontal = 8.dp),
    ) {
        label?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Normal,
                color = Color.White.copy(alpha = 0.8f),
                textAlign = TextAlign.Center,
            )
        }
        title?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        subtitle?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Normal,
                color = Color.White.copy(alpha = 0.8f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}
