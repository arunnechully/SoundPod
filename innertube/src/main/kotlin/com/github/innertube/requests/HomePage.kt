package com.github.innertube.requests

import com.github.innertube.Innertube
import com.github.innertube.models.BrowseResponse
import com.github.innertube.models.ContinuationResponse
import com.github.innertube.models.NavigationEndpoint
import com.github.innertube.models.SectionListRenderer
import com.github.innertube.models.YouTubeClient
import com.github.innertube.models.bodies.BrowseBody
import com.github.innertube.models.bodies.ContinuationBody
import com.github.innertube.utils.from
import com.github.innertube.utils.runCatchingNonCancellable
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody

suspend fun Innertube.homePage(): Result<Innertube.RelatedPage?>? = runCatchingNonCancellable {
    if (!hasRequiredTokens && !isLoggedIn) {
        waitForSession(timeoutMs = 10000)
    }

    val songs = LinkedHashMap<String, Innertube.SongItem>()
    val playlists = LinkedHashMap<String, Innertube.PlaylistItem>()
    val albums = LinkedHashMap<String, Innertube.AlbumItem>()
    val artists = LinkedHashMap<String, Innertube.ArtistItem>()

    fun collect(sections: List<SectionListRenderer.Content>) {
        sections.forEach { section ->
            section.musicCarouselShelfRenderer?.contents?.forEach { content ->
                content.musicResponsiveListItemRenderer?.let { renderer ->
                    Innertube.SongItem.from(renderer)?.let { item ->
                        if (item.key.isNotBlank()) songs.putIfAbsent(item.key, item)
                    }
                }
                content.musicTwoRowItemRenderer?.let { renderer ->
                    val nav = renderer.navigationEndpoint
                    val browse = nav?.browseEndpoint
                        ?: renderer.title?.runs?.firstOrNull()?.navigationEndpoint?.browseEndpoint
                    val watch = nav?.watchEndpoint
                        ?: renderer.title?.runs?.firstOrNull()?.navigationEndpoint?.watchEndpoint
                    val pageType = browse?.type
                    val browseId = browse?.browseId.orEmpty()

                    val isAlbum = pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
                            (pageType == null && browseId.startsWith("MPRE"))
                    val isPlaylist = pageType == "MUSIC_PAGE_TYPE_PLAYLIST" ||
                            (pageType == null && (browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith(
                                "RD"
                            )))
                    val isArtist = pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                            pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
                            (pageType == null && browseId.startsWith("UC"))

                    when {
                        isAlbum && browse != null -> {
                            val item = Innertube.AlbumItem.from(renderer) ?: Innertube.AlbumItem(
                                info = Innertube.Info(
                                    name = Innertube.Info.cleanName(renderer.title?.text),
                                    endpoint = browse
                                ),
                                authors = renderer.subtitle?.runs
                                    ?.filter { !it.text.isNullOrBlank() && it.text != " • " && it.text != "•" }
                                    ?.map { Innertube.Info<NavigationEndpoint.Endpoint.Browse>(it) }
                                    ?.takeIf { it.isNotEmpty() },
                                year = renderer.subtitle?.runs?.lastOrNull()?.text,
                                thumbnail = renderer.thumbnailRenderer?.bestThumbnail
                            )
                            if (item.key.isNotBlank()) albums.putIfAbsent(item.key, item)
                        }

                        isPlaylist && browse != null -> {
                            val item =
                                Innertube.PlaylistItem.from(renderer) ?: Innertube.PlaylistItem(
                                    info = Innertube.Info(
                                        name = Innertube.Info.cleanName(renderer.title?.text),
                                        endpoint = browse
                                    ),
                                    channel = renderer.subtitle?.runs?.getOrNull(2)
                                        ?.let(Innertube::Info),
                                    songCount = null,
                                    thumbnail = renderer.thumbnailRenderer?.bestThumbnail
                                )
                            if (item.key.isNotBlank()) playlists.putIfAbsent(item.key, item)
                        }

                        isArtist && browse != null -> {
                            val item = Innertube.ArtistItem.from(renderer) ?: Innertube.ArtistItem(
                                info = Innertube.Info(
                                    name = Innertube.Info.cleanName(renderer.title?.text),
                                    endpoint = browse
                                ),
                                subscribersCountText = renderer.subtitle?.runs?.firstOrNull()?.text,
                                thumbnail = renderer.thumbnailRenderer?.bestThumbnail
                            )
                            if (item.key.isNotBlank()) artists.putIfAbsent(item.key, item)
                        }

                        watch != null && !watch.videoId.isNullOrBlank() -> {
                            val videoId = watch.videoId
                            val authors = renderer.subtitle?.runs
                                ?.filter {
                                    val t = it.text?.trim()
                                    !t.isNullOrEmpty() && t != "•" && t != "Song" && t != "Video"
                                }
                                ?.map { Innertube.Info<NavigationEndpoint.Endpoint.Browse>(it) }
                                ?.takeIf { it.isNotEmpty() }
                            songs.putIfAbsent(
                                videoId,
                                Innertube.SongItem(
                                    info = Innertube.Info(
                                        name = Innertube.Info.cleanName(renderer.title?.text),
                                        endpoint = watch
                                    ),
                                    authors = authors,
                                    album = null,
                                    durationText = null,
                                    thumbnail = renderer.thumbnailRenderer?.bestThumbnail
                                )
                            )
                        }
                    }
                }
            }

            section.musicShelfRenderer?.contents?.forEach { content ->
                Innertube.SongItem.from(content)?.let { item ->
                    if (item.key.isNotBlank()) songs.putIfAbsent(item.key, item)
                }
            }
        }
    }

    val context = YouTubeClient.WEB_REMIX.toContext(
        localized = true,
        gl = resolvedRegionCode(),
        hl = resolvedLanguageCode(),
        visitorData = visitorData
    )

    val response = client.post(BROWSE) {
        setBody(
            BrowseBody(
                browseId = "FEmusic_home",
                context = context
            )
        )
    }.body<BrowseResponse>()

    val sectionList = response.contents?.singleColumnBrowseResultsRenderer?.tabs
        ?.firstNotNullOfOrNull { it.tabRenderer?.content?.sectionListRenderer }
        ?: response.contents?.twoColumnBrowseResultsRenderer?.tabs
            ?.firstNotNullOfOrNull { it.tabRenderer?.content?.sectionListRenderer }
        ?: response.contents?.sectionListRenderer

    collect(sectionList?.contents.orEmpty())

    // Fetch one continuation page so playlists/albums shelves further down are included
    val continuation = sectionList?.continuations?.firstOrNull()?.continuation
    if (continuation != null && (songs.size < 16 || playlists.size < 8 || albums.size < 8)) {
        runCatching {
            val contResponse = client.post(BROWSE) {
                setBody(ContinuationBody(continuation = continuation, context = context))
            }.body<ContinuationResponse>()
            collect(contResponse.continuationContents?.sectionListContinuation?.contents.orEmpty())
        }
    }

    if (songs.isEmpty() && playlists.isEmpty() && albums.isEmpty() && artists.isEmpty()) {
        return@runCatchingNonCancellable null
    }

    Innertube.RelatedPage(
        songs = songs.values.take(24).toList(),
        playlists = playlists.values.take(25).toList(),
        albums = albums.values.take(25).toList(),
        artists = artists.values.take(25).toList(),
    )
}
