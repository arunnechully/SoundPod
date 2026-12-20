package com.github.soundpod.music.api

/**
 * Contract for searching music items and fetching paginated browse shelves.
 */
interface MusicSearchProvider {
    suspend fun searchSongs(query: String): Result<ItemsPage<SongItem>>
    suspend fun searchVideos(query: String): Result<ItemsPage<VideoItem>>
    suspend fun searchAlbums(query: String): Result<ItemsPage<AlbumItem>>
    suspend fun searchArtists(query: String): Result<ItemsPage<ArtistItem>>
    suspend fun searchPlaylists(
        query: String,
        featured: Boolean = false
    ): Result<ItemsPage<PlaylistItem>>

    suspend fun searchSuggestions(input: String): Result<List<String>>

    suspend fun searchSongsContinuation(continuation: String): Result<ItemsPage<SongItem>>
    suspend fun searchVideosContinuation(continuation: String): Result<ItemsPage<VideoItem>>
    suspend fun searchAlbumsContinuation(continuation: String): Result<ItemsPage<AlbumItem>>
    suspend fun searchArtistsContinuation(continuation: String): Result<ItemsPage<ArtistItem>>
    suspend fun searchPlaylistsContinuation(continuation: String): Result<ItemsPage<PlaylistItem>>

    suspend fun browseSongItems(browseId: String, params: String?): Result<ItemsPage<SongItem>>
    suspend fun browseAlbumItems(browseId: String, params: String?): Result<ItemsPage<AlbumItem>>
    suspend fun browseSongItemsContinuation(continuation: String): Result<ItemsPage<SongItem>>
    suspend fun browseAlbumItemsContinuation(continuation: String): Result<ItemsPage<AlbumItem>>
}

/**
 * Contract for fetching catalog pages, charts, recommendations, and single tracks.
 */
interface MusicCatalogProvider {
    suspend fun albumPage(browseId: String): Result<PlaylistOrAlbumPage>
    suspend fun artistPage(browseId: String): Result<ArtistPage>
    suspend fun playlistPage(browseId: String, params: String? = null): Result<PlaylistOrAlbumPage>
    suspend fun playlistPageContinuation(continuation: String): Result<ItemsPage<SongItem>>
    suspend fun song(videoId: String): Result<SongItem?>
    suspend fun queue(videoIds: List<String>): Result<List<SongItem>>
    suspend fun charts(): Result<List<SongItem>>
    suspend fun newReleases(): Result<List<AlbumItem>>
    suspend fun recommendations(): Result<List<SongItem>>
}

/**
 * Contract for radio / next-up queue generation and related items.
 */
interface MusicRadioProvider {
    suspend fun nextPage(
        videoId: String? = null,
        playlistId: String? = null,
        params: String? = null,
        playlistSetVideoId: String? = null,
    ): Result<NextPage>

    suspend fun nextPageContinuation(continuation: String): Result<NextPage>
    suspend fun relatedPage(videoId: String): Result<RelatedPage>
}

/**
 * Contract for fetching lyrics from a music catalog backend.
 */
interface MusicLyricsProvider {
    suspend fun lyrics(videoId: String): Result<String?>
}

/**
 * Contract for backend session tokens, cookies, region, and like metadata.
 */
interface MusicAuthProvider {
    var visitorData: String?
    var onVisitorDataChanged: ((String?) -> Unit)?
    var cookies: String?
    var regionCode: String?
    val hasRequiredTokens: Boolean

    suspend fun fetchVisitorData(): String?
    suspend fun waitForSession(timeoutMs: Long = 10_000L): Boolean
    suspend fun likeStats(videoId: String): Result<LikeStats?>
}

/**
 * Contract for resolving a video ID into a playable audio stream (e.g., via NewPipeExtractor).
 */
interface StreamResolver {
    suspend fun resolveStream(
        videoId: String,
        preferMp4: Boolean = false,
        preferredQuality: StreamQuality = StreamQuality.High,
        preferOpus: Boolean = false,
    ): Result<ResolvedStream>
}

enum class StreamQuality {
    Low,
    Medium,
    High,
}

/**
 * Aggregate entry point combining all online music capabilities.
 * Implementations can be swapped with [NoOpMusicProvider] when online backends are removed or disabled.
 */
interface MusicProvider {
    val isAvailable: Boolean
    val search: MusicSearchProvider
    val catalog: MusicCatalogProvider
    val radio: MusicRadioProvider
    val lyrics: MusicLyricsProvider
    val auth: MusicAuthProvider
    val streamResolver: StreamResolver
}
