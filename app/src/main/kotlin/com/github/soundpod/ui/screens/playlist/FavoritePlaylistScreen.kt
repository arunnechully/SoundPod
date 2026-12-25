package com.github.soundpod.ui.screens.playlist

import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.github.core.ui.LocalAppearance
import com.github.core.ui.adaptiveGlassColor
import com.github.core.ui.adaptiveIconColor
import com.github.core.ui.glassDarkFraction
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.models.Playlist
import com.github.soundpod.models.Song
import com.github.soundpod.models.SongPlaylistMap
import com.github.soundpod.query
import com.github.soundpod.ui.components.ConfirmationDialog
import com.github.soundpod.ui.components.CustomDropdownMenu
import com.github.soundpod.ui.components.TextFieldDialog
import com.github.soundpod.ui.components.common.HeaderGlassButton
import com.github.soundpod.ui.components.common.NewScreenLayout
import com.github.soundpod.ui.components.common.parseDurationSeconds
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.asMediaItem
import kotlinx.coroutines.flow.filterNotNull
import kotlin.math.roundToInt

@ExperimentalFoundationApi
@ExperimentalAnimationApi
@Composable
fun FavoritePlaylistScreen(
    playlistId: Long,
    pop: () -> Unit,
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit,
    onSettingsClick: () -> Unit,
    onSearchClick: () -> Unit,
) {
    val (colorPalette) = LocalAppearance.current
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val thumbSizePx = remember(density) {
        with(density) { 56.dp.toPx() }.roundToInt().coerceAtLeast(1)
    }

    var playlist: Playlist? by remember(playlistId) { mutableStateOf(null) }
    var playlistSongs: List<Song> by remember(playlistId) { mutableStateOf(emptyList()) }
    var isRenaming by rememberSaveable { mutableStateOf(false) }
    var isDeleting by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(playlistId) {
        db.playlist(playlistId).filterNotNull().collect { playlist = it }
    }

    LaunchedEffect(playlistId) {
        db.playlistSongs(playlistId).collect { songs ->
            playlistSongs = songs
        }
    }

    val firstSongWithThumbnail = remember(playlistSongs) {
        playlistSongs.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }
    }
    val firstThumbnailUrl = firstSongWithThumbnail?.thumbnailUrl
    val firstThumbnailCacheKey = firstSongWithThumbnail?.id
        ?.takeIf { it.isNotBlank() }
        ?.let(ThumbnailCache::songKey)
    val mediaItems = remember(playlistSongs) { playlistSongs.map(Song::asMediaItem) }
    val totalDurationSeconds = remember(playlistSongs) {
        playlistSongs.sumOf { parseDurationSeconds(it.durationText) }
    }
    val headerTitle = playlist?.name.orEmpty()

    NewScreenLayout(
        title = {
            Text(
                text = headerTitle,
                color = colorPalette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        thumbnailUrl = firstThumbnailUrl,
        listState = listState,
        onBackClick = pop,
        actions = { topBarScrimAlpha ->
            val searchInteractionSource = remember { MutableInteractionSource() }
            val moreInteractionSource = remember { MutableInteractionSource() }
            var showDropDown by remember { mutableStateOf(false) }
            var hideMoreButtonForMorph by remember { mutableStateOf(false) }
            val hasThumbnail = !firstThumbnailUrl.isNullOrBlank()
            val darkGlassFraction = colorPalette.glassDarkFraction(
                hasThumbnail = hasThumbnail,
                scrimAlpha = topBarScrimAlpha,
            )
            val actionContainerColor = colorPalette.adaptiveGlassColor(darkGlassFraction)
            val actionContentColor = colorPalette.adaptiveIconColor(
                hasThumbnail = hasThumbnail,
                scrimAlpha = topBarScrimAlpha,
            )
            val actionButtonColors = IconButtonDefaults.filledIconButtonColors(
                containerColor = Color.Transparent,
                contentColor = actionContentColor,
            )

            ButtonGroup(
                overflowIndicator = {},
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(end = 4.dp),
            ) {
                customItem(
                    buttonGroupContent = {
                        val leadingShape = ButtonGroupDefaults.connectedLeadingButtonShape
                        val leadingPressedShape =
                            ButtonGroupDefaults.connectedLeadingButtonPressShape
                        HeaderGlassButton(
                            shape = leadingShape,
                            pressedShape = leadingPressedShape,
                            interactionSource = searchInteractionSource,
                            darkGlassFraction = darkGlassFraction,
                            modifier = Modifier
                                .size(40.dp)
                                .animateWidth(searchInteractionSource),
                        ) {
                            FilledIconButton(
                                onClick = onSearchClick,
                                shapes = IconButtonShapes(
                                    shape = leadingShape,
                                    pressedShape = leadingPressedShape,
                                ),
                                colors = actionButtonColors,
                                interactionSource = searchInteractionSource,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = stringResource(id = R.string.search),
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    },
                    menuContent = {},
                )

                customItem(
                    buttonGroupContent = {
                        val trailingShape = ButtonGroupDefaults.connectedTrailingButtonShape
                        val trailingPressedShape =
                            ButtonGroupDefaults.connectedTrailingButtonPressShape
                        Box(
                            contentAlignment = Alignment.TopEnd,
                            modifier = Modifier
                                .size(40.dp)
                                .animateWidth(moreInteractionSource),
                        ) {
                            HeaderGlassButton(
                                shape = trailingShape,
                                pressedShape = trailingPressedShape,
                                interactionSource = moreInteractionSource,
                                darkGlassFraction = darkGlassFraction,
                                modifier = Modifier
                                    .matchParentSize()
                                    .graphicsLayer {
                                        alpha = if (hideMoreButtonForMorph) 0f else 1f
                                    },
                            ) {
                                FilledIconButton(
                                    onClick = { showDropDown = true },
                                    shapes = IconButtonShapes(
                                        shape = trailingShape,
                                        pressedShape = trailingPressedShape,
                                    ),
                                    colors = actionButtonColors,
                                    interactionSource = moreInteractionSource,
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.MoreHoriz,
                                        contentDescription = stringResource(id = R.string.more_settings),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }

                            CustomDropdownMenu(
                                expanded = showDropDown,
                                onDismissRequest = { showDropDown = false },
                                expandFromAnchor = true,
                                anchorSize = DpSize(40.dp, 40.dp),
                                anchorShape = trailingShape,
                                anchorColor = actionContainerColor,
                                onAnchorCoveredChange = { hideMoreButtonForMorph = it },
                                darkGlassFraction = darkGlassFraction,
                                anchorIcon = {
                                    Icon(
                                        imageVector = Icons.Default.MoreHoriz,
                                        contentDescription = null,
                                        tint = actionContentColor,
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(R.string.rename_playlist),
                                            color = actionContentColor,
                                            style = typography.bodyLarge,
                                        )
                                    },
                                    onClick = {
                                        isRenaming = true
                                        showDropDown = false
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(R.string.delete_playlist),
                                            color = actionContentColor,
                                            style = typography.bodyLarge,
                                        )
                                    },
                                    onClick = {
                                        isDeleting = true
                                        showDropDown = false
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(id = R.string.settings),
                                            color = actionContentColor,
                                            style = typography.bodyLarge,
                                        )
                                    },
                                    onClick = {
                                        onSettingsClick()
                                        showDropDown = false
                                    },
                                )
                            }
                        }
                    },
                    menuContent = {},
                )
            }
        },
        content = { headerHeightDp ->
            FavoritePlaylistSongs(
                headerHeightDp = headerHeightDp,
                headerTitle = headerTitle,
                thumbnailUrl = firstThumbnailUrl,
                thumbnailCacheKey = firstThumbnailCacheKey,
                songs = playlistSongs,
                mediaItems = mediaItems,
                totalDurationSeconds = totalDurationSeconds,
                thumbSizePx = thumbSizePx,
                listState = listState,
                onRemoveSong = { songId ->
                    query {
                        db.delete(SongPlaylistMap(songId, playlistId, Int.MAX_VALUE))
                    }
                },
                onGoToAlbum = onGoToAlbum,
                onGoToArtist = onGoToArtist,
            )
        },
    )

    if (isRenaming) {
        TextFieldDialog(
            title = stringResource(id = R.string.rename_playlist),
            hintText = stringResource(id = R.string.playlist_name_hint),
            initialTextInput = playlist?.name ?: "",
            onDismiss = { isRenaming = false },
            onDone = { text ->
                query {
                    playlist?.copy(name = text)
                        ?.let { db.update(it) }
                }
            },
        )
    }

    if (isDeleting) {
        ConfirmationDialog(
            title = stringResource(id = R.string.delete_playlist_dialog),
            onDismiss = { isDeleting = false },
            onConfirm = {
                query {
                    playlist?.let { db.delete(it) }
                }
                pop()
            },
        )
    }
}
