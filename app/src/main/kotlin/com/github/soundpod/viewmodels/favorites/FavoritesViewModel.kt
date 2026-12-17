package com.github.soundpod.viewmodels.favorites

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.github.soundpod.appContext
import com.github.soundpod.db
import com.github.soundpod.enums.AlbumSortBy
import com.github.soundpod.enums.ArtistSortBy
import com.github.soundpod.enums.SongSortBy
import com.github.soundpod.enums.SortOrder
import com.github.soundpod.models.Album
import com.github.soundpod.models.Artist
import com.github.soundpod.models.PlaylistPreview
import com.github.soundpod.models.Song
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.filterUniqueLocalAlbums
import com.github.soundpod.utils.filterUniqueLocalArtists
import com.github.soundpod.utils.thumbnail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Immutable
data class FavoriteSongUiItem(
    val song: Song,
    val subtitle: String,
    val thumbnailUrl: String?,
)

private data class PreparedFavoriteTracks(
    val songs: List<Song>,
    val items: List<FavoriteSongUiItem>,
    val mediaItems: List<MediaItem>,
    val totalDurationSeconds: Long,
)

class FavoritesViewModel : ViewModel() {
    private val rawFavoriteSongs = MutableStateFlow<List<Song>>(emptyList())
    private val lastUpdatedAtFlow = MutableStateFlow<Long?>(null)
    private val prewarmedUrls = HashSet<String>()

    val listThumbSizePx: Int =
        (56f * appContext.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)

    var favoriteSongs: List<Song> by mutableStateOf(emptyList())
        private set
    var favoriteSongItems: List<FavoriteSongUiItem> by mutableStateOf(emptyList())
        private set
    var favoriteMediaItems: List<MediaItem> by mutableStateOf(emptyList())
        private set
    var totalFavoriteDurationSeconds: Long by mutableLongStateOf(0L)
        private set
    var lastUpdatedAt: Long? by mutableStateOf(null)
        private set
    var isFavoritesLoaded: Boolean by mutableStateOf(false)
        private set
    var favoriteAlbums: List<Album> by mutableStateOf(emptyList())
        private set
    var favoriteArtists: List<Artist> by mutableStateOf(emptyList())
        private set
    var favoritePlaylists: List<PlaylistPreview> by mutableStateOf(emptyList())
        private set

    var sortBy by mutableStateOf(SongSortBy.DateAdded)
    var sortOrder by mutableStateOf(SortOrder.Ascending)

