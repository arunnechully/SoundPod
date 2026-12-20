package com.github.innertube.requests

import com.github.innertube.Innertube
import com.github.innertube.models.BrowseResponse
import com.github.innertube.models.ContinuationResponse
import com.github.innertube.models.MusicResponsiveListItemRenderer
import com.github.innertube.models.MusicTwoRowItemRenderer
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
import kotlinx.serialization.Serializable

@Serializable
enum class HomeCardKind {
    SONG,
    VIDEO,
    ALBUM,
    PLAYLIST,
    ARTIST,
}

@Serializable
data class HomeCard(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val thumbnailUrl: String? = null,
    val kind: HomeCardKind,
    val isWidescreen: Boolean = false,
    val videoId: String? = null,
    val playlistId: String? = null,
    val browseId: String? = null,
    val watchParams: String? = null,
    val songItem: Innertube.SongItem? = null,
)

@Serializable
data class HomeChip(
    val title: String,
    val params: String,
    val browseId: String? = null,
    val isSelected: Boolean = false,
)

@Serializable
data class HomeSection(
    val title: String,
    val strapline: String? = null,
    val straplineThumbnailUrl: String? = null,
    val actionText: String? = null,
    val actionBrowseId: String? = null,
    val actionPlaylistId: String? = null,
    val items: List<HomeCard> = emptyList(),
    val isSongGrid: Boolean = false,
    val numItemsPerColumn: Int? = null,
)

@Serializable
data class HomePage(
    val chips: List<HomeChip> = emptyList(),
    val sections: List<HomeSection> = emptyList(),
    val continuation: String? = null,
)

private fun parseTwoRowCard(renderer: MusicTwoRowItemRenderer): HomeCard? {
    val title = renderer.title?.text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val subtitle = renderer.subtitle?.text?.trim()?.takeIf { it.isNotEmpty() }
    val thumb = renderer.thumbnailRenderer?.bestThumbnail
    val thumbUrl = thumb?.url
    val isWideThumb =
        (thumb?.width != null && thumb.height != null && thumb.width > thumb.height * 1.2)
    val isWidescreen =
        renderer.aspectRatio?.contains("16_9", ignoreCase = true) == true || isWideThumb

    val nav = renderer.navigationEndpoint
    val titleNav = renderer.title.runs.firstOrNull()?.navigationEndpoint
    val browse = nav?.browseEndpoint ?: titleNav?.browseEndpoint
    val watch = nav?.watchEndpoint ?: titleNav?.watchEndpoint
    val watchPlaylist = nav?.watchPlaylistEndpoint ?: titleNav?.watchPlaylistEndpoint

    val pageType = browse?.type
    val browseId = browse?.browseId?.takeIf { it.isNotBlank() }

    val isArtist = pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
            pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
            (pageType == null && browseId?.startsWith("UC") == true)
    val isAlbum = pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
            (pageType == null && browseId?.startsWith("MPRE") == true)
    val isPlaylist = pageType == "MUSIC_PAGE_TYPE_PLAYLIST" ||
            (pageType == null && browseId != null && (
                    browseId.startsWith("VL") ||
                            browseId.startsWith("PL") ||
                            browseId.startsWith("RD") ||
                            browseId.startsWith("OLAK")
                    ))

    return when {
        isArtist && browseId != null -> HomeCard(
            id = "artist_$browseId",
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbUrl,
            kind = HomeCardKind.ARTIST,
            browseId = browseId,
        )

        isAlbum && browseId != null -> HomeCard(
            id = "album_$browseId",
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbUrl,
            kind = HomeCardKind.ALBUM,
            browseId = browseId,
        )

        isPlaylist && browseId != null -> HomeCard(
            id = "playlist_$browseId",
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbUrl,
            kind = HomeCardKind.PLAYLIST,
            browseId = browseId,
            playlistId = browseId.removePrefix("VL"),
        )

        watchPlaylist != null && !watchPlaylist.playlistId.isNullOrBlank() -> {
            val plId = watchPlaylist.playlistId
            val vlId = if (plId.startsWith("VL")) plId else "VL$plId"
            HomeCard(
                id = "mix_$plId",
                title = title,
                subtitle = subtitle,
                thumbnailUrl = thumbUrl,
                kind = HomeCardKind.PLAYLIST,
                browseId = vlId,
                playlistId = plId,
                watchParams = watchPlaylist.params,
            )
        }

        watch != null && !watch.videoId.isNullOrBlank() -> {
            val vid = watch.videoId
            val isVideo = isWidescreen ||
                    watch.type == "MUSIC_VIDEO_TYPE_OMV" ||
                    watch.type == "MUSIC_VIDEO_TYPE_UGC"
            val authors = renderer.subtitle?.runs
                ?.filter {
                    val t = it.text?.trim()
                    !t.isNullOrEmpty() && t != "•" && t != "Song" && t != "Video"
                }
                ?.map { run ->
                    Innertube.Info<NavigationEndpoint.Endpoint.Browse>(
                        name = Innertube.Info.cleanName(run.text),
                        endpoint = run.navigationEndpoint?.browseEndpoint,
                    )
                }
                ?.takeIf { it.isNotEmpty() }
            val songItem = Innertube.SongItem(
                info = Innertube.Info(
                    name = Innertube.Info.cleanName(title),
                    endpoint = watch,
                ),
                authors = authors,
                album = null,
                durationText = null,
                thumbnail = thumb,
            )
            HomeCard(
                id = "${if (isVideo) "video" else "song"}_$vid",
                title = title,
                subtitle = subtitle,
                thumbnailUrl = thumbUrl,
                kind = if (isVideo) HomeCardKind.VIDEO else HomeCardKind.SONG,
                isWidescreen = isVideo,
                videoId = vid,
                playlistId = watch.playlistId,
                watchParams = watch.params,
                songItem = songItem,
            )
        }

        else -> null
    }
}

