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
import io.ktor.client.statement.bodyAsText
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration.Companion.seconds

object InternetSongSearchService {

    private const val TAG = "InternetSongSearch"
    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val client = HttpClient(OkHttp) {
        install(HttpTimeout) {
            requestTimeoutMillis = 15.seconds.inWholeMilliseconds
            connectTimeoutMillis = 10.seconds.inWholeMilliseconds
        }
        install(ContentNegotiation) {
            json(jsonParser)
        }
        defaultRequest {
            header("User-Agent", BROWSER_USER_AGENT)
            header("Accept-Language", "en-US,en;q=0.9")
        }
    }

    data class WebSearchResult(
        val resolvedTitle: String? = null,
        val resolvedAlbum: String? = null,
        val isBand: Boolean = false,
        val isSoundtrack: Boolean = false,
        val wikiArtist: String? = null,
        val descCredits: SongCredits? = null,
        val wikiCredits: SongCredits? = null,
        val ddgCredits: SongCredits? = null,
        val credits: SongCredits? = null,
    )

    suspend fun searchBySongId(
        songId: String,
        fallbackTitle: String? = null,
        fallbackAlbum: String? = null,
        fallbackArtist: String? = null,
    ): WebSearchResult = withContext(Dispatchers.IO) {
        if (songId.isBlank() || songId.startsWith("content://")) {
            return@withContext WebSearchResult(
                resolvedTitle = fallbackTitle,
                resolvedAlbum = fallbackAlbum,
            )
        }
        val watchInfo = fetchYouTubeWatchInfo(songId)
        val rawTitle = watchInfo?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle.orEmpty()
        val cleanTitle = cleanSongTitle(rawTitle)
        val albumHint = extractAlbumOrMovie(rawTitle, watchInfo?.description) ?: fallbackAlbum

        val descCredits = watchInfo?.description?.let { parseStructuredCredits(songId, cleanTitle, it) }

        val ddgCredits = searchDuckDuckGo(songId, cleanTitle, albumHint)

        val wikiResult = if (cleanTitle.isNotBlank()) {
            searchWikipedia(songId, cleanTitle, albumHint, fallbackArtist)
        } else null

        val merged = mergeCredits(
            songId = songId,
            title = cleanTitle.ifBlank { rawTitle },
            wikiResult?.credits,
            descCredits,
            ddgCredits,
        )

        WebSearchResult(
            resolvedTitle = cleanTitle.ifBlank { null },
            resolvedAlbum = albumHint,
            isBand = wikiResult?.isBand == true,
            isSoundtrack = wikiResult?.isSoundtrack == true ||
                (!watchInfo?.description.isNullOrBlank() &&
                    Regex("""(?i)\b(?:music director|soundtrack|from\s+["']|film|movie)\b""")
                        .containsMatchIn(watchInfo.description)),
            wikiArtist = wikiResult?.primaryArtist,
            descCredits = descCredits,
            wikiCredits = wikiResult?.credits,
            ddgCredits = ddgCredits,
            credits = merged,
        )
    }

    private data class WatchInfo(
        val title: String?,
        val description: String?,
    )

    private suspend fun fetchYouTubeWatchInfo(songId: String): WatchInfo? {
        val htmlResult = runCatching {
            val html = client.get("https://www.youtube.com/watch") {
                parameter("v", songId)
                parameter("hl", "en")
            }.bodyAsText()

            extractVideoDetailsFromHtml(html)
        }.onFailure {
            Log.d(TAG, "Watch HTML lookup failed for $songId: ${it.message}")
        }.getOrNull()

        if (htmlResult != null) return htmlResult

        return runCatching {
            val oembed: OEmbedResponse = client.get("https://www.youtube.com/oembed") {
                parameter("url", "https://www.youtube.com/watch?v=$songId")
                parameter("format", "json")
            }.body()
            WatchInfo(title = oembed.title, description = null)
        }.getOrNull()
    }

    private fun extractVideoDetailsFromHtml(html: String): WatchInfo? {
        val marker = "var ytInitialPlayerResponse = "
        val startIdx = html.indexOf(marker)
        if (startIdx == -1) return null

        val jsonStart = startIdx + marker.length
        val jsonStr = extractBalancedJsonObject(html, jsonStart) ?: return null

        return runCatching {
            val root = jsonParser.parseToJsonElement(jsonStr).jsonObject
            val videoDetails = root["videoDetails"]?.jsonObject ?: return@runCatching null
            val title = videoDetails["title"]?.jsonPrimitive?.content
            val description = videoDetails["shortDescription"]?.jsonPrimitive?.content
            WatchInfo(title = title, description = description)
        }.getOrNull()
    }

