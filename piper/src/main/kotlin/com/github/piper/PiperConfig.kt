package com.github.piper

import java.time.ZoneId
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

data class PiperSmartConfig(
    val recommendationPickMultiplier: Double = 1.15,
    val radioAutoplaySkipMultiplier: Double = 1.35,
    val dismissTrackDelta: Double = -0.80,
    val dismissArtistDelta: Double = -0.20,
    val dismissAlbumDelta: Double = -0.15,
    val artistDominantLanguageMinShare: Double = 0.65,
    val artistDominantLanguageMinWeight: Double = 1.0,
    /** Multiplicative rank damping when a candidate shares the immediately preceding track's primary artist. */
    val consecutiveArtistPenalty: Double = 0.45,
    /** Multiplicative rank damping when a candidate shares a recently placed artist (last 2 slots). */
    val recentArtistWindowPenalty: Double = 0.72,
    /** Multiplicative rank damping when a candidate shares the immediately preceding track's album. */
    val consecutiveAlbumPenalty: Double = 0.65
) {
    init {
        require(artistDominantLanguageMinShare in 0.5..1.0 && artistDominantLanguageMinWeight > 0.0) {
            "Artist dominant language thresholds must be valid"
        }
        require(consecutiveArtistPenalty in 0.0..1.0 &&
            recentArtistWindowPenalty in 0.0..1.0 &&
            consecutiveAlbumPenalty in 0.0..1.0) {
            "Spacing penalties must be within 0..1"
        }
    }
}

data class PiperTinyMlConfig(
    val enabled: Boolean = true,
    val embeddingDim: Int = 12,
    val hiddenUnits: Int = 10,
    val learningRate: Double = 0.045,
    val embeddingLearningRate: Double = 0.08,
    val l2Decay: Double = 0.0015,
    val rmsDecay: Double = 0.94,
    val latentTasteWeight: Double = 1.60,
    val neuralRankerWeight: Double = 2.20,
    val ucbExplorationAlpha: Double = 0.65,
    val sessionMomentumHalfLifeMs: Long = 30.minutes.inWholeMilliseconds,
    val maxEntityEmbeddings: Int = 400
) {
    init {
        require(embeddingDim in 4..64) { "embeddingDim must be within 4..64" }
        require(hiddenUnits in 2..64) { "hiddenUnits must be within 2..64" }
        require(learningRate > 0.0 && embeddingLearningRate > 0.0) { "Learning rates must be positive" }
        require(rmsDecay in 0.5..0.999) { "rmsDecay must be within 0.5..0.999" }
        require(maxEntityEmbeddings >= 10) { "maxEntityEmbeddings must be >= 10" }
    }
}

data class PiperTakeoverConfig(
    /** Minimum observation window (days) before Piper begins blending/adding its own suggestions. */
    val minLearningDays: Int = 30,
    /** Minimum distinct active calendar days with user activity before blending begins. */
    val minLearningActiveDays: Int = 10,
    /** Minimum knowledge score (0..1) required before leaving the Innertube observation phase. */
    val minLearningKnowledgeScore: Double = 0.40,
    /** Elapsed observation days before Piper takes full recommendation control over Innertube. */
    val fullTakeoverDays: Int = 90,
    /** Minimum distinct active calendar days required before full Piper takeover. */
    val fullTakeoverActiveDays: Int = 25,
    /** Minimum knowledge score (0..1) required for full Piper takeover. */
    val fullTakeoverKnowledgeScore: Double = 0.65,

    /** A skip at or below this listened duration (ms) counts as an instant skip. */
    val instantSkipMaxMs: Long = 15_000L,
    /** Base cooldown when an instant skip or dismissal moves an item to "suggest less". */
    val suggestLessBaseCooldownMs: Long = 7.days.inWholeMilliseconds,
    /** Maximum cooldown cap for repeated instant skips / dismissals. */
    val suggestLessMaxCooldownMs: Long = 60.days.inWholeMilliseconds,
    /** Ranking penalty applied to tracks/artists/albums/playlists currently in "suggest less". */
    val suggestLessPenalty: Double = 2.50,
    /** Extra positive reinforcement when the user plays a Piper queue suggestion to completion. */
    val piperQueueCompletionBonus: Double = 0.55,
    /** Multiplier applied when the user instant-skips a Piper queue suggestion. */
    val piperQueueInstantSkipMultiplier: Double = 1.60,

    // Playlist & explicit suggestion click signals
    val playlistCompletionDelta: Double = 0.50,
    val playlistEarlySkipDelta: Double = -0.35,
    val playlistBookmarkBonus: Double = 1.60,
    val playlistBlockPenalty: Double = -4.00,
    val albumLoveBonus: Double = 1.60,
    val artistBookmarkBonus: Double = 1.20,
    val suggestionClickTrackDelta: Double = 0.25,
    val suggestionClickEntityDelta: Double = 0.30,
    val enqueueTrackBonus: Double = 0.70,
    val enqueueEntityDelta: Double = 0.25
) {
    init {
        require(minLearningDays >= 0 && fullTakeoverDays >= minLearningDays) {
            "Takeover day thresholds must be non-negative and ascending"
        }
        require(minLearningActiveDays >= 0 && fullTakeoverActiveDays >= minLearningActiveDays) {
            "Active learning day thresholds must be non-negative and ascending"
        }
        require(instantSkipMaxMs > 0L && suggestLessBaseCooldownMs > 0L && suggestLessMaxCooldownMs >= suggestLessBaseCooldownMs) {
            "Suggest-less timing thresholds must be valid"
        }
    }
}

