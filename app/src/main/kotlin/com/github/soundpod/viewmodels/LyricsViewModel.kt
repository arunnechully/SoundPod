package com.github.soundpod.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaMetadata
import com.github.soundpod.db
import com.github.soundpod.service.LyricsFetcher
import com.github.soundpod.utils.LyricsData
import com.github.soundpod.utils.LyricsParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LyricsViewModel : ViewModel() {
    private val _lyricsData = MutableStateFlow<LyricsData>(LyricsData.None)
    val lyricsData: StateFlow<LyricsData> = _lyricsData.asStateFlow()

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private var currentMediaId: String? = null
    private var currentDurationSeconds: Int? = null
    private var loadJob: Job? = null

    fun loadLyrics(
        mediaId: String?,
        mediaMetadata: MediaMetadata? = null,
        durationMs: Long? = null
    ) {
        if (mediaId.isNullOrBlank()) {
            currentMediaId = null
            currentDurationSeconds = null
            loadJob?.cancel()
            _lyricsData.value = LyricsData.None
            _isLoading.value = false
            return
        }

        val resolvedDurationSec = durationMs?.takeIf { it > 0L }?.let { ((it + 500L) / 1000L).toInt() }
        val hasDuration = resolvedDurationSec != null

        if (mediaId == currentMediaId) {
            val currentSynced = _lyricsData.value as? LyricsData.Synced
            if (currentSynced?.isWordSynced == true) return
            if (resolvedDurationSec == null || resolvedDurationSec == currentDurationSeconds) return
        }

        currentMediaId = mediaId
        currentDurationSeconds = resolvedDurationSec
        loadJob?.cancel()

        val memoryCached = LyricsFetcher.getCachedLyrics(mediaId)
        val initialParsed = if (memoryCached != null) {
            LyricsParser.parse(
                syncedLyrics = memoryCached.synced,
                fixedLyrics = memoryCached.fixed,
                source = memoryCached.source
            )
        } else {
            LyricsData.None
        }

        if (initialParsed !is LyricsData.None) {
            _lyricsData.value = initialParsed
            _isLoading.value = false
        } else if (LyricsFetcher.isKnownMissing(mediaId, hasDuration)) {
            _lyricsData.value = LyricsData.None
            _isLoading.value = false
            return
        } else if (_lyricsData.value is LyricsData.None) {
            _isLoading.value = true
        }

        loadJob = viewModelScope.launch {
            var fetchAttempted = false

            db.lyrics(mediaId).collectLatest { rawLyrics ->
                val parsedData = withContext(Dispatchers.Default) {
                    LyricsParser.parse(
                        syncedLyrics = rawLyrics?.synced,
                        fixedLyrics = rawLyrics?.fixed
                    )
                }

                if (parsedData is LyricsData.Synced && parsedData.isWordSynced) {
                    _lyricsData.value = parsedData
                    _isLoading.value = false
                    return@collectLatest
                }

                if (parsedData is LyricsData.Synced || parsedData is LyricsData.Unsynced) {
                    _lyricsData.value = parsedData
                    _isLoading.value = false
                    if (!fetchAttempted && !LyricsFetcher.isBetterLyricsKnownMissing(mediaId, hasDuration)) {
                        fetchAttempted = true
                        val upgraded = LyricsFetcher.fetchLyrics(
                            mediaId = mediaId,
                            mediaMetadata = mediaMetadata,
                            durationMs = durationMs,
                            persistIfMissingSong = true
                        )
                        if (upgraded != null && upgraded.hasAny) {
                            val parsedUpgrade = withContext(Dispatchers.Default) {
                                LyricsParser.parse(
                                    syncedLyrics = upgraded.synced,
                                    fixedLyrics = upgraded.fixed,
                                    source = upgraded.source
                                )
                            }
                            if (parsedUpgrade is LyricsData.Synced &&
                                (parsedData !is LyricsData.Synced || parsedUpgrade.isWordSynced)
                            ) {
                                _lyricsData.value = parsedUpgrade
                            }
                        }
                    }
                    return@collectLatest
                }

                if (!fetchAttempted) {
                    fetchAttempted = true
                    val fetched = LyricsFetcher.fetchLyrics(
                        mediaId = mediaId,
                        mediaMetadata = mediaMetadata,
                        durationMs = durationMs,
                        persistIfMissingSong = true
                    )
                    if (fetched != null && fetched.hasAny) {
                        val parsedFetch = withContext(Dispatchers.Default) {
                            LyricsParser.parse(
                                syncedLyrics = fetched.synced,
                                fixedLyrics = fetched.fixed,
                                source = fetched.source
                            )
                        }
                        if (parsedFetch !is LyricsData.None) {
                            _lyricsData.value = parsedFetch
                            _isLoading.value = false
                            return@collectLatest
                        }
                    }
                }

                if (initialParsed is LyricsData.None) {
                    _lyricsData.value = LyricsData.None
                }
                _isLoading.value = false
            }
        }
    }
}
