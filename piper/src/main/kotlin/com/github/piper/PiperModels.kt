package com.github.piper

import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

@Serializable
enum class TimeBucket {
    MORNING,    // 05:00 - 11:59
    AFTERNOON,  // 12:00 - 16:59
    EVENING,    // 17:00 - 21:59
    LATE_NIGHT; // 22:00 - 04:59

    companion object {
        fun fromHour(hour: Int): TimeBucket = when (hour.mod(24)) {
            in 5..11 -> MORNING
            in 12..16 -> AFTERNOON
            in 17..21 -> EVENING
            else -> LATE_NIGHT
        }

        fun fromTimestamp(timestampMs: Long, zone: ZoneId): TimeBucket =
            fromHour(Instant.ofEpochMilli(timestampMs).atZone(zone).hour)

        fun fromTimestamp(timestampMs: Long, utcOffsetSeconds: Int? = null): TimeBucket {
            val zone = if (utcOffsetSeconds != null) {
                ZoneOffset.ofTotalSeconds(utcOffsetSeconds)
            } else {
                ZoneId.systemDefault()
            }
            val hour = Instant.ofEpochMilli(timestampMs).atZone(zone).hour
            return fromHour(hour)
        }
    }
}

@Serializable
data class PiperArtist(
    val id: String? = null,
    val name: String
) {
    companion object {
        private val ARTIST_SPLIT_REGEX = Regex(
            pattern = """\s*(?:,|&|\||•|;|\bfeat\.?\b|\bft\.?\b|\bfeaturing\b)\s*""",
            option = RegexOption.IGNORE_CASE
        )

        fun parseList(artistsText: String?): List<PiperArtist> {
            if (artistsText.isNullOrBlank()) return emptyList()
            return artistsText
                .split(ARTIST_SPLIT_REGEX)
                .map { it.trim() }
                .filter { it.isNotEmpty() && !PiperNormalization.isPlaceholderArtist(it) }
                .distinctBy { PiperNormalization.normalizeText(it) }
                .map { PiperArtist(name = it) }
        }
    }
}

@Serializable
data class PiperAlbum(
    val id: String? = null,
    val title: String
)

@Serializable
data class PiperTrack(
    val id: String,
    val title: String,
    val artists: List<PiperArtist> = emptyList(),
    val album: PiperAlbum? = null,
    val durationMs: Long? = null,
    val genres: Set<String> = emptySet(),
    val tags: Set<String> = emptySet(),
    val releaseYear: Int? = null,
    val language: String? = null
) {
    val allTags: Set<String>
        get() = buildSet {
            genres.forEach { g -> g.trim().takeIf { it.isNotEmpty() && !PiperNormalization.isPlaceholderTag(it) }?.let(::add) }
            tags.forEach { t -> t.trim().takeIf { it.isNotEmpty() && !PiperNormalization.isPlaceholderTag(it) }?.let(::add) }
        }

    companion object {
        fun fromMetadata(
            id: String,
            title: String,
            artistsText: String? = null,
            artistNames: List<String> = emptyList(),
            albumId: String? = null,
            albumTitle: String? = null,
            durationMs: Long? = null,
            genres: Set<String> = emptySet(),
            tags: Set<String> = emptySet(),
            releaseYear: Int? = null,
            language: String? = null
        ): PiperTrack {
            val resolvedArtists = when {
                artistNames.isNotEmpty() -> artistNames
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !PiperNormalization.isPlaceholderArtist(it) }
                    .distinctBy { PiperNormalization.normalizeText(it) }
                    .map { PiperArtist(name = it) }

                else -> PiperArtist.parseList(artistsText)
            }
            val cleanAlbumTitle = albumTitle?.trim()?.takeIf {
                it.isNotEmpty() && !PiperNormalization.isPlaceholderAlbum(it)
            }
            val cleanAlbumId = albumId?.trim()?.takeIf { it.isNotEmpty() }
            val resolvedAlbum = cleanAlbumTitle?.let {
                PiperAlbum(id = cleanAlbumId, title = it)
            } ?: cleanAlbumId?.let {
                PiperAlbum(id = it, title = it)
            }
            return PiperTrack(
                id = id,
                title = title,
                artists = resolvedArtists,
                album = resolvedAlbum,
                durationMs = durationMs,
                genres = genres,
                tags = tags,
                releaseYear = releaseYear,
                language = PiperLanguage.canonicalizeExplicit(language)
            )
        }
    }
}

@Serializable
enum class PlaybackEndReason {
    COMPLETED,
    SKIPPED,
    INTERRUPTED,
    REPLACED,
    UNKNOWN
}

@Serializable
enum class InteractionContext {
    UNKNOWN,
    LIBRARY,
    SEARCH_TRACK,
    SEARCH_ALBUM,
    SEARCH_ARTIST,
    ALBUM_PAGE,
    ARTIST_PAGE,
    RECOMMENDATION,
    RADIO_AUTOPLAY,
    USER_QUEUE,
    PLAYLIST
}

@Serializable
enum class SearchTargetType {
    TRACK,
    ALBUM,
    ARTIST,
    GENRE,
    GENERAL
}

