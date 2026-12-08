package com.github.soundpod.viewmodels.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.innertube.Innertube
import com.github.innertube.requests.artistPage
import com.github.innertube.requests.charts
import com.github.innertube.requests.relatedPage
import com.github.innertube.requests.recommendations
import com.github.innertube.requests.searchPage
import com.github.innertube.utils.from
import com.github.soundpod.appContext
import com.github.soundpod.db
import com.github.soundpod.enums.QuickPicksSource
import com.github.soundpod.models.Song
import com.github.soundpod.piper.PiperManager
import com.github.soundpod.utils.ScreenCache
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.filterUniqueAlbums
import com.github.soundpod.utils.filterUniqueArtists
import com.github.soundpod.utils.isScreenCacheEnabledKey
import com.github.soundpod.utils.preferences
import com.github.soundpod.utils.quickPicksCustomGenreKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class QuickPicksViewModel : ViewModel() {
    var relatedPageResult: Result<Innertube.RelatedPage?>? by mutableStateOf(null)
    var historySongs: List<Song> by mutableStateOf(emptyList())
    var latestQualifiedPlaybackTimestamp: Long? by mutableStateOf(null)
        private set
    private var job: Job? = null

    companion object {
        private const val CACHE_EXPIRATION = 30 * 60 * 1000L
        private const val PERSISTENT_CACHE_PREFIX = "quick_picks_cache_v5_"
        private const val MIN_HISTORY_PLAY_TIME_MS = 30000L // 30 seconds
    }

    init {
        viewModelScope.launch {
            db.history(limit = 10, minPlayTimeMs = MIN_HISTORY_PLAY_TIME_MS).collect {
                historySongs = it
            }
        }
        viewModelScope.launch {
            db.latestQualifiedPlaybackTimestamp(MIN_HISTORY_PLAY_TIME_MS).collect {
                latestQualifiedPlaybackTimestamp = it
            }
        }
    }

    private fun getSeedSongsFlow(source: QuickPicksSource, limit: Int): Flow<List<Song>> = when (source) {
        QuickPicksSource.Default -> db.trending(limit)
        QuickPicksSource.Custom -> db.randomSongs(limit)
    }

    private fun getCached(key: String): Innertube.RelatedPage? {
        return ScreenCache.load(key)
    }

    private fun saveToCache(key: String, page: Innertube.RelatedPage) {
        ScreenCache.save(key, page)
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

    fun loadQuickPicks(quickPicksSource: QuickPicksSource, forceRefresh: Boolean = false) {
        val isScreenCacheEnabled = appContext.preferences.getBoolean(isScreenCacheEnabledKey, true)
        val cacheKey = PERSISTENT_CACHE_PREFIX + quickPicksSource.name
        val cached = if (isScreenCacheEnabled) getCached(cacheKey) else null
        if (cached != null) {
            relatedPageResult = Result.success(cached)
        }

        val cacheTimestamp = ScreenCache.getTimestamp(cacheKey)
        val cacheIncludesPlayback = quickPicksSource != QuickPicksSource.Default ||
            cacheTimestamp >= (latestQualifiedPlaybackTimestamp ?: 0L)
        if (!forceRefresh && cached != null &&
            !ScreenCache.isExpired(cacheKey, CACHE_EXPIRATION) && cacheIncludesPlayback) {
            return
        }

        job?.cancel()
        job = viewModelScope.launch(Dispatchers.IO) {
            val seedSongs = when (quickPicksSource) {
                QuickPicksSource.Custom -> {
                    val customGenre = appContext.preferences.getString(quickPicksCustomGenreKey, "ROCK") ?: "ROCK"
                    val searchResult = Innertube.searchPage(
                        query = customGenre,
                        params = Innertube.SearchFilter.Song.value,
                        fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                    )?.getOrNull()

                    searchResult?.items?.take(3)?.map { item ->
                        val mediaItem = item.asMediaItem
                        Song(
                            id = mediaItem.mediaId,
                            title = mediaItem.mediaMetadata.title.toString(),
                            artistsText = mediaItem.mediaMetadata.artist.toString(),
                            durationText = null,
                            thumbnailUrl = mediaItem.mediaMetadata.artworkUri.toString()
                        )
                    } ?: emptyList()
                }

                QuickPicksSource.Default -> {
                    val seeds = mutableListOf<Song>()

                    // 1. Add seeds from History
                    seeds.addAll(db.history(limit = 2, minPlayTimeMs = MIN_HISTORY_PLAY_TIME_MS).first())

                    // 2. Add seeds from Following
                    val followed = db.followedArtists().first()
                    if (followed.isNotEmpty()) {
                        followed.shuffled().take(2).forEach { artist ->
                            Innertube.artistPage(browseId = artist.id)?.getOrNull()?.songs?.firstOrNull()?.let { item ->
                                val mediaItem = item.asMediaItem
                                seeds.add(
                                    Song(
                                        id = mediaItem.mediaId,
                                        title = mediaItem.mediaMetadata.title.toString(),
                                        artistsText = mediaItem.mediaMetadata.artist.toString(),
                                        durationText = null,
                                        thumbnailUrl = mediaItem.mediaMetadata.artworkUri.toString()
                                    )
                                )
                            }
                        }
                    }

                    // 2.5 Add smart seeds from Piper's continuously learned profile
                    val piperSummary = PiperManager.profileSummary(limit = 5)
                    val existingIds = seeds.mapTo(mutableSetOf()) { it.id }
                    val trackSeedLimit = 3
                    piperSummary.topTracks.forEach { track ->
                        if (seeds.size < trackSeedLimit && track.key !in existingIds) {
                            val dbSong = db.getSong(track.key)
                            seeds.add(
                                dbSong ?: Song(
                                    id = track.key,
                                    title = track.name,
                                    artistsText = null,
                                    durationText = null,
                                    thumbnailUrl = null
                                )
                            )
                            existingIds.add(track.key)
                        }
                    }

                    // 2.6 Always reserve discovery/context/secondary-language seeds so Quick Picks reflects current time-of-day, recent search intent, and multi-language balance
                    val discoveryCandidates = buildList {
                        piperSummary.secondaryLanguageDiscoveryQuery?.let(::add)
                        piperSummary.topArtistsInCurrentContext.firstOrNull()?.name?.let(::add)
                        addAll(piperSummary.recentSearchQueries.take(1))
                        addAll(piperSummary.suggestedDiscoveryQueries)
                    }.distinct()
                    val targetSeedCount = 5
                    val queryLimit = (targetSeedCount - seeds.size).coerceIn(if (discoveryCandidates.isNotEmpty() && seeds.size < 4) 1 else 0, 2)
                    if (queryLimit > 0) {
                        for (query in discoveryCandidates.take(queryLimit)) {
                            val item = Innertube.searchPage(
                                query = query,
                                params = Innertube.SearchFilter.Song.value,
                                fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                            )?.getOrNull()?.items?.firstOrNull { it.key.isNotEmpty() && it.key !in existingIds }
                            if (item != null) {
                                val mediaItem = item.asMediaItem
                                seeds.add(
                                    Song(
                                        id = mediaItem.mediaId,
                                        title = mediaItem.mediaMetadata.title.toString(),
                                        artistsText = mediaItem.mediaMetadata.artist.toString(),
                                        durationText = null,
                                        thumbnailUrl = mediaItem.mediaMetadata.artworkUri.toString()
                                    )
                                )
                                existingIds.add(mediaItem.mediaId)
                            }
                        }
                    }

                    // Charts are only a fallback when there is no listening or following history.
                    if (seeds.isEmpty()) {
                        Innertube.charts()?.getOrNull()?.take(3)?.forEach { item ->
                            val mediaItem = item.asMediaItem
                            seeds.add(
                                Song(
                                    id = mediaItem.mediaId,
                                    title = mediaItem.mediaMetadata.title.toString(),
                                    artistsText = mediaItem.mediaMetadata.artist.toString(),
                                    durationText = null,
                                    thumbnailUrl = mediaItem.mediaMetadata.artworkUri.toString()
                                )
                            )
                        }
                    }
                    
                    if (seeds.isEmpty()) {
                        seeds.addAll(getSeedSongsFlow(quickPicksSource, 3).first())
                    }
                    
                    seeds.distinctBy { it.id }
                }
            }

            coroutineScope {
                val chartsDeferred = async {
                    runCatching { Innertube.charts()?.getOrNull() }.getOrNull()
                }

                val relatedDeferreds = seedSongs.map { song ->
                    async {
                        val videoId = if (song.id.startsWith("content://")) {
                            Innertube.searchPage(
                                query = listOfNotNull(song.title, song.artistsText).joinToString(" "),
                                params = Innertube.SearchFilter.Song.value,
                                fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                            )?.getOrNull()?.items?.firstOrNull { it.key.isNotEmpty() }?.key
                        } else {
                            song.id
                        }
                        videoId?.let { Innertube.relatedPage(videoId = it)?.getOrNull() }
                    }
                }

                val relatedResults = relatedDeferreds.mapNotNull { it.await() }
                
                var mergedPage = if (relatedResults.isNotEmpty()) {
                    Innertube.RelatedPage(
                        songs = interleave(relatedResults.map { it.songs ?: emptyList() }).take(100),
                        playlists = interleave(relatedResults.map { it.playlists ?: emptyList() }).take(25),
                        albums = interleave(relatedResults.map { it.albums ?: emptyList() })
                            .filterUniqueAlbums()
                            .take(25),
                        artists = interleave(relatedResults.map { it.artists ?: emptyList() })
                            .filterUniqueArtists()
                            .take(25)
                    )
                } else null

                if ((mergedPage == null || mergedPage.songs.isNullOrEmpty()) &&
                    quickPicksSource == QuickPicksSource.Default && seedSongs.isNotEmpty()) {
                    val searchedSongs = seedSongs.take(2).map { song ->
                        async {
                            val query = song.artistsText
                                ?.takeUnless { it.isBlank() || it == "<unknown>" }
                                ?: song.title
                            Innertube.searchPage(
                                query = query,
                                params = Innertube.SearchFilter.Song.value,
                                fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                            )?.getOrNull()?.items.orEmpty()
                        }
                    }.map { it.await() }
                    val seedIds = seedSongs.mapTo(mutableSetOf()) { it.id }
                    val songs = interleave(searchedSongs)
                        .filter { it.key.isNotEmpty() && it.key !in seedIds }
                        .take(80)
                    if (songs.isNotEmpty()) mergedPage = Innertube.RelatedPage(songs = songs)
                }

                if (mergedPage == null || mergedPage.songs.isNullOrEmpty()) {
                    chartsDeferred.await()?.shuffled()?.take(2)?.forEach { fallbackSong ->
                        val fallbackResult = Innertube.relatedPage(videoId = fallbackSong.key)?.getOrNull()
                        if (fallbackResult != null && !fallbackResult.songs.isNullOrEmpty()) {
                            mergedPage = fallbackResult
                            return@forEach
                        }
                    }
                }

                if (mergedPage == null || mergedPage.songs.isNullOrEmpty()) {
                    val globalFallbacks = listOf("fJ9rUzIMcZQ", "kJQP7kiw5Fk", "JGwWNGJdvx8")
                    for (videoId in globalFallbacks) {
                        val fallbackPage = Innertube.relatedPage(videoId = videoId)?.getOrNull()
                        if (!fallbackPage?.songs.isNullOrEmpty()) {
                            mergedPage = fallbackPage
                            break
                        }
                    }
                }

                if (mergedPage == null || mergedPage.songs.isNullOrEmpty()) {
                    val songs = Innertube.recommendations()?.getOrNull()
                    if (!songs.isNullOrEmpty()) {
                        mergedPage = Innertube.RelatedPage(songs = songs)
                    }
                }

                mergedPage = mergedPage?.let { page ->
                    val songs = page.songs
                    val rankedSongs = if (songs.isNullOrEmpty()) {
                        songs
                    } else {
                        PiperManager.rankQuickPicksSongs(songs, limit = 40, recordImpressions = true)
                    }
                    page.copy(
                        songs = rankedSongs,
                        albums = page.albums?.let { PiperManager.rankQuickPicksAlbums(it, limit = 15) },
                        artists = page.artists?.let { PiperManager.rankQuickPicksArtists(it, limit = 15) },
                        playlists = page.playlists?.let { PiperManager.rankQuickPicksPlaylists(it, limit = 15) }
                    )
                }

                val finalResult = mergedPage?.takeIf { !it.songs.isNullOrEmpty() }?.let { Result.success(it) }
                    ?: Result.failure(Exception("Failed to load Quick Picks"))

                finalResult.getOrNull()?.let {
                    if (isScreenCacheEnabled) {
                        saveToCache(cacheKey, it)
                    }
                }

                relatedPageResult = if (finalResult.isFailure && cached != null) {
                    Result.success(cached)
                } else {
                    finalResult
                }
            }
        }
    }
}
