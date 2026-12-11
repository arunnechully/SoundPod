package com.github.soundpod.service

import android.database.sqlite.SQLiteConstraintException
import android.util.LruCache
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.github.betterlyrics.BetterLyricsClient
import com.github.betterlyrics.LrcParser
import com.github.betterlyrics.SyncType
import com.github.innertube.Innertube
import com.github.innertube.requests.lyrics
import com.github.soundpod.appContext
import com.github.soundpod.db
import com.github.soundpod.models.Lyrics
import com.github.soundpod.models.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class CachedLyricsPayload(
    val fixed: String? = null,
    val synced: String? = null,
    val source: String? = null
) {
    val hasSynced: Boolean get() = !synced.isNullOrBlank()
    val hasAny: Boolean get() = hasSynced || !fixed.isNullOrBlank()
}

object LyricsFetcher {

    private const val ATTEMPT_NONE = 0
    private const val ATTEMPT_WITHOUT_DURATION = 1
    private const val ATTEMPT_WITH_DURATION = 2

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val memoryCache = LruCache<String, CachedLyricsPayload>(120)
    private val notFoundCache = LruCache<String, Boolean>(120)
    private val betterLyricsAttemptState = LruCache<String, Int>(120)
    private val inFlight = ConcurrentHashMap<String, Deferred<CachedLyricsPayload?>>()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val lyricsCacheDir: File by lazy {
        appContext.cacheDir.resolve("lyrics").apply {
            if (!exists()) mkdirs()
        }
    }

    private fun isFetchableId(mediaId: String): Boolean =
        mediaId.isNotBlank() &&
            !mediaId.startsWith("http") &&
            !mediaId.startsWith("content://") &&
            !mediaId.startsWith("file://")

    private fun safeFileId(mediaId: String): String =
        mediaId.replace(Regex("[^A-Za-z0-9_-]"), "_")

    private fun jsonCacheFile(mediaId: String): File =
        File(lyricsCacheDir, "${safeFileId(mediaId)}.json")

    private fun legacyDiskCacheFile(mediaId: String): File =
        File(lyricsCacheDir, "${safeFileId(mediaId)}.txt")

    private fun readFromDisk(mediaId: String): CachedLyricsPayload? = runCatching {
        val jsonFile = jsonCacheFile(mediaId)
        if (jsonFile.exists()) {
            val payload = json.decodeFromString<CachedLyricsPayload>(jsonFile.readText())
            if (payload.hasAny) return@runCatching payload
        }
        val legacyFile = legacyDiskCacheFile(mediaId)
        if (legacyFile.exists()) {
            val text = legacyFile.readText().takeIf { it.isNotBlank() } ?: return@runCatching null
            return@runCatching CachedLyricsPayload(fixed = text)
        }
        null
    }.getOrNull()

    private fun writeToDisk(mediaId: String, payload: CachedLyricsPayload) {
        if (!payload.hasAny) return
        try {
            jsonCacheFile(mediaId).writeText(json.encodeToString(payload))
        } catch (_: Exception) {
        }
    }

    fun getCachedLyrics(mediaId: String): CachedLyricsPayload? {
        if (!isFetchableId(mediaId)) return null
        return memoryCache.get(mediaId)
    }

    private fun isWordSyncedRaw(synced: String?): Boolean =
        !synced.isNullOrBlank() && LrcParser.parseAny(synced)?.syncType == SyncType.WORD

    fun isKnownMissing(mediaId: String, hasDuration: Boolean = false): Boolean {
        if (!isFetchableId(mediaId)) return false
        if (notFoundCache.get(mediaId) != true) return false
        val state = betterLyricsAttemptState.get(mediaId) ?: ATTEMPT_NONE
        return !hasDuration || state == ATTEMPT_WITH_DURATION
    }

    fun isBetterLyricsKnownMissing(mediaId: String, hasDuration: Boolean = false): Boolean {
        if (!isFetchableId(mediaId)) return false
        val state = betterLyricsAttemptState.get(mediaId) ?: ATTEMPT_NONE
        return state == ATTEMPT_WITH_DURATION || (!hasDuration && state == ATTEMPT_WITHOUT_DURATION)
    }

