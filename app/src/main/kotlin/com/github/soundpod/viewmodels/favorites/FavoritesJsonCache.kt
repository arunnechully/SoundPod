package com.github.soundpod.viewmodels.favorites

import android.content.Context
import com.github.soundpod.models.Song
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File

@Serializable
private data class CachedFavoriteSong(
    val id: String,
    val title: String,
    val artistsText: String? = null,
    val durationText: String? = null,
    val thumbnailUrl: String? = null,
    val likedAt: Long? = null,
    val totalPlayTimeMs: Long = 0,
) {
    fun toSong(): Song = Song(
        id = id,
        title = title,
        artistsText = artistsText,
        durationText = durationText,
        thumbnailUrl = thumbnailUrl,
        likedAt = likedAt,
        totalPlayTimeMs = totalPlayTimeMs,
        blacklistedAt = null,
    )

    companion object {
        fun fromSong(song: Song): CachedFavoriteSong = CachedFavoriteSong(
            id = song.id,
            title = song.title,
            artistsText = song.artistsText,
            durationText = song.durationText,
            thumbnailUrl = song.thumbnailUrl,
            likedAt = song.likedAt,
            totalPlayTimeMs = song.totalPlayTimeMs,
        )
    }
}

@OptIn(ExperimentalSerializationApi::class)
object FavoritesJsonCache {
    private const val CACHE_FILE_NAME = "favorites_tracks.json"
    private val json = Json {
        ignoreUnknownKeys = true
    }
    private val fileMutex = Mutex()

    private fun cacheFile(context: Context): File =
        File(context.filesDir, CACHE_FILE_NAME)

    suspend fun read(context: Context): List<Song>? = fileMutex.withLock {
        val file = cacheFile(context)
        if (!file.exists() || file.length() == 0L) return@withLock null
        runCatching {
            file.inputStream().buffered().use { input ->
                json.decodeFromStream<List<CachedFavoriteSong>>(input)
                    .map { it.toSong() }
            }
        }.getOrNull()
    }

    suspend fun write(context: Context, songs: List<Song>) = fileMutex.withLock {
        runCatching {
            val target = cacheFile(context)
            val temp = File(context.filesDir, "$CACHE_FILE_NAME.tmp")
            temp.outputStream().buffered().use { output ->
                json.encodeToStream(songs.map(CachedFavoriteSong::fromSong), output)
            }
            if (target.exists()) {
                target.delete()
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }
    }
}
