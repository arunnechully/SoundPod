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
import com.github.innertube.utils.from
import com.github.piper.RecommendationMode
import com.github.soundpod.appContext
import com.github.soundpod.db
import com.github.soundpod.piper.PiperManager
import com.github.soundpod.utils.YouTubeRadio
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.forcePlayFromBeginning
import com.github.soundpod.utils.isRadioQueued
import com.github.soundpod.utils.isUserQueued
import com.github.soundpod.utils.markRadioQueued
import com.github.soundpod.utils.preferences
import com.github.soundpod.utils.radioActiveKey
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

class YouTubeRadioManager(
    private val player: ExoPlayer,
    private val coroutineScope: CoroutineScope
) {
    private var radio: YouTubeRadio? = null
    private var radioJob: Job? = null
    private var refreshJob: Job? = null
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
        radio = null
        setRadioActive(true)

        val currentItem = player.currentMediaItem
        val songTitle = title ?: currentItem?.mediaMetadata?.title?.toString()
        val songArtist = artist ?: currentItem?.mediaMetadata?.artist?.toString()
        activeInitialSeedId = endpoint?.videoId ?: currentItem?.mediaId
        lastSeenMediaIndex = player.currentMediaItemIndex
        recordSessionPlayed(currentItem?.mediaId)

        val newRadio = YouTubeRadio(
            videoId = endpoint?.videoId,
            playlistId = endpoint?.playlistId,
            playlistSetVideoId = endpoint?.playlistSetVideoId,
            parameters = endpoint?.params,
            title = songTitle,
            artist = songArtist
        )

        isLoadingRadio = true
        radioJob = coroutineScope.launch(Dispatchers.Main) {
            try {
                val items = newRadio.process()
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

                    val rawCandidates = items
                        .filter { it.mediaId.isNotBlank() && it.mediaId !in excludedIds }
                        .distinctBy { it.mediaId }
                    val supplemented = supplementCandidatesIfNeeded(
                        seedId = seedItem?.mediaId ?: endpoint?.videoId,
                        primary = rawCandidates,
                        excludedIds = excludedIds
                    )
                    val candidateItems = buildPiperRadioCandidates(
                        seed = seedItem,
                        baseItems = supplemented,
                        excludedIds = excludedIds
                    )
                    val newItems = PiperManager.rankMediaItemsAfterPending(
                        items = candidateItems,
                        seed = seedItem,
                        mode = RecommendationMode.UP_NEXT_RADIO
                    ).map { it.markRadioQueued() }

                    if (!isRadioActive) return@launch
                    if (player.mediaItemCount > 0) {
                        if (items.isNotEmpty() || newItems.isNotEmpty()) {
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
                    val firstItem = items.firstOrNull()
                    val excludedIds = setOfNotNull(firstItem?.mediaId)
                    val baseCandidates = items.drop(1)
                        .filter { it.mediaId.isNotBlank() && it.mediaId !in excludedIds }
                        .distinctBy { it.mediaId }
                    val candidateItems = buildPiperRadioCandidates(
                        seed = firstItem,
                        baseItems = baseCandidates,
                        excludedIds = excludedIds
                    )
                    val newItems = PiperManager.rankMediaItemsAfterPending(
                        items = candidateItems,
                        seed = firstItem,
                        mode = RecommendationMode.UP_NEXT_RADIO
                    ).map { it.markRadioQueued() }
                    if (!isRadioActive) return@launch
                    val ordered = if (firstItem != null) listOf(firstItem) + newItems else emptyList()
                    player.forcePlayFromBeginning(ordered)
                }

                radio = newRadio
            } finally {
                activeInitialSeedId = null
                isLoadingRadio = false
            }
        }
    }

    fun syncCurrentIndex() {
        lastSeenMediaIndex = player.currentMediaItemIndex
    }

    fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val currentIdx = player.currentMediaItemIndex
        val prevIdx = lastSeenMediaIndex
        lastSeenMediaIndex = currentIdx

        if (!isRadioActive || mediaItem == null) return
        recordSessionPlayed(mediaItem.mediaId)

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

            val freshRadio = YouTubeRadio(
                videoId = seedId,
                title = seedTitle,
                artist = seedArtist
            )
            val freshItems = runCatching { freshRadio.process() }.getOrDefault(emptyList())
            if (!isRadioActive || player.currentMediaItem?.mediaId != seedId) return@launch

            val initialExcluded = sessionExcluded + initialManualIds
            val filteredFresh = freshItems
                .filter { it.mediaId.isNotBlank() && it.mediaId !in initialExcluded }
                .distinctBy { it.mediaId }
            val supplemented = supplementCandidatesIfNeeded(
                seedId = seedId,
                primary = filteredFresh,
                excludedIds = initialExcluded
            )
            val piperCandidates = buildPiperRadioCandidates(
                seed = seed,
                baseItems = supplemented,
                excludedIds = initialExcluded
            )
            val candidateItems = piperCandidates
                .ifEmpty {
                    if (freshItems.isEmpty()) {
                        existingRadioFallback
                            .filter { it.mediaId.isNotBlank() && it.mediaId !in initialExcluded }
                            .distinctBy { it.mediaId }
                    } else {
                        emptyList()
                    }
                }

            val rankedItems = if (candidateItems.isNotEmpty()) {
                PiperManager.rankMediaItemsAfterPending(
                    items = candidateItems,
                    seed = seed,
                    mode = RecommendationMode.UP_NEXT_RADIO
                )
            } else {
                emptyList()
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
                .map { it.markRadioQueued() }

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
        val radioInstance = radio ?: return
        if (!isRadioActive) return
        if (player.mediaItemCount - player.currentMediaItemIndex <= 3) {
            coroutineScope.launch(Dispatchers.Main) {
                val nextBatch = radioInstance.process()
                if (!isRadioActive) return@launch
                val existingIds = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
                val baseCandidates = nextBatch
                    .filter { it.mediaId.isNotBlank() && it.mediaId !in existingIds }
                    .distinctBy { it.mediaId }
                val currentSeed = player.currentMediaItem
                val candidateItems = buildPiperRadioCandidates(
                    seed = currentSeed,
                    baseItems = baseCandidates,
                    excludedIds = existingIds + sessionPlayedIds
                )
                val newItems = PiperManager.rankMediaItemsAfterPending(
                    items = candidateItems,
                    seed = currentSeed,
                    mode = RecommendationMode.UP_NEXT_RADIO
                ).map { it.markRadioQueued() }
                if (newItems.isNotEmpty() && isRadioActive) {
                    player.addMediaItems(newItems)
                }
            }
        }
    }

    fun stop() {
        isLoadingRadio = false
        radioJob?.cancel()
        refreshJob?.cancel()
        radio = null
        activeInitialSeedId = null
        lastSeenMediaIndex = -1
        sessionPlayedIds.clear()
        setRadioActive(false)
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
        baseItems: List<MediaItem>,
        excludedIds: Set<String>
    ): List<MediaItem> {
        if (seed == null || !PiperManager.hasEnoughDataForCandidateGeneration()) {
            return baseItems
        }

        val plan = PiperManager.buildRadioCandidatePlan(seed)
        if (plan.artistTargets.isEmpty() && plan.searchQueries.isEmpty() && plan.profileTrackIds.isEmpty()) {
            return baseItems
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

        return (generated + baseItems)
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
        const val RADIO_FETCH_TIMEOUT_MS = 3_000L
    }
}