    private fun extractBalancedJsonObject(source: String, startIndex: Int): String? {
        if (startIndex >= source.length || source[startIndex] != '{') return null
        var depth = 0
        var inString = false
        var escape = false
        for (i in startIndex until source.length) {
            val c = source[i]
            if (escape) {
                escape = false
                continue
            }
            if (c == '\\' && inString) {
                escape = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) {
                        return source.substring(startIndex, i + 1)
                    }
                }
            }
        }
        return null
    }

    private suspend fun searchDuckDuckGo(
        songId: String,
        cleanTitle: String,
        albumHint: String?,
    ): SongCredits? {
        val idSnippets = fetchDuckDuckGoSnippets(songId)
        val idCredits = if (idSnippets.isNotBlank()) {
            parseStructuredCredits(songId, cleanTitle, idSnippets)
        } else null

        if (idCredits?.musicDirector != null) return idCredits
        if (cleanTitle.isBlank()) return idCredits
        val query = buildString {
            append("\"$cleanTitle\"")
            if (!albumHint.isNullOrBlank()) {
                append(" \"$albumHint\"")
            }
            append(" \"music by\" OR \"music director\" singer")
        }
        val titleSnippets = fetchDuckDuckGoSnippets(query)
        val titleCredits = if (titleSnippets.isNotBlank()) {
            parseStructuredCredits(songId, cleanTitle, titleSnippets)
        } else null

        return mergeCredits(songId, cleanTitle, idCredits, titleCredits)
    }

    private suspend fun fetchDuckDuckGoSnippets(query: String): String =
        runCatching {
            val html = client.get("https://html.duckduckgo.com/html/") {
                parameter("q", query)
            }.bodyAsText()

            val snippetRegex = Regex(
                """class="result__(?:snippet|title)[^"]*"[^>]*>(.*?)</(?:a|td|div|span)>""",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )
            snippetRegex.findAll(html)
                .map { stripHtml(it.groupValues[1]) }
                .filter { it.isNotBlank() }
                .take(12)
                .joinToString("\n")
        }.onFailure {
            Log.d(TAG, "DuckDuckGo search failed for '$query': ${it.message}")
        }.getOrDefault("")

    private data class WikiResult(
        val credits: SongCredits?,
        val primaryArtist: String?,
        val isBand: Boolean,
        val isSoundtrack: Boolean,
    )

    private suspend fun searchWikipedia(
        songId: String,
        cleanTitle: String,
        albumHint: String?,
        artistHint: String?,
    ): WikiResult? = runCatching {
        val searchQuery = when {
            !albumHint.isNullOrBlank() -> "$cleanTitle $albumHint song"
            !artistHint.isNullOrBlank() -> "$cleanTitle $artistHint song"
            else -> "$cleanTitle song music"
        }

        val searchRes: WikiSearchResponse = client.get("https://en.wikipedia.org/w/api.php") {
            parameter("action", "query")
            parameter("list", "search")
            parameter("srsearch", searchQuery)
            parameter("srlimit", "5")
            parameter("format", "json")
        }.body()

        val candidates = searchRes.query?.search.orEmpty()
        if (candidates.isEmpty()) return@runCatching null

        val bestTitle = candidates.firstOrNull { item ->
            val t = item.title.lowercase()
            t.contains(cleanTitle.lowercase()) &&
                (t.contains("song") ||
                    (!artistHint.isNullOrBlank() && t.contains(artistHint.lowercase())) ||
                    (!albumHint.isNullOrBlank() && t.contains(albumHint.lowercase())))
        }?.title ?: candidates.firstOrNull { item ->
            val t = item.title.lowercase()
            t.contains(cleanTitle.lowercase()) ||
                (!albumHint.isNullOrBlank() && t.contains(albumHint.lowercase()))
        }?.title ?: candidates.first().title

        val revisionsRes: WikiRevisionResponse = client.get("https://en.wikipedia.org/w/api.php") {
            parameter("action", "query")
            parameter("prop", "revisions|extracts")
            parameter("titles", bestTitle)
            parameter("rvprop", "content")
            parameter("rvslots", "main")
            parameter("rvsection", "0")
            parameter("exintro", "true")
            parameter("explaintext", "true")
            parameter("format", "json")
            parameter("formatversion", "2")
        }.body()

        val page = revisionsRes.query?.pages?.firstOrNull() ?: return@runCatching null
        val wikitext = page.revisions?.firstOrNull()?.slots?.main?.content.orEmpty()
        val extract = page.extract.orEmpty()

        val combinedText = "$wikitext\n$extract".lowercase()
        val titleWordMatch = cleanTitle.lowercase()
            .split(Regex("\\s+"))
            .filter { it.length >= 3 }
            .any { combinedText.contains(it) }
        if (!titleWordMatch) return@runCatching null

        val infobox = parseWikipediaInfobox(songId, cleanTitle, wikitext, extract)
        val extractCredits = parseStructuredCredits(songId, cleanTitle, extract)

        val mergedCredits = mergeCredits(songId, cleanTitle, infobox?.credits, extractCredits)
        WikiResult(
            credits = mergedCredits,
            primaryArtist = infobox?.primaryArtist ?: mergedCredits?.primaryArtist,
            isBand = infobox?.isBand == true,
            isSoundtrack = infobox?.isSoundtrack == true,
        )
    }.onFailure {
        Log.d(TAG, "Wikipedia lookup failed for '$cleanTitle': ${it.message}")
    }.getOrNull()

    private fun parseWikipediaInfobox(
        songId: String,
        title: String,
        wikitext: String,
        extract: String,
    ): WikiResult? {
        if (wikitext.isBlank() && extract.isBlank()) return null

        fun infoboxField(vararg keys: String): String? {
            if (wikitext.isBlank()) return null
            for (key in keys) {
                val regex = Regex(
                    """(?im)^\s*\|\s*$key\s*=\s*(.+?)(?=\n\s*\||\n\s*\}\}|\z)""",
                    RegexOption.DOT_MATCHES_ALL
                )
                val match = regex.find(wikitext)?.groupValues?.getOrNull(1) ?: continue
                val cleaned = cleanWikitextValue(match)
                if (!cleaned.isNullOrBlank()) return cleaned
            }
            return null
        }

        val musicDirector = infoboxField("music", "music_director", "music director")
        val composer = infoboxField("composer", "composed_by")
        val lyricist = infoboxField("lyrics", "lyricist", "text", "writer")
        val infoboxArtist = infoboxField("artist", "group", "band")
        val singer = infoboxField("singer", "singers", "vocals", "performed_by")
        val producer = infoboxField("producer", "producers")
        val arranger = infoboxField("arranger")

        val isGroupField = infoboxField("group", "band") != null
        val introIndicatesBand = Regex(
            """(?i)\b(?:is|was)\s+(?:a|an)\s+(?:\d{4}\s+)?song\b[^.]{0,120}\bby\s+(?:the\s+)?[^.]{0,60}\b(?:band|rock group|pop group|musical group|duo|trio|quartet|boy band|girl group|hip hop group|supergroup)\b"""
        ).containsMatchIn(extract)
        val isBand = isGroupField || introIndicatesBand

        val isSoundtrack = musicDirector != null ||
            infoboxField("film", "movie", "soundtrack") != null ||
            Regex("""(?i)\b(?:soundtrack|from\s+the\s+(?:\d{4}\s+)?(?:film|movie))\b""")
                .containsMatchIn(extract)

        if (listOf(musicDirector, composer, lyricist, infoboxArtist, singer, producer, arranger).all { it == null } &&
            !isBand
        ) {
            return null
        }

        val credits = SongCredits(
            songId = songId,
            lookupKey = MusicBrainzService.lookupKey(title, ""),
            musicDirector = if (isBand) null else musicDirector,
            composer = composer,
            lyricist = lyricist,
            arranger = arranger,
            producer = producer,
            singer = singer,
            primaryArtist = infoboxArtist,
            isBand = isBand,
        )

        return WikiResult(
            credits = credits,
            primaryArtist = infoboxArtist,
            isBand = isBand,
            isSoundtrack = isSoundtrack,
        )
    }

    private fun cleanWikitextValue(raw: String): String? {
        var text = raw
            // Remove HTML comments & ref tags
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<ref[^>]*>.*?</ref>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<ref[^>]*/>"), "")
            // Convert [[Target|Display]] -> Display, [[Target]] -> Target
            .replace(Regex("""\[\[[^|\]]+\|([^\]]+)\]\]"""), "$1")
            .replace(Regex("""\[\[([^\]]+)\]\]"""), "$1")
            // Unwrap flatlist/hlist/plainlist/ubl templates
            .replace(Regex("""\{\{(?:flatlist|hlist|plainlist|unbulleted list|ubl)\s*\|""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\{\{[^{}]*\}\}"""), " ")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "|")
            .replace("*", "|")
            .replace("•", "|")
            .replace("}}", "")
            .replace("{{", "")

        text = stripHtml(text)

        val parts = text.split(Regex("[|\n,;]"))
            .mapNotNull { sanitizeNameFragment(it) }
            .filter {
                it.length in 2..60 &&
                    !it.startsWith("http", ignoreCase = true) &&
                    !it.equals("unknown", ignoreCase = true)
            }
            .distinct()

        return parts.takeIf { it.isNotEmpty() }?.joinToString("|")
    }

    private fun parseStructuredCredits(
        songId: String,
        title: String,
        text: String,
    ): SongCredits? {
        if (text.isBlank()) return null

        fun matchLabel(vararg labels: String): String? {
            val joinedLabels = labels.joinToString("|") { Regex.escape(it) }
            val lineRegex = Regex(
                """(?im)(?:^|\n|\||•|·|;|\.\s+)\s*(?:$joinedLabels)\s*[:\-–]\s*([^\n|•·;]{2,70})"""
            )
            val match = lineRegex.find(text)?.groupValues?.getOrNull(1)
            val cleaned = match?.let { cleanCreditValue(it) }
            if (!cleaned.isNullOrBlank()) return cleaned
            return null
        }

        fun matchProse(vararg phrases: String): String? {
            val joined = phrases.joinToString("|")
            val nameToken = """(?:[A-Z]\.|[A-Z][a-zA-Z'\-]+)"""
            val proseRegex = Regex(
                """\b(?i:$joined)\s+($nameToken(?:\s+$nameToken){0,3})"""
            )
            val match = proseRegex.find(text)?.groupValues?.getOrNull(1)
            return match?.let { cleanCreditValue(it) }
        }

        val musicDirector = matchLabel(
            "Music Director", "Musical Director", "Music By", "Music",
            "Music Directed By", "Score"
        ) ?: matchProse("music composed by", "music directed by", "music by")

        val composer = matchLabel("Composer", "Composed By", "Music Composer")
            ?: matchProse("composed by")

        val singer = matchLabel(
            "Singer", "Singers", "Sung By", "Vocal", "Vocals",
            "Lead Vocals", "Performed By", "Associated Performer", "Main Artist"
        ) ?: matchProse("sung by", "vocals by")

        val lyricist = matchLabel(
            "Lyricist", "Lyrics By", "Lyrics", "Writer", "Written By"
        ) ?: matchProse("lyrics by", "written by", "penned by")

        val arranger = matchLabel("Arranger", "Arranged By", "Music Arrangement")
        val producer = matchLabel("Producer", "Produced By", "Music Producer")

        if (listOf(musicDirector, composer, singer, lyricist, arranger, producer).all { it == null }) {
            return null
        }

        return SongCredits(
            songId = songId,
            lookupKey = MusicBrainzService.lookupKey(title, ""),
            musicDirector = musicDirector,
            composer = composer,
            lyricist = lyricist,
            arranger = arranger,
            producer = producer,
            singer = singer,
        )
    }

    private fun cleanCreditValue(raw: String): String? {
        val cleaned = raw
            .replace(Regex("""\s*\([^)]*\)"""), "")
            .replace(Regex("""\s*\[[^\]]*]"""), "")
            .let { stripSentenceTail(it) }
            .trim()
            .trimEnd('.', ',', ';', '-', '–', '|')
            .trim()

        if (cleaned.length < 2) return null
        val lower = cleaned.lowercase()
        if (lower in setOf("unknown", "na", "n/a", "various", "auto-generated by youtube")) {
            return null
        }

        return cleaned.split(Regex("\\s*(?:,|&|/|\\band\\b)\\s*", RegexOption.IGNORE_CASE))
            .mapNotNull { sanitizeNameFragment(it) }
            .filter { it.length in 2..50 }
            .distinct()
            .takeIf { it.isNotEmpty() }
            ?.joinToString("|")
    }

    /**
     * Strips trailing sentence fragments like `". The album ..."` while preserving
     * single-letter initials such as `"A. R. Rahman"` or `"S. P. Balasubrahmanyam"`.
     */
    fun stripSentenceTail(raw: String): String {
        val cutSentence = raw.replace(Regex("""(?<!\b[A-Za-z])\.\s+.*"""), "")
        return cutSentence
            .replace(Regex("""\s+(?:the\s+album|album|soundtrack|from\s+the\s+album)\b.*""", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    fun sanitizeNameFragment(raw: String): String? {
        val text = stripSentenceTail(raw)
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.', ',', ';', '-', '–', '|')
            .trim()
        if (text.length < 2) return null
        val stopWords = setOf(
            "the", "album", "song", "film", "movie", "soundtrack",
            "released", "unknown", "various", "featured", "from"
        )
        if (text.lowercase() in stopWords) return null
        return text
    }

    fun cleanSongTitle(rawTitle: String): String {
        if (rawTitle.isBlank()) return ""
        return rawTitle
            .replace(Regex("""\(\s*(?:from|official|lyrical|lyric|full|video|audio|hd|4k|status|feat\.?|ft\.?)[^)]*\)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\[[^\]]*]"""), "")
            .substringBefore("|")
            .substringBefore(" - ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun extractAlbumOrMovie(rawTitle: String, description: String?): String? {
        val fromTitle = Regex("""\(\s*From\s+["']?([^"')]+)["']?\s*\)""", RegexOption.IGNORE_CASE)
            .find(rawTitle)?.groupValues?.getOrNull(1)?.trim()
        if (!fromTitle.isNullOrBlank()) return fromTitle

        if (!description.isNullOrBlank()) {
            val fromDesc = Regex("""(?im)^(?:Album|Movie|Film)\s*[:\-]\s*([^\n|]{2,60})""")
                .find(description)?.groupValues?.getOrNull(1)?.trim()
            if (!fromDesc.isNullOrBlank()) return fromDesc
        }

        return null
    }

    fun mergeCredits(
        songId: String,
        title: String,
        vararg sources: SongCredits?,
    ): SongCredits? {
        val valid = sources.filterNotNull()
        if (valid.isEmpty()) return null

        fun firstNonBlank(selector: (SongCredits) -> String?): String? =
            valid.firstNotNullOfOrNull { selector(it)?.takeIf { v -> v.isNotBlank() } }

        return SongCredits(
            songId = songId,
            lookupKey = MusicBrainzService.lookupKey(title, ""),
            musicDirector = firstNonBlank { it.musicDirector },
            composer = firstNonBlank { it.composer },
            lyricist = firstNonBlank { it.lyricist },
            arranger = firstNonBlank { it.arranger },
            producer = firstNonBlank { it.producer },
            conductor = firstNonBlank { it.conductor },
            singer = firstNonBlank { it.singer },
            primaryArtist = firstNonBlank { it.primaryArtist },
            isBand = valid.any { it.isBand },
        )
    }

    private fun stripHtml(input: String): String =
        input.replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    @Serializable
    private data class OEmbedResponse(
        val title: String? = null,
        val author_name: String? = null,
    )

    @Serializable
    private data class WikiSearchResponse(
        val query: WikiSearchQuery? = null,
    )

    @Serializable
    private data class WikiSearchQuery(
        val search: List<WikiSearchItem>? = null,
    )

    @Serializable
    private data class WikiSearchItem(
        val title: String,
    )

    @Serializable
    private data class WikiRevisionResponse(
        val query: WikiRevisionQuery? = null,
    )

    @Serializable
    private data class WikiRevisionQuery(
        val pages: List<WikiPage>? = null,
    )

    @Serializable
    private data class WikiPage(
        val title: String? = null,
        val extract: String? = null,
        val revisions: List<WikiRevision>? = null,
    )

    @Serializable
    private data class WikiRevision(
        val slots: WikiSlots? = null,
    )

    @Serializable
    private data class WikiSlots(
        val main: WikiContent? = null,
    )

    @Serializable
    private data class WikiContent(
        val content: String? = null,
    )
}
