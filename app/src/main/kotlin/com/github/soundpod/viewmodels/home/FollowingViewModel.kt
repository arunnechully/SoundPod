package com.github.soundpod.viewmodels.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.innertube.Innertube
import com.github.innertube.models.NavigationEndpoint
import com.github.innertube.requests.artistPage
import com.github.innertube.requests.charts
import com.github.innertube.requests.itemsPage
import com.github.innertube.requests.relatedPage
import com.github.innertube.requests.searchPage
import com.github.innertube.utils.from
import com.github.soundpod.db
import com.github.soundpod.models.Artist
import com.github.soundpod.utils.filterUniqueAlbums
import com.github.soundpod.utils.filterUniqueArtists
import com.github.soundpod.utils.filterUniqueLocalArtists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class FollowingViewModel : ViewModel() {
    var followedArtists: List<Artist> by mutableStateOf(emptyList())
    var recommendations: Result<List<Innertube.SongItem>?>? by mutableStateOf(null)
    var latestReleases: List<Innertube.AlbumItem> by mutableStateOf(emptyList())
    var suggestedArtists: List<Innertube.ArtistItem> by mutableStateOf(emptyList())
    var popularArtists: List<Innertube.ArtistItem> by mutableStateOf(emptyList())
    var isRefreshing by mutableStateOf(false)

    private var recommendationsJob: Job? = null

    init {
        viewModelScope.launch {
            db.followedArtists().collectLatest {
                val uniqueFollowed = it.filterUniqueLocalArtists()
                followedArtists = uniqueFollowed
                if (uniqueFollowed.isNotEmpty()) {
                    popularArtists = emptyList()
                    loadRemix(uniqueFollowed)
                } else {
                    recommendationsJob?.cancel()
                    recommendations = null
                    latestReleases = emptyList()
                    suggestedArtists = emptyList()
                    isRefreshing = false
                    loadPopularArtists()
                }
            }
        }
    }

    private fun loadPopularArtists() {
        viewModelScope.launch(Dispatchers.IO) {
            Innertube.charts()?.onSuccess { songs ->
                popularArtists = songs?.mapNotNull { song ->
                    song.authors?.firstOrNull()?.let { author ->
                        Innertube.ArtistItem(
                            info = author,
                            subscribersCountText = null,
                            thumbnail = song.thumbnail
                        )
                    }
                }?.filterUniqueArtists()?.take(10) ?: emptyList()
            }
        }
    }

    private fun <T : Innertube.Item> interleave(lists: List<List<T>>): List<T> {
        val result = mutableListOf<T>()
        val iterators = lists.map { it.iterator() }
        val seenKeys = mutableSetOf<String>()

        var hasMore = true
        while (hasMore) {
            hasMore = false
            for (iterator in iterators) {
                if (iterator.hasNext()) {
                    val item = iterator.next()
                    if (seenKeys.add(item.key)) {
                        result.add(item)
                    }
                    hasMore = true
                }
            }
        }
        return result
    }

    private fun Innertube.SongItem.withArtistFallback(artist: Artist): Innertube.SongItem {
        if (!authors.isNullOrEmpty()) return this
        val artistName = artist.name?.trim()?.takeIf { it.isNotEmpty() } ?: return this
        return copy(
            authors = listOf(
                Innertube.Info(
                    name = artistName,
                    endpoint = NavigationEndpoint.Endpoint.Browse(browseId = artist.id)
                )
            )
        )
    }

    fun refresh() {
        if (Innertube.isLoggedIn) {
            isRefreshing = true
            com.github.soundpod.service.YouTubeLibrarySyncManager.syncSubscribedArtistsAsync {
                viewModelScope.launch(Dispatchers.Main) {
                    if (followedArtists.isNotEmpty()) {
                        loadRemix(followedArtists)
                    } else {
                        isRefreshing = false
                    }
                }
            }
        } else {
            loadRemix()
        }
    }

    fun loadRemix(artists: List<Artist> = followedArtists) {
        if (artists.isEmpty()) return

        recommendationsJob?.cancel()
        recommendations = null
        isRefreshing = true

        recommendationsJob = viewModelScope.launch {
            withContext(Dispatchers.IO) {
                coroutineScope {
                    val seedArtists = if (artists.size <= 5) {
                        artists
                    } else {
                        (artists.take(2) + artists.drop(2).shuffled()).take(5)
                    }

                    val artistBundles = seedArtists.map { artist ->
                        async {
                            if (artist.id.startsWith("local_artist:")) {
                                val name = artist.name?.trim().orEmpty()
                                val searched = if (name.isNotEmpty()) {
                                    Innertube.searchPage(
                                        query = name,
                                        params = Innertube.SearchFilter.Song.value,
                                        fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                                    )?.getOrNull()?.items.orEmpty()
                                } else {
                                    emptyList()
                                }
                                Triple<Innertube.ArtistPage?, List<Innertube.SongItem>, List<Innertube.SongItem>>(
                                    null,
                                    searched,
                                    emptyList()
                                )
                            } else {
                                val page = Innertube.artistPage(browseId = artist.id)?.getOrNull()
                                if (page == null) {
                                    Triple<Innertube.ArtistPage?, List<Innertube.SongItem>, List<Innertube.SongItem>>(
                                        null,
                                        emptyList(),
                                        emptyList()
                                    )
                                } else {
                                    val endpointSongsDeferred = async {
                                        page.songsEndpoint?.browseId?.let { browseId ->
                                            Innertube.itemsPage(
                                                browseId = browseId,
                                                params = page.songsEndpoint?.params,
                                                fromMusicResponsiveListItemRenderer = Innertube.SongItem.Companion::from
                                            )?.getOrNull()?.items.orEmpty()
                                        }.orEmpty()
                                    }
                                    val pageSongs = page.songs.orEmpty()
                                    val seedKey = pageSongs.firstOrNull()?.key
                                    val relatedSongsDeferred = async {
                                        if (seedKey != null) {
                                            Innertube.relatedPage(videoId = seedKey)?.getOrNull()?.songs.orEmpty()
                                        } else {
                                            emptyList()
                                        }
                                    }

                                    val directSongs = (pageSongs + endpointSongsDeferred.await())
                                        .distinctBy { it.key }
                                        .map { it.withArtistFallback(artist) }
                                    val relatedSongs = relatedSongsDeferred.await()
                                    Triple(page, directSongs, relatedSongs)
                                }
                            }
                        }
                    }.awaitAll()

                    val artistPages = artistBundles.mapNotNull { it.first }
                    val directSongLists = artistBundles.map { it.second }.filter { it.isNotEmpty() }
                    val relatedSongLists = artistBundles.map { it.third }.filter { it.isNotEmpty() }

                    val followedIds = artists.mapTo(mutableSetOf()) { it.id }
                    suggestedArtists = artistPages
                        .flatMap { it.relatedArtists ?: emptyList() }
                        .filter { it.key !in followedIds }
                        .filterUniqueArtists()
                        .shuffled()
                        .take(15)

                    latestReleases = artistPages.flatMap { (it.albums ?: emptyList()) + (it.singles ?: emptyList()) }
                        .filterUniqueAlbums()
                        .sortedByDescending { it.year }
                        .take(15)

                    val combinedCandidates = (interleave(relatedSongLists) + interleave(directSongLists))
                        .distinctBy { it.key }
                        .take(50)

                    recommendations = Result.success(combinedCandidates.takeIf { it.isNotEmpty() })
                    isRefreshing = false
                }
            }
        }
    }
}