    suspend fun fetchLyrics(
        mediaId: String,
        mediaItem: MediaItem? = null,
        mediaMetadata: MediaMetadata? = null,
        durationMs: Long? = null,
        persistIfMissingSong: Boolean = false
    ): CachedLyricsPayload? = withContext(Dispatchers.IO) {
        if (!isFetchableId(mediaId)) {
            return@withContext null
        }

        val hasDurationHint = durationMs != null && durationMs > 0L

        val cached = memoryCache.get(mediaId)
        if (cached != null &&
            (isWordSyncedRaw(cached.synced) || isBetterLyricsKnownMissing(mediaId, hasDurationHint))
        ) {
            persistToDbIfNeeded(mediaId, cached, mediaItem, mediaMetadata, persistIfMissingSong)
            return@withContext cached
        }

        if (isKnownMissing(mediaId, hasDurationHint)) {
            return@withContext null
        }

        val firstPass = runFetchTask(
            mediaId = mediaId,
            mediaItem = mediaItem,
            mediaMetadata = mediaMetadata,
            durationMs = durationMs
        )

        val payload = if (
            !isWordSyncedRaw(firstPass?.synced) &&
            hasDurationHint &&
            !isBetterLyricsKnownMissing(mediaId, hasDuration = true)
        ) {
            runFetchTask(
                mediaId = mediaId,
                mediaItem = mediaItem,
                mediaMetadata = mediaMetadata,
                durationMs = durationMs
            ) ?: firstPass
        } else {
            firstPass
        } ?: return@withContext null

        persistToDbIfNeeded(mediaId, payload, mediaItem, mediaMetadata, persistIfMissingSong)
        return@withContext payload
    }

    private suspend fun runFetchTask(
        mediaId: String,
        mediaItem: MediaItem?,
        mediaMetadata: MediaMetadata?,
        durationMs: Long?
    ): CachedLyricsPayload? {
        val deferred = inFlight.getOrPut(mediaId) {
            scope.async {
                val dbRow = db.lyrics(mediaId).firstOrNull()
                if (isWordSyncedRaw(dbRow?.synced)) {
                    val payload = CachedLyricsPayload(
                        fixed = dbRow?.fixed,
                        synced = dbRow?.synced
                    )
                    memoryCache.put(mediaId, payload)
                    writeToDisk(mediaId, payload)
                    return@async payload
                }

                val diskPayload = readFromDisk(mediaId)
                if (diskPayload != null && isWordSyncedRaw(diskPayload.synced)) {
                    memoryCache.put(mediaId, diskPayload)
                    return@async diskPayload
                }

                var existingFixed = dbRow?.fixed?.takeIf { it.isNotBlank() }
                    ?: diskPayload?.fixed?.takeIf { it.isNotBlank() }
                val existingSynced = dbRow?.synced?.takeIf { it.isNotBlank() }
                    ?: diskPayload?.synced?.takeIf { it.isNotBlank() }
                val existingSource = diskPayload?.source

                val meta = mediaMetadata ?: mediaItem?.mediaMetadata
                val dbSong = db.getSong(mediaId)
                val songTitle = meta?.title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: dbSong?.title?.trim()?.takeIf { it.isNotEmpty() }
                val artistName = meta?.extras?.getStringArrayList("artistNames")
                    ?.filter { it.isNotBlank() }
                    ?.joinToString(", ")
                    ?.takeIf { it.isNotEmpty() }
                    ?: meta?.artist?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: Innertube.Info.cleanName(dbSong?.artistsText)?.trim()?.takeIf { it.isNotEmpty() }
                val albumTitle = meta?.albumTitle?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                val durationSeconds = durationMs?.takeIf { it > 0L }?.let { ((it + 500L) / 1000L).toInt() }
                    ?: parseDurationSeconds(meta?.extras?.getString("durationText"))
                    ?: parseDurationSeconds(dbSong?.durationText)

                val hasResolvedDuration = durationSeconds != null
                if (existingSynced != null && isBetterLyricsKnownMissing(mediaId, hasResolvedDuration)) {
                    val payload = CachedLyricsPayload(
                        fixed = existingFixed,
                        synced = existingSynced,
                        source = existingSource
                    )
                    memoryCache.put(mediaId, payload)
                    return@async payload
                }

                val attemptState = betterLyricsAttemptState.get(mediaId) ?: ATTEMPT_NONE
                val shouldQueryBetterLyrics = attemptState == ATTEMPT_NONE ||
                    (hasResolvedDuration && attemptState < ATTEMPT_WITH_DURATION)

                if (shouldQueryBetterLyrics) {
                    val betterResult = BetterLyricsClient.fetchLyrics(
                        song = songTitle,
                        artist = artistName,
                        album = albumTitle,
                        durationSeconds = durationSeconds,
                        videoId = mediaId
                    )

                    if (betterResult != null && betterResult.parsed.syncType != SyncType.UNSYNCED) {
                        val fixedText = betterResult.parsed.toPlainText()
                            .takeIf { it.isNotBlank() }
                            ?: existingFixed
                        val payload = CachedLyricsPayload(
                            fixed = fixedText,
                            synced = betterResult.rawLyrics,
                            source = betterResult.source
                        )
                        if (payload.hasAny) {
                            memoryCache.put(mediaId, payload)
                            writeToDisk(mediaId, payload)
                            notFoundCache.remove(mediaId)
                            if (betterResult.parsed.syncType == SyncType.WORD) {
                                betterLyricsAttemptState.remove(mediaId)
                            } else if (songTitle != null && artistName != null) {
                                betterLyricsAttemptState.put(
                                    mediaId,
                                    if (hasResolvedDuration) ATTEMPT_WITH_DURATION else ATTEMPT_WITHOUT_DURATION
                                )
                            }
                            return@async payload
                        }
                    } else {
                        if (betterResult != null && existingFixed.isNullOrBlank()) {
                            existingFixed = betterResult.parsed.toPlainText().takeIf { it.isNotBlank() }
                        }
                        if (songTitle != null && artistName != null) {
                            betterLyricsAttemptState.put(
                                mediaId,
                                if (hasResolvedDuration) ATTEMPT_WITH_DURATION else ATTEMPT_WITHOUT_DURATION
                            )
                        }
                    }
                }

                if (existingSynced != null) {
                    val payload = CachedLyricsPayload(
                        fixed = existingFixed,
                        synced = existingSynced,
                        source = existingSource
                    )
                    memoryCache.put(mediaId, payload)
                    writeToDisk(mediaId, payload)
                    return@async payload
                }

                if (existingFixed != null) {
                    val payload = CachedLyricsPayload(fixed = existingFixed)
                    memoryCache.put(mediaId, payload)
                    writeToDisk(mediaId, payload)
                    return@async payload
                }

                val result = Innertube.lyrics(videoId = mediaId)
                val remoteLyrics = result?.getOrNull()?.takeIf { it.isNotBlank() }
                if (remoteLyrics != null) {
                    val payload = CachedLyricsPayload(
                        fixed = remoteLyrics,
                        synced = null,
                        source = "YouTube Music"
                    )
                    memoryCache.put(mediaId, payload)
                    writeToDisk(mediaId, payload)
                    notFoundCache.remove(mediaId)
                    return@async payload
                } else if (result?.isSuccess == true && hasResolvedDuration && songTitle != null && artistName != null) {
                    notFoundCache.put(mediaId, true)
                }
                null
            }.also { task ->
                task.invokeOnCompletion { inFlight.remove(mediaId, task) }
            }
        }

        return deferred.await()
    }

