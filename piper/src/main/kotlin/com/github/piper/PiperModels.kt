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
    val releaseYear: Int? = null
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
            releaseYear: Int? = null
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
                releaseYear = releaseYear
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
