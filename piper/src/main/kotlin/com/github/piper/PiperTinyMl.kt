package com.github.piper

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

@Serializable
data class DurationPreference(
    val emaSeconds: Double = 210.0,
    val emaSqSeconds: Double = 210.0 * 210.0,
    val weight: Double = 0.0
)

@Serializable
data class PiperTinyMlState(
    val trainedSamples: Int = 0,
    val embeddingUpdates: Int = 0,
    val lastImpressionCalibratedSeq: Long = 0L,
    val emaLoss: Double = 0.6931471805599453,
    val emaAccuracy: Double = 0.5,
    val linearWeights: List<Double> = emptyList(),
    val hiddenWeights: List<Double> = emptyList(),
    val hiddenBias: List<Double> = emptyList(),
    val outputWeights: List<Double> = emptyList(),
    val linearRms: List<Double> = emptyList(),
    val hiddenRms: List<Double> = emptyList(),
    val hiddenBiasRms: List<Double> = emptyList(),
    val outputRms: List<Double> = emptyList(),
    val featureCounts: List<Double> = emptyList(),
    val globalTaste: List<Float> = emptyList(),
    val bucketTaste: Map<TimeBucket, List<Float>> = emptyMap(),
    val sessionTaste: List<Float> = emptyList(),
    val sessionUpdatedAtMs: Long = 0L,
    val entityEmbeddings: Map<String, List<Float>> = emptyMap(),
    val entityEmbeddingLastUsedMs: Map<String, Long> = emptyMap(),
    val bucketDurations: Map<TimeBucket, DurationPreference> = emptyMap()
)

internal object PiperTinyMl {
    const val FEATURE_COUNT = 20

    const val F_BIAS = 0
    const val F_TRACK_AFFINITY = 1
    const val F_ARTIST_AFFINITY = 2
    const val F_ARTIST_SHORT_TERM = 3
    const val F_ALBUM_AFFINITY = 4
    const val F_TAG_AFFINITY = 5
    const val F_LANGUAGE_AFFINITY = 6
    const val F_ERA_AFFINITY = 7
    const val F_TIME_CONTEXT = 8
    const val F_SESSION_FLOW = 9
    const val F_SEARCH_INTENT = 10
    const val F_SEED_SIMILARITY = 11
    const val F_LATENT_TASTE = 12
    const val F_FATIGUE = 13
    const val F_NOVELTY = 14
    const val F_COMPLETION_RATE = 15
    const val F_EXPLICIT_ENDORSEMENT = 16
    const val F_IS_RADIO_MODE = 17
    const val F_DURATION_AFFINITY = 18
    const val F_SESSION_MOMENTUM = 19

    private val PRIOR_LINEAR_WEIGHTS = doubleArrayOf(
        0.00, // 0: BIAS
        0.80, // 1: TRACK_AFFINITY
        1.00, // 2: ARTIST_AFFINITY
        0.65, // 3: ARTIST_SHORT_TERM
        0.50, // 4: ALBUM_AFFINITY
        0.55, // 5: TAG_AFFINITY
        0.55, // 6: LANGUAGE_AFFINITY
        0.35, // 7: ERA_AFFINITY
        0.55, // 8: TIME_CONTEXT
        0.85, // 9: SESSION_FLOW
        0.65, // 10: SEARCH_INTENT
        0.90, // 11: SEED_SIMILARITY
        0.85, // 12: LATENT_TASTE
        -0.90, // 13: FATIGUE
        0.10, // 14: NOVELTY
        0.45, // 15: COMPLETION_RATE
        1.10, // 16: EXPLICIT_ENDORSEMENT
        0.00, // 17: IS_RADIO_MODE
        0.25, // 18: DURATION_AFFINITY
        0.60  // 19: SESSION_MOMENTUM
    )

    data class Prediction(
        val probability: Double,
        val linearLogit: Double,
        val mlpResidual: Double,
        val ucbUncertainty: Double
    )

    class FeatureExtraction(
        val features: DoubleArray,
        val latentSimilarity: Double,
        val sessionMomentum: Double
    )

    data class FeatureInputs(
        val track: PiperTrack,
        val trackState: TrackAffinityState?,
        val artistKeys: List<String>,
        val artistStates: List<EntityAffinityState>,
        val albumState: EntityAffinityState?,
        val tagKeys: List<String>,
        val bucket: TimeBucket,
        val nowMs: Long,
        val isRadioMode: Boolean,
        val allowGlobalHistory: Boolean,
        val blendedTrackScore: Double,
        val combinedArtistScore: Double,
        val maxArtistShortTerm: Double,
        val blendedAlbumScore: Double,
        val meanTagScore: Double,
        val blendedLanguageScore: Double,
        val eraScore: Double,
        val contextScore: Double,
        val coOccurrenceScore: Double,
        val searchBonus: Double,
        val seedBonus: Double,
        val fatiguePenalty: Double,
        val trackLanguage: String?,
        val seedTrack: PiperTrack?,
        val seedArtistKeys: List<String>,
        val seedTagKeys: List<String>,
        val seedLanguage: String?
    )

