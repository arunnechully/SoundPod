package com.github.soundpod.ui.screens.offline

import androidx.annotation.OptIn
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.enums.BuiltInPlaylist
import com.github.soundpod.enums.SongSortBy
import com.github.soundpod.enums.SortOrder
import com.github.soundpod.models.Song
import com.github.soundpod.ui.components.SongListContent
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.forcePlayAtIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.util.Collections

@ExperimentalAnimationApi
@OptIn(UnstableApi::class)
@Composable
fun OfflineSongs(
    builtInPlaylist: BuiltInPlaylist,
    isEditMode: Boolean,
    onEditModeChange: (Boolean) -> Unit,
    selectedUids: Set<String>,
    onSelectedUidsChange: (Set<String>) -> Unit,
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit,
    sortBy: SongSortBy,
    onSortByChange: (SongSortBy) -> Unit,
    sortOrder: SortOrder,
    onSongsChange: (List<Song>) -> Unit
) {
    val binder = LocalPlayerServiceBinder.current

    var songs: List<Song> by remember { mutableStateOf(emptyList()) }
    val activeDownloads by (binder?.activeDownloads?.collectAsState() ?: remember { mutableStateOf(emptyMap()) })

    val lazyListState = rememberLazyListState()

    val reorderableState = rememberReorderableLazyListState(lazyListState) { from, to ->
        if (from.index == 0 || to.index == 0) return@rememberReorderableLazyListState
        val mutableSongs = songs.toMutableList()
        Collections.swap(mutableSongs, from.index - 1, to.index - 1)
        songs = mutableSongs
    }

    LaunchedEffect(builtInPlaylist, sortBy, sortOrder, binder) {
        when (builtInPlaylist) {
            BuiltInPlaylist.Favorites -> {
                db.favorites()
                    .map { favSongs ->
                        when (sortBy) {
                            SongSortBy.Title -> if (sortOrder == SortOrder.Ascending) favSongs.sortedBy { it.title } else favSongs.sortedByDescending { it.title }
                            SongSortBy.PlayTime -> if (sortOrder == SortOrder.Ascending) favSongs.sortedBy { it.totalPlayTimeMs } else favSongs.sortedByDescending { it.totalPlayTimeMs }
                            SongSortBy.DateAdded -> if (sortOrder == SortOrder.Ascending) favSongs.sortedBy { it.likedAt } else favSongs.sortedByDescending { it.likedAt }
                            SongSortBy.Artist -> if (sortOrder == SortOrder.Ascending) favSongs.sortedBy { it.artistsText.toString() } else favSongs.sortedByDescending { it.artistsText.toString() }
                        }
                    }
                    .flowOn(Dispatchers.IO)
            }

            BuiltInPlaylist.Offline -> {
                combine(
                    db.downloadedSongs(),
                    binder?.downloadChanges?.onStart { emit(Unit) } ?: flowOf(Unit)
                ) { downloadedSongs, _ ->
                    val downloadManager = binder?.downloadManager
                    downloadedSongs
                        .filter { item ->
                            downloadManager?.isDownloaded(item.song.id) == true
                        }
                        .map { it.song }
                        .let { songs ->
                            when (sortBy) {
                                SongSortBy.Title -> if (sortOrder == SortOrder.Ascending) songs.sortedBy { it.title } else songs.sortedByDescending { it.title }
                                SongSortBy.PlayTime -> if (sortOrder == SortOrder.Ascending) songs.sortedBy { it.totalPlayTimeMs } else songs.sortedByDescending { it.totalPlayTimeMs }
                                SongSortBy.DateAdded -> if (sortOrder == SortOrder.Ascending) songs else songs.reversed()
                                SongSortBy.Artist -> if (sortOrder == SortOrder.Ascending) songs.sortedBy { it.artistsText.toString() } else songs.sortedByDescending { it.artistsText.toString() }
                            }
                        }
                }
                    .flowOn(Dispatchers.IO)
            }
        }.collect {
            songs = it
            onSongsChange(it)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (builtInPlaylist == BuiltInPlaylist.Offline && activeDownloads.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                activeDownloads.values.forEach { item ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = if (item.progress >= 0f) {
                                "${(item.progress * 100).toInt()}%"
                            } else {
                                stringResource(id = R.string.downloading)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    if (item.progress >= 0f) {
                        LinearProgressIndicator(
                            progress = { item.progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }

        SongListContent(
            songs = songs,
            sortBy = sortBy,
            onSortByChange = onSortByChange,
            sortByEntries = SongSortBy.entries.toList(),
            onSongClick = { index ->
                binder?.stopRadio()
                binder?.player?.forcePlayAtIndex(
                    songs.map(Song::asMediaItem),
                    index
                )
            },
            onSongLongClick = { /* Handled by SongListContent internal logic for selection */ },
            onPlayAll = {
                binder?.stopRadio()
                binder?.player?.forcePlayAtIndex(songs.map(Song::asMediaItem), 0)
            },
            onShuffleAll = {
                binder?.stopRadio()
                val shuffledSongs = songs.shuffled()
                binder?.player?.forcePlayAtIndex(shuffledSongs.map(Song::asMediaItem), 0)
            },
            isEditMode = isEditMode,
            onEditModeChange = onEditModeChange,
            selectedUids = selectedUids,
            onSelectedUidsChange = onSelectedUidsChange,
            onGoToAlbum = onGoToAlbum,
            onGoToArtist = onGoToArtist,
            lazyListState = lazyListState,
            reorderableState = reorderableState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )
    }
}
