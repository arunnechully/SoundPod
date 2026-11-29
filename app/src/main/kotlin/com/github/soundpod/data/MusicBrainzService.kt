package com.github.soundpod.data

import android.util.Log
import com.github.soundpod.models.SongCredits
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.seconds

object MusicBrainzService {

    private const val TAG = "MusicBrainzService"
    private const val BASE_URL = "https://musicbrainz.org/ws/2"

    private val client = HttpClient(OkHttp) {
        install(HttpTimeout) {
            requestTimeoutMillis = 15.seconds.inWholeMilliseconds
            connectTimeoutMillis = 10.seconds.inWholeMilliseconds
        }
        install(ContentNegotiation) {
            json(Json {
                ignoreUnknownKeys = true
                explicitNulls = false
            })
        }
        defaultRequest {
            header("User-Agent", "SoundPod/1.0 ( https://github.com/soundpod )")
            header("Accept", "application/json")
        }
    }

    private val DIRECTOR_TYPES = setOf(
        "music director", "musical director", "director",
        "conductor", "orchestrator"
    )
    private val COMPOSER_TYPES = setOf("composer", "writer", "co-composer")
    private val LYRICIST_TYPES = setOf("lyricist", "librettist")
    private val ARRANGER_TYPES = setOf("arranger", "orchestrator", "instrumentator")
    private val PRODUCER_TYPES = setOf("producer", "executive producer", "co-producer")
    private val SINGER_TYPES = setOf("vocal", "vocals", "lead vocals", "performer", "artist")

    suspend fun fetchCredits(
        songId: String,
        title: String,
        artist: String = "",
        album: String? = null,
    ): SongCredits? = withContext(Dispatchers.IO) {
        runCatching {
            val urlRecordingId = if (!songId.startsWith("content://") && songId.isNotBlank()) {
                lookupRecordingByYouTubeId(songId)
            } else null

            val recordingId = urlRecordingId
                ?: searchRecording(title = title, artist = artist, album = album)
                ?: return@runCatching null

            Log.d(TAG, "Best MusicBrainz match for '$title' ($songId): $recordingId")

            val relations = fetchRecordingRelations(recordingId)
            Log.d(TAG, "Fetched ${relations.size} relations for recording $recordingId")

            parseCredits(songId = songId, title = title, artist = artist, relations = relations)
        }.onFailure { e ->
            Log.w(TAG, "MusicBrainz lookup failed for '$title': ${e.message}")
        }.getOrNull()
    }

    private suspend fun lookupRecordingByYouTubeId(songId: String): String? =
        runCatching {
            val urls = listOf(
                "https://www.youtube.com/watch?v=$songId",
                "https://music.youtube.com/watch?v=$songId",
            )
            for (ytUrl in urls) {
                val res: MBUrlResponse = client.get("$BASE_URL/url") {
                    parameter("resource", ytUrl)
                    parameter("inc", "recording-rels")
                    parameter("fmt", "json")
                }.body()
                val recId = res.relations?.firstNotNullOfOrNull { it.recording?.id }
                if (recId != null) return@runCatching recId
            }
            null
        }.getOrNull()

    private suspend fun searchRecording(
        title: String,
        artist: String,
        album: String?,
    ): String? {
        val cleanTitle = InternetSongSearchService.cleanSongTitle(title).ifBlank { title }.sanitizeForQuery()
        if (cleanTitle.isBlank()) return null

        val queries = buildList {
            if (!album.isNullOrBlank()) {
                add("""recording:"$cleanTitle" AND release:"${album.sanitizeForQuery()}"""")
            }
            if (artist.isNotBlank()) {
                add("""recording:"$cleanTitle" AND artist:"${artist.sanitizeForQuery()}"""")
            }
            add("""recording:"$cleanTitle"""")
        }

        for (query in queries) {
            val response: MBSearchResponse = client.get("$BASE_URL/recording") {
                parameter("query", query)
                parameter("limit", "5")
                parameter("fmt", "json")
            }.body()
            val match = response.recordings?.firstOrNull()?.id
            if (match != null) return match
        }
        return null
    }

    private fun String.sanitizeForQuery(): String =
        replace('"', ' ')
            .replace('(', ' ')
            .replace(')', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()

    private suspend fun fetchRecordingRelations(recordingId: String): List<MBRelation> {
        val response: MBRecordingDetail = client.get("$BASE_URL/recording/$recordingId") {
            parameter("inc", "artist-rels+work-rels+work-level-rels")
            parameter("fmt", "json")
        }.body()

        val direct = response.relations.orEmpty()

        val workRelations = response.relations
            ?.filter { it.type == "performance" }
            ?.flatMap { it.work?.relations.orEmpty() }
            .orEmpty()

        return direct + workRelations
    }

    private fun parseCredits(
        songId: String,
        title: String,
        artist: String,
        relations: List<MBRelation>,
    ): SongCredits {
        fun namesFor(types: Set<String>): String? = relations
            .filter { rel ->
                rel.type?.lowercase()?.let { t -> types.any { t.contains(it) } } == true
            }
            .mapNotNull { it.artist?.name ?: it.work?.title }
            .distinct()
            .takeIf { it.isNotEmpty() }
            ?.joinToString("|")

        return SongCredits(
            songId = songId,
            lookupKey = lookupKey(title, artist),
            musicDirector = namesFor(DIRECTOR_TYPES),
            composer = namesFor(COMPOSER_TYPES),
            lyricist = namesFor(LYRICIST_TYPES),
            arranger = namesFor(ARRANGER_TYPES),
            producer = namesFor(PRODUCER_TYPES),
            conductor = namesFor(setOf("conductor")),
            singer = namesFor(SINGER_TYPES),
        )
    }

    fun lookupKey(title: String, artist: String): String =
        "${title.lowercase().trim()}|${artist.lowercase().trim()}"

    @Serializable
    private data class MBUrlResponse(
        val relations: List<MBUrlRelation>? = null,
    )

    @Serializable
    private data class MBUrlRelation(
        val recording: MBRecording? = null,
    )

    @Serializable
    private data class MBSearchResponse(
        val recordings: List<MBRecording>? = null,
    )

    @Serializable
    private data class MBRecording(
        val id: String,
        val title: String? = null,
    )

    @Serializable
    private data class MBRecordingDetail(
        val id: String? = null,
        val title: String? = null,
        val relations: List<MBRelation>? = null,
    )

    @Serializable
    private data class MBRelation(
        val type: String? = null,
        val artist: MBArtist? = null,
        val work: MBWork? = null,
        @SerialName("type-id") val typeId: String? = null,
    )

    @Serializable
    private data class MBArtist(
        val id: String? = null,
        val name: String? = null,
    )

    @Serializable
    private data class MBWork(
        val id: String? = null,
        val title: String? = null,
        val relations: List<MBRelation>? = null,
    )
}
