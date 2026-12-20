package com.github.soundpod.music.api

/**
 * Safe fallback implementation used when no online music backend is configured or available.
 * Returns empty results or explicit [UnsupportedOperationException] failures instead of crashing.
 */
object NoOpMusicProvider : MusicProvider {
    override val isAvailable: Boolean = false

    private fun unavailable(feature: String): UnsupportedOperationException =
        UnsupportedOperationException("Online music provider is unavailable ($feature)")

    override val search: MusicSearchProvider = object : MusicSearchProvider {
        override suspend fun searchSongs(query: String) =
            Result.failure<ItemsPage<SongItem>>(unavailable("searchSongs"))

        override suspend fun searchVideos(query: String) =
            Result.failure<ItemsPage<VideoItem>>(unavailable("searchVideos"))

        override suspend fun searchAlbums(query: String) =
            Result.failure<ItemsPage<AlbumItem>>(unavailable("searchAlbums"))

        override suspend fun searchArtists(query: String) =
            Result.failure<ItemsPage<ArtistItem>>(unavailable("searchArtists"))

        override suspend fun searchPlaylists(query: String, featured: Boolean) =
            Result.failure<ItemsPage<PlaylistItem>>(unavailable("searchPlaylists"))

        override suspend fun searchSuggestions(input: String) = Result.success(emptyList<String>())

        override suspend fun searchSongsContinuation(continuation: String) =
            Result.failure<ItemsPage<SongItem>>(unavailable("searchSongsContinuation"))

        override suspend fun searchVideosContinuation(continuation: String) =
            Result.failure<ItemsPage<VideoItem>>(unavailable("searchVideosContinuation"))

        override suspend fun searchAlbumsContinuation(continuation: String) =
            Result.failure<ItemsPage<AlbumItem>>(unavailable("searchAlbumsContinuation"))

        override suspend fun searchArtistsContinuation(continuation: String) =
            Result.failure<ItemsPage<ArtistItem>>(unavailable("searchArtistsContinuation"))

        override suspend fun searchPlaylistsContinuation(continuation: String) =
            Result.failure<ItemsPage<PlaylistItem>>(unavailable("searchPlaylistsContinuation"))

        override suspend fun browseSongItems(browseId: String, params: String?) =
            Result.failure<ItemsPage<SongItem>>(unavailable("browseSongItems"))

        override suspend fun browseAlbumItems(browseId: String, params: String?) =
            Result.failure<ItemsPage<AlbumItem>>(unavailable("browseAlbumItems"))

        override suspend fun browseSongItemsContinuation(continuation: String) =
            Result.failure<ItemsPage<SongItem>>(unavailable("browseSongItemsContinuation"))

        override suspend fun browseAlbumItemsContinuation(continuation: String) =
            Result.failure<ItemsPage<AlbumItem>>(unavailable("browseAlbumItemsContinuation"))
    }

    override val catalog: MusicCatalogProvider = object : MusicCatalogProvider {
        override suspend fun albumPage(browseId: String) =
            Result.failure<PlaylistOrAlbumPage>(unavailable("albumPage"))

        override suspend fun artistPage(browseId: String) =
            Result.failure<ArtistPage>(unavailable("artistPage"))

        override suspend fun playlistPage(browseId: String, params: String?) =
            Result.failure<PlaylistOrAlbumPage>(unavailable("playlistPage"))

        override suspend fun playlistPageContinuation(continuation: String) =
            Result.failure<ItemsPage<SongItem>>(unavailable("playlistPageContinuation"))

        override suspend fun song(videoId: String) = Result.success<SongItem?>(null)
        override suspend fun queue(videoIds: List<String>) = Result.success(emptyList<SongItem>())
        override suspend fun charts() = Result.success(emptyList<SongItem>())
        override suspend fun newReleases() = Result.success(emptyList<AlbumItem>())
        override suspend fun recommendations() = Result.success(emptyList<SongItem>())
    }

    override val radio: MusicRadioProvider = object : MusicRadioProvider {
        override suspend fun nextPage(
            videoId: String?,
            playlistId: String?,
            params: String?,
            playlistSetVideoId: String?,
        ) = Result.failure<NextPage>(unavailable("nextPage"))

        override suspend fun nextPageContinuation(continuation: String) =
            Result.failure<NextPage>(unavailable("nextPageContinuation"))

        override suspend fun relatedPage(videoId: String) =
            Result.failure<RelatedPage>(unavailable("relatedPage"))
    }

    override val lyrics: MusicLyricsProvider = object : MusicLyricsProvider {
        override suspend fun lyrics(videoId: String) = Result.success<String?>(null)
    }

    override val auth: MusicAuthProvider = object : MusicAuthProvider {
        override var visitorData: String? = null
        override var onVisitorDataChanged: ((String?) -> Unit)? = null
        override var cookies: String? = null
        override var regionCode: String? = null
        override val hasRequiredTokens: Boolean = false

        override suspend fun fetchVisitorData(): String? = null
        override suspend fun waitForSession(timeoutMs: Long): Boolean = false
        override suspend fun likeStats(videoId: String) = Result.success<LikeStats?>(null)
    }

    override val streamResolver: StreamResolver = NoOpStreamResolver
}

object NoOpStreamResolver : StreamResolver {
    override suspend fun resolveStream(
        videoId: String,
        preferMp4: Boolean,
        preferredQuality: StreamQuality,
        preferOpus: Boolean,
    ): Result<ResolvedStream> = Result.failure(
        UnsupportedOperationException("No stream resolver is configured for videoId=$videoId")
    )
}
