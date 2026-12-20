package com.github.soundpod.viewmodels

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.innertube.Innertube
import com.github.innertube.requests.artistPage
import com.github.soundpod.db
import com.github.soundpod.models.Artist
import com.github.soundpod.utils.ScreenCache
import com.github.soundpod.utils.filterUniqueAlbums
import com.github.soundpod.utils.filterUniqueArtists
import com.github.soundpod.utils.isScreenCacheEnabledKey
import com.github.soundpod.utils.preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ArtistViewModel : ViewModel() {
    var artist: Artist? by mutableStateOf(null)
    var artistPage: Innertube.ArtistPage? by mutableStateOf(null)

    companion object {
        private const val CACHE_EXPIRATION = 60 * 60 * 1000L // 1 hour
    }

    fun toggleBookmark() {
        val currentArtist = artist ?: return
        val bookmarkedAt = if (currentArtist.bookmarkedAt == null) System.currentTimeMillis() else null
        val updatedArtist = currentArtist.copy(bookmarkedAt = bookmarkedAt)
        viewModelScope.launch(Dispatchers.IO) {
            db.update(updatedArtist)
        }
    }

    fun toggleFollow() {
        val currentArtist = artist ?: return
        val isFollowing = currentArtist.followedAt == null
        val followedAt = if (isFollowing) System.currentTimeMillis() else null
        val updatedArtist = currentArtist.copy(followedAt = followedAt)
        viewModelScope.launch(Dispatchers.IO) {
            db.update(updatedArtist)
        }
        com.github.soundpod.service.YouTubeLibrarySyncManager
            .syncSubscriptionStatusAsync(currentArtist.id, isFollowing)
    }

    private fun Innertube.ArtistPage.filtered(): Innertube.ArtistPage = copy(
        albums = albums?.filterUniqueAlbums(),
        singles = singles?.filterUniqueAlbums(),
        relatedArtists = relatedArtists?.filterUniqueArtists(),
    )

    suspend fun loadArtist(browseId: String, tabIndex: Int) {
        val context = com.github.soundpod.appContext
        val isScreenCacheEnabled = context.preferences.getBoolean(isScreenCacheEnabledKey, true)
        val cacheKey = "artist_$browseId"

        if (artistPage == null && isScreenCacheEnabled) {
            artistPage = ScreenCache.load<Innertube.ArtistPage>(cacheKey)?.filtered()
        }

        db
            .artist(browseId)
            .combine(snapshotFlow { tabIndex }.map { it != 4 }) { artist, mustFetch -> artist to mustFetch }
            .distinctUntilChanged()
            .collect { (currentArtist, mustFetch) ->
                artist = currentArtist

                val isExpired = ScreenCache.isExpired(cacheKey, CACHE_EXPIRATION)

                if (!browseId.startsWith("local_artist:") && (artistPage == null || (isExpired && mustFetch && isScreenCacheEnabled))) {
                    withContext(Dispatchers.IO) {
                        Innertube.artistPage(browseId = browseId)
                            ?.onSuccess { rawArtistPage ->
                                val currentArtistPage = rawArtistPage.filtered()
                                artistPage = currentArtistPage
                                if (isScreenCacheEnabled) {
                                    ScreenCache.save(cacheKey, currentArtistPage)
                                }

                                db.upsert(
                                    Artist(
                                        id = browseId,
                                        name = currentArtistPage.name,
                                        thumbnailUrl = currentArtistPage.thumbnail?.url,
                                        timestamp = System.currentTimeMillis(),
                                        bookmarkedAt = currentArtist?.bookmarkedAt,
                                        followedAt = currentArtist?.followedAt
                                    )
                                )
                            }
                    }
                }
            }
    }
}
