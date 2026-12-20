package com.github.soundpod.music.innertube

import com.github.innertube.Innertube
import com.github.innertube.requests.albumPage
import com.github.innertube.requests.artistPage
import com.github.innertube.requests.charts
import com.github.innertube.requests.itemsPage
import com.github.innertube.requests.itemsPageContinuation
import com.github.innertube.requests.likeData
import com.github.innertube.requests.lyrics
import com.github.innertube.requests.newReleases
import com.github.innertube.requests.nextPage
import com.github.innertube.requests.playlistPage
import com.github.innertube.requests.playlistPageContinuation
import com.github.innertube.requests.queue
import com.github.innertube.requests.recommendations
import com.github.innertube.requests.relatedPage
import com.github.innertube.requests.searchPage
import com.github.innertube.requests.searchSuggestions
import com.github.innertube.requests.song
import com.github.innertube.utils.from
import com.github.soundpod.music.api.AlbumItem
import com.github.soundpod.music.api.ArtistItem
import com.github.soundpod.music.api.ArtistPage
import com.github.soundpod.music.api.ItemsPage
import com.github.soundpod.music.api.LikeStats
import com.github.soundpod.music.api.MusicAuthProvider
import com.github.soundpod.music.api.MusicCatalogProvider
import com.github.soundpod.music.api.MusicLyricsProvider
import com.github.soundpod.music.api.MusicProvider
import com.github.soundpod.music.api.MusicRadioProvider
import com.github.soundpod.music.api.MusicSearchProvider
import com.github.soundpod.music.api.NextPage
import com.github.soundpod.music.api.NoOpStreamResolver
import com.github.soundpod.music.api.PlaylistItem
import com.github.soundpod.music.api.PlaylistOrAlbumPage
import com.github.soundpod.music.api.RelatedPage
import com.github.soundpod.music.api.SongItem
import com.github.soundpod.music.api.StreamResolver
import com.github.soundpod.music.api.VideoItem

/**
 * Adapter implementing [MusicProvider] backed by [Innertube].
 * Stream resolution is injectable so backends like NewPipe can live in their own provider module.
 */