    fun extractFeatures(
        state: PiperTinyMlState,
        inputs: FeatureInputs,
        config: PiperConfig
    ): FeatureExtraction {
        val dim = config.tinyMl.embeddingDim
        val trackEmb = composeTrackEmbedding(
            state = state,
            artistKeys = inputs.artistKeys,
            tagKeys = inputs.tagKeys,
            language = inputs.trackLanguage,
            releaseYear = inputs.track.releaseYear,
            durationMs = inputs.track.durationMs,
            dim = dim
        )
        val seedEmb = inputs.seedTrack?.let { seed ->
            composeTrackEmbedding(
                state = state,
                artistKeys = inputs.seedArtistKeys,
                tagKeys = inputs.seedTagKeys,
                language = inputs.seedLanguage,
                releaseYear = seed.releaseYear,
                durationMs = seed.durationMs,
                dim = dim
            )
        }
        val queryVec = buildQueryTasteVector(
            state = state,
            bucket = inputs.bucket,
            nowMs = inputs.nowMs,
            isRadioMode = inputs.isRadioMode,
            seedEmbedding = seedEmb,
            allowGlobalHistory = inputs.allowGlobalHistory,
            config = config
        )
        val latentSim = if (hasNorm(trackEmb) && hasNorm(queryVec)) {
            cosineSimilarity(trackEmb, queryVec).coerceIn(-1.0, 1.0)
        } else {
            0.0
        }

        val sessionDecay = sessionDecayFactor(state, inputs.nowMs, config).toDouble()
        val sessionVec = decayedSessionVector(state, inputs.nowMs, config)
        val sessionMomentum = if (inputs.allowGlobalHistory && hasNorm(trackEmb) && hasNorm(sessionVec)) {
            (cosineSimilarity(trackEmb, sessionVec) * sessionDecay).coerceIn(-1.0, 1.0)
        } else {
            0.0
        }

        val x = DoubleArray(FEATURE_COUNT)
        x[F_BIAS] = 1.0

        val posMask = inputs.allowGlobalHistory
        x[F_TRACK_AFFINITY] = maskPositive(tanh(inputs.blendedTrackScore / 4.0), posMask)
        x[F_ARTIST_AFFINITY] = maskPositive(tanh(inputs.combinedArtistScore / 4.0), posMask)
        x[F_ARTIST_SHORT_TERM] = maskPositive(tanh(inputs.maxArtistShortTerm / 3.0), posMask)
        x[F_ALBUM_AFFINITY] = maskPositive(tanh(inputs.blendedAlbumScore / 3.0), posMask)
        x[F_TAG_AFFINITY] = maskPositive(tanh(inputs.meanTagScore / 2.5), posMask)
        x[F_LANGUAGE_AFFINITY] = maskPositive(tanh(inputs.blendedLanguageScore / 3.0), posMask)
        x[F_ERA_AFFINITY] = maskPositive(tanh(inputs.eraScore / 2.5), posMask)
        x[F_TIME_CONTEXT] = maskPositive(tanh(inputs.contextScore / 2.0), posMask)
        x[F_SESSION_FLOW] = tanh(inputs.coOccurrenceScore / 2.5)
        x[F_SEARCH_INTENT] = if (posMask || inputs.searchBonus < 0.0) tanh(inputs.searchBonus / 2.0) else 0.0
        x[F_SEED_SIMILARITY] = tanh(inputs.seedBonus / 2.5)
        x[F_LATENT_TASTE] = if (posMask || latentSim < 0.0) latentSim else 0.0

        val maxFatigue = config.maxImpressionFatiguePenalty.coerceAtLeast(0.1)
        x[F_FATIGUE] = (inputs.fatiguePenalty / maxFatigue).coerceIn(0.0, 1.0)

        val playCount = inputs.trackState?.playCount ?: 0
        x[F_NOVELTY] = if (playCount <= 0) 1.0 else (1.0 / (1.0 + playCount))

        x[F_COMPLETION_RATE] = if (inputs.trackState != null && playCount > 0) {
            (inputs.trackState.completionCount + 0.5) / (playCount + 1.0)
        } else {
            0.5
        }

        val isDislikedOrBlocked = inputs.trackState?.isDisliked == true ||
                inputs.artistStates.any { it.isBlocked } ||
                inputs.albumState?.isBlocked == true
        val isLikedOrFollowed = inputs.trackState?.isLiked == true ||
                inputs.artistStates.any { it.isFollowed && !it.isBlocked }
        x[F_EXPLICIT_ENDORSEMENT] = when {
            isDislikedOrBlocked -> -1.0
            isLikedOrFollowed && posMask -> 1.0
            else -> 0.0
        }

        x[F_IS_RADIO_MODE] = if (inputs.isRadioMode) 1.0 else 0.0
        x[F_DURATION_AFFINITY] = if (posMask) {
            computeDurationAffinity(state, inputs.bucket, inputs.track.durationMs)
        } else {
            0.0
        }
        x[F_SESSION_MOMENTUM] = sessionMomentum

        return FeatureExtraction(
            features = x,
            latentSimilarity = latentSim,
            sessionMomentum = sessionMomentum
        )
    }

