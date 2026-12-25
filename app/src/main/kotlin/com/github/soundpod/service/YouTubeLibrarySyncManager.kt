package com.github.soundpod.service

import android.content.Context
import android.util.Log
import com.github.innertube.Innertube
import com.github.innertube.requests.libraryAlbums
import com.github.innertube.requests.libraryPlaylists
import com.github.innertube.requests.likeVideo
import com.github.innertube.requests.playlistPage
import com.github.innertube.requests.removeLikeVideo
import com.github.innertube.requests.subscribeChannel
import com.github.innertube.requests.subscribedArtists
import com.github.innertube.requests.unsubscribeChannel
import com.github.soundpod.db
import com.github.soundpod.models.Album
import com.github.soundpod.models.Artist
import com.github.soundpod.models.Playlist
import com.github.soundpod.models.SongPlaylistMap
import com.github.soundpod.utils.ScreenCache
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.completed
import com.github.soundpod.utils.isMixBrowseId
import com.github.soundpod.withDbTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

data class LibrarySyncState(
    val isSyncing: Boolean = false,
    val statusMessage: String? = null,
    val likedSongsCount: Int = 0,
    val playlistsCount: Int = 0,
    val albumsCount: Int = 0,
    val artistsCount: Int = 0,
    val lastError: String? = null,
    val lastCompletedAt: Long? = null,
)

object YouTubeLibrarySyncManager {
    private const val PLAYLIST_FETCH_DELAY_MS = 180L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var syncJob: Job? = null
    private val likeSyncJobs = ConcurrentHashMap<String, Job>()
    private val subscriptionSyncJobs = ConcurrentHashMap<String, Job>()

    private val _syncState = MutableStateFlow(LibrarySyncState())
    val syncState = _syncState.asStateFlow()

    /**
     * Pushes a like/unlike change to YouTube Music asynchronously when signed in.
     * Cancels any in-flight mutation for the same videoId to avoid out-of-order updates.
     */
    fun syncLikeStatusAsync(videoId: String, liked: Boolean) {
        if (!Innertube.isLoggedIn || videoId.isBlank() || videoId.startsWith("content://")) return
        likeSyncJobs.remove(videoId)?.cancel()
        val job = scope.launch {
            val result = if (liked) {
                Innertube.likeVideo(videoId)
            } else {
                Innertube.removeLikeVideo(videoId)
            }
            result?.onFailure { e ->
                Log.w("SoundPod-YouTubeSync", "Failed to sync like ($liked) for $videoId", e)
            }
        }
        likeSyncJobs[videoId] = job
        job.invokeOnCompletion {
            likeSyncJobs.remove(videoId, job)
        }
    }

    /**
     * Pushes an artist follow/unfollow change to YouTube Music as subscribe/unsubscribe when signed in.
     * Cancels any in-flight mutation for the same channelId to avoid out-of-order updates.
     */
    fun syncSubscriptionStatusAsync(channelId: String, subscribed: Boolean) {
        if (!Innertube.isLoggedIn || channelId.isBlank() || channelId.startsWith("local_artist:")) return
        subscriptionSyncJobs.remove(channelId)?.cancel()
        val job = scope.launch {
            val result = if (subscribed) {
                Innertube.subscribeChannel(channelId)
            } else {
                Innertube.unsubscribeChannel(channelId)
            }
            result?.onFailure { e ->
                Log.w(
                    "SoundPod-YouTubeSync",
                    "Failed to sync subscription ($subscribed) for $channelId",
                    e
                )
            }
        }
        subscriptionSyncJobs[channelId] = job
        job.invokeOnCompletion {
            subscriptionSyncJobs.remove(channelId, job)
        }
    }

    /**
     * Lightweight refresh of only the user's YouTube Music subscribed artists list.
     */
    fun syncSubscribedArtistsAsync(onComplete: (() -> Unit)? = null) {
        if (!Innertube.isLoggedIn || syncJob?.isActive == true) {
            onComplete?.invoke()
            return
        }
        scope.launch {
            runCatching {
                syncSubscribedArtistsOnly()
            }.onFailure { e ->
                Log.w("SoundPod-YouTubeSync", "Failed to refresh subscribed artists", e)
            }
            onComplete?.invoke()
        }
    }

