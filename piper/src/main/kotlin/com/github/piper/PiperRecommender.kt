package com.github.piper

import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

enum class RecommendationMode {
    HOME_MIX,
    UP_NEXT_RADIO,
    REDISCOVER
}

data class RecommendationRequest(
    val limit: Int = 20,
    val mode: RecommendationMode = RecommendationMode.HOME_MIX,
    val seedTrack: PiperTrack? = null,
    val activeSearchQuery: String? = null,
    val timeBucket: TimeBucket? = null,
    val excludeTrackIds: Set<String> = emptySet(),
    val excludeSeedTrack: Boolean = true,
    val excludeDisliked: Boolean = true,
    val excludeBlockedArtists: Boolean = true,
    val allowRecentlyPlayed: Boolean = false,
    val includeExplorationSlots: Boolean = true,
    val maxPerArtist: Int? = null,
    val minScore: Double = Double.NEGATIVE_INFINITY,
    val nowMs: Long = System.currentTimeMillis()
)

enum class RecommendationReason {
    LIKED_TRACK,
    REPEATED_TRACK,
    COMPLETED_OFTEN,
    FAVORITE_ARTIST,
    FOLLOWED_ARTIST,
    RECENT_HABIT,
    FAVORITE_ALBUM,
    SEARCHED_INTENT,
    MATCHING_TAG,
    LANGUAGE_MATCH,
    SIMILAR_TO_SEED,
    SESSION_FLOW,
    CONTEXT_MATCH,
    DECADE_MATCH,
    FRESH_DISCOVERY,
    REDISCOVER,
    EXPLORATION_PICK,
    TASTE_MATCH
}

/** Signed contribution of each scoring stage; the components sum to [Recommendation.score]. */
enum class ScoreComponent {
    TRACK,
    FATIGUE,
    ARTIST,
    ALBUM,
    TAG,
    LANGUAGE,
    ERA,
    CONTEXT,
    SESSION_FLOW,
    SEARCH_INTENT,
    SEED_SIMILARITY,
    MODE,
    LATENT_TASTE,
    NEURAL_ML,
    COOLDOWN
}

data class Recommendation(
    val track: PiperTrack,
    val score: Double,
    val confidence: Double,
    val reasons: List<RecommendationReason>,
    /** Per-stage score contributions (zero-valued stages omitted). Useful for tuning and "why this song?" UIs. */
    val breakdown: Map<ScoreComponent, Double> = emptyMap()
)

enum class ProfileMaturity {
    COLD_START,
    WARMING_UP,
    PERSONALIZED
}

enum class KnowledgeLevel {
    DISCOVERING,
    LEARNING,
    FAMILIAR,
    ESTABLISHED
}

data class UserKnowledgeAssessment(
    val score: Float,
    val level: KnowledgeLevel,
    val knowsUser: Boolean
)

data class AffinityItem(
    val key: String,
    val name: String,
    val score: Double,
    val playCount: Int,
    val externalIds: Set<String> = emptySet()
)

data class PiperProfileSummary(
    val totalInteractions: Long,
    val maturity: ProfileMaturity,
    val activeTimeBucket: TimeBucket,
    val topArtists: List<AffinityItem>,
    val topArtistsInCurrentContext: List<AffinityItem>,
    val topAlbums: List<AffinityItem>,
    val topTracks: List<AffinityItem>,
    val topTags: List<AffinityItem>,
    val topGenresAndMoods: List<AffinityItem> = emptyList(),
    val topLanguages: List<AffinityItem> = emptyList(),
    val topEras: List<Int> = emptyList(),
    val likedTrackIds: Set<String>,
    val dislikedTrackIds: Set<String>,
    val blockedArtistKeys: Set<String>,
    val blockedAlbumKeys: Set<String> = emptySet(),
    val recentSearchQueries: List<String>,
    val suggestedDiscoveryQueries: List<String>,
    val secondaryLanguageDiscoveryQuery: String? = null
)

data class PiperAlbumCandidate(
    val id: String,
    val title: String,
    val artists: List<PiperArtist> = emptyList(),
    val releaseYear: Int? = null,
    val language: String? = null
)

data class PiperArtistCandidate(
    val id: String,
    val name: String,
    val language: String? = null
)

data class PiperPlaylistCandidate(
    val id: String,
    val title: String,
    val subtitle: String? = null
)

data class PiperArtistTarget(
    val name: String,
    val browseId: String? = null,
    val language: String? = null
)

data class PiperHomeCandidatePlan(
    val artistTargets: List<PiperArtistTarget>,
    val searchQueries: List<String>,
    val rediscoverTrackIds: List<String>,
    val supplementSeedTrackIds: List<String>
)

data class PiperAlbumCandidatePlan(
    val artistTargets: List<PiperArtistTarget>,
    val searchQueries: List<String>
)

data class PiperArtistCandidatePlan(
    val seedArtistTargets: List<PiperArtistTarget>,
    val searchQueries: List<String>
)

data class PiperRadioCandidatePlan(
    val seedLanguage: String?,
    val artistTargets: List<PiperArtistTarget>,
    val searchQueries: List<String>,
    val profileTrackIds: List<String>
)

enum class PiperLearningPhase {
    OBSERVING_INNERTUBE,
    HYBRID_BLENDING,
    PIPER_CONTROLLED
}

data class PiperTakeoverStatus(
    val phase: PiperLearningPhase,
    val elapsedDays: Int,
    val activeDays: Int,
    val knowledgeScore: Float,
    val piperShare: Double,
    val innertubeShare: Double,
    val useInnertubeForRecommendations: Boolean,
    val allowAutoQueueSuggestions: Boolean,
    val daysRemainingToHybrid: Int,
    val daysRemainingToFullTakeover: Int
)

/** A recent search with everything that does not depend on the candidate precomputed. */
internal class SearchSignal(
    val normalizedQuery: String,
    val tokens: List<String>,
    val albumKey: String?,
    val artistKeys: Set<String>,
    val ageDecay: Double,
    val language: String? = null
)

internal class SeedSignal(
    val artistKeys: Set<String>,
    val albumKey: String?,
    val tagKeys: Set<String>,
    val decade: Int?,
    val language: String? = null
)

/**
 * Everything in a scoring pass that depends only on the profile + request (not on the candidate).
 * Built once per [PiperRecommender.recommend] call instead of once per candidate.
 */
internal class ScoringContext(
    val bucket: TimeBucket,
    val currentSeq: Long,
    val anchorArtists: List<String>,
    val activeQuery: String?,
    val activeQueryTokens: List<String>,
    val searches: List<SearchSignal>,
    val seed: SeedSignal?,
    val establishedLanguages: Set<String>,
    val primaryLanguage: String?
) {
    companion object {
        fun create(
            profile: PiperProfile,
            request: RecommendationRequest,
            config: PiperConfig
        ): ScoringContext {
            val nowMs = request.nowMs
            val seedTrack = request.seedTrack

            val anchors = if (seedTrack != null) {
                seedTrack.artists.mapNotNull { PiperNormalization.artistKey(it, profile.artistsById) }
            } else {
                profile.recentHistory
                    .asReversed()
                    .takeWhile { (nowMs - it.timestampMs) in 0L..config.sessionWindowMs }
                    .filter { it.endReason != PlaybackEndReason.SKIPPED || it.completionRatio >= config.midSkipMaxRatio }
                    .flatMap { it.artistKeys }
                    .distinct()
                    .take(3)
            }

            val activeQuery = request.activeSearchQuery
                ?.takeIf { it.isNotBlank() }
                ?.let(PiperNormalization::normalizeText)
                ?.takeIf { it.isNotEmpty() }

            val searches = profile.recentSearches.asReversed().map { search ->
                SearchSignal(
                    normalizedQuery = search.normalizedQuery,
                    tokens = queryTokens(search.normalizedQuery),
                    albumKey = search.selectedAlbumKey,
                    artistKeys = search.selectedArtistKeys.toSet(),
                    ageDecay = PiperProfileUpdater.decayScore(1.0, search.timestampMs, nowMs, config.searchIntentHalfLifeMs),
                    language = PiperLanguage.inferFromText(search.query)
                        ?: search.selectedTrackId?.let { profile.tracks[it]?.language }
                        ?: search.selectedArtistKeys.firstNotNullOfOrNull { profile.artistLanguages[it] }
                        ?: search.selectedArtistKeys.firstNotNullOfOrNull { key ->
                            profile.artistLanguageCounts[key]?.let { PiperLanguage.dominantArtistLanguage(it) }
                        }
                )
            }

            val seed = seedTrack?.let { s ->
                val seedArtistKeys = s.artists.mapNotNull { PiperNormalization.artistKey(it, profile.artistsById) }
                val seedState = PiperProfileUpdater.resolveTrackState(profile, s)
                val inferredSeedLang = PiperLanguage.inferTrackLanguage(
                    track = s,
                    artistKeys = seedArtistKeys,
                    artistLanguages = profile.artistLanguages,
                    existingTrackLanguage = seedState?.language,
                    artistLanguageCounts = profile.artistLanguageCounts
                ) ?: if (request.mode == RecommendationMode.UP_NEXT_RADIO) {
                    activeQuery?.let(PiperLanguage::inferFromText)
                } else null
                SeedSignal(
                    artistKeys = seedArtistKeys.toSet(),
                    albumKey = s.album?.let { PiperNormalization.albumKey(it, profile.albumsById) },
                    tagKeys = s.allTags.map { PiperNormalization.tagKey(it) }.toSet(),
                    decade = s.releaseYear?.let { (it / 10) * 10 },
                    language = inferredSeedLang
                )
            }

            val languageScores = profile.languages.values
                .mapNotNull { state ->
                    val canonical = PiperLanguage.canonicalizeExplicit(state.displayName)
                        ?: PiperLanguage.canonicalizeExplicit(state.key.removePrefix("lang:"))
                        ?: return@mapNotNull null
                    val eff = PiperRecommender.effectiveEntityAffinity(state, nowMs, profile.totalInteractions, config)
                    if (eff > 0.0 && (eff >= 0.35 || state.playCount >= 2)) canonical to eff else null
                }
                .sortedByDescending { it.second }
            val totalLangScore = languageScores.sumOf { it.second }
            val establishedLanguages = if (totalLangScore > 0.0) {
                languageScores
                    .filterIndexed { idx, (_, score) ->
                        idx == 0 || (score / totalLangScore) >= config.secondaryLanguageMinShare
                    }
                    .map { it.first }
                    .toSet()
            } else {
                emptySet()
            }
            val primaryLanguage = languageScores.firstOrNull()?.first?.takeIf { it in establishedLanguages }

            return ScoringContext(
                bucket = request.timeBucket ?: config.timeBucketAt(nowMs),
                currentSeq = profile.totalInteractions,
                anchorArtists = anchors,
                activeQuery = activeQuery,
                activeQueryTokens = activeQuery?.let(::queryTokens).orEmpty(),
                searches = searches,
                seed = seed,
                establishedLanguages = establishedLanguages,
                primaryLanguage = primaryLanguage
            )
        }

        fun queryTokens(normalizedQuery: String): List<String> =
            normalizedQuery.split(' ').filter { it.length >= 2 }
    }

    fun withSeedLanguage(language: String): ScoringContext =
        if (seed == null || seed.language == language) this
        else ScoringContext(
            bucket = bucket,
            currentSeq = currentSeq,
            anchorArtists = anchorArtists,
            activeQuery = activeQuery,
            activeQueryTokens = activeQueryTokens,
            searches = searches,
            seed = SeedSignal(
                artistKeys = seed.artistKeys,
                albumKey = seed.albumKey,
                tagKeys = seed.tagKeys,
                decade = seed.decade,
                language = language
            ),
            establishedLanguages = establishedLanguages,
            primaryLanguage = primaryLanguage
        )
}

internal object PiperRecommender {