    fun predict(
        state: PiperTinyMlState,
        features: DoubleArray,
        config: PiperConfig
    ): Prediction {
        val hiddenUnits = config.tinyMl.hiddenUnits
        val linearInit = isLinearInitialized(state)
        val mlpInit = isMlpInitialized(state, hiddenUnits)

        val linW = if (linearInit) state.linearWeights else PRIOR_LINEAR_WEIGHTS.toList()
        val hidW = if (mlpInit) state.hiddenWeights else defaultHiddenWeights(hiddenUnits)
        val hidB = if (mlpInit) state.hiddenBias else defaultHiddenBias(hiddenUnits)
        val outW = if (mlpInit) state.outputWeights else defaultOutputWeights(hiddenUnits)

        var linear = 0.0
        for (j in 0 until FEATURE_COUNT) {
            linear += linW[j] * features[j]
        }

        var mlp = 0.0
        for (k in 0 until hiddenUnits) {
            var z = hidB[k]
            val rowOffset = k * FEATURE_COUNT
            for (j in 0 until FEATURE_COUNT) {
                z += hidW[rowOffset + j] * features[j]
            }
            val h = tanh(z)
            mlp += outW[k] * h
        }

        val logit = (linear + mlp).coerceIn(-12.0, 12.0)
        val prob = sigmoid(logit)

        var varianceSum = 0.0
        val counts = state.featureCounts
        for (j in 1 until FEATURE_COUNT) { // skip bias
            val n = counts.getOrNull(j) ?: 0.0
            val xj = features[j]
            varianceSum += (xj * xj) / (1.0 + n)
        }
        val ucb = sqrt(varianceSum)

        return Prediction(
            probability = prob,
            linearLogit = linear,
            mlpResidual = mlp,
            ucbUncertainty = ucb
        )
    }

    fun trainOnline(
        state: PiperTinyMlState,
        features: DoubleArray,
        targetLabel: Double,
        sampleWeight: Double,
        config: PiperConfig
    ): PiperTinyMlState {
        if (!config.tinyMl.enabled || sampleWeight <= 0.0) return state
        val mlCfg = config.tinyMl
        val H = mlCfg.hiddenUnits
        val initialized = ensureWeights(state, H)

        val linW = initialized.linearWeights.toDoubleArray()
        val hidW = initialized.hiddenWeights.toDoubleArray()
        val hidB = initialized.hiddenBias.toDoubleArray()
        val outW = initialized.outputWeights.toDoubleArray()
        val linRms = initialized.linearRms.toDoubleArray()
        val hidRms = initialized.hiddenRms.toDoubleArray()
        val hidBRms = initialized.hiddenBiasRms.toDoubleArray()
        val outRms = initialized.outputRms.toDoubleArray()
        val counts = initialized.featureCounts.toDoubleArray()

        // Forward pass
        var linear = 0.0
        for (j in 0 until FEATURE_COUNT) {
            linear += linW[j] * features[j]
        }
        val hiddenActs = DoubleArray(H)
        var mlp = 0.0
        for (k in 0 until H) {
            var z = hidB[k]
            val offset = k * FEATURE_COUNT
            for (j in 0 until FEATURE_COUNT) {
                z += hidW[offset + j] * features[j]
            }
            val h = tanh(z)
            hiddenActs[k] = h
            mlp += outW[k] * h
        }

        val logit = (linear + mlp).coerceIn(-12.0, 12.0)
        val prob = sigmoid(logit)
        val y = targetLabel.coerceIn(0.0, 1.0)

        // Loss & accuracy tracking
        val eps = 1e-7
        val pClip = prob.coerceIn(eps, 1.0 - eps)
        val loss = -(y * ln(pClip) + (1.0 - y) * ln(1.0 - pClip))
        val correct = if ((prob >= 0.5 && y >= 0.5) || (prob < 0.5 && y < 0.5)) 1.0 else 0.0
        val emaAlpha = 0.05
        val newEmaLoss = if (initialized.trainedSamples == 0) loss else {
            (1.0 - emaAlpha) * initialized.emaLoss + emaAlpha * loss
        }
        val newEmaAcc = if (initialized.trainedSamples == 0) correct else {
            (1.0 - emaAlpha) * initialized.emaAccuracy + emaAlpha * correct
        }

        // Backward pass (binary cross-entropy wrt logit)
        val dLogit = ((prob - y) * sampleWeight).coerceIn(-2.0, 2.0)
        val lr = mlCfg.learningRate
        val mlpLr = lr * 0.85
        val l2 = mlCfg.l2Decay
        val rho = mlCfg.rmsDecay
        val oneMinusRho = 1.0 - rho
        val rmsEps = 1e-6

        // Snapshot outputWeights before update for hidden backprop
        val oldOutW = outW.copyOf()

        // 1. Update linear skip connection (bias unregularized)
        for (j in 0 until FEATURE_COUNT) {
            val reg = if (j == F_BIAS) 0.0 else l2 * (linW[j] - PRIOR_LINEAR_WEIGHTS[j])
            val grad = (dLogit * features[j] + reg).coerceIn(-2.0, 2.0)
            linRms[j] = rho * linRms[j] + oneMinusRho * grad * grad
            val step = lr * grad / (sqrt(linRms[j]) + rmsEps)
            linW[j] = (linW[j] - step).coerceIn(-5.0, 5.0)
            counts[j] = (counts[j] * 0.996) + abs(features[j]) * sampleWeight
        }

        // 2. Update MLP output & hidden layers
        for (k in 0 until H) {
            val h = hiddenActs[k]
            val gradOut = (dLogit * h + l2 * outW[k]).coerceIn(-2.0, 2.0)
            outRms[k] = rho * outRms[k] + oneMinusRho * gradOut * gradOut
            outW[k] = (outW[k] - mlpLr * gradOut / (sqrt(outRms[k]) + rmsEps)).coerceIn(-3.0, 3.0)

            val dZ = (dLogit * oldOutW[k] * (1.0 - h * h)).coerceIn(-2.0, 2.0)
            val gradB = (dZ + l2 * hidB[k]).coerceIn(-2.0, 2.0)
            hidBRms[k] = rho * hidBRms[k] + oneMinusRho * gradB * gradB
            hidB[k] = (hidB[k] - mlpLr * gradB / (sqrt(hidBRms[k]) + rmsEps)).coerceIn(-2.0, 2.0)

            val offset = k * FEATURE_COUNT
            for (j in 0 until FEATURE_COUNT) {
                val idx = offset + j
                val gradW = (dZ * features[j] + l2 * hidW[idx]).coerceIn(-2.0, 2.0)
                hidRms[idx] = rho * hidRms[idx] + oneMinusRho * gradW * gradW
                hidW[idx] = (hidW[idx] - mlpLr * gradW / (sqrt(hidRms[idx]) + rmsEps)).coerceIn(-3.0, 3.0)
            }
        }

        return initialized.copy(
            trainedSamples = initialized.trainedSamples + 1,
            emaLoss = newEmaLoss,
            emaAccuracy = newEmaAcc,
            linearWeights = linW.toList(),
            hiddenWeights = hidW.toList(),
            hiddenBias = hidB.toList(),
            outputWeights = outW.toList(),
            linearRms = linRms.toList(),
            hiddenRms = hidRms.toList(),
            hiddenBiasRms = hidBRms.toList(),
            outputRms = outRms.toList(),
            featureCounts = counts.toList()
        )
    }

