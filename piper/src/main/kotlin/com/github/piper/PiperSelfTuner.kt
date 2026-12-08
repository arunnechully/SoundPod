package com.github.piper

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.hours

@Serializable
data class PiperTuning(
    val explorationRatio: Double,
    val impressionFatiguePenaltyPerMiss: Double,

    val suggestedPlays: Int = 0,
    val suggestedEarlySkipRate: Double = 0.0,
    val suggestedCompletionRate: Double = 0.0,
    val matureImpressions: Int = 0,
    val impressionHitRate: Double = 0.0,
    val basedOnSeq: Long = 0L,
    val generation: Int = 0,
    val mlExplorationWeight: Double = 0.65,
    val mlTrainedSamples: Int = 0,
    val mlAccuracy: Double = 0.5,
    val mlLogLoss: Double = 0.693147
)

object PiperTuningSerializer {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(tuning: PiperTuning): String = json.encodeToString(PiperTuning.serializer(), tuning)

    fun decode(raw: String): PiperTuning = json.decodeFromString(PiperTuning.serializer(), raw)
}

object PiperSelfTuner {
    const val MIN_SUGGESTED_PLAYS = 30
    const val MIN_MATURE_IMPRESSIONS = 50
    private const val SMOOTHING = 0.3
    private const val MAX_IMPRESSION_CALIBRATIONS_PER_REVIEW = 60
    private val impressionWindowMs = 24.hours.inWholeMilliseconds

    private data class OpenImpression(
        val seq: Long,
        val timestampMs: Long,
        val track: PiperTrack
    )

    fun tune(
        base: PiperConfig,
        entries: List<PiperJournalEntry>,
        previous: PiperTuning? = null
    ): PiperTuning = tuneAndCalibrate(base, entries, previous, profile = null).first