    fun recommend(
        profile: PiperProfile,
        candidates: List<PiperTrack>,
        request: RecommendationRequest,
        config: PiperConfig
    ): List<Recommendation> {
        if (candidates.isEmpty() || request.limit <= 0) return emptyList()

        val excludedIds = buildSet {
            addAll(request.excludeTrackIds)
            if (request.excludeSeedTrack) {
                request.seedTrack?.id?.let(::add)
            }
        }

        val baseCtx = ScoringContext.create(profile, request, config)
        val distinctCandidates = candidates.distinctBy { it.id }
        val ctx = if (request.mode == RecommendationMode.UP_NEXT_RADIO && baseCtx.seed != null && baseCtx.seed.language == null) {
            inferRadioSeedLanguageFromPool(profile, distinctCandidates, baseCtx.seed)
                ?.let { inferredLang -> baseCtx.withSeedLanguage(inferredLang) }
                ?: baseCtx
        } else {
            baseCtx
        }

        val effectiveSeedLang = if (request.mode == RecommendationMode.UP_NEXT_RADIO) ctx.seed?.language else null
        val enforceStrictRadioLanguage = request.mode == RecommendationMode.UP_NEXT_RADIO &&
            config.strictRadioLanguageMatch &&
            effectiveSeedLang != null

        val scoredWithUcb = distinctCandidates
            .asSequence()
            .filter { it.id !in excludedIds }
            .filter { track ->
                val state = PiperProfileUpdater.resolveTrackState(profile, track)
                if (request.excludeDisliked && state?.isDisliked == true) return@filter false
                if (request.excludeBlockedArtists && isAnyArtistBlocked(profile, track)) return@filter false
                if (isAlbumBlocked(profile, track)) return@filter false
                if (enforceStrictRadioLanguage) {
                    val candArtistKeys = track.artists.mapNotNull { PiperNormalization.artistKey(it, profile.artistsById) }
                    val candLang = PiperLanguage.inferTrackLanguage(
                        track = track,
                        artistKeys = candArtistKeys,
                        artistLanguages = profile.artistLanguages,
                        existingTrackLanguage = state?.language,
                        artistLanguageCounts = profile.artistLanguageCounts
                    )
                    if (candLang != null && candLang != effectiveSeedLang) return@filter false
                }
                true
            }
            .map { track -> scoreTrackInternal(profile, track, request, config, ctx) }
            .filter { detail ->
                detail.recommendation.score >= request.minScore &&
                    (request.mode != RecommendationMode.REDISCOVER || RecommendationReason.REDISCOVER in detail.recommendation.reasons)
            }
            .toList()

        val ucbByTrackId = HashMap<String, Double>(scoredWithUcb.size)
        val filtered = ArrayList<Recommendation>(scoredWithUcb.size)
        for (detail in scoredWithUcb) {
            ucbByTrackId[detail.recommendation.track.id] = detail.ucbExplorationScore
            filtered.add(detail.recommendation)
        }

        val ranked = rerankForDiversity(profile, filtered, request.limit, config, request, ctx)
        if (request.mode == RecommendationMode.HOME_MIX &&
            request.includeExplorationSlots &&
            request.limit >= 5 &&
            filtered.size > ranked.size
        ) {
            return injectExplorationSlots(profile, ranked, filtered, ucbByTrackId, request, config, ctx)
        }
        return ranked
    }

    fun extractPreEventFeatures(
        profile: PiperProfile,
        track: PiperTrack,
        nowMs: Long,
        sourceContext: InteractionContext,
        config: PiperConfig
    ): DoubleArray {
        val mode = if (sourceContext == InteractionContext.RADIO_AUTOPLAY) {
            RecommendationMode.UP_NEXT_RADIO
        } else {
            RecommendationMode.HOME_MIX
        }
        val request = RecommendationRequest(mode = mode, nowMs = nowMs)
        val ctx = ScoringContext.create(profile, request, config)
        return scoreTrackInternal(profile, track, request, config, ctx).features
    }

    private class ScoredTrackDetail(
        val recommendation: Recommendation,
        val ucbExplorationScore: Double,
        val features: DoubleArray
    )

    fun scoreTrack(
        profile: PiperProfile,
        track: PiperTrack,
        request: RecommendationRequest,
        config: PiperConfig,
        ctx: ScoringContext = ScoringContext.create(profile, request, config)
    ): Recommendation = scoreTrackInternal(profile, track, request, config, ctx).recommendation

    private fun scoreTrackInternal(
        profile: PiperProfile,
        track: PiperTrack,
        request: RecommendationRequest,
        config: PiperConfig,
        ctx: ScoringContext = ScoringContext.create(profile, request, config)
    ): ScoredTrackDetail {
        val nowMs = request.nowMs
        val currentSeq = ctx.currentSeq
        val bucket = ctx.bucket
        val reasons = linkedSetOf<RecommendationReason>()

        val trackState = PiperProfileUpdater.resolveTrackState(profile, track)
        val artistKeys = track.artists.mapNotNull { PiperNormalization.artistKey(it, profile.artistsById) }
        val artistStates = artistKeys.mapNotNull { profile.artists[it] }
        val albumKey = track.album?.let { PiperNormalization.albumKey(it, profile.albumsById) }
        val albumState = albumKey?.let { profile.albums[it] }
        val tagKeys = track.allTags.map { PiperNormalization.tagKey(it) }
        val tagStates = tagKeys.mapNotNull { profile.tags[it] }
        val trackLanguage = PiperLanguage.inferTrackLanguage(
            track = track,
            artistKeys = artistKeys,
            artistLanguages = profile.artistLanguages,
            existingTrackLanguage = trackState?.language,
            artistLanguageCounts = profile.artistLanguageCounts
        )

        val coOccurrenceScore = computeCoOccurrenceScore(
            profile = profile,
            candidateArtistKeys = artistKeys,
            anchorArtists = ctx.anchorArtists,
            candidateLanguage = trackLanguage,
            seedLanguage = if (request.mode == RecommendationMode.UP_NEXT_RADIO) ctx.seed?.language else null,
            respectLanguageBoundaries = request.mode == RecommendationMode.UP_NEXT_RADIO && config.strictRadioLanguageMatch,
            config = config
        )

        val isolateUnrelated = request.mode == RecommendationMode.UP_NEXT_RADIO &&
            config.radioIsolateUnrelatedHistory &&
            ctx.seed != null
        val sharesArtist = ctx.seed != null && artistKeys.any { it in ctx.seed.artistKeys }
        val sharesAlbum = ctx.seed?.albumKey != null && albumKey == ctx.seed.albumKey
        val sharesTag = ctx.seed != null && ctx.seed.tagKeys.isNotEmpty() && tagKeys.any { it in ctx.seed.tagKeys }
        val matchesSeedLanguage = ctx.seed?.language != null && trackLanguage == ctx.seed.language
        val isLinkedToSeed = sharesArtist || sharesAlbum || sharesTag || matchesSeedLanguage || coOccurrenceScore > 0.0
        val allowPositiveHistory = !isolateUnrelated || isLinkedToSeed

        var totalScore = 0.0
        var markedScore = 0.0
        val breakdown = linkedMapOf<ScoreComponent, Double>()
        fun mark(component: ScoreComponent) {
            val delta = totalScore - markedScore
            if (delta != 0.0) breakdown[component] = delta
            markedScore = totalScore
        }

        // 1. Track-level history & explicit likes/dislikes
        var blendedTrackScore = 0.0
        var fatiguePenalty = 0.0
        if (trackState != null) {
            blendedTrackScore = effectiveTrackAffinity(trackState, nowMs, currentSeq, config)
            if (allowPositiveHistory || blendedTrackScore < 0.0) {
                totalScore += blendedTrackScore * config.trackScoreWeight
            }

            if (trackState.isLiked && allowPositiveHistory) {
                if (trackState.consecutiveSkipCount < config.likeDecayAfterConsecutiveSkips) {
                    totalScore += config.likedTrackRecommendBoost
                    reasons += RecommendationReason.LIKED_TRACK
                } else {
                    totalScore += config.likedTrackRecommendBoost * 0.20
                }
            }
            if (trackState.isDisliked) {
                totalScore += config.dislikeTrackPenalty * 2.0
            }
            if (allowPositiveHistory && trackState.repeatCount > 0 && !trackState.isDisliked && trackState.consecutiveSkipCount == 0) {
                reasons += RecommendationReason.REPEATED_TRACK
            }
            if (allowPositiveHistory && trackState.completionCount >= 2 && trackState.consecutiveSkipCount == 0) {
                reasons += RecommendationReason.COMPLETED_OFTEN
            }
            mark(ScoreComponent.TRACK)

            // Impression fatigue for repeatedly ignored recommendations
            if (trackState.ignoredImpressionCount > 0 && trackState.lastRecommendedAtMs != null) {
                val factor = PiperProfileUpdater.decayScore(
                    1.0, trackState.lastRecommendedAtMs, nowMs, config.impressionFatigueHalfLifeMs
                )
                val effectiveMisses = trackState.ignoredImpressionCount * factor
                fatiguePenalty = (effectiveMisses * config.impressionFatiguePenaltyPerMiss)
                    .coerceAtMost(config.maxImpressionFatiguePenalty)
                totalScore -= fatiguePenalty
                mark(ScoreComponent.FATIGUE)
            }
        }

        // 2. Artist affinity (long-term + fast-adapting short-term habit)
        val artistBlendedScores = artistStates.map { effectiveEntityAffinity(it, nowMs, currentSeq, config) }
        val artistShortTermScores = artistStates.map { state ->
            PiperProfileUpdater.decayScore(
                state.shortTermScore, state.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
                state.lastInteractionSeq, currentSeq, config.shortTermInteractionHalfLife
            )
        }
        val combinedArtistScore = if (artistBlendedScores.isNotEmpty()) {
            val aggregate = 0.7 * artistBlendedScores.max() + 0.3 * artistBlendedScores.average()
            // The first-listed artist is the headliner; features shouldn't drown it out.
            val primaryState = artistKeys.firstOrNull()?.let { profile.artists[it] }
            if (primaryState != null) {
                val primary = effectiveEntityAffinity(primaryState, nowMs, currentSeq, config)
                config.primaryArtistBlend * primary + (1.0 - config.primaryArtistBlend) * aggregate
            } else {
                aggregate
            }
        } else 0.0

        if (combinedArtistScore != 0.0 && (allowPositiveHistory || combinedArtistScore < 0.0)) {
            totalScore += combinedArtistScore * config.artistScoreWeight
            if (allowPositiveHistory && combinedArtistScore >= 0.45) {
                reasons += RecommendationReason.FAVORITE_ARTIST
            }
        }
        if (allowPositiveHistory && artistShortTermScores.any { it >= 0.65 }) {
            reasons += RecommendationReason.RECENT_HABIT
        }
        val followedStates = artistStates.filter { it.isFollowed && !it.isBlocked }
        if (allowPositiveHistory && followedStates.isNotEmpty()) {
            val hasActiveFollow = followedStates.any { it.consecutiveSkipCount < config.likeDecayAfterConsecutiveSkips }
            val boost = if (hasActiveFollow) config.followedArtistRecommendBoost else config.followedArtistRecommendBoost * 0.20
            totalScore += boost
            reasons += RecommendationReason.FOLLOWED_ARTIST
            reasons += RecommendationReason.FAVORITE_ARTIST
        }
        if (artistStates.any { it.isBlocked }) {
            totalScore += config.blockArtistPenalty * 2.0
        }
        mark(ScoreComponent.ARTIST)

        // 3. Album affinity
        if (albumState?.isBlocked == true) {
            totalScore += config.blockAlbumPenalty * 2.0
        }
        val blendedAlbumScore = if (albumState != null) {
            effectiveEntityAffinity(albumState, nowMs, currentSeq, config)
        } else 0.0
        if (blendedAlbumScore != 0.0 && (allowPositiveHistory || blendedAlbumScore < 0.0)) {
            totalScore += blendedAlbumScore * config.albumScoreWeight
            if (allowPositiveHistory && blendedAlbumScore >= 0.40) {
                reasons += RecommendationReason.FAVORITE_ALBUM
            }
        }
        mark(ScoreComponent.ALBUM)

        // 4. Tag / genre affinity
        val blendedTagScores = tagStates.map { effectiveEntityAffinity(it, nowMs, currentSeq, config) }
        val meanTagScore = if (blendedTagScores.isNotEmpty()) blendedTagScores.average() else 0.0
        if (blendedTagScores.isNotEmpty()) {
            if (allowPositiveHistory || meanTagScore < 0.0) {
                totalScore += meanTagScore * config.tagScoreWeight
                if (allowPositiveHistory && meanTagScore >= 0.35) {
                    reasons += RecommendationReason.MATCHING_TAG
                }
            }
        }
        mark(ScoreComponent.TAG)

        // 4b. Language affinity & active seed language continuity
        val languageKey = trackLanguage?.let(PiperLanguage::languageKey)
        val languageState = languageKey?.let { profile.languages[it] }
        val blendedLanguageScore = if (languageState != null) {
            effectiveEntityAffinity(languageState, nowMs, currentSeq, config)
        } else 0.0
        val ctxLanguageScore = if (languageKey != null) {
            (profile.contextLanguageAffinity[bucket]?.get(languageKey) ?: 0.0) * config.contextLanguageScoreWeight
        } else 0.0

        val isRadioLangMismatch = request.mode == RecommendationMode.UP_NEXT_RADIO &&
            ctx.seed?.language != null &&
            trackLanguage != null &&
            trackLanguage != ctx.seed.language

        val allowPositiveLanguageScore = if (request.mode == RecommendationMode.UP_NEXT_RADIO) {
            matchesSeedLanguage
        } else {
            true
        }

        if (blendedLanguageScore != 0.0 && (allowPositiveLanguageScore || blendedLanguageScore < 0.0)) {
            totalScore += blendedLanguageScore * config.languageScoreWeight
        }
        if (ctxLanguageScore != 0.0 && (allowPositiveLanguageScore || ctxLanguageScore < 0.0)) {
            totalScore += ctxLanguageScore
        }
        if (matchesSeedLanguage) {
            val seedLangMult = if (request.mode == RecommendationMode.UP_NEXT_RADIO) 2.0 else 1.0
            totalScore += config.seedLanguageMatchBonus * seedLangMult
        } else if (isRadioLangMismatch) {
            totalScore -= config.seedLanguageMatchBonus * 4.5
        }
        if (trackLanguage != null && (
                (request.mode != RecommendationMode.UP_NEXT_RADIO && blendedLanguageScore >= 0.35) ||
                (matchesSeedLanguage && request.mode == RecommendationMode.UP_NEXT_RADIO)
            )
        ) {
            reasons += RecommendationReason.LANGUAGE_MATCH
        }
        mark(ScoreComponent.LANGUAGE)

        // 5. Era / decade affinity
        val decade = track.releaseYear?.takeIf { it in 1900..2100 }?.let { (it / 10) * 10 }
        val eraScore = decade?.let { profile.eraAffinity[it] } ?: 0.0
        if (eraScore != 0.0 && (allowPositiveHistory || eraScore < 0.0)) {
            totalScore += eraScore * config.eraScoreWeight
            if (allowPositiveHistory && eraScore >= 0.5) {
                reasons += RecommendationReason.DECADE_MATCH
            }
        }
        mark(ScoreComponent.ERA)

        // 6. Time-of-day contextual habit
        val contextScore = computeContextScore(profile, bucket, artistKeys, tagKeys, config)
        if (contextScore != 0.0 && (allowPositiveHistory || contextScore < 0.0)) {
            totalScore += contextScore
            if (allowPositiveHistory && contextScore >= 0.30) {
                reasons += RecommendationReason.CONTEXT_MATCH
            }
        }
        mark(ScoreComponent.CONTEXT)

        // 7. Session co-occurrence / flow (bridges artists even with zero genre/album metadata)
        val flowMultiplier = if (request.mode == RecommendationMode.UP_NEXT_RADIO) 1.5 else 1.0
        if (coOccurrenceScore > 0.0) {
            totalScore += coOccurrenceScore * flowMultiplier
            reasons += RecommendationReason.SESSION_FLOW
        }
        mark(ScoreComponent.SESSION_FLOW)

        // 8. Search intent alignment
        val searchBonus = computeSearchIntentBonus(
            track = track,
            trackArtistKeys = artistKeys.toSet(),
            trackAlbumKey = albumKey,
            ctx = ctx,
            config = config,
            isolateUnrelated = isolateUnrelated,
            isLinkedToSeed = isLinkedToSeed
        )
        if (searchBonus > 0.0) {
            totalScore += searchBonus
            reasons += RecommendationReason.SEARCHED_INTENT
        }
        mark(ScoreComponent.SEARCH_INTENT)

        // 9. Seed track similarity
        val seedBonus = if (ctx.seed != null) {
            computeSeedSimilarityBonus(ctx.seed, track, artistKeys.toSet(), albumKey, config)
        } else 0.0
        if (seedBonus > 0.0) {
            val seedMult = if (request.mode == RecommendationMode.UP_NEXT_RADIO) 1.5 else 1.0
            totalScore += seedBonus * seedMult
            reasons += RecommendationReason.SIMILAR_TO_SEED
        }
        mark(ScoreComponent.SEED_SIMILARITY)

        // 10. Mode-specific adjustments (Fresh Discovery vs Rediscover)
        val isUnheard = trackState == null || trackState.playCount == 0
        when (request.mode) {
            RecommendationMode.HOME_MIX,
            RecommendationMode.UP_NEXT_RADIO -> {
                if (allowPositiveHistory && isUnheard && (combinedArtistScore >= 0.5 || artistStates.any { it.isFollowed && !it.isBlocked } || blendedAlbumScore >= 0.5 || blendedTagScores.any { it >= 0.5 } || coOccurrenceScore >= 0.4)) {
                    totalScore += config.novelFavoriteArtistBonus
                    reasons += RecommendationReason.FRESH_DISCOVERY
                }
            }

            RecommendationMode.REDISCOVER -> {
                val lastPlayed = trackState?.lastPlayedAtMs
                val ageMs = if (lastPlayed != null) nowMs - lastPlayed else -1L
                if (trackState != null && trackState.playCount > 0 &&
                    ageMs >= config.rediscoverMinAgeMs &&
                    trackState.affinityScore > config.rediscoverMinAffinity
                ) {
                    totalScore += config.rediscoverBonusBase + (trackState.affinityScore * config.rediscoverAffinityFactor)
                    reasons += RecommendationReason.REDISCOVER
                } else {
                    totalScore -= config.rediscoverMismatchPenalty
                }
            }
        }
        mark(ScoreComponent.MODE)

        // 10b. Tiny ML: Latent 12-D taste embeddings + 2-layer neural preference ranker
        val seedTrack = request.seedTrack
        val seedArtistKeys = seedTrack?.artists
            ?.mapNotNull { PiperNormalization.artistKey(it, profile.artistsById) }
            .orEmpty()
        val seedTagKeys = seedTrack?.allTags
            ?.map { PiperNormalization.tagKey(it) }
            .orEmpty()
        val extraction = PiperTinyMl.extractFeatures(
            state = profile.tinyMl,
            inputs = PiperTinyMl.FeatureInputs(
                track = track,
                trackState = trackState,
                artistKeys = artistKeys,
                artistStates = artistStates,
                albumState = albumState,
                tagKeys = tagKeys,
                bucket = bucket,
                nowMs = nowMs,
                isRadioMode = request.mode == RecommendationMode.UP_NEXT_RADIO,
                allowGlobalHistory = allowPositiveHistory && !isRadioLangMismatch,
                blendedTrackScore = blendedTrackScore,
                combinedArtistScore = combinedArtistScore,
                maxArtistShortTerm = artistShortTermScores.maxOrNull() ?: 0.0,
                blendedAlbumScore = blendedAlbumScore,
                meanTagScore = meanTagScore,
                blendedLanguageScore = blendedLanguageScore,
                eraScore = eraScore,
                contextScore = contextScore,
                coOccurrenceScore = coOccurrenceScore,
                searchBonus = searchBonus,
                seedBonus = seedBonus,
                fatiguePenalty = fatiguePenalty,
                trackLanguage = trackLanguage,
                seedTrack = seedTrack,
                seedArtistKeys = seedArtistKeys,
                seedTagKeys = seedTagKeys,
                seedLanguage = ctx.seed?.language
            ),
            config = config
        )
        val mlPrediction = PiperTinyMl.predict(profile.tinyMl, extraction.features, config)
        val mlBlockedOrNegative = trackState?.isDisliked == true ||
            artistStates.any { it.isBlocked } ||
            albumState?.isBlocked == true ||
            isRadioLangMismatch

        if (config.tinyMl.enabled) {
            val latentMaturity = (profile.tinyMl.embeddingUpdates / 12.0).coerceIn(0.0, 1.0)
            if (latentMaturity > 0.0) {
                var latentScore = extraction.latentSimilarity * config.tinyMl.latentTasteWeight * latentMaturity
                if ((!allowPositiveHistory || mlBlockedOrNegative) && latentScore > 0.0) {
                    latentScore = 0.0
                }
                if (latentScore != 0.0) {
                    totalScore += latentScore
                    if (allowPositiveHistory && !mlBlockedOrNegative && extraction.latentSimilarity >= 0.42 && latentMaturity >= 0.5) {
                        reasons += RecommendationReason.TASTE_MATCH
                    }
                }
            }
            mark(ScoreComponent.LATENT_TASTE)

            val mlMaturity = (profile.tinyMl.trainedSamples / 20.0).coerceIn(0.0, 1.0)
            if (mlMaturity > 0.0) {
                val centeredPref = (mlPrediction.probability - 0.5) * 2.0
                var neuralDelta = (centeredPref * config.tinyMl.neuralRankerWeight + mlPrediction.mlpResidual * 0.75) * mlMaturity
                if ((!allowPositiveHistory || mlBlockedOrNegative) && neuralDelta > 0.0) {
                    neuralDelta = 0.0
                }
                if (neuralDelta != 0.0) {
                    totalScore += neuralDelta
                }
            }
            mark(ScoreComponent.NEURAL_ML)
        }

        // 11. Cooldown & suggest-less penalties
        if (trackState != null) {
            val lastSkipped = trackState.lastSkippedAtMs
            if (lastSkipped != null && (nowMs - lastSkipped) in 0L..config.recentSkipCooldownMs) {
                totalScore -= config.recentSkipCooldownPenalty
            }
            val lastPlayed = trackState.lastPlayedAtMs
            if (!request.allowRecentlyPlayed &&
                request.mode != RecommendationMode.REDISCOVER &&
                lastPlayed != null &&
                (nowMs - lastPlayed) in 0L..config.recentPlayCooldownMs
            ) {
                totalScore -= config.recentPlayCooldownPenalty
            }
            if (isSuggestLessActive(trackState.suggestLessUntilMs, nowMs)) {
                totalScore -= config.suggestLessPenalty * 1.5
            }
        }
        if (artistStates.any { isSuggestLessActive(it.suggestLessUntilMs, nowMs) }) {
            totalScore -= config.suggestLessPenalty
        }
        if (albumState != null && isSuggestLessActive(albumState.suggestLessUntilMs, nowMs)) {
            totalScore -= config.suggestLessPenalty * 0.8
        }
        mark(ScoreComponent.COOLDOWN)

        val heuristicConf = sigmoid(totalScore)
        val mlMaturityForConf = if (config.tinyMl.enabled) (profile.tinyMl.trainedSamples / 20.0).coerceIn(0.0, 1.0) else 0.0
        val confidence = if (mlMaturityForConf > 0.0 && !mlBlockedOrNegative && allowPositiveHistory) {
            ((1.0 - 0.5 * mlMaturityForConf) * heuristicConf + (0.5 * mlMaturityForConf) * mlPrediction.probability)
                .coerceIn(0.0, 1.0)
        } else {
            heuristicConf
        }

        val ucbScore = totalScore + config.tinyMl.ucbExplorationAlpha * mlPrediction.ucbUncertainty
        return ScoredTrackDetail(
            recommendation = Recommendation(
                track = track,
                score = totalScore,
                confidence = confidence,
                reasons = reasons.toList(),
                breakdown = breakdown
            ),
            ucbExplorationScore = ucbScore,
            features = extraction.features
        )
    }

