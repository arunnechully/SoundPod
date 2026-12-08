package com.github.soundpod.viewmodels.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.innertube.Innertube
import com.github.innertube.models.NavigationEndpoint
import com.github.innertube.models.Thumbnail
import com.github.innertube.requests.artistPage
import com.github.innertube.requests.charts
import com.github.innertube.requests.itemsPage
import com.github.innertube.requests.relatedPage
import com.github.innertube.requests.recommendations
import com.github.innertube.requests.searchPage
import com.github.innertube.utils.from
import com.github.piper.PiperArtistTarget
import com.github.piper.ProfileMaturity
import com.github.piper.TimeBucket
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
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class QuickPickVibeChip(
    val id: String,
    val label: String,
    val searchQuery: String
)

data class TasteInsightsUiState(
    val maturity: ProfileMaturity,
    val totalInteractions: Long,
    val activeTimeBucket: TimeBucket,
    val topGenresAndMoods: List<String>,
    val topEras: List<Int>,
    val topArtistsForBucket: List<String>
)

class QuickPicksViewModel : ViewModel() {
    var relatedPageResult: Result<Innertube.RelatedPage?>? by mutableStateOf(null)
    var historySongs: List<Song> by mutableStateOf(emptyList())
    var rediscoverSongs: List<Song> by mutableStateOf(emptyList())
        private set
    var heavyRotationSongs: List<Song> by mutableStateOf(emptyList())
        private set
    var offlineMixSongs: List<Song> by mutableStateOf(emptyList())
        private set
    var quickPickReasons: Map<String, PiperManager.QuickPicksSongReason> by mutableStateOf(emptyMap())
        private set
    var vibeChips: List<QuickPickVibeChip> by mutableStateOf(emptyList())
        private set
    var selectedVibeId: String? by mutableStateOf(null)
        private set
    var activeVibeSongs: List<Innertube.SongItem>? by mutableStateOf(null)
        private set
    var isLoadingVibe: Boolean by mutableStateOf(false)
        private set
    var tasteInsights: TasteInsightsUiState? by mutableStateOf(null)
        private set
    var latestQualifiedPlaybackTimestamp: Long? by mutableStateOf(null)
        private set
    private var job: Job? = null
    private var rediscoverJob: Job? = null
    private var vibeJob: Job? = null
    private var insightsJob: Job? = null
    private val vibeSongsCache = mutableMapOf<String, List<Innertube.SongItem>>()