    fun trainEmbeddingsAndDurations(
        state: PiperTinyMlState,
        profile: PiperProfile,
        track: PiperTrack,
        artistKeys: List<String>,
        tagKeys: List<String>,
        trackLanguage: String?,
        bucket: TimeBucket,
        nowMs: Long,
        isPositive: Boolean,
        strength: Double,
        config: PiperConfig
    ): PiperTinyMlState {
        if (!config.tinyMl.enabled || strength <= 0.0) return state
        val mlCfg = config.tinyMl
        val dim = mlCfg.embeddingDim
        val eta = mlCfg.embeddingLearningRate * strength.coerceIn(0.1, 2.0)

        val components = trackEntityComponents(
            artistKeys = artistKeys,
            tagKeys = tagKeys,
            language = trackLanguage,
            releaseYear = track.releaseYear,
            durationMs = track.durationMs
        )

        val dirtyEmbeddings = HashMap<String, FloatArray>()
        val lastUsed = state.entityEmbeddingLastUsedMs.toMutableMap()

        fun getVec(key: String): FloatArray =
            dirtyEmbeddings[key]
                ?: state.entityEmbeddings[key]?.toFloatArray()
                ?: baseVector(key, dim)

        fun composeFromMap(items: List<Pair<String, Double>>): FloatArray {
            val acc = FloatArray(dim)
            for ((k, w) in items) {
                val v = getVec(k)
                for (d in 0 until dim) acc[d] += (v[d] * w).toFloat()
            }
            normalizeInPlace(acc)
            return acc
        }

        val trackVec = composeFromMap(components)
        if (!hasNorm(trackVec)) return state

        val globalVec = toFloatArrayOrZero(state.globalTaste, dim)
        val bucketVec = toFloatArrayOrZero(state.bucketTaste[bucket], dim)
        val sessionVec = decayedSessionVector(state, nowMs, config)

        // Compute target taste vector before moving it
        val mixTaste = FloatArray(dim)
        for (d in 0 until dim) {
            mixTaste[d] = (0.45f * globalVec[d]) + (0.35f * bucketVec[d]) + (0.20f * sessionVec[d])
        }
        normalizeInPlace(mixTaste)

        if (isPositive) {
            moveToward(globalVec, trackVec, (eta * 0.40).toFloat(), maxNorm = 1.5f)
            moveToward(bucketVec, trackVec, (eta * 0.65).toFloat(), maxNorm = 1.5f)
            moveToward(sessionVec, trackVec, (eta * 0.90).toFloat(), maxNorm = 1.5f)

            val entityAnchor = if (hasNorm(mixTaste)) mixTaste else trackVec
            for ((key, weight) in components) {
                val vec = getVec(key)
                moveToward(vec, entityAnchor, (eta * 0.55 * weight).toFloat(), maxNorm = 1.5f)
                dirtyEmbeddings[key] = vec
                lastUsed[key] = nowMs
            }
        } else {
            // Negative feedback strongly shifts immediate session taste, moderately shifts bucket, gently nudges global
            moveAway(sessionVec, trackVec, (eta * 0.85).toFloat(), maxNorm = 1.5f)
            moveAway(bucketVec, trackVec, (eta * 0.35).toFloat(), maxNorm = 1.5f)
            moveAway(globalVec, trackVec, (eta * 0.12).toFloat(), maxNorm = 1.5f)

            if (hasNorm(sessionVec)) {
                for ((key, weight) in components) {
                    val vec = getVec(key)
                    moveAway(vec, sessionVec, (eta * 0.25 * weight).toFloat(), maxNorm = 1.5f)
                    dirtyEmbeddings[key] = vec
                    lastUsed[key] = nowMs
                }
            }
        }

        // Session contrastive skip-gram alignment with recent positive tracks in the same session window
        val recentAnchors = profile.recentHistory
            .asReversed()
            .asSequence()
            .takeWhile { (nowMs - it.timestampMs) in 0L..config.sessionWindowMs }
            .filter { it.trackId != track.id && it.completionRatio >= 0.55 }
            .take(3)
            .toList()

        for (anchor in recentAnchors) {
            val anchorTrack = profile.tracks[anchor.trackId]
            val anchorTags = anchorTrack?.tags?.map { PiperNormalization.tagKey(it) }.orEmpty()
            val anchorLang = anchorTrack?.language
            val anchorYear = anchorTrack?.releaseYear
            val anchorComps = trackEntityComponents(
                artistKeys = anchor.artistKeys,
                tagKeys = anchorTags,
                language = anchorLang,
                releaseYear = anchorYear,
                durationMs = null
            )
            if (anchorComps.isEmpty()) continue
            val anchorVec = composeFromMap(anchorComps)
            if (!hasNorm(anchorVec)) continue

            val elapsedMs = (nowMs - anchor.timestampMs).coerceAtLeast(0L).toDouble()
            val proximity = exp(-elapsedMs / (15.0 * 60_000.0))
            val dot = dot(trackVec, anchorVec).coerceIn(-4.0, 4.0)
            val predSim = sigmoid(dot)

            if (isPositive) {
                val sgnsGrad = (1.0 - predSim) * eta * 0.65 * proximity
                for ((key, weight) in components) {
                    val vec = getVec(key)
                    moveToward(vec, anchorVec, (sgnsGrad * weight).toFloat(), maxNorm = 1.5f)
                    dirtyEmbeddings[key] = vec
                    lastUsed[key] = nowMs
                }
                for ((key, weight) in anchorComps) {
                    val vec = getVec(key)
                    moveToward(vec, trackVec, (sgnsGrad * weight).toFloat(), maxNorm = 1.5f)
                    dirtyEmbeddings[key] = vec
                    lastUsed[key] = nowMs
                }
            } else {
                val negGrad = predSim * eta * 0.40 * proximity
                for ((key, weight) in components) {
                    val vec = getVec(key)
                    moveAway(vec, anchorVec, (negGrad * weight).toFloat(), maxNorm = 1.5f)
                    dirtyEmbeddings[key] = vec
                    lastUsed[key] = nowMs
                }
            }
        }

        // Update learned duration preference per TimeBucket
        val updatedDurations = updateDurationPreference(
            current = state.bucketDurations,
            bucket = bucket,
            durationMs = track.durationMs,
            isPositive = isPositive,
            strength = strength
        )

        // Merge only dirty embeddings, then prune if needed
        val mergedEmbeddings = if (dirtyEmbeddings.isEmpty()) {
            state.entityEmbeddings
        } else {
            state.entityEmbeddings.toMutableMap().apply {
                for ((k, v) in dirtyEmbeddings) {
                    put(k, v.toList())
                }
            }
        }

        val maxEnt = mlCfg.maxEntityEmbeddings
        val prunedEmbeddings: Map<String, List<Float>>
        val prunedLastUsed: Map<String, Long>
        if (mergedEmbeddings.size > maxEnt) {
            val keepKeys = lastUsed.entries
                .sortedByDescending { it.value }
                .take(maxEnt)
                .mapTo(HashSet()) { it.key }
            prunedEmbeddings = mergedEmbeddings.filterKeys { it in keepKeys }
            prunedLastUsed = lastUsed.filterKeys { it in keepKeys }
        } else {
            prunedEmbeddings = mergedEmbeddings
            prunedLastUsed = lastUsed
        }

        val updatedBucketTaste = state.bucketTaste.toMutableMap()
        updatedBucketTaste[bucket] = bucketVec.toList()

        return state.copy(
            embeddingUpdates = state.embeddingUpdates + 1,
            globalTaste = globalVec.toList(),
            bucketTaste = updatedBucketTaste,
            sessionTaste = sessionVec.toList(),
            sessionUpdatedAtMs = nowMs,
            entityEmbeddings = prunedEmbeddings,
            entityEmbeddingLastUsedMs = prunedLastUsed,
            bucketDurations = updatedDurations
        )
    }