data class PiperConfig(
    // Playback classification thresholds
    val earlySkipMaxRatio: Double = 0.25,
    val midSkipMaxRatio: Double = 0.75,
    val completionMinRatio: Double = 0.80,
    /** A skip is only "early" if under this many ms listened, even when the ratio is small (long tracks). */
    val earlySkipCapMs: Long = 30_000L,
    val unknownDurationEarlySkipMaxMs: Long = 15_000L,
    val unknownDurationMidSkipMaxMs: Long = 75_000L,
    val unknownDurationCompleteMinMs: Long = 135_000L,

    // Repeat detection
    val repeatWindowMs: Long = 60.minutes.inWholeMilliseconds,
    val repeatDiminishingFactor: Double = 0.35,

    // Continuous learning: dual-timescale half-lives (wall-clock time + interaction volume)
    val trackHalfLifeMs: Long = 14.days.inWholeMilliseconds,
    val entityHalfLifeMs: Long = 21.days.inWholeMilliseconds,
    val shortTermTrackHalfLifeMs: Long = 3.days.inWholeMilliseconds,
    val shortTermEntityHalfLifeMs: Long = 4.days.inWholeMilliseconds,
    val searchIntentHalfLifeMs: Long = 7.days.inWholeMilliseconds,

    val longTermInteractionHalfLife: Double = 120.0,
    val shortTermInteractionHalfLife: Double = 8.0,
    val eraInteractionDecayFactor: Double = 0.992,

    // Blend between long-term taste and fast-adapting recent habit
    val longTermWeight: Double = 0.30,
    val shortTermWeight: Double = 1.40,

    // Adaptive habit-shift acceleration (streaks & outgrown likes)
    val streakAdaptationStep: Double = 0.40,
    val maxStreakMultiplier: Double = 2.50,
    val shortTermSkipReversalMultiplier: Double = 2.0,
    val likeDecayAfterConsecutiveSkips: Int = 2,

    // Affinity bounds (soft-compressed near edges, full plasticity on habit reversal)
    val minAffinityScore: Double = -15.0,
    val maxAffinityScore: Double = 20.0,
    val shortTermMinScore: Double = -8.0,
    val shortTermMaxScore: Double = 8.0,

    // Behavioral signal deltas
    val earlySkipTrackDelta: Double = -0.90,
    val earlySkipArtistDelta: Double = -0.22,
    val earlySkipAlbumDelta: Double = -0.16,
    val earlySkipTagDelta: Double = -0.10,

    val midSkipTrackDelta: Double = -0.20,
    val midSkipArtistDelta: Double = 0.16,
    val midSkipAlbumDelta: Double = 0.10,
    val midSkipTagDelta: Double = 0.10,

    val partialInterruptTrackDelta: Double = 0.25,
    val partialInterruptArtistDelta: Double = 0.18,
    val partialInterruptAlbumDelta: Double = 0.12,
    val partialInterruptTagDelta: Double = 0.08,

    val completionTrackDelta: Double = 1.00,
    val completionArtistDelta: Double = 0.60,
    val completionAlbumDelta: Double = 0.45,
    val completionTagDelta: Double = 0.35,

    val repeatTrackBonus: Double = 0.55,
    val repeatArtistBonus: Double = 0.30,
    val repeatAlbumBonus: Double = 0.22,

    val intentionalSearchMultiplier: Double = 1.25,
    val searchSelectTrackDelta: Double = 0.65,
    val searchSelectAlbumDelta: Double = 0.55,
    val searchSelectArtistDelta: Double = 0.45,
    val searchMergeWindowMs: Long = 5.minutes.inWholeMilliseconds,

    val likeTrackBonus: Double = 1.80,
    val likeArtistDelta: Double = 0.80,
    val likeAlbumDelta: Double = 0.55,
    val likeTagDelta: Double = 0.40,

    val dislikeTrackPenalty: Double = -2.50,
    val dislikeArtistDelta: Double = -0.45,
    val dislikeAlbumDelta: Double = -0.30,
    val dislikeTagDelta: Double = -0.20,

    val playlistAddTrackDelta: Double = 1.10,
    val playlistAddArtistDelta: Double = 0.50,
    val playlistAddAlbumDelta: Double = 0.35,

    val followArtistBonus: Double = 1.80,
    val blockArtistPenalty: Double = -4.00,
    val blockAlbumPenalty: Double = -4.00,

    // Language awareness & multi-language balance
    val completionLanguageDelta: Double = 0.45,
    val partialInterruptLanguageDelta: Double = 0.16,
    val midSkipLanguageDelta: Double = 0.10,
    val earlySkipLanguageDelta: Double = -0.18,
    val likeLanguageDelta: Double = 0.60,
    val dislikeLanguageDelta: Double = -0.30,
    val playlistAddLanguageDelta: Double = 0.35,
    val searchLanguageDelta: Double = 0.40,
    val contextLanguageDelta: Double = 0.30,
    val contextLanguageScoreWeight: Double = 0.40,
    val languageScoreWeight: Double = 0.70,
    val seedLanguageMatchBonus: Double = 0.85,
    val multiLanguageBalanceEnabled: Boolean = true,
    val secondaryLanguageMinShare: Double = 0.10,
    val maxPrimaryLanguageShare: Double = 0.80,
    /** In UP_NEXT_RADIO, exclude candidates whose detected language differs from the active seed's language. */
    val strictRadioLanguageMatch: Boolean = true,
    /** In UP_NEXT_RADIO, prevent unrelated global listening/search history from boosting candidates unconnected to the seed. */
    val radioIsolateUnrelatedHistory: Boolean = true,

    // Session co-occurrence (artist-to-artist flow without requiring tags)
    val sessionWindowMs: Long = 30.minutes.inWholeMilliseconds,
    val coOccurrencePositiveDelta: Double = 0.75,
    val coOccurrenceInteractionDecay: Double = 0.992,
    val coOccurrenceMaxNeighborsPerArtist: Int = 20,
    val coOccurrenceScoreWeight: Double = 1.15,

    // Time-of-day contextual habits
    val contextArtistDelta: Double = 0.40,
    val contextTagDelta: Double = 0.25,
    val contextInteractionDecay: Double = 0.94,
    val contextMaxEntriesPerBucket: Int = 100,
    val contextScoreWeight: Double = 0.55,
    val utcOffsetSeconds: Int? = null,
    /** Preferred over [utcOffsetSeconds]: follows DST and travel. Null falls back to the offset, then the system zone. */
    val zoneId: ZoneId? = null,

    // Impression fatigue & exploration
    val impressionFatiguePenaltyPerMiss: Double = 0.35,
    val maxImpressionFatiguePenalty: Double = 2.10,
    val impressionFatigueHalfLifeMs: Long = 7.days.inWholeMilliseconds,
    val explorationRatio: Double = 0.15,
    /** Exploration picks are sampled from the top `slots * multiplier` unheard candidates instead of always the best. */
    val explorationPoolMultiplier: Int = 3,
    val rediscoverMinAgeMs: Long = 14.days.inWholeMilliseconds,
    val rediscoverMinAffinity: Double = 0.5,
    val rediscoverBonusBase: Double = 2.0,
    val rediscoverAffinityFactor: Double = 0.4,
    val rediscoverMismatchPenalty: Double = 3.0,

    // Recommendation scoring weights
    val trackScoreWeight: Double = 0.90,
    val artistScoreWeight: Double = 1.25,
    /** Share of the combined artist score taken from the first-listed (primary) artist; the rest blends max/average of all. */
    val primaryArtistBlend: Double = 0.4,
    val albumScoreWeight: Double = 0.70,
    val tagScoreWeight: Double = 0.55,
    val eraScoreWeight: Double = 0.25,
    val searchIntentScoreWeight: Double = 0.85,
    val seedSimilarityBonus: Double = 1.40,
    val likedTrackRecommendBoost: Double = 1.60,
    val followedArtistRecommendBoost: Double = 1.60,
    val novelFavoriteArtistBonus: Double = 0.85,

    // Cooldown & diversity
    val recentPlayCooldownMs: Long = 45.minutes.inWholeMilliseconds,
    val recentSkipCooldownMs: Long = 2.hours.inWholeMilliseconds,
    val recentPlayCooldownPenalty: Double = 1.20,
    val recentSkipCooldownPenalty: Double = 2.00,
    val maxRecommendationsPerArtist: Int = 3,
    val artistRepeatRankDecay: Double = 0.78,

    // Profile capacity limits (liked/disliked tracks and followed/blocked artists are always preserved)
    val maxTrackedTracks: Int = 2_000,
    val maxTrackedArtists: Int = 500,
    val maxTrackedAlbums: Int = 500,
    val maxTrackedPlaylists: Int = 300,
    val maxTrackedTags: Int = 200,
    val maxTrackedLanguages: Int = 50,
    val maxRecentSearches: Int = 50,
    val maxRecentHistory: Int = 200,

    val smart: PiperSmartConfig = PiperSmartConfig(),
    val tinyMl: PiperTinyMlConfig = PiperTinyMlConfig(),
    val takeover: PiperTakeoverConfig = PiperTakeoverConfig()
) {
    val recommendationPickMultiplier: Double get() = smart.recommendationPickMultiplier
    val radioAutoplaySkipMultiplier: Double get() = smart.radioAutoplaySkipMultiplier
    val dismissTrackDelta: Double get() = smart.dismissTrackDelta
    val dismissArtistDelta: Double get() = smart.dismissArtistDelta
    val dismissAlbumDelta: Double get() = smart.dismissAlbumDelta
    val artistDominantLanguageMinShare: Double get() = smart.artistDominantLanguageMinShare
    val artistDominantLanguageMinWeight: Double get() = smart.artistDominantLanguageMinWeight
    val consecutiveArtistPenalty: Double get() = smart.consecutiveArtistPenalty
    val recentArtistWindowPenalty: Double get() = smart.recentArtistWindowPenalty
    val consecutiveAlbumPenalty: Double get() = smart.consecutiveAlbumPenalty

    val minLearningDays: Int get() = takeover.minLearningDays
    val minLearningActiveDays: Int get() = takeover.minLearningActiveDays
    val minLearningKnowledgeScore: Double get() = takeover.minLearningKnowledgeScore
    val fullTakeoverDays: Int get() = takeover.fullTakeoverDays
    val fullTakeoverActiveDays: Int get() = takeover.fullTakeoverActiveDays
    val fullTakeoverKnowledgeScore: Double get() = takeover.fullTakeoverKnowledgeScore
    val instantSkipMaxMs: Long get() = takeover.instantSkipMaxMs
    val suggestLessBaseCooldownMs: Long get() = takeover.suggestLessBaseCooldownMs
    val suggestLessMaxCooldownMs: Long get() = takeover.suggestLessMaxCooldownMs
    val suggestLessPenalty: Double get() = takeover.suggestLessPenalty
    val piperQueueCompletionBonus: Double get() = takeover.piperQueueCompletionBonus
    val piperQueueInstantSkipMultiplier: Double get() = takeover.piperQueueInstantSkipMultiplier
    val playlistCompletionDelta: Double get() = takeover.playlistCompletionDelta
    val playlistEarlySkipDelta: Double get() = takeover.playlistEarlySkipDelta
    val playlistBookmarkBonus: Double get() = takeover.playlistBookmarkBonus
    val playlistBlockPenalty: Double get() = takeover.playlistBlockPenalty
    val albumLoveBonus: Double get() = takeover.albumLoveBonus
    val artistBookmarkBonus: Double get() = takeover.artistBookmarkBonus
    val suggestionClickTrackDelta: Double get() = takeover.suggestionClickTrackDelta
    val suggestionClickEntityDelta: Double get() = takeover.suggestionClickEntityDelta
    val enqueueTrackBonus: Double get() = takeover.enqueueTrackBonus
    val enqueueEntityDelta: Double get() = takeover.enqueueEntityDelta

    init {
        require(earlySkipMaxRatio in 0.0..1.0 && midSkipMaxRatio in 0.0..1.0 && completionMinRatio in 0.0..1.0) {
            "Skip/completion ratios must be within 0..1"
        }
        require(earlySkipCapMs > 0L) { "earlySkipCapMs must be positive" }
        require(earlySkipMaxRatio < midSkipMaxRatio) { "earlySkipMaxRatio must be < midSkipMaxRatio" }
        require(midSkipMaxRatio <= completionMinRatio) { "midSkipMaxRatio must be <= completionMinRatio" }
        require(unknownDurationMidSkipMaxMs in (unknownDurationEarlySkipMaxMs + 1)..unknownDurationCompleteMinMs) {
            "unknownDuration thresholds must be ascending"
        }
        require(trackHalfLifeMs > 0 && entityHalfLifeMs > 0 && shortTermTrackHalfLifeMs > 0 &&
            shortTermEntityHalfLifeMs > 0 && searchIntentHalfLifeMs > 0 && impressionFatigueHalfLifeMs > 0) {
            "Half-lives must be positive"
        }
        require(longTermInteractionHalfLife > 0.0 && shortTermInteractionHalfLife > 0.0) {
            "Interaction half-lives must be positive"
        }
        require(minAffinityScore < 0.0 && maxAffinityScore > 0.0) { "Affinity bounds must straddle zero" }
        require(shortTermMinScore < 0.0 && shortTermMaxScore > 0.0) { "Short-term bounds must straddle zero" }
        require(explorationRatio in 0.0..1.0) { "explorationRatio must be within 0..1" }
        require(explorationPoolMultiplier >= 1) { "explorationPoolMultiplier must be >= 1" }
        require(primaryArtistBlend in 0.0..1.0) { "primaryArtistBlend must be within 0..1" }
        require(secondaryLanguageMinShare in 0.0..1.0 && maxPrimaryLanguageShare in 0.1..1.0) {
            "Language share thresholds must be within bounds"
        }
        require(maxRecommendationsPerArtist >= 1) { "maxRecommendationsPerArtist must be >= 1" }
        require(artistRepeatRankDecay in 0.0..1.0) { "artistRepeatRankDecay must be within 0..1" }
        require(maxTrackedTracks > 0 && maxTrackedArtists > 0 && maxTrackedAlbums > 0 &&
            maxTrackedPlaylists > 0 && maxTrackedTags > 0 && maxTrackedLanguages > 0 &&
            maxRecentSearches >= 0 && maxRecentHistory >= 0) {
            "Capacity limits must be positive"
        }
    }

    /** Resolves the [TimeBucket] for [timestampMs] using [zoneId], else [utcOffsetSeconds], else the system zone. */
    fun timeBucketAt(timestampMs: Long): TimeBucket =
        if (zoneId != null) TimeBucket.fromTimestamp(timestampMs, zoneId)
        else TimeBucket.fromTimestamp(timestampMs, utcOffsetSeconds)

    /** Resolves the local calendar epoch day for [timestampMs]. */
    fun epochDayAt(timestampMs: Long): Long {
        val zone = zoneId
            ?: utcOffsetSeconds?.let { java.time.ZoneOffset.ofTotalSeconds(it) }
            ?: ZoneId.systemDefault()
        return java.time.Instant.ofEpochMilli(timestampMs).atZone(zone).toLocalDate().toEpochDay()
    }
}