class InnertubeMusicProvider(
    override val streamResolver: StreamResolver = NoOpStreamResolver,
) : MusicProvider {
    override val isAvailable: Boolean = true

    private fun <T> Result<T>?.requireResult(operation: String): Result<T> =
        this ?: Result.failure(IllegalStateException("Innertube $operation returned null"))

    override val search: MusicSearchProvider = object : MusicSearchProvider {
        override suspend fun searchSongs(query: String): Result<ItemsPage<SongItem>> =
            Innertube.searchPage(
                query = query,
                params = Innertube.SearchFilter.Song.value,
                fromMusicShelfRendererContent = Innertube.SongItem::from,
            ).requireResult("searchSongs").map { it.toDomain { item -> item.toDomain() } }

        override suspend fun searchVideos(query: String): Result<ItemsPage<VideoItem>> =
            Innertube.searchPage(
                query = query,
                params = Innertube.SearchFilter.Video.value,
                fromMusicShelfRendererContent = Innertube.VideoItem::from,
            ).requireResult("searchVideos").map { it.toDomain { item -> item.toDomain() } }

        override suspend fun searchAlbums(query: String): Result<ItemsPage<AlbumItem>> =
            Innertube.searchPage(
                query = query,
                params = Innertube.SearchFilter.Album.value,
                fromMusicShelfRendererContent = Innertube.AlbumItem::from,
            ).requireResult("searchAlbums").map { it.toDomain { item -> item.toDomain() } }

        override suspend fun searchArtists(query: String): Result<ItemsPage<ArtistItem>> =
            Innertube.searchPage(
                query = query,
                params = Innertube.SearchFilter.Artist.value,
                fromMusicShelfRendererContent = Innertube.ArtistItem::from,
            ).requireResult("searchArtists").map { it.toDomain { item -> item.toDomain() } }

        override suspend fun searchPlaylists(
            query: String,
            featured: Boolean,
        ): Result<ItemsPage<PlaylistItem>> = Innertube.searchPage(
            query = query,
            params = if (featured) {
                Innertube.SearchFilter.FeaturedPlaylist.value
            } else {
                Innertube.SearchFilter.CommunityPlaylist.value
            },
            fromMusicShelfRendererContent = Innertube.PlaylistItem::from,
        ).requireResult("searchPlaylists").map { it.toDomain { item -> item.toDomain() } }

        override suspend fun searchSuggestions(input: String): Result<List<String>> =
            Innertube.searchSuggestions(input)
                .requireResult("searchSuggestions")
                .map { it.orEmpty() }

        override suspend fun searchSongsContinuation(continuation: String): Result<ItemsPage<SongItem>> =
            Innertube.searchPage(
                continuation = continuation,
                fromMusicShelfRendererContent = Innertube.SongItem::from,
            ).requireResult("searchSongsContinuation")
                .map { it.toDomain { item -> item.toDomain() } }

        override suspend fun searchVideosContinuation(continuation: String): Result<ItemsPage<VideoItem>> =
            Innertube.searchPage(
                continuation = continuation,
                fromMusicShelfRendererContent = Innertube.VideoItem::from,
            ).requireResult("searchVideosContinuation")
                .map { it.toDomain { item -> item.toDomain() } }

        override suspend fun searchAlbumsContinuation(continuation: String): Result<ItemsPage<AlbumItem>> =
            Innertube.searchPage(
                continuation = continuation,
                fromMusicShelfRendererContent = Innertube.AlbumItem::from,
            ).requireResult("searchAlbumsContinuation")
                .map { it.toDomain { item -> item.toDomain() } }

        override suspend fun searchArtistsContinuation(continuation: String): Result<ItemsPage<ArtistItem>> =
            Innertube.searchPage(
                continuation = continuation,
                fromMusicShelfRendererContent = Innertube.ArtistItem::from,
            ).requireResult("searchArtistsContinuation")
                .map { it.toDomain { item -> item.toDomain() } }

        override suspend fun searchPlaylistsContinuation(continuation: String): Result<ItemsPage<PlaylistItem>> =
            Innertube.searchPage(
                continuation = continuation,
                fromMusicShelfRendererContent = Innertube.PlaylistItem::from,
            ).requireResult("searchPlaylistsContinuation")
                .map { it.toDomain { item -> item.toDomain() } }

        override suspend fun browseSongItems(
            browseId: String,
            params: String?,
        ): Result<ItemsPage<SongItem>> = Innertube.itemsPage(
            browseId = browseId,
            params = params,
            fromMusicResponsiveListItemRenderer = Innertube.SongItem::from,
        ).requireResult("browseSongItems").map { page ->
            page?.toDomain { item -> item.toDomain() } ?: ItemsPage(emptyList(), null)
        }

        override suspend fun browseAlbumItems(
            browseId: String,
            params: String?,
        ): Result<ItemsPage<AlbumItem>> = Innertube.itemsPage(
            browseId = browseId,
            params = params,
            fromMusicTwoRowItemRenderer = Innertube.AlbumItem::from,
        ).requireResult("browseAlbumItems").map { page ->
            page?.toDomain { item -> item.toDomain() } ?: ItemsPage(emptyList(), null)
        }

        override suspend fun browseSongItemsContinuation(continuation: String): Result<ItemsPage<SongItem>> =
            Innertube.itemsPageContinuation(
                continuation = continuation,
                fromMusicResponsiveListItemRenderer = Innertube.SongItem::from,
            ).requireResult("browseSongItemsContinuation").map { page ->
                page?.toDomain { item -> item.toDomain() } ?: ItemsPage(emptyList(), null)
            }

        override suspend fun browseAlbumItemsContinuation(continuation: String): Result<ItemsPage<AlbumItem>> =
            Innertube.itemsPageContinuation(
                continuation = continuation,
                fromMusicTwoRowItemRenderer = Innertube.AlbumItem::from,
            ).requireResult("browseAlbumItemsContinuation").map { page ->
                page?.toDomain { item -> item.toDomain() } ?: ItemsPage(emptyList(), null)
            }
    }

    override val catalog: MusicCatalogProvider = object : MusicCatalogProvider {
        override suspend fun albumPage(browseId: String): Result<PlaylistOrAlbumPage> =
            Innertube.albumPage(browseId)
                .requireResult("albumPage")
                .map { it.toDomain() }

        override suspend fun artistPage(browseId: String): Result<ArtistPage> =
            Innertube.artistPage(browseId)
                .requireResult("artistPage")
                .map { it.toDomain() }

        override suspend fun playlistPage(
            browseId: String,
            params: String?,
        ): Result<PlaylistOrAlbumPage> =
            Innertube.playlistPage(browseId = browseId, params = params)
                .requireResult("playlistPage")
                .map { it.toDomain() }

        override suspend fun playlistPageContinuation(continuation: String): Result<ItemsPage<SongItem>> =
            Innertube.playlistPageContinuation(continuation)
                .requireResult("playlistPageContinuation")
                .map { page ->
                    page?.toDomain { item -> item.toDomain() } ?: ItemsPage(
                        emptyList(),
                        null
                    )
                }

        override suspend fun song(videoId: String): Result<SongItem?> =
            Innertube.song(videoId)
                .requireResult("song")
                .map { it?.toDomain() }

        override suspend fun queue(videoIds: List<String>): Result<List<SongItem>> =
            Innertube.queue(videoIds)
                .requireResult("queue")
                .map { list -> list.orEmpty().map { it.toDomain() } }

        override suspend fun charts(): Result<List<SongItem>> =
            Innertube.charts()
                .requireResult("charts")
                .map { list -> list.orEmpty().map { it.toDomain() } }

        override suspend fun newReleases(): Result<List<AlbumItem>> =
            Innertube.newReleases()
                .requireResult("newReleases")
                .map { list -> list.orEmpty().map { it.toDomain() } }

        override suspend fun recommendations(): Result<List<SongItem>> =
            Innertube.recommendations()
                .requireResult("recommendations")
                .map { list -> list.orEmpty().map { it.toDomain() } }
    }

    override val radio: MusicRadioProvider = object : MusicRadioProvider {
        override suspend fun nextPage(
            videoId: String?,
            playlistId: String?,
            params: String?,
            playlistSetVideoId: String?,
        ): Result<NextPage> = Innertube.nextPage(
            videoId = videoId,
            playlistId = playlistId,
            params = params,
            playlistSetVideoId = playlistSetVideoId,
        ).requireResult("nextPage").map { it.toDomain() }

        override suspend fun nextPageContinuation(continuation: String): Result<NextPage> =
            Innertube.nextPage(continuation)
                .requireResult("nextPageContinuation")
                .map { page ->
                    NextPage(itemsPage = page?.toDomain { item -> item.toDomain() })
                }

        override suspend fun relatedPage(videoId: String): Result<RelatedPage> =
            Innertube.relatedPage(videoId)
                .requireResult("relatedPage")
                .map { it?.toDomain() ?: RelatedPage() }
    }

    override val lyrics: MusicLyricsProvider = object : MusicLyricsProvider {
        override suspend fun lyrics(videoId: String): Result<String?> =
            Innertube.lyrics(videoId).requireResult("lyrics")
    }

    override val auth: MusicAuthProvider = object : MusicAuthProvider {
        override var visitorData: String?
            get() = Innertube.visitorData
            set(value) {
                Innertube.visitorData = value
            }

        override var onVisitorDataChanged: ((String?) -> Unit)?
            get() = Innertube.onVisitorDataChanged
            set(value) {
                Innertube.onVisitorDataChanged = value
            }

        override var cookies: String?
            get() = Innertube.cookies
            set(value) {
                Innertube.cookies = value
            }

        override var regionCode: String?
            get() = Innertube.regionCode
            set(value) {
                Innertube.regionCode = value
            }

        override val hasRequiredTokens: Boolean
            get() = Innertube.hasRequiredTokens

        override suspend fun fetchVisitorData(): String? = Innertube.fetchVisitorData()

        override suspend fun waitForSession(timeoutMs: Long): Boolean =
            Innertube.waitForSession(timeoutMs)

        override suspend fun likeStats(videoId: String): Result<LikeStats?> =
            Innertube.likeData(videoId)
                .requireResult("likeStats")
                .map { it?.toDomain() }
    }
}