    fun entityTasteAlignment(
        profile: PiperProfile,
        entityKey: String,
        bucket: TimeBucket,
        nowMs: Long,
        config: PiperConfig
    ): Double {
        val state = profile.tinyMl
        if (state.embeddingUpdates < 3) return 0.0
        val emb = state.entityEmbeddings[entityKey]?.toFloatArray() ?: return 0.0
        val queryVec = buildQueryTasteVector(
            state = state,
            bucket = bucket,
            nowMs = nowMs,
            isRadioMode = false,
            seedEmbedding = null,
            allowGlobalHistory = true,
            config = config
        )
        if (!hasNorm(emb) || !hasNorm(queryVec)) return 0.0
        return cosineSimilarity(emb, queryVec).coerceIn(-1.0, 1.0)
    }

    fun seedFromLegacyProfile(profile: PiperProfile, config: PiperConfig): PiperTinyMlState {
        if (profile.tracks.isEmpty() && profile.artists.isEmpty()) return profile.tinyMl
        var state = profile.tinyMl
        val topTracks = profile.tracks.values
            .asSequence()
            .filter { !it.isDisliked && (it.isLiked || it.completionCount > 0 || it.affinityScore > 0.5) }
            .sortedBy { it.lastInteractedAtMs }
            .take(60)
            .toList()

        for (t in topTracks) {
            val synthetic = PiperTrack(
                id = t.trackId,
                title = t.title,
                artists = t.artistKeys.mapNotNull { k ->
                    profile.artists[k]?.let { PiperArtist(name = it.displayName) }
                },
                tags = t.tags,
                releaseYear = t.releaseYear,
                language = t.language
            )
            val ts = t.lastInteractedAtMs.takeIf { it > 0L } ?: profile.updatedAtMs
            val bucket = config.timeBucketAt(ts)
            val tagKeys = synthetic.allTags.map { PiperNormalization.tagKey(it) }
            val strength = (0.6 + (t.completionCount.coerceAtMost(3) * 0.2) + if (t.isLiked) 0.5 else 0.0)
            state = trainEmbeddingsAndDurations(
                state = state,
                profile = profile,
                track = synthetic,
                artistKeys = t.artistKeys,
                tagKeys = tagKeys,
                trackLanguage = t.language,
                bucket = bucket,
                nowMs = ts,
                isPositive = true,
                strength = strength,
                config = config
            )
        }
        return state
    }