    init {
        viewModelScope.launch {
            lastUpdatedAtFlow.collectLatest { timestamp ->
                lastUpdatedAt = timestamp
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            val cachedFromJson = FavoritesJsonCache.read(appContext)
            var currentSongs: List<Song> = cachedFromJson ?: db.favoritesOnce().also { generated ->
                FavoritesJsonCache.write(appContext, generated)
            }
            val initialUpdatedAt = FavoritesJsonCache.readLastUpdatedAt(appContext)
                ?: currentSongs.mapNotNull { it.likedAt }.maxOrNull()?.also { latestLikedAt ->
                    FavoritesJsonCache.writeLastUpdatedAt(appContext, latestLikedAt)
                }
            lastUpdatedAtFlow.value = initialUpdatedAt
            rawFavoriteSongs.value = currentSongs
            prewarmThumbnails(currentSongs)

            // Only update the cached list and JSON file when a favorite song is added or removed.
            db.favoriteSongEntries().collectLatest { entries ->
                val currentById = currentSongs.associateBy { it.id }
                val entryIds = entries.mapTo(HashSet(entries.size)) { it.id }

                val addedIds = entries.mapNotNull { entry ->
                    if (entry.id !in currentById) entry.id else null
                }
                val removedExist = currentSongs.any { it.id !in entryIds }
                val orderOrLikedChanged = if (addedIds.isEmpty() && !removedExist) {
                    (entries.size != currentSongs.size) || entries.indices.any { index ->
                        val entry = entries[index]
                        val current = currentSongs[index]
                        (entry.id != current.id) || (entry.likedAt != current.likedAt)
                    }
                } else {
                    false
                }

                if (addedIds.isEmpty() && !removedExist && !orderOrLikedChanged) {
                    return@collectLatest
                }

                val addedById = if (addedIds.isNotEmpty()) {
                    addedIds.chunked(500)
                        .flatMap { chunk -> db.getSongsByIds(chunk) }
                        .associateBy { it.id }
                } else {
                    emptyMap()
                }

                val updatedSongs = entries.mapNotNull { entry ->
                    addedById[entry.id] ?: currentById[entry.id]?.let { existing ->
                        if (existing.likedAt != entry.likedAt) {
                            existing.copy(likedAt = entry.likedAt)
                        } else {
                            existing
                        }
                    }
                }

                currentSongs = updatedSongs
                rawFavoriteSongs.value = updatedSongs
                val updatedAt = System.currentTimeMillis()
                lastUpdatedAtFlow.value = updatedAt
                FavoritesJsonCache.writeLastUpdatedAt(appContext, updatedAt)
                FavoritesJsonCache.write(appContext, updatedSongs)
                prewarmThumbnails(updatedSongs)
            }
        }

        viewModelScope.launch {
            combine(
                rawFavoriteSongs,
                snapshotFlow { sortBy },
                snapshotFlow { sortOrder },
            ) { favorites, sortBy, sortOrder ->
                withContext(Dispatchers.Default) {
                    val sortedList = when (sortBy) {
                        SongSortBy.Title -> favorites.sortedBy { it.title.lowercase() }
                        SongSortBy.Artist -> favorites.sortedBy { it.artistsText?.lowercase() ?: "" }
                        SongSortBy.PlayTime -> favorites.sortedBy { it.totalPlayTimeMs }
                        SongSortBy.DateAdded -> favorites // Already ordered by likedAt DESC
                    }
                    val finalList = if (sortOrder == SortOrder.Descending) {
                        sortedList.reversed()
                    } else {
                        sortedList
                    }
                    val uiItems = finalList.map { song ->
                        FavoriteSongUiItem(
                            song = song,
                            subtitle = buildSongSubtitle(song),
                            thumbnailUrl = song.thumbnailUrl?.thumbnail(listThumbSizePx),
                        )
                    }
                    val mediaItems = finalList.map(Song::asMediaItem)
                    val totalDurationSeconds = finalList.sumOf { parseDurationSeconds(it.durationText) }
                    PreparedFavoriteTracks(
                        songs = finalList,
                        items = uiItems,
                        mediaItems = mediaItems,
                        totalDurationSeconds = totalDurationSeconds,
                    )
                }
            }.collectLatest { prepared ->
                favoriteSongs = prepared.songs
                favoriteSongItems = prepared.items
                favoriteMediaItems = prepared.mediaItems
                totalFavoriteDurationSeconds = prepared.totalDurationSeconds
                isFavoritesLoaded = true
            }
        }

        viewModelScope.launch {
            db.albums(AlbumSortBy.DateAdded, SortOrder.Descending).collectLatest {
                favoriteAlbums = it.filterUniqueLocalAlbums()
            }
        }

        viewModelScope.launch {
            db.artists(ArtistSortBy.DateAdded, SortOrder.Descending).collectLatest {
                favoriteArtists = it.filterUniqueLocalArtists()
            }
        }

        // For now, let's just show all local playlists if we don't have a "favorite" flag yet
        viewModelScope.launch {
            db.playlistPreviewsByNameAsc().collectLatest { previews ->
                favoritePlaylists = previews
            }
        }
    }

    private fun prewarmThumbnails(songs: List<Song>) {
        val imageLoader = appContext.imageLoader
        songs.asSequence()
            .take(15)
            .mapNotNull { it.thumbnailUrl?.thumbnail(listThumbSizePx) }
            .forEach { url ->
                if (prewarmedUrls.add(url)) {
                    imageLoader.enqueue(
                        ImageRequest.Builder(appContext)
                            .data(url)
                            .size(listThumbSizePx)
                            .crossfade(false)
                            .build(),
                    )
                }
            }
    }

    fun removeFavorite(songId: String) {
        val updated = rawFavoriteSongs.value.filterNot { it.id == songId }
        val updatedAt = System.currentTimeMillis()
        rawFavoriteSongs.value = updated
        lastUpdatedAtFlow.value = updatedAt
        viewModelScope.launch(Dispatchers.IO) {
            db.like(songId, null)
            FavoritesJsonCache.writeLastUpdatedAt(appContext, updatedAt)
            FavoritesJsonCache.write(appContext, updated)
        }
    }

    private fun buildSongSubtitle(song: Song): String = when {
        song.artistsText != null && song.durationText != null ->
            "${song.artistsText} • ${song.durationText}"
        song.artistsText != null -> song.artistsText
        song.durationText != null -> song.durationText
        else -> ""
    }

    private fun parseDurationSeconds(durationText: String?): Long {
        val raw = durationText?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
        val parts = raw.split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            1 -> parts[0].coerceAtLeast(0L)
            2 -> (parts[0] * 60L + parts[1]).coerceAtLeast(0L)
            3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]).coerceAtLeast(0L)
            else -> 0L
        }
    }
}
