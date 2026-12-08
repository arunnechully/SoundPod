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
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

object MusicBrainzService {

    private const val TAG = "MusicBrainzService"
    private const val BASE_URL = "https://musicbrainz.org/ws/2"
    private const val MIN_REQUEST_INTERVAL_MS = 1_100L

    private val rateLimitMutex = Mutex()
    private var lastRequestAtMs: Long = 0L

    private suspend fun <T> rateLimited(block: suspend () -> T): T = rateLimitMutex.withLock {
        val elapsed = System.currentTimeMillis() - lastRequestAtMs
        if (elapsed in 0L until MIN_REQUEST_INTERVAL_MS) {
            delay((MIN_REQUEST_INTERVAL_MS - elapsed).milliseconds)
        }
        try {
            block()
        } finally {
            lastRequestAtMs = System.currentTimeMillis()
        }
    }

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
    private val COMPOSER_TYPES = setOf("composer", "co-composer")
    private val LYRICIST_TYPES = setOf("lyricist", "librettist", "writer")
    private val ARRANGER_TYPES = setOf("arranger", "orchestrator", "instrumentator")
    private val PRODUCER_TYPES = setOf("producer", "executive producer", "co-producer")
    private val SINGER_TYPES = setOf("vocal", "vocals", "lead vocals", "performer", "artist")
    private val BAND_ARTIST_TYPES = setOf("group", "orchestra", "choir")

    data class MusicBrainzResult(
        val credits: SongCredits,
        val isBand: Boolean,
        val isSoundtrack: Boolean,
        val primaryArtist: String?,
    )

    data class PiperMetadataResult(
        val tags: Set<String> = emptySet(),
        val releaseYear: Int? = null,
        val artistTags: Map<String, Set<String>> = emptyMap(),
    )

    private val NOISE_TAGS = setOf(
        "seen live",
        "fixme",
        "check later",
        "favorites",
        "favourite",
        "favorite",
        "my music",
        "liked",
        "spotify",
        "youtube",
        "unknown",
    )

    private val YEAR_REGEX = Regex("""^(\d{4})""")

    suspend fun fetchCredits(
        songId: String,
        title: String,
        artist: String = "",
        album: String? = null,
    ): MusicBrainzResult? = withContext(Dispatchers.IO) {
        runCatching {
            val urlRecordingId = if (!songId.startsWith("content://") && songId.isNotBlank()) {
                lookupRecordingByYouTubeId(songId)
            } else null

            val recordingId = urlRecordingId
                ?: searchRecording(title = title, artist = artist, album = album)
                ?: return@runCatching null

            Log.d(TAG, "Best MusicBrainz match for '$title' ($songId): $recordingId")

            val detail = fetchRecordingDetail(recordingId)
            val direct = detail.relations.orEmpty()
            val workRelations = direct
                .filter { it.type == "performance" }
                .flatMap { it.work?.relations.orEmpty() }
            val allRelations = direct + workRelations

            val artistCredits = detail.artistCredit.orEmpty()
            val isBand = artistCredits.any { credit ->
                credit.artist?.type?.lowercase() in BAND_ARTIST_TYPES
            }
            val primaryArtist = artistCredits
                .mapNotNull { it.name ?: it.artist?.name }
                .firstOrNull { it.isNotBlank() }

            val isSoundtrack = detail.releases.orEmpty().any { release ->
                release.releaseGroup?.secondaryTypes.orEmpty().any {
                    it.equals("Soundtrack", ignoreCase = true)
                }
            }

            val credits = parseCredits(
                songId = songId,
                title = title,
                artist = artist,
                relations = allRelations,
                primaryArtist = primaryArtist,
                isBand = isBand,
            )

            MusicBrainzResult(
                credits = credits,
                isBand = isBand,
                isSoundtrack = isSoundtrack,
                primaryArtist = primaryArtist,
            )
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

    private suspend fun fetchRecordingDetail(recordingId: String): MBRecordingDetail {
        return client.get("$BASE_URL/recording/$recordingId") {
            parameter("inc", "artists+releases+release-groups+artist-rels+work-rels+work-level-rels")
            parameter("fmt", "json")
        }.body()
    }

    private fun parseCredits(
        songId: String,
        title: String,
        artist: String,
        relations: List<MBRelation>,
        primaryArtist: String?,
        isBand: Boolean,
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
            primaryArtist = primaryArtist,
            isBand = isBand,
        )
    }

    suspend fun fetchArtistTags(artistName: String): Set<String>? = withContext(Dispatchers.IO) {
        val cleanName = artistName.trim().sanitizeForQuery()
        if (cleanName.length < 2) return@withContext emptySet()

        runCatching {
            val searchResp: MBArtistSearchResponse = rateLimited {
                client.get("$BASE_URL/artist") {
                    parameter("query", """artist:"$cleanName"""")
                    parameter("limit", "3")
                    parameter("fmt", "json")
                }.body()
            }

            val candidates = searchResp.artists.orEmpty()
            val normTarget = cleanName.lowercase()
            val matched = candidates.firstOrNull { candidate ->
                val cName = candidate.name?.trim()?.lowercase()
                cName == normTarget || (candidate.score ?: 0) >= 85
            } ?: return@runCatching emptySet()

            val searchTags = extractTags(genres = matched.genres, tags = matched.tags)
            if (searchTags.isNotEmpty() || matched.id.isNullOrBlank()) {
                return@runCatching searchTags
            }

            val detail: MBArtistDetail = rateLimited {
                client.get("$BASE_URL/artist/${matched.id}") {
                    parameter("inc", "genres+tags")
                    parameter("fmt", "json")
                }.body()
            }
            extractTags(genres = detail.genres, tags = detail.tags)
        }.onFailure { e ->
            Log.d(TAG, "MusicBrainz artist tag lookup failed for '$artistName': ${e.message}")
        }.getOrNull()
    }

    suspend fun fetchTrackTagsAndYear(
        songId: String,
        title: String,
        artist: String = "",
        album: String? = null,
    ): PiperMetadataResult? = withContext(Dispatchers.IO) {
        val cleanTitle = InternetSongSearchService.cleanSongTitle(title).ifBlank { title }.sanitizeForQuery()
        if (cleanTitle.length < 2) return@withContext PiperMetadataResult()

        runCatching {
            val isYouTubeId = songId.length == 11 &&
                !songId.startsWith("http") &&
                !songId.startsWith("content://")

            val urlRecId = if (isYouTubeId) {
                rateLimited { lookupRecordingByYouTubeId(songId) }
            } else null

            val searchMatch = if (urlRecId == null) {
                val query = if (artist.isNotBlank()) {
                    """recording:"$cleanTitle" AND artist:"${artist.sanitizeForQuery()}""""
                } else if (!album.isNullOrBlank()) {
                    """recording:"$cleanTitle" AND release:"${album.sanitizeForQuery()}""""
                } else {
                    """recording:"$cleanTitle""""
                }
                val resp: MBSearchResponse = rateLimited {
                    client.get("$BASE_URL/recording") {
                        parameter("query", query)
                        parameter("limit", "3")
                        parameter("fmt", "json")
                    }.body()
                }
                resp.recordings.orEmpty().firstOrNull { (it.score ?: 100) >= 75 }
            } else null

            val recordingId = urlRecId ?: searchMatch?.id
                ?: return@runCatching PiperMetadataResult()

            val detail: MBRecordingDetail = rateLimited {
                client.get("$BASE_URL/recording/$recordingId") {
                    parameter("inc", "artists+releases+tags+genres")
                    parameter("fmt", "json")
                }.body()
            }

            val recTags = extractTags(genres = detail.genres, tags = detail.tags)
            val yearFromDetail = parseReleaseYear(detail.firstReleaseDate)
                ?: parseReleaseYear(searchMatch?.firstReleaseDate)
                ?: detail.releases.orEmpty()
                    .mapNotNull { parseReleaseYear(it.date) }
                    .minOrNull()

            val artistTagsMap = buildMap<String, Set<String>> {
                for (credit in detail.artistCredit.orEmpty()) {
                    val mbArtist = credit.artist ?: continue
                    val name = (mbArtist.name ?: credit.name)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    val tags = extractTags(genres = mbArtist.genres, tags = mbArtist.tags)
                    if (tags.isNotEmpty()) {
                        put(name, tags)
                    }
                }
            }

            val combinedTags = (recTags + artistTagsMap.values.flatten()).take(8).toSet()
            PiperMetadataResult(
                tags = combinedTags,
                releaseYear = yearFromDetail,
                artistTags = artistTagsMap
            )
        }.onFailure { e ->
            Log.d(TAG, "MusicBrainz track metadata lookup failed for '$title': ${e.message}")
        }.getOrNull()
    }

    private fun extractTags(
        genres: List<MBTag>?,
        tags: List<MBTag>?,
        limit: Int = 8,
    ): Set<String> {
        val combined = genres.orEmpty().map { it to 2 } + tags.orEmpty().map { it to 1 }
        return combined
            .asSequence()
            .filter { (tag, _) ->
                val clean = tag.name?.trim()?.lowercase().orEmpty()
                clean.length in 2..32 &&
                    clean !in NOISE_TAGS &&
                    !clean.all { it.isDigit() }
            }
            .sortedByDescending { (tag, boost) -> ((tag.count ?: 0) * boost) + boost }
            .mapNotNull { (tag, _) -> tag.name?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } }
            .distinct()
            .take(limit)
            .toSet()
    }

    private fun parseReleaseYear(rawDate: String?): Int? {
        val match = rawDate?.trim()?.let { YEAR_REGEX.find(it) } ?: return null
        return match.groupValues.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1900..2100 }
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
    private data class MBArtistSearchResponse(
        val artists: List<MBArtistDetail>? = null,
    )

    @Serializable
    private data class MBArtistDetail(
        val id: String? = null,
        val name: String? = null,
        val score: Int? = null,
        val tags: List<MBTag>? = null,
        val genres: List<MBTag>? = null,
    )

    @Serializable
    private data class MBTag(
        val count: Int? = null,
        val name: String? = null,
    )

    @Serializable
    private data class MBRecording(
        val id: String,
        val title: String? = null,
        val score: Int? = null,
        @SerialName("first-release-date") val firstReleaseDate: String? = null,
    )

    @Serializable
    private data class MBRecordingDetail(
        val id: String? = null,
        val title: String? = null,
        @SerialName("first-release-date") val firstReleaseDate: String? = null,
        @SerialName("artist-credit") val artistCredit: List<MBArtistCredit>? = null,
        val releases: List<MBRelease>? = null,
        val relations: List<MBRelation>? = null,
        val tags: List<MBTag>? = null,
        val genres: List<MBTag>? = null,
    )

    @Serializable
    private data class MBArtistCredit(
        val name: String? = null,
        val artist: MBArtist? = null,
    )

    @Serializable
    private data class MBRelease(
        val id: String? = null,
        val title: String? = null,
        val date: String? = null,
        @SerialName("release-group") val releaseGroup: MBReleaseGroup? = null,
    )

    @Serializable
    private data class MBReleaseGroup(
        @SerialName("primary-type") val primaryType: String? = null,
        @SerialName("secondary-types") val secondaryTypes: List<String>? = null,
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
        val type: String? = null,
        val tags: List<MBTag>? = null,
        val genres: List<MBTag>? = null,
    )

    @Serializable
    private data class MBWork(
        val id: String? = null,
        val title: String? = null,
        val relations: List<MBRelation>? = null,
    )
}
