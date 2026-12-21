package com.github.soundpod.utils

import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.github.innertube.Innertube
import com.github.innertube.requests.playlistPageContinuation
import com.github.innertube.utils.plus
import com.github.soundpod.models.Album
import com.github.soundpod.models.Song
import java.io.IOException
import java.nio.channels.UnresolvedAddressException

private val AUTHOR_JOINER_WORDS = setOf("&", "and", "x", "×", "feat.", "ft.")
private val AUTHOR_SEPARATOR_SYMBOLS = setOf("/", "•", "·", "∙")

fun List<Innertube.Info<*>>?.formatAuthors(): String? {
    val names = this?.mapNotNull { it.name?.trim() }?.filter { it.isNotEmpty() } ?: return null
    if (names.isEmpty()) return null
    return buildString {
        names.forEachIndexed { index, part ->
            val lower = part.lowercase()
            when {
                isEmpty() -> append(part)
                part == "," || part == ";" -> append(part)
                part in AUTHOR_SEPARATOR_SYMBOLS || lower in AUTHOR_JOINER_WORDS -> {
                    append(' ').append(part)
                }

                else -> {
                    val prev = names.getOrNull(index - 1).orEmpty()
                    val prevLower = prev.lowercase()
                    if (prev == "," || prev == ";" ||
                        prev in AUTHOR_SEPARATOR_SYMBOLS ||
                        prevLower in AUTHOR_JOINER_WORDS
                    ) {
                        append(' ')
                    } else {
                        append(", ")
                    }
                    append(part)
                }
            }
        }
    }.trim().removeSuffix("-").removeSuffix(" -").trim().ifEmpty { null }
}

private val LEFTOVER_BULLET_SEPARATOR_REGEX = Regex("\\s*[•·∙]\\s*([,;&/])\\s*[•·∙]\\s*")
private val LEFTOVER_BULLET_REGEX = Regex("\\s*[•·∙]\\s*")

fun String.cleanArtistSeparators(): String =
    replace(LEFTOVER_BULLET_SEPARATOR_REGEX) { match ->
        val sep = match.groupValues[1]
        if (sep == "," || sep == ";") "$sep " else " $sep "
    }
        .replace(LEFTOVER_BULLET_REGEX, ", ")
        .trim()

val Innertube.SongItem.asMediaItem: MediaItem
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    get() = MediaItem.Builder()
        .setMediaId(key)
        .setUri(key)
        .setCustomCacheKey(key)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(info?.name)
                .setArtist(authors.formatAuthors())
                .setAlbumTitle(album?.name)
                .setArtworkUri(thumbnail?.url?.toUri())
                .setExtras(
                    Bundle().apply {
                        album?.endpoint?.browseId?.let { putString("albumId", it) }
                        durationText?.let { putString("durationText", it) }

                        val names = authors?.mapNotNull { it.name }
                        if (!names.isNullOrEmpty()) putStringArrayList("artistNames", ArrayList(names))

                        val ids = authors?.mapNotNull { it.endpoint?.browseId }
                        if (!ids.isNullOrEmpty()) putStringArrayList("artistIds", ArrayList(ids))
                    }
                )
                .build()
        )
        .build()

val Innertube.VideoItem.asMediaItem: MediaItem
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    get() = MediaItem.Builder()
        .setMediaId(key)
        .setUri(key)
        .setCustomCacheKey(key)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(info?.name)
                .setArtist(authors.formatAuthors())
                .setArtworkUri(thumbnail?.url?.toUri())
                .setExtras(
                    Bundle().apply {
                        durationText?.let { putString("durationText", it) }

                        if (isOfficialMusicVideo) {
                            val names = authors?.filter { it.endpoint != null }?.mapNotNull { it.name }
                            if (!names.isNullOrEmpty()) putStringArrayList("artistNames", ArrayList(names))

                            val ids = authors?.mapNotNull { it.endpoint?.browseId }
                            if (!ids.isNullOrEmpty()) putStringArrayList("artistIds", ArrayList(ids))
                        }
                    }
                )
                .build()
        )
        .build()

