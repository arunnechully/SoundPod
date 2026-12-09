package com.github.piper

import kotlin.math.pow

internal object PiperProfileUpdater {

    internal enum class PlaybackOutcome {
        EARLY_SKIP,
        MID_SKIP,
        PARTIAL_LISTEN,
        COMPLETED,
        BRIEF_INTERRUPT
    }

    /** Classifies a play exactly as the profile updater does; shared with history analysis. */
    internal fun classifyPlay(
        listenedMs: Long,
        durationMs: Long?,
        endReason: PlaybackEndReason,
        config: PiperConfig
    ): PlaybackOutcome {
        val ratio = computeCompletionRatio(listenedMs, durationMs, endReason, config)
        return classifyPlayback(listenedMs, durationMs, ratio, endReason, config)
    }

    fun apply(profile: PiperProfile, event: PiperEvent, config: PiperConfig): PiperProfile {
        val nowMs = event.timestampMs
        val createdAt = if (profile.createdAtMs == 0L) nowMs else minOf(profile.createdAtMs, nowMs)

        if (event is PiperEvent.RecommendationsShown) {
            return handleRecommendationsShown(profile, event, config).let { shown ->
                shown.copy(
                    version = PiperProfile.CURRENT_VERSION,
                    createdAtMs = createdAt,
                    updatedAtMs = maxOf(shown.updatedAtMs, nowMs),
                    learningTimeline = ensureLearningStarted(shown.learningTimeline, nowMs)
                )
            }
        }

        if (event is PiperEvent.SearchHistoryRemoved) {
            return handleSearchHistoryRemoved(profile, event).copy(
                version = PiperProfile.CURRENT_VERSION,
                createdAtMs = createdAt,
                updatedAtMs = maxOf(profile.updatedAtMs, nowMs)
            )
        }

        if (event is PiperEvent.SearchHistoryCleared) {
            return profile.copy(
                version = PiperProfile.CURRENT_VERSION,
                createdAtMs = createdAt,
                updatedAtMs = maxOf(profile.updatedAtMs, nowMs),
                recentSearches = emptyList()
            )
        }

        if (event is PiperEvent.WarmStartBatch) {
            return handleWarmStartBatch(profile, event, config)
        }

        if (event is PiperEvent.TrackMetadataEnriched) {
            return handleTrackMetadataEnriched(profile, event, config).copy(
                version = PiperProfile.CURRENT_VERSION,
                createdAtMs = createdAt,
                updatedAtMs = maxOf(profile.updatedAtMs, nowMs)
            )
        }

        val nextSeq = profile.totalInteractions + 1L
        val updated = when (event) {
            is PiperEvent.TrackPlayed -> handleTrackPlayed(profile, event, nextSeq, config)
            is PiperEvent.SearchSubmitted -> handleSearchSubmitted(profile, event, nextSeq, config)
            is PiperEvent.SearchSelected -> handleSearchSelected(profile, event, nextSeq, config)
            is PiperEvent.TrackLiked -> handleTrackLiked(profile, event, nextSeq, config)
            is PiperEvent.TrackUnliked -> handleTrackUnliked(profile, event, nextSeq, config)
            is PiperEvent.TrackDisliked -> handleTrackDisliked(profile, event, nextSeq, config)
            is PiperEvent.TrackUndisliked -> handleTrackUndisliked(profile, event, nextSeq, config)
            is PiperEvent.TrackAddedToPlaylist -> handleAddedToPlaylist(profile, event, nextSeq, config)
            is PiperEvent.TrackEnqueued -> handleTrackEnqueued(profile, event, nextSeq, config)
            is PiperEvent.ArtistFollowed -> handleArtistFollow(profile, event.artist, followed = true, event.timestampMs, nextSeq, config)
            is PiperEvent.ArtistUnfollowed -> handleArtistFollow(profile, event.artist, followed = false, event.timestampMs, nextSeq, config)
            is PiperEvent.ArtistBookmarked -> handleArtistBookmark(profile, event.artist, bookmarked = true, event.timestampMs, nextSeq, config)
            is PiperEvent.ArtistUnbookmarked -> handleArtistBookmark(profile, event.artist, bookmarked = false, event.timestampMs, nextSeq, config)
            is PiperEvent.ArtistDisliked -> handleArtistBlock(profile, event.artist, blocked = true, event.timestampMs, nextSeq, config)
            is PiperEvent.ArtistUndisliked -> handleArtistBlock(profile, event.artist, blocked = false, event.timestampMs, nextSeq, config)
            is PiperEvent.AlbumLiked -> handleAlbumLike(profile, event.album, liked = true, event.timestampMs, nextSeq, config)
            is PiperEvent.AlbumUnliked -> handleAlbumLike(profile, event.album, liked = false, event.timestampMs, nextSeq, config)
            is PiperEvent.AlbumDisliked -> handleAlbumBlock(profile, event.album, blocked = true, event.timestampMs, nextSeq, config)
            is PiperEvent.AlbumUndisliked -> handleAlbumBlock(profile, event.album, blocked = false, event.timestampMs, nextSeq, config)
            is PiperEvent.PlaylistBookmarked -> handlePlaylistBookmark(profile, event.playlist, bookmarked = true, event.timestampMs, nextSeq, config)
            is PiperEvent.PlaylistUnbookmarked -> handlePlaylistBookmark(profile, event.playlist, bookmarked = false, event.timestampMs, nextSeq, config)
            is PiperEvent.PlaylistDisliked -> handlePlaylistBlock(profile, event.playlist, blocked = true, event.timestampMs, nextSeq, config)
            is PiperEvent.PlaylistUndisliked -> handlePlaylistBlock(profile, event.playlist, blocked = false, event.timestampMs, nextSeq, config)
            is PiperEvent.SuggestionOpened -> handleSuggestionOpened(profile, event, nextSeq, config)
            is PiperEvent.TrackDismissed -> handleTrackDismissed(profile, event, nextSeq, config)
            is PiperEvent.EntityDismissed -> handleEntityDismissed(profile, event, nextSeq, config)
            is PiperEvent.RecommendationsShown,
            is PiperEvent.SearchHistoryRemoved,
            is PiperEvent.SearchHistoryCleared,
            is PiperEvent.WarmStartBatch,
            is PiperEvent.TrackMetadataEnriched -> profile
        }

        val withTimeline = updated.copy(
            learningTimeline = recordTimelineActivity(updated.learningTimeline, nowMs, config)
        )

        return prune(
            withTimeline.copy(
                version = PiperProfile.CURRENT_VERSION,
                createdAtMs = createdAt,
                updatedAtMs = maxOf(withTimeline.updatedAtMs, nowMs),
                totalInteractions = nextSeq
            ),
            config
        )
    }

    internal fun decayScore(
        score: Double,
        lastAtMs: Long,
        nowMs: Long,
        halfLifeMs: Long,
        lastSeq: Long = 0L,
        currentSeq: Long = 0L,
        interactionHalfLife: Double = 0.0
    ): Double {
        if (score == 0.0) return 0.0
        var factor = 1.0
        if (lastAtMs in 1..<nowMs && halfLifeMs > 0L) {
            val elapsedMs = (nowMs - lastAtMs).toDouble()
            factor *= 0.5.pow(elapsedMs / halfLifeMs.toDouble())
        }
        if (lastSeq in 1..<currentSeq && interactionHalfLife > 0.0) {
            val elapsedInteractions = (currentSeq - lastSeq).toDouble()
            factor *= 0.5.pow(elapsedInteractions / interactionHalfLife)
        }
        return score * factor
    }

    internal fun trackSignature(title: String, artistKeys: List<String>): String? {
        val normTitle = PiperNormalization.normalizeTrackTitle(title)
        if (normTitle.isEmpty()) return null
        val primaryArtist = artistKeys.firstOrNull().orEmpty()
        return "$normTitle|$primaryArtist"
    }

    internal fun resolveTrackState(profile: PiperProfile, track: PiperTrack): TrackAffinityState? {
        profile.tracks[track.id]?.let { return it }
        val artistKeys = track.artists.mapNotNull { PiperNormalization.artistKey(it, profile.artistsById) }
        val sig = trackSignature(track.title, artistKeys) ?: return null
        val linkedId = profile.trackIdsBySignature[sig] ?: return null
        return profile.tracks[linkedId]
    }

    private fun applyPlasticDelta(
        decayedScore: Double,
        delta: Double,
        minScore: Double,
        maxScore: Double
    ): Double {
        if (delta == 0.0) return decayedScore
        val scaledDelta = when {
            delta > 0.0 && decayedScore > 0.0 -> {
                val headroom = (1.0 - (decayedScore / maxScore)).coerceIn(0.10, 1.0)
                delta * headroom
            }
            delta < 0.0 && decayedScore < 0.0 -> {
                val headroom = (1.0 - (decayedScore / minScore)).coerceIn(0.10, 1.0)
                delta * headroom
            }
            else -> delta
        }
        return (decayedScore + scaledDelta).coerceIn(minScore, maxScore)
    }

    private fun applyLongDelta(decayedScore: Double, delta: Double, config: PiperConfig): Double =
        applyPlasticDelta(decayedScore, delta, config.minAffinityScore, config.maxAffinityScore)

    private fun applyShortDelta(decayedScore: Double, delta: Double, config: PiperConfig): Double {
        val adjusted = if (delta < 0.0 && decayedScore > 0.0) {
            delta * config.shortTermSkipReversalMultiplier
        } else {
            delta
        }
        return applyPlasticDelta(decayedScore, adjusted, config.shortTermMinScore, config.shortTermMaxScore)
    }

    private fun streakMultiplier(streakCount: Int, config: PiperConfig): Double {
        if (streakCount <= 0) return 1.0
        return (1.0 + config.streakAdaptationStep * streakCount).coerceAtMost(config.maxStreakMultiplier)
    }

    private fun handleWarmStartBatch(
        profile: PiperProfile,
        event: PiperEvent.WarmStartBatch,
        config: PiperConfig
    ): PiperProfile {
        val originalEpochs = profile.learningTimeline.activeDayEpochs
        val baselineStart = profile.learningTimeline.learningStartedAtMs.takeIf { it > 0L } ?: event.timestampMs
        var current = profile
        for (artist in event.followedArtists) {
            current = apply(current, PiperEvent.ArtistFollowed(artist = artist, timestampMs = event.timestampMs), config)
        }
        val sortedSeeds = event.seeds.sortedBy { it.lastPlayedAtMs }
        for ((track, playCount, totalListenedMs, isLiked, isDisliked, lastPlayedAtMs) in sortedSeeds) {
            val ts = lastPlayedAtMs.takeIf { it > 0L } ?: event.timestampMs
            val effectivePlays = playCount.coerceIn(0, 5)
            val perPlayMs = if (effectivePlays > 0 && totalListenedMs > 0L) {
                (totalListenedMs / effectivePlays).coerceAtLeast(30_000L)
            } else {
                track.durationMs ?: 180_000L
            }
            repeat(effectivePlays) { idx ->
                current = apply(
                    current,
                    PiperEvent.TrackPlayed(
                        track = track,
                        listenedMs = perPlayMs,
                        trackDurationMs = track.durationMs,
                        endReason = PlaybackEndReason.COMPLETED,
                        sourceContext = InteractionContext.LIBRARY,
                        timestampMs = ts + idx * 1_000L
                    ),
                    config
                )
            }
            if (isLiked) {
                current = apply(current, PiperEvent.TrackLiked(track = track, timestampMs = ts), config)
            }
            if (isDisliked) {
                current = apply(current, PiperEvent.TrackDisliked(track = track, timestampMs = ts), config)
            }
        }
        event.searchQueries.forEachIndexed { idx, rawQuery ->
            val trimmed = rawQuery.trim()
            if (trimmed.length >= 2) {
                current = apply(
                    current,
                    PiperEvent.SearchSubmitted(
                        query = trimmed,
                        timestampMs = event.timestampMs + idx * 10L
                    ),
                    config
                )
            }
        }
        val boundedEpochs = (originalEpochs + config.epochDayAt(event.timestampMs)).let { set ->
            if (set.size > 400) set.sortedDescending().take(400).toSet() else set
        }
        return current.copy(
            learningTimeline = current.learningTimeline.copy(
                learningStartedAtMs = baselineStart,
                activeDayEpochs = boundedEpochs
            )
        )
    }

    private fun handleSearchHistoryRemoved(
        profile: PiperProfile,
        event: PiperEvent.SearchHistoryRemoved
    ): PiperProfile {
        val norm = PiperNormalization.normalizeText(event.query)
        if (norm.isEmpty()) return profile
        val filtered = profile.recentSearches.filterNot { it.normalizedQuery == norm }
        return if (filtered.size == profile.recentSearches.size) profile else profile.copy(recentSearches = filtered)
    }

    private fun handleTrackMetadataEnriched(
        profile: PiperProfile,
        event: PiperEvent.TrackMetadataEnriched,
        config: PiperConfig
    ): PiperProfile {
        val existing = resolveTrackState(profile, event.track) ?: return profile
        if (existing.isDisliked || (existing.playCount == 0 && !existing.isLiked)) return profile
        if (!existing.isLiked && existing.completionCount == 0 && existing.earlySkipCount > 0) return profile

        val existingNormTags = existing.tags.mapTo(HashSet()) { PiperNormalization.normalizeText(it) }
        val newTags = event.track.allTags
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !PiperNormalization.isPlaceholderTag(it) }
            .filter { PiperNormalization.normalizeText(it) !in existingNormTags }
            .distinctBy { PiperNormalization.normalizeText(it) }
            .toSet()

        val newYear = event.track.releaseYear?.takeIf { it in 1900..2100 }
        val resolvedYear = existing.releaseYear ?: newYear
        if (newTags.isEmpty() && resolvedYear == existing.releaseYear) return profile

        val weight = if (existing.isLiked) config.likeTagDelta else config.completionTagDelta
        val nowMs = event.timestampMs
        val seq = profile.totalInteractions

        val updatedTags = if (newTags.isNotEmpty()) {
            applyRawTagDelta(
                map = profile.tags,
                rawTags = newTags,
                nowMs = nowMs,
                nextSeq = seq,
                delta = weight,
                likeDelta = if (existing.isLiked) 1 else 0,
                config = config
            )
        } else {
            profile.tags
        }

        val updatedContextTags = if (newTags.isNotEmpty()) {
            updateBucketAffinity(
                current = profile.contextTagAffinity,
                bucket = config.timeBucketAt(nowMs),
                keys = newTags.map { PiperNormalization.tagKey(it) },
                delta = weight,
                config = config
            )
        } else {
            profile.contextTagAffinity
        }

        val updatedEra = if (existing.releaseYear == null && resolvedYear != null) {
            updateEraAffinity(profile.eraAffinity, resolvedYear, weight, config)
        } else {
            profile.eraAffinity
        }

