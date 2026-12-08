package com.github.soundpod.ui.screens.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Timeline
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.ui.components.CircleDragHandle
import com.github.soundpod.ui.components.MusicBars
import com.github.soundpod.ui.components.Overlay
import com.github.soundpod.ui.components.PlaylistHeader
import com.github.soundpod.ui.components.QueuedMediaItemMenu
import com.github.soundpod.ui.items.MediaSongItem
import com.github.soundpod.ui.styling.onOverlay
import com.github.soundpod.viewmodels.PlaylistViewModel
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private data class QueueDisplayItem(
    val playerIndex: Int,
    val window: Timeline.Window
)

@OptIn(ExperimentalAnimationApi::class)
@Composable
fun PlaylistOverlay(
    viewModel: PlaylistViewModel,
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val menuState = LocalMenuState.current
    val binder = LocalPlayerServiceBinder.current
    val (colorPalette) = LocalAppearance.current

    val displayedWindows = remember(state.windows, state.currentIndex) {
        if (state.windows.isEmpty()) {
            emptyList()
        } else {
            val start = state.currentIndex.coerceIn(0, state.windows.lastIndex)
            state.windows.drop(start).mapIndexed { offset, window ->
                QueueDisplayItem(
                    playerIndex = start + offset,
                    window = window
                )
            }
        }
    }

    val lazyListState = rememberLazyListState()

    var isEditMode by remember { mutableStateOf(false) }
    var selectedUids by remember { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(state.currentIndex, displayedWindows.firstOrNull()?.window?.uid) {
        if (displayedWindows.isNotEmpty() && !isEditMode) {
            lazyListState.scrollToItem(0)
        }
    }

    LaunchedEffect(displayedWindows) {
        val validUids = displayedWindows.mapTo(HashSet()) { it.window.uid.toString() }
        selectedUids = selectedUids.intersect(validUids)
        if (isEditMode && displayedWindows.isEmpty()) {
            isEditMode = false
        }
    }

    val reorderableState = rememberReorderableLazyListState(lazyListState) { from, to ->
        if (from.index > 0 && to.index > 0) {
            val fromPlayerIndex = displayedWindows.getOrNull(from.index)?.playerIndex
            val toPlayerIndex = displayedWindows.getOrNull(to.index)?.playerIndex
            if (fromPlayerIndex != null && toPlayerIndex != null) {
                viewModel.moveItem(fromPlayerIndex, toPlayerIndex)
            }
        }
    }

    val isAllSelected = remember(selectedUids, displayedWindows) {
        displayedWindows.isNotEmpty() && selectedUids.size == displayedWindows.size
    }

    BackHandler(enabled = isEditMode) {
        isEditMode = false
        selectedUids = emptySet()
    }

    Overlay(
        modifier = modifier,
        lazyListState = lazyListState,
        headerContent = {
            PlaylistHeader(
                isEditMode = isEditMode,
                isAllSelected = isAllSelected,
                onSelectAllToggle = {
                    selectedUids = if (isAllSelected) {
                        emptySet()
                    } else {
                        displayedWindows.map { it.window.uid.toString() }.toSet()
                    }
                },
                onClearQueue = {
                    binder?.stopRadio()
                    viewModel.clearQueue()

                    isEditMode = false
                    selectedUids = emptySet()
                }
            )
        }
    ) {
        LazyColumn(
            state = lazyListState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.Top,
            contentPadding = PaddingValues(end = 8.dp)
        ) {
            itemsIndexed(
                items = displayedWindows,
                key = { _, item -> item.window.uid.toString() }
            ) { _, item ->
                val window = item.window
                val playerIndex = item.playerIndex
                val isSelectedInPlayer = state.currentIndex == playerIndex
                val isChecked = selectedUids.contains(window.uid.toString())

                ReorderableItem(
                    state = reorderableState,
                    key = window.uid.toString(),
                    enabled = !isSelectedInPlayer
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AnimatedVisibility(
                            visible = isEditMode,
                            enter = fadeIn() + expandHorizontally(expandFrom = Alignment.Start),
                            exit = fadeOut() + shrinkHorizontally(shrinkTowards = Alignment.Start)
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(start = 16.dp, end = 4.dp)
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(if (isChecked) MaterialTheme.colorScheme.primary else Color.Transparent)
                                    .border(
                                        width = 1.5.dp,
                                        color = if (isChecked) MaterialTheme.colorScheme.primary else colorPalette.text.copy(alpha = 0.5f),
                                        shape = CircleShape
                                    )
                                    .clickable {
                                        selectedUids = if (isChecked) {
                                            selectedUids - window.uid.toString()
                                        } else {
                                            selectedUids + window.uid.toString()
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                CustomAnimatedVisibility(
                                    visible = isChecked,
                                    enter = scaleIn() + fadeIn(),
                                    exit = scaleOut() + fadeOut()
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            MediaSongItem(
                                song = window.mediaItem,
                                onClick = {
                                    if (isEditMode) {
                                        selectedUids = if (isChecked) {
                                            selectedUids - window.uid.toString()
                                        } else {
                                            selectedUids + window.uid.toString()
                                        }
                                    } else {
                                        viewModel.handleItemClick(playerIndex)
                                    }
                                },
                                onLongClick = {
                                    if (!isEditMode) {
                                        isEditMode = true
                                        selectedUids = setOf(window.uid.toString())
                                    }
                                },
                                onThumbnailContent = {
                                    CustomAnimatedVisibility(
                                        visible = isSelectedInPlayer,
                                        enter = fadeIn(tween(320)),
                                        exit = fadeOut(tween(200)),
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(
                                                    color = Color.Black.copy(alpha = 0.25F),
                                                    shape = MaterialTheme.shapes.medium
                                                )
                                        ) {
                                            if (state.isPlaying) {
                                                MusicBars(
                                                    color = MaterialTheme.colorScheme.onOverlay,
                                                    modifier = Modifier.height(24.dp)
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Filled.PlayArrow,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(24.dp),
                                                    tint = MaterialTheme.colorScheme.onOverlay
                                                )
                                            }
                                        }
                                    }
                                },
                                trailingContent = {
                                    if (isEditMode) {
                                        if (!isSelectedInPlayer) {
                                            Box(
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .draggableHandle(),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CircleDragHandle()
                                            }
                                        }
                                    } else {
                                        IconButton(
                                            onClick = {
                                                menuState.display {
                                                    QueuedMediaItemMenu(
                                                        mediaItem = window.mediaItem,
                                                        indexInQueue = if (isSelectedInPlayer) null else playerIndex,
                                                        onDismiss = menuState::hide,
                                                        onGoToAlbum = onGoToAlbum,
                                                        onGoToArtist = onGoToArtist
                                                    )
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.MoreVert,
                                                contentDescription = "Menu",
                                                tint = colorPalette.text
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CustomAnimatedVisibility(
    visible: Boolean,
    enter: EnterTransition = fadeIn(),
    exit: ExitTransition = fadeOut(),
    content: @Composable AnimatedVisibilityScope.() -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = enter,
        exit = exit,
        content = content
    )
}