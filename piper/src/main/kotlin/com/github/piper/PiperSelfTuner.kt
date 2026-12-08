package com.github.piper

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.hours

/**
 * What Piper learned about its own recommendations by looking back over its journal.
 * Persist it (see [PiperTuningSerializer]) and feed it back via [PiperEngine.applyTuning].
 */
@Serializable
data class PiperTuning(
    val explorationRatio: Double,
    val impressionFatiguePenaltyPerMiss: Double,
    /** Plays that came from a recommendation or radio, as seen in the analysed history. */
    val suggestedPlays: Int = 0,
    val suggestedEarlySkipRate: Double = 0.0,
    val suggestedCompletionRate: Double = 0.0,
    /** Recommendations shown long enough ago to judge, and how many were played afterwards. */
    val matureImpressions: Int = 0,
    val impressionHitRate: Double = 0.0,
    val basedOnSeq: Long = 0L,
    val generation: Int = 0
)

object PiperTuningSerializer {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(tuning: PiperTuning): String = json.encodeToString(PiperTuning.serializer(), tuning)

    fun decode(raw: String): PiperTuning = json.decodeFromString(PiperTuning.serializer(), raw)
}

/**
 * Looks back over journalled events and nudges a few knobs of [PiperConfig]:
 *
 * - **explorationRatio** rises when recommended/radio plays are mostly finished and falls when
 *   they are mostly skipped early.
 * - **impressionFatiguePenaltyPerMiss** rises when shown recommendations are rarely played, so
 *   ignored suggestions stop resurfacing, and relaxes when they convert well.
 *
 * Every target is computed from the *base* config and bounded relative to it, then smoothed
 * against the previous tuning, so a noisy week can never drag Piper far from its defaults.
 */
object PiperSelfTuner {
    const val MIN_SUGGESTED_PLAYS = 30
    const val MIN_MATURE_IMPRESSIONS = 50
    private const val SMOOTHING = 0.3
    private val impressionWindowMs = 24.hours.inWholeMilliseconds

    fun tune(
        base: PiperConfig,
        entries: List<PiperJournalEntry>,
        previous: PiperTuning? = null
    ): PiperTuning {
        var suggestedPlays = 0
        var suggestedEarlySkips = 0
        var suggestedCompletions = 0

        // trackId -> times it was shown and has not been played since
        val openImpressions = HashMap<String, ArrayDeque<Long>>()
        val matureCandidates = ArrayList<Long>()
        var impressionTotal = 0
        var impressionHits = 0
        var lastTimestamp = 0L

        for (entry in entries) {
            val event = entry.event
            lastTimestamp = maxOf(lastTimestamp, event.timestampMs)
            when (event) {
                is PiperEvent.RecommendationsShown -> for (track in event.tracks) {
                    openImpressions.getOrPut(track.id) { ArrayDeque() }.addLast(event.timestampMs)
                    impressionTotal++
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
                        // Resolve every shown-before-played impression inside the window as a hit.
                        val iterator = shown.iterator()
                        while (iterator.hasNext()) {
                            val shownAt = iterator.next()
                            if (event.timestampMs - shownAt in 0L..impressionWindowMs) {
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
            for (shownAt in shown) {
                if (lastTimestamp - shownAt > impressionWindowMs) matureCandidates.add(shownAt)
            }
        }
        val matureImpressions = impressionHits + matureCandidates.size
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

        return PiperTuning(
            explorationRatio = exploration.coerceIn(0.0, 1.0),
            impressionFatiguePenaltyPerMiss = fatigue.coerceAtLeast(0.0),
            suggestedPlays = suggestedPlays,
            suggestedEarlySkipRate = earlySkipRate,
            suggestedCompletionRate = completionRate,
            matureImpressions = matureImpressions,
            impressionHitRate = hitRate,
            basedOnSeq = entries.lastOrNull()?.seq ?: previous?.basedOnSeq ?: 0L,
            generation = (previous?.generation ?: 0) + 1
        )
    }

    fun apply(base: PiperConfig, tuning: PiperTuning?): PiperConfig =
        if (tuning == null) base
        else base.copy(
            explorationRatio = tuning.explorationRatio,
            impressionFatiguePenaltyPerMiss = tuning.impressionFatiguePenaltyPerMiss
        )
}
