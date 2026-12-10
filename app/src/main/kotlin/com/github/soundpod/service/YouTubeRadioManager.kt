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
import com.github.innertube.requests.relatedPage
import com.github.innertube.requests.searchPage
import com.github.innertube.requests.song
import com.github.innertube.utils.from
import com.github.soundpod.appContext
import com.github.soundpod.db
import com.github.soundpod.utils.YouTubeRadio
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.forcePlayFromBeginning
import com.github.soundpod.utils.isUserQueued
import com.github.soundpod.utils.markRadioQueued
import com.github.soundpod.utils.preferences
import com.github.soundpod.utils.radioActiveKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class YouTubeRadioManager(
    private val player: ExoPlayer,
    private val coroutineScope: CoroutineScope
) {
    private var radio: YouTubeRadio? = null
    private var radioJob: Job? = null
    private var refreshJob: Job? = null
    private var nextBatchJob: Job? = null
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
                val innertubeItems = newRadio.process()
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

                    val filtered = innertubeItems
                        .filter { it.mediaId.isNotBlank() && it.mediaId !in excludedIds }
                        .distinctBy { it.mediaId }
                    val newItems = supplementCandidatesIfNeeded(
                        seedId = seedItem?.mediaId ?: endpoint?.videoId,
                        primary = filtered,
                        excludedIds = excludedIds
                    ).map { it.markRadioQueued() }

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
                    val filtered = innertubeItems.drop(1)
                        .filter { it.mediaId.isNotBlank() && it.mediaId !in excludedIds }
                        .distinctBy { it.mediaId }
                    val newItems = supplementCandidatesIfNeeded(
                        seedId = firstItem?.mediaId ?: endpoint?.videoId,
                        primary = filtered,
                        excludedIds = excludedIds
                    ).map { it.markRadioQueued() }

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

        if (!isRadioActive) return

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

        refreshJob = coroutineScope.launch(Dispatchers.Main) {
            val freshRadio = YouTubeRadio(
                videoId = seedId,
                title = seedTitle,
                artist = seedArtist
            )
            val freshItems = runCatching { freshRadio.process() }.getOrDefault(emptyList())
            if (!isRadioActive || player.currentMediaItem?.mediaId != seedId) return@launch

            val initialExcluded = sessionExcluded + initialManualIds
            val filtered = freshItems
                .filter { it.mediaId.isNotBlank() && it.mediaId !in initialExcluded }
                .distinctBy { it.mediaId }
            val nextItems = supplementCandidatesIfNeeded(
                seedId = seedId,
                primary = filtered,
                excludedIds = initialExcluded
            ).map { it.markRadioQueued() }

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

            val finalRadio = nextItems
                .filter { it.mediaId !in latestPlayedIds && it.mediaId !in latestManualIds }

            if (player.mediaItemCount > 0 && finalRadio.isNotEmpty()) {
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

        val radioInstance = radio ?: return

        nextBatchJob = coroutineScope.launch(Dispatchers.Main) {
            val nextBatch = runCatching { radioInstance.process() }.getOrDefault(emptyList())
            if (!isRadioActive) return@launch
            val existingIds = (0 until player.mediaItemCount).mapTo(HashSet()) { player.getMediaItemAt(it).mediaId }
            val excludedIds = existingIds + sessionPlayedIds
            val newItems = nextBatch
                .filter { it.mediaId.isNotBlank() && it.mediaId !in excludedIds }
                .distinctBy { it.mediaId }
                .map { it.markRadioQueued() }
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
        radio = null
        activeInitialSeedId = null
        lastSeenMediaIndex = -1
        sessionPlayedIds.clear()
        setRadioActive(false)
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
        const val MIN_HYBRID_CANDIDATES = 8
    }
}