    fun prune(state: PiperTinyMlState, config: PiperConfig): PiperTinyMlState {
        val maxEnt = config.tinyMl.maxEntityEmbeddings
        if (state.entityEmbeddings.size <= maxEnt) return state
        val keepKeys = state.entityEmbeddingLastUsedMs.entries
            .sortedByDescending { it.value }
            .take(maxEnt)
            .mapTo(HashSet()) { it.key }
        return state.copy(
            entityEmbeddings = state.entityEmbeddings.filterKeys { it in keepKeys },
            entityEmbeddingLastUsedMs = state.entityEmbeddingLastUsedMs.filterKeys { it in keepKeys }
        )
    }

    private fun updateDurationPreference(
        current: Map<TimeBucket, DurationPreference>,
        bucket: TimeBucket,
        durationMs: Long?,
        isPositive: Boolean,
        strength: Double
    ): Map<TimeBucket, DurationPreference> {
        if (durationMs == null || durationMs !in 15_000L..1_800_000L) return current
        val sec = durationMs / 1000.0
        val prev = current[bucket] ?: DurationPreference()
        val updated = if (isPositive) {
            val alpha = (0.15 * strength).coerceIn(0.05, 0.30)
            if (prev.weight <= 0.0) {
                DurationPreference(
                    emaSeconds = sec,
                    emaSqSeconds = sec * sec,
                    weight = 1.0
                )
            } else {
                val newMean = (1.0 - alpha) * prev.emaSeconds + alpha * sec
                val newSq = (1.0 - alpha) * prev.emaSqSeconds + alpha * (sec * sec)
                DurationPreference(
                    emaSeconds = newMean,
                    emaSqSeconds = newSq,
                    weight = (prev.weight + strength).coerceAtMost(100.0)
                )
            }
        } else {
            // Mild repulsion only if far from current mean
            if (prev.weight < 2.0) return current
            val diff = prev.emaSeconds - sec
            val alpha = (0.04 * strength).coerceIn(0.01, 0.10)
            val newMean = (prev.emaSeconds + alpha * diff).coerceIn(45.0, 900.0)
            prev.copy(emaSeconds = newMean)
        }
        return current + (bucket to updated)
    }

    private fun computeDurationAffinity(
        state: PiperTinyMlState,
        bucket: TimeBucket,
        durationMs: Long?
    ): Double {
        if (durationMs == null || durationMs <= 0L) return 0.0
        val pref = state.bucketDurations[bucket] ?: return 0.0
        if (pref.weight < 3.0) return 0.0
        val sec = durationMs / 1000.0
        val variance = (pref.emaSqSeconds - pref.emaSeconds * pref.emaSeconds).coerceAtLeast(3600.0)
        val std = sqrt(variance).coerceIn(45.0, 240.0)
        val z = (sec - pref.emaSeconds) / std
        // Maps z=0 -> +1.0, z=1 -> +0.21, z>=2 -> negative
        return (2.0 * exp(-0.5 * z * z) - 1.0).coerceIn(-1.0, 1.0)
    }