    fun startSync(context: Context): Boolean {
        if (!Innertube.isLoggedIn) {
            _syncState.value = LibrarySyncState(lastError = "Not signed in")
            return false
        }
        if (syncJob?.isActive == true) return false

        val appContext = context.applicationContext
        syncJob = scope.launch {
            _syncState.value = LibrarySyncState(
                isSyncing = true,
                statusMessage = "Refreshing account..."
            )
            try {
                YouTubeSessionManager.refreshAccountInfo(appContext)

                val likedCount = syncLikedSongs()
                val playlistsCount = syncPlaylists()
                val albumsCount = syncAlbums()
                val artistsCount = syncArtists()

                val completedAt = System.currentTimeMillis()
                YouTubeSessionManager.recordSyncCompleted(appContext, completedAt)

                _syncState.value = LibrarySyncState(
                    isSyncing = false,
                    statusMessage = null,
                    likedSongsCount = likedCount,
                    playlistsCount = playlistsCount,
                    albumsCount = albumsCount,
                    artistsCount = artistsCount,
                    lastError = null,
                    lastCompletedAt = completedAt,
                )
            } catch (e: CancellationException) {
                _syncState.value = _syncState.value.copy(
                    isSyncing = false,
                    statusMessage = null
                )
                throw e
            } catch (e: Exception) {
                _syncState.value = _syncState.value.copy(
                    isSyncing = false,
                    statusMessage = null,
                    lastError = e.message ?: "Sync failed"
                )
            }
        }
        return true
    }

    fun cancelSync() {
        syncJob?.cancel()
        syncJob = null
    }

    private suspend fun syncLikedSongs(): Int {
        _syncState.value = _syncState.value.copy(statusMessage = "Syncing liked songs...")
        val page =
            Innertube.playlistPage("VLLM")?.completed(maxPages = 100)?.getOrNull() ?: return 0
        val items = page.songsPage?.items.orEmpty().filter { it.key.isNotBlank() }
        if (items.isEmpty()) return 0

        val now = System.currentTimeMillis()
        var synced = 0
        withDbTransaction {
            items.forEachIndexed { index, songItem ->
                val mediaItem = songItem.asMediaItem
                val existing = db.getSong(mediaItem.mediaId)
                if (existing == null) {
                    db.insert(mediaItem) { song ->
                        song.copy(likedAt = now - index)
                    }
                    synced++
                } else {
                    if (existing.likedAt == null && existing.blacklistedAt == null) {
                        db.like(existing.id, now - index)
                        synced++
                    }
                    val duration = songItem.durationText?.trim()?.takeIf { it.isNotEmpty() }
                    if (existing.durationText.isNullOrBlank() && duration != null) {
                        db.updateDurationText(existing.id, duration)
                    }
                }
            }
        }
        _syncState.value = _syncState.value.copy(likedSongsCount = items.size)
        return items.size
    }

    private suspend fun syncPlaylists(): Int {
        _syncState.value = _syncState.value.copy(statusMessage = "Syncing playlists...")
        val playlists = Innertube.libraryPlaylists()?.getOrNull().orEmpty()
        val eligible = playlists.filter { item ->
            val rawId = item.key.removePrefix("VL")
            rawId.isNotBlank() && rawId != "LM" && rawId != "SE"
        }

        var syncedPlaylists = 0
        for ([idx, playlistItem] in eligible.withIndex()) {
            val browseId = playlistItem.key
            val fallbackName =
                playlistItem.info?.name?.takeIf { it.isNotBlank() } ?: "YouTube Playlist"
            _syncState.value = _syncState.value.copy(
                statusMessage = "Syncing playlist ${idx + 1}/${eligible.size}: $fallbackName"
            )

            if (browseId.isMixBrowseId()) {
                ScreenCache.savePlaylistThumbnail(browseId, playlistItem.thumbnail?.url)
                withDbTransaction {
                    val existingPlaylist = db.playlistMatchingBrowseId(browseId).first()
                    val playlistId = if (existingPlaylist != null) {
                        // Keep dynamic mixes online-only by clearing any previously synced songs.
                        db.clearPlaylist(existingPlaylist.id)
                        if (existingPlaylist.browseId.isNullOrBlank()) {
                            db.update(existingPlaylist.copy(browseId = browseId))
                        }
                        existingPlaylist.id
                    } else {
                        db.insert(
                            Playlist(
                                name = fallbackName,
                                browseId = browseId
                            )
                        )
                    }
                    if (playlistId > 0L) {
                        syncedPlaylists++
                    }
                }
                _syncState.value = _syncState.value.copy(playlistsCount = syncedPlaylists)
                continue
            }

            val fullPage = runCatching {
                Innertube.playlistPage(browseId)?.completed()?.getOrNull()
            }.getOrNull()

            val songs = fullPage?.songsPage?.items.orEmpty().filter { it.key.isNotBlank() }
            if (songs.isEmpty()) {
                delay(PLAYLIST_FETCH_DELAY_MS.milliseconds)
                continue
            }

            withDbTransaction {
                val existingPlaylist = db.playlistMatchingBrowseId(browseId).first()
                val playlistId = if (existingPlaylist != null) {
                    existingPlaylist.id
                } else {
                    val inserted = db.insert(
                        Playlist(
                            name = fullPage?.title?.takeIf { it.isNotBlank() } ?: fallbackName,
                            browseId = browseId
                        )
                    )
                    inserted
                }

                if (playlistId > 0L) {
                    db.clearPlaylist(playlistId)
                    songs.forEach { songItem ->
                        db.insert(songItem.asMediaItem)
                    }
                    db.insertSongPlaylistMaps(
                        songs.mapIndexed { position, songItem ->
                            SongPlaylistMap(
                                songId = songItem.key,
                                playlistId = playlistId,
                                position = position
                            )
                        }
                    )
                    syncedPlaylists++
                }
            }

            _syncState.value = _syncState.value.copy(playlistsCount = syncedPlaylists)
            delay(PLAYLIST_FETCH_DELAY_MS.milliseconds)
        }
        return syncedPlaylists
    }