private fun parseResponsiveSongCard(renderer: MusicResponsiveListItemRenderer): HomeCard? {
    val song = Innertube.SongItem.from(renderer) ?: return null
    val videoId = song.key.takeIf { it.isNotBlank() } ?: return null
    val title = song.info?.name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val subtitle = renderer.flexColumns
        .getOrNull(1)
        ?.musicResponsiveListItemFlexColumnRenderer
        ?.text
        ?.text
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    val thumb = renderer.thumbnail?.bestThumbnail
    val isWideThumb =
        thumb?.width != null && thumb.height != null && thumb.width > thumb.height * 1.2

    return HomeCard(
        id = "song_$videoId",
        title = title,
        subtitle = subtitle,
        thumbnailUrl = thumb?.url,
        kind = HomeCardKind.SONG,
        isWidescreen = isWideThumb,
        videoId = videoId,
        playlistId = song.info.endpoint?.playlistId,
        watchParams = song.info.endpoint?.params,
        songItem = song,
    )
}

private fun parseHomeSections(contents: List<SectionListRenderer.Content>): List<HomeSection> {
    val result = mutableListOf<HomeSection>()
    contents.forEach { content ->
        content.musicCarouselShelfRenderer?.let { carousel ->
            val header = carousel.header?.musicCarouselShelfBasicHeaderRenderer
            val title = header?.title?.text?.trim().orEmpty()
            val strapline = header?.strapline?.text?.trim()?.takeIf { it.isNotEmpty() }
            val straplineThumb = header?.thumbnail?.bestThumbnail?.url
            val moreButton = header?.moreContentButton?.buttonRenderer
            val actionText = moreButton?.text?.text?.trim()?.takeIf { it.isNotEmpty() }
            val actionBrowseId = moreButton?.navigationEndpoint?.browseEndpoint?.browseId
            val actionPlaylistId = moreButton?.navigationEndpoint?.watchPlaylistEndpoint?.playlistId

            val seenIds = mutableSetOf<String>()
            var responsiveCount = 0
            val cards = mutableListOf<HomeCard>()

            carousel.contents.orEmpty().forEach { entry ->
                val card = runCatching {
                    entry.musicResponsiveListItemRenderer?.let { renderer ->
                        parseResponsiveSongCard(renderer)?.also { responsiveCount++ }
                    } ?: entry.musicTwoRowItemRenderer?.let(::parseTwoRowCard)
                }.getOrNull()

                if (card != null && seenIds.add(card.id)) {
                    cards.add(card)
                }
            }

            if (cards.isNotEmpty()) {
                val numPerCol =
                    carousel.numItemsPerColumn?.content?.toIntOrNull()?.takeIf { it in 2..6 }
                val isSongGrid = responsiveCount > 0 && responsiveCount >= (cards.size / 2)
                result.add(
                    HomeSection(
                        title = title,
                        strapline = strapline,
                        straplineThumbnailUrl = straplineThumb,
                        actionText = actionText,
                        actionBrowseId = actionBrowseId,
                        actionPlaylistId = actionPlaylistId,
                        items = cards,
                        isSongGrid = isSongGrid,
                        numItemsPerColumn = numPerCol,
                    )
                )
            }
        }

        content.musicShelfRenderer?.let { shelf ->
            val title = shelf.title?.text?.trim().orEmpty()
            val seenIds = mutableSetOf<String>()
            val cards = shelf.contents.orEmpty().mapNotNull { entry ->
                entry.musicResponsiveListItemRenderer
                    ?.let(::parseResponsiveSongCard)
                    ?.takeIf { seenIds.add(it.id) }
            }
            if (cards.isNotEmpty()) {
                result.add(
                    HomeSection(
                        title = title,
                        items = cards,
                        isSongGrid = true,
                        numItemsPerColumn = 4,
                    )
                )
            }
        }

        content.gridRenderer?.let { grid ->
            val seenIds = mutableSetOf<String>()
            val cards = grid.items.orEmpty().mapNotNull { entry ->
                entry.musicTwoRowItemRenderer
                    ?.let(::parseTwoRowCard)
                    ?.takeIf { seenIds.add(it.id) }
            }
            if (cards.isNotEmpty()) {
                result.add(
                    HomeSection(
                        title = "",
                        items = cards,
                        isSongGrid = false,
                    )
                )
            }
        }
    }
    return result
}

private fun parseHomeChips(sectionList: SectionListRenderer?): List<HomeChip> {
    return sectionList?.header?.chipCloudRenderer?.chips.orEmpty().mapNotNull { chip ->
        val renderer = chip.chipCloudChipRenderer ?: return@mapNotNull null
        val title =
            renderer.text?.text?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val endpoint = renderer.navigationEndpoint?.browseEndpoint ?: return@mapNotNull null
        val params = endpoint.params?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        HomeChip(
            title = title,
            params = params,
            browseId = endpoint.browseId,
            isSelected = renderer.isSelected == true,
        )
    }
}

fun List<HomeSection>.pinSongMixesFirst(): List<HomeSection> = sortedBy { section ->
    when {
        section.title.contains("quick picks", ignoreCase = true) -> 0
        section.title.contains("mixed for you", ignoreCase = true) ||
                section.title.contains("your mixes", ignoreCase = true) -> 1

        section.isSongGrid -> 2
        section.title.contains("mix", ignoreCase = true) -> 3
        section.title.contains("listen again", ignoreCase = true) -> 4
        else -> 5
    }
}

suspend fun Innertube.musicHomePage(params: String? = null): Result<HomePage?>? =
    runCatchingNonCancellable {
        if (!hasRequiredTokens && !isLoggedIn) {
            waitForSession(timeoutMs = 10000)
        }

        val context = YouTubeClient.WEB_REMIX.toContext(
            localized = true,
            gl = resolvedRegionCode(),
            hl = resolvedLanguageCode(),
            visitorData = visitorData,
        )

        val response = client.post(BROWSE) {
            setBody(
                BrowseBody(
                    browseId = "FEmusic_home",
                    params = params,
                    context = context,
                )
            )
        }.body<BrowseResponse>()

        val sectionList = response.contents?.singleColumnBrowseResultsRenderer?.tabs
            ?.firstNotNullOfOrNull { it.tabRenderer?.content?.sectionListRenderer }
            ?: response.contents?.twoColumnBrowseResultsRenderer?.tabs
                ?.firstNotNullOfOrNull { it.tabRenderer?.content?.sectionListRenderer }
            ?: response.contents?.sectionListRenderer

        val chips = parseHomeChips(sectionList)
        val collected = mutableListOf<HomeSection>()
        val seenFingerprints = mutableSetOf<String>()
        fun appendUnique(newSections: List<HomeSection>) {
            newSections.forEach { section ->
                val fp =
                    "${section.title}|${section.strapline.orEmpty()}|${section.items.firstOrNull()?.id.orEmpty()}"
                if (seenFingerprints.add(fp)) {
                    collected.add(section)
                }
            }
        }

        appendUnique(parseHomeSections(sectionList?.contents.orEmpty()))
        var continuation = sectionList?.continuations?.firstOrNull()?.continuation

        // Fetch continuation pages upfront until song grids & mixes are present so they
        // can be pinned at the top before the first render (avoiding late list jumps).
        var extraPages = 0
        while (continuation != null && extraPages < 4) {
            val hasSongGrid = collected.any { it.isSongGrid }
            val hasMix = collected.any { it.title.contains("mix", ignoreCase = true) }
            if (hasSongGrid && hasMix) break

            extraPages++
            val contResponse = runCatching {
                client.post(BROWSE) {
                    setBody(ContinuationBody(continuation = continuation, context = context))
                }.body<ContinuationResponse>()
            }.getOrNull() ?: break

            val contSectionList = contResponse.continuationContents?.sectionListContinuation
            appendUnique(parseHomeSections(contSectionList?.contents.orEmpty()))
            continuation = contSectionList?.continuations?.firstOrNull()?.continuation
        }

        val orderedSections = collected.pinSongMixesFirst()
        if (orderedSections.isEmpty() && continuation == null) {
            return@runCatchingNonCancellable null
        }

        HomePage(
            chips = chips,
            sections = orderedSections,
            continuation = continuation,
        )
    }