val Song.asMediaItem: MediaItem
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    get() = asMediaItemWithAlbum(null)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
fun Song.asMediaItemWithAlbum(album: Album?): MediaItem = MediaItem.Builder()
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artistsText?.cleanArtistSeparators())
            .apply {
                album?.title?.takeIf { it.isNotBlank() }?.let { setAlbumTitle(it) }
            }
            .setArtworkUri(thumbnailUrl?.toUri())
            .setExtras(
                Bundle().apply {
                    durationText?.let { putString("durationText", it) }
                    album?.id?.takeIf { it.isNotBlank() }?.let { putString("albumId", it) }
                    album?.year?.trim()?.toIntOrNull()?.takeIf { it in 1900..2100 }?.let {
                        putInt("releaseYear", it)
                    }
                }
            )
            .build()
    )
    .setMediaId(id)
    .setUri(id)
    .setCustomCacheKey(id)
    .build()

fun formatAsDuration(millis: Long) = DateUtils.formatElapsedTime(millis / 1000).removePrefix("0")

private const val DEFAULT_PLAYLIST_CONTINUATION_PAGES = 50

fun String?.normalizePlaylistBrowseId(): String? {
    val trimmed = this?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val extracted = if (trimmed.contains("list=")) {
        trimmed.substringAfter("list=").substringBefore("&")
    } else {
        trimmed
    }
    return extracted.removePrefix("VL").takeIf { it.isNotEmpty() }
}

/**
 * Returns true for dynamic/infinite YouTube Music radio & mix playlists (e.g. RDMM, RDAT,
 * RDTMAK, RDEM, RDAM, RDQM), while keeping finite curated RDCLAK playlists eligible for sync.
 */
fun String?.isMixBrowseId(): Boolean {
    val rawId = normalizePlaylistBrowseId() ?: return false
    return rawId.startsWith("RD", ignoreCase = true) &&
            !rawId.startsWith("RDCLAK", ignoreCase = true)
}

fun Throwable?.isNetworkError(): Boolean {
    var current = this
    val visited = HashSet<Throwable>()
    while (current != null && visited.add(current)) {
        if (current is IOException || current is UnresolvedAddressException) {
            return true
        }
        val className = current::class.simpleName.orEmpty()
        if (className.contains("Timeout", ignoreCase = true) ||
            className.contains("Connect", ignoreCase = true) ||
            className.contains("Network", ignoreCase = true)
        ) {
            return true
        }
        current = current.cause
    }
    return false
}

/**
 * Fetches remaining playlist/album continuation pages up to [maxPages], stopping early on
 * null responses, failures, repeated continuation tokens, or lack of forward progress.
 */
suspend fun Innertube.PlaylistOrAlbumPage.completeSongsPages(
    maxPages: Int = DEFAULT_PLAYLIST_CONTINUATION_PAGES,
    fetchContinuation: suspend (String) -> Result<Innertube.ItemsPage<Innertube.SongItem>?>? = { token ->
        Innertube.playlistPageContinuation(continuation = token)
    },
    onPageUpdated: (suspend (Innertube.PlaylistOrAlbumPage) -> Unit)? = null,
): Innertube.PlaylistOrAlbumPage {
    var playlistPage = this
    val seenContinuations = HashSet<String>()
    var pagesFetched = 0

    while (pagesFetched < maxPages) {
        val continuation = playlistPage.songsPage?.continuation ?: break
        if (!seenContinuations.add(continuation)) break

        val otherResult = fetchContinuation(continuation) ?: break
        if (otherResult.isFailure) break

        val otherSongsPage = otherResult.getOrNull() ?: break
        val previousSize = playlistPage.songsPage?.items?.size ?: 0
        val mergedSongsPage = playlistPage.songsPage + otherSongsPage
        playlistPage = playlistPage.copy(songsPage = mergedSongsPage)
        pagesFetched++
        onPageUpdated?.invoke(playlistPage)

        val newSize = mergedSongsPage.items?.size ?: 0
        if (newSize <= previousSize && mergedSongsPage.continuation == continuation) break
        if (otherSongsPage.items.isNullOrEmpty() && mergedSongsPage.continuation == null) break
    }

    return playlistPage
}

suspend fun Result<Innertube.PlaylistOrAlbumPage>.completed(
    maxPages: Int = DEFAULT_PLAYLIST_CONTINUATION_PAGES,
): Result<Innertube.PlaylistOrAlbumPage>? {
    val playlistPage = getOrNull() ?: return null
    return Result.success(playlistPage.completeSongsPages(maxPages = maxPages))
}

// Removed `isAtLeastAndroid6` entirely since your minSdkVersion is >= 23

inline val isAtLeastAndroid8
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

inline val isAtLeastAndroid12
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

inline val isAtLeastAndroid13
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU