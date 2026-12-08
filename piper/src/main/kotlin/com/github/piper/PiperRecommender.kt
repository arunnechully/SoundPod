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
    EXPLORATION_PICK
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
    val topLanguages: List<AffinityItem> = emptyList(),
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

        val filtered = distinctCandidates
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
            .map { track -> scoreTrack(profile, track, request, config, ctx) }
            .filter { it.score >= request.minScore }
            .toMutableList()

        val ranked = rerankForDiversity(profile, filtered, request.limit, config, request, ctx)
        if (request.mode == RecommendationMode.HOME_MIX &&
            request.includeExplorationSlots &&
            request.limit >= 5 &&
            filtered.size > ranked.size
        ) {
            return injectExplorationSlots(profile, ranked, filtered, request, config, ctx)
        }
        return ranked
    }

    fun scoreTrack(
        profile: PiperProfile,
        track: PiperTrack,
        request: RecommendationRequest,
        config: PiperConfig,
        ctx: ScoringContext = ScoringContext.create(profile, request, config)
    ): Recommendation {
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
        if (trackState != null) {
            val blendedTrack = effectiveTrackAffinity(trackState, nowMs, currentSeq, config)
            if (allowPositiveHistory || blendedTrack < 0.0) {
                totalScore += blendedTrack * config.trackScoreWeight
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
                val penalty = (effectiveMisses * config.impressionFatiguePenaltyPerMiss)
                    .coerceAtMost(config.maxImpressionFatiguePenalty)
                totalScore -= penalty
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
        if (allowPositiveHistory && artistStates.any { it.isFollowed }) {
            reasons += RecommendationReason.FOLLOWED_ARTIST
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
        if (blendedTagScores.isNotEmpty()) {
            val meanTag = blendedTagScores.average()
            if (allowPositiveHistory || meanTag < 0.0) {
                totalScore += meanTag * config.tagScoreWeight
                if (allowPositiveHistory && meanTag >= 0.35) {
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
        if (ctx.seed != null) {
            val seedMult = if (request.mode == RecommendationMode.UP_NEXT_RADIO) 1.5 else 1.0
            val seedBonus = computeSeedSimilarityBonus(ctx.seed, track, artistKeys.toSet(), albumKey, config)
            if (seedBonus > 0.0) {
                totalScore += seedBonus * seedMult
                reasons += RecommendationReason.SIMILAR_TO_SEED
            }
        }
        mark(ScoreComponent.SEED_SIMILARITY)

        // 10. Mode-specific adjustments (Fresh Discovery vs Rediscover)
        val isUnheard = trackState == null || trackState.playCount == 0
        when (request.mode) {
            RecommendationMode.HOME_MIX,
            RecommendationMode.UP_NEXT_RADIO -> {
                if (allowPositiveHistory && isUnheard && (combinedArtistScore >= 0.5 || blendedAlbumScore >= 0.5 || blendedTagScores.any { it >= 0.5 } || coOccurrenceScore >= 0.4)) {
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

        // 11. Cooldown penalties for tracks skipped or played moments ago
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
        }
        mark(ScoreComponent.COOLDOWN)

        val confidence = sigmoid(totalScore)
        return Recommendation(
            track = track,
            score = totalScore,
            confidence = confidence,
            reasons = reasons.toList(),
            breakdown = breakdown
        )
    }

    fun summarizeProfile(
        profile: PiperProfile,
        limit: Int,
        nowMs: Long,
        config: PiperConfig
    ): PiperProfileSummary {
        val currentSeq = profile.totalInteractions
        val bucket = config.timeBucketAt(nowMs)
        val maturity = when {
            currentSeq < 5L -> ProfileMaturity.COLD_START
            currentSeq < 25L -> ProfileMaturity.WARMING_UP
            else -> ProfileMaturity.PERSONALIZED
        }

        val topArtists = profile.artists.values
            .filter { !it.isBlocked }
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

        return PiperProfileSummary(
            totalInteractions = profile.totalInteractions,
            maturity = maturity,
            activeTimeBucket = bucket,
            topArtists = topArtists,
            topArtistsInCurrentContext = topArtistsInContext,
            topAlbums = topAlbums,
            topTracks = topTracks,
            topTags = topTags,
            topLanguages = topLanguages,
            likedTrackIds = likedIds,
            dislikedTrackIds = dislikedIds,
            blockedArtistKeys = blockedArtists,
            blockedAlbumKeys = blockedAlbums,
            recentSearchQueries = recentQueries,
            suggestedDiscoveryQueries = discoveryQueries,
            secondaryLanguageDiscoveryQuery = secondaryLangDiscovery
        )
    }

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

        while (remaining.isNotEmpty() && selected.size < limit) {
            val hasRemainingSeedLang = preferSeedLanguage &&
                remaining.any { entry ->
                    entry.language == seedLanguage &&
                        (entry.primaryKey == null || (artistCounts[entry.primaryKey] ?: 0) < config.maxRecommendationsPerArtist) &&
                        entry.rec.score >= -0.5
                }

            val hasRemainingSecondaryLang = balanceLanguages &&
                primaryLangCount >= maxPrimaryCount &&
                remaining.any { entry ->
                    entry.language != null &&
                        entry.language != ctx.primaryLanguage &&
                        entry.language in ctx.establishedLanguages &&
                        (entry.primaryKey == null || (artistCounts[entry.primaryKey] ?: 0) < config.maxRecommendationsPerArtist) &&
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

                if (entry.primaryKey != null && count >= config.maxRecommendationsPerArtist) {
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
        request: RecommendationRequest,
        config: PiperConfig,
        ctx: ScoringContext
    ): List<Recommendation> {
        val limit = request.limit
        val desiredSlots = (limit * config.explorationRatio).roundToInt().coerceAtLeast(1)
        val rankedIds = ranked.mapTo(mutableSetOf()) { it.track.id }

        val novelCandidates = allScored
            .filter { rec ->
                rec.track.id !in rankedIds &&
                    PiperProfileUpdater.resolveTrackState(profile, rec.track)?.let { it.playCount == 0 && !it.isDisliked } ?: true
            }
            .sortedByDescending { it.score }
            .take(desiredSlots * config.explorationPoolMultiplier)

        if (novelCandidates.isEmpty()) return ranked

        // Sample from the wider pool so repeated refreshes don't always surface the same picks.
        // Seeded from the request time + profile volume: stable within a request, varied across refreshes.
        val random = Random(request.nowMs xor (profile.totalInteractions * 0x9E3779B97F4A7C15uL.toLong()))
        val novelPool = novelCandidates
            .shuffled(random)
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
                if (albumKey != null && profile.albums[albumKey]?.isBlocked == true) return@mapNotNull null
                val albumScore = albumKey?.let { profile.albums[it] }
                    ?.let { effectiveEntityAffinity(it, nowMs, currentSeq, config) * config.albumScoreWeight }
                    ?: 0.0

                val artistScores = artistKeys.mapNotNull { profile.artists[it] }
                    .map { effectiveEntityAffinity(it, nowMs, currentSeq, config) }
                val artistScore = if (artistScores.isNotEmpty()) {
                    (0.7 * artistScores.max() + 0.3 * artistScores.average()) * config.artistScoreWeight
                } else 0.0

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
            .takeWhile { (nowMs - it.timestampMs) in 0L..config.sessionWindowMs }
            .filter { it.endReason != PlaybackEndReason.SKIPPED || it.completionRatio >= config.midSkipMaxRatio }
            .flatMap { it.artistKeys }
            .distinct()
            .take(3)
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
                val artistKey = PiperNormalization.artistKey(PiperArtist(id = cand.id, name = cand.name), profile.artistsById)
                val state = artistKey?.let { profile.artists[it] }
                if (state?.isBlocked == true) return@mapNotNull null

                var score = state?.let { effectiveEntityAffinity(it, nowMs, currentSeq, config) * config.artistScoreWeight } ?: 0.0
                if (state?.isFollowed == true) {
                    score += config.followArtistBonus * 0.5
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
            .map { it to effectiveEntityAffinity(it, nowMs, currentSeq, config) }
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
            .distinctBy { it.id }
            .map { cand ->
                val combinedText = listOfNotNull(cand.title, cand.subtitle).joinToString(" ")
                val normText = PiperNormalization.normalizeText(combinedText)
                var score = 0.0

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
                    if (search.normalizedQuery.length >= 2 && matchesSearchQuery(normText, search.normalizedQuery, search.tokens)) {
                        searchBonus = maxOf(searchBonus, config.searchIntentScoreWeight * 0.7 * search.ageDecay)
                    }
                }
                cand to (score + searchBonus)
            }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    private fun sigmoid(x: Double): Double = 1.0 / (1.0 + exp(-x.coerceIn(-20.0, 20.0)))
}
