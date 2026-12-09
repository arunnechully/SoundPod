package com.github.piper

import kotlinx.serialization.Serializable

@Serializable
data class WarmStartSeed(
    val track: PiperTrack,
    val playCount: Int = 0,
    val totalListenedMs: Long = 0L,
    val isLiked: Boolean = false,
    val isDisliked: Boolean = false,
    val lastPlayedAtMs: Long = 0L
)

@Serializable
sealed interface PiperEvent {
    val timestampMs: Long

    @Serializable
    data class TrackPlayed(
        val track: PiperTrack,
        val listenedMs: Long,
        val trackDurationMs: Long? = track.durationMs,
        val endReason: PlaybackEndReason = PlaybackEndReason.UNKNOWN,
        val sourceContext: InteractionContext = InteractionContext.UNKNOWN,
        val explicitRepeat: Boolean = false,
        override val timestampMs: Long = System.currentTimeMillis(),
        val suggestionSource: SuggestionSource = SuggestionSource.UNKNOWN,
        val playlist: PiperPlaylist? = null
    ) : PiperEvent

    @Serializable
    data class SearchSubmitted(
        val query: String,
        override val timestampMs: Long = System.currentTimeMillis(),
        val fromSuggestion: Boolean = false
    ) : PiperEvent

    @Serializable
    data class SearchSelected(
        val query: String,
        val targetType: SearchTargetType = SearchTargetType.GENERAL,
        val track: PiperTrack? = null,
        val album: PiperAlbum? = null,
        val artist: PiperArtist? = null,
        override val timestampMs: Long = System.currentTimeMillis(),
        val playlist: PiperPlaylist? = null,
        val fromSuggestion: Boolean = false
    ) : PiperEvent

    @Serializable
    data class SearchHistoryRemoved(
        val query: String,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class SearchHistoryCleared(
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class TrackLiked(
        val track: PiperTrack,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class TrackUnliked(
        val track: PiperTrack,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class TrackDisliked(
        val track: PiperTrack,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class TrackUndisliked(
        val track: PiperTrack,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class TrackAddedToPlaylist(
        val track: PiperTrack,
        val playlistName: String? = null,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class TrackEnqueued(
        val track: PiperTrack,
        val playNext: Boolean = false,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class ArtistFollowed(
        val artist: PiperArtist,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class ArtistUnfollowed(
        val artist: PiperArtist,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class ArtistBookmarked(
        val artist: PiperArtist,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class ArtistUnbookmarked(
        val artist: PiperArtist,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class ArtistDisliked(
        val artist: PiperArtist,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class ArtistUndisliked(
        val artist: PiperArtist,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class AlbumLiked(
        val album: PiperAlbum,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class AlbumUnliked(
        val album: PiperAlbum,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class AlbumDisliked(
        val album: PiperAlbum,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class AlbumUndisliked(
        val album: PiperAlbum,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class PlaylistBookmarked(
        val playlist: PiperPlaylist,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class PlaylistUnbookmarked(
        val playlist: PiperPlaylist,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class PlaylistDisliked(
        val playlist: PiperPlaylist,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class PlaylistUndisliked(
        val playlist: PiperPlaylist,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class RecommendationsShown(
        val tracks: List<PiperTrack> = emptyList(),
        override val timestampMs: Long = System.currentTimeMillis(),
        val source: SuggestionSource = SuggestionSource.UNKNOWN,
        val albums: List<PiperAlbum> = emptyList(),
        val artists: List<PiperArtist> = emptyList(),
        val playlists: List<PiperPlaylist> = emptyList()
    ) : PiperEvent

    @Serializable
    data class SuggestionOpened(
        val targetType: SearchTargetType,
        val source: SuggestionSource = SuggestionSource.UNKNOWN,
        val track: PiperTrack? = null,
        val album: PiperAlbum? = null,
        val artist: PiperArtist? = null,
        val playlist: PiperPlaylist? = null,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class TrackDismissed(
        val track: PiperTrack,
        val fromRadio: Boolean = false,
        override val timestampMs: Long = System.currentTimeMillis(),
        val suggestionSource: SuggestionSource = SuggestionSource.UNKNOWN
    ) : PiperEvent

    @Serializable
    data class EntityDismissed(
        val targetType: SearchTargetType,
        val source: SuggestionSource = SuggestionSource.UNKNOWN,
        val album: PiperAlbum? = null,
        val artist: PiperArtist? = null,
        val playlist: PiperPlaylist? = null,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class WarmStartBatch(
        val seeds: List<WarmStartSeed>,
        val followedArtists: List<PiperArtist> = emptyList(),
        val searchQueries: List<String> = emptyList(),
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent

    @Serializable
    data class TrackMetadataEnriched(
        val track: PiperTrack,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PiperEvent
}