internal object PiperNormalization {
    private val COMBINING_MARKS = Regex("\\p{Mn}+")
    private val MULTI_WHITESPACE = Regex("\\s+")
    private val TITLE_NOISE = Regex(
        pattern = """\s*[(\[]\s*(?:official\s*(?:music\s*)?(?:video|audio)|lyrics?|lyric\s*video|hd|4k|hq|explicit|clean|remaster(?:ed)?(?:\s*\d{4})?|live(?:\s+at\s+[^)\]]+)?|visualizer|audio)\s*[)\]]""",
        option = RegexOption.IGNORE_CASE
    )

    private val PLACEHOLDER_ARTISTS = setOf(
        "unknown",
        "unknown artist",
        "<unknown>",
        "various artists",
        "various",
        "va",
        "none",
        "n/a",
        "null",
        "-"
    )

    private val PLACEHOLDER_ALBUMS = setOf(
        "unknown",
        "unknown album",
        "<unknown>",
        "none",
        "n/a",
        "null",
        "-"
    )

    private val PLACEHOLDER_TAGS = setOf(
        "unknown",
        "<unknown>",
        "other",
        "none",
        "n/a"
    )

    fun normalizeText(raw: String): String {
        val decomposed = Normalizer.normalize(raw.trim(), Normalizer.Form.NFD)
        return COMBINING_MARKS.replace(decomposed, "")
            .lowercase(Locale.ROOT)
            .replace(MULTI_WHITESPACE, " ")
            .trim()
    }

    fun normalizeTrackTitle(raw: String): String {
        val stripped = TITLE_NOISE.replace(raw, " ")
        return normalizeText(stripped)
    }

    fun isPlaceholderArtist(raw: String): Boolean {
        val norm = normalizeText(raw)
        return norm.isEmpty() || norm in PLACEHOLDER_ARTISTS
    }

    fun isPlaceholderAlbum(raw: String): Boolean {
        val norm = normalizeText(raw)
        return norm.isEmpty() || norm in PLACEHOLDER_ALBUMS
    }

    fun isPlaceholderTag(raw: String): Boolean {
        val norm = normalizeText(raw)
        return norm.isEmpty() || norm in PLACEHOLDER_TAGS
    }

    fun artistKey(artist: PiperArtist, existingById: Map<String, String>): String? {
        val cleanId = artist.id?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanId != null) {
            existingById[cleanId]?.let { return it }
        }
        val cleanName = normalizeText(artist.name)
        return when {
            cleanName.isNotEmpty() && cleanName !in PLACEHOLDER_ARTISTS -> "artist:$cleanName"
            cleanId != null -> "artist_id:$cleanId"
            else -> null
        }
    }

    fun albumKey(album: PiperAlbum, existingById: Map<String, String>): String? {
        val cleanId = album.id?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanId != null) {
            existingById[cleanId]?.let { return it }
        }
        val cleanTitle = normalizeText(album.title)
        return when {
            cleanTitle.isNotEmpty() && cleanTitle !in PLACEHOLDER_ALBUMS -> "album:$cleanTitle"
            cleanId != null -> "album_id:$cleanId"
            else -> null
        }
    }

    fun tagKey(tag: String): String = "tag:${normalizeText(tag)}"
}

internal object PiperLanguage {
    private val NON_ALPHA_SPLIT = Regex("[^\\p{L}0-9]+")

    private val ISO_CODES = mapOf(
        "ml" to "malayalam", "mal" to "malayalam",
        "en" to "english", "eng" to "english",
        "hi" to "hindi", "hin" to "hindi",
        "ta" to "tamil", "tam" to "tamil",
        "te" to "telugu", "tel" to "telugu",
        "kn" to "kannada", "kan" to "kannada",
        "pa" to "punjabi", "pan" to "punjabi",
        "bn" to "bengali", "ben" to "bengali",
        "mr" to "marathi", "mar" to "marathi",
        "gu" to "gujarati", "guj" to "gujarati",
        "ur" to "urdu", "urd" to "urdu",
        "or" to "odia", "ory" to "odia",
        "ko" to "korean", "kor" to "korean",
        "ja" to "japanese", "jpn" to "japanese",
        "es" to "spanish", "spa" to "spanish",
        "fr" to "french", "fra" to "french",
        "de" to "german", "deu" to "german",
        "ar" to "arabic", "ara" to "arabic",
        "pt" to "portuguese", "por" to "portuguese",
        "it" to "italian", "ita" to "italian",
        "tr" to "turkish", "tur" to "turkish",
        "id" to "indonesian", "ind" to "indonesian",
        "ru" to "russian", "rus" to "russian",
        "zh" to "chinese", "zho" to "chinese",
        "th" to "thai", "tha" to "thai"
    )

