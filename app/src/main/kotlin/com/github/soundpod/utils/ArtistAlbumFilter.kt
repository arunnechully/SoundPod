package com.github.soundpod.utils

import com.github.innertube.Innertube
import com.github.soundpod.models.Album
import com.github.soundpod.models.Artist
import java.text.Normalizer
import java.util.Locale

object ArtistAlbumFilter {

    private enum class AlbumEdition {
        SONGS_OR_MAIN,
        OST_SCORE,
        INSTRUMENTAL,
        LIVE_ACOUSTIC,
        REMIX,
    }

    private val LANGUAGE_TAGS = setOf(
        "tamil", "hindi", "telugu", "malayalam", "kannada", "punjabi",
        "bengali", "marathi", "gujarati", "english", "spanish", "korean",
        "japanese", "french", "german", "arabic", "urdu",
    )

    private val PRIMARY_ARTIST_SPLIT_REGEX = Regex("""\s*(?:[,&/;•·∙]|\bfeat\.?|\bft\.?)\s*""", RegexOption.IGNORE_CASE)

    fun filterUniqueInnertubeArtists(artists: List<Innertube.ArtistItem>): List<Innertube.ArtistItem> {
        if (artists.size <= 1) return artists.filter { it.key.isNotEmpty() }
        return deduplicateByCanonicalKey(
            items = artists,
            getId = { it.key },
            getName = { it.info?.name },
            scoreItem = ::scoreInnertubeArtist,
        )
    }

    fun filterUniqueLocalArtists(artists: List<Artist>): List<Artist> {
        if (artists.size <= 1) return artists
        return deduplicateByCanonicalKey(
            items = artists,
            getId = { it.id },
            getName = { it.name },
            scoreItem = ::scoreLocalArtist,
        )
    }

    private inline fun <T> deduplicateByCanonicalKey(
        items: List<T>,
        getId: (T) -> String,
        getName: (T) -> String?,
        scoreItem: (T) -> Int,
    ): List<T> {
        val result = mutableListOf<T>()
        val seenIds = mutableSetOf<String>()
        val keyToIndex = mutableMapOf<String, Int>()
        val indexToScore = mutableMapOf<Int, Int>()

        for (item in items) {
            val id = getId(item)
            if (id.isEmpty() || !seenIds.add(id)) continue

            val canonical = canonicalArtistKey(getName(item))
            val dedupKey = canonical.ifBlank { "id:$id" }
            val score = scoreItem(item)

            val existingIdx = keyToIndex[dedupKey]
            if (existingIdx == null) {
                val newIdx = result.size
                result.add(item)
                keyToIndex[dedupKey] = newIdx
                indexToScore[newIdx] = score
            } else {
                val prevScore = indexToScore[existingIdx] ?: Int.MIN_VALUE
                if (score > prevScore) {
                    result[existingIdx] = item
                    indexToScore[existingIdx] = score
                }
            }
        }
        return result
    }
    private data class AlbumSlot<T>(
        val item: T,
        val artistKey: String,
        val score: Int,
        val resultIndex: Int,
    )

    fun filterUniqueInnertubeAlbums(albums: List<Innertube.AlbumItem>): List<Innertube.AlbumItem> {
        if (albums.size <= 1) return albums.filter { it.key.isNotEmpty() }

        val result = mutableListOf<Innertube.AlbumItem>()
        val seenIds = mutableSetOf<String>()
        val buckets = mutableMapOf<String, MutableList<AlbumSlot<Innertube.AlbumItem>>>()

        for (album in albums) {
            if (album.key.isEmpty() || !seenIds.add(album.key)) continue

            val title = album.info?.name.orEmpty()
            val bucketKey = albumBucketKey(title, fallbackId = album.key)
            val artistKey = canonicalArtistKey(
                album.authors?.firstOrNull { !it.name.isNullOrBlank() }?.name
            )
            val score = scoreInnertubeAlbum(album)

            val group = buckets.getOrPut(bucketKey) { mutableListOf() }
            val matchingSlotIdx = group.indexOfFirst { slot ->
                artistsCompatible(slot.artistKey, artistKey)
            }

            if (matchingSlotIdx == -1) {
                val resultIdx = result.size
                result.add(album)
                group.add(AlbumSlot(album, artistKey, score, resultIdx))
            } else {
                val existingSlot = group[matchingSlotIdx]
                if (score > existingSlot.score) {
                    result[existingSlot.resultIndex] = album
                    group[matchingSlotIdx] = existingSlot.copy(
                        item = album,
                        artistKey = artistKey.ifBlank { existingSlot.artistKey },
                        score = score,
                    )
                }
            }
        }
        return result
    }

