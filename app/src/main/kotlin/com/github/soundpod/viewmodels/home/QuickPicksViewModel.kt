package com.github.soundpod.viewmodels.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.innertube.Innertube
import com.github.innertube.requests.HomeChip
import com.github.innertube.requests.HomePage
import com.github.innertube.requests.artistPage
import com.github.innertube.requests.charts
import com.github.innertube.requests.homePage
import com.github.innertube.requests.musicHomePage
import com.github.innertube.requests.musicHomePageContinuation
import com.github.innertube.requests.recommendations
import com.github.innertube.requests.relatedPage
import com.github.innertube.requests.searchPage
import com.github.innertube.utils.from
import com.github.soundpod.R
import com.github.soundpod.appContext
import com.github.soundpod.db
import com.github.soundpod.enums.QuickPicksSource
import com.github.soundpod.models.Song
import com.github.soundpod.service.YouTubeSessionManager
import com.github.soundpod.utils.ScreenCache
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.filterUniqueAlbums
import com.github.soundpod.utils.filterUniqueArtists
import com.github.soundpod.utils.isScreenCacheEnabledKey
import com.github.soundpod.utils.preferences
import com.github.soundpod.utils.quickPicksCustomGenreKey
import com.github.soundpod.utils.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class QuickPicksViewModel : ViewModel() {
    var relatedPageResult: Result<Innertube.RelatedPage?>? by mutableStateOf(null)
    var homePage: HomePage? by mutableStateOf(null)
        private set
    var homeError: Throwable? by mutableStateOf(null)
        private set
    var isHomeLoadingMore: Boolean by mutableStateOf(false)
        private set
    var isHomeRefreshing: Boolean by mutableStateOf(false)
        private set
    var selectedHomeChipParams: String? by mutableStateOf(null)
        private set
    var availableHomeChips: List<HomeChip> by mutableStateOf(emptyList())
        private set
    var historySongs: List<Song> by mutableStateOf(emptyList())
    var latestQualifiedPlaybackTimestamp: Long? by mutableStateOf(null)
        private set
    private var job: Job? = null
    private var homeJob: Job? = null
    private var homeContinuationJob: Job? = null
    private var homeLoadedForAuthRevision: Int = -1
    private var lastHomeFailureAtMs: Long = 0L
    private var lastHomeSuccessAtMs: Long = 0L

    companion object {
        private const val CACHE_EXPIRATION = 30 * 60 * 1000L
        private const val YTM_HOME_CACHE_EXPIRATION = 4 * 60 * 60 * 1000L
        private const val YTM_HOME_RETRY_COOLDOWN_MS = 5 * 60 * 1000L
        private const val PERSISTENT_CACHE_PREFIX = "quick_picks_cache_v5_"
        private const val YTM_HOME_CACHE_KEY = "ytm_home_page_v4"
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

    private suspend fun buildInnertubeDefaultPage(quickPicksSource: QuickPicksSource): Innertube.RelatedPage? {
        if (quickPicksSource == QuickPicksSource.Default && Innertube.isLoggedIn) {
            val personalizedHome = Innertube.homePage()?.getOrNull()
            if (personalizedHome != null && !personalizedHome.songs.isNullOrEmpty()) {
                return personalizedHome
            }
        }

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
                seeds.addAll(db.history(limit = 2, minPlayTimeMs = MIN_HISTORY_PLAY_TIME_MS).first())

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

        return coroutineScope {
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
            var page = if (relatedResults.isNotEmpty()) {
                Innertube.RelatedPage(
                    songs = interleave(relatedResults.map { it.songs ?: emptyList() }).take(24),
                    playlists = interleave(relatedResults.map { it.playlists ?: emptyList() }).take(25),
                    albums = interleave(relatedResults.map { it.albums ?: emptyList() })
                        .filterUniqueAlbums()
                        .take(25),
                    artists = interleave(relatedResults.map { it.artists ?: emptyList() })
                        .filterUniqueArtists()
                        .take(25)
                )
            } else null

            if (page?.songs.isNullOrEmpty() &&
                quickPicksSource == QuickPicksSource.Default && seedSongs.isNotEmpty()
            ) {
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
                }.awaitAll()
                val seedIds = seedSongs.mapTo(mutableSetOf()) { it.id }
                val songs = interleave(searchedSongs)
                    .filter { it.key.isNotEmpty() && it.key !in seedIds }
                    .take(24)
                if (songs.isNotEmpty()) page = Innertube.RelatedPage(songs = songs)
            }

            if (page?.songs.isNullOrEmpty()) {
                chartsDeferred.await()?.shuffled()?.take(2)?.forEach { fallbackSong ->
                    val fallbackResult = Innertube.relatedPage(videoId = fallbackSong.key)?.getOrNull()
                    if (fallbackResult != null && !fallbackResult.songs.isNullOrEmpty()) {
                        page = fallbackResult
                        return@forEach
                    }
                }
            }

            if (page?.songs.isNullOrEmpty()) {
                val globalFallbacks = listOf("fJ9rUzIMcZQ", "kJQP7kiw5Fk", "JGwWNGJdvx8")
                for (videoId in globalFallbacks) {
                    val fallbackPage = Innertube.relatedPage(videoId = videoId)?.getOrNull()
                    if (!fallbackPage?.songs.isNullOrEmpty()) {
                        page = fallbackPage
                        break
                    }
                }
            }

            if (page?.songs.isNullOrEmpty()) {
                val songs = Innertube.recommendations()?.getOrNull()
                if (!songs.isNullOrEmpty()) {
                    page = Innertube.RelatedPage(songs = songs)
                }
            }
            page
        }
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
            !ScreenCache.isExpired(cacheKey, CACHE_EXPIRATION) && cacheIncludesPlayback
        ) {
            return
        }

        job?.cancel()
        job = viewModelScope.launch(Dispatchers.IO) {
            val page = buildInnertubeDefaultPage(quickPicksSource)
            val finalResult = page?.takeIf { !it.songs.isNullOrEmpty() }?.let { Result.success(it) }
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

    fun loadYouTubeHome(
        forceRefresh: Boolean = false,
        chipParams: String? = selectedHomeChipParams,
        isPullToRefresh: Boolean = false,
    ) {
        val isScreenCacheEnabled = appContext.preferences.getBoolean(isScreenCacheEnabledKey, true)
        val isDefaultUnfiltered = chipParams == null
        val currentAuthRevision = YouTubeSessionManager.authState.value.authRevision
        val authChanged = homeLoadedForAuthRevision != currentAuthRevision
        val now = System.currentTimeMillis()

        if (isDefaultUnfiltered && !isPullToRefresh) {
            val hasFreshCache = if (isScreenCacheEnabled) {
                ScreenCache.getTimestamp(YTM_HOME_CACHE_KEY) > 0L &&
                        !ScreenCache.isExpired(YTM_HOME_CACHE_KEY, YTM_HOME_CACHE_EXPIRATION)
            } else {
                lastHomeSuccessAtMs > 0L &&
                        now - lastHomeSuccessAtMs <= YTM_HOME_CACHE_EXPIRATION
            }

            if (!authChanged && homePage != null) {
                if (!forceRefresh && hasFreshCache) {
                    homeError = null
                    return
                }
            } else if (isScreenCacheEnabled) {
                val cached = ScreenCache.load<HomePage>(YTM_HOME_CACHE_KEY)
                if (cached != null) {
                    homePage = cached
                    homeLoadedForAuthRevision = currentAuthRevision
                    if (cached.chips.isNotEmpty()) availableHomeChips = cached.chips
                    homeError = null
                    if (!forceRefresh && hasFreshCache) {
                        return
                    }
                } else if (authChanged) {
                    homePage = null
                }
            } else if (authChanged) {
                homePage = null
            }

            if (!forceRefresh && !authChanged && homeJob?.isActive == true) {
                return
            }

            if (!forceRefresh &&
                homePage != null &&
                lastHomeFailureAtMs > 0L &&
                now - lastHomeFailureAtMs < YTM_HOME_RETRY_COOLDOWN_MS
            ) {
                return
            }
        }

        homeContinuationJob?.cancel()
        homeJob?.cancel()
        homeLoadedForAuthRevision = currentAuthRevision
        isHomeLoadingMore = false
        if (isPullToRefresh) isHomeRefreshing = true
        homeError = null

        homeJob = viewModelScope.launch(Dispatchers.IO) {
            val result = Innertube.musicHomePage(params = chipParams)
            val fetched = result?.getOrNull()
            if (fetched != null && fetched.sections.isNotEmpty()) {
                val resolvedChips = if (fetched.chips.isNotEmpty()) {
                    fetched.chips.also { if (isDefaultUnfiltered) availableHomeChips = it }
                } else {
                    availableHomeChips
                }
                val normalized = fetched.copy(chips = resolvedChips)
                android.util.Log.d(
                    "SoundPod-YouTubeHome",
                    "Loaded shelves: " + normalized.sections.joinToString(" | ") { "${it.title}(grid=${it.isSongGrid},n=${it.items.size})" }
                )
                homePage = normalized
                homeError = null
                lastHomeSuccessAtMs = System.currentTimeMillis()
                lastHomeFailureAtMs = 0L
                if (isDefaultUnfiltered && isScreenCacheEnabled) {
                    ScreenCache.save(YTM_HOME_CACHE_KEY, normalized)
                }
            } else {
                val err = result?.exceptionOrNull() ?: Exception("Empty home response")
                lastHomeFailureAtMs = System.currentTimeMillis()
                android.util.Log.e(
                    "SoundPod-YouTubeHome",
                    "Failed to load home page (params=$chipParams)",
                    err
                )
                if (isDefaultUnfiltered && homePage == null && isScreenCacheEnabled) {
                    val cached = ScreenCache.load<HomePage>(YTM_HOME_CACHE_KEY)
                    if (cached != null && cached.sections.isNotEmpty()) {
                        homePage = cached
                        if (cached.chips.isNotEmpty()) availableHomeChips = cached.chips
                    }
                }
                val hasContent = homePage?.sections?.isNotEmpty() == true
                if (!hasContent || chipParams != null) {
                    homeError = err
                } else if (isPullToRefresh) {
                    val messageRes =
                        if (err is IOException) R.string.network_error else R.string.home_error
                    withContext(Dispatchers.Main) {
                        appContext.toast(appContext.getString(messageRes))
                    }
                }
            }
            isHomeRefreshing = false
        }
    }

    fun selectHomeChip(params: String?) {
        val nextParams = if (params == selectedHomeChipParams) null else params
        selectedHomeChipParams = nextParams
        homePage = null
        loadYouTubeHome(forceRefresh = true, chipParams = nextParams)
    }

    fun refreshYouTubeHome() {
        loadYouTubeHome(
            forceRefresh = true,
            chipParams = selectedHomeChipParams,
            isPullToRefresh = true
        )
    }

    fun loadMoreYouTubeHome() {
        val current = homePage ?: return
        val continuation = current.continuation ?: return
        if (isHomeLoadingMore || homeContinuationJob?.isActive == true) return

        isHomeLoadingMore = true
        homeContinuationJob = viewModelScope.launch(Dispatchers.IO) {
            val nextPage = Innertube.musicHomePageContinuation(continuation)?.getOrNull()
            if (nextPage != null) {
                val existingFingerprints = current.sections.mapTo(mutableSetOf()) { section ->
                    "${section.title}|${section.strapline.orEmpty()}|${section.items.firstOrNull()?.id.orEmpty()}"
                }
                val uniqueNewSections = nextPage.sections.filter { section ->
                    val fp =
                        "${section.title}|${section.strapline.orEmpty()}|${section.items.firstOrNull()?.id.orEmpty()}"
                    existingFingerprints.add(fp)
                }
                homePage = current.copy(
                    sections = current.sections + uniqueNewSections,
                    continuation = nextPage.continuation,
                )
            } else {
                homePage = current.copy(continuation = null)
            }
            isHomeLoadingMore = false
        }
    }

    fun resetYouTubeHomeState() {
        homeContinuationJob?.cancel()
        homeJob?.cancel()
        homePage = null
        homeError = null
        isHomeLoadingMore = false
        isHomeRefreshing = false
        selectedHomeChipParams = null
        availableHomeChips = emptyList()
        homeLoadedForAuthRevision = -1
        lastHomeFailureAtMs = 0L
        lastHomeSuccessAtMs = 0L
    }
}