suspend fun Innertube.musicHomePageContinuation(continuation: String): Result<HomePage?>? =
    runCatchingNonCancellable {
        if (continuation.isBlank()) return@runCatchingNonCancellable null

        val context = YouTubeClient.WEB_REMIX.toContext(
            localized = true,
            gl = resolvedRegionCode(),
            hl = resolvedLanguageCode(),
            visitorData = visitorData,
        )

        val response = client.post(BROWSE) {
            setBody(ContinuationBody(continuation = continuation, context = context))
        }.body<ContinuationResponse>()

        val sectionList = response.continuationContents?.sectionListContinuation
        val sections = parseHomeSections(sectionList?.contents.orEmpty())
        val nextContinuation = sectionList?.continuations?.firstOrNull()?.continuation

        HomePage(
            chips = emptyList(),
            sections = sections,
            continuation = nextContinuation,
        )
    }

suspend fun Innertube.homePage(): Result<Innertube.RelatedPage?>? = runCatchingNonCancellable {
    val page = musicHomePage()?.getOrNull() ?: return@runCatchingNonCancellable null

    val songs = LinkedHashMap<String, Innertube.SongItem>()
    val playlists = LinkedHashMap<String, Innertube.PlaylistItem>()
    val albums = LinkedHashMap<String, Innertube.AlbumItem>()
    val artists = LinkedHashMap<String, Innertube.ArtistItem>()

    page.sections.forEach { section ->
        section.items.forEach { card ->
            when (card.kind) {
                HomeCardKind.SONG, HomeCardKind.VIDEO -> card.songItem?.let {
                    if (it.key.isNotBlank()) songs.putIfAbsent(it.key, it)
                }

                HomeCardKind.PLAYLIST -> card.browseId?.let { id ->
                    playlists.putIfAbsent(
                        id,
                        Innertube.PlaylistItem(
                            info = Innertube.Info(
                                card.title,
                                NavigationEndpoint.Endpoint.Browse(browseId = id)
                            ),
                            channel = card.subtitle?.let { Innertube.Info(it, null) },
                            songCount = null,
                            thumbnail = card.thumbnailUrl?.let {
                                com.github.innertube.models.Thumbnail(
                                    it,
                                    null,
                                    null
                                )
                            },
                        )
                    )
                }

                HomeCardKind.ALBUM -> card.browseId?.let { id ->
                    albums.putIfAbsent(
                        id,
                        Innertube.AlbumItem(
                            info = Innertube.Info(
                                card.title,
                                NavigationEndpoint.Endpoint.Browse(browseId = id)
                            ),
                            authors = card.subtitle?.let { listOf(Innertube.Info(it, null)) },
                            year = null,
                            thumbnail = card.thumbnailUrl?.let {
                                com.github.innertube.models.Thumbnail(
                                    it,
                                    null,
                                    null
                                )
                            },
                        )
                    )
                }

                HomeCardKind.ARTIST -> card.browseId?.let { id ->
                    artists.putIfAbsent(
                        id,
                        Innertube.ArtistItem(
                            info = Innertube.Info(
                                card.title,
                                NavigationEndpoint.Endpoint.Browse(browseId = id)
                            ),
                            subscribersCountText = card.subtitle,
                            thumbnail = card.thumbnailUrl?.let {
                                com.github.innertube.models.Thumbnail(
                                    it,
                                    null,
                                    null
                                )
                            },
                        )
                    )
                }
            }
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
