package com.github.soundpod.service

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.github.innertube.Innertube
import com.github.innertube.models.NavigationEndpoint
import com.github.innertube.requests.artistPage
import com.github.innertube.requests.relatedPage
import com.github.innertube.requests.searchPage
import com.github.innertube.requests.song
import com.github.innertube.utils.from
import com.github.piper.PiperLearningPhase
import com.github.piper.PiperTakeoverStatus
import com.github.piper.RecommendationMode
import com.github.piper.SuggestionSource
import com.github.soundpod.appContext
import com.github.soundpod.db
import com.github.soundpod.piper.PiperManager
import com.github.soundpod.utils.YouTubeRadio
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.forcePlayFromBeginning
import com.github.soundpod.utils.isPiperSuggested
import com.github.soundpod.utils.isRadioQueued
import com.github.soundpod.utils.isUserQueued
import com.github.soundpod.utils.markPiperSuggested
import com.github.soundpod.utils.markRadioQueued
import com.github.soundpod.utils.preferences
import com.github.soundpod.utils.radioActiveKey
import com.github.soundpod.utils.withSuggestionSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class YouTubeRadioManager(
    private val player: ExoPlayer,
    private val coroutineScope: CoroutineScope
) {
    private var radio: YouTubeRadio? = null
    private var radioJob: Job? = null
    private var refreshJob: Job? = null
    private var nextBatchJob: Job? = null
    private var autoQueueJob: Job? = null
    private var isRadioActive: Boolean = appContext.preferences.getBoolean(radioActiveKey, false)
    private var lastSeenMediaIndex: Int = -1
    private var activeInitialSeedId: String? = null
    private val sessionPlayedIds = ArrayDeque<String>(MAX_SESSION_HISTORY)

    var isLoadingRadio by mutableStateOf(false)
        private set

    fun setupRadio(
        endpoint: NavigationEndpoint.Endpoint.Watch?,
        title: String? = null,
        artist: String? = null
    ) = startRadio(endpoint, true, title, artist)

    fun playRadio(
        endpoint: NavigationEndpoint.Endpoint.Watch?,
        title: String? = null,
        artist: String? = null
    ) = startRadio(endpoint, false, title, artist)

    private fun setRadioActive(active: Boolean) {
        isRadioActive = active
        appContext.preferences.edit { putBoolean(radioActiveKey, active) }
    }

    private fun recordSessionPlayed(mediaId: String?) {
        val clean = mediaId?.trim().takeIf { !it.isNullOrEmpty() } ?: return
        sessionPlayedIds.remove(clean)
        sessionPlayedIds.addLast(clean)
        while (sessionPlayedIds.size > MAX_SESSION_HISTORY) {
            sessionPlayedIds.removeFirst()
        }
    }

    private fun startRadio(
        endpoint: NavigationEndpoint.Endpoint.Watch?,
        justAdd: Boolean,
        title: String? = null,
        artist: String? = null
    ) {
        radioJob?.cancel()
        refreshJob?.cancel()
        nextBatchJob?.cancel()
        autoQueueJob?.cancel()
        radio = null
        setRadioActive(true)

        val currentItem = player.currentMediaItem
        val songTitle = title ?: currentItem?.mediaMetadata?.title?.toString()
        val songArtist = artist ?: currentItem?.mediaMetadata?.artist?.toString()
        activeInitialSeedId = endpoint?.videoId ?: currentItem?.mediaId
        lastSeenMediaIndex = player.currentMediaItemIndex
        recordSessionPlayed(currentItem?.mediaId)

        val takeover = PiperManager.takeoverStatus()
        val newRadio = if (takeover.useInnertubeForRecommendations) {
            YouTubeRadio(
                videoId = endpoint?.videoId,
                playlistId = endpoint?.playlistId,
                playlistSetVideoId = endpoint?.playlistSetVideoId,
                parameters = endpoint?.params,
                title = songTitle,
                artist = songArtist
            )
        } else {
            null
        }

        isLoadingRadio = true
        radioJob = coroutineScope.launch(Dispatchers.Main) {
            try {
                val innertubeItems = newRadio?.process().orEmpty()
                if (!isRadioActive) return@launch

                if (justAdd) {
                    val currentIdx = player.currentMediaItemIndex.coerceAtLeast(0)
                    val seedItem = player.currentMediaItem
                    val playedIds = if (player.mediaItemCount > 0) {
                        (0..currentIdx.coerceAtMost(player.mediaItemCount - 1))
                            .mapTo(HashSet()) { player.getMediaItemAt(it).mediaId }
                    } else emptySet()
                    val upcoming = if (currentIdx + 1 < player.mediaItemCount) {
                        ((currentIdx + 1) until player.mediaItemCount).map { player.getMediaItemAt(it) }
                    } else emptyList()
                    val preservedManual = upcoming.filter { it.isUserQueued() }
                    val excludedIds = playedIds + preservedManual.map { it.mediaId } + listOfNotNull(seedItem?.mediaId)

                    val newItems = buildPhaseAwareRadioQueue(
                        takeover = takeover,
                        seed = seedItem,
                        seedVideoId = seedItem?.mediaId ?: endpoint?.videoId,
                        innertubeRaw = innertubeItems,
                        excludedIds = excludedIds
                    )

                    if (!isRadioActive) return@launch
                    if (player.mediaItemCount > 0) {
                        if (innertubeItems.isNotEmpty() || newItems.isNotEmpty()) {
                            player.replaceMediaItems(
                                currentIdx + 1,
                                player.mediaItemCount,
                                preservedManual + newItems
                            )
                        }
                    } else if (newItems.isNotEmpty()) {
                        player.addMediaItems(newItems)
                    }
                } else {
                    val firstItem = resolveSeedItem(
                        endpoint = endpoint,
                        title = songTitle,
                        artist = songArtist,
                        innertubeItems = innertubeItems
                    )
                    val excludedIds = setOfNotNull(firstItem?.mediaId)
                    val newItems = buildPhaseAwareRadioQueue(
                        takeover = takeover,
                        seed = firstItem,
                        seedVideoId = firstItem?.mediaId ?: endpoint?.videoId,
                        innertubeRaw = innertubeItems.drop(1),
                        excludedIds = excludedIds
                    )
                    if (!isRadioActive) return@launch
                    val ordered = if (firstItem != null) listOf(firstItem) + newItems else newItems
                    if (ordered.isNotEmpty()) {
                        player.forcePlayFromBeginning(ordered)
                    }
                }

                radio = newRadio
            } finally {
                activeInitialSeedId = null
                isLoadingRadio = false
            }
        }
    }

    private suspend fun resolveSeedItem(
        endpoint: NavigationEndpoint.Endpoint.Watch?,
        title: String?,
        artist: String?,
        innertubeItems: List<MediaItem>
    ): MediaItem? {
        innertubeItems.firstOrNull()?.let { return it }
        val videoId = endpoint?.videoId?.trim()?.takeIf { it.isNotEmpty() } ?: return player.currentMediaItem
        player.currentMediaItem?.takeIf { it.mediaId == videoId }?.let { return it }
        withContext(Dispatchers.IO) {
            db.getSong(videoId)?.asMediaItem
        }?.let { return it }
        val fetched = withContext(Dispatchers.IO) {
            runCatching { Innertube.song(videoId)?.getOrNull()?.asMediaItem }.getOrNull()
        }
        if (fetched != null) return fetched
        val query = listOfNotNull(title?.takeIf { it.isNotBlank() }, artist?.takeIf { it.isNotBlank() }).joinToString(" ")
        if (query.isBlank()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                Innertube.searchPage(
                    query = query,
                    params = Innertube.SearchFilter.Song.value,
                    fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                )?.getOrNull()?.items?.firstOrNull()?.asMediaItem
            }.getOrNull()
        }
    }

    fun syncCurrentIndex() {
        lastSeenMediaIndex = player.currentMediaItemIndex
    }

    fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val currentIdx = player.currentMediaItemIndex
        val prevIdx = lastSeenMediaIndex
        lastSeenMediaIndex = currentIdx

        if (mediaItem == null) return
        recordSessionPlayed(mediaItem.mediaId)

        if (!isRadioActive) {
            maybeAutoAddPiperSuggestionToQueue()
            return
        }

        val isAutoCompleted = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
        val isForwardSeek = reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK &&
            (prevIdx < 0 || currentIdx > prevIdx)

        if (!isAutoCompleted && !isForwardSeek) {
            processNextBatch()
            return
        }

        if (radioJob?.isActive == true && activeInitialSeedId == mediaItem.mediaId) {
            return
        }

        refreshQueueForTrack(seed = mediaItem, currentIdx = currentIdx)
    }

    /**
     * In Phase 2 (HYBRID_BLENDING) and Phase 3 (PIPER_CONTROLLED), automatically appends
     * a Piper-suggested track when approaching the end of a non-radio queue.
     */
    fun maybeAutoAddPiperSuggestionToQueue() {
        if (isRadioActive) return
        val count = player.mediaItemCount
        if (count <= 0) return
        if (player.repeatMode != Player.REPEAT_MODE_OFF || player.pauseAtEndOfMediaItems) return
        val currentIdx = player.currentMediaItemIndex
        if (currentIdx < 0 || count - 1 - currentIdx > 1) return

        val upcoming = if (currentIdx + 1 < count) {
            ((currentIdx + 1) until count).map { player.getMediaItemAt(it) }
        } else emptyList()
        if (upcoming.any { it.isPiperSuggested() }) return

        val takeover = PiperManager.takeoverStatus()
        if (!takeover.allowAutoQueueSuggestions) return

        val seed = player.currentMediaItem ?: return
        val seedId = seed.mediaId
        if (seedId.isBlank()) return

        autoQueueJob?.cancel()
        autoQueueJob = coroutineScope.launch(Dispatchers.Main) {
            delay(PIPER_SETTLE_DELAY_MS)
            if (isRadioActive ||
                player.repeatMode != Player.REPEAT_MODE_OFF ||
                player.pauseAtEndOfMediaItems ||
                player.currentMediaItem?.mediaId != seedId
            ) return@launch

            val latestCount = player.mediaItemCount
            val latestIdx = player.currentMediaItemIndex
            if (latestIdx < 0 || latestCount - 1 - latestIdx > 1) return@launch
            val latestUpcoming = if (latestIdx + 1 < latestCount) {
                ((latestIdx + 1) until latestCount).map { player.getMediaItemAt(it) }
            } else emptyList()
            if (latestUpcoming.any { it.isPiperSuggested() }) return@launch

            val queueIds = (0 until latestCount).mapTo(HashSet()) { player.getMediaItemAt(it).mediaId }
            val excludedIds = queueIds + sessionPlayedIds

            val profileSuggested = PiperManager.selectQueueSuggestionTrackIds(
                seed = seed,
                excludeTrackIds = excludedIds,
                limit = 4
            ).let { ids ->
                if (ids.isEmpty()) null else withContext(Dispatchers.IO) {
                    ids.firstNotNullOfOrNull { id ->
                        db.getSong(id)?.takeIf { it.blacklistedAt == null }?.asMediaItem
                    }
                }
            }

            val chosen = profileSuggested ?: run {
                val onlineCandidates = buildPiperRadioCandidates(
                    seed = seed,
                    excludedIds = excludedIds
                )
                if (onlineCandidates.isEmpty()) null else {
                    PiperManager.rankMediaItemsAfterPending(
                        items = onlineCandidates,
                        seed = seed,
                        mode = RecommendationMode.UP_NEXT_RADIO,
                        limit = 1
                    ).firstOrNull()
                }
            } ?: return@launch

            if (isRadioActive ||
                player.repeatMode != Player.REPEAT_MODE_OFF ||
                player.pauseAtEndOfMediaItems ||
                player.currentMediaItem?.mediaId != seedId
            ) return@launch

            val recheckCount = player.mediaItemCount
            val recheckIdx = player.currentMediaItemIndex
            if (recheckIdx < 0 || recheckCount - 1 - recheckIdx > 1) return@launch
            val stillNoPiper = ((recheckIdx + 1) until recheckCount).none {
                player.getMediaItemAt(it).isPiperSuggested()
            }
            val alreadyInQueue = (0 until recheckCount).any {
                player.getMediaItemAt(it).mediaId == chosen.mediaId
            }
            if (stillNoPiper && !alreadyInQueue) {
                PiperManager.registerSuggestionProvenance(
                    songIds = listOf(chosen.mediaId),
                    source = SuggestionSource.PIPER
                )
                player.addMediaItem(chosen.markPiperSuggested())
            }
        }
    }

    private fun refreshQueueForTrack(seed: MediaItem, currentIdx: Int) {
        refreshJob?.cancel()

        val seedId = seed.mediaId
        if (seedId.isBlank()) return
        val seedTitle = seed.mediaMetadata.title?.toString()
        val seedArtist = seed.mediaMetadata.artist?.toString()

        val safeCurrentIdx = currentIdx.coerceIn(0, (player.mediaItemCount - 1).coerceAtLeast(0))
        val playedInPlayer = if (player.mediaItemCount > 0) {
            (0..safeCurrentIdx).mapTo(HashSet()) { player.getMediaItemAt(it).mediaId }
        } else emptySet()
        val sessionExcluded = sessionPlayedIds.toSet() + playedInPlayer + seedId

        val upcoming = if (safeCurrentIdx + 1 < player.mediaItemCount) {
            ((safeCurrentIdx + 1) until player.mediaItemCount).map { player.getMediaItemAt(it) }
        } else emptyList()
        val initialManualIds = upcoming.filter { it.isUserQueued() }.mapTo(HashSet()) { it.mediaId }
        val existingRadioFallback = upcoming.filter { it.isRadioQueued() }

        refreshJob = coroutineScope.launch(Dispatchers.Main) {
            // Allow PlaybackAnalyticsTracker to enqueue the completed/skipped track into Piper first.
            delay(PIPER_SETTLE_DELAY_MS)
            if (!isRadioActive || player.currentMediaItem?.mediaId != seedId) return@launch

            val takeover = PiperManager.takeoverStatus()
            val freshRadio = if (takeover.useInnertubeForRecommendations) {
                YouTubeRadio(
                    videoId = seedId,
                    title = seedTitle,
                    artist = seedArtist
                )
            } else {
                null
            }
            val freshItems = freshRadio?.let { r ->
                runCatching { r.process() }.getOrDefault(emptyList())
            }.orEmpty()
            if (!isRadioActive || player.currentMediaItem?.mediaId != seedId) return@launch

            val initialExcluded = sessionExcluded + initialManualIds
            val rankedItems = buildPhaseAwareRadioQueue(
                takeover = takeover,
                seed = seed,
                seedVideoId = seedId,
                innertubeRaw = freshItems,
                excludedIds = initialExcluded
            ).ifEmpty {
                if (!takeover.useInnertubeForRecommendations || freshItems.isEmpty()) {
                    val fallback = existingRadioFallback
                        .filter { it.mediaId.isNotBlank() && it.mediaId !in initialExcluded }
                        .distinctBy { it.mediaId }
                    if (fallback.isNotEmpty()) {
                        PiperManager.rankMediaItemsAfterPending(
                            items = fallback,
                            seed = seed,
                            mode = RecommendationMode.UP_NEXT_RADIO
                        ).map {
                            val src = if (takeover.useInnertubeForRecommendations) SuggestionSource.INNERTUBE else SuggestionSource.PIPER
                            it.markRadioQueued(src)
                        }
                    } else emptyList()
                } else emptyList()
            }
            if (!isRadioActive || player.currentMediaItem?.mediaId != seedId) return@launch

            val latestIdx = player.currentMediaItemIndex.coerceAtLeast(0)
            val latestPlayedIds = if (player.mediaItemCount > 0) {
                (0..latestIdx.coerceAtMost(player.mediaItemCount - 1))
                    .mapTo(HashSet()) { player.getMediaItemAt(it).mediaId }
            } else emptySet()
            val latestUpcoming = if (latestIdx + 1 < player.mediaItemCount) {
                ((latestIdx + 1) until player.mediaItemCount).map { player.getMediaItemAt(it) }
            } else emptyList()
            val latestManual = latestUpcoming.filter { it.isUserQueued() }
            val latestManualIds = latestManual.mapTo(HashSet()) { it.mediaId }

            val finalRadio = rankedItems
                .filter { it.mediaId !in latestPlayedIds && it.mediaId !in latestManualIds }

            if (player.mediaItemCount > 0 && (finalRadio.isNotEmpty() || freshItems.isNotEmpty())) {
                player.replaceMediaItems(
                    latestIdx + 1,
                    player.mediaItemCount,
                    latestManual + finalRadio
                )
            }
            radio = freshRadio
        }
    }

    fun processNextBatch() {
        if (!isRadioActive) return
        if (player.mediaItemCount - player.currentMediaItemIndex > 3) return
        if (nextBatchJob?.isActive == true) return

        val takeover = PiperManager.takeoverStatus()
        val radioInstance = radio
        if (takeover.useInnertubeForRecommendations && radioInstance == null) return

        nextBatchJob = coroutineScope.launch(Dispatchers.Main) {
            val nextBatch = if (takeover.useInnertubeForRecommendations && radioInstance != null) {
                runCatching { radioInstance.process() }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            if (!isRadioActive) return@launch
            val existingIds = (0 until player.mediaItemCount).mapTo(HashSet()) { player.getMediaItemAt(it).mediaId }
            val currentSeed = player.currentMediaItem
            val newItems = buildPhaseAwareRadioQueue(
                takeover = takeover,
                seed = currentSeed,
                seedVideoId = currentSeed?.mediaId,
                innertubeRaw = nextBatch,
                excludedIds = existingIds + sessionPlayedIds
            )
            if (newItems.isNotEmpty() && isRadioActive) {
                player.addMediaItems(newItems)
            }
        }
    }

    fun stop() {
        isLoadingRadio = false
        radioJob?.cancel()
        refreshJob?.cancel()
        nextBatchJob?.cancel()
        autoQueueJob?.cancel()
        radio = null
        activeInitialSeedId = null
        lastSeenMediaIndex = -1
        sessionPlayedIds.clear()
        setRadioActive(false)
    }

    private suspend fun buildPhaseAwareRadioQueue(
        takeover: PiperTakeoverStatus,
        seed: MediaItem?,
        seedVideoId: String?,
        innertubeRaw: List<MediaItem>,
        excludedIds: Set<String>
    ): List<MediaItem> {
        when (takeover.phase) {
            PiperLearningPhase.OBSERVING_INNERTUBE -> {
                val filteredInnertube = innertubeRaw
                    .filter { it.mediaId.isNotBlank() && it.mediaId !in excludedIds }
                    .distinctBy { it.mediaId }
                val supplemented = supplementCandidatesIfNeeded(
                    seedId = seedVideoId,
                    primary = filteredInnertube,
                    excludedIds = excludedIds
                )
                if (supplemented.isEmpty()) return emptyList()
                PiperManager.registerSuggestionProvenance(
                    songIds = supplemented.map { it.mediaId },
                    source = SuggestionSource.INNERTUBE
                )
                val ranked = PiperManager.rankMediaItemsAfterPending(
                    items = supplemented,
                    seed = seed,
                    mode = RecommendationMode.UP_NEXT_RADIO
                )
                return ranked.map { it.markRadioQueued(SuggestionSource.INNERTUBE) }
            }

            PiperLearningPhase.PIPER_CONTROLLED -> {
                val piperCandidates = buildPiperRadioCandidates(
                    seed = seed,
                    excludedIds = excludedIds
                )
                if (piperCandidates.isEmpty()) return emptyList()
                PiperManager.registerSuggestionProvenance(
                    songIds = piperCandidates.map { it.mediaId },
                    source = SuggestionSource.PIPER
                )
                val ranked = PiperManager.rankMediaItemsAfterPending(
                    items = piperCandidates,
                    seed = seed,
                    mode = RecommendationMode.UP_NEXT_RADIO
                )
                return ranked.map { it.markRadioQueued(SuggestionSource.PIPER) }
            }

            PiperLearningPhase.HYBRID_BLENDING -> {
                val filteredInnertube = innertubeRaw
                    .filter { it.mediaId.isNotBlank() && it.mediaId !in excludedIds }
                    .distinctBy { it.mediaId }
                val innertubePool = supplementCandidatesIfNeeded(
                    seedId = seedVideoId,
                    primary = filteredInnertube,
                    excludedIds = excludedIds
                )
                val piperPool = buildPiperRadioCandidates(
                    seed = seed,
                    excludedIds = excludedIds
                )

                val innertubeIds = innertubePool.mapTo(HashSet()) { it.mediaId }
                val piperIds = piperPool.mapTo(HashSet()) { it.mediaId }

                PiperManager.registerSuggestionProvenance(
                    songIds = innertubeIds,
                    source = SuggestionSource.INNERTUBE
                )
                PiperManager.registerSuggestionProvenance(
                    songIds = piperIds,
                    source = SuggestionSource.PIPER
                )

                val rankedPiper = if (piperPool.isNotEmpty()) {
                    PiperManager.rankMediaItemsAfterPending(
                        items = piperPool,
                        seed = seed,
                        mode = RecommendationMode.UP_NEXT_RADIO
                    ).map { it.withSuggestionSource(SuggestionSource.PIPER) }
                } else emptyList()

                val rankedInnertube = if (innertubePool.isNotEmpty()) {
                    PiperManager.rankMediaItemsAfterPending(
                        items = innertubePool.filter { it.mediaId !in piperIds },
                        seed = seed,
                        mode = RecommendationMode.UP_NEXT_RADIO
                    ).ifEmpty {
                        innertubePool
                    }.map { it.withSuggestionSource(SuggestionSource.INNERTUBE) }
                } else emptyList()

                val blended = interleaveByShare(
                    piperItems = rankedPiper,
                    innertubeItems = rankedInnertube,
                    piperShare = takeover.piperShare,
                    limit = RADIO_QUEUE_BATCH_SIZE
                )
                return blended.map { item ->
                    val src = if (item.mediaId in piperIds) SuggestionSource.PIPER else SuggestionSource.INNERTUBE
                    item.markRadioQueued(src)
                }
            }
        }
    }

    private fun interleaveByShare(
        piperItems: List<MediaItem>,
        innertubeItems: List<MediaItem>,
        piperShare: Double,
        limit: Int
    ): List<MediaItem> {
        if (piperItems.isEmpty()) return innertubeItems.take(limit)
        if (innertubeItems.isEmpty()) return piperItems.take(limit)

        val totalPool = (piperItems.size + innertubeItems.size).coerceAtMost(limit)
        val targetPiperCount = (totalPool * piperShare).roundToInt().coerceIn(0, piperItems.size)
        val result = ArrayList<MediaItem>(totalPool)
        val seen = HashSet<String>(totalPool)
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

            if (seen.add(candidate.mediaId)) {
                result.add(candidate)
            }
        }
        return result
    }

    private fun Innertube.SongItem.withArtistFallback(artistName: String, browseId: String?): Innertube.SongItem {
        if (!authors.isNullOrEmpty()) return this
        val cleanName = artistName.trim().takeIf { it.isNotEmpty() } ?: return this
        return copy(
            authors = listOf(
                Innertube.Info(
                    name = cleanName,
                    endpoint = browseId?.let { NavigationEndpoint.Endpoint.Browse(browseId = it) }
                )
            )
        )
    }

    private suspend fun buildPiperRadioCandidates(
        seed: MediaItem?,
        excludedIds: Set<String>
    ): List<MediaItem> {
        if (seed == null || !PiperManager.hasEnoughDataForCandidateGeneration()) {
            return emptyList()
        }

        val plan = PiperManager.buildRadioCandidatePlan(seed)
        if (plan.artistTargets.isEmpty() && plan.searchQueries.isEmpty() && plan.profileTrackIds.isEmpty()) {
            return emptyList()
        }

        val generated = withContext(Dispatchers.IO) {
            coroutineScope {
                val artistDeferred = plan.artistTargets.take(3).map { target ->
                    async {
                        withTimeoutOrNull(RADIO_FETCH_TIMEOUT_MS) {
                            val browseId = target.browseId
                                ?.takeIf { it.isNotBlank() && !it.startsWith("local_artist:") }
                            val artistSongs = browseId?.let {
                                Innertube.artistPage(browseId = it)?.getOrNull()?.songs.orEmpty()
                            }.orEmpty()

                            val resolved = if (artistSongs.isNotEmpty()) {
                                artistSongs.take(8).map { it.withArtistFallback(target.name, browseId) }
                            } else {
                                Innertube.searchPage(
                                    query = target.name,
                                    params = Innertube.SearchFilter.Song.value,
                                    fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                                )?.getOrNull()?.items.orEmpty().take(8)
                            }
                            resolved.map { it.asMediaItem }
                        }.orEmpty()
                    }
                }

                val queryDeferred = plan.searchQueries.take(2).map { query ->
                    async {
                        withTimeoutOrNull(RADIO_FETCH_TIMEOUT_MS) {
                            Innertube.searchPage(
                                query = query,
                                params = Innertube.SearchFilter.Song.value,
                                fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                            )?.getOrNull()?.items.orEmpty().take(10).map { it.asMediaItem }
                        }.orEmpty()
                    }
                }

                val profileDeferred = async {
                    plan.profileTrackIds
                        .filter { it !in excludedIds && !it.startsWith("content://") }
                        .mapNotNull { id ->
                            db.getSong(id)
                                ?.takeIf { !it.id.startsWith("content://") && it.blacklistedAt == null }
                                ?.asMediaItem
                        }
                }

                artistDeferred.awaitAll().flatten() +
                    queryDeferred.awaitAll().flatten() +
                    profileDeferred.await()
            }
        }

        return generated
            .filter { it.mediaId.isNotBlank() && it.mediaId !in excludedIds }
            .distinctBy { it.mediaId }
    }

    private suspend fun supplementCandidatesIfNeeded(
        seedId: String?,
        primary: List<MediaItem>,
        excludedIds: Set<String>
    ): List<MediaItem> {
        if (primary.size >= MIN_HYBRID_CANDIDATES) return primary
        val cleanId = seedId?.takeIf { it.length == 11 && !it.startsWith("http") && !it.startsWith("content://") }
            ?: return primary
        val relatedSongs = withContext(Dispatchers.IO) {
            runCatching { Innertube.relatedPage(videoId = cleanId)?.getOrNull()?.songs }.getOrNull()
        }.orEmpty()
        if (relatedSongs.isEmpty()) return primary

        val extraItems = relatedSongs
            .map { it.asMediaItem }
            .filter { it.mediaId.isNotBlank() && it.mediaId !in excludedIds }
        return (primary + extraItems).distinctBy { it.mediaId }
    }

    private companion object {
        const val MAX_SESSION_HISTORY = 60
        const val PIPER_SETTLE_DELAY_MS = 60L
        const val MIN_HYBRID_CANDIDATES = 8
        const val RADIO_QUEUE_BATCH_SIZE = 20
        const val RADIO_FETCH_TIMEOUT_MS = 3_000L
    }
}