    fun maturityForInteractions(totalInteractions: Long): ProfileMaturity = when {
        totalInteractions < 5L -> ProfileMaturity.COLD_START
        totalInteractions < 25L -> ProfileMaturity.WARMING_UP
        else -> ProfileMaturity.PERSONALIZED
    }

    fun summarizeProfile(
        profile: PiperProfile,
        limit: Int,
        nowMs: Long,
        config: PiperConfig
    ): PiperProfileSummary {
        val currentSeq = profile.totalInteractions
        val bucket = config.timeBucketAt(nowMs)
        val maturity = maturityForInteractions(currentSeq)

        val topArtists = profile.artists.values
            .filter { !it.isBlocked }
            .map { state ->
                val base = effectiveEntityAffinity(state, nowMs, currentSeq, config)
                val boosted = if (state.isFollowed && state.consecutiveSkipCount < config.likeDecayAfterConsecutiveSkips) {
                    base + config.followedArtistRecommendBoost
                } else base
                AffinityItem(
                    key = state.key,
                    name = state.displayName,
                    score = boosted,
                    playCount = state.playCount,
                    externalIds = state.externalIds
                )
            }
            .filter { it.score > 0.0 }
            .sortedByDescending { it.score }
            .take(limit)

        val contextMap = profile.contextArtistAffinity[bucket].orEmpty()
        val topArtistsInContext = contextMap.entries
            .mapNotNull { (key, ctxScore) ->
                val state = profile.artists[key]?.takeIf { !it.isBlocked } ?: return@mapNotNull null
                if (ctxScore <= 0.0) return@mapNotNull null
                AffinityItem(
                    key = state.key,
                    name = state.displayName,
                    score = ctxScore,
                    playCount = state.playCount,
                    externalIds = state.externalIds
                )
            }
            .sortedByDescending { it.score }
            .take(limit)

        val topAlbums = profile.albums.values
            .map { state ->
                AffinityItem(
                    key = state.key,
                    name = state.displayName,
                    score = effectiveEntityAffinity(state, nowMs, currentSeq, config),
                    playCount = state.playCount,
                    externalIds = state.externalIds
                )
            }
            .filter { it.score > 0.0 }
            .sortedByDescending { it.score }
            .take(limit)

        val topTracks = profile.tracks.values
            .filter { !it.isDisliked }
            .map { state ->
                val base = effectiveTrackAffinity(state, nowMs, currentSeq, config)
                val boosted = if (state.isLiked && state.consecutiveSkipCount < config.likeDecayAfterConsecutiveSkips) {
                    base + config.likedTrackRecommendBoost
                } else base
                AffinityItem(state.trackId, state.title, boosted, state.playCount)
            }
            .filter { it.score > 0.0 }
            .sortedByDescending { it.score }
            .take(limit)

        val topTags = profile.tags.values
            .map { state ->
                AffinityItem(
                    key = state.key,
                    name = state.displayName,
                    score = effectiveEntityAffinity(state, nowMs, currentSeq, config),
                    playCount = state.playCount
                )
            }
            .filter { it.score > 0.0 }
            .sortedByDescending { it.score }
            .take(limit)

        val topLanguages = profile.languages.values
            .map { state ->
                AffinityItem(
                    key = state.key,
                    name = state.displayName,
                    score = effectiveEntityAffinity(state, nowMs, currentSeq, config),
                    playCount = state.playCount
                )
            }
            .filter { it.score > 0.0 }
            .sortedByDescending { it.score }
            .take(limit)

        val secondaryLang = topLanguages.getOrNull(1)?.let {
            PiperLanguage.canonicalizeExplicit(it.name)
        }
        val secondaryLangArtist = if (secondaryLang != null) {
            profile.artists.values
                .asSequence()
                .filter { !it.isBlocked && profile.artistLanguages[it.key] == secondaryLang }
                .map { state -> state.displayName to effectiveEntityAffinity(state, nowMs, currentSeq, config) }
                .filter { it.second > 0.0 }
                .maxByOrNull { it.second }
                ?.first
        } else null

        val likedIds = profile.tracks.values.asSequence().filter { it.isLiked }.map { it.trackId }.toSet()
        val dislikedIds = profile.tracks.values.asSequence().filter { it.isDisliked }.map { it.trackId }.toSet()
        val blockedArtists = profile.artists.values.asSequence().filter { it.isBlocked }.map { it.key }.toSet()
        val recentQueries = profile.recentSearches
            .asReversed()
            .distinctBy { it.normalizedQuery }
            .map { it.query }
            .take(limit)

        val frequentRecentQueries = profile.recentSearches
            .groupBy { it.normalizedQuery }
            .values
            .sortedByDescending { group ->
                val latest = group.maxOf { it.timestampMs }
                group.size * 1_000_000_000L + (latest / 1_000L)
            }
            .map { it.last().query }
            .take(limit)

        val secondaryLangDiscovery = secondaryLangArtist
            ?: topLanguages.getOrNull(1)?.let { "${it.name} songs" }

        val discoveryQueries = buildList {
            topArtistsInContext.take(2).forEach { add(it.name) }
            frequentRecentQueries.take(2).forEach { add(it) }
            topArtists.take(3).forEach { add(it.name) }
            secondaryLangDiscovery?.let(::add)
            topAlbums.take(2).forEach { add(it.name) }
            recentQueries.take(2).forEach { add(it) }
            topTags.take(2).forEach { add(it.name) }
        }.distinctBy { PiperNormalization.normalizeText(it) }.take(limit)

        val blockedAlbums = profile.albums.values.asSequence().filter { it.isBlocked }.map { it.key }.toSet()
        val topEras = profile.eraAffinity.entries
            .asSequence()
            .filter { it.value > 0.0 }
            .sortedByDescending { it.value }
            .take(3)
            .map { it.key }
            .toList()

        val topGenresAndMoods = profile.tags.values
            .asSequence()
            .filter { !PiperLanguage.isLanguageTag(it.displayName) }
            .map { state ->
                AffinityItem(
                    key = state.key,
                    name = state.displayName,
                    score = effectiveEntityAffinity(state, nowMs, currentSeq, config),
                    playCount = state.playCount
                )
            }
            .filter { it.score > 0.0 }
            .sortedByDescending { it.score }
            .take(limit)
            .toList()

        return PiperProfileSummary(
            totalInteractions = profile.totalInteractions,
            maturity = maturity,
            activeTimeBucket = bucket,
            topArtists = topArtists,
            topArtistsInCurrentContext = topArtistsInContext,
            topAlbums = topAlbums,
            topTracks = topTracks,
            topTags = topTags,
            topGenresAndMoods = topGenresAndMoods,
            topLanguages = topLanguages,
            topEras = topEras,
            likedTrackIds = likedIds,
            dislikedTrackIds = dislikedIds,
            blockedArtistKeys = blockedArtists,
            blockedAlbumKeys = blockedAlbums,
            recentSearchQueries = recentQueries,
            suggestedDiscoveryQueries = discoveryQueries,
            secondaryLanguageDiscoveryQuery = secondaryLangDiscovery
        )
    }

