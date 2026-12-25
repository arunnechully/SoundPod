package com.github.soundpod.viewmodels.favorites

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import coil3.imageLoader
import com.github.innertube.Innertube
import com.github.innertube.requests.queue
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
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.favoritesLastUpdatedAtKey
import com.github.soundpod.utils.filterUniqueLocalAlbums
import com.github.soundpod.utils.filterUniqueLocalArtists
import com.github.soundpod.utils.preferences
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
    private val prewarmedUrls = HashSet<String>()
    private val durationFetchAttemptedIds = HashSet<String>()
    private var previousFavoriteIds: Set<String>? = null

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
        viewModelScope.launch(Dispatchers.IO) {
            db.favorites().collectLatest { favorites ->
                rawFavoriteSongs.value = favorites
                val currentIds = favorites.mapTo(HashSet(favorites.size)) { it.id }
                val previousIds = previousFavoriteIds
                previousFavoriteIds = currentIds

                val latestLikedAt = favorites.firstNotNullOfOrNull { it.likedAt }
                val storedUpdatedAt = appContext.preferences
                    .getLong(favoritesLastUpdatedAtKey, 0L)
                    .takeIf { it > 0L }
                val updatedAt = if (previousIds != null && currentIds != previousIds) {
                    val now = System.currentTimeMillis()
                    val resolved = listOfNotNull(now, latestLikedAt).maxOrNull() ?: now
                    appContext.preferences.edit { putLong(favoritesLastUpdatedAtKey, resolved) }
                    resolved
                } else {
                    listOfNotNull(storedUpdatedAt, latestLikedAt).maxOrNull()
                }
                withContext(Dispatchers.Main) {
                    lastUpdatedAt = updatedAt
                }
                prewarmThumbnails(favorites)
                backfillMissingDurations(favorites)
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
                            thumbnailUrl = song.thumbnailUrl,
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
            .forEach { song ->
                val url = song.thumbnailUrl ?: return@forEach
                if (prewarmedUrls.add(song.id)) {
                    ThumbnailCache.request(
                        context = appContext,
                        url = url,
                        cacheKey = song.id.takeIf { it.isNotBlank() }?.let(ThumbnailCache::songKey),
                        sizePx = listThumbSizePx,
                        crossfade = false,
                    )?.let(imageLoader::enqueue)
                }
            }
    }

    fun removeFavorite(songId: String) {
        val now = System.currentTimeMillis()
        lastUpdatedAt = now
        viewModelScope.launch(Dispatchers.IO) {
            appContext.preferences.edit { putLong(favoritesLastUpdatedAtKey, now) }
            db.like(songId, null)
        }
        com.github.soundpod.service.YouTubeLibrarySyncManager.syncLikeStatusAsync(songId, false)
    }

    private fun backfillMissingDurations(songs: List<Song>) {
        val missingIds = synchronized(durationFetchAttemptedIds) {
            songs.asSequence()
                .filter { song ->
                    song.id.isNotBlank() &&
                            !song.id.startsWith("content://") &&
                            parseDurationSeconds(song.durationText) <= 0L &&
                            durationFetchAttemptedIds.add(song.id)
                }
                .map { it.id }
                .toList()
        }
        if (missingIds.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            missingIds.chunked(DURATION_FETCH_BATCH_SIZE).forEach { batch ->
                val result = Innertube.queue(videoIds = batch)
                if (result == null || result.isFailure) {
                    synchronized(durationFetchAttemptedIds) {
                        durationFetchAttemptedIds.removeAll(batch.toSet())
                    }
                    return@forEach
                }
                val fetchedItems = result.getOrNull().orEmpty()
                fetchedItems.forEach { songItem ->
                    val duration = songItem.durationText?.trim()?.takeIf { it.isNotEmpty() }
                        ?: return@forEach
                    if (parseDurationSeconds(duration) > 0L) {
                        db.updateDurationText(songItem.key, duration)
                    }
                }
            }
        }
    }

    private fun buildSongSubtitle(song: Song): String = song.artistsText.orEmpty()

    private fun parseDurationSeconds(durationText: String?): Long {
        val raw = durationText?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
        val rawParts = raw.split(":")
        val parts = ArrayList<Long>(rawParts.size)
        for (part in rawParts) {
            val value = part.trim().toLongOrNull() ?: return 0L
            if (value < 0L) return 0L
            parts.add(value)
        }
        return when (parts.size) {
            1 -> parts[0]
            2 -> parts[0] * 60L + parts[1]
            3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
            else -> 0L
        }
    }

    companion object {
        private const val DURATION_FETCH_BATCH_SIZE = 50
    }
}