    private fun parseDurationSeconds(durationText: String?): Int? {
        val raw = durationText?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = raw.split(":").mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> null
        }?.takeIf { it > 0 }
    }

    private suspend fun persistToDbIfNeeded(
        mediaId: String,
        payload: CachedLyricsPayload,
        mediaItem: MediaItem?,
        mediaMetadata: MediaMetadata?,
        persistIfMissingSong: Boolean
    ) {
        try {
            val existing = db.lyrics(mediaId).firstOrNull()
            val existingIsWord = isWordSyncedRaw(existing?.synced)
            val payloadIsWord = isWordSyncedRaw(payload.synced)
            val alreadyHasSynced = !existing?.synced.isNullOrBlank()
            val alreadyHasFixed = !existing?.fixed.isNullOrBlank()

            if (existingIsWord) return
            if (alreadyHasSynced && !payloadIsWord) return
            if (!payload.hasSynced && alreadyHasFixed) return

            if (persistIfMissingSong && db.getSong(mediaId) == null) {
                if (mediaItem != null) {
                    db.insert(mediaItem)
                } else {
                    db.insert(
                        Song(
                            id = mediaId,
                            title = mediaMetadata?.title?.toString() ?: mediaId,
                            artistsText = Innertube.Info.cleanName(mediaMetadata?.artist?.toString()),
                            durationText = mediaMetadata?.extras?.getString("durationText"),
                            thumbnailUrl = mediaMetadata?.artworkUri?.toString()
                        )
                    )
                }
            }

            if (db.getSong(mediaId) != null) {
                db.upsert(
                    Lyrics(
                        songId = mediaId,
                        fixed = payload.fixed ?: existing?.fixed,
                        synced = payload.synced ?: existing?.synced
                    )
                )
            }
        } catch (_: SQLiteConstraintException) {
            // Still return fetched lyrics even if DB persistence cannot occur
        }
    }
}
