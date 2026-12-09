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
import com.github.piper.ProfileMaturity
import com.github.piper.SuggestionSource
import com.github.soundpod.db
import com.github.soundpod.models.Artist
import com.github.soundpod.piper.PiperManager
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
    var isPiperMature by mutableStateOf(PiperManager.isProfileMature())
        private set
    var isRefreshing by mutableStateOf(false)

    private var recommendationsJob: Job? = null
    private var matureArtistsJob: Job? = null

    init {
        viewModelScope.launch {
            PiperManager.profileMaturityFlow.collectLatest { maturity ->
                val mature = maturity == ProfileMaturity.PERSONALIZED
                val becameMature = mature && !isPiperMature
                isPiperMature = mature
                if (!mature) {
                    matureArtistsJob?.cancel()
                    popularArtists = emptyList()
                    suggestedArtists = emptyList()
                } else if (becameMature) {
                    if (followedArtists.isEmpty()) {
                        loadMatureSuggestedArtists()
                    } else if (suggestedArtists.isEmpty()) {
                        loadRemix(followedArtists)
                    }
                }
            }
        }

        viewModelScope.launch {
            db.followedArtists().collectLatest {
                val uniqueFollowed = it.filterUniqueLocalArtists()
                followedArtists = uniqueFollowed
                if (uniqueFollowed.isNotEmpty()) {
                    matureArtistsJob?.cancel()
                    popularArtists = emptyList()
                    loadRemix(uniqueFollowed)
                } else {
                    recommendationsJob?.cancel()
                    recommendations = null
                    latestReleases = emptyList()
                    suggestedArtists = emptyList()
                    isRefreshing = false
                    if (isPiperMature) {
                        loadMatureSuggestedArtists()
                    } else {
                        popularArtists = emptyList()
                    }
                }
            }
        }
    }

    private fun loadMatureSuggestedArtists() {
        if (!PiperManager.isProfileMature()) {
            popularArtists = emptyList()
            return
        }
        matureArtistsJob?.cancel()
        matureArtistsJob = viewModelScope.launch(Dispatchers.IO) {
            coroutineScope {
                val takeover = PiperManager.takeoverStatus()
                val allowInnertubeRecommendations = takeover.useInnertubeForRecommendations
                val collected = mutableListOf<Innertube.ArtistItem>()

                if (allowInnertubeRecommendations) {
                    val summary = PiperManager.profileSummary(limit = 10)
                    val fromTopTracksDeferred = summary.topTracks.take(2).map { track ->
                        async {
                            Innertube.relatedPage(videoId = track.key)?.getOrNull()?.artists.orEmpty()
                        }
                    }
                    val fromTopArtistsDeferred = summary.topArtists.take(3).map { artist ->
                        async {
                            val browseId = artist.externalIds.firstOrNull { it.isNotBlank() }
                            val related = if (browseId != null) {
                                Innertube.artistPage(browseId = browseId)?.getOrNull()?.relatedArtists.orEmpty()
                            } else {
                                emptyList()
                            }
                            if (related.isNotEmpty()) {
                                related
                            } else {
                                Innertube.searchPage(
                                    query = artist.name,
                                    params = Innertube.SearchFilter.Artist.value,
                                    fromMusicShelfRendererContent = Innertube.ArtistItem.Companion::from
                                )?.getOrNull()?.items.orEmpty()
                            }
                        }
                    }

                    collected.addAll(
                        (fromTopTracksDeferred.awaitAll().flatten() +
                            fromTopArtistsDeferred.awaitAll().flatten())
                            .filterUniqueArtists()
                    )

                    if (collected.isEmpty()) {
                        Innertube.charts()?.getOrNull()?.let { songs ->
                            songs.mapNotNull { song ->
                                song.authors?.firstOrNull()?.let { author ->
                                    Innertube.ArtistItem(
                                        info = author,
                                        subscribersCountText = null,
                                        thumbnail = song.thumbnail
                                    )
                                }
                            }.let { collected.addAll(it) }
                        }
                    }
                } else {
                    val artistPlan = PiperManager.buildHomeArtistCandidatePlan(
                        maxArtists = 5,
                        maxQueries = 4
                    )
                    val fromSeedArtistsDeferred = artistPlan.seedArtistTargets.map { target ->
                        async {
                            val browseId = target.browseId?.takeIf { it.isNotBlank() }
                                ?: Innertube.searchPage(
                                    query = target.name,
                                    params = Innertube.SearchFilter.Artist.value,
                                    fromMusicShelfRendererContent = Innertube.ArtistItem.Companion::from
                                )?.getOrNull()?.items?.firstOrNull()?.key
                            if (browseId != null) {
                                Innertube.artistPage(browseId = browseId)?.getOrNull()?.relatedArtists.orEmpty()
                            } else {
                                emptyList()
                            }
                        }
                    }
                    val fromQueriesDeferred = artistPlan.searchQueries.map { query ->
                        async {
                            Innertube.searchPage(
                                query = query,
                                params = Innertube.SearchFilter.Artist.value,
                                fromMusicShelfRendererContent = Innertube.ArtistItem.Companion::from
                            )?.getOrNull()?.items.orEmpty()
                        }
                    }
                    collected.addAll(
                        (fromSeedArtistsDeferred.awaitAll().flatten() +
                            fromQueriesDeferred.awaitAll().flatten())
                            .filterUniqueArtists()
                    )
                }

                val uniqueCandidates = collected.filterUniqueArtists()
                if (PiperManager.isProfileMature() && uniqueCandidates.isNotEmpty()) {
                    val ranked = PiperManager.rankQuickPicksArtists(uniqueCandidates, limit = 12)
                    popularArtists = ranked
                    PiperManager.recordImpressions(
                        artists = ranked,
                        source = if (allowInnertubeRecommendations) SuggestionSource.INNERTUBE else SuggestionSource.PIPER
                    )
                } else {
                    popularArtists = emptyList()
                }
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

    fun loadRemix(artists: List<Artist> = followedArtists) {
        if (artists.isEmpty()) return

        recommendationsJob?.cancel()
        recommendations = null
        isRefreshing = true

        recommendationsJob = viewModelScope.launch {
            withContext(Dispatchers.IO) {
                coroutineScope {
                    val takeover = PiperManager.takeoverStatus()
                    val allowInnertubeRecommendations = takeover.useInnertubeForRecommendations
                    // Prioritize recently followed artists while rotating across up to 5 followed artists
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
                                        if (allowInnertubeRecommendations && seedKey != null) {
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

                    // Fetch suggested artists only when Piper is mature
                    val mature = PiperManager.isProfileMature()
                    isPiperMature = mature
                    if (mature) {
                        val followedIds = artists.mapTo(mutableSetOf()) { it.id }
                        val candidates = artistPages
                            .flatMap { it.relatedArtists ?: emptyList() }
                            .filter { it.key !in followedIds }
                            .filterUniqueArtists()
                        if (candidates.isNotEmpty()) {
                            val rankedArtists = PiperManager.rankQuickPicksArtists(candidates, limit = 15)
                            suggestedArtists = rankedArtists
                            PiperManager.recordImpressions(
                                artists = rankedArtists,
                                source = if (allowInnertubeRecommendations) SuggestionSource.INNERTUBE else SuggestionSource.PIPER
                            )
                        } else {
                            suggestedArtists = emptyList()
                        }
                    } else {
                        suggestedArtists = emptyList()
                    }

                    // Fetch latest releases
                    latestReleases = artistPages.flatMap { (it.albums ?: emptyList()) + (it.singles ?: emptyList()) }
                        .filterUniqueAlbums()
                        .sortedByDescending { it.year }
                        .take(15)
                    PiperManager.cacheInnertubeAlbums(latestReleases)
                    if (latestReleases.isNotEmpty()) {
                        PiperManager.recordImpressions(
                            albums = latestReleases,
                            source = if (allowInnertubeRecommendations) SuggestionSource.INNERTUBE else SuggestionSource.PIPER
                        )
                    }

                    val combinedCandidates = (interleave(directSongLists) + interleave(relatedSongLists))
                        .distinctBy { it.key }

                    if (combinedCandidates.isNotEmpty()) {
                        val ranked = PiperManager.rankFollowedArtistsSongs(
                            songs = combinedCandidates,
                            followedArtistCount = seedArtists.size,
                            limit = 50
                        )
                        recommendations = Result.success(ranked.takeIf { it.isNotEmpty() })
                        if (ranked.isNotEmpty()) {
                            PiperManager.recordImpressions(
                                songs = ranked.take(10),
                                source = if (allowInnertubeRecommendations) SuggestionSource.INNERTUBE else SuggestionSource.PIPER
                            )
                        }
                    } else {
                        recommendations = Result.success(null)
                    }
                    isRefreshing = false
                }
            }
        }
    }
}