    private val KEYWORDS = mapOf(
        "malayalam" to "malayalam", "mollywood" to "malayalam",
        "english" to "english",
        "hindi" to "hindi", "bollywood" to "hindi",
        "tamil" to "tamil", "kollywood" to "tamil",
        "telugu" to "telugu", "tollywood" to "telugu",
        "kannada" to "kannada", "sandalwood" to "kannada",
        "punjabi" to "punjabi", "pollywood" to "punjabi",
        "bengali" to "bengali", "bangla" to "bengali",
        "marathi" to "marathi",
        "gujarati" to "gujarati",
        "urdu" to "urdu",
        "odia" to "odia", "oriya" to "odia",
        "korean" to "korean", "kpop" to "korean", "k-pop" to "korean",
        "japanese" to "japanese", "jpop" to "japanese", "j-pop" to "japanese",
        "spanish" to "spanish", "espanol" to "spanish", "reggaeton" to "spanish",
        "french" to "french", "francais" to "french",
        "german" to "german", "deutsch" to "german",
        "arabic" to "arabic",
        "portuguese" to "portuguese",
        "italian" to "italian",
        "turkish" to "turkish",
        "indonesian" to "indonesian",
        "russian" to "russian",
        "chinese" to "chinese", "mandarin" to "chinese", "cantonese" to "chinese",
        "thai" to "thai"
    )

    private val IGNORED_EXPLICIT = setOf("unknown", "und", "zxx", "mul", "none", "n/a", "other")

    fun languageKey(language: String): String = "lang:${PiperNormalization.normalizeText(language)}"

    fun displayName(language: String): String {
        val norm = PiperNormalization.normalizeText(language).removePrefix("lang:")
        return norm.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

    fun canonicalizeExplicit(raw: String?): String? {
        val norm = raw?.let(PiperNormalization::normalizeText) ?: return null
        if (norm.isEmpty() || norm in IGNORED_EXPLICIT) return null
        KEYWORDS[norm]?.let { return it }
        val baseCode = norm.substringBefore('-').substringBefore('_')
        ISO_CODES[baseCode]?.let { return it }
        return norm.takeIf { it.length >= 2 }
    }

    fun detectFromScript(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val counts = HashMap<String, Int>(4)
        for (ch in text) {
            val lang = when (ch.code) {
                in 0x0D00..0x0D7F -> "malayalam"
                in 0x0B80..0x0BFF -> "tamil"
                in 0x0C00..0x0C7F -> "telugu"
                in 0x0C80..0x0CFF -> "kannada"
                in 0x0900..0x097F -> "hindi"
                in 0x0980..0x09FF -> "bengali"
                in 0x0A00..0x0A7F -> "punjabi"
                in 0x0A80..0x0AFF -> "gujarati"
                in 0x0B00..0x0B7F -> "odia"
                in 0xAC00..0xD7AF, in 0x1100..0x11FF, in 0x3130..0x318F -> "korean"
                in 0x3040..0x30FF -> "japanese"
                in 0x0600..0x06FF -> "arabic"
                in 0x0400..0x04FF -> "russian"
                in 0x0E00..0x0E7F -> "thai"
                in 0x4E00..0x9FFF -> "chinese"
                else -> null
            }
            if (lang != null) {
                counts[lang] = (counts[lang] ?: 0) + 1
            }
        }
        if (counts.isEmpty()) return null
        // Japanese mixes Kana + Kanji; prefer Japanese when Kana is present alongside Chinese characters.
        if (counts.containsKey("japanese") && counts.containsKey("chinese")) {
            counts["japanese"] = (counts["japanese"] ?: 0) + (counts.remove("chinese") ?: 0)
        }
        return counts.maxByOrNull { it.value }?.key
    }

    fun detectFromKeywords(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val norm = PiperNormalization.normalizeText(text)
        if (norm.isEmpty()) return null
        if (norm.contains("k-pop")) return "korean"
        if (norm.contains("j-pop")) return "japanese"
        for (token in norm.split(NON_ALPHA_SPLIT)) {
            if (token.isEmpty()) continue
            KEYWORDS[token]?.let { return it }
        }
        return null
    }

    fun inferFromText(text: String?): String? =
        detectFromScript(text) ?: detectFromKeywords(text)

    /**
     * Resolves a track's canonical language from explicit metadata, tags, Unicode script,
     * title/album keywords, or learned artist-to-language associations.
     */
    fun inferTrackLanguage(
        track: PiperTrack,
        artistKeys: List<String>,
        artistLanguages: Map<String, String> = emptyMap(),
        existingTrackLanguage: String? = null
    ): String? {
        canonicalizeExplicit(track.language)?.let { return it }
        canonicalizeExplicit(existingTrackLanguage)?.let { return it }

        for (tag in track.allTags) {
            canonicalizeExplicit(tag)?.let { return it }
            inferFromText(tag)?.let { return it }
        }

        detectFromScript(track.title)?.let { return it }
        detectFromScript(track.album?.title)?.let { return it }
        for (artist in track.artists) {
            detectFromScript(artist.name)?.let { return it }
        }

        detectFromKeywords(track.title)?.let { return it }
        detectFromKeywords(track.album?.title)?.let { return it }

        for (artistKey in artistKeys) {
            artistLanguages[artistKey]?.let { return it }
        }
        return null
    }
}