        val updatedTrack = existing.copy(
            tags = existing.tags + newTags,
            releaseYear = resolvedYear
        )
        return profile.copy(
            tracks = profile.tracks + (existing.trackId to updatedTrack),
            tags = updatedTags,
            contextTagAffinity = updatedContextTags,
            eraAffinity = updatedEra
        )
    }

    private fun handleRecommendationsShown(
        profile: PiperProfile,
        event: PiperEvent.RecommendationsShown,
        config: PiperConfig
    ): PiperProfile {
        if (event.tracks.isEmpty() && event.albums.isEmpty() && event.artists.isEmpty() && event.playlists.isEmpty()) {
            return profile
        }
        val nowMs = event.timestampMs
        val updatedTracks = profile.tracks.toMutableMap()
        val updatedSignatures = profile.trackIdsBySignature.toMutableMap()

        for (track in event.tracks) {
            val existing = updatedTracks[track.id]
            val artistKeys = track.artists.mapNotNull { PiperNormalization.artistKey(it, profile.artistsById) }
            val normTitle = PiperNormalization.normalizeTrackTitle(track.title)
            val decayedImpressions = if (existing != null && existing.ignoredImpressionCount > 0 && existing.lastRecommendedAtMs != null) {
                val factor = decayScore(1.0, existing.lastRecommendedAtMs, nowMs, config.impressionFatigueHalfLifeMs)
                (existing.ignoredImpressionCount * factor).toInt()
            } else 0

            val nextState = (existing ?: TrackAffinityState(
                trackId = track.id,
                title = track.title,
                normalizedTitle = normTitle,
                artistKeys = artistKeys,
                tags = track.allTags,
                releaseYear = track.releaseYear,
                firstInteractedAtMs = nowMs,
                lastInteractedAtMs = nowMs,
                lastInteractionSeq = profile.totalInteractions
            )).copy(
                ignoredImpressionCount = (decayedImpressions + 1).coerceAtMost(20),
                lastRecommendedAtMs = nowMs
            )
            updatedTracks[track.id] = nextState
            trackSignature(track.title, artistKeys)?.let { sig ->
                updatedSignatures.putIfAbsent(sig, track.id)
            }
        }

        val (_, artistsMap0, artistsById) = ensureArtists(profile, event.artists, nowMs, profile.totalInteractions)
        val updatedArtists = artistsMap0.toMutableMap()
        for (artist in event.artists) {
            val key = PiperNormalization.artistKey(artist, artistsById) ?: continue
            val existing = updatedArtists[key] ?: continue
            val decayedImpressions = if (existing.ignoredImpressionCount > 0 && existing.lastRecommendedAtMs != null) {
                val factor = decayScore(1.0, existing.lastRecommendedAtMs, nowMs, config.impressionFatigueHalfLifeMs)
                (existing.ignoredImpressionCount * factor).toInt()
            } else 0
            updatedArtists[key] = existing.copy(
                ignoredImpressionCount = (decayedImpressions + 1).coerceAtMost(20),
                lastRecommendedAtMs = nowMs
            )
        }

        var albumsMap = profile.albums.toMutableMap()
        var albumsById = profile.albumsById.toMutableMap()
        for (album in event.albums) {
            val (key, nextMap, nextById) = ensureAlbum(
                profile.copy(albums = albumsMap, albumsById = albumsById),
                album, nowMs, profile.totalInteractions
            )
            albumsMap = nextMap.toMutableMap()
            albumsById = nextById.toMutableMap()
            if (key != null) {
                val existing = albumsMap[key] ?: continue
                val decayedImpressions = if (existing.ignoredImpressionCount > 0 && existing.lastRecommendedAtMs != null) {
                    val factor = decayScore(1.0, existing.lastRecommendedAtMs, nowMs, config.impressionFatigueHalfLifeMs)
                    (existing.ignoredImpressionCount * factor).toInt()
                } else 0
                albumsMap[key] = existing.copy(
                    ignoredImpressionCount = (decayedImpressions + 1).coerceAtMost(20),
                    lastRecommendedAtMs = nowMs
                )
            }
        }

        var playlistsMap = profile.playlists.toMutableMap()
        var playlistsById = profile.playlistsById.toMutableMap()
        for (playlist in event.playlists) {
            val (key, nextMap, nextById) = ensurePlaylist(
                profile.copy(playlists = playlistsMap, playlistsById = playlistsById),
                playlist, nowMs, profile.totalInteractions
            )
            playlistsMap = nextMap.toMutableMap()
            playlistsById = nextById.toMutableMap()
            if (key != null) {
                val existing = playlistsMap[key] ?: continue
                val decayedImpressions = if (existing.ignoredImpressionCount > 0 && existing.lastRecommendedAtMs != null) {
                    val factor = decayScore(1.0, existing.lastRecommendedAtMs, nowMs, config.impressionFatigueHalfLifeMs)
                    (existing.ignoredImpressionCount * factor).toInt()
                } else 0
                playlistsMap[key] = existing.copy(
                    ignoredImpressionCount = (decayedImpressions + 1).coerceAtMost(20),
                    lastRecommendedAtMs = nowMs
                )
            }
        }

        var timeline = profile.learningTimeline
        if (event.tracks.isNotEmpty()) {
            timeline = updateTimelineStats(timeline, SearchTargetType.TRACK, event.source, shownDelta = event.tracks.size)
        }
        if (event.albums.isNotEmpty()) {
            timeline = updateTimelineStats(timeline, SearchTargetType.ALBUM, event.source, shownDelta = event.albums.size)
        }
        if (event.artists.isNotEmpty()) {
            timeline = updateTimelineStats(timeline, SearchTargetType.ARTIST, event.source, shownDelta = event.artists.size)
        }
        if (event.playlists.isNotEmpty()) {
            timeline = updateTimelineStats(timeline, SearchTargetType.PLAYLIST, event.source, shownDelta = event.playlists.size)
        }

        return profile.copy(
            tracks = updatedTracks,
            trackIdsBySignature = updatedSignatures,
            artists = updatedArtists,
            artistsById = artistsById,
            albums = albumsMap,
            albumsById = albumsById,
            playlists = playlistsMap,
            playlistsById = playlistsById,
            learningTimeline = timeline
        )
    }

    private fun handleTrackPlayed(
        profile: PiperProfile,
        event: PiperEvent.TrackPlayed,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val nowMs = event.timestampMs
        val track = event.track
        val listenedMs = event.listenedMs.coerceAtLeast(0L)
        val durationMs = event.trackDurationMs?.takeIf { it > 0L } ?: track.durationMs?.takeIf { it > 0L }
        val ratio = computeCompletionRatio(listenedMs, durationMs, event.endReason, config)
        val outcome = classifyPlayback(listenedMs, durationMs, ratio, event.endReason, config)

        val (artistKeys, artistsMap0, artistsById) = ensureArtists(profile, track.artists, nowMs, nextSeq)
        val (albumKey, albumsMap0, albumsById) = ensureAlbum(profile, track.album, nowMs, nextSeq)
        val tagKeys = track.allTags.map { PiperNormalization.tagKey(it) }

        val existingTrack = profile.tracks[track.id] ?: resolveTrackState(profile, track)
        val recentSearchLanguage = if (event.sourceContext in setOf(
                InteractionContext.SEARCH_TRACK,
                InteractionContext.SEARCH_ALBUM,
                InteractionContext.SEARCH_ARTIST
            )
        ) {
            profile.recentSearches.lastOrNull()?.let { PiperLanguage.inferFromText(it.query) }
        } else null
        val trackLanguage = PiperLanguage.inferTrackLanguage(
            track = track,
            artistKeys = artistKeys,
            artistLanguages = profile.artistLanguages,
            existingTrackLanguage = existingTrack?.language,
            artistLanguageCounts = profile.artistLanguageCounts
        ) ?: recentSearchLanguage

        val isRepeat = outcome != PlaybackOutcome.EARLY_SKIP && (
            event.explicitRepeat || isRecentRepeat(profile.recentHistory, track.id, nowMs, config)
        )

        val intentMultiplier = when (event.sourceContext) {
            InteractionContext.SEARCH_TRACK,
            InteractionContext.SEARCH_ALBUM,
            InteractionContext.SEARCH_ARTIST,
            InteractionContext.USER_QUEUE -> config.intentionalSearchMultiplier
            InteractionContext.RECOMMENDATION -> config.recommendationPickMultiplier
            else -> 1.0
        }

        val isSkipOutcome = outcome == PlaybackOutcome.EARLY_SKIP || outcome == PlaybackOutcome.MID_SKIP
        val isInstantSkip = outcome == PlaybackOutcome.EARLY_SKIP ||
            (event.endReason == PlaybackEndReason.SKIPPED && listenedMs <= config.instantSkipMaxMs)
        val isPiperQueueSuggestion = event.sourceContext == InteractionContext.PIPER_QUEUE_SUGGESTION ||
            (event.sourceContext == InteractionContext.RADIO_AUTOPLAY && event.suggestionSource == SuggestionSource.PIPER)

        val radioSkipMultiplier = when {
            isInstantSkip && isPiperQueueSuggestion -> config.piperQueueInstantSkipMultiplier
            isSkipOutcome && event.sourceContext == InteractionContext.RADIO_AUTOPLAY -> config.radioAutoplaySkipMultiplier
            else -> 1.0
        }

        val trackStreakMult = when (outcome) {
            PlaybackOutcome.EARLY_SKIP, PlaybackOutcome.MID_SKIP ->
                streakMultiplier(existingTrack?.consecutiveSkipCount ?: 0, config)
            PlaybackOutcome.COMPLETED ->
                if ((existingTrack?.affinityScore ?: 0.0) < 0.0) {
                    streakMultiplier(existingTrack?.consecutiveCompletionCount ?: 0, config)
                } else 1.0
            else -> 1.0
        }

        var trackDelta = when {
            outcome == PlaybackOutcome.EARLY_SKIP -> config.earlySkipTrackDelta * trackStreakMult * radioSkipMultiplier
            isInstantSkip -> config.earlySkipTrackDelta * trackStreakMult * radioSkipMultiplier
            outcome == PlaybackOutcome.MID_SKIP -> config.midSkipTrackDelta * trackStreakMult * radioSkipMultiplier
            outcome == PlaybackOutcome.PARTIAL_LISTEN -> config.partialInterruptTrackDelta * intentMultiplier
            outcome == PlaybackOutcome.COMPLETED -> {
                val queueBonus = if (isPiperQueueSuggestion) config.piperQueueCompletionBonus else 0.0
                (config.completionTrackDelta * intentMultiplier * trackStreakMult) + queueBonus
            }
            else -> 0.0
        }

        val baseArtistDelta = when {
            outcome == PlaybackOutcome.EARLY_SKIP || isInstantSkip -> config.earlySkipArtistDelta * radioSkipMultiplier
            outcome == PlaybackOutcome.MID_SKIP -> config.midSkipArtistDelta
            outcome == PlaybackOutcome.PARTIAL_LISTEN -> config.partialInterruptArtistDelta * intentMultiplier
            outcome == PlaybackOutcome.COMPLETED -> config.completionArtistDelta * intentMultiplier
            else -> 0.0
        }

        val baseAlbumDelta = when {
            outcome == PlaybackOutcome.EARLY_SKIP || isInstantSkip -> config.earlySkipAlbumDelta * radioSkipMultiplier
            outcome == PlaybackOutcome.MID_SKIP -> config.midSkipAlbumDelta
            outcome == PlaybackOutcome.PARTIAL_LISTEN -> config.partialInterruptAlbumDelta * intentMultiplier
            outcome == PlaybackOutcome.COMPLETED -> config.completionAlbumDelta * intentMultiplier
            else -> 0.0
        }

        val tagDelta = when {
            outcome == PlaybackOutcome.EARLY_SKIP || isInstantSkip -> config.earlySkipTagDelta * radioSkipMultiplier
            outcome == PlaybackOutcome.MID_SKIP -> config.midSkipTagDelta
            outcome == PlaybackOutcome.PARTIAL_LISTEN -> config.partialInterruptTagDelta * intentMultiplier
            outcome == PlaybackOutcome.COMPLETED -> config.completionTagDelta * intentMultiplier
            else -> 0.0
        }

        val languageDelta = when {
            outcome == PlaybackOutcome.EARLY_SKIP || isInstantSkip -> config.earlySkipLanguageDelta * radioSkipMultiplier
            outcome == PlaybackOutcome.MID_SKIP -> config.midSkipLanguageDelta
            outcome == PlaybackOutcome.PARTIAL_LISTEN -> config.partialInterruptLanguageDelta * intentMultiplier
            outcome == PlaybackOutcome.COMPLETED -> config.completionLanguageDelta * intentMultiplier
            else -> 0.0
        }

        var repeatArtistBonus = 0.0
        var repeatAlbumBonus = 0.0
        if (isRepeat && (outcome == PlaybackOutcome.COMPLETED || outcome == PlaybackOutcome.PARTIAL_LISTEN)) {
            val prevRepeats = existingTrack?.repeatCount ?: 0
            val scale = 1.0 / (1.0 + config.repeatDiminishingFactor * prevRepeats)
            trackDelta += config.repeatTrackBonus * scale
            repeatArtistBonus = config.repeatArtistBonus * scale
            repeatAlbumBonus = config.repeatAlbumBonus * scale
        }

        val decayedTrackLong = existingTrack?.let {
            decayScore(
                it.affinityScore, it.lastInteractedAtMs, nowMs, config.trackHalfLifeMs,
                it.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
        } ?: 0.0
        val decayedTrackShort = existingTrack?.let {
            decayScore(
                it.shortTermScore, it.lastInteractedAtMs, nowMs, config.shortTermTrackHalfLifeMs,
                it.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
        } ?: 0.0

        val nextTrackSkipStreak = if (isSkipOutcome || isInstantSkip) (existingTrack?.consecutiveSkipCount ?: 0) + 1 else if (outcome == PlaybackOutcome.COMPLETED) 0 else (existingTrack?.consecutiveSkipCount ?: 0)
        val nextTrackCompletionStreak = if (outcome == PlaybackOutcome.COMPLETED) (existingTrack?.consecutiveCompletionCount ?: 0) + 1 else if (isSkipOutcome || isInstantSkip) 0 else (existingTrack?.consecutiveCompletionCount ?: 0)
        val (trackSuggestLessUntil, trackSuggestLessCount) = when {
            isInstantSkip -> computeSuggestLessUntil(existingTrack?.suggestLessCount ?: 0, nowMs, config)
            outcome == PlaybackOutcome.COMPLETED -> null to 0
            else -> existingTrack?.suggestLessUntilMs to (existingTrack?.suggestLessCount ?: 0)
        }
        val normTitle = PiperNormalization.normalizeTrackTitle(track.title)

        val updatedTrack = TrackAffinityState(
            trackId = track.id,
            title = track.title,
            normalizedTitle = normTitle,
            artistKeys = artistKeys.ifEmpty { existingTrack?.artistKeys.orEmpty() },
            albumKey = albumKey ?: existingTrack?.albumKey,
            tags = (existingTrack?.tags.orEmpty() + track.allTags),
            releaseYear = track.releaseYear ?: existingTrack?.releaseYear,
            language = trackLanguage ?: existingTrack?.language,
            affinityScore = applyLongDelta(decayedTrackLong, trackDelta, config),
            shortTermScore = applyShortDelta(decayedTrackShort, trackDelta, config),
            playCount = (existingTrack?.playCount ?: 0) + 1,
            completionCount = (existingTrack?.completionCount ?: 0) + if (outcome == PlaybackOutcome.COMPLETED) 1 else 0,
            earlySkipCount = (existingTrack?.earlySkipCount ?: 0) + if (outcome == PlaybackOutcome.EARLY_SKIP) 1 else 0,
            midSkipCount = (existingTrack?.midSkipCount ?: 0) + if (outcome == PlaybackOutcome.MID_SKIP) 1 else 0,
            repeatCount = (existingTrack?.repeatCount ?: 0) + if (isRepeat) 1 else 0,
            consecutiveSkipCount = nextTrackSkipStreak,
            consecutiveCompletionCount = nextTrackCompletionStreak,
            totalListenedMs = (existingTrack?.totalListenedMs ?: 0L) + listenedMs,
            isLiked = existingTrack?.isLiked ?: false,
            isDisliked = existingTrack?.isDisliked ?: false,
            addedToPlaylistCount = existingTrack?.addedToPlaylistCount ?: 0,
            ignoredImpressionCount = 0, // User interacted with the track; reset impression fatigue
            lastRecommendedAtMs = existingTrack?.lastRecommendedAtMs,
            firstInteractedAtMs = existingTrack?.firstInteractedAtMs?.takeIf { it > 0L } ?: nowMs,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq,
            lastPlayedAtMs = nowMs,
            lastSkippedAtMs = if (isSkipOutcome || isInstantSkip) nowMs else existingTrack?.lastSkippedAtMs,
            suggestLessUntilMs = trackSuggestLessUntil,
            suggestLessCount = trackSuggestLessCount
        )

        val updatedArtists = artistsMap0.toMutableMap()
        for (artistKey in artistKeys) {
            val cur = updatedArtists.getValue(artistKey)
            val artistStreakMult = when {
                outcome == PlaybackOutcome.EARLY_SKIP || isInstantSkip -> streakMultiplier(cur.consecutiveSkipCount, config)
                outcome == PlaybackOutcome.COMPLETED -> if (cur.affinityScore < 0.0) streakMultiplier(cur.consecutiveCompletionCount, config) else 1.0
                else -> 1.0
            }
            val effectiveArtistDelta = (baseArtistDelta * artistStreakMult) + repeatArtistBonus

            val decayedLong = decayScore(
                cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
            val decayedShort = decayScore(
                cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )

            val nextSkipStreak = when {
                outcome == PlaybackOutcome.EARLY_SKIP || isInstantSkip -> cur.consecutiveSkipCount + 1
                outcome == PlaybackOutcome.MID_SKIP || outcome == PlaybackOutcome.COMPLETED -> 0
                else -> cur.consecutiveSkipCount
            }
            val nextCompStreak = when {
                outcome == PlaybackOutcome.COMPLETED -> cur.consecutiveCompletionCount + 1
                outcome == PlaybackOutcome.EARLY_SKIP || isInstantSkip -> 0
                else -> cur.consecutiveCompletionCount
            }
            val artistNotEstablished = cur.completionCount == 0 && !cur.isFollowed && cur.affinityScore <= 0.0
            val (nextArtistSlUntil, nextArtistSlCount) = when {
                isInstantSkip && (artistNotEstablished || nextSkipStreak >= 2 || event.sourceContext == InteractionContext.ARTIST_PAGE) ->
                    computeSuggestLessUntil(cur.suggestLessCount, nowMs, config)
                outcome == PlaybackOutcome.COMPLETED -> null to 0
                else -> cur.suggestLessUntilMs to cur.suggestLessCount
            }

            updatedArtists[artistKey] = cur.copy(
                affinityScore = applyLongDelta(decayedLong, effectiveArtistDelta, config),
                shortTermScore = applyShortDelta(decayedShort, effectiveArtistDelta, config),
                playCount = cur.playCount + 1,
                completionCount = cur.completionCount + if (outcome == PlaybackOutcome.COMPLETED) 1 else 0,
                earlySkipCount = cur.earlySkipCount + if (outcome == PlaybackOutcome.EARLY_SKIP) 1 else 0,
                midSkipCount = cur.midSkipCount + if (outcome == PlaybackOutcome.MID_SKIP) 1 else 0,
                consecutiveSkipCount = nextSkipStreak,
                consecutiveCompletionCount = nextCompStreak,
                ignoredImpressionCount = 0,
                lastInteractedAtMs = nowMs,
                lastInteractionSeq = nextSeq,
                suggestLessUntilMs = nextArtistSlUntil,
                suggestLessCount = nextArtistSlCount
            )
        }

        val updatedAlbums = albumsMap0.toMutableMap()
        if (albumKey != null) {
            val cur = updatedAlbums.getValue(albumKey)
            val albumStreakMult = if (outcome == PlaybackOutcome.EARLY_SKIP || isInstantSkip) {
                streakMultiplier(cur.consecutiveSkipCount, config)
            } else 1.0
            val effectiveAlbumDelta = (baseAlbumDelta * albumStreakMult) + repeatAlbumBonus

            val decayedLong = decayScore(
                cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
            val decayedShort = decayScore(
                cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
            val nextAlbumSkipStreak = if (outcome == PlaybackOutcome.EARLY_SKIP || isInstantSkip) cur.consecutiveSkipCount + 1 else if (outcome == PlaybackOutcome.COMPLETED) 0 else cur.consecutiveSkipCount
            val albumNotEstablished = cur.completionCount == 0 && cur.likeCount == 0 && cur.affinityScore <= 0.0
            val (nextAlbumSlUntil, nextAlbumSlCount) = when {
                isInstantSkip && (albumNotEstablished || nextAlbumSkipStreak >= 2 || event.sourceContext == InteractionContext.ALBUM_PAGE) ->
                    computeSuggestLessUntil(cur.suggestLessCount, nowMs, config)
                outcome == PlaybackOutcome.COMPLETED -> null to 0
                else -> cur.suggestLessUntilMs to cur.suggestLessCount
            }
            updatedAlbums[albumKey] = cur.copy(
                affinityScore = applyLongDelta(decayedLong, effectiveAlbumDelta, config),
                shortTermScore = applyShortDelta(decayedShort, effectiveAlbumDelta, config),
                playCount = cur.playCount + 1,
                completionCount = cur.completionCount + if (outcome == PlaybackOutcome.COMPLETED) 1 else 0,
                earlySkipCount = cur.earlySkipCount + if (outcome == PlaybackOutcome.EARLY_SKIP) 1 else 0,
                midSkipCount = cur.midSkipCount + if (outcome == PlaybackOutcome.MID_SKIP) 1 else 0,
                consecutiveSkipCount = nextAlbumSkipStreak,
                consecutiveCompletionCount = if (outcome == PlaybackOutcome.COMPLETED) cur.consecutiveCompletionCount + 1 else cur.consecutiveCompletionCount,
                ignoredImpressionCount = 0,
                lastInteractedAtMs = nowMs,
                lastInteractionSeq = nextSeq,
                suggestLessUntilMs = nextAlbumSlUntil,
                suggestLessCount = nextAlbumSlCount
            )
        }

        val (playlistKey, playlistsMap0, playlistsById) = ensurePlaylist(profile, event.playlist, nowMs, nextSeq)
        val updatedPlaylists = playlistsMap0.toMutableMap()
        if (playlistKey != null) {
            val cur = updatedPlaylists.getValue(playlistKey)
            val plDelta = when {
                outcome == PlaybackOutcome.COMPLETED -> config.playlistCompletionDelta * intentMultiplier
                outcome == PlaybackOutcome.PARTIAL_LISTEN -> config.playlistCompletionDelta * 0.45
                outcome == PlaybackOutcome.EARLY_SKIP || isInstantSkip -> config.playlistEarlySkipDelta * radioSkipMultiplier
                else -> 0.0
            }
            val decayedLong = decayScore(
                cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
            val decayedShort = decayScore(
                cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
            val nextPlSkipStreak = when {
                outcome == PlaybackOutcome.EARLY_SKIP || isInstantSkip -> cur.consecutiveSkipCount + 1
                outcome == PlaybackOutcome.COMPLETED || outcome == PlaybackOutcome.MID_SKIP -> 0
                else -> cur.consecutiveSkipCount
            }
            val plNotEstablished = cur.completionCount == 0 && !cur.isFollowed && cur.affinityScore <= 0.0
            val (nextPlSlUntil, nextPlSlCount) = when {
                isInstantSkip && (plNotEstablished || nextPlSkipStreak >= 2) ->
                    computeSuggestLessUntil(cur.suggestLessCount, nowMs, config)
                outcome == PlaybackOutcome.COMPLETED -> null to 0
                else -> cur.suggestLessUntilMs to cur.suggestLessCount
            }
            updatedPlaylists[playlistKey] = cur.copy(
                affinityScore = applyLongDelta(decayedLong, plDelta, config),
                shortTermScore = applyShortDelta(decayedShort, plDelta, config),
                playCount = cur.playCount + 1,
                completionCount = cur.completionCount + if (outcome == PlaybackOutcome.COMPLETED) 1 else 0,
                earlySkipCount = cur.earlySkipCount + if (outcome == PlaybackOutcome.EARLY_SKIP) 1 else 0,
                midSkipCount = cur.midSkipCount + if (outcome == PlaybackOutcome.MID_SKIP) 1 else 0,
                consecutiveSkipCount = nextPlSkipStreak,
                consecutiveCompletionCount = if (outcome == PlaybackOutcome.COMPLETED) cur.consecutiveCompletionCount + 1 else if (isInstantSkip) 0 else cur.consecutiveCompletionCount,
                ignoredImpressionCount = 0,
                lastInteractedAtMs = nowMs,
                lastInteractionSeq = nextSeq,
                suggestLessUntilMs = nextPlSlUntil,
                suggestLessCount = nextPlSlCount
            )
        }

        val updatedTags = profile.tags.toMutableMap()
        for ((rawTag, tagKey) in track.allTags.zip(tagKeys)) {
            val cur = updatedTags[tagKey] ?: EntityAffinityState(key = tagKey, displayName = rawTag.trim(), lastInteractionSeq = nextSeq)
            val decayedLong = decayScore(
                cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
            val decayedShort = decayScore(
                cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
            updatedTags[tagKey] = cur.copy(
                affinityScore = applyLongDelta(decayedLong, tagDelta, config),
                shortTermScore = applyShortDelta(decayedShort, tagDelta, config),
                playCount = cur.playCount + 1,
                completionCount = cur.completionCount + if (outcome == PlaybackOutcome.COMPLETED) 1 else 0,
                earlySkipCount = cur.earlySkipCount + if (outcome == PlaybackOutcome.EARLY_SKIP) 1 else 0,
                midSkipCount = cur.midSkipCount + if (outcome == PlaybackOutcome.MID_SKIP) 1 else 0,
                lastInteractedAtMs = nowMs,
                lastInteractionSeq = nextSeq
            )
        }

        val updatedLanguages = updateLanguageOnPlayback(
            current = profile.languages,
            language = trackLanguage,
            delta = languageDelta,
            outcome = outcome,
            nowMs = nowMs,
            nextSeq = nextSeq,
            config = config
        )
        val langEvidenceWeight = when (outcome) {
            PlaybackOutcome.COMPLETED -> 1.0
            PlaybackOutcome.PARTIAL_LISTEN -> 0.75
            PlaybackOutcome.MID_SKIP -> 0.50
            else -> 0.0
        }
        val (updatedArtistLanguageCounts, updatedArtistLanguages) = updateArtistLanguages(
            currentCounts = profile.artistLanguageCounts,
            currentDominant = profile.artistLanguages,
            artistKeys = artistKeys,
            language = trackLanguage,
            weight = langEvidenceWeight,
            config = config
        )

        val updatedEras = updateEraAffinity(
            profile.eraAffinity,
            track.releaseYear,
            delta = tagDelta * 0.75,
            config = config
        )

        val timeBucket = config.timeBucketAt(nowMs)
        val contextDelta = when (outcome) {
            PlaybackOutcome.COMPLETED -> config.contextArtistDelta
            PlaybackOutcome.PARTIAL_LISTEN -> config.contextArtistDelta * 0.5
            PlaybackOutcome.EARLY_SKIP -> -config.contextArtistDelta * 0.6
            else -> 0.0
        }
        val updatedContextArtists = updateBucketAffinity(
            profile.contextArtistAffinity, timeBucket, artistKeys, contextDelta, config
        )
        val contextTagDelta = when (outcome) {
            PlaybackOutcome.COMPLETED -> config.contextTagDelta
            PlaybackOutcome.PARTIAL_LISTEN -> config.contextTagDelta * 0.5
            PlaybackOutcome.EARLY_SKIP -> -config.contextTagDelta * 0.6
            else -> 0.0
        }
        val updatedContextTags = updateBucketAffinity(
            profile.contextTagAffinity, timeBucket, tagKeys, contextTagDelta, config
        )
        val contextLangDelta = when (outcome) {
            PlaybackOutcome.COMPLETED -> config.contextLanguageDelta
            PlaybackOutcome.PARTIAL_LISTEN -> config.contextLanguageDelta * 0.5
            PlaybackOutcome.EARLY_SKIP -> -config.contextLanguageDelta * 0.6
            else -> 0.0
        }
        val updatedContextLanguages = if (trackLanguage != null) {
            updateBucketAffinity(
                profile.contextLanguageAffinity,
                timeBucket,
                listOf(PiperLanguage.languageKey(trackLanguage)),
                contextLangDelta,
                config
            )
        } else {
            profile.contextLanguageAffinity
        }

        val updatedCoOccurrence = if (outcome == PlaybackOutcome.COMPLETED || outcome == PlaybackOutcome.PARTIAL_LISTEN) {
            updateArtistCoOccurrence(
                current = profile.artistCoOccurrence,
                recentHistory = profile.recentHistory,
                currentArtistKeys = artistKeys,
                currentLanguage = trackLanguage,
                artistLanguages = updatedArtistLanguages,
                nowMs = nowMs,
                config = config
            )
        } else {
            profile.artistCoOccurrence
        }

        val historyEntry = PlaybackHistoryEntry(
            trackId = track.id,
            artistKeys = artistKeys,
            albumKey = albumKey,
            completionRatio = ratio,
            endReason = event.endReason,
            isRepeat = isRepeat,
            timeBucket = timeBucket,
            timestampMs = nowMs
        )

        val updatedSignatures = trackSignature(track.title, artistKeys)?.let { sig ->
            profile.trackIdsBySignature + (sig to track.id)
        } ?: profile.trackIdsBySignature

        val updatedTinyMl = if (outcome != PlaybackOutcome.BRIEF_INTERRUPT && config.tinyMl.enabled) {
            val preFeatures = PiperRecommender.extractPreEventFeatures(
                profile = profile,
                track = track,
                nowMs = nowMs,
                sourceContext = event.sourceContext,
                config = config
            )
            val (label, weight, isPos, embStrength) = when (outcome) {
                PlaybackOutcome.COMPLETED -> Quad(
                    1.0,
                    if (isRepeat) 1.25 else 1.0,
                    true,
                    if (isRepeat) 1.15 else 1.0
                )
                PlaybackOutcome.PARTIAL_LISTEN -> Quad(0.65, 0.70, true, 0.55)
                PlaybackOutcome.MID_SKIP -> Quad(0.25, 0.75, false, 0.35)
                PlaybackOutcome.EARLY_SKIP -> Quad(
                    0.0,
                    if (event.sourceContext == InteractionContext.RADIO_AUTOPLAY) 1.30 else 1.10,
                    false,
                    1.0
                )
                PlaybackOutcome.BRIEF_INTERRUPT -> Quad(0.5, 0.0, true, 0.0)
            }
            val afterRanker = PiperTinyMl.trainOnline(
                state = profile.tinyMl,
                features = preFeatures,
                targetLabel = label,
                sampleWeight = weight,
                config = config
            )
            PiperTinyMl.trainEmbeddingsAndDurations(
                state = afterRanker,
                profile = profile,
                track = track,
                artistKeys = artistKeys,
                tagKeys = tagKeys,
                trackLanguage = trackLanguage,
                bucket = timeBucket,
                nowMs = nowMs,
                isPositive = isPos,
                strength = embStrength,
                config = config
            )
        } else {
            profile.tinyMl
        }

        val effectiveSource = when {
            event.suggestionSource != SuggestionSource.UNKNOWN -> event.suggestionSource
            event.sourceContext == InteractionContext.PIPER_QUEUE_SUGGESTION -> SuggestionSource.PIPER
            else -> SuggestionSource.UNKNOWN
        }
        var updatedTimeline = updateTimelineStats(
            timeline = profile.learningTimeline,
            targetType = SearchTargetType.TRACK,
            source = effectiveSource,
            playedDelta = 1,
            completedDelta = if (outcome == PlaybackOutcome.COMPLETED) 1 else 0,
            instantSkippedDelta = if (isInstantSkip) 1 else 0
        )
        if (playlistKey != null && effectiveSource != SuggestionSource.UNKNOWN) {
            updatedTimeline = updateTimelineStats(
                timeline = updatedTimeline,
                targetType = SearchTargetType.PLAYLIST,
                source = effectiveSource,
                playedDelta = 1,
                completedDelta = if (outcome == PlaybackOutcome.COMPLETED) 1 else 0,
                instantSkippedDelta = if (isInstantSkip) 1 else 0
            )
        }

        return profile.copy(
            tracks = profile.tracks + (track.id to updatedTrack),
            trackIdsBySignature = updatedSignatures,
            artists = updatedArtists,
            artistsById = artistsById,
            albums = updatedAlbums,
            albumsById = albumsById,
            playlists = updatedPlaylists,
            playlistsById = playlistsById,
            tags = updatedTags,
            languages = updatedLanguages,
            artistLanguages = updatedArtistLanguages,
            artistLanguageCounts = updatedArtistLanguageCounts,
            eraAffinity = updatedEras,
            contextArtistAffinity = updatedContextArtists,
            contextTagAffinity = updatedContextTags,
            contextLanguageAffinity = updatedContextLanguages,
            artistCoOccurrence = updatedCoOccurrence,
            recentHistory = (profile.recentHistory + historyEntry).takeLast(config.maxRecentHistory),
            learningTimeline = updatedTimeline,
            tinyMl = updatedTinyMl
        )
    }

    private data class Quad(val label: Double, val weight: Double, val isPositive: Boolean, val embStrength: Double)

    private fun handleSearchSelected(
        profile: PiperProfile,
        event: PiperEvent.SearchSelected,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val nowMs = event.timestampMs
        val targetArtists = buildList {
            event.track?.artists?.let(::addAll)
            event.artist?.let(::add)
        }
        val targetAlbum = event.album ?: event.track?.album

        val (artistKeys, artistsMap0, artistsById) = ensureArtists(profile, targetArtists, nowMs, nextSeq)
        val (albumKey, albumsMap0, albumsById) = ensureAlbum(profile, targetAlbum, nowMs, nextSeq)

        val queryLanguage = PiperLanguage.inferFromText(event.query)
        val resolvedLanguage = event.track?.let {
            PiperLanguage.inferTrackLanguage(
                track = it,
                artistKeys = artistKeys,
                artistLanguages = profile.artistLanguages,
                existingTrackLanguage = profile.tracks[it.id]?.language,
                artistLanguageCounts = profile.artistLanguageCounts
            )
        } ?: queryLanguage ?: event.album?.title?.let(PiperLanguage::inferFromText)
            ?: artistKeys.firstNotNullOfOrNull { profile.artistLanguages[it] }

        val updatedTracks = profile.tracks.toMutableMap()
        val updatedSignatures = profile.trackIdsBySignature.toMutableMap()
        if (event.track != null) {
            val existing = updatedTracks[event.track.id]
            val decayedLong = existing?.let {
                decayScore(
                    it.affinityScore, it.lastInteractedAtMs, nowMs, config.trackHalfLifeMs,
                    it.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
                )
            } ?: 0.0
            val decayedShort = existing?.let {
                decayScore(
                    it.shortTermScore, it.lastInteractedAtMs, nowMs, config.shortTermTrackHalfLifeMs,
                    it.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
                )
            } ?: 0.0
            val normTitle = PiperNormalization.normalizeTrackTitle(event.track.title)

            updatedTracks[event.track.id] = (existing ?: TrackAffinityState(
                trackId = event.track.id,
                title = event.track.title,
                normalizedTitle = normTitle,
                artistKeys = artistKeys,
                albumKey = albumKey,
                tags = event.track.allTags,
                releaseYear = event.track.releaseYear,
                language = resolvedLanguage,
                firstInteractedAtMs = nowMs
            )).copy(
                language = resolvedLanguage ?: existing?.language,
                affinityScore = applyLongDelta(decayedLong, config.searchSelectTrackDelta, config),
                shortTermScore = applyShortDelta(decayedShort, config.searchSelectTrackDelta, config),
                ignoredImpressionCount = 0,
                lastInteractedAtMs = nowMs,
                lastInteractionSeq = nextSeq
            )
            trackSignature(event.track.title, artistKeys)?.let { sig ->
                updatedSignatures[sig] = event.track.id
            }
        }

        val updatedArtists = artistsMap0.toMutableMap()
        for (artistKey in artistKeys) {
            val cur = updatedArtists.getValue(artistKey)
            val decayedLong = decayScore(
                cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
            val decayedShort = decayScore(
                cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
            updatedArtists[artistKey] = cur.copy(
                affinityScore = applyLongDelta(decayedLong, config.searchSelectArtistDelta, config),
                shortTermScore = applyShortDelta(decayedShort, config.searchSelectArtistDelta, config),
                searchSelectionCount = cur.searchSelectionCount + 1,
                lastInteractedAtMs = nowMs,
                lastInteractionSeq = nextSeq
            )
        }

        val updatedAlbums = albumsMap0.toMutableMap()
        if (albumKey != null) {
            val cur = updatedAlbums.getValue(albumKey)
            val decayedLong = decayScore(
                cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
            val decayedShort = decayScore(
                cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
            updatedAlbums[albumKey] = cur.copy(
                affinityScore = applyLongDelta(decayedLong, config.searchSelectAlbumDelta, config),
                shortTermScore = applyShortDelta(decayedShort, config.searchSelectAlbumDelta, config),
                searchSelectionCount = cur.searchSelectionCount + 1,
                lastInteractedAtMs = nowMs,
                lastInteractionSeq = nextSeq
            )
        }

        val (playlistKey, playlistsMap0, playlistsById) = ensurePlaylist(profile, event.playlist, nowMs, nextSeq)
        val updatedPlaylists = playlistsMap0.toMutableMap()
        if (playlistKey != null) {
            val cur = updatedPlaylists.getValue(playlistKey)
            val decayedLong = decayScore(
                cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
            val decayedShort = decayScore(
                cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
            updatedPlaylists[playlistKey] = cur.copy(
                affinityScore = applyLongDelta(decayedLong, config.searchSelectAlbumDelta, config),
                shortTermScore = applyShortDelta(decayedShort, config.searchSelectAlbumDelta, config),
                searchSelectionCount = cur.searchSelectionCount + 1,
                lastInteractedAtMs = nowMs,
                lastInteractionSeq = nextSeq
            )
        }

        val normalizedQuery = PiperNormalization.normalizeText(event.query)
        val searchRecord = if (normalizedQuery.isNotEmpty()) {
            SearchIntentRecord(
                query = event.query.trim(),
                normalizedQuery = normalizedQuery,
                targetType = event.targetType,
                selectedTrackId = event.track?.id,
                selectedAlbumKey = albumKey,
                selectedArtistKeys = artistKeys,
                selectedPlaylistKey = playlistKey,
                fromSuggestion = event.fromSuggestion,
                timestampMs = nowMs
            )
        } else null

        val updatedSearches = if (searchRecord != null) {
            val baseList = profile.recentSearches.toMutableList()
            val mergeIdx = baseList.indexOfLast { prev ->
                prev.normalizedQuery == normalizedQuery &&
                    prev.selectedTrackId == null &&
                    prev.selectedAlbumKey == null &&
                    prev.selectedArtistKeys.isEmpty() &&
                    prev.selectedPlaylistKey == null &&
                    (nowMs - prev.timestampMs) in 0L..config.searchMergeWindowMs
            }
            if (mergeIdx >= 0) {
                baseList.removeAt(mergeIdx)
            }
            (baseList + searchRecord).takeLast(config.maxRecentSearches)
        } else {
            profile.recentSearches
        }

        val updatedLanguages = applyLanguageDelta(
            current = profile.languages,
            language = resolvedLanguage,
            nowMs = nowMs,
            nextSeq = nextSeq,
            delta = config.searchLanguageDelta,
            searchSelectionDelta = 1,
            config = config
        )
        val (updatedArtistLanguageCounts, updatedArtistLanguages) = updateArtistLanguages(
            currentCounts = profile.artistLanguageCounts,
            currentDominant = profile.artistLanguages,
            artistKeys = artistKeys,
            language = resolvedLanguage,
            weight = 1.0,
            config = config
        )

        val updatedTimeline = profile.learningTimeline.copy(
            searchResultSelections = profile.learningTimeline.searchResultSelections + 1,
            searchSuggestionSelections = profile.learningTimeline.searchSuggestionSelections + if (event.fromSuggestion) 1 else 0
        )

        return profile.copy(
            tracks = updatedTracks,
            trackIdsBySignature = updatedSignatures,
            artists = updatedArtists,
            artistsById = artistsById,
            albums = updatedAlbums,
            albumsById = albumsById,
            playlists = updatedPlaylists,
            playlistsById = playlistsById,
            languages = updatedLanguages,
            artistLanguages = updatedArtistLanguages,
            artistLanguageCounts = updatedArtistLanguageCounts,
            recentSearches = updatedSearches,
            learningTimeline = updatedTimeline
        )
    }

    private fun handleSearchSubmitted(
        profile: PiperProfile,
        event: PiperEvent.SearchSubmitted,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val trimmed = event.query.trim()
        val normalizedQuery = PiperNormalization.normalizeText(trimmed)
        if (normalizedQuery.length < 2) return profile

        val nowMs = event.timestampMs
        val baseList = profile.recentSearches.toMutableList()
        val last = baseList.lastOrNull()
        if (last != null &&
            last.normalizedQuery == normalizedQuery &&
            last.selectedTrackId == null &&
            last.selectedAlbumKey == null &&
            last.selectedArtistKeys.isEmpty() &&
            last.selectedPlaylistKey == null &&
            (nowMs - last.timestampMs) in 0L..config.searchMergeWindowMs
        ) {
            baseList[baseList.lastIndex] = last.copy(
                query = trimmed,
                fromSuggestion = last.fromSuggestion || event.fromSuggestion,
                timestampMs = nowMs
            )
        } else {
            baseList.add(
                SearchIntentRecord(
                    query = trimmed,
                    normalizedQuery = normalizedQuery,
                    targetType = SearchTargetType.GENERAL,
                    fromSuggestion = event.fromSuggestion,
                    timestampMs = nowMs
                )
            )
        }

        val matchingArtistKey = "artist:$normalizedQuery".takeIf { it in profile.artists }
        val updatedArtists = if (matchingArtistKey != null) {
            applyEntityDelta(
                profile.artists,
                listOf(matchingArtistKey),
                nowMs,
                nextSeq,
                delta = config.searchSelectArtistDelta * 0.35,
                config = config
            )
        } else {
            profile.artists
        }

        val matchingAlbumKey = "album:$normalizedQuery".takeIf { it in profile.albums }
        val updatedAlbums = if (matchingAlbumKey != null) {
            applyEntityDelta(
                profile.albums,
                listOf(matchingAlbumKey),
                nowMs,
                nextSeq,
                delta = config.searchSelectAlbumDelta * 0.35,
                config = config
            )
        } else {
            profile.albums
        }

        val queryLanguage = PiperLanguage.inferFromText(trimmed)
        val updatedLanguages = applyLanguageDelta(
            current = profile.languages,
            language = queryLanguage,
            nowMs = nowMs,
            nextSeq = nextSeq,
            delta = config.searchLanguageDelta * 0.75,
            searchSelectionDelta = 1,
            config = config
        )

        val updatedTimeline = if (event.fromSuggestion) {
            profile.learningTimeline.copy(
                searchSuggestionSelections = profile.learningTimeline.searchSuggestionSelections + 1
            )
        } else {
            profile.learningTimeline
        }

        return profile.copy(
            artists = updatedArtists,
            albums = updatedAlbums,
            languages = updatedLanguages,
            recentSearches = baseList.takeLast(config.maxRecentSearches),
            learningTimeline = updatedTimeline
        )
    }

    private fun handleTrackLiked(
        profile: PiperProfile,
        event: PiperEvent.TrackLiked,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val nowMs = event.timestampMs
        val track = event.track
        val existing = profile.tracks[track.id]
        if (existing?.isLiked == true) return profile

        val (artistKeys, artistsMap0, artistsById) = ensureArtists(profile, track.artists, nowMs, nextSeq)
        val (albumKey, albumsMap0, albumsById) = ensureAlbum(profile, track.album, nowMs, nextSeq)
        val trackLanguage = PiperLanguage.inferTrackLanguage(
            track = track,
            artistKeys = artistKeys,
            artistLanguages = profile.artistLanguages,
            existingTrackLanguage = existing?.language,
            artistLanguageCounts = profile.artistLanguageCounts
        )

        val wasDisliked = existing?.isDisliked == true
        val undoDislike = if (wasDisliked) -config.dislikeTrackPenalty else 0.0
        val decayedLong = existing?.let {
            decayScore(
                it.affinityScore, it.lastInteractedAtMs, nowMs, config.trackHalfLifeMs,
                it.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
        } ?: 0.0
        val decayedShort = existing?.let {
            decayScore(
                it.shortTermScore, it.lastInteractedAtMs, nowMs, config.shortTermTrackHalfLifeMs,
                it.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
        } ?: 0.0

        val totalDelta = undoDislike + config.likeTrackBonus
        val normTitle = PiperNormalization.normalizeTrackTitle(track.title)
        val updatedTrack = (existing ?: TrackAffinityState(
            trackId = track.id,
            title = track.title,
            normalizedTitle = normTitle,
            artistKeys = artistKeys,
            albumKey = albumKey,
            tags = track.allTags,
            releaseYear = track.releaseYear,
            language = trackLanguage,
            firstInteractedAtMs = nowMs
        )).copy(
            artistKeys = artistKeys.ifEmpty { existing?.artistKeys.orEmpty() },
            albumKey = albumKey ?: existing?.albumKey,
            tags = (existing?.tags.orEmpty() + track.allTags),
            releaseYear = track.releaseYear ?: existing?.releaseYear,
            language = trackLanguage ?: existing?.language,
            affinityScore = applyLongDelta(decayedLong, totalDelta, config),
            shortTermScore = applyShortDelta(decayedShort, totalDelta, config),
            consecutiveSkipCount = 0,
            ignoredImpressionCount = 0,
            isLiked = true,
            isDisliked = false,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq,
            suggestLessUntilMs = null,
            suggestLessCount = 0
        )

        val undoArtistDislike = if (wasDisliked) -config.dislikeArtistDelta else 0.0
        val updatedArtists = applyEntityDelta(
            artistsMap0, artistKeys, nowMs, nextSeq,
            delta = config.likeArtistDelta + undoArtistDislike,
            likeDelta = 1,
            dislikeDelta = if (wasDisliked) -1 else 0,
            config = config
        )

        val undoAlbumDislike = if (wasDisliked) -config.dislikeAlbumDelta else 0.0
        val updatedAlbums = applyEntityDelta(
            albumsMap0, listOfNotNull(albumKey), nowMs, nextSeq,
            delta = config.likeAlbumDelta + undoAlbumDislike,
            likeDelta = 1,
            dislikeDelta = if (wasDisliked) -1 else 0,
            config = config
        )

        val undoTagDislike = if (wasDisliked) -config.dislikeTagDelta else 0.0
        val updatedTags = applyRawTagDelta(
            profile.tags, track.allTags, nowMs, nextSeq,
            delta = config.likeTagDelta + undoTagDislike,
            likeDelta = 1,
            dislikeDelta = if (wasDisliked) -1 else 0,
            config = config
        )

        val undoLangDislike = if (wasDisliked) -config.dislikeLanguageDelta else 0.0
        val updatedLanguages = applyLanguageDelta(
            current = profile.languages,
            language = trackLanguage,
            nowMs = nowMs,
            nextSeq = nextSeq,
            delta = config.likeLanguageDelta + undoLangDislike,
            likeDelta = 1,
            dislikeDelta = if (wasDisliked) -1 else 0,
            config = config
        )
        val (updatedArtistLanguageCounts, updatedArtistLanguages) = updateArtistLanguages(
            currentCounts = profile.artistLanguageCounts,
            currentDominant = profile.artistLanguages,
            artistKeys = artistKeys,
            language = trackLanguage,
            weight = 1.0,
            config = config
        )

        val updatedSignatures = trackSignature(track.title, artistKeys)?.let { sig ->
            profile.trackIdsBySignature + (sig to track.id)
        } ?: profile.trackIdsBySignature

        val updatedTinyMl = if (config.tinyMl.enabled) {
            val tagKeys = track.allTags.map { PiperNormalization.tagKey(it) }
            val preFeatures = PiperRecommender.extractPreEventFeatures(
                profile = profile,
                track = track,
                nowMs = nowMs,
                sourceContext = InteractionContext.UNKNOWN,
                config = config
            )
            val afterRanker = PiperTinyMl.trainOnline(
                state = profile.tinyMl,
                features = preFeatures,
                targetLabel = 1.0,
                sampleWeight = 1.4,
                config = config
            )
            PiperTinyMl.trainEmbeddingsAndDurations(
                state = afterRanker,
                profile = profile,
                track = track,
                artistKeys = artistKeys,
                tagKeys = tagKeys,
                trackLanguage = trackLanguage,
                bucket = config.timeBucketAt(nowMs),
                nowMs = nowMs,
                isPositive = true,
                strength = 1.2,
                config = config
            )
        } else {
            profile.tinyMl
        }

        return profile.copy(
            tracks = profile.tracks + (track.id to updatedTrack),
            trackIdsBySignature = updatedSignatures,
            artists = updatedArtists,
            artistsById = artistsById,
            albums = updatedAlbums,
            albumsById = albumsById,
            tags = updatedTags,
            languages = updatedLanguages,
            artistLanguages = updatedArtistLanguages,
            artistLanguageCounts = updatedArtistLanguageCounts,
            eraAffinity = updateEraAffinity(profile.eraAffinity, track.releaseYear, config.likeTagDelta, config),
            tinyMl = updatedTinyMl
        )
    }

    private fun handleTrackUnliked(
        profile: PiperProfile,
        event: PiperEvent.TrackUnliked,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val nowMs = event.timestampMs
        val track = event.track
        val existing = profile.tracks[track.id] ?: return profile
        if (!existing.isLiked) return profile

        val decayedLong = decayScore(
            existing.affinityScore, existing.lastInteractedAtMs, nowMs, config.trackHalfLifeMs,
            existing.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
        )
        val decayedShort = decayScore(
            existing.shortTermScore, existing.lastInteractedAtMs, nowMs, config.shortTermTrackHalfLifeMs,
            existing.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
        )
        val updatedTrack = existing.copy(
            affinityScore = applyLongDelta(decayedLong, -config.likeTrackBonus, config),
            shortTermScore = applyShortDelta(decayedShort, -config.likeTrackBonus, config),
            isLiked = false,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq
        )

        val updatedArtists = applyEntityDelta(
            profile.artists, existing.artistKeys, nowMs, nextSeq,
            delta = -config.likeArtistDelta,
            likeDelta = -1,
            config = config
        )
        val updatedAlbums = applyEntityDelta(
            profile.albums, listOfNotNull(existing.albumKey), nowMs, nextSeq,
            delta = -config.likeAlbumDelta,
            likeDelta = -1,
            config = config
        )
        val updatedTags = applyRawTagDelta(
            profile.tags, existing.tags, nowMs, nextSeq,
            delta = -config.likeTagDelta,
            likeDelta = -1,
            config = config
        )
        val trackLanguage = existing.language ?: PiperLanguage.inferTrackLanguage(
            track = track,
            artistKeys = existing.artistKeys,
            artistLanguages = profile.artistLanguages
        )
        val updatedLanguages = applyLanguageDelta(
            current = profile.languages,
            language = trackLanguage,
            nowMs = nowMs,
            nextSeq = nextSeq,
            delta = -config.likeLanguageDelta,
            likeDelta = -1,
            config = config
        )

        return profile.copy(
            tracks = profile.tracks + (track.id to updatedTrack),
            artists = updatedArtists,
            albums = updatedAlbums,
            tags = updatedTags,
            languages = updatedLanguages
        )
    }

    private fun handleTrackDisliked(
        profile: PiperProfile,
        event: PiperEvent.TrackDisliked,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val nowMs = event.timestampMs
        val track = event.track
        val existing = profile.tracks[track.id]
        if (existing?.isDisliked == true) return profile

        val (artistKeys, artistsMap0, artistsById) = ensureArtists(profile, track.artists, nowMs, nextSeq)
        val (albumKey, albumsMap0, albumsById) = ensureAlbum(profile, track.album, nowMs, nextSeq)
        val trackLanguage = PiperLanguage.inferTrackLanguage(
            track = track,
            artistKeys = artistKeys,
            artistLanguages = profile.artistLanguages,
            existingTrackLanguage = existing?.language,
            artistLanguageCounts = profile.artistLanguageCounts
        )

        val wasLiked = existing?.isLiked == true
        val undoLike = if (wasLiked) -config.likeTrackBonus else 0.0
        val decayedLong = existing?.let {
            decayScore(
                it.affinityScore, it.lastInteractedAtMs, nowMs, config.trackHalfLifeMs,
                it.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
        } ?: 0.0
        val decayedShort = existing?.let {
            decayScore(
                it.shortTermScore, it.lastInteractedAtMs, nowMs, config.shortTermTrackHalfLifeMs,
                it.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
        } ?: 0.0

        val totalDelta = undoLike + config.dislikeTrackPenalty
        val normTitle = PiperNormalization.normalizeTrackTitle(track.title)
        val updatedTrack = (existing ?: TrackAffinityState(
            trackId = track.id,
            title = track.title,
            normalizedTitle = normTitle,
            artistKeys = artistKeys,
            albumKey = albumKey,
            tags = track.allTags,
            releaseYear = track.releaseYear,
            language = trackLanguage,
            firstInteractedAtMs = nowMs
        )).copy(
            artistKeys = artistKeys.ifEmpty { existing?.artistKeys.orEmpty() },
            albumKey = albumKey ?: existing?.albumKey,
            tags = (existing?.tags.orEmpty() + track.allTags),
            releaseYear = track.releaseYear ?: existing?.releaseYear,
            language = trackLanguage ?: existing?.language,
            affinityScore = applyLongDelta(decayedLong, totalDelta, config),
            shortTermScore = applyShortDelta(decayedShort, totalDelta, config),
            consecutiveCompletionCount = 0,
            isLiked = false,
            isDisliked = true,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq
        )

        val undoArtistLike = if (wasLiked) -config.likeArtistDelta else 0.0
        val updatedArtists = applyEntityDelta(
            artistsMap0, artistKeys, nowMs, nextSeq,
            delta = config.dislikeArtistDelta + undoArtistLike,
            likeDelta = if (wasLiked) -1 else 0,
            dislikeDelta = 1,
            config = config
        )

        val undoAlbumLike = if (wasLiked) -config.likeAlbumDelta else 0.0
        val updatedAlbums = applyEntityDelta(
            albumsMap0, listOfNotNull(albumKey), nowMs, nextSeq,
            delta = config.dislikeAlbumDelta + undoAlbumLike,
            likeDelta = if (wasLiked) -1 else 0,
            dislikeDelta = 1,
            config = config
        )

        val undoTagLike = if (wasLiked) -config.likeTagDelta else 0.0
        val updatedTags = applyRawTagDelta(
            profile.tags, track.allTags, nowMs, nextSeq,
            delta = config.dislikeTagDelta + undoTagLike,
            likeDelta = if (wasLiked) -1 else 0,
            dislikeDelta = 1,
            config = config
        )

        val undoLangLike = if (wasLiked) -config.likeLanguageDelta else 0.0
        val updatedLanguages = applyLanguageDelta(
            current = profile.languages,
            language = trackLanguage,
            nowMs = nowMs,
            nextSeq = nextSeq,
            delta = config.dislikeLanguageDelta + undoLangLike,
            likeDelta = if (wasLiked) -1 else 0,
            dislikeDelta = 1,
            config = config
        )
        val updatedSignatures = trackSignature(track.title, artistKeys)?.let { sig ->
            profile.trackIdsBySignature + (sig to track.id)
        } ?: profile.trackIdsBySignature

        val updatedTinyMl = if (config.tinyMl.enabled) {
            val tagKeys = track.allTags.map { PiperNormalization.tagKey(it) }
            val preFeatures = PiperRecommender.extractPreEventFeatures(
                profile = profile,
                track = track,
                nowMs = nowMs,
                sourceContext = InteractionContext.UNKNOWN,
                config = config
            )
            val afterRanker = PiperTinyMl.trainOnline(
                state = profile.tinyMl,
                features = preFeatures,
                targetLabel = 0.0,
                sampleWeight = 1.5,
                config = config
            )
            PiperTinyMl.trainEmbeddingsAndDurations(
                state = afterRanker,
                profile = profile,
                track = track,
                artistKeys = artistKeys,
                tagKeys = tagKeys,
                trackLanguage = trackLanguage,
                bucket = config.timeBucketAt(nowMs),
                nowMs = nowMs,
                isPositive = false,
                strength = 1.3,
                config = config
            )
        } else {
            profile.tinyMl
        }

        return profile.copy(
            tracks = profile.tracks + (track.id to updatedTrack),
            trackIdsBySignature = updatedSignatures,
            artists = updatedArtists,
            artistsById = artistsById,
            albums = updatedAlbums,
            albumsById = albumsById,
            tags = updatedTags,
            languages = updatedLanguages,
            tinyMl = updatedTinyMl
        )
    }

    private fun handleTrackUndisliked(
        profile: PiperProfile,
        event: PiperEvent.TrackUndisliked,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val nowMs = event.timestampMs
        val existing = profile.tracks[event.track.id] ?: return profile
        if (!existing.isDisliked) return profile

        val decayedLong = decayScore(
            existing.affinityScore, existing.lastInteractedAtMs, nowMs, config.trackHalfLifeMs,
            existing.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
        )
        val decayedShort = decayScore(
            existing.shortTermScore, existing.lastInteractedAtMs, nowMs, config.shortTermTrackHalfLifeMs,
            existing.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
        )
        val updatedTrack = existing.copy(
            affinityScore = applyLongDelta(decayedLong, -config.dislikeTrackPenalty, config),
            shortTermScore = applyShortDelta(decayedShort, -config.dislikeTrackPenalty, config),
            isDisliked = false,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq
        )

        val updatedArtists = applyEntityDelta(
            profile.artists, existing.artistKeys, nowMs, nextSeq,
            delta = -config.dislikeArtistDelta,
            dislikeDelta = -1,
            config = config
        )
        val updatedAlbums = applyEntityDelta(
            profile.albums, listOfNotNull(existing.albumKey), nowMs, nextSeq,
            delta = -config.dislikeAlbumDelta,
            dislikeDelta = -1,
            config = config
        )
        val updatedTags = applyRawTagDelta(
            profile.tags, existing.tags, nowMs, nextSeq,
            delta = -config.dislikeTagDelta,
            dislikeDelta = -1,
            config = config
        )
        val trackLanguage = existing.language ?: PiperLanguage.inferTrackLanguage(
            track = event.track,
            artistKeys = existing.artistKeys,
            artistLanguages = profile.artistLanguages
        )
        val updatedLanguages = applyLanguageDelta(
            current = profile.languages,
            language = trackLanguage,
            nowMs = nowMs,
            nextSeq = nextSeq,
            delta = -config.dislikeLanguageDelta,
            dislikeDelta = -1,
            config = config
        )

        return profile.copy(
            tracks = profile.tracks + (event.track.id to updatedTrack),
            artists = updatedArtists,
            albums = updatedAlbums,
            tags = updatedTags,
            languages = updatedLanguages
        )
    }

    private fun handleAddedToPlaylist(
        profile: PiperProfile,
        event: PiperEvent.TrackAddedToPlaylist,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val nowMs = event.timestampMs
        val track = event.track
        val existing = profile.tracks[track.id]
        val (artistKeys, artistsMap0, artistsById) = ensureArtists(profile, track.artists, nowMs, nextSeq)
        val (albumKey, albumsMap0, albumsById) = ensureAlbum(profile, track.album, nowMs, nextSeq)
        val trackLanguage = PiperLanguage.inferTrackLanguage(
            track = track,
            artistKeys = artistKeys,
            artistLanguages = profile.artistLanguages,
            existingTrackLanguage = existing?.language,
            artistLanguageCounts = profile.artistLanguageCounts
        )

        val decayedLong = existing?.let {
            decayScore(
                it.affinityScore, it.lastInteractedAtMs, nowMs, config.trackHalfLifeMs,
                it.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
        } ?: 0.0
        val decayedShort = existing?.let {
            decayScore(
                it.shortTermScore, it.lastInteractedAtMs, nowMs, config.shortTermTrackHalfLifeMs,
                it.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
        } ?: 0.0

        val normTitle = PiperNormalization.normalizeTrackTitle(track.title)
        val updatedTrack = (existing ?: TrackAffinityState(
            trackId = track.id,
            title = track.title,
            normalizedTitle = normTitle,
            artistKeys = artistKeys,
            albumKey = albumKey,
            tags = track.allTags,
            releaseYear = track.releaseYear,
            language = trackLanguage,
            firstInteractedAtMs = nowMs
        )).copy(
            language = trackLanguage ?: existing?.language,
            affinityScore = applyLongDelta(decayedLong, config.playlistAddTrackDelta, config),
            shortTermScore = applyShortDelta(decayedShort, config.playlistAddTrackDelta, config),
            addedToPlaylistCount = (existing?.addedToPlaylistCount ?: 0) + 1,
            ignoredImpressionCount = 0,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq
        )

        val updatedArtists = applyEntityDelta(
            artistsMap0, artistKeys, nowMs, nextSeq,
            delta = config.playlistAddArtistDelta,
            config = config
        )
        val updatedAlbums = applyEntityDelta(
            albumsMap0, listOfNotNull(albumKey), nowMs, nextSeq,
            delta = config.playlistAddAlbumDelta,
            config = config
        )
        val updatedLanguages = applyLanguageDelta(
            current = profile.languages,
            language = trackLanguage,
            nowMs = nowMs,
            nextSeq = nextSeq,
            delta = config.playlistAddLanguageDelta,
            config = config
        )
        val (updatedArtistLanguageCounts, updatedArtistLanguages) = updateArtistLanguages(
            currentCounts = profile.artistLanguageCounts,
            currentDominant = profile.artistLanguages,
            artistKeys = artistKeys,
            language = trackLanguage,
            weight = 0.75,
            config = config
        )

        val updatedTinyMl = if (config.tinyMl.enabled) {
            val tagKeys = track.allTags.map { PiperNormalization.tagKey(it) }
            val preFeatures = PiperRecommender.extractPreEventFeatures(
                profile = profile,
                track = track,
                nowMs = nowMs,
                sourceContext = InteractionContext.PLAYLIST,
                config = config
            )
            val afterRanker = PiperTinyMl.trainOnline(
                state = profile.tinyMl,
                features = preFeatures,
                targetLabel = 1.0,
                sampleWeight = 1.15,
                config = config
            )
            PiperTinyMl.trainEmbeddingsAndDurations(
                state = afterRanker,
                profile = profile,
                track = track,
                artistKeys = artistKeys,
                tagKeys = tagKeys,
                trackLanguage = trackLanguage,
                bucket = config.timeBucketAt(nowMs),
                nowMs = nowMs,
                isPositive = true,
                strength = 0.9,
                config = config
            )
        } else {
            profile.tinyMl
        }

        return profile.copy(
            tracks = profile.tracks + (track.id to updatedTrack),
            artists = updatedArtists,
            artistsById = artistsById,
            albums = updatedAlbums,
            albumsById = albumsById,
            languages = updatedLanguages,
            artistLanguages = updatedArtistLanguages,
            artistLanguageCounts = updatedArtistLanguageCounts,
            tinyMl = updatedTinyMl
        )
    }

    private fun handleTrackDismissed(
        profile: PiperProfile,
        event: PiperEvent.TrackDismissed,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val nowMs = event.timestampMs
        val track = event.track
        val existing = profile.tracks[track.id] ?: resolveTrackState(profile, track)
        val (artistKeys, artistsMap0, artistsById) = ensureArtists(profile, track.artists, nowMs, nextSeq)
        val (albumKey, albumsMap0, albumsById) = ensureAlbum(profile, track.album, nowMs, nextSeq)
        val mult = if (event.fromRadio) config.radioAutoplaySkipMultiplier else 1.0

        val decayedLong = existing?.let {
            decayScore(
                it.affinityScore, it.lastInteractedAtMs, nowMs, config.trackHalfLifeMs,
                it.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
        } ?: 0.0
        val decayedShort = existing?.let {
            decayScore(
                it.shortTermScore, it.lastInteractedAtMs, nowMs, config.shortTermTrackHalfLifeMs,
                it.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
        } ?: 0.0

        val trackLanguage = PiperLanguage.inferTrackLanguage(
            track = track,
            artistKeys = artistKeys,
            artistLanguages = profile.artistLanguages,
            existingTrackLanguage = existing?.language,
            artistLanguageCounts = profile.artistLanguageCounts
        )
        val (suggestUntil, suggestCount) = computeSuggestLessUntil(existing?.suggestLessCount ?: 0, nowMs, config)
        val normTitle = PiperNormalization.normalizeTrackTitle(track.title)
        val updatedTrack = (existing ?: TrackAffinityState(
            trackId = track.id,
            title = track.title,
            normalizedTitle = normTitle,
            artistKeys = artistKeys,
            albumKey = albumKey,
            tags = track.allTags,
            releaseYear = track.releaseYear,
            language = trackLanguage,
            firstInteractedAtMs = nowMs
        )).copy(
            affinityScore = applyLongDelta(decayedLong, config.dismissTrackDelta * mult, config),
            shortTermScore = applyShortDelta(decayedShort, config.dismissTrackDelta * mult, config),
            consecutiveSkipCount = (existing?.consecutiveSkipCount ?: 0) + 1,
            consecutiveCompletionCount = 0,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq,
            lastSkippedAtMs = nowMs,
            suggestLessUntilMs = suggestUntil,
            suggestLessCount = suggestCount
        )

        val updatedArtists = applyEntityDelta(
            artistsMap0, artistKeys, nowMs, nextSeq,
            delta = config.dismissArtistDelta * mult,
            config = config
        )
        val updatedAlbums = applyEntityDelta(
            albumsMap0, listOfNotNull(albumKey), nowMs, nextSeq,
            delta = config.dismissAlbumDelta * mult,
            config = config
        )
        val updatedTags = applyRawTagDelta(
            profile.tags, track.allTags, nowMs, nextSeq,
            delta = config.earlySkipTagDelta * mult,
            config = config
        )
        val updatedSignatures = trackSignature(track.title, artistKeys)?.let { sig ->
            profile.trackIdsBySignature + (sig to track.id)
        } ?: profile.trackIdsBySignature

        val updatedTinyMl = if (config.tinyMl.enabled) {
            val tagKeys = track.allTags.map { PiperNormalization.tagKey(it) }
            val sourceCtx = if (event.fromRadio) InteractionContext.RADIO_AUTOPLAY else InteractionContext.UNKNOWN
            val preFeatures = PiperRecommender.extractPreEventFeatures(
                profile = profile,
                track = track,
                nowMs = nowMs,
                sourceContext = sourceCtx,
                config = config
            )
            val afterRanker = PiperTinyMl.trainOnline(
                state = profile.tinyMl,
                features = preFeatures,
                targetLabel = 0.0,
                sampleWeight = if (event.fromRadio) 1.25 else 1.0,
                config = config
            )
            PiperTinyMl.trainEmbeddingsAndDurations(
                state = afterRanker,
                profile = profile,
                track = track,
                artistKeys = artistKeys,
                tagKeys = tagKeys,
                trackLanguage = trackLanguage,
                bucket = config.timeBucketAt(nowMs),
                nowMs = nowMs,
                isPositive = false,
                strength = 0.9,
                config = config
            )
        } else {
            profile.tinyMl
        }

        val updatedTimeline = updateTimelineStats(
            timeline = profile.learningTimeline,
            targetType = SearchTargetType.TRACK,
            source = event.suggestionSource,
            dismissedDelta = 1
        )

        return profile.copy(
            tracks = profile.tracks + (track.id to updatedTrack),
            trackIdsBySignature = updatedSignatures,
            artists = updatedArtists,
            artistsById = artistsById,
            albums = updatedAlbums,
            albumsById = albumsById,
            tags = updatedTags,
            learningTimeline = updatedTimeline,
            tinyMl = updatedTinyMl
        )
    }

    private fun handleTrackEnqueued(
        profile: PiperProfile,
        event: PiperEvent.TrackEnqueued,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val nowMs = event.timestampMs
        val track = event.track
        val existing = profile.tracks[track.id] ?: resolveTrackState(profile, track)
        val (artistKeys, artistsMap0, artistsById) = ensureArtists(profile, track.artists, nowMs, nextSeq)
        val (albumKey, albumsMap0, albumsById) = ensureAlbum(profile, track.album, nowMs, nextSeq)
        val trackLanguage = PiperLanguage.inferTrackLanguage(
            track = track,
            artistKeys = artistKeys,
            artistLanguages = profile.artistLanguages,
            existingTrackLanguage = existing?.language,
            artistLanguageCounts = profile.artistLanguageCounts
        )
        val decayedLong = existing?.let {
            decayScore(
                it.affinityScore, it.lastInteractedAtMs, nowMs, config.trackHalfLifeMs,
                it.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
        } ?: 0.0
        val decayedShort = existing?.let {
            decayScore(
                it.shortTermScore, it.lastInteractedAtMs, nowMs, config.shortTermTrackHalfLifeMs,
                it.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
        } ?: 0.0
        val bonus = if (event.playNext) config.enqueueTrackBonus * 1.15 else config.enqueueTrackBonus
        val normTitle = PiperNormalization.normalizeTrackTitle(track.title)
        val updatedTrack = (existing ?: TrackAffinityState(
            trackId = track.id,
            title = track.title,
            normalizedTitle = normTitle,
            artistKeys = artistKeys,
            albumKey = albumKey,
            tags = track.allTags,
            releaseYear = track.releaseYear,
            language = trackLanguage,
            firstInteractedAtMs = nowMs
        )).copy(
            language = trackLanguage ?: existing?.language,
            affinityScore = applyLongDelta(decayedLong, bonus, config),
            shortTermScore = applyShortDelta(decayedShort, bonus, config),
            ignoredImpressionCount = 0,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq,
            suggestLessUntilMs = null,
            suggestLessCount = 0
        )
        val updatedArtists = applyEntityDelta(
            artistsMap0, artistKeys, nowMs, nextSeq,
            delta = config.enqueueEntityDelta,
            config = config
        )
        val updatedAlbums = applyEntityDelta(
            albumsMap0, listOfNotNull(albumKey), nowMs, nextSeq,
            delta = config.enqueueEntityDelta,
            config = config
        )
        val updatedSignatures = trackSignature(track.title, artistKeys)?.let { sig ->
            profile.trackIdsBySignature + (sig to track.id)
        } ?: profile.trackIdsBySignature

        return profile.copy(
            tracks = profile.tracks + (track.id to updatedTrack),
            trackIdsBySignature = updatedSignatures,
            artists = updatedArtists,
            artistsById = artistsById,
            albums = updatedAlbums,
            albumsById = albumsById
        )
    }

    private fun handleSuggestionOpened(
        profile: PiperProfile,
        event: PiperEvent.SuggestionOpened,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val nowMs = event.timestampMs
        var current = profile
        if (event.track != null) {
            val track = event.track
            val existing = current.tracks[track.id] ?: resolveTrackState(current, track)
            val (artistKeys, artistsMap0, artistsById) = ensureArtists(current, track.artists, nowMs, nextSeq)
            val (albumKey, albumsMap0, albumsById) = ensureAlbum(current, track.album, nowMs, nextSeq)
            val decayedLong = existing?.let {
                decayScore(
                    it.affinityScore, it.lastInteractedAtMs, nowMs, config.trackHalfLifeMs,
                    it.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
                )
            } ?: 0.0
            val decayedShort = existing?.let {
                decayScore(
                    it.shortTermScore, it.lastInteractedAtMs, nowMs, config.shortTermTrackHalfLifeMs,
                    it.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
                )
            } ?: 0.0
            val updatedTrack = (existing ?: TrackAffinityState(
                trackId = track.id,
                title = track.title,
                normalizedTitle = PiperNormalization.normalizeTrackTitle(track.title),
                artistKeys = artistKeys,
                albumKey = albumKey,
                tags = track.allTags,
                releaseYear = track.releaseYear,
                firstInteractedAtMs = nowMs
            )).copy(
                affinityScore = applyLongDelta(decayedLong, config.suggestionClickTrackDelta, config),
                shortTermScore = applyShortDelta(decayedShort, config.suggestionClickTrackDelta, config),
                ignoredImpressionCount = 0,
                lastInteractedAtMs = nowMs,
                lastInteractionSeq = nextSeq
            )
            current = current.copy(
                tracks = current.tracks + (track.id to updatedTrack),
                artists = artistsMap0,
                artistsById = artistsById,
                albums = albumsMap0,
                albumsById = albumsById
            )
        }
        if (event.album != null) {
            val (key, albumsMap0, albumsById) = ensureAlbum(current, event.album, nowMs, nextSeq)
            if (key != null) {
                val cur = albumsMap0.getValue(key)
                val updated = cur.copy(
                    affinityScore = applyLongDelta(
                        decayScore(cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs, cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife),
                        config.suggestionClickEntityDelta,
                        config
                    ),
                    shortTermScore = applyShortDelta(
                        decayScore(cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs, cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife),
                        config.suggestionClickEntityDelta,
                        config
                    ),
                    ignoredImpressionCount = 0,
                    lastInteractedAtMs = nowMs,
                    lastInteractionSeq = nextSeq
                )
                current = current.copy(albums = albumsMap0 + (key to updated), albumsById = albumsById)
            }
        }
        if (event.artist != null) {
            val (keys, artistsMap0, artistsById) = ensureArtists(current, listOf(event.artist), nowMs, nextSeq)
            val key = keys.firstOrNull()
            if (key != null) {
                val cur = artistsMap0.getValue(key)
                val updated = cur.copy(
                    affinityScore = applyLongDelta(
                        decayScore(cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs, cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife),
                        config.suggestionClickEntityDelta,
                        config
                    ),
                    shortTermScore = applyShortDelta(
                        decayScore(cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs, cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife),
                        config.suggestionClickEntityDelta,
                        config
                    ),
                    ignoredImpressionCount = 0,
                    lastInteractedAtMs = nowMs,
                    lastInteractionSeq = nextSeq
                )
                current = current.copy(artists = artistsMap0 + (key to updated), artistsById = artistsById)
            }
        }
        if (event.playlist != null) {
            val (key, playlistsMap0, playlistsById) = ensurePlaylist(current, event.playlist, nowMs, nextSeq)
            if (key != null) {
                val cur = playlistsMap0.getValue(key)
                val updated = cur.copy(
                    affinityScore = applyLongDelta(
                        decayScore(cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs, cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife),
                        config.suggestionClickEntityDelta,
                        config
                    ),
                    shortTermScore = applyShortDelta(
                        decayScore(cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs, cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife),
                        config.suggestionClickEntityDelta,
                        config
                    ),
                    ignoredImpressionCount = 0,
                    lastInteractedAtMs = nowMs,
                    lastInteractionSeq = nextSeq
                )
                current = current.copy(playlists = playlistsMap0 + (key to updated), playlistsById = playlistsById)
            }
        }
        return current.copy(
            learningTimeline = updateTimelineStats(
                timeline = current.learningTimeline,
                targetType = event.targetType,
                source = event.source,
                openedDelta = 1
            )
        )
    }

    private fun handleEntityDismissed(
        profile: PiperProfile,
        event: PiperEvent.EntityDismissed,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val nowMs = event.timestampMs
        var current = profile
        when (event.targetType) {
            SearchTargetType.ALBUM -> event.album?.let { album ->
                val (key, albumsMap0, albumsById) = ensureAlbum(current, album, nowMs, nextSeq)
                if (key != null) {
                    val cur = albumsMap0.getValue(key)
                    val (slUntil, slCount) = computeSuggestLessUntil(cur.suggestLessCount, nowMs, config)
                    val updated = cur.copy(
                        affinityScore = applyLongDelta(
                            decayScore(cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs, cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife),
                            config.dismissAlbumDelta * 1.5,
                            config
                        ),
                        shortTermScore = applyShortDelta(
                            decayScore(cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs, cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife),
                            config.dismissAlbumDelta * 1.5,
                            config
                        ),
                        consecutiveSkipCount = cur.consecutiveSkipCount + 1,
                        consecutiveCompletionCount = 0,
                        lastInteractedAtMs = nowMs,
                        lastInteractionSeq = nextSeq,
                        suggestLessUntilMs = slUntil,
                        suggestLessCount = slCount
                    )
                    current = current.copy(albums = albumsMap0 + (key to updated), albumsById = albumsById)
                }
            }
            SearchTargetType.ARTIST -> event.artist?.let { artist ->
                val (keys, artistsMap0, artistsById) = ensureArtists(current, listOf(artist), nowMs, nextSeq)
                val key = keys.firstOrNull()
                if (key != null) {
                    val cur = artistsMap0.getValue(key)
                    val (slUntil, slCount) = computeSuggestLessUntil(cur.suggestLessCount, nowMs, config)
                    val updated = cur.copy(
                        affinityScore = applyLongDelta(
                            decayScore(cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs, cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife),
                            config.dismissArtistDelta * 1.5,
                            config
                        ),
                        shortTermScore = applyShortDelta(
                            decayScore(cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs, cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife),
                            config.dismissArtistDelta * 1.5,
                            config
                        ),
                        consecutiveSkipCount = cur.consecutiveSkipCount + 1,
                        consecutiveCompletionCount = 0,
                        lastInteractedAtMs = nowMs,
                        lastInteractionSeq = nextSeq,
                        suggestLessUntilMs = slUntil,
                        suggestLessCount = slCount
                    )
                    current = current.copy(artists = artistsMap0 + (key to updated), artistsById = artistsById)
                }
            }
            SearchTargetType.PLAYLIST -> event.playlist?.let { playlist ->
                val (key, playlistsMap0, playlistsById) = ensurePlaylist(current, playlist, nowMs, nextSeq)
                if (key != null) {
                    val cur = playlistsMap0.getValue(key)
                    val (slUntil, slCount) = computeSuggestLessUntil(cur.suggestLessCount, nowMs, config)
                    val updated = cur.copy(
                        affinityScore = applyLongDelta(
                            decayScore(cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs, cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife),
                            config.playlistEarlySkipDelta * 1.5,
                            config
                        ),
                        shortTermScore = applyShortDelta(
                            decayScore(cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs, cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife),
                            config.playlistEarlySkipDelta * 1.5,
                            config
                        ),
                        consecutiveSkipCount = cur.consecutiveSkipCount + 1,
                        consecutiveCompletionCount = 0,
                        lastInteractedAtMs = nowMs,
                        lastInteractionSeq = nextSeq,
                        suggestLessUntilMs = slUntil,
                        suggestLessCount = slCount
                    )
                    current = current.copy(playlists = playlistsMap0 + (key to updated), playlistsById = playlistsById)
                }
            }
            else -> Unit
        }
        return current.copy(
            learningTimeline = updateTimelineStats(
                timeline = current.learningTimeline,
                targetType = event.targetType,
                source = event.source,
                dismissedDelta = 1
            )
        )
    }

    private fun handleArtistBookmark(
        profile: PiperProfile,
        artist: PiperArtist,
        bookmarked: Boolean,
        nowMs: Long,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val (keys, artistsMap0, artistsById) = ensureArtists(profile, listOf(artist), nowMs, nextSeq)
        val key = keys.firstOrNull() ?: return profile
        val cur = artistsMap0.getValue(key)
        val decayedLong = decayScore(
            cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
        )
        val decayedShort = decayScore(
            cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
        )
        val delta = if (bookmarked) config.artistBookmarkBonus else -config.artistBookmarkBonus
        val likeDelta = if (bookmarked) 1 else -1
        val updated = cur.copy(
            affinityScore = applyLongDelta(decayedLong, delta, config),
            shortTermScore = applyShortDelta(decayedShort, delta, config),
            likeCount = (cur.likeCount + likeDelta).coerceAtLeast(0),
            isBlocked = if (bookmarked) false else cur.isBlocked,
            ignoredImpressionCount = 0,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq,
            suggestLessUntilMs = if (bookmarked) null else cur.suggestLessUntilMs,
            suggestLessCount = if (bookmarked) 0 else cur.suggestLessCount
        )
        return profile.copy(
            artists = artistsMap0 + (key to updated),
            artistsById = artistsById
        )
    }

    private fun handleAlbumLike(
        profile: PiperProfile,
        album: PiperAlbum,
        liked: Boolean,
        nowMs: Long,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val (key, albumsMap0, albumsById) = ensureAlbum(profile, album, nowMs, nextSeq)
        if (key == null) return profile
        val cur = albumsMap0.getValue(key)
        val decayedLong = decayScore(
            cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
        )
        val decayedShort = decayScore(
            cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
        )
        val delta = if (liked) config.albumLoveBonus else -config.albumLoveBonus
        val likeDelta = if (liked) 1 else -1
        val updated = cur.copy(
            affinityScore = applyLongDelta(decayedLong, delta, config),
            shortTermScore = applyShortDelta(decayedShort, delta, config),
            likeCount = (cur.likeCount + likeDelta).coerceAtLeast(0),
            isBlocked = if (liked) false else cur.isBlocked,
            ignoredImpressionCount = 0,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq,
            suggestLessUntilMs = if (liked) null else cur.suggestLessUntilMs,
            suggestLessCount = if (liked) 0 else cur.suggestLessCount
        )
        return profile.copy(
            albums = albumsMap0 + (key to updated),
            albumsById = albumsById
        )
    }

    private fun handlePlaylistBookmark(
        profile: PiperProfile,
        playlist: PiperPlaylist,
        bookmarked: Boolean,
        nowMs: Long,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val (key, playlistsMap0, playlistsById) = ensurePlaylist(profile, playlist, nowMs, nextSeq)
        if (key == null) return profile
        val cur = playlistsMap0.getValue(key)
        if (cur.isFollowed == bookmarked) return profile
        val decayedLong = decayScore(
            cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
        )
        val decayedShort = decayScore(
            cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
        )
        val delta = if (bookmarked) config.playlistBookmarkBonus else -config.playlistBookmarkBonus
        val likeDelta = if (bookmarked) 1 else -1
        val updated = cur.copy(
            affinityScore = applyLongDelta(decayedLong, delta, config),
            shortTermScore = applyShortDelta(decayedShort, delta, config),
            likeCount = (cur.likeCount + likeDelta).coerceAtLeast(0),
            isFollowed = bookmarked,
            isBlocked = !bookmarked && cur.isBlocked,
            ignoredImpressionCount = 0,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq,
            suggestLessUntilMs = if (bookmarked) null else cur.suggestLessUntilMs,
            suggestLessCount = if (bookmarked) 0 else cur.suggestLessCount
        )
        return profile.copy(
            playlists = playlistsMap0 + (key to updated),
            playlistsById = playlistsById
        )
    }

    private fun handlePlaylistBlock(
        profile: PiperProfile,
        playlist: PiperPlaylist,
        blocked: Boolean,
        nowMs: Long,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val (key, playlistsMap0, playlistsById) = ensurePlaylist(profile, playlist, nowMs, nextSeq)
        if (key == null) return profile
        val cur = playlistsMap0.getValue(key)
        if (cur.isBlocked == blocked) return profile
        val decayedLong = decayScore(
            cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
        )
        val decayedShort = decayScore(
            cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
        )
        val delta = if (blocked) config.playlistBlockPenalty else -config.playlistBlockPenalty
        val updated = cur.copy(
            affinityScore = applyLongDelta(decayedLong, delta, config),
            shortTermScore = applyShortDelta(decayedShort, delta, config),
            isBlocked = blocked,
            isFollowed = !blocked && cur.isFollowed,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq
        )
        return profile.copy(
            playlists = playlistsMap0 + (key to updated),
            playlistsById = playlistsById
        )
    }

    private fun handleArtistFollow(
        profile: PiperProfile,
        artist: PiperArtist,
        followed: Boolean,
        nowMs: Long,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val (keys, artistsMap0, artistsById) = ensureArtists(profile, listOf(artist), nowMs, nextSeq)
        val key = keys.firstOrNull() ?: return profile
        val cur = artistsMap0.getValue(key)
        if (cur.isFollowed == followed) return profile

        val decayedLong = decayScore(
            cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
        )
        val decayedShort = decayScore(
            cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
        )
        val delta = if (followed) config.followArtistBonus else -config.followArtistBonus
        val likeDelta = if (followed) 1 else -1
        val updated = cur.copy(
            affinityScore = applyLongDelta(decayedLong, delta, config),
            shortTermScore = applyShortDelta(decayedShort, delta, config),
            likeCount = (cur.likeCount + likeDelta).coerceAtLeast(0),
            isFollowed = followed,
            isBlocked = !followed && cur.isBlocked,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq,
            suggestLessUntilMs = if (followed) null else cur.suggestLessUntilMs,
            suggestLessCount = if (followed) 0 else cur.suggestLessCount
        )
        return profile.copy(
            artists = artistsMap0 + (key to updated),
            artistsById = artistsById
        )
    }

    private fun handleArtistBlock(
        profile: PiperProfile,
        artist: PiperArtist,
        blocked: Boolean,
        nowMs: Long,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val (keys, artistsMap0, artistsById) = ensureArtists(profile, listOf(artist), nowMs, nextSeq)
        val key = keys.firstOrNull() ?: return profile
        val cur = artistsMap0.getValue(key)
        if (cur.isBlocked == blocked) return profile

        val decayedLong = decayScore(
            cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
        )
        val decayedShort = decayScore(
            cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
        )
        val delta = if (blocked) config.blockArtistPenalty else -config.blockArtistPenalty
        val nextLikeCount = if (blocked && cur.isFollowed) {
            (cur.likeCount - 1).coerceAtLeast(0)
        } else {
            cur.likeCount
        }
        val updated = cur.copy(
            affinityScore = applyLongDelta(decayedLong, delta, config),
            shortTermScore = applyShortDelta(decayedShort, delta, config),
            likeCount = nextLikeCount,
            isBlocked = blocked,
            isFollowed = !blocked && cur.isFollowed,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq
        )
        return profile.copy(
            artists = artistsMap0 + (key to updated),
            artistsById = artistsById
        )
    }

    private fun handleAlbumBlock(
        profile: PiperProfile,
        album: PiperAlbum,
        blocked: Boolean,
        nowMs: Long,
        nextSeq: Long,
        config: PiperConfig
    ): PiperProfile {
        val (key, albumsMap0, albumsById) = ensureAlbum(profile, album, nowMs, nextSeq)
        if (key == null) return profile
        val cur = albumsMap0.getValue(key)
        if (cur.isBlocked == blocked) return profile

        val decayedLong = decayScore(
            cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
        )
        val decayedShort = decayScore(
            cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
        )
        val delta = if (blocked) config.blockAlbumPenalty else -config.blockAlbumPenalty
        val updated = cur.copy(
            affinityScore = applyLongDelta(decayedLong, delta, config),
            shortTermScore = applyShortDelta(decayedShort, delta, config),
            isBlocked = blocked,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq
        )
        return profile.copy(
            albums = albumsMap0 + (key to updated),
            albumsById = albumsById
        )
    }

    private fun computeCompletionRatio(
        listenedMs: Long,
        durationMs: Long?,
        endReason: PlaybackEndReason,
        config: PiperConfig
    ): Double {
        if (durationMs != null && durationMs > 0L) {
            val raw = (listenedMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
            return if (endReason == PlaybackEndReason.COMPLETED) maxOf(raw, config.completionMinRatio) else raw
        }
        if (endReason == PlaybackEndReason.COMPLETED) return 1.0
        return (listenedMs.toDouble() / config.unknownDurationCompleteMinMs.toDouble()).coerceIn(0.0, 1.0)
    }

    private fun classifyPlayback(
        listenedMs: Long,
        durationMs: Long?,
        ratio: Double,
        endReason: PlaybackEndReason,
        config: PiperConfig
    ): PlaybackOutcome {
        if (endReason == PlaybackEndReason.COMPLETED) return PlaybackOutcome.COMPLETED

        if (durationMs != null && durationMs > 0L) {
            return when {
                ratio >= config.completionMinRatio -> PlaybackOutcome.COMPLETED
                endReason == PlaybackEndReason.SKIPPED && ratio < config.earlySkipMaxRatio &&
                    listenedMs < config.earlySkipCapMs -> PlaybackOutcome.EARLY_SKIP
                endReason == PlaybackEndReason.SKIPPED && ratio < config.midSkipMaxRatio -> PlaybackOutcome.MID_SKIP
                ratio >= config.earlySkipMaxRatio -> PlaybackOutcome.PARTIAL_LISTEN
                else -> PlaybackOutcome.BRIEF_INTERRUPT
            }
        }

        return when {
            listenedMs >= config.unknownDurationCompleteMinMs -> PlaybackOutcome.COMPLETED
            endReason == PlaybackEndReason.SKIPPED && listenedMs < config.unknownDurationEarlySkipMaxMs -> PlaybackOutcome.EARLY_SKIP
            endReason == PlaybackEndReason.SKIPPED && listenedMs < config.unknownDurationMidSkipMaxMs -> PlaybackOutcome.MID_SKIP
            listenedMs >= config.unknownDurationEarlySkipMaxMs -> PlaybackOutcome.PARTIAL_LISTEN
            else -> PlaybackOutcome.BRIEF_INTERRUPT
        }
    }

    private fun isRecentRepeat(
        recentHistory: List<PlaybackHistoryEntry>,
        trackId: String,
        nowMs: Long,
        config: PiperConfig
    ): Boolean {
        val last = recentHistory.lastOrNull() ?: return false
        return last.trackId == trackId || recentHistory.any { entry ->
            entry.trackId == trackId &&
                    entry.endReason != PlaybackEndReason.SKIPPED &&
                    (nowMs - entry.timestampMs) in 0L..config.repeatWindowMs
        }
    }

    private fun ensureArtists(
        profile: PiperProfile,
        artists: List<PiperArtist>,
        nowMs: Long,
        nextSeq: Long
    ): Triple<List<String>, Map<String, EntityAffinityState>, Map<String, String>> {
        if (artists.isEmpty()) return Triple(emptyList(), profile.artists, profile.artistsById)

        val keys = ArrayList<String>(artists.size)
        val artistsMap = profile.artists.toMutableMap()
        val byId = profile.artistsById.toMutableMap()

        for (artist in artists) {
            val cleanName = artist.name.trim()
            val cleanId = artist.id?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanName.isEmpty() && cleanId == null) continue

            val key = PiperNormalization.artistKey(artist, byId) ?: continue
            keys.add(key)

            val existing = artistsMap[key]
            val updatedIds = if (cleanId != null) (existing?.externalIds.orEmpty() + cleanId) else existing?.externalIds.orEmpty()
            val display = cleanName.takeIf { it.isNotEmpty() && !PiperNormalization.isPlaceholderArtist(it) }
                ?: existing?.displayName ?: cleanId ?: "Unknown"
            artistsMap[key] = (existing ?: EntityAffinityState(
                key = key,
                displayName = display,
                lastInteractedAtMs = nowMs,
                lastInteractionSeq = nextSeq
            )).copy(
                displayName = display,
                externalIds = updatedIds
            )
            if (cleanId != null) {
                byId[cleanId] = key
            }
        }
        return Triple(keys.distinct(), artistsMap, byId)
    }

    private fun ensureAlbum(
        profile: PiperProfile,
        album: PiperAlbum?,
        nowMs: Long,
        nextSeq: Long
    ): Triple<String?, Map<String, EntityAffinityState>, Map<String, String>> {
        if (album == null) return Triple(null, profile.albums, profile.albumsById)
        val cleanTitle = album.title.trim()
        val cleanId = album.id?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanTitle.isEmpty() && cleanId == null) return Triple(null, profile.albums, profile.albumsById)

        val albumsMap = profile.albums.toMutableMap()
        val byId = profile.albumsById.toMutableMap()
        val key = PiperNormalization.albumKey(album, byId) ?: return Triple(null, profile.albums, profile.albumsById)

        val existing = albumsMap[key]
        val updatedIds = if (cleanId != null) (existing?.externalIds.orEmpty() + cleanId) else existing?.externalIds.orEmpty()
        val display = cleanTitle.takeIf { it.isNotEmpty() && !PiperNormalization.isPlaceholderAlbum(it) }
            ?: existing?.displayName ?: cleanId ?: "Unknown Album"
        albumsMap[key] = (existing ?: EntityAffinityState(
            key = key,
            displayName = display,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq
        )).copy(
            displayName = display,
            externalIds = updatedIds
        )
        if (cleanId != null) {
            byId[cleanId] = key
        }
        return Triple(key, albumsMap, byId)
    }

    private fun ensurePlaylist(
        profile: PiperProfile,
        playlist: PiperPlaylist?,
        nowMs: Long,
        nextSeq: Long
    ): Triple<String?, Map<String, EntityAffinityState>, Map<String, String>> {
        if (playlist == null) return Triple(null, profile.playlists, profile.playlistsById)
        val cleanTitle = playlist.title.trim()
        val cleanId = playlist.id?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanTitle.isEmpty() && cleanId == null) return Triple(null, profile.playlists, profile.playlistsById)

        val playlistsMap = profile.playlists.toMutableMap()
        val byId = profile.playlistsById.toMutableMap()
        val key = PiperNormalization.playlistKey(playlist, byId) ?: return Triple(null, profile.playlists, profile.playlistsById)

        val existing = playlistsMap[key]
        val updatedIds = if (cleanId != null) (existing?.externalIds.orEmpty() + cleanId) else existing?.externalIds.orEmpty()
        val display = cleanTitle.takeIf { it.isNotEmpty() && !PiperNormalization.isPlaceholderAlbum(it) }
            ?: existing?.displayName ?: cleanId ?: "Unknown Playlist"
        playlistsMap[key] = (existing ?: EntityAffinityState(
            key = key,
            displayName = display,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq
        )).copy(
            displayName = display,
            externalIds = updatedIds
        )
        if (cleanId != null) {
            byId[cleanId] = key
        }
        return Triple(key, playlistsMap, byId)
    }

    private fun computeSuggestLessUntil(
        currentCount: Int,
        nowMs: Long,
        config: PiperConfig
    ): Pair<Long, Int> {
        val nextCount = (currentCount + 1).coerceAtLeast(1)
        val shift = (nextCount - 1).coerceIn(0, 4)
        val duration = (config.suggestLessBaseCooldownMs * (1L shl shift)).coerceAtMost(config.suggestLessMaxCooldownMs)
        return (nowMs + duration) to nextCount
    }

    private fun ensureLearningStarted(
        timeline: LearningTimelineState,
        nowMs: Long
    ): LearningTimelineState {
        if (nowMs <= 0L) return timeline
        val start = if (timeline.learningStartedAtMs <= 0L) nowMs else minOf(timeline.learningStartedAtMs, nowMs)
        return if (start == timeline.learningStartedAtMs) timeline else timeline.copy(learningStartedAtMs = start)
    }

    private fun recordTimelineActivity(
        timeline: LearningTimelineState,
        nowMs: Long,
        config: PiperConfig
    ): LearningTimelineState {
        if (nowMs <= 0L) return timeline
        val withStart = ensureLearningStarted(timeline, nowMs)
        val epoch = config.epochDayAt(nowMs)
        val epochs = if (epoch in withStart.activeDayEpochs) {
            withStart.activeDayEpochs
        } else {
            val nextSet = withStart.activeDayEpochs + epoch
            if (nextSet.size > 400) nextSet.sortedDescending().take(400).toSet() else nextSet
        }
        return if (epochs === withStart.activeDayEpochs) withStart else withStart.copy(activeDayEpochs = epochs)
    }

    private fun updateTimelineStats(
        timeline: LearningTimelineState,
        targetType: SearchTargetType,
        source: SuggestionSource,
        shownDelta: Int = 0,
        openedDelta: Int = 0,
        playedDelta: Int = 0,
        completedDelta: Int = 0,
        instantSkippedDelta: Int = 0,
        dismissedDelta: Int = 0
    ): LearningTimelineState {
        if (source == SuggestionSource.UNKNOWN) return timeline
        fun bump(stats: SourceReactionStats) = stats.copy(
            shownCount = stats.shownCount + shownDelta,
            openedCount = stats.openedCount + openedDelta,
            playedCount = stats.playedCount + playedDelta,
            completedCount = stats.completedCount + completedDelta,
            instantSkippedCount = stats.instantSkippedCount + instantSkippedDelta,
            dismissedCount = stats.dismissedCount + dismissedDelta
        )
        return when (targetType to source) {
            SearchTargetType.TRACK to SuggestionSource.INNERTUBE -> timeline.copy(innertubeTrackStats = bump(timeline.innertubeTrackStats))
            SearchTargetType.TRACK to SuggestionSource.PIPER -> timeline.copy(piperTrackStats = bump(timeline.piperTrackStats))
            SearchTargetType.ALBUM to SuggestionSource.INNERTUBE -> timeline.copy(innertubeAlbumStats = bump(timeline.innertubeAlbumStats))
            SearchTargetType.ALBUM to SuggestionSource.PIPER -> timeline.copy(piperAlbumStats = bump(timeline.piperAlbumStats))
            SearchTargetType.ARTIST to SuggestionSource.INNERTUBE -> timeline.copy(innertubeArtistStats = bump(timeline.innertubeArtistStats))
            SearchTargetType.ARTIST to SuggestionSource.PIPER -> timeline.copy(piperArtistStats = bump(timeline.piperArtistStats))
            SearchTargetType.PLAYLIST to SuggestionSource.INNERTUBE -> timeline.copy(innertubePlaylistStats = bump(timeline.innertubePlaylistStats))
            SearchTargetType.PLAYLIST to SuggestionSource.PIPER -> timeline.copy(piperPlaylistStats = bump(timeline.piperPlaylistStats))
            else -> timeline
        }
    }

    private fun applyEntityDelta(
        map: Map<String, EntityAffinityState>,
        keys: List<String>,
        nowMs: Long,
        nextSeq: Long,
        delta: Double,
        likeDelta: Int = 0,
        dislikeDelta: Int = 0,
        config: PiperConfig
    ): Map<String, EntityAffinityState> {
        if (keys.isEmpty()) return map
        val mutable = map.toMutableMap()
        for (key in keys) {
            val cur = mutable[key] ?: continue
            val decayedLong = decayScore(
                cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
            val decayedShort = decayScore(
                cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
            mutable[key] = cur.copy(
                affinityScore = applyLongDelta(decayedLong, delta, config),
                shortTermScore = applyShortDelta(decayedShort, delta, config),
                likeCount = (cur.likeCount + likeDelta).coerceAtLeast(0),
                dislikeCount = (cur.dislikeCount + dislikeDelta).coerceAtLeast(0),
                lastInteractedAtMs = nowMs,
                lastInteractionSeq = nextSeq
            )
        }
        return mutable
    }


    private fun applyRawTagDelta(
        map: Map<String, EntityAffinityState>,
        rawTags: Set<String>,
        nowMs: Long,
        nextSeq: Long,
        delta: Double,
        likeDelta: Int = 0,
        dislikeDelta: Int = 0,
        config: PiperConfig
    ): Map<String, EntityAffinityState> {
        if (rawTags.isEmpty()) return map
        val mutable = map.toMutableMap()
        for (rawTag in rawTags) {
            val trimmed = rawTag.trim()
            if (trimmed.isEmpty() || PiperNormalization.isPlaceholderTag(trimmed)) continue
            val key = PiperNormalization.tagKey(trimmed)
            val cur = mutable[key] ?: EntityAffinityState(key = key, displayName = trimmed, lastInteractionSeq = nextSeq)
            val decayedLong = decayScore(
                cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
            )
            val decayedShort = decayScore(
                cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
                cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
            )
            mutable[key] = cur.copy(
                affinityScore = applyLongDelta(decayedLong, delta, config),
                shortTermScore = applyShortDelta(decayedShort, delta, config),
                likeCount = (cur.likeCount + likeDelta).coerceAtLeast(0),
                dislikeCount = (cur.dislikeCount + dislikeDelta).coerceAtLeast(0),
                lastInteractedAtMs = nowMs,
                lastInteractionSeq = nextSeq
            )
        }
        return mutable
    }

    private fun updateEraAffinity(
        current: Map<Int, Double>,
        releaseYear: Int?,
        delta: Double,
        config: PiperConfig
    ): Map<Int, Double> {
        val decayed = current.mapValues { (_, v) -> v * config.eraInteractionDecayFactor }.toMutableMap()
        if (releaseYear != null && releaseYear in 1900..2100 && delta != 0.0) {
            val decade = (releaseYear / 10) * 10
            decayed[decade] = ((decayed[decade] ?: 0.0) + delta).coerceIn(-10.0, 15.0)
        }
        return decayed
    }

    private fun updateBucketAffinity(
        current: Map<TimeBucket, Map<String, Double>>,
        bucket: TimeBucket,
        keys: List<String>,
        delta: Double,
        config: PiperConfig
    ): Map<TimeBucket, Map<String, Double>> {
        if (keys.isEmpty() || delta == 0.0) return current
        val existingBucket = current[bucket].orEmpty()
        val updatedBucket = existingBucket
            .mapValues { (_, v) -> v * config.contextInteractionDecay }
            .toMutableMap()
        for (key in keys) {
            val next = ((updatedBucket[key] ?: 0.0) + delta).coerceIn(-6.0, 10.0)
            updatedBucket[key] = next
        }
        val trimmed = if (updatedBucket.size > config.contextMaxEntriesPerBucket) {
            updatedBucket.entries
                .sortedByDescending { kotlin.math.abs(it.value) }
                .take(config.contextMaxEntriesPerBucket)
                .associate { it.key to it.value }
        } else {
            updatedBucket
        }
        return current + (bucket to trimmed)
    }

    private fun updateArtistCoOccurrence(
        current: Map<String, Map<String, Double>>,
        recentHistory: List<PlaybackHistoryEntry>,
        currentArtistKeys: List<String>,
        currentLanguage: String?,
        artistLanguages: Map<String, String>,
        nowMs: Long,
        config: PiperConfig
    ): Map<String, Map<String, Double>> {
        if (currentArtistKeys.isEmpty() || recentHistory.isEmpty()) return current

        // Look back at recent positive plays within the same session window
        val sessionPeers = recentHistory
            .asReversed()
            .asSequence()
            .takeWhile { (nowMs - it.timestampMs) in 0L..config.sessionWindowMs }
            .filter { it.endReason != PlaybackEndReason.SKIPPED || it.completionRatio >= config.midSkipMaxRatio }
            .flatMap { it.artistKeys }
            .filter { it !in currentArtistKeys }
            .distinct()
            .take(5)
            .toList()

        if (sessionPeers.isEmpty()) return current

        val mutable = current.mapValues { (_, neighbors) ->
            neighbors.mapValues { (_, score) -> score * config.coOccurrenceInteractionDecay }.toMutableMap()
        }.toMutableMap()

        for (curArtist in currentArtistKeys) {
            val curLang = artistLanguages[curArtist] ?: currentLanguage
            val compatiblePeers = sessionPeers.filter { peer ->
                val peerLang = artistLanguages[peer]
                curLang == null || peerLang == null || curLang == peerLang
            }
            if (compatiblePeers.isEmpty()) continue

            val curNeighbors = mutable.getOrPut(curArtist) { mutableMapOf() }
            for (peer in compatiblePeers) {
                curNeighbors[peer] = ((curNeighbors[peer] ?: 0.0) + config.coOccurrencePositiveDelta).coerceAtMost(12.0)

                val peerNeighbors = mutable.getOrPut(peer) { mutableMapOf() }
                peerNeighbors[curArtist] = ((peerNeighbors[curArtist] ?: 0.0) + config.coOccurrencePositiveDelta).coerceAtMost(12.0)
            }
        }

        // Bound neighbors per artist
        return mutable.mapValues { (_, neighbors) ->
            if (neighbors.size > config.coOccurrenceMaxNeighborsPerArtist) {
                neighbors.entries
                    .sortedByDescending { it.value }
                    .take(config.coOccurrenceMaxNeighborsPerArtist)
                    .associate { it.key to it.value }
            } else {
                neighbors.toMap()
            }
        }
    }

    private fun updateLanguageOnPlayback(
        current: Map<String, EntityAffinityState>,
        language: String?,
        delta: Double,
        outcome: PlaybackOutcome,
        nowMs: Long,
        nextSeq: Long,
        config: PiperConfig
    ): Map<String, EntityAffinityState> {
        val canonical = PiperLanguage.canonicalizeExplicit(language) ?: return current
        val key = PiperLanguage.languageKey(canonical)
        val mutable = current.toMutableMap()
        val cur = mutable[key] ?: EntityAffinityState(
            key = key,
            displayName = PiperLanguage.displayName(canonical),
            lastInteractionSeq = nextSeq
        )
        val decayedLong = decayScore(
            cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
        )
        val decayedShort = decayScore(
            cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
        )
        val nextSkipStreak = when (outcome) {
            PlaybackOutcome.EARLY_SKIP -> cur.consecutiveSkipCount + 1
            PlaybackOutcome.MID_SKIP, PlaybackOutcome.COMPLETED -> 0
            else -> cur.consecutiveSkipCount
        }
        val nextCompStreak = when (outcome) {
            PlaybackOutcome.COMPLETED -> cur.consecutiveCompletionCount + 1
            PlaybackOutcome.EARLY_SKIP -> 0
            else -> cur.consecutiveCompletionCount
        }
        mutable[key] = cur.copy(
            affinityScore = applyLongDelta(decayedLong, delta, config),
            shortTermScore = applyShortDelta(decayedShort, delta, config),
            playCount = cur.playCount + 1,
            completionCount = cur.completionCount + if (outcome == PlaybackOutcome.COMPLETED) 1 else 0,
            earlySkipCount = cur.earlySkipCount + if (outcome == PlaybackOutcome.EARLY_SKIP) 1 else 0,
            midSkipCount = cur.midSkipCount + if (outcome == PlaybackOutcome.MID_SKIP) 1 else 0,
            consecutiveSkipCount = nextSkipStreak,
            consecutiveCompletionCount = nextCompStreak,
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq
        )
        return mutable
    }

    private fun applyLanguageDelta(
        current: Map<String, EntityAffinityState>,
        language: String?,
        nowMs: Long,
        nextSeq: Long,
        delta: Double,
        searchSelectionDelta: Int = 0,
        likeDelta: Int = 0,
        dislikeDelta: Int = 0,
        config: PiperConfig
    ): Map<String, EntityAffinityState> {
        val canonical = PiperLanguage.canonicalizeExplicit(language) ?: return current
        val key = PiperLanguage.languageKey(canonical)
        val mutable = current.toMutableMap()
        val cur = mutable[key] ?: EntityAffinityState(
            key = key,
            displayName = PiperLanguage.displayName(canonical),
            lastInteractionSeq = nextSeq
        )
        val decayedLong = decayScore(
            cur.affinityScore, cur.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.longTermInteractionHalfLife
        )
        val decayedShort = decayScore(
            cur.shortTermScore, cur.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
            cur.lastInteractionSeq, nextSeq, config.shortTermInteractionHalfLife
        )
        mutable[key] = cur.copy(
            affinityScore = applyLongDelta(decayedLong, delta, config),
            shortTermScore = applyShortDelta(decayedShort, delta, config),
            searchSelectionCount = (cur.searchSelectionCount + searchSelectionDelta).coerceAtLeast(0),
            likeCount = (cur.likeCount + likeDelta).coerceAtLeast(0),
            dislikeCount = (cur.dislikeCount + dislikeDelta).coerceAtLeast(0),
            lastInteractedAtMs = nowMs,
            lastInteractionSeq = nextSeq
        )
        return mutable
    }

    private fun updateArtistLanguages(
        currentCounts: Map<String, Map<String, Double>>,
        currentDominant: Map<String, String>,
        artistKeys: List<String>,
        language: String?,
        weight: Double,
        config: PiperConfig
    ): Pair<Map<String, Map<String, Double>>, Map<String, String>> {
        val canonical = PiperLanguage.canonicalizeExplicit(language) ?: return currentCounts to currentDominant
        if (artistKeys.isEmpty() || weight <= 0.0) return currentCounts to currentDominant

        val nextCounts = currentCounts.mapValues { (_, dist) -> dist.toMutableMap() }.toMutableMap()
        val nextDominant = currentDominant.toMutableMap()
        for (artistKey in artistKeys) {
            val dist = nextCounts.getOrPut(artistKey) { mutableMapOf() }
            if (dist.isEmpty()) {
                currentDominant[artistKey]?.let { existingLang ->
                    dist[existingLang] = 1.0
                }
            }
            dist[canonical] = (dist[canonical] ?: 0.0) + weight
            val dominant = PiperLanguage.dominantArtistLanguage(
                counts = dist,
                minShare = config.artistDominantLanguageMinShare,
                minWeight = config.artistDominantLanguageMinWeight
            )
            if (dominant != null) {
                nextDominant[artistKey] = dominant
            } else {
                nextDominant.remove(artistKey)
            }
        }
        return nextCounts.mapValues { (_, dist) -> dist.toMap() } to nextDominant
    }

    internal fun prune(profile: PiperProfile, config: PiperConfig): PiperProfile {
        val prunedTracks = if (profile.tracks.size > config.maxTrackedTracks) {
            val (pinned, regular) = profile.tracks.entries.partition { it.value.isLiked || it.value.isDisliked }
            val keepRegular = regular
                .sortedByDescending { it.value.lastInteractedAtMs }
                .take((config.maxTrackedTracks - pinned.size).coerceAtLeast(0))
            (pinned + keepRegular).associate { it.key to it.value }
        } else {
            profile.tracks
        }

        val prunedArtists = pruneEntities(profile.artists, config.maxTrackedArtists) { it.isFollowed || it.isBlocked }
        val prunedAlbums = pruneEntities(profile.albums, config.maxTrackedAlbums) { it.likeCount > 0 || it.isBlocked }
        val prunedPlaylists = pruneEntities(profile.playlists, config.maxTrackedPlaylists) { it.isFollowed || it.isBlocked }
        val prunedTags = pruneEntities(profile.tags, config.maxTrackedTags) { false }
        val prunedLanguages = pruneEntities(profile.languages, config.maxTrackedLanguages) { false }

        val validTrackIds = prunedTracks.keys
        val validArtistKeys = prunedArtists.keys
        val validAlbumKeys = prunedAlbums.keys
        val validPlaylistKeys = prunedPlaylists.keys

        return profile.copy(
            tracks = prunedTracks,
            trackIdsBySignature = profile.trackIdsBySignature.filterValues { it in validTrackIds },
            artists = prunedArtists,
            artistsById = profile.artistsById.filterValues { it in validArtistKeys },
            albums = prunedAlbums,
            albumsById = profile.albumsById.filterValues { it in validAlbumKeys },
            playlists = prunedPlaylists,
            playlistsById = profile.playlistsById.filterValues { it in validPlaylistKeys },
            tags = prunedTags,
            languages = prunedLanguages,
            artistLanguages = profile.artistLanguages.filterKeys { it in validArtistKeys },
            artistLanguageCounts = profile.artistLanguageCounts.filterKeys { it in validArtistKeys },
            artistCoOccurrence = profile.artistCoOccurrence
                .filterKeys { it in validArtistKeys }
                .mapValues { (_, neighbors) -> neighbors.filterKeys { it in validArtistKeys } },
            tinyMl = PiperTinyMl.prune(profile.tinyMl, config)
        )
    }

    private inline fun pruneEntities(
        map: Map<String, EntityAffinityState>,
        maxSize: Int,
        isPinned: (EntityAffinityState) -> Boolean
    ): Map<String, EntityAffinityState> {
        if (map.size <= maxSize) return map
        val (pinned, regular) = map.entries.partition { isPinned(it.value) }
        val keepRegular = regular
            .sortedByDescending { it.value.lastInteractedAtMs }
            .take((maxSize - pinned.size).coerceAtLeast(0))
        return (pinned + keepRegular).associate { it.key to it.value }
    }
}