    private suspend fun syncAlbums(): Int {
        _syncState.value = _syncState.value.copy(statusMessage = "Syncing albums...")
        val albums = Innertube.libraryAlbums()?.getOrNull().orEmpty()
        if (albums.isEmpty()) return 0

        val now = System.currentTimeMillis()
        withDbTransaction {
            albums.forEachIndexed { index, albumItem ->
                val id = albumItem.key
                if (id.isBlank()) return@forEachIndexed
                val existing = db.getAlbum(id)
                if (existing == null) {
                    db.upsert(
                        Album(
                            id = id,
                            title = albumItem.info?.name,
                            thumbnailUrl = albumItem.thumbnail?.url,
                            year = albumItem.year,
                            authorsText = albumItem.authors?.mapNotNull { it.name }
                                ?.joinToString(", ")
                                ?.takeIf { it.isNotBlank() },
                            timestamp = now,
                            bookmarkedAt = now - index,
                        )
                    )
                } else if (existing.bookmarkedAt == null && existing.blacklistedAt == null) {
                    db.update(
                        existing.copy(
                            title = existing.title ?: albumItem.info?.name,
                            thumbnailUrl = existing.thumbnailUrl ?: albumItem.thumbnail?.url,
                            bookmarkedAt = now - index
                        )
                    )
                }
            }
        }
        _syncState.value = _syncState.value.copy(albumsCount = albums.size)
        return albums.size
    }

    private suspend fun syncSubscribedArtistsOnly(): Int {
        val result = Innertube.subscribedArtists() ?: return 0
        if (result.isFailure) return 0

        val subscribed = result.getOrNull().orEmpty().filter { it.key.isNotBlank() }
        val subscribedIds = subscribed.mapTo(mutableSetOf()) { it.key.removePrefix("MPLA") }
        val now = System.currentTimeMillis()

        withDbTransaction {
            // Reconcile previously followed remote artists when we receive a valid non-empty list:
            // clear followedAt if unsubscribed on YTM, and clear stale MPLA-prefixed rows replaced
            // by normalized UC... IDs.
            if (subscribedIds.isNotEmpty()) {
                val currentlyFollowed = db.followedRemoteArtists()
                currentlyFollowed.forEach { artist ->
                    val isStaleMpla = artist.id.startsWith("MPLA")
                    val normalizedId = artist.id.removePrefix("MPLA")
                    if (isStaleMpla || normalizedId !in subscribedIds) {
                        db.update(artist.copy(followedAt = null))
                    }
                }
            }

            // Upsert all subscribed artists into Following only (do not touch bookmarkedAt / Favorites)
            subscribed.forEachIndexed { index, artistItem ->
                val id = artistItem.key.removePrefix("MPLA")
                if (id.isBlank()) return@forEachIndexed
                val existing = db.artist(id).first()
                if (existing == null) {
                    db.upsert(
                        Artist(
                            id = id,
                            name = artistItem.info?.name,
                            thumbnailUrl = artistItem.thumbnail?.url,
                            timestamp = now,
                            bookmarkedAt = null,
                            followedAt = now - index,
                        )
                    )
                } else if (existing.followedAt == null) {
                    db.update(
                        existing.copy(
                            name = existing.name ?: artistItem.info?.name,
                            thumbnailUrl = existing.thumbnailUrl ?: artistItem.thumbnail?.url,
                            followedAt = now - index,
                        )
                    )
                }
            }
        }
        return subscribed.size
    }

    private suspend fun syncArtists(): Int {
        _syncState.value = _syncState.value.copy(statusMessage = "Syncing subscribed artists...")
        val subscribedCount = syncSubscribedArtistsOnly()
        _syncState.value = _syncState.value.copy(artistsCount = subscribedCount)
        return subscribedCount
    }
}