    fun tuneAndCalibrate(
        base: PiperConfig,
        entries: List<PiperJournalEntry>,
        previous: PiperTuning? = null,
        profile: PiperProfile? = null
    ): Pair<PiperTuning, PiperProfile?> {
        var suggestedPlays = 0
        var suggestedEarlySkips = 0
        var suggestedCompletions = 0

        // trackId -> open impressions shown and not yet played
        val openImpressions = HashMap<String, ArrayDeque<OpenImpression>>()
        val matureMisses = ArrayList<OpenImpression>()
        var impressionHits = 0
        var lastTimestamp = 0L

        for (entry in entries) {
            val event = entry.event
            lastTimestamp = maxOf(lastTimestamp, event.timestampMs)
            when (event) {
                is PiperEvent.RecommendationsShown -> for (track in event.tracks) {
                    openImpressions.getOrPut(track.id) { ArrayDeque() }
                        .addLast(OpenImpression(entry.seq, event.timestampMs, track))
                }

                is PiperEvent.TrackPlayed -> {
                    val outcome = PiperProfileUpdater.classifyPlay(
                        event.listenedMs, event.trackDurationMs, event.endReason, base
                    )
                    if (event.sourceContext == InteractionContext.RECOMMENDATION ||
                        event.sourceContext == InteractionContext.RADIO_AUTOPLAY
                    ) {
                        suggestedPlays++
                        if (outcome == PiperProfileUpdater.PlaybackOutcome.EARLY_SKIP) suggestedEarlySkips++
                        if (outcome == PiperProfileUpdater.PlaybackOutcome.COMPLETED) suggestedCompletions++
                    }
                    val shown = openImpressions[event.track.id]
                    if (shown != null && outcome != PiperProfileUpdater.PlaybackOutcome.EARLY_SKIP) {
                        val iterator = shown.iterator()
                        while (iterator.hasNext()) {
                            val imp = iterator.next()
                            if (event.timestampMs - imp.timestampMs in 0L..impressionWindowMs) {
                                impressionHits++
                                iterator.remove()
                            }
                        }
                        if (shown.isEmpty()) openImpressions.remove(event.track.id)
                    }
                }

                else -> Unit
            }
        }

        // Unresolved impressions only count as misses once the play window has passed.
        for (shown in openImpressions.values) {
            for (imp in shown) {
                if (lastTimestamp - imp.timestampMs > impressionWindowMs) matureMisses.add(imp)
            }
        }
        val matureImpressions = impressionHits + matureMisses.size
        val hitRate = if (matureImpressions > 0) impressionHits.toDouble() / matureImpressions else 0.0
        val earlySkipRate = if (suggestedPlays > 0) suggestedEarlySkips.toDouble() / suggestedPlays else 0.0
        val completionRate = if (suggestedPlays > 0) suggestedCompletions.toDouble() / suggestedPlays else 0.0

        var exploration = previous?.explorationRatio ?: base.explorationRatio
        if (suggestedPlays >= MIN_SUGGESTED_PLAYS) {
            val quality = completionRate - earlySkipRate
            val target = (base.explorationRatio * (1.0 + quality))
                .coerceIn(base.explorationRatio * 0.4, base.explorationRatio * 1.8)
                .coerceIn(0.02, 0.40)
            exploration += SMOOTHING * (target - exploration)
        }

        var fatigue = previous?.impressionFatiguePenaltyPerMiss ?: base.impressionFatiguePenaltyPerMiss
        if (matureImpressions >= MIN_MATURE_IMPRESSIONS) {
            val factor = (1.5 - 5.0 * hitRate).coerceIn(0.6, 1.5)
            val target = base.impressionFatiguePenaltyPerMiss * factor
            fatigue += SMOOTHING * (target - fatigue)
        }

        var updatedProfile = profile
        if (profile != null && base.tinyMl.enabled && matureMisses.isNotEmpty()) {
            val lastCalSeq = profile.tinyMl.lastImpressionCalibratedSeq
            val uncalibrated = matureMisses
                .filter { it.seq > lastCalSeq }
                .sortedBy { it.seq }
                .takeLast(MAX_IMPRESSION_CALIBRATIONS_PER_REVIEW)
            if (uncalibrated.isNotEmpty()) {
                var mlState = profile.tinyMl
                var maxCalSeq = lastCalSeq
                for (miss in uncalibrated) {
                    val features = PiperRecommender.extractPreEventFeatures(
                        profile = profile,
                        track = miss.track,
                        nowMs = miss.timestampMs,
                        sourceContext = InteractionContext.RECOMMENDATION,
                        config = base
                    )
                    mlState = PiperTinyMl.trainOnline(
                        state = mlState,
                        features = features,
                        targetLabel = 0.12,
                        sampleWeight = 0.35,
                        config = base
                    )
                    maxCalSeq = maxOf(maxCalSeq, miss.seq)
                }
                updatedProfile = profile.copy(
                    tinyMl = mlState.copy(lastImpressionCalibratedSeq = maxCalSeq)
                )
            }
        }

        val mlState = updatedProfile?.tinyMl
        val mlSamples = mlState?.trainedSamples ?: (previous?.mlTrainedSamples ?: 0)
        val mlAcc = mlState?.emaAccuracy ?: (previous?.mlAccuracy ?: 0.5)
        val mlLoss = mlState?.emaLoss ?: (previous?.mlLogLoss ?: 0.693147)

        var ucbAlpha = previous?.mlExplorationWeight ?: base.tinyMl.ucbExplorationAlpha
        if (suggestedPlays >= MIN_SUGGESTED_PLAYS) {
            val perfDelta = (mlAcc - 0.5) + (completionRate - earlySkipRate) * 0.5
            val targetAlpha = (base.tinyMl.ucbExplorationAlpha * (1.0 + perfDelta * 0.6))
                .coerceIn(0.25, 1.25)
            ucbAlpha += SMOOTHING * (targetAlpha - ucbAlpha)
        }

        val tuning = PiperTuning(
            explorationRatio = exploration.coerceIn(0.0, 1.0),
            impressionFatiguePenaltyPerMiss = fatigue.coerceAtLeast(0.0),
            suggestedPlays = suggestedPlays,
            suggestedEarlySkipRate = earlySkipRate,
            suggestedCompletionRate = completionRate,
            matureImpressions = matureImpressions,
            impressionHitRate = hitRate,
            basedOnSeq = entries.lastOrNull()?.seq ?: previous?.basedOnSeq ?: 0L,
            generation = (previous?.generation ?: 0) + 1,
            mlExplorationWeight = ucbAlpha,
            mlTrainedSamples = mlSamples,
            mlAccuracy = mlAcc,
            mlLogLoss = mlLoss
        )
        return tuning to updatedProfile
    }

    fun apply(base: PiperConfig, tuning: PiperTuning?): PiperConfig =
        if (tuning == null) base
        else base.copy(
            explorationRatio = tuning.explorationRatio,
            impressionFatiguePenaltyPerMiss = tuning.impressionFatiguePenaltyPerMiss,
            tinyMl = base.tinyMl.copy(ucbExplorationAlpha = tuning.mlExplorationWeight)
        )
}
