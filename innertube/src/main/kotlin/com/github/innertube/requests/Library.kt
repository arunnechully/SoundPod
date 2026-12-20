package com.github.innertube.requests

import com.github.innertube.Innertube
import com.github.innertube.models.BrowseResponse
import com.github.innertube.models.ContinuationResponse
import com.github.innertube.models.GridRenderer
import com.github.innertube.models.MusicShelfRenderer
import com.github.innertube.models.SectionListRenderer
import com.github.innertube.models.YouTubeClient
import com.github.innertube.models.bodies.BrowseBody
import com.github.innertube.models.bodies.ContinuationBody
import com.github.innertube.utils.from
import com.github.innertube.utils.runCatchingNonCancellable
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody

private const val MAX_LIBRARY_PAGES = 15

private fun BrowseResponse.sectionListContents(): List<SectionListRenderer.Content> {
    return contents?.singleColumnBrowseResultsRenderer?.tabs
        ?.firstNotNullOfOrNull { it.tabRenderer?.content?.sectionListRenderer?.contents }
        ?: contents?.twoColumnBrowseResultsRenderer?.tabs
            ?.firstNotNullOfOrNull { it.tabRenderer?.content?.sectionListRenderer?.contents }
        ?: contents?.sectionListRenderer?.contents
        ?: emptyList()
}

private fun BrowseResponse.initialContinuation(): String? {
    val sectionList = contents?.singleColumnBrowseResultsRenderer?.tabs
        ?.firstNotNullOfOrNull { it.tabRenderer?.content?.sectionListRenderer }
        ?: contents?.twoColumnBrowseResultsRenderer?.tabs
            ?.firstNotNullOfOrNull { it.tabRenderer?.content?.sectionListRenderer }
        ?: contents?.sectionListRenderer

    return sectionList?.contents?.firstNotNullOfOrNull { content ->
        content.gridRenderer?.continuations?.firstOrNull()?.continuation
            ?: content.musicShelfRenderer?.continuations?.firstOrNull()?.continuation
    } ?: sectionList?.continuations?.firstOrNull()?.continuation
}

private suspend fun fetchBrowse(browseId: String): BrowseResponse {
    return Innertube.client.post(Innertube.BROWSE) {
        setBody(
            BrowseBody(
                browseId = browseId,
                context = YouTubeClient.WEB_REMIX.toContext(
                    localized = true,
                    gl = Innertube.resolvedRegionCode(),
                    hl = Innertube.resolvedLanguageCode(),
                    visitorData = Innertube.visitorData
                )
            )
        )
    }.body()
}

private suspend fun fetchLibraryContinuation(continuation: String): ContinuationResponse {
    return Innertube.client.post(Innertube.BROWSE) {
        setBody(
            ContinuationBody(
                continuation = continuation,
                context = YouTubeClient.WEB_REMIX.toContext(
                    localized = true,
                    gl = Innertube.resolvedRegionCode(),
                    hl = Innertube.resolvedLanguageCode(),
                    visitorData = Innertube.visitorData
                )
            )
        )
    }.body()
}

private fun <T> extractFromGrid(
    grid: GridRenderer?,
    mapper: (com.github.innertube.models.MusicTwoRowItemRenderer) -> T?
): List<T> = grid?.items?.mapNotNull { it.musicTwoRowItemRenderer?.let(mapper) }.orEmpty()

private fun <T> extractFromShelf(
    shelf: MusicShelfRenderer?,
    mapper: (MusicShelfRenderer.Content) -> T?
): List<T> = shelf?.contents?.mapNotNull(mapper).orEmpty()

suspend fun Innertube.libraryPlaylists(): Result<List<Innertube.PlaylistItem>>? =
    runCatchingNonCancellable {
        if (!isLoggedIn) return@runCatchingNonCancellable emptyList()

        val collected = LinkedHashMap<String, Innertube.PlaylistItem>()
        fun collect(sections: List<SectionListRenderer.Content>) {
            sections.forEach { section ->
                extractFromGrid(
                    section.gridRenderer,
                    Innertube.PlaylistItem.Companion::from
                ).forEach {
                    if (it.key.isNotBlank()) collected.putIfAbsent(it.key, it)
                }
                extractFromShelf(
                    section.musicShelfRenderer,
                    Innertube.PlaylistItem.Companion::from
                ).forEach {
                    if (it.key.isNotBlank()) collected.putIfAbsent(it.key, it)
                }
            }
        }

        val response = fetchBrowse("FEmusic_liked_playlists")
        collect(response.sectionListContents())

        var continuation = response.initialContinuation()
        var page = 0
        while (continuation != null && page < MAX_LIBRARY_PAGES) {
            page++
            val cont = fetchLibraryContinuation(continuation)
            val gridCont = cont.continuationContents?.gridContinuation
            val shelfCont = cont.continuationContents?.musicShelfContinuation
            val sectionCont = cont.continuationContents?.sectionListContinuation

            extractFromGrid(gridCont, Innertube.PlaylistItem.Companion::from).forEach {
                if (it.key.isNotBlank()) collected.putIfAbsent(it.key, it)
            }
            extractFromShelf(shelfCont, Innertube.PlaylistItem.Companion::from).forEach {
                if (it.key.isNotBlank()) collected.putIfAbsent(it.key, it)
            }
            sectionCont?.contents?.let(::collect)

            continuation = gridCont?.continuations?.firstOrNull()?.continuation
                ?: shelfCont?.continuations?.firstOrNull()?.continuation
                        ?: sectionCont?.continuations?.firstOrNull()?.continuation
        }

        collected.values.toList()
    }

