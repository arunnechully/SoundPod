package com.github.piper

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure Kotlin, source-agnostic audio recommendation engine.
 *
 * Piper observes playback behavior (early skips, mid-play skips, full completions, repeats),
 * search selections, artist/album engagement, session co-occurrence, time-of-day context,
 * impression fatigue, and explicit likes/dislikes/blocks to build a continuously adapting
 * [PiperProfile] and rank candidate tracks regardless of where they originate
 * (local files, streaming backends, or mixed libraries).
 */
class PiperEngine(
    initialProfile: PiperProfile = PiperProfile(),
    private val config: PiperConfig = PiperConfig(),
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Any()
    private val _profileFlow = MutableStateFlow(initialProfile)
    val profileFlow: StateFlow<PiperProfile> = _profileFlow.asStateFlow()

    fun snapshot(): PiperProfile = synchronized(lock) { _profileFlow.value }

    fun record(event: PiperEvent): PiperProfile = synchronized(lock) {
        val next = PiperProfileUpdater.apply(_profileFlow.value, event, config)
        _profileFlow.value = next
        next
    }

    fun recordPlayback(
        track: PiperTrack,
        listenedMs: Long,
        trackDurationMs: Long? = track.durationMs,
        endReason: PlaybackEndReason = PlaybackEndReason.UNKNOWN,
        sourceContext: InteractionContext = InteractionContext.UNKNOWN,
        explicitRepeat: Boolean = false,
        timestampMs: Long = clock()
    ): PiperProfile = record(
        PiperEvent.TrackPlayed(
            track = track,
            listenedMs = listenedMs,
            trackDurationMs = trackDurationMs,
            endReason = endReason,
            sourceContext = sourceContext,
            explicitRepeat = explicitRepeat,
            timestampMs = timestampMs
        )
    )

    fun recordSearchQuery(
        query: String,
        timestampMs: Long = clock()
    ): PiperProfile = record(
        PiperEvent.SearchSubmitted(
            query = query,
            timestampMs = timestampMs
        )
    )

    fun recordSearchSelection(
        query: String,
        targetType: SearchTargetType = SearchTargetType.GENERAL,
        track: PiperTrack? = null,
        album: PiperAlbum? = null,
        artist: PiperArtist? = null,
        timestampMs: Long = clock()
    ): PiperProfile = record(
        PiperEvent.SearchSelected(
            query = query,
            targetType = targetType,
            track = track,
            album = album,
            artist = artist,
            timestampMs = timestampMs
        )
    )

    fun removeSearchHistory(
        query: String,
        timestampMs: Long = clock()
    ): PiperProfile = record(
        PiperEvent.SearchHistoryRemoved(
            query = query,
            timestampMs = timestampMs
        )
    )

    fun clearSearchHistory(timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.SearchHistoryCleared(timestampMs = timestampMs))

    fun likeTrack(track: PiperTrack, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.TrackLiked(track = track, timestampMs = timestampMs))

    fun unlikeTrack(track: PiperTrack, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.TrackUnliked(track = track, timestampMs = timestampMs))

    fun dislikeTrack(track: PiperTrack, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.TrackDisliked(track = track, timestampMs = timestampMs))

    fun undislikeTrack(track: PiperTrack, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.TrackUndisliked(track = track, timestampMs = timestampMs))

    fun addToPlaylist(
        track: PiperTrack,
        playlistName: String? = null,
        timestampMs: Long = clock()
    ): PiperProfile =
        record(PiperEvent.TrackAddedToPlaylist(track = track, playlistName = playlistName, timestampMs = timestampMs))

    fun followArtist(artist: PiperArtist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.ArtistFollowed(artist = artist, timestampMs = timestampMs))

    fun unfollowArtist(artist: PiperArtist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.ArtistUnfollowed(artist = artist, timestampMs = timestampMs))

    fun blockArtist(artist: PiperArtist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.ArtistDisliked(artist = artist, timestampMs = timestampMs))

    fun unblockArtist(artist: PiperArtist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.ArtistUndisliked(artist = artist, timestampMs = timestampMs))

    fun recordImpressions(tracks: List<PiperTrack>, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.RecommendationsShown(tracks = tracks, timestampMs = timestampMs))

    fun dismissTrack(
        track: PiperTrack,
        fromRadio: Boolean = false,
        timestampMs: Long = clock()
    ): PiperProfile =
        record(PiperEvent.TrackDismissed(track = track, fromRadio = fromRadio, timestampMs = timestampMs))

    fun warmStart(
        seeds: List<WarmStartSeed>,
        followedArtists: List<PiperArtist> = emptyList(),
        searchQueries: List<String> = emptyList(),
        timestampMs: Long = clock()
    ): PiperProfile =
        record(
            PiperEvent.WarmStartBatch(
                seeds = seeds,
                followedArtists = followedArtists,
                searchQueries = searchQueries,
                timestampMs = timestampMs
            )
        )

    fun recommend(
        candidates: List<PiperTrack>,
        request: RecommendationRequest = RecommendationRequest(nowMs = clock())
    ): List<Recommendation> {
        val current = snapshot()
        return PiperRecommender.recommend(current, candidates, request, config)
    }

    fun recommendAlbums(
        candidates: List<PiperAlbumCandidate>,
        limit: Int = candidates.size,
        nowMs: Long = clock()
    ): List<PiperAlbumCandidate> {
        val current = snapshot()
        return PiperRecommender.recommendAlbums(current, candidates, limit, nowMs, config)
    }

    fun recommendArtists(
        candidates: List<PiperArtistCandidate>,
        limit: Int = candidates.size,
        nowMs: Long = clock()
    ): List<PiperArtistCandidate> {
        val current = snapshot()
        return PiperRecommender.recommendArtists(current, candidates, limit, nowMs, config)
    }

    fun recommendPlaylists(
        candidates: List<PiperPlaylistCandidate>,
        limit: Int = candidates.size,
        nowMs: Long = clock()
    ): List<PiperPlaylistCandidate> {
        val current = snapshot()
        return PiperRecommender.recommendPlaylists(current, candidates, limit, nowMs, config)
    }

    fun scoreTrack(
        track: PiperTrack,
        request: RecommendationRequest = RecommendationRequest(nowMs = clock())
    ): Recommendation {
        val current = snapshot()
        return PiperRecommender.scoreTrack(current, track, request, config)
    }

    fun summarizeProfile(
        limit: Int = 10,
        nowMs: Long = clock()
    ): PiperProfileSummary {
        val current = snapshot()
        return PiperRecommender.summarizeProfile(current, limit, nowMs, config)
    }

    fun isTrackLiked(trackId: String): Boolean =
        snapshot().tracks[trackId]?.isLiked == true

    fun isTrackDisliked(trackId: String): Boolean =
        snapshot().tracks[trackId]?.isDisliked == true

    fun isArtistBlocked(artist: PiperArtist): Boolean {
        val current = snapshot()
        val key = PiperNormalization.artistKey(artist, current.artistsById) ?: return false
        return current.artists[key]?.isBlocked == true
    }

    fun exportJson(): String =
        PiperProfileSerializer.encodeToJson(snapshot())

    fun importJson(rawJson: String): PiperProfile = synchronized(lock) {
        val decoded = PiperProfileUpdater.prune(PiperProfileSerializer.decodeFromJson(rawJson), config)
        _profileFlow.value = decoded
        decoded
    }

    fun replaceProfile(profile: PiperProfile): PiperProfile = synchronized(lock) {
        val migrated = PiperProfileSerializer.migrate(profile)
        val bounded = PiperProfileUpdater.prune(migrated, config)
        _profileFlow.value = bounded
        bounded
    }

    fun reset(): PiperProfile = synchronized(lock) {
        val empty = PiperProfile(createdAtMs = clock(), updatedAtMs = clock())
        _profileFlow.value = empty
        empty
    }
}