    companion object {
        private const val CACHE_EXPIRATION = 30 * 60 * 1000L
        private const val PERSISTENT_CACHE_PREFIX = "quick_picks_cache_v5_"
        private const val MIN_HISTORY_PLAY_TIME_MS = 30000L // 30 seconds
        private const val MIN_PIPER_GENERATED_SONGS = 15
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
                refreshRediscoverSongs()
                refreshTasteAndOfflineMix()
            }
        }
    }

    private fun refreshRediscoverSongs() {
        rediscoverJob?.cancel()
        rediscoverJob = viewModelScope.launch(Dispatchers.IO) {
            rediscoverSongs = PiperManager.recommendRediscoverSongs(limit = 20)
        }
    }

    fun refreshTasteAndOfflineMix() {
        insightsJob?.cancel()
        insightsJob = viewModelScope.launch(Dispatchers.IO) {
            heavyRotationSongs = PiperManager.recommendHeavyRotationSongs(limit = 20)
            offlineMixSongs = PiperManager.recommendOfflineMix(limit = 20)
            val summary = PiperManager.profileSummary(limit = 8)
            val primaryLang = summary.topLanguages.firstOrNull()?.name
            val genresAndMoods = summary.topGenresAndMoods
                .map { formatTagLabel(it.name) }
                .distinct()

            tasteInsights = TasteInsightsUiState(
                maturity = summary.maturity,
                totalInteractions = summary.totalInteractions,
                activeTimeBucket = summary.activeTimeBucket,
                topGenresAndMoods = genresAndMoods.take(6),
                topEras = summary.topEras.take(3),
                topArtistsForBucket = summary.topArtistsInCurrentContext.take(4).map { it.name }
            )

            val chips = buildList {
                summary.topGenresAndMoods.take(4).forEach { tag ->
                    val label = formatTagLabel(tag.name)
                    val query = listOfNotNull(primaryLang, tag.name, "songs").joinToString(" ")
                    add(QuickPickVibeChip(id = "tag_${tag.key}", label = label, searchQuery = query))
                }
                val topTag = summary.topGenresAndMoods.firstOrNull()?.name
                summary.topEras.take(2).forEach { decade ->
                    val label = "${decade}s"
                    val query = listOfNotNull("${decade}s", topTag ?: primaryLang, "songs").joinToString(" ")
                    add(QuickPickVibeChip(id = "era_$decade", label = label, searchQuery = query))
                }
            }.distinctBy { it.label.lowercase() }.take(6)

            vibeChips = chips
            if (selectedVibeId != null && chips.none { it.id == selectedVibeId }) {
                selectedVibeId = null
                activeVibeSongs = null
                isLoadingVibe = false
            }

            // Ensure cached Quick Picks songs also have reason badges populated
            val cachedSongs = relatedPageResult?.getOrNull()?.songs
            if (!cachedSongs.isNullOrEmpty() && quickPickReasons.isEmpty()) {
                val ranked = PiperManager.rankQuickPicksSongsWithReasons(
                    songs = cachedSongs,
                    limit = cachedSongs.size,
                    recordImpressions = false
                )
                quickPickReasons = ranked.reasonsBySongId
            }
        }
    }

    fun selectVibeChip(chipId: String?) {
        if (chipId == null || chipId == selectedVibeId) {
            vibeJob?.cancel()
            selectedVibeId = null
            activeVibeSongs = null
            isLoadingVibe = false
            return
        }
        val chip = vibeChips.firstOrNull { it.id == chipId } ?: return
        selectedVibeId = chipId

        vibeSongsCache[chipId]?.let { cached ->
            activeVibeSongs = cached
            isLoadingVibe = false
            return
        }

        vibeJob?.cancel()
        activeVibeSongs = null
        isLoadingVibe = true
        vibeJob = viewModelScope.launch(Dispatchers.IO) {
            val searched = Innertube.searchPage(
                query = chip.searchQuery,
                params = Innertube.SearchFilter.Song.value,
                fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
            )?.getOrNull()?.items.orEmpty()

            val pool = searched.distinctBy { it.key }
            if (pool.isNotEmpty()) {
                val ranked = PiperManager.rankQuickPicksSongsWithReasons(
                    songs = pool,
                    limit = 40,
                    recordImpressions = false
                )
                vibeSongsCache[chipId] = ranked.songs
                quickPickReasons = quickPickReasons + ranked.reasonsBySongId
                if (selectedVibeId == chipId) {
                    activeVibeSongs = ranked.songs
                }
            } else if (selectedVibeId == chipId) {
                activeVibeSongs = emptyList()
            }
            if (selectedVibeId == chipId) {
                isLoadingVibe = false
            }
        }
    }

    private fun formatTagLabel(raw: String): String =
        raw.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase() else ch.toString() }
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

    private fun Innertube.SongItem.withArtistFallback(target: PiperArtistTarget, browseId: String?): Innertube.SongItem {
        if (!authors.isNullOrEmpty()) return this
        val cleanName = target.name.trim().takeIf { it.isNotEmpty() } ?: return this
        return copy(
            authors = listOf(
                Innertube.Info(
                    name = cleanName,
                    endpoint = browseId?.let { NavigationEndpoint.Endpoint.Browse(browseId = it) }
                )
            )
        )
    }

    private fun Song.toInnertubeSongItem(): Innertube.SongItem {
        val parsedAuthors = artistsText
            ?.split(" • ", ",", "&", "feat.", "ft.", ignoreCase = true)
            ?.mapNotNull { raw ->
                raw.trim().takeIf { it.isNotEmpty() }?.let { name ->
                    Innertube.Info<NavigationEndpoint.Endpoint.Browse>(name = name, endpoint = null)
                }
            }
            ?.takeIf { it.isNotEmpty() }
        return Innertube.SongItem(
            info = Innertube.Info(
                name = title,
                endpoint = NavigationEndpoint.Endpoint.Watch(videoId = id)
            ),
            authors = parsedAuthors,
            album = null,
            durationText = durationText,
            thumbnail = thumbnailUrl?.takeIf { it.isNotBlank() }?.let { Thumbnail(url = it, height = null, width = null) }
        )
    }

    private suspend fun buildPiperGeneratedPage(): Innertube.RelatedPage? = coroutineScope {
        val plan = PiperManager.buildHomeCandidatePlan()
        if (plan.artistTargets.isEmpty() && plan.searchQueries.isEmpty() && plan.rediscoverTrackIds.isEmpty()) {
            return@coroutineScope null
        }

        val artistBundlesDeferred = plan.artistTargets.mapIndexed { index, target ->
            async {
                val resolvedBrowseId = target.browseId
                    ?.takeIf { it.isNotBlank() && !it.startsWith("local_artist:") }
                    ?: Innertube.searchPage(
                        query = target.name,
                        params = Innertube.SearchFilter.Artist.value,
                        fromMusicShelfRendererContent = Innertube.ArtistItem.Companion::from
                    )?.getOrNull()?.items?.firstOrNull()?.key?.takeIf { it.isNotBlank() }

                val page = resolvedBrowseId?.let { Innertube.artistPage(browseId = it)?.getOrNull() }
                val directSongs = if (page != null) {
                    val endpointSongs = if (index < 3) {
                        page.songsEndpoint?.browseId?.let { songsBrowseId ->
                            Innertube.itemsPage(
                                browseId = songsBrowseId,
                                params = page.songsEndpoint?.params,
                                fromMusicResponsiveListItemRenderer = Innertube.SongItem.Companion::from
                            )?.getOrNull()?.items.orEmpty()
                        }.orEmpty()
                    } else {
                        emptyList()
                    }
                    (page.songs.orEmpty() + endpointSongs)
                        .distinctBy { it.key }
                        .map { it.withArtistFallback(target, resolvedBrowseId) }
                } else {
                    emptyList()
                }

                val songs = if (directSongs.isNotEmpty()) {
                    directSongs
                } else {
                    Innertube.searchPage(
                        query = target.name,
                        params = Innertube.SearchFilter.Song.value,
                        fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                    )?.getOrNull()?.items.orEmpty().take(12)
                }
                page to songs
            }
        }

        val querySongsDeferred = plan.searchQueries.map { query ->
            async {
                Innertube.searchPage(
                    query = query,
                    params = Innertube.SearchFilter.Song.value,
                    fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                )?.getOrNull()?.items.orEmpty().take(15)
            }
        }

        val rediscoverSongsDeferred = async {
            plan.rediscoverTrackIds.mapNotNull { id ->
                db.getSong(id)
                    ?.takeIf { !it.id.startsWith("content://") && it.blacklistedAt == null }
                    ?.toInnertubeSongItem()
            }
        }

        val supplementalRelatedDeferred = plan.supplementSeedTrackIds
            .filter { !it.startsWith("content://") }
            .take(2)
            .map { seedId ->
                async { Innertube.relatedPage(videoId = seedId)?.getOrNull() }
            }

        val artistBundles = artistBundlesDeferred.awaitAll()
        val querySongLists = querySongsDeferred.awaitAll().filter { it.isNotEmpty() }
        val rediscoverSongs = rediscoverSongsDeferred.await()
        val supplementalPages = supplementalRelatedDeferred.awaitAll().filterNotNull()

        val artistPages = artistBundles.mapNotNull { it.first }
        val artistSongLists = artistBundles.map { it.second }.filter { it.isNotEmpty() }

        val piperPrimaryLists = buildList {
            addAll(artistSongLists)
            addAll(querySongLists)
            if (rediscoverSongs.isNotEmpty()) add(rediscoverSongs)
        }
        val piperSongs = interleave(piperPrimaryLists)
        val supplementalSongs = interleave(supplementalPages.map { it.songs ?: emptyList() })

        val mergedSongs = if (piperSongs.size < MIN_PIPER_GENERATED_SONGS) {
            (piperSongs + supplementalSongs).distinctBy { it.key }.take(100)
        } else {
            (piperSongs + supplementalSongs.take(15)).distinctBy { it.key }.take(100)
        }

        if (mergedSongs.isEmpty()) return@coroutineScope null

        val albums = (interleave(artistPages.map { (it.albums ?: emptyList()) + (it.singles ?: emptyList()) }) +
            interleave(supplementalPages.map { it.albums ?: emptyList() }))
            .filterUniqueAlbums()
            .take(25)
        PiperManager.cacheInnertubeAlbums(albums)
        val artists = (interleave(artistPages.map { it.relatedArtists ?: emptyList() }) +
            interleave(supplementalPages.map { it.artists ?: emptyList() }))
            .filterUniqueArtists()
            .take(25)
        val playlists = (interleave(artistPages.map { (it.playlists ?: emptyList()) + (it.featuredPlaylists ?: emptyList()) }) +
            interleave(supplementalPages.map { it.playlists ?: emptyList() }))
            .distinctBy { it.key }
            .take(25)

        Innertube.RelatedPage(
            songs = mergedSongs,
            playlists = playlists,
            albums = albums,
            artists = artists
        )
    }

    fun loadQuickPicks(quickPicksSource: QuickPicksSource, forceRefresh: Boolean = false) {
        if (quickPicksSource == QuickPicksSource.Default) {
            refreshRediscoverSongs()
            refreshTasteAndOfflineMix()
        } else {
            selectedVibeId = null
            activeVibeSongs = null
            isLoadingVibe = false
        }
        val isScreenCacheEnabled = appContext.preferences.getBoolean(isScreenCacheEnabledKey, true)
        val cacheKey = PERSISTENT_CACHE_PREFIX + quickPicksSource.name
        val cached = if (isScreenCacheEnabled) getCached(cacheKey) else null
        if (cached != null) {
            relatedPageResult = Result.success(cached)
            if (quickPickReasons.isEmpty() && !cached.songs.isNullOrEmpty()) {
                refreshTasteAndOfflineMix()
            }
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
            val usePiperCandidateGen = quickPicksSource == QuickPicksSource.Default &&
                PiperManager.hasEnoughDataForCandidateGeneration()

            var mergedPage: Innertube.RelatedPage? = if (usePiperCandidateGen) {
                buildPiperGeneratedPage()
            } else {
                null
            }

            if (mergedPage == null || (mergedPage.songs?.size ?: 0) < MIN_PIPER_GENERATED_SONGS) {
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
                    
                    val fallbackRelatedPage = if (relatedResults.isNotEmpty()) {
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

                    if (mergedPage == null) {
                        mergedPage = fallbackRelatedPage
                    } else if (fallbackRelatedPage != null) {
                        mergedPage = mergedPage.copy(
                            songs = (mergedPage.songs.orEmpty() + fallbackRelatedPage.songs.orEmpty())
                                .distinctBy { it.key }
                                .take(100),
                            playlists = (mergedPage.playlists.orEmpty() + fallbackRelatedPage.playlists.orEmpty())
                                .distinctBy { it.key }
                                .take(25),
                            albums = (mergedPage.albums.orEmpty() + fallbackRelatedPage.albums.orEmpty())
                                .filterUniqueAlbums()
                                .take(25),
                            artists = (mergedPage.artists.orEmpty() + fallbackRelatedPage.artists.orEmpty())
                                .filterUniqueArtists()
                                .take(25)
                        )
                    }

                    if (mergedPage?.songs.isNullOrEmpty() &&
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

                    if (mergedPage?.songs.isNullOrEmpty()) {
                        chartsDeferred.await()?.shuffled()?.take(2)?.forEach { fallbackSong ->
                            val fallbackResult = Innertube.relatedPage(videoId = fallbackSong.key)?.getOrNull()
                            if (fallbackResult != null && !fallbackResult.songs.isNullOrEmpty()) {
                                mergedPage = fallbackResult
                                return@forEach
                            }
                        }
                    }

                    if (mergedPage?.songs.isNullOrEmpty()) {
                        val globalFallbacks = listOf("fJ9rUzIMcZQ", "kJQP7kiw5Fk", "JGwWNGJdvx8")
                        for (videoId in globalFallbacks) {
                            val fallbackPage = Innertube.relatedPage(videoId = videoId)?.getOrNull()
                            if (!fallbackPage?.songs.isNullOrEmpty()) {
                                mergedPage = fallbackPage
                                break
                            }
                        }
                    }

                    if (mergedPage?.songs.isNullOrEmpty()) {
                        val songs = Innertube.recommendations()?.getOrNull()
                        if (!songs.isNullOrEmpty()) {
                            mergedPage = Innertube.RelatedPage(songs = songs)
                        }
                    }
                }
            }

            mergedPage = mergedPage?.let { page ->
                val songs = page.songs
                val rankedResult = if (songs.isNullOrEmpty()) {
                    null
                } else {
                    PiperManager.rankQuickPicksSongsWithReasons(songs, limit = 40, recordImpressions = true)
                }
                if (rankedResult != null) {
                    quickPickReasons = quickPickReasons + rankedResult.reasonsBySongId
                }
                page.copy(
                    songs = rankedResult?.songs ?: songs,
                    albums = page.albums?.let { PiperManager.rankQuickPicksAlbums(it, limit = 15) },
                    artists = page.artists?.let { PiperManager.rankQuickPicksArtists(it, limit = 15) },
                    playlists = page.playlists?.let { PiperManager.rankQuickPicksPlaylists(it, limit = 15) }
                )
            }

            if (quickPicksSource == QuickPicksSource.Default) {
                vibeSongsCache.clear()
                refreshTasteAndOfflineMix()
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