    private fun composeTrackEmbedding(
        state: PiperTinyMlState,
        artistKeys: List<String>,
        tagKeys: List<String>,
        language: String?,
        releaseYear: Int?,
        durationMs: Long?,
        dim: Int
    ): FloatArray {
        val comps = trackEntityComponents(artistKeys, tagKeys, language, releaseYear, durationMs)
        if (comps.isEmpty()) return FloatArray(dim)
        val acc = FloatArray(dim)
        for ((key, w) in comps) {
            val vec = state.entityEmbeddings[key]?.toFloatArray() ?: continue
            for (d in 0 until dim) {
                acc[d] += (vec[d] * w).toFloat()
            }
        }
        normalizeInPlace(acc)
        return acc
    }

    private fun trackEntityComponents(
        artistKeys: List<String>,
        tagKeys: List<String>,
        language: String?,
        releaseYear: Int?,
        durationMs: Long?
    ): List<Pair<String, Double>> = buildList {
        if (artistKeys.isNotEmpty()) {
            val rawWeights = List(artistKeys.size) { idx -> if (idx == 0) 1.0 else 0.55 }
            val sum = rawWeights.sum().coerceAtLeast(1.0)
            artistKeys.forEachIndexed { idx, key ->
                add(key to (0.50 * rawWeights[idx] / sum))
            }
        }
        if (tagKeys.isNotEmpty()) {
            val perTag = 0.30 / tagKeys.size
            tagKeys.forEach { add(it to perTag) }
        }
        language?.let { lang ->
            add(PiperLanguage.languageKey(lang) to 0.12)
        }
        releaseYear?.takeIf { it in 1900..2100 }?.let { year ->
            val decade = (year / 10) * 10
            add("era:$decade" to 0.08)
        }
        durationMs?.takeIf { it > 0L }?.let { ms ->
            val bucketKey = when {
                ms < 120_000L -> "dur:short"
                ms <= 300_000L -> "dur:medium"
                else -> "dur:long"
            }
            add(bucketKey to 0.05)
        }
    }

    private fun buildQueryTasteVector(
        state: PiperTinyMlState,
        bucket: TimeBucket,
        nowMs: Long,
        isRadioMode: Boolean,
        seedEmbedding: FloatArray?,
        allowGlobalHistory: Boolean,
        config: PiperConfig
    ): FloatArray {
        val dim = config.tinyMl.embeddingDim
        val globalVec = toFloatArrayOrZero(state.globalTaste, dim)
        val bucketVec = toFloatArrayOrZero(state.bucketTaste[bucket], dim)
        val sessionVec = decayedSessionVector(state, nowMs, config)

        val out = FloatArray(dim)
        if (isRadioMode && seedEmbedding != null && hasNorm(seedEmbedding)) {
            if (allowGlobalHistory) {
                for (d in 0 until dim) {
                    out[d] = (0.55f * seedEmbedding[d]) + (0.25f * sessionVec[d]) + (0.20f * bucketVec[d])
                }
            } else {
                System.arraycopy(seedEmbedding, 0, out, 0, dim)
            }
        } else if (allowGlobalHistory) {
            for (d in 0 until dim) {
                out[d] = (0.45f * globalVec[d]) + (0.35f * bucketVec[d]) + (0.20f * sessionVec[d])
            }
        }
        normalizeInPlace(out)
        return out
    }

    private fun sessionDecayFactor(state: PiperTinyMlState, nowMs: Long, config: PiperConfig): Float {
        if (state.sessionUpdatedAtMs <= 0L || nowMs <= state.sessionUpdatedAtMs) return 1.0f
        val elapsed = (nowMs - state.sessionUpdatedAtMs).toDouble()
        val halfLife = config.tinyMl.sessionMomentumHalfLifeMs.toDouble().coerceAtLeast(1.0)
        return 0.5.pow(elapsed / halfLife).toFloat()
    }

    private fun decayedSessionVector(state: PiperTinyMlState, nowMs: Long, config: PiperConfig): FloatArray {
        val dim = config.tinyMl.embeddingDim
        val raw = toFloatArrayOrZero(state.sessionTaste, dim)
        if (!hasNorm(raw)) return raw
        val decay = sessionDecayFactor(state, nowMs, config)
        if (decay < 1.0f) {
            for (d in 0 until dim) raw[d] *= decay
        }
        return raw
    }

    private fun ensureWeights(state: PiperTinyMlState, hiddenUnits: Int): PiperTinyMlState {
        val linearInit = isLinearInitialized(state)
        val mlpInit = isMlpInitialized(state, hiddenUnits)
        if (linearInit && mlpInit) return state

        return state.copy(
            linearWeights = if (linearInit) state.linearWeights else PRIOR_LINEAR_WEIGHTS.toList(),
            linearRms = if (linearInit) state.linearRms else List(FEATURE_COUNT) { 0.0 },
            featureCounts = if (state.featureCounts.size == FEATURE_COUNT) state.featureCounts else List(FEATURE_COUNT) { 0.0 },
            hiddenWeights = if (mlpInit) state.hiddenWeights else defaultHiddenWeights(hiddenUnits),
            hiddenBias = if (mlpInit) state.hiddenBias else defaultHiddenBias(hiddenUnits),
            outputWeights = if (mlpInit) state.outputWeights else defaultOutputWeights(hiddenUnits),
            hiddenRms = if (mlpInit) state.hiddenRms else List(hiddenUnits * FEATURE_COUNT) { 0.0 },
            hiddenBiasRms = if (mlpInit) state.hiddenBiasRms else List(hiddenUnits) { 0.0 },
            outputRms = if (mlpInit) state.outputRms else List(hiddenUnits) { 0.0 }
        )
    }