    fun assessUserKnowledge(
        profile: PiperProfile,
        nowMs: Long = System.currentTimeMillis(),
        config: PiperConfig = PiperConfig()
    ): UserKnowledgeAssessment {
        val currentSeq = profile.totalInteractions

        // 1. Artist taste breadth & affinity strength (not raw play count)
        val positiveArtistScores = profile.artists.values
            .asSequence()
            .filter { !it.isBlocked }
            .mapNotNull { state ->
                val affinity = effectiveEntityAffinity(state, nowMs, currentSeq, config)
                val effective = if (state.isFollowed) maxOf(affinity, 1.5) else affinity
                effective.takeIf { it > 0.35 }
            }
            .sortedDescending()
            .toList()

        if (positiveArtistScores.isEmpty() && profile.tracks.values.none { !it.isDisliked && it.completionCount > 0 }) {
            return UserKnowledgeAssessment(
                score = 0f,
                level = KnowledgeLevel.DISCOVERING,
                knowsUser = false
            )
        }

        val artistCountScore = (positiveArtistScores.size / 6.0).coerceIn(0.0, 1.0)
        val artistStrengthScore = (positiveArtistScores.take(5).sum() / 12.0).coerceIn(0.0, 1.0)
        val artistScore = (artistCountScore * 0.55) + (artistStrengthScore * 0.45)

        // 2. Explicit & high-confidence anchors (likes, follows, repeats, playlist adds, searches)
        val likedTracks = profile.tracks.values.count { !it.isDisliked && it.isLiked }
        val followedArtists = profile.artists.values.count { !it.isBlocked && it.isFollowed }
        val repeatedTracks = profile.tracks.values.count {
            !it.isDisliked && it.repeatCount > 0 && effectiveTrackAffinity(it, nowMs, currentSeq, config) > 0.0
        }
        val playlistAdds = profile.tracks.values.count { !it.isDisliked && it.addedToPlaylistCount > 0 }
        val meaningfulSearches = profile.recentSearches.count { it.query.isNotBlank() }

        val anchorPoints =
            (likedTracks * 1.0) +
                (followedArtists * 1.5) +
                (repeatedTracks * 1.2) +
                (playlistAdds * 1.0) +
                (meaningfulSearches * 0.6)
        val anchorScore = (anchorPoints / 8.0).coerceIn(0.0, 1.0)

        // 3. Genre, mood, language & era clarity
        val positiveTags = profile.tags.values.count {
            effectiveEntityAffinity(it, nowMs, currentSeq, config) > 0.25
        }
        val positiveLanguages = profile.languages.values.count {
            effectiveEntityAffinity(it, nowMs, currentSeq, config) > 0.30
        }
        val positiveEras = profile.eraAffinity.values.count { it > 0.30 }
        val styleScore =
            ((positiveTags / 6.0).coerceIn(0.0, 1.0) * 0.55) +
                ((positiveLanguages / 1.5).coerceIn(0.0, 1.0) * 0.25) +
                ((positiveEras / 2.0).coerceIn(0.0, 1.0) * 0.20)

        // 4. Listening depth & completion quality
        var qualifiedListenedMs = 0L
        var completedTracks = 0
        var earlySkipTracks = 0
        for (state in profile.tracks.values) {
            if (state.isDisliked) continue
            val affinity = effectiveTrackAffinity(state, nowMs, currentSeq, config)
            if (state.completionCount > 0 || affinity > 0.0) {
                qualifiedListenedMs += state.totalListenedMs
            }
            if (state.completionCount > 0 && affinity > 0.0) {
                completedTracks++
            }
            if (state.earlySkipCount > 0 && state.completionCount == 0) {
                earlySkipTracks++
            }
        }
        val durationScore = (qualifiedListenedMs / (60.0 * 60.0 * 1000.0)).coerceIn(0.0, 1.0)
        val completionQuality = if (completedTracks == 0 && earlySkipTracks == 0) {
            0.0
        } else {
            (completedTracks.toDouble() / (completedTracks + (earlySkipTracks * 0.5))).coerceIn(0.0, 1.0)
        }
        val engagementScore = (durationScore * 0.65) + (completionQuality * 0.35)

        // 5. Session flow & time-of-day context connections
        val coOccurrenceSources = profile.artistCoOccurrence.count { (_, targets) ->
            targets.values.any { it >= 1.0 }
        }
        val activeTimeBuckets = profile.contextArtistAffinity.count { (_, map) ->
            map.values.any { it > 0.3 }
        }
        val contextScore =
            ((coOccurrenceSources / 5.0).coerceIn(0.0, 1.0) * 0.65) +
                ((activeTimeBuckets / 2.0).coerceIn(0.0, 1.0) * 0.35)

        val rawScore = (
            (artistScore * 0.28) +
                (anchorScore * 0.22) +
                (styleScore * 0.20) +
                (engagementScore * 0.18) +
                (contextScore * 0.12)
            ).toFloat().coerceIn(0f, 1f)

        val hasPositiveArtist = positiveArtistScores.isNotEmpty()
        val knowsUser = hasPositiveArtist && rawScore >= 0.70f
        val level = when {
            knowsUser -> KnowledgeLevel.ESTABLISHED
            rawScore >= 0.45f -> KnowledgeLevel.FAMILIAR
            rawScore >= 0.20f -> KnowledgeLevel.LEARNING
            else -> KnowledgeLevel.DISCOVERING
        }

        return UserKnowledgeAssessment(
            score = rawScore,
            level = level,
            knowsUser = knowsUser
        )
    }

    fun hasEnoughDataForCandidateGeneration(
        profile: PiperProfile,
        nowMs: Long,
        config: PiperConfig
    ): Boolean {
        val assessment = assessUserKnowledge(profile, nowMs, config)
        if (assessment.knowsUser) return true
        if (maturityForInteractions(profile.totalInteractions) != ProfileMaturity.PERSONALIZED) {
            return false
        }
        val hasPositiveArtist = profile.artists.values.any { state ->
            !state.isBlocked && (state.isFollowed || effectiveEntityAffinity(state, nowMs, profile.totalInteractions, config) > 0.3)
        }
        return hasPositiveArtist && assessment.score >= 0.35f
    }

    fun recommendHeavyRotationTrackIds(
        profile: PiperProfile,
        limit: Int = 20,
        nowMs: Long = System.currentTimeMillis(),
        config: PiperConfig = PiperConfig()
    ): List<String> {
        if (limit <= 0 || !hasEnoughDataForCandidateGeneration(profile, nowMs, config)) {
            return emptyList()
        }
        val currentSeq = profile.totalInteractions
        return profile.tracks.values
            .asSequence()
            .filter { state ->
                if (state.isDisliked) return@filter false
                if (isSuggestLessActive(state.suggestLessUntilMs, nowMs)) return@filter false
                if (state.artistKeys.any { profile.artists[it]?.let { a -> a.isBlocked || isSuggestLessActive(a.suggestLessUntilMs, nowMs) } == true }) return@filter false
                if (state.albumKey != null && profile.albums[state.albumKey]?.let { al -> al.isBlocked || isSuggestLessActive(al.suggestLessUntilMs, nowMs) } == true) return@filter false
                val hasFrequencyOrRepeat = state.repeatCount >= 1 ||
                    state.completionCount >= 2 ||
                    state.playCount >= 3
                if (!hasFrequencyOrRepeat) return@filter false
                effectiveTrackAffinity(state, nowMs, currentSeq, config) > 0.0
            }
            .sortedByDescending { state ->
                val decayedAffinity = effectiveTrackAffinity(state, nowMs, currentSeq, config)
                (state.repeatCount * 3.0) +
                    (state.completionCount * 1.5) +
                    state.playCount +
                    (decayedAffinity * 0.5) +
                    (state.shortTermScore * 0.5) +
                    if (state.isLiked) 1.5 else 0.0
            }
            .take(limit)
            .map { it.trackId }
            .toList()
    }

    fun assessTakeoverStatus(
        profile: PiperProfile,
        nowMs: Long = System.currentTimeMillis(),
        config: PiperConfig = PiperConfig()
    ): PiperTakeoverStatus {
        val timeline = profile.learningTimeline
        val startMs = timeline.learningStartedAtMs.takeIf { it > 0L }
            ?: profile.createdAtMs.takeIf { it > 0L }
            ?: nowMs
        val elapsedDays = ((nowMs - startMs).coerceAtLeast(0L) / 86_400_000L).toInt()
        val activeDays = timeline.activeDayEpochs.size
        val knowledge = assessUserKnowledge(profile, nowMs, config)

        val canBlend = elapsedDays >= config.minLearningDays &&
            activeDays >= config.minLearningActiveDays &&
            knowledge.score >= config.minLearningKnowledgeScore.toFloat()

        val canFullTakeover = canBlend &&
            elapsedDays >= config.fullTakeoverDays &&
            activeDays >= config.fullTakeoverActiveDays &&
            knowledge.score >= config.fullTakeoverKnowledgeScore.toFloat()

        val phase = when {
            canFullTakeover -> PiperLearningPhase.PIPER_CONTROLLED
            canBlend -> PiperLearningPhase.HYBRID_BLENDING
            else -> PiperLearningPhase.OBSERVING_INNERTUBE
        }

        val piperShare = when (phase) {
            PiperLearningPhase.OBSERVING_INNERTUBE -> 0.0
            PiperLearningPhase.PIPER_CONTROLLED -> 1.0
            PiperLearningPhase.HYBRID_BLENDING -> {
                val span = (config.fullTakeoverDays - config.minLearningDays).coerceAtLeast(1).toDouble()
                val progress = ((elapsedDays - config.minLearningDays).toDouble() / span).coerceIn(0.0, 1.0)
                (0.25 + 0.65 * progress).coerceIn(0.25, 0.90)
            }
        }

        val daysRemainingToHybrid = if (phase == PiperLearningPhase.OBSERVING_INNERTUBE) {
            (config.minLearningDays - elapsedDays).coerceAtLeast(0)
        } else 0

        val daysRemainingToFullTakeover = if (phase != PiperLearningPhase.PIPER_CONTROLLED) {
            (config.fullTakeoverDays - elapsedDays).coerceAtLeast(0)
        } else 0

        return PiperTakeoverStatus(
            phase = phase,
            elapsedDays = elapsedDays,
            activeDays = activeDays,
            knowledgeScore = knowledge.score,
            piperShare = piperShare,
            innertubeShare = (1.0 - piperShare).coerceIn(0.0, 1.0),
            useInnertubeForRecommendations = phase != PiperLearningPhase.PIPER_CONTROLLED,
            allowAutoQueueSuggestions = phase != PiperLearningPhase.OBSERVING_INNERTUBE,
            daysRemainingToHybrid = daysRemainingToHybrid,
            daysRemainingToFullTakeover = daysRemainingToFullTakeover
        )
    }

