package com.github.soundpod.ui.screens.home

import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.github.core.ui.LocalAppearance
import com.github.innertube.Innertube
import com.github.innertube.models.NavigationEndpoint
import com.github.innertube.requests.HomeCard
import com.github.innertube.requests.HomeCardKind
import com.github.innertube.requests.HomeSection
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.ui.animations.LoadingAnimation
import com.github.soundpod.ui.components.NonQueuedMediaItemMenu
import com.github.soundpod.ui.components.ShimmerHost
import com.github.soundpod.ui.components.TextPlaceholder
import com.github.soundpod.ui.items.ItemPlaceholder
import com.github.soundpod.ui.items.ListItemPlaceholder
import com.github.soundpod.ui.items.SongItem
import com.github.soundpod.ui.screens.player.bounceClick
import com.github.soundpod.ui.styling.Dimensions
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.forcePlay
import com.github.soundpod.utils.forcePlayFromBeginning
import com.github.soundpod.utils.isLandscape
import com.github.soundpod.utils.rememberThumbnailRequest
import com.github.soundpod.viewmodels.home.QuickPicksViewModel
import java.io.IOException

@ExperimentalFoundationApi
@ExperimentalAnimationApi
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun YouTubeHomeFeed(
    viewModel: QuickPicksViewModel,
    onAlbumClick: (String) -> Unit,
    onArtistClick: (String) -> Unit,
    onPlaylistClick: (String) -> Unit,
    onOfflinePlaylistClick: () -> Unit,
) {
    val binder = LocalPlayerServiceBinder.current
    val menuState = LocalMenuState.current
    val playerPadding = LocalPlayerPadding.current
    val (colorPalette) = LocalAppearance.current
    val pullToRefreshState = rememberPullToRefreshState()

    val sectionTextModifier = Modifier
        .padding(horizontal = 16.dp)
        .padding(bottom = 8.dp)

    val blacklistedSongIds by remember { db.blacklistedSongIds() }.collectAsState(initial = emptyList())
    val blacklistedSet = remember(blacklistedSongIds) { blacklistedSongIds.toSet() }

    val homePage = viewModel.homePage
    val error = viewModel.homeError

    LaunchedEffect(homePage?.sections) {
        val firstSongs = homePage?.sections
            ?.firstOrNull { it.isSongGrid }
            ?.items
            ?.mapNotNull { it.songItem }
            ?.take(12)
            .orEmpty()
        if (firstSongs.isNotEmpty()) {
            binder?.preCacheManager?.preCache(firstSongs.map(Innertube.SongItem::asMediaItem))
        }
    }

    PullToRefreshBox(
        isRefreshing = viewModel.isHomeRefreshing,
        onRefresh = { viewModel.refreshYouTubeHome() },
        state = pullToRefreshState,
        modifier = Modifier.fillMaxSize(),
        indicator = {
            if (viewModel.isHomeRefreshing || pullToRefreshState.distanceFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(80.dp)
                        .graphicsLayer {
                            val scale = pullToRefreshState.distanceFraction.coerceIn(0.5f, 1f)
                            scaleX = scale
                            scaleY = scale
                            alpha = pullToRefreshState.distanceFraction.coerceIn(0f, 1f)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    LoadingAnimation(modifier = Modifier.size(50.dp))
                }
            }
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val pullOffset = pullToRefreshState.distanceFraction * 80.dp.toPx()
                    val refreshingOffset = if (viewModel.isHomeRefreshing) 80.dp.toPx() else 0f
                    translationY = maxOf(pullOffset, refreshingOffset)
                }
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp + playerPadding),
            ) {
            when {
                homePage != null && homePage.sections.isNotEmpty() -> {
                    homePage.sections.forEachIndexed { sectionIndex, section ->
                        item(key = "ytm_section_${sectionIndex}_${section.title}_${section.items.firstOrNull()?.id.orEmpty()}") {
                            YouTubeHomeSectionView(
                                section = section,
                                blacklistedSet = blacklistedSet,
                                onCardClick = { card ->
                                    when (card.kind) {
                                        HomeCardKind.ARTIST -> card.browseId?.let(onArtistClick)
                                        HomeCardKind.ALBUM -> card.browseId?.let(onAlbumClick)
                                        HomeCardKind.PLAYLIST -> {
                                            val target = card.browseId
                                                ?: card.playlistId?.let { if (it.startsWith("VL")) it else "VL$it" }
                                            target?.let(onPlaylistClick)
                                        }

                                        HomeCardKind.SONG, HomeCardKind.VIDEO -> {
                                            val songItem = card.songItem
                                            val videoId = card.videoId ?: songItem?.key
                                            if (songItem != null && !videoId.isNullOrBlank()) {
                                                val mediaItem = songItem.asMediaItem
                                                binder?.stopRadio()
                                                binder?.player?.forcePlay(mediaItem)
                                                binder?.setupRadio(
                                                    NavigationEndpoint.Endpoint.Watch(
                                                        videoId = videoId,
                                                        playlistId = card.playlistId,
                                                        params = card.watchParams,
                                                    ),
                                                    card.title,
                                                    songItem.authors?.firstOrNull()?.name,
                                                )
                                            }
                                        }
                                    }
                                },
                                onCardLongClick = { card ->
                                    val songItem = card.songItem ?: return@YouTubeHomeSectionView
                                    menuState.display {
                                        NonQueuedMediaItemMenu(
                                            onDismiss = menuState::hide,
                                            mediaItem = songItem.asMediaItem,
                                            onGoToAlbum = onAlbumClick,
                                            onGoToArtist = onArtistClick,
                                        )
                                    }
                                },
                                onHeaderAction = {
                                    val songs = section.items.mapNotNull { it.songItem }
                                        .filter { it.key.isNotEmpty() && it.key !in blacklistedSet }
                                    when {
                                        section.actionPlaylistId != null -> {
                                            val plId = section.actionPlaylistId!!
                                            onPlaylistClick(if (plId.startsWith("VL")) plId else "VL$plId")
                                        }

                                        section.actionBrowseId != null -> {
                                            val bId = section.actionBrowseId!!
                                            when {
                                                bId.startsWith("UC") -> onArtistClick(bId)
                                                bId.startsWith("MPRE") -> onAlbumClick(bId)
                                                bId.startsWith("VL") || bId.startsWith("PL") || bId.startsWith(
                                                    "RD"
                                                ) -> onPlaylistClick(bId)

                                                section.isSongGrid && songs.isNotEmpty() -> {
                                                    binder?.stopRadio()
                                                    binder?.player?.forcePlayFromBeginning(
                                                        songs.map(
                                                            Innertube.SongItem::asMediaItem
                                                        )
                                                    )
                                                }
                                            }
                                        }

                                        section.isSongGrid && songs.isNotEmpty() -> {
                                            binder?.stopRadio()
                                            binder?.player?.forcePlayFromBeginning(
                                                songs.map(
                                                    Innertube.SongItem::asMediaItem
                                                )
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    }

                    if (homePage.continuation != null) {
                        item(key = "ytm_home_load_more") {
                            LaunchedEffect(homePage.continuation) {
                                viewModel.loadMoreYouTubeHome()
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (viewModel.isHomeLoadingMore) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(26.dp),
                                        strokeWidth = 2.5.dp,
                                        color = colorPalette.accent,
                                    )
                                }
                            }
                        }
                    }
                }

                error != null -> {
                    item(key = "ytm_home_error") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 64.dp, bottom = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            AsyncImage(
                                model = "file:///android_asset/img/A4.webp",
                                contentDescription = null,
                                modifier = Modifier.size(240.dp),
                            )

                            val errorMessage = if (error is IOException) {
                                androidx.compose.ui.res.stringResource(id = R.string.network_error)
                            } else {
                                androidx.compose.ui.res.stringResource(id = R.string.home_error)
                            }

                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 32.dp),
                            )

                            Spacer(modifier = Modifier.height(24.dp))

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(onClick = { viewModel.loadYouTubeHome(forceRefresh = true) }) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = null
                                    )
                                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                                    Text(text = androidx.compose.ui.res.stringResource(id = R.string.retry))
                                }

                                FilledTonalButton(onClick = onOfflinePlaylistClick) {
                                    Icon(
                                        imageVector = Icons.Outlined.DownloadForOffline,
                                        contentDescription = null,
                                    )
                                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                                    Text(text = androidx.compose.ui.res.stringResource(id = R.string.offline))
                                }
                            }
                        }
                    }
                }

                else -> {
                    item(key = "ytm_home_shimmer") {
                        val itemSize = 152.dp
                        ShimmerHost {
                            TextPlaceholder(modifier = sectionTextModifier)
                            repeat(4) { ListItemPlaceholder() }
                            Spacer(modifier = Modifier.height(Dimensions.spacer))
                            TextPlaceholder(modifier = sectionTextModifier)
                            Row(modifier = Modifier.padding(start = 16.dp)) {
                                repeat(3) { ItemPlaceholder(modifier = Modifier.widthIn(max = itemSize)) }
                            }
                            Spacer(modifier = Modifier.height(Dimensions.spacer))
                            TextPlaceholder(modifier = sectionTextModifier)
                            Row(modifier = Modifier.padding(start = 16.dp)) {
                                repeat(3) {
                                    ItemPlaceholder(
                                        modifier = Modifier.widthIn(max = 132.dp),
                                        shape = CircleShape,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

@ExperimentalFoundationApi
@ExperimentalAnimationApi
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun YouTubeHomeSectionView(
    section: HomeSection,
    blacklistedSet: Set<String>,
    onCardClick: (HomeCard) -> Unit,
    onCardLongClick: (HomeCard) -> Unit,
    onHeaderAction: () -> Unit,
) {
    val (colorPalette) = LocalAppearance.current
    val visibleCards = remember(section.items, blacklistedSet) {
        section.items.filter { card ->
            (card.kind != HomeCardKind.SONG && card.kind != HomeCardKind.VIDEO) ||
                    card.videoId.orEmpty() !in blacklistedSet
        }
    }
    if (visibleCards.isEmpty()) return

    val songCards = remember(visibleCards) {
        visibleCards.filter { it.songItem != null }
    }

    val isListenAgainStyle = section.numItemsPerColumn == 2 ||
            (section.title.contains(
                "Listen again",
                ignoreCase = true
            ) && !section.isSongGrid && visibleCards.size >= 6)

    val actionLabel = section.actionText?.takeIf { it.isNotBlank() }
        ?: if (section.isSongGrid && songCards.isNotEmpty()) {
            androidx.compose.ui.res.stringResource(id = R.string.play_all)
        } else null

    val showHeader = section.title.isNotBlank() || !section.strapline.isNullOrBlank()

    Column(modifier = Modifier.fillMaxWidth()) {
        if (showHeader) {
            Spacer(modifier = Modifier.height(22.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp),
            ) {
                if (!section.straplineThumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = section.straplineThumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .padding(end = 10.dp)
                            .size(34.dp)
                            .clip(CircleShape),
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    if (!section.strapline.isNullOrBlank()) {
                        Text(
                            text = section.strapline!!.uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                letterSpacing = 0.6.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = colorPalette.text.copy(alpha = 0.62f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (section.title.isNotBlank()) {
                        Text(
                            text = section.title,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp,
                            ),
                            color = colorPalette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (actionLabel != null && (section.isSongGrid || section.actionPlaylistId != null || section.actionBrowseId != null)) {
                    HomeHeaderPillButton(
                        text = actionLabel,
                        textColor = colorPalette.text,
                        borderColor = colorPalette.text.copy(alpha = 0.28f),
                        onClick = onHeaderAction,
                    )
                }
            }
        } else {
            Spacer(modifier = Modifier.height(14.dp))
        }

        when {
            section.isSongGrid && songCards.isNotEmpty() -> {
                val gridState = rememberLazyGridState()
                val snapBehavior = rememberSnapFlingBehavior(
                    lazyGridState = gridState,
                    snapPosition = SnapPosition.Start,
                )
                val rows = songCards.size.coerceAtMost(section.numItemsPerColumn ?: 4)
                val lastColumnIndex = (songCards.size - 1) / rows
                val songThumbnailSizeDp = Dimensions.thumbnails.song

                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val containerWidth = maxWidth
                    val useTwoColumns = isLandscape && containerWidth * 0.475f >= 320.dp
                    val regularColumnWidth = containerWidth * if (useTwoColumns) 0.475f else 0.9f
                    val lastColumnWidth = containerWidth * if (useTwoColumns) 0.525f else 1f

                    LazyHorizontalGrid(
                        state = gridState,
                        flingBehavior = snapBehavior,
                        rows = GridCells.Fixed(count = rows),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((songThumbnailSizeDp + Dimensions.itemsVerticalPadding * 2) * rows),
                    ) {
                        itemsIndexed(
                            items = songCards,
                            key = { idx, card -> "${card.id}_$idx" },
                        ) { index, card ->
                            val isLastColumn = index / rows == lastColumnIndex
                            val songItem = card.songItem!!
                            SongItem(
                                modifier = Modifier
                                    .animateItem()
                                    .width(if (isLastColumn) lastColumnWidth else regularColumnWidth),
                                song = songItem,
                                onClick = { onCardClick(card) },
                                onLongClick = { onCardLongClick(card) },
                            )
                        }
                    }
                }
            }

            isListenAgainStyle -> {
                val gridState = rememberLazyGridState()
                val compactWidth = 112.dp
                val rowHeight = compactWidth + 44.dp
                LazyHorizontalGrid(
                    state = gridState,
                    rows = GridCells.Fixed(count = 2),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rowHeight * 2 + 12.dp),
                ) {
                    itemsIndexed(
                        items = visibleCards,
                        key = { idx, card -> "${card.id}_$idx" },
                    ) { _, card ->
                        YouTubeHomeCardView(
                            card = card,
                            width = compactWidth,
                            compact = true,
                            onClick = { onCardClick(card) },
                            onLongClick = { onCardLongClick(card) },
                        )
                    }
                }
            }

            else -> {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = visibleCards,
                        key = { it.id },
                    ) { card ->
                        val cardWidth = when {
                            card.kind == HomeCardKind.ARTIST -> 132.dp
                            card.isWidescreen -> 224.dp
                            else -> 152.dp
                        }
                        YouTubeHomeCardView(
                            card = card,
                            width = cardWidth,
                            compact = false,
                            onClick = { onCardClick(card) },
                            onLongClick = { onCardLongClick(card) },
                        )
                    }
                }
            }
        }
    }
}

@ExperimentalFoundationApi
@Composable
private fun YouTubeHomeCardView(
    card: HomeCard,
    width: Dp,
    compact: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val (colorPalette) = LocalAppearance.current
    val isArtist = card.kind == HomeCardKind.ARTIST
    val imageShape = if (isArtist) CircleShape else RoundedCornerShape(8.dp)
    val thumbRatio = if (card.isWidescreen && !isArtist) 16f / 9f else 1f

    Column(
        horizontalAlignment = if (isArtist) Alignment.CenterHorizontally else Alignment.Start,
        modifier = Modifier
            .width(width)
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = if (card.songItem != null) onLongClick else null,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(thumbRatio)
                .clip(imageShape)
                .background(colorPalette.text.copy(alpha = 0.08f)),
        ) {
            AsyncImage(
                model = rememberThumbnailRequest(
                    url = card.thumbnailUrl,
                    cacheKey = when (card.kind) {
                        HomeCardKind.SONG, HomeCardKind.VIDEO -> card.videoId?.let(ThumbnailCache::songKey)
                        HomeCardKind.ALBUM -> card.browseId?.let(ThumbnailCache::albumKey)
                        HomeCardKind.ARTIST -> card.browseId?.let(ThumbnailCache::artistKey)
                        HomeCardKind.PLAYLIST -> card.browseId?.let(ThumbnailCache::playlistKey)
                    },
                ),
                contentDescription = card.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Spacer(modifier = Modifier.height(if (compact) 6.dp else 8.dp))

        Text(
            text = card.title,
            style = if (compact) {
                MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium)
            } else {
                MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
            },
            color = colorPalette.text,
            maxLines = if (compact) 2 else 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (isArtist) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.fillMaxWidth(),
        )

        if (!compact && !card.subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = card.subtitle!!,
                style = MaterialTheme.typography.bodySmall,
                color = colorPalette.text.copy(alpha = 0.65f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (isArtist) TextAlign.Center else TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun HomeHeaderPillButton(
    text: String,
    textColor: Color,
    borderColor: Color,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .bounceClick(
                pressedScale = 0.94f,
                rippleColor = textColor,
                onClick = onClick,
            )
            .height(28.dp)
            .border(
                width = 1.dp,
                color = borderColor,
                shape = CircleShape,
            )
            .padding(horizontal = 12.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            color = textColor,
        )
    }
}