    private fun isLinearInitialized(state: PiperTinyMlState): Boolean =
        state.linearWeights.size == FEATURE_COUNT &&
                state.linearRms.size == FEATURE_COUNT &&
                state.featureCounts.size == FEATURE_COUNT

    private fun isMlpInitialized(state: PiperTinyMlState, hiddenUnits: Int): Boolean =
        state.hiddenWeights.size == hiddenUnits * FEATURE_COUNT &&
                state.hiddenBias.size == hiddenUnits &&
                state.outputWeights.size == hiddenUnits &&
                state.hiddenRms.size == hiddenUnits * FEATURE_COUNT &&
                state.hiddenBiasRms.size == hiddenUnits &&
                state.outputRms.size == hiddenUnits

    private fun defaultHiddenWeights(hiddenUnits: Int): List<Double> {
        var seed = 0x50495045524D4C21L
        val out = ArrayList<Double>(hiddenUnits * FEATURE_COUNT)
        for (unused in 0 until (hiddenUnits * FEATURE_COUNT)) {
            seed = splitMix64(seed)
            val unit = ((seed ushr 11).toDouble() / (1L shl 53).toDouble()) * 2.0 - 1.0
            out.add(unit * 0.12)
        }
        return out
    }

    private fun defaultHiddenBias(hiddenUnits: Int): List<Double> = List(hiddenUnits) { 0.0 }

    private fun defaultOutputWeights(hiddenUnits: Int): List<Double> =
        List(hiddenUnits) { k -> if (k % 2 == 0) 0.015 else -0.015 }

    private fun baseVector(key: String, dim: Int): FloatArray {
        var h = fnv1a64(key)
        val vec = FloatArray(dim)
        for (d in 0 until dim) {
            h = splitMix64(h + d * 0x9E3779B97F4A7C15uL.toLong())
            val unit = ((h ushr 11).toDouble() / (1L shl 53).toDouble()) * 2.0 - 1.0
            vec[d] = (unit * 0.18).toFloat()
        }
        return vec
    }

    private fun fnv1a64(text: String): Long {
        var hash = -0x340d631b7bdddcdbL
        for (ch in text) {
            hash = hash xor ch.code.toLong()
            hash *= 0x100000001b3L
        }
        return hash
    }

    private fun splitMix64(x: Long): Long {
        var z = x + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    private fun toFloatArrayOrZero(list: List<Float>?, dim: Int): FloatArray {
        if (list == null || list.size != dim) return FloatArray(dim)
        return FloatArray(dim) { i -> list[i] }
    }

    private fun moveToward(target: FloatArray, direction: FloatArray, step: Float, maxNorm: Float) {
        for (i in target.indices) {
            target[i] = target[i] * 0.999f + step * (direction[i] - target[i])
        }
        clampNormInPlace(target, maxNorm)
    }

    private fun moveAway(target: FloatArray, awayFrom: FloatArray, step: Float, maxNorm: Float) {
        for (i in target.indices) {
            target[i] = target[i] * 0.999f - step * awayFrom[i]
        }
        clampNormInPlace(target, maxNorm)
    }

    private fun clampNormInPlace(vec: FloatArray, maxNorm: Float) {
        var sq = 0.0
        for (v in vec) sq += v * v
        val norm = sqrt(sq)
        if (norm > maxNorm && norm > 1e-8) {
            val scale = (maxNorm / norm).toFloat()
            for (i in vec.indices) vec[i] *= scale
        }
    }

    private fun normalizeInPlace(vec: FloatArray) {
        var sq = 0.0
        for (v in vec) sq += v * v
        val norm = sqrt(sq)
        if (norm > 1e-7) {
            val inv = (1.0 / norm).toFloat()
            for (i in vec.indices) vec[i] *= inv
        }
    }

    private fun hasNorm(vec: FloatArray): Boolean {
        var sq = 0.0
        for (v in vec) sq += v * v
        return sq > 1e-10
    }

    private fun dot(a: FloatArray, b: FloatArray): Double {
        var s = 0.0
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Double {
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na * nb)
        return if (denom > 1e-8) (dot / denom).coerceIn(-1.0, 1.0) else 0.0
    }

    private fun maskPositive(value: Double, allowPositive: Boolean): Double =
        if (allowPositive || value < 0.0) value else 0.0

    private fun sigmoid(x: Double): Double = when {
        x >= 35.0 -> 1.0
        x <= -35.0 -> 0.0
        else -> 1.0 / (1.0 + exp(-x))
    }
}