    fun selectQueueSuggestionTrackIds(
        profile: PiperProfile,
        seedTrack: PiperTrack? = null,
        excludeTrackIds: Set<String> = emptySet(),
        limit: Int = 1,
        nowMs: Long = System.currentTimeMillis(),
        config: PiperConfig = PiperConfig()
    ): List<String> {
        if (limit <= 0) return emptyList()
        val takeover = assessTakeoverStatus(profile, nowMs, config)
        if (!takeover.allowAutoQueueSuggestions) return emptyList()

        val seedArtistKeys = seedTrack?.artists
            ?.mapNotNull { PiperNormalization.artistKey(it, profile.artistsById) }
            .orEmpty()
        val seedState = seedTrack?.let { PiperProfileUpdater.resolveTrackState(profile, it) }
        val seedLang = seedTrack?.let {
            PiperLanguage.inferTrackLanguage(
                track = it,
                artistKeys = seedArtistKeys,
                artistLanguages = profile.artistLanguages,
                existingTrackLanguage = seedState?.language,
                artistLanguageCounts = profile.artistLanguageCounts
            )
        }

        val candidateTracks = profile.tracks.values
            .asSequence()
            .filter { state ->
                if (state.trackId in excludeTrackIds || state.trackId == seedTrack?.id) return@filter false
                if (state.isDisliked) return@filter false
                if (isSuggestLessActive(state.suggestLessUntilMs, nowMs)) return@filter false
                if (state.artistKeys.any { profile.artists[it]?.let { a -> a.isBlocked || isSuggestLessActive(a.suggestLessUntilMs, nowMs) } == true }) return@filter false
                if (state.albumKey != null && profile.albums[state.albumKey]?.let { al -> al.isBlocked || isSuggestLessActive(al.suggestLessUntilMs, nowMs) } == true) return@filter false
                val lastPlayed = state.lastPlayedAtMs
                if (lastPlayed != null && (nowMs - lastPlayed) in 0L..config.recentPlayCooldownMs) return@filter false
                val lastSkipped = state.lastSkippedAtMs
                if (lastSkipped != null && (nowMs - lastSkipped) in 0L..config.recentSkipCooldownMs) return@filter false
                if (config.strictRadioLanguageMatch && seedLang != null && state.language != null && state.language != seedLang) {
                    return@filter false
                }
                true
            }
            .map { state ->
                PiperTrack(
                    id = state.trackId,
                    title = state.title,
                    artists = state.artistKeys.mapNotNull { key ->
                        profile.artists[key]?.let { a -> PiperArtist(id = a.externalIds.firstOrNull(), name = a.displayName) }
                    },
                    album = state.albumKey?.let { ak -> profile.albums[ak]?.let { PiperAlbum(title = it.displayName) } },
                    tags = state.tags,
                    releaseYear = state.releaseYear,
                    language = state.language
                )
            }
            .toList()

        if (candidateTracks.isEmpty()) return emptyList()

        val mode = if (seedTrack != null) RecommendationMode.UP_NEXT_RADIO else RecommendationMode.HOME_MIX
        val recs = recommend(
            profile = profile,
            candidates = candidateTracks,
            request = RecommendationRequest(
                limit = limit,
                mode = mode,
                seedTrack = seedTrack,
                excludeTrackIds = excludeTrackIds,
                includeExplorationSlots = false,
                minScore = 0.0,
                nowMs = nowMs
            ),
            config = config
        )
        return recs.map { it.track.id }
    }

    fun buildHomeCandidatePlan(
        profile: PiperProfile,
        maxArtists: Int,
        maxQueries: Int,
        maxRediscover: Int,
        nowMs: Long,
        config: PiperConfig
    ): PiperHomeCandidatePlan {
        val currentSeq = profile.totalInteractions
        val bucket = config.timeBucketAt(nowMs)
        val summary = summarizeProfile(profile, limit = maxOf(8, maxArtists), nowMs = nowMs, config = config)

        fun toArtistTarget(state: EntityAffinityState): PiperArtistTarget = PiperArtistTarget(
            name = state.displayName,
            browseId = state.externalIds.firstOrNull { it.startsWith("UC") } ?: state.externalIds.firstOrNull(),
            language = profile.artistLanguages[state.key]
        )

        val pickedKeys = LinkedHashSet<String>()
        val artistTargets = ArrayList<PiperArtistTarget>(maxArtists)
        fun addArtistKey(key: String) {
            if (artistTargets.size >= maxArtists || !pickedKeys.add(key)) return
            val state = profile.artists[key]?.takeIf { !it.isBlocked && !isSuggestLessActive(it.suggestLessUntilMs, nowMs) } ?: return
            artistTargets += toArtistTarget(state)
        }

        // 1. Time-of-day context artists
        summary.topArtistsInCurrentContext.take(2).forEach { addArtistKey(it.key) }

        // 2. Top overall / followed artists
        summary.topArtists.take(4).forEach { addArtistKey(it.key) }

        // 3. Co-occurrence neighbors of top/recent artists so Piper discovers adjacent artists itself
        val anchorKeys = (summary.topArtistsInCurrentContext.take(2).map { it.key } +
            summary.topArtists.take(3).map { it.key }).distinct()
        val coNeighbors = anchorKeys
            .flatMap { anchor ->
                profile.artistCoOccurrence[anchor]?.entries.orEmpty().map { it.key to it.value }
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, scores) -> scores.max() }
            .entries
            .sortedByDescending { it.value }
        for ((neighborKey, _) in coNeighbors) {
            if (artistTargets.size >= maxArtists) break
            addArtistKey(neighborKey)
        }

        // 3b. Latent embedding neighbors (discovers stylistically aligned artists via Tiny ML)
        if (artistTargets.size < maxArtists && profile.tinyMl.embeddingUpdates >= 5) {
            val latentNeighbors = profile.artists.values
                .asSequence()
                .filter { !it.isBlocked && !isSuggestLessActive(it.suggestLessUntilMs, nowMs) && it.key !in pickedKeys }
                .map { state ->
                    val align = PiperTinyMl.entityTasteAlignment(profile, state.key, bucket, nowMs, config)
                    state.key to align
                }
                .filter { it.second >= 0.35 }
                .sortedByDescending { it.second }
            for ((latentKey, _) in latentNeighbors) {
                if (artistTargets.size >= maxArtists) break
                addArtistKey(latentKey)
            }
        }

        // 4. Secondary language representation so multi-language balance starts at candidate generation
        val secondaryLang = summary.topLanguages.getOrNull(1)?.let { PiperLanguage.canonicalizeExplicit(it.name) }
        if (secondaryLang != null && artistTargets.none { it.language == secondaryLang }) {
            val secArtistKey = profile.artists.values
                .asSequence()
                .filter { !it.isBlocked && !isSuggestLessActive(it.suggestLessUntilMs, nowMs) && profile.artistLanguages[it.key] == secondaryLang }
                .sortedByDescending { state ->
                    effectiveEntityAffinity(state, nowMs, currentSeq, config) +
                        if (state.isFollowed) config.followedArtistRecommendBoost else 0.0
                }
                .firstOrNull()
                ?.key
            if (secArtistKey != null) {
                if (artistTargets.size >= maxArtists && artistTargets.isNotEmpty()) {
                    artistTargets.removeAt(artistTargets.lastIndex)
                }
                addArtistKey(secArtistKey)
            }
        }

        val searchQueries = buildList {
            summary.recentSearchQueries.take(2).forEach { add(it) }
            val primaryLang = summary.topLanguages.firstOrNull()?.name
            val nonLangTags = summary.topTags.filter { !PiperLanguage.isLanguageTag(it.name) }
            val primaryTag = nonLangTags.firstOrNull()?.name ?: summary.topTags.firstOrNull()?.name
            val secondTag = nonLangTags.getOrNull(1)?.name
            val topEra = summary.topEras.firstOrNull()

            if (primaryLang != null && primaryTag != null) {
                add("$primaryLang $primaryTag songs")
            } else if (primaryTag != null) {
                add("$primaryTag songs")
            }
            if (topEra != null && primaryTag != null) {
                add("${topEra}s $primaryTag songs")
            } else if (topEra != null && primaryLang != null) {
                add("${topEra}s $primaryLang songs")
            } else if (topEra != null) {
                add("${topEra}s hits songs")
            }
            if (secondTag != null) {
                add(if (primaryLang != null) "$primaryLang $secondTag songs" else "$secondTag songs")
            }
            summary.secondaryLanguageDiscoveryQuery?.let(::add)
            summary.topAlbums.take(1).forEach { add(it.name) }
        }
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { PiperNormalization.normalizeText(it) }
            .take(maxQueries)

        val rediscoverTrackIds = profile.tracks.values
            .asSequence()
            .filter { state ->
                if (state.isDisliked || state.playCount <= 0) return@filter false
                if (isSuggestLessActive(state.suggestLessUntilMs, nowMs)) return@filter false
                val lastPlayed = state.lastPlayedAtMs ?: return@filter false
                if ((nowMs - lastPlayed) < config.rediscoverMinAgeMs) return@filter false
                if (state.affinityScore <= config.rediscoverMinAffinity) return@filter false
                if (state.artistKeys.any { profile.artists[it]?.let { a -> a.isBlocked || isSuggestLessActive(a.suggestLessUntilMs, nowMs) } == true }) return@filter false
                if (state.albumKey != null && profile.albums[state.albumKey]?.let { al -> al.isBlocked || isSuggestLessActive(al.suggestLessUntilMs, nowMs) } == true) return@filter false
                true
            }
            .sortedByDescending { config.rediscoverBonusBase + it.affinityScore * config.rediscoverAffinityFactor }
            .take(maxRediscover)
            .map { it.trackId }
            .toList()

        val supplementSeedTrackIds = (summary.topTracks.take(2).map { it.key } +
            profile.contextArtistAffinity[bucket].orEmpty().keys.take(1).mapNotNull { ctxArtist ->
                profile.tracks.values.firstOrNull { !it.isDisliked && !isSuggestLessActive(it.suggestLessUntilMs, nowMs) && ctxArtist in it.artistKeys }?.trackId
            })
            .distinct()
            .take(2)

