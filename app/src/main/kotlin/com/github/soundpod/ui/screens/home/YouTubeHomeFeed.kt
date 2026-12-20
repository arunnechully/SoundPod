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
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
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

@Immutable
private data class HomeCardUi(
    val key: String,
    val card: HomeCard,
    val cacheKey: String?,
    val isArtist: Boolean,
    val width: Dp,
    val thumbRatio: Float,
    val contentType: String,
)

@Immutable
private data class HomeSectionUi(
    val key: String,
    val contentType: String,
    val title: String,
    val straplineUpper: String?,
    val straplineThumbnailUrl: String?,
    val actionLabel: String?,
    val actionBrowseId: String?,
    val actionPlaylistId: String?,
    val hasAction: Boolean,
    val showHeader: Boolean,
    val isSongGrid: Boolean,
    val isListenAgainStyle: Boolean,
    val cards: List<HomeCardUi>,
    val songCards: List<HomeCardUi>,
    val songItems: List<Innertube.SongItem>,
    val rows: Int,
)

private fun buildHomeSectionUiList(
    sections: List<HomeSection>,
    blacklistedSet: Set<String>,
    playAllLabel: String,
): List<HomeSectionUi> {
    if (sections.isEmpty()) return emptyList()
    return sections.mapIndexedNotNull { sectionIndex, section ->
        val visibleCards = section.items.filter { card ->
            (card.kind != HomeCardKind.SONG && card.kind != HomeCardKind.VIDEO) ||
                    card.videoId.orEmpty() !in blacklistedSet
        }
        if (visibleCards.isEmpty()) return@mapIndexedNotNull null

        val cardUis = visibleCards.mapIndexed { cardIndex, card ->
            val isArtist = card.kind == HomeCardKind.ARTIST
            val width = when {
                isArtist -> 132.dp
                card.isWidescreen -> 224.dp
                else -> 152.dp
            }
            val contentType = when {
                isArtist -> "card_artist"
                card.isWidescreen -> "card_wide"
                else -> "card"
            }
            val cacheKey = when (card.kind) {
                HomeCardKind.SONG, HomeCardKind.VIDEO -> card.videoId?.let(ThumbnailCache::songKey)
                HomeCardKind.ALBUM -> card.browseId?.let(ThumbnailCache::albumKey)
                HomeCardKind.ARTIST -> card.browseId?.let(ThumbnailCache::artistKey)
                HomeCardKind.PLAYLIST -> card.browseId?.let(ThumbnailCache::playlistKey)
            }
            HomeCardUi(
                key = "${card.id}_$cardIndex",
                card = card,
                cacheKey = cacheKey,
                isArtist = isArtist,
                width = width,
                thumbRatio = if (card.isWidescreen && !isArtist) 16f / 9f else 1f,
                contentType = contentType,
            )
        }

        val songCards = cardUis.filter { it.card.songItem != null }
        val songItems = songCards.mapNotNull { it.card.songItem }
        val isSongGrid = section.isSongGrid && songCards.isNotEmpty()
        val isListenAgainStyle = !isSongGrid && (
                section.numItemsPerColumn == 2 ||
                        (section.title.contains(
                            "Listen again",
                            ignoreCase = true
                        ) && visibleCards.size >= 6)
                )
        val contentType = when {
            isSongGrid -> "song_grid"
            isListenAgainStyle -> "compact_grid"
            else -> "carousel"
        }
        val actionLabel = section.actionText?.takeIf { it.isNotBlank() }
            ?: if (isSongGrid) playAllLabel else null
        val hasAction = actionLabel != null && (
                isSongGrid || section.actionPlaylistId != null || section.actionBrowseId != null
                )
        val rows = if (isSongGrid) {
            songCards.size.coerceAtMost(section.numItemsPerColumn ?: 4)
        } else {
            1
        }
        HomeSectionUi(
            key = "ytm_section_${sectionIndex}_${section.title}_${section.items.firstOrNull()?.id.orEmpty()}",
            contentType = contentType,
            title = section.title,
            straplineUpper = section.strapline?.takeIf { it.isNotBlank() }?.uppercase(),
            straplineThumbnailUrl = section.straplineThumbnailUrl?.takeIf { it.isNotBlank() },
            actionLabel = actionLabel,
            actionBrowseId = section.actionBrowseId,
            actionPlaylistId = section.actionPlaylistId,
            hasAction = hasAction,
            showHeader = section.title.isNotBlank() || !section.strapline.isNullOrBlank(),
            isSongGrid = isSongGrid,
            isListenAgainStyle = isListenAgainStyle,
            cards = cardUis,
            songCards = songCards,
            songItems = songItems,
            rows = rows,
        )
    }
}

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
    val density = LocalDensity.current
    val playAllLabel = stringResource(id = R.string.play_all)

    val sectionTextModifier = Modifier
        .padding(horizontal = 16.dp)
        .padding(bottom = 8.dp)

    val blacklistedSongIds by remember { db.blacklistedSongIds() }.collectAsState(initial = emptyList())
    val blacklistedSet = remember(blacklistedSongIds) { blacklistedSongIds.toSet() }

    val homePage = viewModel.homePage
    val error = viewModel.homeError

    val uiSections = remember(homePage?.sections, blacklistedSet, playAllLabel) {
        buildHomeSectionUiList(
            sections = homePage?.sections.orEmpty(),
            blacklistedSet = blacklistedSet,
            playAllLabel = playAllLabel,
        )
    }

    val firstSongGridKey = remember(uiSections) {
        uiSections.firstOrNull { it.isSongGrid }?.songItems?.firstOrNull()?.key
    }
    LaunchedEffect(firstSongGridKey, binder) {
        val firstSongs = uiSections.firstOrNull { it.isSongGrid }?.songItems?.take(12).orEmpty()
        if (firstSongs.isNotEmpty()) {
            binder?.preCacheManager?.preCache(firstSongs.map(Innertube.SongItem::asMediaItem))
        }
    }

    val onCardClick: (HomeCard) -> Unit =
        remember(binder, onArtistClick, onAlbumClick, onPlaylistClick) {
            { card: HomeCard ->
                when (card.kind) {
                    HomeCardKind.ARTIST -> {
                        card.browseId?.let(onArtistClick)
                    }

                    HomeCardKind.ALBUM -> {
                        card.browseId?.let(onAlbumClick)
                    }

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
            }
        }

    val onCardLongClick = remember(menuState, onAlbumClick, onArtistClick) {
        { card: HomeCard ->
            val songItem = card.songItem ?: return@remember
            menuState.display {
                NonQueuedMediaItemMenu(
                    onDismiss = menuState::hide,
                    mediaItem = songItem.asMediaItem,
                    onGoToAlbum = onAlbumClick,
                    onGoToArtist = onArtistClick,
                )
            }
        }
    }

    val onHeaderAction = remember(binder, onArtistClick, onAlbumClick, onPlaylistClick) {
        { sectionUi: HomeSectionUi ->
            val songs = sectionUi.songItems
            when {
                sectionUi.actionPlaylistId != null -> {
                    val plId = sectionUi.actionPlaylistId
                    onPlaylistClick(if (plId.startsWith("VL")) plId else "VL$plId")
                }

                sectionUi.actionBrowseId != null -> {
                    val bId = sectionUi.actionBrowseId
                    when {
                        bId.startsWith("UC") -> onArtistClick(bId)
                        bId.startsWith("MPRE") -> onAlbumClick(bId)
                        bId.startsWith("VL") || bId.startsWith("PL") || bId.startsWith("RD") ->
                            onPlaylistClick(bId)

                        sectionUi.isSongGrid && songs.isNotEmpty() -> {
                            binder?.stopRadio()
                            binder?.player?.forcePlayFromBeginning(
                                songs.map(Innertube.SongItem::asMediaItem)
                            )
                        }
                    }
                }

                sectionUi.isSongGrid && songs.isNotEmpty() -> {
                    binder?.stopRadio()
                    binder?.player?.forcePlayFromBeginning(
                        songs.map(Innertube.SongItem::asMediaItem)
                    )
                }
            }
        }
    }

    val straplineThumbSizePx = remember(density) { with(density) { 34.dp.roundToPx() } }
    val compactThumbSizePx = remember(density) { with(density) { 112.dp.roundToPx() } }
    val artistThumbSizePx = remember(density) { with(density) { 132.dp.roundToPx() } }
    val regularThumbSizePx = remember(density) { with(density) { 152.dp.roundToPx() } }
    val wideThumbSizePx = remember(density) { with(density) { 224.dp.roundToPx() } }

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
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val pullOffset = pullToRefreshState.distanceFraction * 80.dp.toPx()
                    val refreshingOffset = if (viewModel.isHomeRefreshing) 80.dp.toPx() else 0f
                    translationY = maxOf(pullOffset, refreshingOffset)
                }
        ) {
            val containerWidth = maxWidth
            val landscape = isLandscape
            val useTwoColumns = landscape && containerWidth * 0.475f >= 320.dp
            val regularColumnWidth = containerWidth * if (useTwoColumns) 0.475f else 0.9f
            val lastColumnWidth = containerWidth * if (useTwoColumns) 0.525f else 1f

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp + playerPadding),
            ) {
                when {
                    uiSections.isNotEmpty() -> {
                        items(
                            items = uiSections,
                            key = { it.key },
                            contentType = { it.contentType },
                        ) { sectionUi ->
                            YouTubeHomeSectionView(
                                sectionUi = sectionUi,
                                regularColumnWidth = regularColumnWidth,
                                lastColumnWidth = lastColumnWidth,
                                straplineThumbSizePx = straplineThumbSizePx,
                                compactThumbSizePx = compactThumbSizePx,
                                artistThumbSizePx = artistThumbSizePx,
                                regularThumbSizePx = regularThumbSizePx,
                                wideThumbSizePx = wideThumbSizePx,
                                onCardClick = onCardClick,
                                onCardLongClick = onCardLongClick,
                                onHeaderAction = onHeaderAction,
                            )
                        }

                        if (homePage?.continuation != null) {
                            item(key = "ytm_home_load_more", contentType = "load_more") {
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
                        item(key = "ytm_home_error", contentType = "error") {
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
                                    stringResource(id = R.string.network_error)
                                } else {
                                    stringResource(id = R.string.home_error)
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
                                        Text(text = stringResource(id = R.string.retry))
                                    }

                                    FilledTonalButton(onClick = onOfflinePlaylistClick) {
                                        Icon(
                                            imageVector = Icons.Outlined.DownloadForOffline,
                                            contentDescription = null,
                                        )
                                        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                                        Text(text = stringResource(id = R.string.offline))
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        item(key = "ytm_home_shimmer", contentType = "shimmer") {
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
    sectionUi: HomeSectionUi,
    regularColumnWidth: Dp,
    lastColumnWidth: Dp,
    straplineThumbSizePx: Int,
    compactThumbSizePx: Int,
    artistThumbSizePx: Int,
    regularThumbSizePx: Int,
    wideThumbSizePx: Int,
    onCardClick: (HomeCard) -> Unit,
    onCardLongClick: (HomeCard) -> Unit,
    onHeaderAction: (HomeSectionUi) -> Unit,
) {
    val (colorPalette) = LocalAppearance.current

    Column(modifier = Modifier.fillMaxWidth()) {
        if (sectionUi.showHeader) {
            Spacer(modifier = Modifier.height(22.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp),
            ) {
                if (sectionUi.straplineThumbnailUrl != null) {
                    AsyncImage(
                        model = rememberThumbnailRequest(
                            url = sectionUi.straplineThumbnailUrl,
                            sizePx = straplineThumbSizePx,
                        ),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .padding(end = 10.dp)
                            .size(34.dp)
                            .clip(CircleShape),
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    if (sectionUi.straplineUpper != null) {
                        Text(
                            text = sectionUi.straplineUpper,
                            style = MaterialTheme.typography.labelSmall.copy(
                                letterSpacing = 0.6.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = colorPalette.text.copy(alpha = 0.62f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (sectionUi.title.isNotBlank()) {
                        Text(
                            text = sectionUi.title,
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

                if (sectionUi.hasAction && sectionUi.actionLabel != null) {
                    HomeHeaderPillButton(
                        text = sectionUi.actionLabel,
                        textColor = colorPalette.text,
                        borderColor = colorPalette.text.copy(alpha = 0.28f),
                        onClick = { onHeaderAction(sectionUi) },
                    )
                }
            }
        } else {
            Spacer(modifier = Modifier.height(14.dp))
        }

        when {
            sectionUi.isSongGrid -> {
                val gridState = rememberLazyGridState()
                val snapBehavior = rememberSnapFlingBehavior(
                    lazyGridState = gridState,
                    snapPosition = SnapPosition.Start,
                )
                val rows = sectionUi.rows
                val songCards = sectionUi.songCards
                val lastColumnIndex = (songCards.size - 1) / rows
                val songThumbnailSizeDp = Dimensions.thumbnails.song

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
                        key = { _, cardUi -> cardUi.key },
                        contentType = { _, _ -> "song" },
                    ) { index, cardUi ->
                        val isLastColumn = index / rows == lastColumnIndex
                        val songItem = cardUi.card.songItem ?: return@itemsIndexed
                        SongItem(
                            modifier = Modifier
                                .width(if (isLastColumn) lastColumnWidth else regularColumnWidth),
                            song = songItem,
                            onClick = { onCardClick(cardUi.card) },
                            onLongClick = { onCardLongClick(cardUi.card) },
                        )
                    }
                }
            }

            sectionUi.isListenAgainStyle -> {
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
                        items = sectionUi.cards,
                        key = { _, cardUi -> cardUi.key },
                        contentType = { _, _ -> "compact_card" },
                    ) { _, cardUi ->
                        YouTubeHomeCardView(
                            cardUi = cardUi,
                            width = compactWidth,
                            thumbSizePx = compactThumbSizePx,
                            compact = true,
                            onClick = onCardClick,
                            onLongClick = onCardLongClick,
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
                        items = sectionUi.cards,
                        key = { it.key },
                        contentType = { it.contentType },
                    ) { cardUi ->
                        val thumbSizePx = when {
                            cardUi.isArtist -> artistThumbSizePx
                            cardUi.card.isWidescreen -> wideThumbSizePx
                            else -> regularThumbSizePx
                        }
                        YouTubeHomeCardView(
                            cardUi = cardUi,
                            width = cardUi.width,
                            thumbSizePx = thumbSizePx,
                            compact = false,
                            onClick = onCardClick,
                            onLongClick = onCardLongClick,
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
    cardUi: HomeCardUi,
    width: Dp,
    thumbSizePx: Int,
    compact: Boolean,
    onClick: (HomeCard) -> Unit,
    onLongClick: (HomeCard) -> Unit,
) {
    val (colorPalette) = LocalAppearance.current
    val card = cardUi.card
    val isArtist = cardUi.isArtist
    val imageShape = if (isArtist) CircleShape else RoundedCornerShape(8.dp)

    Column(
        horizontalAlignment = if (isArtist) Alignment.CenterHorizontally else Alignment.Start,
        modifier = Modifier
            .width(width)
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(
                onClick = { onClick(card) },
                onLongClick = if (card.songItem != null) {
                    { onLongClick(card) }
                } else null,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(cardUi.thumbRatio)
                .clip(imageShape)
                .background(colorPalette.text.copy(alpha = 0.08f)),
        ) {
            AsyncImage(
                model = rememberThumbnailRequest(
                    url = card.thumbnailUrl,
                    cacheKey = cardUi.cacheKey,
                    sizePx = thumbSizePx,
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
            maxLines = 2,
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
