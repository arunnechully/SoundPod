package com.github.soundpod.music.api

import kotlinx.serialization.Serializable

/**
 * SoundPod-owned thumbnail model, decoupled from any specific music backend.
 */
@Serializable
data class Thumbnail(
    val url: String,
    val height: Int? = null,
    val width: Int? = null,
)

/**
 * Lightweight navigation reference for playing a track/playlist or browsing an artist/album/playlist.
 */
@Serializable
sealed class BrowseTarget {
    @Serializable
    data class Watch(
        val videoId: String? = null,
        val playlistId: String? = null,
        val params: String? = null,
        val index: Int? = null,
        val playlistSetVideoId: String? = null,
        val musicVideoType: String? = null,
    ) : BrowseTarget()

    @Serializable
    data class WatchPlaylist(
        val playlistId: String? = null,
        val params: String? = null,
    ) : BrowseTarget()

    @Serializable
    data class Browse(
        val browseId: String? = null,
        val params: String? = null,
        val pageType: String? = null,
    ) : BrowseTarget()

    @Serializable
    data class Search(
        val query: String,
        val params: String? = null,
    ) : BrowseTarget()
}

@Serializable
data class MediaRef<T : BrowseTarget>(
    val name: String?,
    val target: T?,
)

@Serializable
enum class SearchType {
    Song,
    Video,
    Album,
    Artist,
    CommunityPlaylist,
    FeaturedPlaylist,
}

@Serializable
sealed class MusicItem {
    abstract val key: String
    abstract val thumbnail: Thumbnail?
}

@Serializable
data class SongItem(
    val info: MediaRef<BrowseTarget.Watch>?,
    val authors: List<MediaRef<BrowseTarget.Browse>>? = null,
    val album: MediaRef<BrowseTarget.Browse>? = null,
    val durationText: String? = null,
    override val thumbnail: Thumbnail? = null,
) : MusicItem() {
    override val key: String get() = info?.target?.videoId ?: ""
}

@Serializable
data class VideoItem(
    val info: MediaRef<BrowseTarget.Watch>?,
    val authors: List<MediaRef<BrowseTarget.Browse>>? = null,
    val viewsText: String? = null,
    val durationText: String? = null,
    override val thumbnail: Thumbnail? = null,
) : MusicItem() {
    override val key: String get() = info?.target?.videoId ?: ""

    val isOfficialMusicVideo: Boolean
        get() = info?.target?.musicVideoType == "MUSIC_VIDEO_TYPE_OMV"
}

@Serializable
data class AlbumItem(
    val info: MediaRef<BrowseTarget.Browse>?,
    val authors: List<MediaRef<BrowseTarget.Browse>>? = null,
    val year: String? = null,
    override val thumbnail: Thumbnail? = null,
) : MusicItem() {
    override val key: String get() = info?.target?.browseId ?: ""
}

@Serializable
data class ArtistItem(
    val info: MediaRef<BrowseTarget.Browse>?,
    val subscribersCountText: String? = null,
    override val thumbnail: Thumbnail? = null,
) : MusicItem() {
    override val key: String get() = info?.target?.browseId ?: ""
}

@Serializable
data class PlaylistItem(
    val info: MediaRef<BrowseTarget.Browse>?,
    val channel: MediaRef<BrowseTarget.Browse>? = null,
    val songCount: Int? = null,
    override val thumbnail: Thumbnail? = null,
) : MusicItem() {
    override val key: String get() = info?.target?.browseId ?: ""
}

@Serializable
data class ItemsPage<T : MusicItem>(
    val items: List<T>?,
    val continuation: String? = null,
)

@Serializable
data class ArtistPage(
    val name: String?,
    val description: String? = null,
    val thumbnail: Thumbnail? = null,
    val shuffleTarget: BrowseTarget.Watch? = null,
    val radioTarget: BrowseTarget.Watch? = null,
    val songs: List<SongItem>? = null,
    val songsTarget: BrowseTarget.Browse? = null,
    val albums: List<AlbumItem>? = null,
    val albumsTarget: BrowseTarget.Browse? = null,
    val singles: List<AlbumItem>? = null,
    val singlesTarget: BrowseTarget.Browse? = null,
    val playlists: List<PlaylistItem>? = null,
    val featuredPlaylists: List<PlaylistItem>? = null,
    val relatedArtists: List<ArtistItem>? = null,
)

@Serializable
data class PlaylistOrAlbumPage(
    val title: String?,
    val authors: List<MediaRef<BrowseTarget.Browse>>? = null,
    val year: String? = null,
    val thumbnail: Thumbnail? = null,
    val url: String? = null,
    val songsPage: ItemsPage<SongItem>? = null,
    val otherVersions: List<AlbumItem>? = null,
    val relatedAlbums: List<AlbumItem>? = null,
)

@Serializable
data class NextPage(
    val itemsPage: ItemsPage<SongItem>?,
    val playlistId: String? = null,
    val params: String? = null,
    val playlistSetVideoId: String? = null,
)

@Serializable
data class RelatedPage(
    val songs: List<SongItem>? = null,
    val playlists: List<PlaylistItem>? = null,
    val albums: List<AlbumItem>? = null,
    val artists: List<ArtistItem>? = null,
)

@Serializable
data class LikeStats(
    val likeCountIfIndifferent: String? = null,
    val likeCountIfLiked: String? = null,
    val likeCountIfDisliked: String? = null,
    val expandedLikeCountIfIndifferent: String? = null,
    val expandedLikeCountIfLiked: String? = null,
    val expandedLikeCountIfDisliked: String? = null,
    val likeCountNumber: Long? = null,
    val likeCountIfLikedNumber: Long? = null,
    val likeCountIfDislikedNumber: Long? = null,
)

/**
 * Resolved playable audio stream metadata returned by a [StreamResolver].
 * Uses [url] as a plain String so `:core:music-api` stays pure Kotlin/JVM.
 */
@Serializable
data class ResolvedStream(
    val url: String,
    val contentLength: Long,
    val bitrate: Long? = null,
    val itag: Int? = null,
    val mimeType: String? = null,
    val extractedTitle: String? = null,
    val extractedArtist: String? = null,
    val extractedThumbnailUrl: String? = null,
    val extractedYear: String? = null,
)