        return PiperHomeCandidatePlan(
            artistTargets = artistTargets,
            searchQueries = searchQueries,
            rediscoverTrackIds = rediscoverTrackIds,
            supplementSeedTrackIds = supplementSeedTrackIds
        )
    }

    fun buildHomeAlbumCandidatePlan(
        profile: PiperProfile,
        maxArtists: Int = 5,
        maxQueries: Int = 4,
        nowMs: Long = System.currentTimeMillis(),
        config: PiperConfig = PiperConfig()
    ): PiperAlbumCandidatePlan {
        val homePlan = buildHomeCandidatePlan(profile, maxArtists = maxArtists, maxQueries = 0, maxRediscover = 0, nowMs = nowMs, config = config)
        val summary = summarizeProfile(profile, limit = maxOf(6, maxQueries), nowMs = nowMs, config = config)
        val primaryLang = summary.topLanguages.firstOrNull()?.name
        val primaryTag = summary.topGenresAndMoods.firstOrNull()?.name
        val topEra = summary.topEras.firstOrNull()

        val queries = buildList {
            summary.topAlbums
                .filter { item -> !isSuggestLessActive(profile.albums[item.key]?.suggestLessUntilMs, nowMs) }
                .take(2)
                .forEach { add(it.name) }
            if (primaryLang != null && primaryTag != null) add("$primaryLang $primaryTag album")
            if (primaryLang != null) add("$primaryLang albums")
            if (topEra != null && primaryLang != null) add("${topEra}s $primaryLang album")
            else if (topEra != null) add("${topEra}s albums")
            summary.topArtists.take(2).forEach { add("${it.name} album") }
            if (primaryTag != null) add("$primaryTag albums")
        }
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { PiperNormalization.normalizeText(it) }
            .take(maxQueries)

        return PiperAlbumCandidatePlan(
            artistTargets = homePlan.artistTargets,
            searchQueries = queries
        )
    }

    fun buildHomeArtistCandidatePlan(
        profile: PiperProfile,
        maxArtists: Int = 5,
        maxQueries: Int = 4,
        nowMs: Long = System.currentTimeMillis(),
        config: PiperConfig = PiperConfig()
    ): PiperArtistCandidatePlan {
        val homePlan = buildHomeCandidatePlan(profile, maxArtists = maxArtists, maxQueries = 0, maxRediscover = 0, nowMs = nowMs, config = config)
        val summary = summarizeProfile(profile, limit = maxOf(6, maxQueries), nowMs = nowMs, config = config)
        val primaryLang = summary.topLanguages.firstOrNull()?.name
        val primaryTag = summary.topGenresAndMoods.firstOrNull()?.name
        val secondaryLang = summary.topLanguages.getOrNull(1)?.name

        val queries = buildList {
            if (primaryLang != null && primaryTag != null) add("$primaryLang $primaryTag artists")
            if (primaryLang != null) add("$primaryLang singers")
            if (secondaryLang != null) add("$secondaryLang singers")
            if (primaryTag != null) add("$primaryTag artists")
            summary.topArtists.take(2).forEach { add(it.name) }
        }
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { PiperNormalization.normalizeText(it) }
            .take(maxQueries)

        return PiperArtistCandidatePlan(
            seedArtistTargets = homePlan.artistTargets,
            searchQueries = queries
        )
    }

    fun buildRadioCandidatePlan(
        profile: PiperProfile,
        seedTrack: PiperTrack,
        maxArtists: Int,
        maxQueries: Int,
        maxProfileTracks: Int,
        nowMs: Long,
        config: PiperConfig
    ): PiperRadioCandidatePlan {
        val currentSeq = profile.totalInteractions
        val seedArtistKeys = seedTrack.artists.mapNotNull { PiperNormalization.artistKey(it, profile.artistsById) }
        val seedState = PiperProfileUpdater.resolveTrackState(profile, seedTrack)
        val seedLanguage = PiperLanguage.inferTrackLanguage(
            track = seedTrack,
            artistKeys = seedArtistKeys,
            artistLanguages = profile.artistLanguages,
            existingTrackLanguage = seedState?.language,
            artistLanguageCounts = profile.artistLanguageCounts
        )

        val pickedNormNames = HashSet<String>()
        val artistTargets = ArrayList<PiperArtistTarget>(maxArtists)
        fun addTarget(name: String, browseId: String?, lang: String?) {
            if (artistTargets.size >= maxArtists) return
            val norm = PiperNormalization.normalizeText(name)
            if (norm.isEmpty() || !pickedNormNames.add(norm)) return
            artistTargets += PiperArtistTarget(name = name, browseId = browseId, language = lang)
        }

        // 1. Seed artist(s)
        for (artist in seedTrack.artists) {
            val key = PiperNormalization.artistKey(artist, profile.artistsById)
            val state = key?.let { profile.artists[it] }
            if (state?.isBlocked == true) continue
            val browseId = artist.id?.takeIf { it.isNotBlank() }
                ?: state?.externalIds?.firstOrNull { it.startsWith("UC") }
                ?: state?.externalIds?.firstOrNull()
            addTarget(
                name = state?.displayName ?: artist.name,
                browseId = browseId,
                lang = key?.let { profile.artistLanguages[it] } ?: seedLanguage
            )
        }

        // 2. Co-occurrence neighbors of seed artist(s)
        val coOccurringKeys = seedArtistKeys
            .flatMap { anchor ->
                profile.artistCoOccurrence[anchor]?.entries.orEmpty().map { it.key to it.value }
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, scores) -> scores.max() }
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
        for (neighborKey in coOccurringKeys) {
            if (artistTargets.size >= maxArtists) break
            val state = profile.artists[neighborKey]?.takeIf { !it.isBlocked && !isSuggestLessActive(it.suggestLessUntilMs, nowMs) } ?: continue
            val neighborLang = profile.artistLanguages[neighborKey]
            if (config.strictRadioLanguageMatch && seedLanguage != null && neighborLang != null && neighborLang != seedLanguage) {
                continue
            }
            addTarget(
                name = state.displayName,
                browseId = state.externalIds.firstOrNull { it.startsWith("UC") } ?: state.externalIds.firstOrNull(),
                lang = neighborLang
            )
        }

        // 3. Same-language liked/followed artists from profile
        val sameLanguageStates = profile.artists.values
            .asSequence()
            .filter { state ->
                if (state.isBlocked || isSuggestLessActive(state.suggestLessUntilMs, nowMs)) return@filter false
                val lang = profile.artistLanguages[state.key]
                if (seedLanguage != null) lang == seedLanguage else true
            }
            .sortedByDescending { state ->
                effectiveEntityAffinity(state, nowMs, currentSeq, config) +
                    if (state.isFollowed) config.followedArtistRecommendBoost else 0.0
            }
        for (state in sameLanguageStates) {
            if (artistTargets.size >= maxArtists) break
            addTarget(
                name = state.displayName,
                browseId = state.externalIds.firstOrNull { it.startsWith("UC") } ?: state.externalIds.firstOrNull(),
                lang = profile.artistLanguages[state.key]
            )
        }

        val searchQueries = buildList {
            val seedTag = seedTrack.allTags.firstOrNull()
            if (seedLanguage != null && seedTag != null) {
                add("$seedLanguage $seedTag songs")
            }
            seedTrack.artists.firstOrNull()?.name?.takeIf { it.isNotBlank() }?.let { artistName ->
                add("$artistName songs")
            }
            if (seedLanguage != null) {
                add("${PiperLanguage.displayName(seedLanguage)} songs")
            }
        }
            .distinctBy { PiperNormalization.normalizeText(it) }
            .take(maxQueries)

        val coOccurringSet = coOccurringKeys.toSet()
        val seedArtistSet = seedArtistKeys.toSet()
        val request = RecommendationRequest(
            limit = maxProfileTracks,
            mode = RecommendationMode.UP_NEXT_RADIO,
            seedTrack = seedTrack,
            nowMs = nowMs
        )
        val ctx = ScoringContext.create(profile, request, config)

        val profileTrackIds = profile.tracks.values
            .asSequence()
            .filter { state ->
                if (state.trackId == seedTrack.id || state.isDisliked) return@filter false
                if (isSuggestLessActive(state.suggestLessUntilMs, nowMs)) return@filter false
                if (state.artistKeys.any { profile.artists[it]?.let { a -> a.isBlocked || isSuggestLessActive(a.suggestLessUntilMs, nowMs) } == true }) return@filter false
                if (state.albumKey != null && profile.albums[state.albumKey]?.let { al -> al.isBlocked || isSuggestLessActive(al.suggestLessUntilMs, nowMs) } == true) return@filter false
                val lastPlayed = state.lastPlayedAtMs
                if (lastPlayed != null && (nowMs - lastPlayed) in 0L..config.recentPlayCooldownMs) return@filter false
                val lastSkipped = state.lastSkippedAtMs
                if (lastSkipped != null && (nowMs - lastSkipped) in 0L..config.recentSkipCooldownMs) return@filter false

                val sharesArtist = state.artistKeys.any { it in seedArtistSet || it in coOccurringSet }
                val matchesLang = seedLanguage != null && state.language == seedLanguage
                sharesArtist || matchesLang
            }
            .map { state ->
                val syntheticTrack = PiperTrack(
                    id = state.trackId,
                    title = state.title,
                    artists = state.artistKeys.mapNotNull { key ->
                        profile.artists[key]?.let { a -> PiperArtist(id = a.externalIds.firstOrNull(), name = a.displayName) }
                    },
                    album = state.albumKey?.let { ak -> profile.albums[ak]?.let { PiperAlbum(title = it.displayName) } },
                    tags = state.tags,
                    releaseYear = state.releaseYear,
                    language = state.language
                )
                state.trackId to scoreTrack(profile, syntheticTrack, request, config, ctx).score
            }
            .sortedByDescending { it.second }
            .take(maxProfileTracks)
            .map { it.first }
            .toList()

        return PiperRadioCandidatePlan(
            seedLanguage = seedLanguage,
            artistTargets = artistTargets,
            searchQueries = searchQueries,
            profileTrackIds = profileTrackIds
        )
    }

    private fun isSuggestLessActive(untilMs: Long?, nowMs: Long): Boolean =
        untilMs != null && untilMs > nowMs

    private fun isAnyArtistBlocked(profile: PiperProfile, track: PiperTrack): Boolean =
        track.artists.any { artist ->
            val key = PiperNormalization.artistKey(artist, profile.artistsById) ?: return@any false
            profile.artists[key]?.isBlocked == true
        }

    private fun isAlbumBlocked(profile: PiperProfile, track: PiperTrack): Boolean {
        val album = track.album ?: return false
        val key = PiperNormalization.albumKey(album, profile.albumsById) ?: return false
        return profile.albums[key]?.isBlocked == true
    }

    private fun computeContextScore(
        profile: PiperProfile,
        bucket: TimeBucket,
        artistKeys: List<String>,
        tagKeys: List<String>,
        config: PiperConfig
    ): Double {
        val artistCtx = profile.contextArtistAffinity[bucket].orEmpty()
        val tagCtx = profile.contextTagAffinity[bucket].orEmpty()

        val artistVal = artistKeys.mapNotNull { artistCtx[it] }.let { scores ->
            if (scores.isEmpty()) 0.0 else scores.max()
        }
        val tagVal = tagKeys.mapNotNull { tagCtx[it] }.let { scores ->
            if (scores.isEmpty()) 0.0 else scores.average()
        }
        return (artistVal + tagVal * 0.6) * config.contextScoreWeight
    }

    private fun inferRadioSeedLanguageFromPool(
        profile: PiperProfile,
        candidates: List<PiperTrack>,
        seed: SeedSignal
    ): String? {
        if (candidates.isEmpty()) return null

        val linkedLanguages = mutableSetOf<String>()
        val poolCounts = HashMap<String, Int>()
        for (candidate in candidates) {
            val candArtists = candidate.artists.mapNotNull { PiperNormalization.artistKey(it, profile.artistsById) }
            val candAlbum = candidate.album?.let { PiperNormalization.albumKey(it, profile.albumsById) }
            val candState = PiperProfileUpdater.resolveTrackState(profile, candidate)
            val lang = PiperLanguage.inferTrackLanguage(
                track = candidate,
                artistKeys = candArtists,
                artistLanguages = profile.artistLanguages,
                existingTrackLanguage = candState?.language,
                artistLanguageCounts = profile.artistLanguageCounts
            ) ?: continue

            val sameArtist = candArtists.any { it in seed.artistKeys }
            val sameAlbum = seed.albumKey != null && candAlbum == seed.albumKey
            if (sameArtist || sameAlbum) {
                linkedLanguages.add(lang)
            }
            poolCounts[lang] = (poolCounts[lang] ?: 0) + 1
        }

        if (linkedLanguages.size == 1) {
            return linkedLanguages.first()
        }
        if (poolCounts.isEmpty()) return null

        val totalTagged = poolCounts.values.sum()
        val sorted = poolCounts.entries.sortedByDescending { it.value }
        val top = sorted.first()
        val secondCount = sorted.getOrNull(1)?.value ?: 0
        val share = top.value.toDouble() / totalTagged.toDouble()
        return if (totalTagged >= 2 && top.value >= 2 && top.value > secondCount && share >= 0.60) {
            top.key
        } else {
            null
        }
    }

    private fun computeCoOccurrenceScore(
        profile: PiperProfile,
        candidateArtistKeys: List<String>,
        anchorArtists: List<String>,
        candidateLanguage: String?,
        seedLanguage: String?,
        respectLanguageBoundaries: Boolean,
        config: PiperConfig
    ): Double {
        if (candidateArtistKeys.isEmpty() || anchorArtists.isEmpty() || profile.artistCoOccurrence.isEmpty()) return 0.0
        if (respectLanguageBoundaries && seedLanguage != null && candidateLanguage != null && candidateLanguage != seedLanguage) {
            return 0.0
        }

        var bestCoScore = 0.0
        for (anchor in anchorArtists) {
            val anchorLang = profile.artistLanguages[anchor] ?: seedLanguage
            val neighbors = profile.artistCoOccurrence[anchor] ?: continue
            for (candArtist in candidateArtistKeys) {
                if (candArtist == anchor) continue
                if (respectLanguageBoundaries) {
                    val candLang = profile.artistLanguages[candArtist] ?: candidateLanguage
                    if (anchorLang != null && candLang != null && anchorLang != candLang) continue
                }
                val weight = neighbors[candArtist] ?: continue
                if (weight > bestCoScore) {
                    bestCoScore = weight
                }
            }
        }
        return (bestCoScore / 3.0).coerceAtMost(2.5) * config.coOccurrenceScoreWeight
    }

    private fun effectiveTrackAffinity(
        state: TrackAffinityState,
        nowMs: Long,
        currentSeq: Long,
        config: PiperConfig
    ): Double {
        val longDecayed = PiperProfileUpdater.decayScore(
            state.affinityScore, state.lastInteractedAtMs, nowMs, config.trackHalfLifeMs,
            state.lastInteractionSeq, currentSeq, config.longTermInteractionHalfLife
        )
        val shortDecayed = PiperProfileUpdater.decayScore(
            state.shortTermScore, state.lastInteractedAtMs, nowMs, config.shortTermTrackHalfLifeMs,
            state.lastInteractionSeq, currentSeq, config.shortTermInteractionHalfLife
        )
        return config.longTermWeight * longDecayed + config.shortTermWeight * shortDecayed
    }

    internal fun effectiveEntityAffinity(
        state: EntityAffinityState,
        nowMs: Long,
        currentSeq: Long,
        config: PiperConfig
    ): Double {
        val longDecayed = PiperProfileUpdater.decayScore(
            state.affinityScore, state.lastInteractedAtMs, nowMs, config.entityHalfLifeMs,
            state.lastInteractionSeq, currentSeq, config.longTermInteractionHalfLife
        )
        val shortDecayed = PiperProfileUpdater.decayScore(
            state.shortTermScore, state.lastInteractedAtMs, nowMs, config.shortTermEntityHalfLifeMs,
            state.lastInteractionSeq, currentSeq, config.shortTermInteractionHalfLife
        )
        return config.longTermWeight * longDecayed + config.shortTermWeight * shortDecayed
    }

    private fun computeSearchIntentBonus(
        track: PiperTrack,
        trackArtistKeys: Set<String>,
        trackAlbumKey: String?,
        ctx: ScoringContext,
        config: PiperConfig,
        isolateUnrelated: Boolean = false,
        isLinkedToSeed: Boolean = true
    ): Double {
        if (ctx.activeQuery == null && ctx.searches.isEmpty()) return 0.0

        var bonus = 0.0
        val searchableText = buildTrackSearchText(track)

        if (ctx.activeQuery != null && matchesSearchQuery(searchableText, ctx.activeQuery, ctx.activeQueryTokens)) {
            bonus += config.searchIntentScoreWeight * 1.5
        }

        if (isolateUnrelated && !isLinkedToSeed) {
            return bonus
        }

        var matchedHits = 0
        var historyContribution = 0.0
        for (search in ctx.searches) {
            if (isolateUnrelated && ctx.seed != null) {
                val searchRelatesToSeed = search.artistKeys.any { it in ctx.seed.artistKeys } ||
                    (ctx.seed.albumKey != null && search.albumKey == ctx.seed.albumKey) ||
                    (ctx.seed.language != null && search.language == ctx.seed.language)
                if (!searchRelatesToSeed) continue
            }

            val matchedAlbum = trackAlbumKey != null && trackAlbumKey == search.albumKey
            val matchedArtist = search.artistKeys.any { it in trackArtistKeys }
            val matchedText = search.normalizedQuery.length >= 2 &&
                matchesSearchQuery(searchableText, search.normalizedQuery, search.tokens)

            val matchWeight = when {
                matchedAlbum -> 1.0
                matchedArtist -> 0.75
                matchedText -> 0.55
                else -> 0.0
            }
            if (matchWeight > 0.0) {
                val perHit = config.searchIntentScoreWeight * matchWeight * search.ageDecay
                historyContribution += perHit / (1.0 + 0.55 * matchedHits)
                matchedHits++
            }
        }
        bonus += historyContribution.coerceAtMost(config.searchIntentScoreWeight * 1.45)
        return bonus
    }

    private fun buildTrackSearchText(track: PiperTrack): String = buildString {
        append(PiperNormalization.normalizeText(track.title))
        if (track.album != null) {
            append(' ')
            append(PiperNormalization.normalizeText(track.album.title))
        }
        for (artist in track.artists) {
            append(' ')
            append(PiperNormalization.normalizeText(artist.name))
        }
        for (tag in track.allTags) {
            append(' ')
            append(PiperNormalization.normalizeText(tag))
        }
    }

    private fun matchesSearchQuery(searchableText: String, normalizedQuery: String, tokens: List<String>): Boolean {
        if (normalizedQuery.isEmpty()) return false
        if (searchableText.contains(normalizedQuery)) return true
        if (tokens.size < 2) return false
        return tokens.all { token -> searchableText.contains(token) }
    }

    private fun computeSeedSimilarityBonus(
        seed: SeedSignal,
        candidate: PiperTrack,
        candArtistKeys: Set<String>,
        candAlbumKey: String?,
        config: PiperConfig
    ): Double {
        var bonus = 0.0
        if (seed.artistKeys.isNotEmpty() && seed.artistKeys.any { it in candArtistKeys }) {
            bonus += config.seedSimilarityBonus
        }

        if (seed.albumKey != null && seed.albumKey == candAlbumKey) {
            bonus += config.seedSimilarityBonus * 0.65
        }

        val candTags = candidate.allTags.map { PiperNormalization.tagKey(it) }.toSet()
        if (seed.tagKeys.isNotEmpty() && candTags.isNotEmpty()) {
            val intersectSize = seed.tagKeys.count { it in candTags }
            val unionSize = seed.tagKeys.size + candTags.size - intersectSize
            if (intersectSize > 0 && unionSize > 0) {
                val jaccard = intersectSize.toDouble() / unionSize.toDouble()
                bonus += config.seedSimilarityBonus * 0.6 * jaccard
            }
        }

        val candDecade = candidate.releaseYear?.let { (it / 10) * 10 }
        if (seed.decade != null && seed.decade == candDecade) {
            bonus += 0.25
        }

        return bonus
    }

    private fun rerankForDiversity(
        profile: PiperProfile,
        items: MutableList<Recommendation>,
        limit: Int,
        config: PiperConfig,
        request: RecommendationRequest,
        ctx: ScoringContext
    ): List<Recommendation> {
        if (items.size <= 1) return items.take(limit)

        // Resolve each candidate's primary artist key, album key, and language once per pass.
        class Entry(val rec: Recommendation, val primaryKey: String?, val albumKey: String?, val language: String?)

        val remaining = items
            .sortedByDescending { it.score }
            .mapTo(ArrayList(items.size)) { rec ->
                val artistKeys = rec.track.artists.mapNotNull { PiperNormalization.artistKey(it, profile.artistsById) }
                val albumKey = rec.track.album?.let { PiperNormalization.albumKey(it, profile.albumsById) }
                val trackState = PiperProfileUpdater.resolveTrackState(profile, rec.track)
                val language = PiperLanguage.inferTrackLanguage(
                    track = rec.track,
                    artistKeys = artistKeys,
                    artistLanguages = profile.artistLanguages,
                    existingTrackLanguage = trackState?.language,
                    artistLanguageCounts = profile.artistLanguageCounts
                )
                Entry(rec, artistKeys.firstOrNull(), albumKey, language)
            }
        val selected = ArrayList<Recommendation>(minOf(limit, remaining.size))
        val deferred = mutableListOf<Recommendation>()
        val artistCounts = HashMap<String, Int>()
        var lastPrimaryArtistKey: String? = null
        val recentArtistWindow = ArrayDeque<String>(2)
        var lastAlbumKey: String? = null

        val balanceLanguages = request.mode == RecommendationMode.HOME_MIX &&
            config.multiLanguageBalanceEnabled &&
            limit >= 5 &&
            ctx.establishedLanguages.size >= 2 &&
            ctx.primaryLanguage != null
        val maxPrimaryCount = if (balanceLanguages) {
            (limit * config.maxPrimaryLanguageShare).roundToInt().coerceIn(1, limit - 1)
        } else Int.MAX_VALUE
        var primaryLangCount = 0

        val preferSeedLanguage = request.mode == RecommendationMode.UP_NEXT_RADIO && ctx.seed?.language != null
        val seedLanguage = ctx.seed?.language
        val maxPerArtist = (request.maxPerArtist ?: config.maxRecommendationsPerArtist).coerceAtLeast(1)

        while (remaining.isNotEmpty() && selected.size < limit) {
            val hasRemainingSeedLang = preferSeedLanguage &&
                remaining.any { entry ->
                    entry.language == seedLanguage &&
                        (entry.primaryKey == null || (artistCounts[entry.primaryKey] ?: 0) < maxPerArtist) &&
                        entry.rec.score >= -0.5
                }

            val hasRemainingSecondaryLang = balanceLanguages &&
                primaryLangCount >= maxPrimaryCount &&
                remaining.any { entry ->
                    entry.language != null &&
                        entry.language != ctx.primaryLanguage &&
                        entry.language in ctx.establishedLanguages &&
                        (entry.primaryKey == null || (artistCounts[entry.primaryKey] ?: 0) < maxPerArtist) &&
                        entry.rec.score >= -0.5
                }

            var bestIdx = -1
            var bestEffectiveScore = Double.NEGATIVE_INFINITY

            for (i in remaining.indices) {
                val entry = remaining[i]
                if (hasRemainingSeedLang && entry.language != seedLanguage) {
                    continue
                }
                if (hasRemainingSecondaryLang && entry.language == ctx.primaryLanguage) {
                    continue
                }
                val count = entry.primaryKey?.let { artistCounts[it] ?: 0 } ?: 0

                if (entry.primaryKey != null && count >= maxPerArtist) {
                    continue
                }

                var effectiveScore = if (count > 0 && entry.rec.score > 0.0) {
                    entry.rec.score * config.artistRepeatRankDecay.pow(count)
                } else {
                    entry.rec.score
                }

                if (entry.primaryKey != null) {
                    if (entry.primaryKey == lastPrimaryArtistKey) {
                        effectiveScore = if (effectiveScore > 0.0) {
                            effectiveScore * config.consecutiveArtistPenalty
                        } else {
                            effectiveScore - 1.2
                        }
                    } else if (entry.primaryKey in recentArtistWindow) {
                        effectiveScore = if (effectiveScore > 0.0) {
                            effectiveScore * config.recentArtistWindowPenalty
                        } else {
                            effectiveScore - 0.5
                        }
                    }
                }
                if (entry.albumKey != null && entry.albumKey == lastAlbumKey) {
                    effectiveScore = if (effectiveScore > 0.0) {
                        effectiveScore * config.consecutiveAlbumPenalty
                    } else {
                        effectiveScore - 0.6
                    }
                }

                if (bestIdx == -1 || effectiveScore > bestEffectiveScore) {
                    bestEffectiveScore = effectiveScore
                    bestIdx = i
                }
            }

            if (bestIdx == -1) {
                remaining.mapTo(deferred) { it.rec }
                remaining.clear()
                break
            }

            val chosen = remaining.removeAt(bestIdx)
            selected.add(chosen.rec)
            chosen.primaryKey?.let { key ->
                artistCounts[key] = (artistCounts[key] ?: 0) + 1
                lastPrimaryArtistKey = key
                recentArtistWindow.remove(key)
                if (recentArtistWindow.size >= 2) recentArtistWindow.removeFirst()
                recentArtistWindow.addLast(key)
            } ?: run {
                lastPrimaryArtistKey = null
            }
            lastAlbumKey = chosen.albumKey
            if (balanceLanguages && chosen.language == ctx.primaryLanguage) {
                primaryLangCount++
            }
        }

        if (selected.size < limit && deferred.isNotEmpty()) {
            deferred.sortByDescending { it.score }
            for (rec in deferred) {
                if (selected.size >= limit) break
                selected.add(rec)
            }
        }

        return selected
    }

    private fun injectExplorationSlots(
        profile: PiperProfile,
        ranked: List<Recommendation>,
        allScored: List<Recommendation>,
        ucbByTrackId: Map<String, Double>,
        request: RecommendationRequest,
        config: PiperConfig,
        ctx: ScoringContext
    ): List<Recommendation> {
        val limit = request.limit
        val desiredSlots = (limit * config.explorationRatio).roundToInt().coerceAtLeast(1)
        val rankedIds = ranked.mapTo(mutableSetOf()) { it.track.id }

        // LinUCB exploration: prioritize unheard tracks with high predicted upside + feature uncertainty
        val random = Random(request.nowMs xor (profile.totalInteractions * 0x9E3779B97F4A7C15uL.toLong()))
        val novelCandidates = allScored
            .filter { rec ->
                rec.track.id !in rankedIds &&
                    PiperProfileUpdater.resolveTrackState(profile, rec.track)?.let { it.playCount == 0 && !it.isDisliked } ?: true
            }
            .sortedByDescending { rec ->
                val baseUcb = ucbByTrackId[rec.track.id] ?: rec.score
                baseUcb + random.nextDouble(0.0, 0.25)
            }
            .take(desiredSlots * config.explorationPoolMultiplier)

        if (novelCandidates.isEmpty()) return ranked

        val novelPool = novelCandidates
            .take(desiredSlots)
            .sortedByDescending { it.score }

        val result = ranked.toMutableList()
        val replaceableIndices = if (config.multiLanguageBalanceEnabled && ctx.establishedLanguages.size >= 2 && ctx.primaryLanguage != null) {
            val nonSecondaryIndices = result.indices.reversed().filter { idx ->
                val item = result[idx]
                val itemLang = PiperLanguage.inferTrackLanguage(
                    track = item.track,
                    artistKeys = item.track.artists.mapNotNull { PiperNormalization.artistKey(it, profile.artistsById) },
                    artistLanguages = profile.artistLanguages,
                    existingTrackLanguage = PiperProfileUpdater.resolveTrackState(profile, item.track)?.language,
                    artistLanguageCounts = profile.artistLanguageCounts
                )
                itemLang == null || itemLang == ctx.primaryLanguage || itemLang !in ctx.establishedLanguages
            }
            nonSecondaryIndices.ifEmpty { result.indices.reversed().toList() }
        } else {
            result.indices.reversed().toList()
        }

        var insertOffset = 0
        for ((idx, pick) in novelPool.withIndex()) {
            val targetIndex = ((idx + 1) * 4 + insertOffset).coerceAtMost(result.size - 1)
            val tagged = pick.copy(reasons = (pick.reasons + RecommendationReason.EXPLORATION_PICK).distinct())
            if (result.size >= limit) {
                val replaceAt = replaceableIndices.getOrNull(idx) ?: (result.lastIndex - idx)
                result[replaceAt] = tagged
            } else {
                result.add(targetIndex, tagged)
                insertOffset++
            }
        }
        return result.take(limit)
    }

    fun recommendAlbums(
        profile: PiperProfile,
        candidates: List<PiperAlbumCandidate>,
        limit: Int,
        nowMs: Long,
        config: PiperConfig
    ): List<PiperAlbumCandidate> {
        if (candidates.isEmpty() || limit <= 0) return emptyList()
        val currentSeq = profile.totalInteractions
        val bucket = config.timeBucketAt(nowMs)
        val searches = profile.recentSearches.asReversed().map { search ->
            SearchSignal(
                normalizedQuery = search.normalizedQuery,
                tokens = ScoringContext.queryTokens(search.normalizedQuery),
                albumKey = search.selectedAlbumKey,
                artistKeys = search.selectedArtistKeys.toSet(),
                ageDecay = PiperProfileUpdater.decayScore(1.0, search.timestampMs, nowMs, config.searchIntentHalfLifeMs)
            )
        }

        return candidates
            .distinctBy { it.id }
            .mapNotNull { cand ->
                val artistKeys = cand.artists.mapNotNull { PiperNormalization.artistKey(it, profile.artistsById) }
                if (artistKeys.any { profile.artists[it]?.isBlocked == true }) return@mapNotNull null

                val albumKey = PiperNormalization.albumKey(PiperAlbum(id = cand.id, title = cand.title), profile.albumsById)
                val albumState = albumKey?.let { profile.albums[it] }
                if (albumState?.isBlocked == true) return@mapNotNull null
                var albumScore = albumState
                    ?.let { effectiveEntityAffinity(it, nowMs, currentSeq, config) * config.albumScoreWeight }
                    ?: 0.0
                if (albumState != null && isSuggestLessActive(albumState.suggestLessUntilMs, nowMs)) {
                    albumScore -= config.suggestLessPenalty * 1.5
                }
                if (albumState != null && albumState.ignoredImpressionCount > 0 && albumState.lastRecommendedAtMs != null) {
                    val factor = PiperProfileUpdater.decayScore(1.0, albumState.lastRecommendedAtMs, nowMs, config.impressionFatigueHalfLifeMs)
                    albumScore -= (albumState.ignoredImpressionCount * factor * config.impressionFatiguePenaltyPerMiss)
                        .coerceAtMost(config.maxImpressionFatiguePenalty)
                }

                val artistStates = artistKeys.mapNotNull { profile.artists[it] }
                val artistScores = artistStates.map { effectiveEntityAffinity(it, nowMs, currentSeq, config) }
                var artistScore = if (artistScores.isNotEmpty()) {
                    (0.7 * artistScores.max() + 0.3 * artistScores.average()) * config.artistScoreWeight
                } else 0.0
                if (artistStates.any { it.isFollowed && !it.isBlocked }) {
                    artistScore += config.followedArtistRecommendBoost
                }
                if (artistStates.any { isSuggestLessActive(it.suggestLessUntilMs, nowMs) }) {
                    artistScore -= config.suggestLessPenalty
                }

                val ctxArtist = computeContextScore(profile, bucket, artistKeys, emptyList(), config)
                val lang = PiperLanguage.canonicalizeExplicit(cand.language)
                    ?: PiperLanguage.inferFromText(cand.title)
                    ?: artistKeys.firstNotNullOfOrNull { profile.artistLanguages[it] }
                val langScore = lang?.let { profile.languages[PiperLanguage.languageKey(it)] }
                    ?.let { effectiveEntityAffinity(it, nowMs, currentSeq, config) * config.languageScoreWeight }
                    ?: 0.0

                val decadeScore = cand.releaseYear?.takeIf { it in 1900..2100 }
                    ?.let { profile.eraAffinity[(it / 10) * 10] ?: 0.0 }
                    ?.let { it * config.eraScoreWeight }
                    ?: 0.0

                val searchable = buildString {
                    append(PiperNormalization.normalizeText(cand.title))
                    for (artist in cand.artists) {
                        append(' ')
                        append(PiperNormalization.normalizeText(artist.name))
                    }
                }
                var searchBonus = 0.0
                for (search in searches) {
                    val weight = when {
                        albumKey != null && albumKey == search.albumKey -> 1.0
                        search.artistKeys.any { it in artistKeys } -> 0.75
                        search.normalizedQuery.length >= 2 && matchesSearchQuery(searchable, search.normalizedQuery, search.tokens) -> 0.55
                        else -> 0.0
                    }
                    if (weight > 0.0) {
                        searchBonus = maxOf(searchBonus, config.searchIntentScoreWeight * weight * search.ageDecay)
                    }
                }

                cand to (albumScore + artistScore + ctxArtist + langScore + decadeScore + searchBonus)
            }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    fun recommendArtists(
        profile: PiperProfile,
        candidates: List<PiperArtistCandidate>,
        limit: Int,
        nowMs: Long,
        config: PiperConfig
    ): List<PiperArtistCandidate> {
        if (candidates.isEmpty() || limit <= 0) return emptyList()
        val currentSeq = profile.totalInteractions
        val bucket = config.timeBucketAt(nowMs)
        val anchorArtists = profile.recentHistory
            .asReversed()
            .asSequence()
            .takeWhile { (nowMs - it.timestampMs) in 0L..config.sessionWindowMs }
            .filter { it.endReason != PlaybackEndReason.SKIPPED || it.completionRatio >= config.midSkipMaxRatio }
            .flatMap { it.artistKeys }
            .distinct()
            .take(3)
            .toList()
        val searches = profile.recentSearches.asReversed().map { search ->
            SearchSignal(
                normalizedQuery = search.normalizedQuery,
                tokens = ScoringContext.queryTokens(search.normalizedQuery),
                albumKey = search.selectedAlbumKey,
                artistKeys = search.selectedArtistKeys.toSet(),
                ageDecay = PiperProfileUpdater.decayScore(1.0, search.timestampMs, nowMs, config.searchIntentHalfLifeMs)
            )
        }

        return candidates
            .asSequence()
            .distinctBy { it.id }
            .mapNotNull { cand ->
                val artistKey = PiperNormalization.artistKey(PiperArtist(id = cand.id, name = cand.name), profile.artistsById)
                val state = artistKey?.let { profile.artists[it] }
                if (state?.isBlocked == true) return@mapNotNull null

                var score = state?.let { effectiveEntityAffinity(it, nowMs, currentSeq, config) * config.artistScoreWeight } ?: 0.0
                if (state?.isFollowed == true) {
                    score += maxOf(config.followArtistBonus * 0.5, config.followedArtistRecommendBoost)
                }
                if (state != null && isSuggestLessActive(state.suggestLessUntilMs, nowMs)) {
                    score -= config.suggestLessPenalty * 1.5
                }
                if (state != null && state.ignoredImpressionCount > 0 && state.lastRecommendedAtMs != null) {
                    val factor = PiperProfileUpdater.decayScore(1.0, state.lastRecommendedAtMs, nowMs, config.impressionFatigueHalfLifeMs)
                    score -= (state.ignoredImpressionCount * factor * config.impressionFatiguePenaltyPerMiss)
                        .coerceAtMost(config.maxImpressionFatiguePenalty)
                }
                if (artistKey != null) {
                    score += computeContextScore(profile, bucket, listOf(artistKey), emptyList(), config)
                    score += computeCoOccurrenceScore(
                        profile = profile,
                        candidateArtistKeys = listOf(artistKey),
                        anchorArtists = anchorArtists,
                        candidateLanguage = null,
                        seedLanguage = null,
                        respectLanguageBoundaries = false,
                        config = config
                    )
                    val latentAlign = PiperTinyMl.entityTasteAlignment(profile, artistKey, bucket, nowMs, config)
                    if (latentAlign != 0.0) {
                        score += latentAlign * config.tinyMl.latentTasteWeight * 0.75
                    }
                }

                val lang = PiperLanguage.canonicalizeExplicit(cand.language)
                    ?: PiperLanguage.inferFromText(cand.name)
                    ?: artistKey?.let { profile.artistLanguages[it] }
                if (lang != null) {
                    profile.languages[PiperLanguage.languageKey(lang)]?.let { langState ->
                        score += effectiveEntityAffinity(langState, nowMs, currentSeq, config) * config.languageScoreWeight * 0.6
                    }
                }

                val normName = PiperNormalization.normalizeText(cand.name)
                var searchBonus = 0.0
                for (search in searches) {
                    val weight = when {
                        artistKey != null && artistKey in search.artistKeys -> 1.0
                        search.normalizedQuery.length >= 2 && matchesSearchQuery(normName, search.normalizedQuery, search.tokens) -> 0.7
                        else -> 0.0
                    }
                    if (weight > 0.0) {
                        searchBonus = maxOf(searchBonus, config.searchIntentScoreWeight * weight * search.ageDecay)
                    }
                }
                cand to (score + searchBonus)
            }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
            .toList()
    }

    fun recommendPlaylists(
        profile: PiperProfile,
        candidates: List<PiperPlaylistCandidate>,
        limit: Int,
        nowMs: Long,
        config: PiperConfig
    ): List<PiperPlaylistCandidate> {
        if (candidates.isEmpty() || limit <= 0) return emptyList()
        val currentSeq = profile.totalInteractions
        val bucket = config.timeBucketAt(nowMs)
        val topArtists = profile.artists.values
            .asSequence()
            .filter { !it.isBlocked }
            .map {
                val base = effectiveEntityAffinity(it, nowMs, currentSeq, config)
                val boosted = if (it.isFollowed && it.consecutiveSkipCount < config.likeDecayAfterConsecutiveSkips) {
                    base + config.followedArtistRecommendBoost
                } else base
                it to boosted
            }
            .filter { it.second > 0.3 }
            .sortedByDescending { it.second }
            .take(25)
            .map { PiperNormalization.normalizeText(it.first.displayName) to it.second }
            .filter { it.first.length >= 3 }
            .toList()
        val searches = profile.recentSearches.asReversed().map { search ->
            SearchSignal(
                normalizedQuery = search.normalizedQuery,
                tokens = ScoringContext.queryTokens(search.normalizedQuery),
                albumKey = search.selectedAlbumKey,
                artistKeys = search.selectedArtistKeys.toSet(),
                ageDecay = PiperProfileUpdater.decayScore(1.0, search.timestampMs, nowMs, config.searchIntentHalfLifeMs)
            )
        }

        return candidates
            .asSequence()
            .distinctBy { it.id }
            .mapNotNull { cand ->
                val playlistKey = PiperNormalization.playlistKey(
                    PiperPlaylist(id = cand.id, title = cand.title, subtitle = cand.subtitle),
                    profile.playlistsById
                )
                val plState = playlistKey?.let { profile.playlists[it] }
                if (plState?.isBlocked == true) return@mapNotNull null

                val combinedText = listOfNotNull(cand.title, cand.subtitle).joinToString(" ")
                val normText = PiperNormalization.normalizeText(combinedText)
                var score = plState?.let { effectiveEntityAffinity(it, nowMs, currentSeq, config) } ?: 0.0
                if (plState?.isFollowed == true) {
                    score += config.playlistBookmarkBonus
                }
                if (plState != null && isSuggestLessActive(plState.suggestLessUntilMs, nowMs)) {
                    score -= config.suggestLessPenalty * 1.5
                }
                if (plState != null && plState.ignoredImpressionCount > 0 && plState.lastRecommendedAtMs != null) {
                    val factor = PiperProfileUpdater.decayScore(1.0, plState.lastRecommendedAtMs, nowMs, config.impressionFatigueHalfLifeMs)
                    score -= (plState.ignoredImpressionCount * factor * config.impressionFatiguePenaltyPerMiss)
                        .coerceAtMost(config.maxImpressionFatiguePenalty)
                }

                val lang = PiperLanguage.inferFromText(combinedText)
                if (lang != null) {
                    val langKey = PiperLanguage.languageKey(lang)
                    profile.languages[langKey]?.let { state ->
                        score += effectiveEntityAffinity(state, nowMs, currentSeq, config) * config.languageScoreWeight
                    }
                    score += (profile.contextLanguageAffinity[bucket]?.get(langKey) ?: 0.0) * config.contextLanguageScoreWeight
                }

                val styleTags = PiperStyleTags.inferFromTrack(cand.title, cand.subtitle)
                if (styleTags.isNotEmpty()) {
                    val tagScores = styleTags.mapNotNull { profile.tags[PiperNormalization.tagKey(it)] }
                        .map { effectiveEntityAffinity(it, nowMs, currentSeq, config) }
                    if (tagScores.isNotEmpty()) {
                        score += tagScores.average() * config.tagScoreWeight
                    }
                }

                for ((artistNorm, artistAff) in topArtists) {
                    if (normText.contains(artistNorm)) {
                        score += artistAff * 0.5
                    }
                }

                var searchBonus = 0.0
                for (search in searches) {
                    val matchedPl = playlistKey != null && playlistKey == search.albumKey
                    if (matchedPl || (search.normalizedQuery.length >= 2 && matchesSearchQuery(normText, search.normalizedQuery, search.tokens))) {
                        searchBonus = maxOf(searchBonus, config.searchIntentScoreWeight * 0.7 * search.ageDecay)
                    }
                }
                cand to (score + searchBonus)
            }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
            .toList()
    }

    private fun sigmoid(x: Double): Double = 1.0 / (1.0 + exp(-x.coerceIn(-20.0, 20.0)))
}
