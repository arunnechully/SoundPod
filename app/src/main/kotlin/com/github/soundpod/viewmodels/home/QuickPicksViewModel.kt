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
import com.github.piper.PiperLearningPhase
import com.github.piper.SuggestionSource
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
import kotlin.math.roundToInt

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
    var latestQualifiedPlaybackTimestamp: Long? by mutableStateOf(null)
        private set
    private var job: Job? = null
    private var rediscoverJob: Job? = null
    private var mixRefreshJob: Job? = null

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
                refreshMixAndReasons()
            }
        }
    }

    private fun refreshRediscoverSongs() {
        rediscoverJob?.cancel()
        rediscoverJob = viewModelScope.launch(Dispatchers.IO) {
            rediscoverSongs = PiperManager.recommendRediscoverSongs(limit = 20)
        }
    }

    fun refreshMixAndReasons() {
        mixRefreshJob?.cancel()
        mixRefreshJob = viewModelScope.launch(Dispatchers.IO) {
            heavyRotationSongs = PiperManager.recommendHeavyRotationSongs(limit = 20)
            offlineMixSongs = PiperManager.recommendOfflineMix(limit = 20)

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

    private fun <T : Innertube.Item> interleaveByShare(
        piperItems: List<T>,
        innertubeItems: List<T>,
        piperShare: Double,
        limit: Int
    ): List<T> {
        if (piperItems.isEmpty()) return innertubeItems.take(limit)
        if (innertubeItems.isEmpty()) return piperItems.take(limit)

        val totalPool = (piperItems.size + innertubeItems.size).coerceAtMost(limit)
        val targetPiperCount = (totalPool * piperShare).roundToInt().coerceIn(0, piperItems.size)
        val result = ArrayList<T>(totalPool)
        val seenKeys = HashSet<String>(totalPool)
        var pIdx = 0
        var iIdx = 0
        var pPicked = 0

        for (slot in 0 until totalPool) {
            val desiredPiperSoFar = ((slot + 1) * piperShare).roundToInt()
            val pickPiper = pPicked < targetPiperCount && pIdx < piperItems.size &&
                (pPicked < desiredPiperSoFar || iIdx >= innertubeItems.size)

            val candidate = if (pickPiper) {
                pPicked++
                piperItems[pIdx++]
            } else if (iIdx < innertubeItems.size) {
                innertubeItems[iIdx++]
            } else if (pIdx < piperItems.size) {
                pPicked++
                piperItems[pIdx++]
            } else {
                break
            }

            if (seenKeys.add(candidate.key)) {
                result.add(candidate)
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

    /**
     * Generates songs, albums, and artists purely via Piper plans + Innertube catalog/search
     * (artistPage, itemsPage, searchPage) and local history. Playlists can still be fetched from
     * Innertube across all phases.
     */
    private suspend fun buildPiperGeneratedPage(): Innertube.RelatedPage? = coroutineScope {
        val plan = PiperManager.buildHomeCandidatePlan()
        val albumPlan = PiperManager.buildHomeAlbumCandidatePlan()
        val artistPlan = PiperManager.buildHomeArtistCandidatePlan()
        if (plan.artistTargets.isEmpty() && plan.searchQueries.isEmpty() && plan.rediscoverTrackIds.isEmpty()) {
            return@coroutineScope null
        }

        val combinedTargets = (plan.artistTargets + albumPlan.artistTargets + artistPlan.seedArtistTargets)
            .distinctBy { it.name.trim().lowercase() }
            .take(6)

        val artistBundlesDeferred = combinedTargets.mapIndexed { index, target ->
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

        val albumSearchDeferred = albumPlan.searchQueries.take(3).map { query ->
            async {
                Innertube.searchPage(
                    query = query,
                    params = Innertube.SearchFilter.Album.value,
                    fromMusicShelfRendererContent = Innertube.AlbumItem.Companion::from
                )?.getOrNull()?.items.orEmpty().take(8)
            }
        }

        val artistSearchDeferred = artistPlan.searchQueries.take(3).map { query ->
            async {
                Innertube.searchPage(
                    query = query,
                    params = Innertube.SearchFilter.Artist.value,
                    fromMusicShelfRendererContent = Innertube.ArtistItem.Companion::from
                )?.getOrNull()?.items.orEmpty().take(8)
            }
        }

        // Playlists may still be fetched from Innertube even after full Piper takeover.
        val playlistSearchDeferred = (plan.searchQueries.take(2).ifEmpty { listOf("music mix") }).map { query ->
            async {
                Innertube.searchPage(
                    query = query,
                    params = Innertube.SearchFilter.CommunityPlaylist.value,
                    fromMusicShelfRendererContent = Innertube.PlaylistItem.Companion::from
                )?.getOrNull()?.items.orEmpty().take(10)
            }
        }

        val rediscoverSongsDeferred = async {
            plan.rediscoverTrackIds.mapNotNull { id ->
                db.getSong(id)
                    ?.takeIf { !it.id.startsWith("content://") && it.blacklistedAt == null }
                    ?.toInnertubeSongItem()
            }
        }

        val artistBundles = artistBundlesDeferred.awaitAll()
        val querySongLists = querySongsDeferred.awaitAll().filter { it.isNotEmpty() }
        val searchedAlbums = albumSearchDeferred.awaitAll().flatten()
        val searchedArtists = artistSearchDeferred.awaitAll().flatten()
        val searchedPlaylists = playlistSearchDeferred.awaitAll().flatten()
        val rediscoverSongs = rediscoverSongsDeferred.await()

        val artistPages = artistBundles.mapNotNull { it.first }
        val artistSongLists = artistBundles.map { it.second }.filter { it.isNotEmpty() }

        val piperPrimaryLists = buildList {
            addAll(artistSongLists)
            addAll(querySongLists)
            if (rediscoverSongs.isNotEmpty()) add(rediscoverSongs)
        }
        var mergedSongs = interleave(piperPrimaryLists)
            .distinctBy { it.key }
            .take(100)

        if (mergedSongs.size < MIN_PIPER_GENERATED_SONGS) {
            val localBackup = db.getAllSongs()
                .filter { !it.id.startsWith("content://") && it.blacklistedAt == null }
            val localRecs = PiperManager.recommendLocalSongs(localBackup, limit = 30)
                .map { it.toInnertubeSongItem() }
            if (localRecs.isNotEmpty()) {
                mergedSongs = (mergedSongs + localRecs).distinctBy { it.key }.take(100)
            }
        }

        if (mergedSongs.isEmpty()) return@coroutineScope null

        val albums = (interleave(artistPages.map { (it.albums ?: emptyList()) + (it.singles ?: emptyList()) }) +
            searchedAlbums)
            .filterUniqueAlbums()
            .take(25)
        PiperManager.cacheInnertubeAlbums(albums)

        val artists = (interleave(artistPages.map { it.relatedArtists ?: emptyList() }) +
            searchedArtists)
            .filterUniqueArtists()
            .take(25)

        val playlists = (interleave(artistPages.map { (it.playlists ?: emptyList()) + (it.featuredPlaylists ?: emptyList()) }) +
            searchedPlaylists)
            .distinctBy { it.key }
            .take(25)

        Innertube.RelatedPage(
            songs = mergedSongs,
            playlists = playlists,
            albums = albums,
            artists = artists
        )
    }

    private suspend fun buildInnertubeDefaultPage(quickPicksSource: QuickPicksSource): Innertube.RelatedPage? {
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
                }.map { it.await() }
                val seedIds = seedSongs.mapTo(mutableSetOf()) { it.id }
                val songs = interleave(searchedSongs)
                    .filter { it.key.isNotEmpty() && it.key !in seedIds }
                    .take(80)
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
        if (quickPicksSource == QuickPicksSource.Default) {
            refreshRediscoverSongs()
            refreshMixAndReasons()
        }
        val isScreenCacheEnabled = appContext.preferences.getBoolean(isScreenCacheEnabledKey, true)
        val cacheKey = PERSISTENT_CACHE_PREFIX + quickPicksSource.name
        val cached = if (isScreenCacheEnabled) getCached(cacheKey) else null
        if (cached != null) {
            relatedPageResult = Result.success(cached)
            if (quickPickReasons.isEmpty() && !cached.songs.isNullOrEmpty()) {
                refreshMixAndReasons()
            }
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
            val takeover = PiperManager.takeoverStatus()
            val phase = if (quickPicksSource == QuickPicksSource.Custom) {
                PiperLearningPhase.OBSERVING_INNERTUBE
            } else {
                takeover.phase
            }

            var finalSongs: List<Innertube.SongItem> = emptyList()
            var finalAlbums: List<Innertube.AlbumItem> = emptyList()
            var finalArtists: List<Innertube.ArtistItem> = emptyList()
            var finalPlaylists: List<Innertube.PlaylistItem> = emptyList()

            val songSourceMap = HashMap<String, SuggestionSource>()
            val albumSourceMap = HashMap<String, SuggestionSource>()
            val artistSourceMap = HashMap<String, SuggestionSource>()

            when (phase) {
                PiperLearningPhase.OBSERVING_INNERTUBE -> {
                    val innertubePage = buildInnertubeDefaultPage(quickPicksSource)
                    if (innertubePage != null) {
                        val rawSongs = innertubePage.songs.orEmpty()
                        rawSongs.forEach { songSourceMap[it.key] = SuggestionSource.INNERTUBE }
                        val rankedResult = PiperManager.rankQuickPicksSongsWithReasons(
                            songs = rawSongs,
                            limit = 40,
                            recordImpressions = true,
                            sourceBySongId = songSourceMap
                        )
                        quickPickReasons = quickPickReasons + rankedResult.reasonsBySongId
                        finalSongs = rankedResult.songs

                        val rawAlbums = innertubePage.albums.orEmpty()
                        rawAlbums.forEach { albumSourceMap[it.key] = SuggestionSource.INNERTUBE }
                        finalAlbums = PiperManager.rankQuickPicksAlbums(rawAlbums, limit = 15)

                        val rawArtists = innertubePage.artists.orEmpty()
                        rawArtists.forEach { artistSourceMap[it.key] = SuggestionSource.INNERTUBE }
                        finalArtists = PiperManager.rankQuickPicksArtists(rawArtists, limit = 15)

                        finalPlaylists = PiperManager.rankQuickPicksPlaylists(innertubePage.playlists.orEmpty(), limit = 15)

                        PiperManager.recordImpressions(
                            albums = finalAlbums.take(6),
                            artists = finalArtists.take(6),
                            playlists = finalPlaylists.take(6),
                            source = SuggestionSource.INNERTUBE
                        )
                    }
                }

                PiperLearningPhase.PIPER_CONTROLLED -> {
                    val piperPage = buildPiperGeneratedPage()
                    if (piperPage != null) {
                        val rawSongs = piperPage.songs.orEmpty()
                        rawSongs.forEach { songSourceMap[it.key] = SuggestionSource.PIPER }
                        val rankedResult = PiperManager.rankQuickPicksSongsWithReasons(
                            songs = rawSongs,
                            limit = 40,
                            recordImpressions = true,
                            sourceBySongId = songSourceMap
                        )
                        quickPickReasons = quickPickReasons + rankedResult.reasonsBySongId
                        finalSongs = rankedResult.songs

                        val rawAlbums = piperPage.albums.orEmpty()
                        rawAlbums.forEach { albumSourceMap[it.key] = SuggestionSource.PIPER }
                        finalAlbums = PiperManager.rankQuickPicksAlbums(rawAlbums, limit = 15)

                        val rawArtists = piperPage.artists.orEmpty()
                        rawArtists.forEach { artistSourceMap[it.key] = SuggestionSource.PIPER }
                        finalArtists = PiperManager.rankQuickPicksArtists(rawArtists, limit = 15)

                        // Playlists may still be sourced from Innertube.
                        finalPlaylists = PiperManager.rankQuickPicksPlaylists(piperPage.playlists.orEmpty(), limit = 15)

                        PiperManager.recordImpressions(
                            albums = finalAlbums.take(6),
                            artists = finalArtists.take(6),
                            source = SuggestionSource.PIPER
                        )
                        if (finalPlaylists.isNotEmpty()) {
                            PiperManager.recordImpressions(
                                playlists = finalPlaylists.take(6),
                                source = SuggestionSource.INNERTUBE
                            )
                        }
                    }
                }

                PiperLearningPhase.HYBRID_BLENDING -> {
                    val (piperPage, innertubePage) = coroutineScope {
                        val p = async { buildPiperGeneratedPage() }
                        val i = async { buildInnertubeDefaultPage(quickPicksSource) }
                        p.await() to i.await()
                    }

                    val pSongs = piperPage?.songs.orEmpty()
                    val iSongs = innertubePage?.songs.orEmpty()
                    pSongs.forEach { songSourceMap[it.key] = SuggestionSource.PIPER }
                    iSongs.forEach { songSourceMap.putIfAbsent(it.key, SuggestionSource.INNERTUBE) }

                    val rankedPiperSongs = if (pSongs.isNotEmpty()) {
                        PiperManager.rankQuickPicksSongsWithReasons(pSongs, limit = 40, recordImpressions = false, sourceBySongId = songSourceMap)
                    } else null
                    val rankedInnertubeSongs = if (iSongs.isNotEmpty()) {
                        PiperManager.rankQuickPicksSongsWithReasons(iSongs, limit = 40, recordImpressions = false, sourceBySongId = songSourceMap)
                    } else null

                    rankedPiperSongs?.let { quickPickReasons = quickPickReasons + it.reasonsBySongId }
                    rankedInnertubeSongs?.let { quickPickReasons = quickPickReasons + it.reasonsBySongId }

                    finalSongs = interleaveByShare(
                        piperItems = rankedPiperSongs?.songs.orEmpty(),
                        innertubeItems = rankedInnertubeSongs?.songs.orEmpty(),
                        piperShare = takeover.piperShare,
                        limit = 40
                    )

                    val pAlbums = PiperManager.rankQuickPicksAlbums(piperPage?.albums.orEmpty(), limit = 15)
                    val iAlbums = PiperManager.rankQuickPicksAlbums(innertubePage?.albums.orEmpty(), limit = 15)
                    pAlbums.forEach { albumSourceMap[it.key] = SuggestionSource.PIPER }
                    iAlbums.forEach { albumSourceMap.putIfAbsent(it.key, SuggestionSource.INNERTUBE) }
                    finalAlbums = interleaveByShare(pAlbums, iAlbums, takeover.piperShare, 15).filterUniqueAlbums()

                    val pArtists = PiperManager.rankQuickPicksArtists(piperPage?.artists.orEmpty(), limit = 15)
                    val iArtists = PiperManager.rankQuickPicksArtists(innertubePage?.artists.orEmpty(), limit = 15)
                    pArtists.forEach { artistSourceMap[it.key] = SuggestionSource.PIPER }
                    iArtists.forEach { artistSourceMap.putIfAbsent(it.key, SuggestionSource.INNERTUBE) }
                    finalArtists = interleaveByShare(pArtists, iArtists, takeover.piperShare, 15).filterUniqueArtists()

                    val mergedPlaylists = (innertubePage?.playlists.orEmpty() + piperPage?.playlists.orEmpty())
                        .distinctBy { it.key }
                    finalPlaylists = PiperManager.rankQuickPicksPlaylists(mergedPlaylists, limit = 15)

                    // Record split impressions for visible slots
                    val visibleSongsBySource = finalSongs.take(8).groupBy { songSourceMap[it.key] ?: SuggestionSource.UNKNOWN }
                    val visibleAlbumsBySource = finalAlbums.take(6).groupBy { albumSourceMap[it.key] ?: SuggestionSource.UNKNOWN }
                    val visibleArtistsBySource = finalArtists.take(6).groupBy { artistSourceMap[it.key] ?: SuggestionSource.UNKNOWN }
                    for (src in listOf(SuggestionSource.PIPER, SuggestionSource.INNERTUBE)) {
                        PiperManager.recordImpressions(
                            songs = visibleSongsBySource[src].orEmpty(),
                            albums = visibleAlbumsBySource[src].orEmpty(),
                            artists = visibleArtistsBySource[src].orEmpty(),
                            playlists = if (src == SuggestionSource.INNERTUBE) finalPlaylists.take(6) else emptyList(),
                            source = src
                        )
                    }
                }
            }

            val mergedPage = if (finalSongs.isNotEmpty() || finalAlbums.isNotEmpty() || finalArtists.isNotEmpty() || finalPlaylists.isNotEmpty()) {
                Innertube.RelatedPage(
                    songs = finalSongs,
                    playlists = finalPlaylists,
                    albums = finalAlbums,
                    artists = finalArtists
                )
            } else null

            if (quickPicksSource == QuickPicksSource.Default) {
                refreshMixAndReasons()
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