suspend fun Innertube.libraryAlbums(): Result<List<Innertube.AlbumItem>>? =
    runCatchingNonCancellable {
        if (!isLoggedIn) return@runCatchingNonCancellable emptyList()

        val collected = LinkedHashMap<String, Innertube.AlbumItem>()
        fun collect(sections: List<SectionListRenderer.Content>) {
            sections.forEach { section ->
                extractFromGrid(section.gridRenderer, Innertube.AlbumItem.Companion::from).forEach {
                    if (it.key.isNotBlank()) collected.putIfAbsent(it.key, it)
                }
                extractFromShelf(
                    section.musicShelfRenderer,
                    Innertube.AlbumItem.Companion::from
                ).forEach {
                    if (it.key.isNotBlank()) collected.putIfAbsent(it.key, it)
                }
            }
        }

        val response = fetchBrowse("FEmusic_liked_albums")
        collect(response.sectionListContents())

        var continuation = response.initialContinuation()
        var page = 0
        while (continuation != null && page < MAX_LIBRARY_PAGES) {
            page++
            val cont = fetchLibraryContinuation(continuation)
            val gridCont = cont.continuationContents?.gridContinuation
            val shelfCont = cont.continuationContents?.musicShelfContinuation
            val sectionCont = cont.continuationContents?.sectionListContinuation

            extractFromGrid(gridCont, Innertube.AlbumItem.Companion::from).forEach {
                if (it.key.isNotBlank()) collected.putIfAbsent(it.key, it)
            }
            extractFromShelf(shelfCont, Innertube.AlbumItem.Companion::from).forEach {
                if (it.key.isNotBlank()) collected.putIfAbsent(it.key, it)
            }
            sectionCont?.contents?.let(::collect)

            continuation = gridCont?.continuations?.firstOrNull()?.continuation
                ?: shelfCont?.continuations?.firstOrNull()?.continuation
                        ?: sectionCont?.continuations?.firstOrNull()?.continuation
        }

        collected.values.toList()
    }

private fun Innertube.ArtistItem.withNormalizedChannelId(): Innertube.ArtistItem {
    val endpoint = info?.endpoint ?: return this
    val rawId = endpoint.browseId ?: return this
    if (!rawId.startsWith("MPLA")) return this
    val normalizedId = rawId.removePrefix("MPLA")
    if (normalizedId.isBlank()) return this
    return copy(info = info.copy(endpoint = endpoint.copy(browseId = normalizedId)))
}

private suspend fun fetchArtistBrowseList(browseId: String): List<Innertube.ArtistItem> {
    val collected = LinkedHashMap<String, Innertube.ArtistItem>()
    fun collect(sections: List<SectionListRenderer.Content>) {
        sections.forEach { section ->
            extractFromGrid(
                section.gridRenderer,
                Innertube.ArtistItem.Companion::from
            ).forEach { raw ->
                val item = raw.withNormalizedChannelId()
                if (item.key.isNotBlank()) collected.putIfAbsent(item.key, item)
            }
            extractFromShelf(
                section.musicShelfRenderer,
                Innertube.ArtistItem.Companion::from
            ).forEach { raw ->
                val item = raw.withNormalizedChannelId()
                if (item.key.isNotBlank()) collected.putIfAbsent(item.key, item)
            }
        }
    }

    val response = fetchBrowse(browseId)
    collect(response.sectionListContents())

    var continuation = response.initialContinuation()
    var page = 0
    while (continuation != null && page < MAX_LIBRARY_PAGES) {
        page++
        val cont = fetchLibraryContinuation(continuation)
        val gridCont = cont.continuationContents?.gridContinuation
        val shelfCont = cont.continuationContents?.musicShelfContinuation
        val sectionCont = cont.continuationContents?.sectionListContinuation

        extractFromGrid(gridCont, Innertube.ArtistItem.Companion::from).forEach { raw ->
            val item = raw.withNormalizedChannelId()
            if (item.key.isNotBlank()) collected.putIfAbsent(item.key, item)
        }
        extractFromShelf(shelfCont, Innertube.ArtistItem.Companion::from).forEach { raw ->
            val item = raw.withNormalizedChannelId()
            if (item.key.isNotBlank()) collected.putIfAbsent(item.key, item)
        }
        sectionCont?.contents?.let(::collect)

        continuation = gridCont?.continuations?.firstOrNull()?.continuation
            ?: shelfCont?.continuations?.firstOrNull()?.continuation
                    ?: sectionCont?.continuations?.firstOrNull()?.continuation
    }

    return collected.values.toList()
}

suspend fun Innertube.subscribedArtists(): Result<List<Innertube.ArtistItem>>? =
    runCatchingNonCancellable {
        if (!isLoggedIn) return@runCatchingNonCancellable emptyList()
        fetchArtistBrowseList("FEmusic_library_corpus_artists")
    }

suspend fun Innertube.libraryTrackArtists(): Result<List<Innertube.ArtistItem>>? =
    runCatchingNonCancellable {
        if (!isLoggedIn) return@runCatchingNonCancellable emptyList()
        fetchArtistBrowseList("FEmusic_library_corpus_track_artists")
    }

suspend fun Innertube.libraryArtists(): Result<List<Innertube.ArtistItem>>? =
    runCatchingNonCancellable {
        if (!isLoggedIn) return@runCatchingNonCancellable emptyList()

        val collected = LinkedHashMap<String, Innertube.ArtistItem>()
        for (browseId in listOf(
            "FEmusic_library_corpus_artists",
            "FEmusic_library_corpus_track_artists"
        )) {
            runCatching { fetchArtistBrowseList(browseId) }
                .getOrNull()
                ?.forEach { item ->
                    if (item.key.isNotBlank()) collected.putIfAbsent(item.key, item)
                }
        }

        collected.values.toList()
    }
