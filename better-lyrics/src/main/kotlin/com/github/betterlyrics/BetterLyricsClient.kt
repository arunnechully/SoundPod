package com.github.betterlyrics

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.compression.ContentEncoding
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs

object BetterLyricsClient {

    private const val BETTER_LYRICS_API_BASE = "https://api.betterlyrics.org"
    private const val UNISON_API_URL = "https://unison.betterlyrics.org/lyrics"
    private const val LRCLIB_API_BASE = "https://lrclib.net/api"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val client = HttpClient(OkHttp) {
        install(ContentNegotiation) {
            json(json)
        }
        install(ContentEncoding) {
            gzip()
            deflate()
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 8_000
            requestTimeoutMillis = 10_000
            socketTimeoutMillis = 10_000
        }
        defaultRequest {
            header(HttpHeaders.UserAgent, "SoundPod-Android/1.0")
        }
    }

    private val titleNoiseRegex = Regex(
        """\s*[\(\[]\s*(?:official\s*(?:music\s*)?(?:video|audio|lyric\s*video|visualizer)|lyrics?|audio|hd|4k|explicit|clean|remastered(?:\s*\d{4})?)\s*[\)\]]""",
        RegexOption.IGNORE_CASE
    )

    private val titleExtraNoiseRegex = Regex(
        """\s*(?:[\(\[]\s*(?:from\s+["']?[^)\]]+["']?|feat\.?[^)\]]+|ft\.?[^)\]]+|with\s+[^)\]]+)\s*[\)\]]|\s*[-–|]\s*from\s+["']?[^|]+["']?|\s*\|.*)""",
        RegexOption.IGNORE_CASE
    )

    suspend fun fetchLyrics(
        song: String?,
        artist: String?,
        album: String? = null,
        durationSeconds: Int? = null,
        videoId: String? = null
    ): BetterLyricsResult? {
        val cleanSong = song?.trim()?.takeIf { it.isNotEmpty() }
        val cleanArtist = normalizeArtist(artist)
        val cleanAlbum = album?.trim()?.takeIf { it.isNotEmpty() }
        val validDuration = durationSeconds?.takeIf { it > 0 }
        val cleanVideoId = videoId?.trim()?.takeIf { it.isNotEmpty() }

        var plainFallback: BetterLyricsResult? = null

        if (cleanSong != null && cleanArtist != null) {
            val songCandidates = buildSongCandidates(cleanSong)
            val artistCandidates = buildArtistCandidates(cleanArtist)

            var rateLimited = false
            val attemptedPairs = LinkedHashSet<Pair<String, String>>()

            suspend fun tryBetterLyrics(
                s: String,
                a: String,
                al: String?
            ): BetterLyricsResult? {
                if (rateLimited) return null
                return when (val outcome = fetchFromBetterLyricsApi(s, a, al, validDuration, cleanVideoId)) {
                    is ApiOutcome.Success -> outcome.result
                    ApiOutcome.RateLimited -> {
                        rateLimited = true
                        null
                    }
                    ApiOutcome.Miss -> null
                }
            }

            // 1) Primary query without album first (avoids YTM single vs album mismatch & saves rate-limit quota)
            val primarySong = songCandidates.first()
            val primaryArtist = artistCandidates.first()
            attemptedPairs += primarySong to primaryArtist

            tryBetterLyrics(primarySong, primaryArtist, null)?.let { return it }

            // 2) Try cleaned song/primary artist variant if different
            val cleanestSong = songCandidates.last()
            val cleanestArtist = artistCandidates.last()
            if (attemptedPairs.add(cleanestSong to cleanestArtist)) {
                tryBetterLyrics(cleanestSong, cleanestArtist, null)?.let { return it }
            }

            // 3) Retry with album if provided (helpful when album helps disambiguate)
            if (cleanAlbum != null) {
                tryBetterLyrics(primarySong, primaryArtist, cleanAlbum)?.let { return it }
            }

            var lineFallback: BetterLyricsResult? = null

            // 4) Try Better Lyrics Kugou cache endpoint when duration is known (word-synced wins immediately; line-synced kept as fallback)
            if (!rateLimited && validDuration != null) {
                when (val kugouOutcome = fetchFromBetterLyricsProvider(
                    endpoint = "kugou",
                    song = cleanestSong,
                    artist = cleanestArtist,
                    durationSeconds = validDuration,
                    sourceLabel = "Better Lyrics (Kugou)"
                )) {
                    is ApiOutcome.Success -> {
                        if (kugouOutcome.result.parsed.syncType == SyncType.WORD) {
                            return kugouOutcome.result
                        }
                        lineFallback = kugouOutcome.result
                    }
                    ApiOutcome.RateLimited -> rateLimited = true
                    ApiOutcome.Miss -> Unit
                }
            }

            // 5) Check Unison before LRCLib if videoId is available (prefer word-synced)
            if (cleanVideoId != null) {
                fetchFromUnison(cleanVideoId)?.let { unisonResult ->
                    when (unisonResult.parsed.syncType) {
                        SyncType.WORD -> return unisonResult
                        SyncType.LINE -> if (lineFallback == null) lineFallback = unisonResult
                        SyncType.UNSYNCED -> plainFallback = unisonResult
                    }
                }
            }

            // 6) LRCLib fallback (returns word-sync lyricsfile or synced LRC)
            fetchFromLrcLib(
                songCandidates = songCandidates,
                artistCandidates = artistCandidates,
                durationSeconds = validDuration
            )?.let { lrcResult ->
                when (lrcResult.parsed.syncType) {
                    SyncType.WORD -> return lrcResult
                    SyncType.LINE -> return lineFallback ?: lrcResult
                    SyncType.UNSYNCED -> if (plainFallback == null) plainFallback = lrcResult
                }
            }

            return lineFallback ?: plainFallback
        }

        if (cleanVideoId != null) {
            fetchFromUnison(cleanVideoId)?.let { return it }
        }

        return null
    }

    internal fun buildSongCandidates(cleanSong: String): List<String> = buildList {
        add(cleanSong)
        val noTagNoise = cleanSong.replace(titleNoiseRegex, "").trim()
        if (noTagNoise.isNotEmpty() && noTagNoise !in this) add(noTagNoise)
        val strippedExtra = (noTagNoise.ifEmpty { cleanSong }).replace(titleExtraNoiseRegex, "").trim()
        if (strippedExtra.isNotEmpty() && strippedExtra !in this) add(strippedExtra)
    }

    internal fun buildArtistCandidates(cleanArtist: String): List<String> = buildList {
        add(cleanArtist)
        val primary = extractPrimaryArtist(cleanArtist)
        if (primary != null && primary !in this) add(primary)
    }

    private sealed interface ApiOutcome {
        data class Success(val result: BetterLyricsResult) : ApiOutcome
        data object RateLimited : ApiOutcome
        data object Miss : ApiOutcome
    }

    private suspend fun fetchFromBetterLyricsApi(
        song: String,
        artist: String,
        album: String?,
        durationSeconds: Int?,
        videoId: String?
    ): ApiOutcome {
        return try {
            val response = client.get("$BETTER_LYRICS_API_BASE/getLyrics") {
                parameter("s", song)
                parameter("a", artist)
                if (album != null) parameter("al", album)
                if (durationSeconds != null) parameter("d", durationSeconds)
                if (videoId != null) parameter("v", videoId)
            }

            if (response.status == HttpStatusCode.TooManyRequests) {
                return ApiOutcome.RateLimited
            }
            if (!response.status.isSuccess()) return ApiOutcome.Miss

            val payload = response.body<GetLyricsResponse>()
            val ttml = payload.ttml?.trim()?.takeIf { it.isNotEmpty() } ?: return ApiOutcome.Miss
            val parsed = TtmlParser.parse(ttml) ?: return ApiOutcome.Miss

            ApiOutcome.Success(
                BetterLyricsResult(
                    rawLyrics = ttml,
                    format = LyricsFormat.TTML,
                    source = "Better Lyrics",
                    parsed = parsed
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            ApiOutcome.Miss
        }
    }

    private suspend fun fetchFromBetterLyricsProvider(
        endpoint: String,
        song: String,
        artist: String,
        durationSeconds: Int,
        sourceLabel: String
    ): ApiOutcome {
        return try {
            val response = client.get("$BETTER_LYRICS_API_BASE/$endpoint/getLyrics") {
                parameter("s", song)
                parameter("a", artist)
                parameter("d", durationSeconds)
            }
            if (response.status == HttpStatusCode.TooManyRequests) {
                return ApiOutcome.RateLimited
            }
            if (!response.status.isSuccess()) return ApiOutcome.Miss

            val payload = response.body<ProviderLyricsResponse>()
            val extracted = extractProviderLyricsText(payload.lyrics) ?: return ApiOutcome.Miss
            val parsed = LrcParser.parseAny(extracted) ?: return ApiOutcome.Miss
            if (parsed.syncType == SyncType.UNSYNCED) return ApiOutcome.Miss

            val format = if (TtmlParser.looksLikeTtml(extracted)) LyricsFormat.TTML else LyricsFormat.LRC
            ApiOutcome.Success(
                BetterLyricsResult(
                    rawLyrics = extracted,
                    format = format,
                    source = sourceLabel,
                    parsed = parsed
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            ApiOutcome.Miss
        }
    }

    internal fun extractProviderLyricsText(rawField: String?): String? {
        val trimmed = rawField?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.startsWith("{")) {
            runCatching {
                val nested = json.decodeFromString<ProviderLyricsResponse>(trimmed)
                nested.lyrics?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        return trimmed
    }

    private suspend fun fetchFromUnison(videoId: String): BetterLyricsResult? {
        return try {
            val response = client.get(UNISON_API_URL) {
                parameter("v", videoId)
            }
            if (!response.status.isSuccess()) return null

            val envelope = response.body<UnisonEnvelope>()
            val data = envelope.data ?: return null
            val raw = data.lyrics.trim().takeIf { it.isNotEmpty() } ?: return null

            val format = when (data.format.lowercase()) {
                "ttml" -> LyricsFormat.TTML
                "lrc" -> LyricsFormat.LRC
                else -> LyricsFormat.PLAIN
            }

            val parsed = when (format) {
                LyricsFormat.TTML -> TtmlParser.parse(raw)
                LyricsFormat.LRC -> LrcParser.parse(raw)
                LyricsFormat.PLAIN -> LrcParser.parsePlain(raw)
            } ?: return null

            BetterLyricsResult(
                rawLyrics = raw,
                format = format,
                source = "Unison",
                parsed = parsed
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun fetchFromLrcLib(
        songCandidates: List<String>,
        artistCandidates: List<String>,
        durationSeconds: Int?
    ): BetterLyricsResult? {
        val targetSong = songCandidates.last()
        val targetArtist = artistCandidates.last()

        // 1) Exact /api/get when duration is known
        if (durationSeconds != null) {
            for (s in songCandidates.distinct()) {
                for (a in artistCandidates.distinct()) {
                    tryLrcLibGet(s, a, durationSeconds)?.let { return it }
                }
            }
        }

        // 2) /api/search with track_name + artist_name
        val searchResults = tryLrcLibSearch(trackName = targetSong, artistName = targetArtist)
            .ifEmpty {
                if (songCandidates.first() != targetSong || artistCandidates.first() != targetArtist) {
                    tryLrcLibSearch(trackName = songCandidates.first(), artistName = artistCandidates.first())
                } else {
                    emptyList()
                }
            }
            .ifEmpty {
                tryLrcLibSearchQuery("$targetSong $targetArtist")
            }

        val bestRecord = pickBestLrcLibRecord(
            records = searchResults,
            targetSongs = songCandidates,
            targetArtists = artistCandidates,
            durationSeconds = durationSeconds
        ) ?: return null

        return recordToResult(bestRecord)
    }

    private suspend fun tryLrcLibGet(
        song: String,
        artist: String,
        durationSeconds: Int
    ): BetterLyricsResult? {
        return try {
            val response = client.get("$LRCLIB_API_BASE/get") {
                parameter("track_name", song)
                parameter("artist_name", artist)
                parameter("duration", durationSeconds)
            }
            if (!response.status.isSuccess()) return null
            val record = response.body<LrcLibRecord>()
            recordToResult(record)?.takeIf { it.parsed.syncType != SyncType.UNSYNCED }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun tryLrcLibSearch(
        trackName: String,
        artistName: String
    ): List<LrcLibRecord> {
        return try {
            val response = client.get("$LRCLIB_API_BASE/search") {
                parameter("track_name", trackName)
                parameter("artist_name", artistName)
            }
            if (!response.status.isSuccess()) return emptyList()
            response.body<List<LrcLibRecord>>()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private suspend fun tryLrcLibSearchQuery(query: String): List<LrcLibRecord> {
        return try {
            val response = client.get("$LRCLIB_API_BASE/search") {
                parameter("q", query)
            }
            if (!response.status.isSuccess()) return emptyList()
            response.body<List<LrcLibRecord>>()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
    }

    internal fun pickBestLrcLibRecord(
        records: List<LrcLibRecord>,
        targetSongs: List<String>,
        targetArtists: List<String>,
        durationSeconds: Int?
    ): LrcLibRecord? {
        val syncedRecords = records.filter {
            it.instrumental != true &&
                (!it.syncedLyrics.isNullOrBlank() || (it.hasWordSync == true && !it.lyricsfile.isNullOrBlank()))
        }
        if (syncedRecords.isEmpty()) return null

        val normalizedSongs = targetSongs.map { it.lowercase().trim() }
        val normalizedArtists = targetArtists.map { it.lowercase().trim() }

        val scored = syncedRecords.mapNotNull { record ->
            val recTrack = (record.trackName ?: record.name)?.lowercase()?.trim().orEmpty()
            val recArtist = record.artistName?.lowercase()?.trim().orEmpty()

            val titleMatches = normalizedSongs.any { target ->
                recTrack == target || recTrack.contains(target) || target.contains(recTrack)
            }
            val artistMatches = normalizedArtists.any { target ->
                recArtist == target || recArtist.contains(target) || target.contains(recArtist)
            }
            if (!titleMatches || !artistMatches) return@mapNotNull null

            val durationScore = if (durationSeconds != null && record.duration != null) {
                val diff = abs(record.duration - durationSeconds)
                if (diff > 25.0) return@mapNotNull null
                when {
                    diff <= 3.0 -> 100
                    diff <= 10.0 -> 70
                    else -> 35
                } - diff.toInt()
            } else {
                20
            }

            val wordSyncBonus = if (record.hasWordSync == true && !record.lyricsfile.isNullOrBlank()) 120 else 0
            val exactTitleBonus = if (normalizedSongs.any { it == recTrack }) 30 else 0
            val exactArtistBonus = if (normalizedArtists.any { it == recArtist }) 20 else 0
            record to (durationScore + wordSyncBonus + exactTitleBonus + exactArtistBonus)
        }

        return scored.maxByOrNull { it.second }?.first
    }

    private fun recordToResult(record: LrcLibRecord): BetterLyricsResult? {
        if (record.instrumental == true) return null
        val lyricsFile = record.lyricsfile?.trim()?.takeIf { it.isNotEmpty() }
        if (record.hasWordSync == true && lyricsFile != null) {
            val parsedWord = LrcLibLyricsFileParser.parse(lyricsFile)
            if (parsedWord != null && parsedWord.syncType == SyncType.WORD) {
                return BetterLyricsResult(
                    rawLyrics = lyricsFile,
                    format = LyricsFormat.LRC,
                    source = "LRCLib",
                    parsed = parsedWord
                )
            }
        }
        val synced = record.syncedLyrics?.trim()?.takeIf { it.isNotEmpty() }
        if (synced != null) {
            val parsed = LrcParser.parse(synced)
            if (parsed != null && parsed.syncType != SyncType.UNSYNCED) {
                return BetterLyricsResult(
                    rawLyrics = synced,
                    format = LyricsFormat.LRC,
                    source = "LRCLib",
                    parsed = parsed
                )
            }
        }
        val plain = record.plainLyrics?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val parsedPlain = LrcParser.parsePlain(plain) ?: return null
        return BetterLyricsResult(
            rawLyrics = plain,
            format = LyricsFormat.PLAIN,
            source = "LRCLib",
            parsed = parsedPlain
        )
    }

    private val artistSplitRegex = Regex("""\s*(?:,|&|/|;|•|·|∙|feat\.?|ft\.?)\s*""", RegexOption.IGNORE_CASE)

    internal fun normalizeArtist(artist: String?): String? {
        val raw = artist?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return raw
            .removeSuffix(" - Topic")
            .removeSuffix("- Topic")
            .replace(" • ", ", ")
            .replace(" · ", ", ")
            .replace(" ∙ ", ", ")
            .replace(", & ", ", ")
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    internal fun extractPrimaryArtist(artist: String): String? =
        artist.split(artistSplitRegex)
            .firstOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    @Serializable
    private data class GetLyricsResponse(
        val ttml: String? = null,
        val score: Double? = null
    )

    @Serializable
    private data class ProviderLyricsResponse(
        val lyrics: String? = null,
        val provider: String? = null
    )

    @Serializable
    private data class UnisonEnvelope(
        val data: UnisonLyricsData? = null
    )

    @Serializable
    private data class UnisonLyricsData(
        val lyrics: String = "",
        val format: String = "plain",
        val syncType: String? = null
    )

    @Serializable
    internal data class LrcLibRecord(
        val id: Long = 0,
        val name: String? = null,
        val trackName: String? = null,
        val artistName: String? = null,
        val albumName: String? = null,
        val duration: Double? = null,
        val instrumental: Boolean? = null,
        val hasWordSync: Boolean? = null,
        val plainLyrics: String? = null,
        val syncedLyrics: String? = null,
        val lyricsfile: String? = null
    )
}
