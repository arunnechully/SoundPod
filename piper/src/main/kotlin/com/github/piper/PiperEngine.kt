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
    config: PiperConfig = PiperConfig(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    /**
     * Piper's own history. When set, every event is appended as it happens (never rewriting
     * earlier entries), and entries newer than [initialProfile] are replayed on construction so a
     * stale snapshot loses nothing.
     */
    private val journal: PiperJournal? = null,
    initialTuning: PiperTuning? = null
) {
    private val lock = Any()
    private val baseConfig: PiperConfig = config
    private var tuning: PiperTuning? = initialTuning

    /** [baseConfig] with the self-tuned knobs applied; what scoring and updates actually use. */
    @Volatile
    private var config: PiperConfig = PiperSelfTuner.apply(config, initialTuning)
    private val _profileFlow = MutableStateFlow(replayJournal(initialProfile))
    val profileFlow: StateFlow<PiperProfile> = _profileFlow.asStateFlow()

    fun snapshot(): PiperProfile = synchronized(lock) { _profileFlow.value }

    fun record(event: PiperEvent): PiperProfile = synchronized(lock) {
        // Journal first: if we crash after this line the event is replayed on next start.
        val seq = journal?.let { j -> runCatching { j.append(event) }.getOrNull() }
        var next = PiperProfileUpdater.apply(_profileFlow.value, event, config)
        if (seq != null) next = next.copy(journalSeq = seq)
        _profileFlow.value = next
        next
    }

    /** Current tuning learned from history, or null if Piper has not tuned itself yet. */
    fun currentTuning(): PiperTuning? = synchronized(lock) { tuning }

    /**
     * Looks back over the journal, adjusts the recommendation knobs accordingly and returns the
     * new tuning (persist it and pass it back as `initialTuning` next launch). Null without a journal.
     */
    fun selfImprove(historyLimit: Int = 5_000): PiperTuning? {
        val source = journal ?: return null
        val entries = source.readRecent(historyLimit)
        return synchronized(lock) {
            val currentProfile = _profileFlow.value
            val (next, calibratedProfile) = PiperSelfTuner.tuneAndCalibrate(
                base = baseConfig,
                entries = entries,
                previous = tuning,
                profile = currentProfile
            )
            if (calibratedProfile != null && calibratedProfile !== currentProfile) {
                _profileFlow.value = calibratedProfile
            }
            applyTuning(next)
            next
        }
    }

    fun applyTuning(newTuning: PiperTuning?) = synchronized(lock) {
        tuning = newTuning
        config = PiperSelfTuner.apply(baseConfig, newTuning)
    }

    private fun replayJournal(profile: PiperProfile): PiperProfile {
        val source = journal ?: return profile
        return runCatching {
            var current = profile
            for (entry in source.readAfter(profile.journalSeq)) {
                current = PiperProfileUpdater.apply(current, entry.event, config)
                    .copy(journalSeq = entry.seq)
            }
            current
        }.getOrDefault(profile)
    }

    fun recordPlayback(
        track: PiperTrack,
        listenedMs: Long,
        trackDurationMs: Long? = track.durationMs,
        endReason: PlaybackEndReason = PlaybackEndReason.UNKNOWN,
        sourceContext: InteractionContext = InteractionContext.UNKNOWN,
        explicitRepeat: Boolean = false,
        suggestionSource: SuggestionSource = SuggestionSource.UNKNOWN,
        playlist: PiperPlaylist? = null,
        timestampMs: Long = clock()
    ): PiperProfile = record(
        PiperEvent.TrackPlayed(
            track = track,
            listenedMs = listenedMs,
            trackDurationMs = trackDurationMs,
            endReason = endReason,
            sourceContext = sourceContext,
            explicitRepeat = explicitRepeat,
            timestampMs = timestampMs,
            suggestionSource = suggestionSource,
            playlist = playlist
        )
    )

    fun recordSearchQuery(
        query: String,
        fromSuggestion: Boolean = false,
        timestampMs: Long = clock()
    ): PiperProfile = record(
        PiperEvent.SearchSubmitted(
            query = query,
            timestampMs = timestampMs,
            fromSuggestion = fromSuggestion
        )
    )

    fun recordSearchSelection(
        query: String,
        targetType: SearchTargetType = SearchTargetType.GENERAL,
        track: PiperTrack? = null,
        album: PiperAlbum? = null,
        artist: PiperArtist? = null,
        playlist: PiperPlaylist? = null,
        fromSuggestion: Boolean = false,
        timestampMs: Long = clock()
    ): PiperProfile = record(
        PiperEvent.SearchSelected(
            query = query,
            targetType = targetType,
            track = track,
            album = album,
            artist = artist,
            timestampMs = timestampMs,
            playlist = playlist,
            fromSuggestion = fromSuggestion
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

    fun enqueueTrack(
        track: PiperTrack,
        playNext: Boolean = false,
        timestampMs: Long = clock()
    ): PiperProfile =
        record(PiperEvent.TrackEnqueued(track = track, playNext = playNext, timestampMs = timestampMs))

    fun followArtist(artist: PiperArtist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.ArtistFollowed(artist = artist, timestampMs = timestampMs))

    fun unfollowArtist(artist: PiperArtist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.ArtistUnfollowed(artist = artist, timestampMs = timestampMs))

    fun bookmarkArtist(artist: PiperArtist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.ArtistBookmarked(artist = artist, timestampMs = timestampMs))

    fun unbookmarkArtist(artist: PiperArtist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.ArtistUnbookmarked(artist = artist, timestampMs = timestampMs))

    fun blockArtist(artist: PiperArtist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.ArtistDisliked(artist = artist, timestampMs = timestampMs))

    fun unblockArtist(artist: PiperArtist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.ArtistUndisliked(artist = artist, timestampMs = timestampMs))

    fun likeAlbum(album: PiperAlbum, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.AlbumLiked(album = album, timestampMs = timestampMs))

    fun unlikeAlbum(album: PiperAlbum, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.AlbumUnliked(album = album, timestampMs = timestampMs))

    fun blockAlbum(album: PiperAlbum, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.AlbumDisliked(album = album, timestampMs = timestampMs))

    fun unblockAlbum(album: PiperAlbum, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.AlbumUndisliked(album = album, timestampMs = timestampMs))

    fun bookmarkPlaylist(playlist: PiperPlaylist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.PlaylistBookmarked(playlist = playlist, timestampMs = timestampMs))

    fun unbookmarkPlaylist(playlist: PiperPlaylist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.PlaylistUnbookmarked(playlist = playlist, timestampMs = timestampMs))

    fun blockPlaylist(playlist: PiperPlaylist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.PlaylistDisliked(playlist = playlist, timestampMs = timestampMs))

    fun unblockPlaylist(playlist: PiperPlaylist, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.PlaylistUndisliked(playlist = playlist, timestampMs = timestampMs))

    fun recordImpressions(
        tracks: List<PiperTrack> = emptyList(),
        albums: List<PiperAlbum> = emptyList(),
        artists: List<PiperArtist> = emptyList(),
        playlists: List<PiperPlaylist> = emptyList(),
        source: SuggestionSource = SuggestionSource.UNKNOWN,
        timestampMs: Long = clock()
    ): PiperProfile =
        record(
            PiperEvent.RecommendationsShown(
                tracks = tracks,
                timestampMs = timestampMs,
                source = source,
                albums = albums,
                artists = artists,
                playlists = playlists
            )
        )

    fun recordSuggestionOpened(
        targetType: SearchTargetType,
        source: SuggestionSource = SuggestionSource.UNKNOWN,
        track: PiperTrack? = null,
        album: PiperAlbum? = null,
        artist: PiperArtist? = null,
        playlist: PiperPlaylist? = null,
        timestampMs: Long = clock()
    ): PiperProfile =
        record(
            PiperEvent.SuggestionOpened(
                targetType = targetType,
                source = source,
                track = track,
                album = album,
                artist = artist,
                playlist = playlist,
                timestampMs = timestampMs
            )
        )

    fun dismissTrack(
        track: PiperTrack,
        fromRadio: Boolean = false,
        suggestionSource: SuggestionSource = SuggestionSource.UNKNOWN,
        timestampMs: Long = clock()
    ): PiperProfile =
        record(
            PiperEvent.TrackDismissed(
                track = track,
                fromRadio = fromRadio,
                timestampMs = timestampMs,
                suggestionSource = suggestionSource
            )
        )

    fun dismissEntity(
        targetType: SearchTargetType,
        source: SuggestionSource = SuggestionSource.UNKNOWN,
        album: PiperAlbum? = null,
        artist: PiperArtist? = null,
        playlist: PiperPlaylist? = null,
        timestampMs: Long = clock()
    ): PiperProfile =
        record(
            PiperEvent.EntityDismissed(
                targetType = targetType,
                source = source,
                album = album,
                artist = artist,
                playlist = playlist,
                timestampMs = timestampMs
            )
        )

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

    fun enrichTrackMetadata(track: PiperTrack, timestampMs: Long = clock()): PiperProfile =
        record(PiperEvent.TrackMetadataEnriched(track = track, timestampMs = timestampMs))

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

    fun maturityFor(profile: PiperProfile = snapshot()): ProfileMaturity =
        PiperRecommender.maturityForInteractions(profile.totalInteractions)

    fun assessUserKnowledge(
        nowMs: Long = clock(),
        profile: PiperProfile = snapshot()
    ): UserKnowledgeAssessment =
        PiperRecommender.assessUserKnowledge(profile, nowMs, config)

    fun assessTakeoverStatus(
        nowMs: Long = clock(),
        profile: PiperProfile = snapshot()
    ): PiperTakeoverStatus =
        PiperRecommender.assessTakeoverStatus(profile, nowMs, config)

    fun hasEnoughDataForCandidateGeneration(
        nowMs: Long = clock(),
        profile: PiperProfile = snapshot()
    ): Boolean =
        PiperRecommender.hasEnoughDataForCandidateGeneration(profile, nowMs, config)

    fun recommendHeavyRotationTrackIds(
        limit: Int = 20,
        nowMs: Long = clock()
    ): List<String> =
        PiperRecommender.recommendHeavyRotationTrackIds(
            profile = snapshot(),
            limit = limit,
            nowMs = nowMs,
            config = config
        )

    fun selectQueueSuggestionTrackIds(
        seedTrack: PiperTrack? = null,
        excludeTrackIds: Set<String> = emptySet(),
        limit: Int = 1,
        nowMs: Long = clock()
    ): List<String> =
        PiperRecommender.selectQueueSuggestionTrackIds(
            profile = snapshot(),
            seedTrack = seedTrack,
            excludeTrackIds = excludeTrackIds,
            limit = limit,
            nowMs = nowMs,
            config = config
        )

    fun buildHomeCandidatePlan(
        maxArtists: Int = 6,
        maxQueries: Int = 4,
        maxRediscover: Int = 8,
        nowMs: Long = clock()
    ): PiperHomeCandidatePlan =
        PiperRecommender.buildHomeCandidatePlan(
            profile = snapshot(),
            maxArtists = maxArtists,
            maxQueries = maxQueries,
            maxRediscover = maxRediscover,
            nowMs = nowMs,
            config = config
        )

    fun buildHomeAlbumCandidatePlan(
        maxArtists: Int = 5,
        maxQueries: Int = 4,
        nowMs: Long = clock()
    ): PiperAlbumCandidatePlan =
        PiperRecommender.buildHomeAlbumCandidatePlan(
            profile = snapshot(),
            maxArtists = maxArtists,
            maxQueries = maxQueries,
            nowMs = nowMs,
            config = config
        )

    fun buildHomeArtistCandidatePlan(
        maxArtists: Int = 5,
        maxQueries: Int = 4,
        nowMs: Long = clock()
    ): PiperArtistCandidatePlan =
        PiperRecommender.buildHomeArtistCandidatePlan(
            profile = snapshot(),
            maxArtists = maxArtists,
            maxQueries = maxQueries,
            nowMs = nowMs,
            config = config
        )

    fun buildRadioCandidatePlan(
        seedTrack: PiperTrack,
        maxArtists: Int = 4,
        maxQueries: Int = 2,
        maxProfileTracks: Int = 12,
        nowMs: Long = clock()
    ): PiperRadioCandidatePlan =
        PiperRecommender.buildRadioCandidatePlan(
            profile = snapshot(),
            seedTrack = seedTrack,
            maxArtists = maxArtists,
            maxQueries = maxQueries,
            maxProfileTracks = maxProfileTracks,
            nowMs = nowMs,
            config = config
        )

    fun isTrackLiked(trackId: String): Boolean =
        snapshot().tracks[trackId]?.isLiked == true

    fun isTrackDisliked(trackId: String): Boolean =
        snapshot().tracks[trackId]?.isDisliked == true

    fun isArtistFollowed(artist: PiperArtist): Boolean {
        val current = snapshot()
        val key = PiperNormalization.artistKey(artist, current.artistsById) ?: return false
        return current.artists[key]?.isFollowed == true
    }

    fun isArtistBlocked(artist: PiperArtist): Boolean {
        val current = snapshot()
        val key = PiperNormalization.artistKey(artist, current.artistsById) ?: return false
        return current.artists[key]?.isBlocked == true
    }

    fun exportJson(): String =
        PiperProfileSerializer.encodeToJson(snapshot())

    fun importJson(rawJson: String): PiperProfile = synchronized(lock) {
        val decoded = PiperProfileUpdater.prune(PiperProfileSerializer.decodeFromJson(rawJson), config)
            .copy(journalSeq = journalHead())
        _profileFlow.value = decoded
        decoded
    }

    /** Everything Piper has journalled and still retains, oldest first. Empty without a journal. */
    fun exportHistory(): List<PiperJournalEntry> = synchronized(lock) {
        journal?.readAfter(0L).orEmpty()
    }

    /**
     * Restores a full backup atomically: the profile, Piper's own history and its learned tuning.
     * The local history is replaced by [history] (cleared when the backup has none) so it always
     * matches the restored profile.
     */
    fun restore(
        profile: PiperProfile,
        history: List<PiperJournalEntry> = emptyList(),
        restoredTuning: PiperTuning? = null
    ): PiperProfile = synchronized(lock) {
        journal?.replaceAll(history)
        applyTuning(restoredTuning)
        replaceProfile(profile)
    }

    fun replaceProfile(profile: PiperProfile): PiperProfile = synchronized(lock) {
        val migrated = PiperProfileSerializer.migrate(profile)
        val bounded = PiperProfileUpdater.prune(migrated, config).copy(journalSeq = journalHead())
        _profileFlow.value = bounded
        bounded
    }

    fun reset(): PiperProfile = synchronized(lock) {
        val empty = PiperProfile(createdAtMs = clock(), updatedAtMs = clock(), journalSeq = journalHead())
        _profileFlow.value = empty
        empty
    }

    /**
     * A replaced/reset profile already reflects everything journalled so far, so it must not
     * re-apply older entries on the next load. History itself stays in the journal.
     */
    private fun journalHead(): Long = journal?.lastSeq ?: 0L
}