    fun filterUniqueLocalAlbums(albums: List<Album>): List<Album> {
        if (albums.size <= 1) return albums

        val result = mutableListOf<Album>()
        val seenIds = mutableSetOf<String>()
        val buckets = mutableMapOf<String, MutableList<AlbumSlot<Album>>>()

        for (album in albums) {
            if (album.id.isEmpty() || !seenIds.add(album.id)) continue

            val title = album.title.orEmpty()
            val bucketKey = albumBucketKey(title, fallbackId = album.id)
            val artistKey = canonicalArtistKey(
                album.authorsText
                    ?.split(PRIMARY_ARTIST_SPLIT_REGEX)
                    ?.firstOrNull { it.isNotBlank() }
            )
            val score = scoreLocalAlbum(album)

            val group = buckets.getOrPut(bucketKey) { mutableListOf() }
            val matchingSlotIdx = group.indexOfFirst { slot ->
                artistsCompatible(slot.artistKey, artistKey)
            }

            if (matchingSlotIdx == -1) {
                val resultIdx = result.size
                result.add(album)
                group.add(AlbumSlot(album, artistKey, score, resultIdx))
            } else {
                val existingSlot = group[matchingSlotIdx]
                if (score > existingSlot.score) {
                    result[existingSlot.resultIndex] = album
                    group[matchingSlotIdx] = existingSlot.copy(
                        item = album,
                        artistKey = artistKey.ifBlank { existingSlot.artistKey },
                        score = score,
                    )
                }
            }
        }
        return result
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Innertube.Item> filterUniqueInnertubeItems(items: List<T>): List<T> {
        if (items.isEmpty()) return emptyList()
        return when (items.firstOrNull { it.key.isNotEmpty() }) {
            is Innertube.ArtistItem -> filterUniqueInnertubeArtists(
                items.filterIsInstance<Innertube.ArtistItem>()
            ) as List<T>
            is Innertube.AlbumItem -> filterUniqueInnertubeAlbums(
                items.filterIsInstance<Innertube.AlbumItem>()
            ) as List<T>
            else -> items.filter { it.key.isNotEmpty() }.distinctBy { it.key }
        }
    }
    fun canonicalArtistKey(rawName: String?): String {
        if (rawName.isNullOrBlank()) return ""
        val ascii = foldAccents(rawName).lowercase(Locale.ROOT)
        val cleaned = ascii
            .replace(Regex("""[\s\-–—|]+(?:topic|official(?:\s+(?:artist\s+)?channel)?)$"""), "")
            .replace(Regex("""\(\s*(?:topic|official|music)\s*\)$"""), "")
            .replace(Regex("""\[\s*(?:topic|official|music)\s*]$"""), "")
            .replace(Regex("""(?<=.{3})vevo$"""), "")
            .replace(Regex("""\s+official(?:\s+(?:artist\s+)?channel)?$"""), "")
            .replace(Regex("""[^a-z0-9]"""), "")
        return cleaned.trim()
    }

    private fun albumBucketKey(rawTitle: String, fallbackId: String): String {
        if (rawTitle.isBlank()) return "id:$fallbackId"
        val edition = classifyAlbumEdition(rawTitle)
        val language = extractLanguageTag(rawTitle)
        val baseTitle = canonicalAlbumBaseTitle(rawTitle)
        if (baseTitle.isBlank()) return "id:$fallbackId"
        return "${baseTitle}|${edition.name}|${language.orEmpty()}"
    }

    private fun classifyAlbumEdition(rawTitle: String): AlbumEdition {
        val folded = foldAccents(rawTitle).lowercase(Locale.ROOT)
        return when {
            Regex("""\b(?:ost|bgm|background\s+score|original\s+(?:motion\s+picture\s+|series\s+|film\s+)?score|score\s+from\s+the\s+(?:motion\s+picture|film)|film\s+score|movie\s+score)\b""")
                .containsMatchIn(folded) ||
                Regex("""[(\[\-–—]\s*score\b""").containsMatchIn(folded) -> AlbumEdition.OST_SCORE

            Regex("""[(\[\-–—]\s*(?:instrumental|karaoke)\b|\binstrumental\s+(?:version|edition|album)\b""")
                .containsMatchIn(folded) -> AlbumEdition.INSTRUMENTAL

            Regex("""[(\[\-–—]\s*(?:live(?:\s+at|\s+in|\s+from)?|unplugged|acoustic(?:\s+sessions?)?)\b""")
                .containsMatchIn(folded) -> AlbumEdition.LIVE_ACOUSTIC

            Regex("""[(\[\-–—]\s*(?:remix(?:es|ed)?|reimagined)\b""")
                .containsMatchIn(folded) -> AlbumEdition.REMIX

            else -> AlbumEdition.SONGS_OR_MAIN
        }
    }

    private fun extractLanguageTag(rawTitle: String): String? {
        val folded = foldAccents(rawTitle).lowercase(Locale.ROOT)
        val bracketMatches = Regex("""[(\[]([^)\]]+)[)\]]""").findAll(folded)
        for (match in bracketMatches) {
            val inner = match.groupValues[1].trim()
            val found = LANGUAGE_TAGS.firstOrNull { lang ->
                Regex("""\b$lang\b""").containsMatchIn(inner)
            }
            if (found != null) return found
        }
        return null
    }

    private fun canonicalAlbumBaseTitle(rawTitle: String): String {
        var text = foldAccents(rawTitle).lowercase(Locale.ROOT)
        val editionKeywordRegex = Regex(
            """\b(?:original|motion\s+picture|series|soundtrack|score|background\s+score|bgm|ost|""" +
                """deluxe|super\s+deluxe|expanded|special|collector'?s|anniversary|platinum|standard|""" +
                """complete|bonus\s+track|edition|version|explicit|clean|remaster(?:ed)?|""" +
                """single|ep|instrumental|karaoke|live|unplugged|acoustic|remix(?:es|ed)?|reimagined|""" +
                LANGUAGE_TAGS.joinToString("|") +
                """)\b"""
        )

        text = Regex("""[(\[]([^)\]]+)[)\]]""").replace(text) { match ->
            val inner = match.groupValues[1].trim()
            if (editionKeywordRegex.containsMatchIn(inner) || Regex("""^\d{4}$""").matches(inner)) {
                " "
            } else {
                match.value
            }
        }
        text = text.replace(
            Regex(
                """\s*[\-–—]\s*(?:ost|bgm|single|ep|(?:super\s+)?deluxe(?:\s+edition)?|expanded(?:\s+edition)?|""" +
                    """special(?:\s+edition)?|explicit|clean|remaster(?:ed)?(?:\s+\d{4})?|""" +
                    """original\s+(?:motion\s+picture\s+|series\s+)?(?:soundtrack|score)|""" +
                    """(?:soundtrack|score)\s+from\s+the\s+(?:motion\s+picture|film)|""" +
                    """background\s+score|soundtrack)\s*$"""
            ),
            ""
        )
        text = text.replace(
            Regex(
                """\s+(?:original\s+(?:motion\s+picture\s+|series\s+)?(?:soundtrack|score)|""" +
                    """background\s+score|ost|bgm)\s*$"""
            ),
            ""
        )

        return text.replace(Regex("""[^a-z0-9]"""), "").trim()
    }

    private fun artistsCompatible(a: String, b: String): Boolean {
        return a.isEmpty() || b.isEmpty() || a == b || a.contains(b) || b.contains(a)
    }

    private fun foldAccents(input: String): String {
        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
        return decomposed.replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
    }

    private fun isSoundcoreId(id: String): Boolean =
        id.startsWith("soundcore") || id.startsWith("saavn")
    private fun scoreInnertubeArtist(artist: Innertube.ArtistItem): Int {
        var score = 0
        if (!artist.thumbnail?.url.isNullOrBlank()) score += 10
        if (!isSoundcoreId(artist.key)) score += 6
        if (!artist.subscribersCountText.isNullOrBlank()) score += 4
        val name = artist.info?.name.orEmpty()
        if (name.isNotBlank() && !Regex("""(?i)\b(?:topic|vevo|official)\b""").containsMatchIn(name)) {
            score += 3
        }
        return score
    }

    private fun scoreLocalArtist(artist: Artist): Int {
        var score = 0
        if (artist.followedAt != null) score += 25
        if (artist.bookmarkedAt != null) score += 20
        if (!artist.thumbnailUrl.isNullOrBlank()) score += 10
        if (!artist.id.startsWith("local_artist:")) score += 6
        val name = artist.name.orEmpty()
        if (name.isNotBlank() && !Regex("""(?i)\b(?:topic|vevo|official)\b""").containsMatchIn(name)) {
            score += 3
        }
        return score
    }

    private fun scoreInnertubeAlbum(album: Innertube.AlbumItem): Int {
        var score = 0
        if (!album.thumbnail?.url.isNullOrBlank()) score += 10
        if (!isSoundcoreId(album.key)) score += 6
        if (!album.authors.isNullOrEmpty()) score += 4
        if (!album.year.isNullOrBlank()) score += 3
        val title = album.info?.name.orEmpty()
        if (!Regex("""(?i)[(\[](?:explicit|clean|remaster)""").containsMatchIn(title)) {
            score += 2
        }
        return score
    }

    private fun scoreLocalAlbum(album: Album): Int {
        var score = 0
        if (album.bookmarkedAt != null) score += 25
        if (!album.thumbnailUrl.isNullOrBlank()) score += 10
        if (!album.id.startsWith("local_album:")) score += 6
        if (!album.authorsText.isNullOrBlank()) score += 4
        if (!album.year.isNullOrBlank()) score += 3
        val title = album.title.orEmpty()
        if (!Regex("""(?i)[(\[](?:explicit|clean|remaster)""").containsMatchIn(title)) {
            score += 2
        }
        return score
    }
}

fun List<Innertube.ArtistItem>.filterUniqueArtists(): List<Innertube.ArtistItem> =
    ArtistAlbumFilter.filterUniqueInnertubeArtists(this)

fun List<Artist>.filterUniqueLocalArtists(): List<Artist> =
    ArtistAlbumFilter.filterUniqueLocalArtists(this)

fun List<Innertube.AlbumItem>.filterUniqueAlbums(): List<Innertube.AlbumItem> =
    ArtistAlbumFilter.filterUniqueInnertubeAlbums(this)

fun List<Album>.filterUniqueLocalAlbums(): List<Album> =
    ArtistAlbumFilter.filterUniqueLocalAlbums(this)
