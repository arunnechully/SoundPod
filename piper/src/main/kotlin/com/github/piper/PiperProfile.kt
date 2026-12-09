package com.github.piper

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class TrackAffinityState(
    val trackId: String,
    val title: String,
    val normalizedTitle: String = "",
    val artistKeys: List<String> = emptyList(),
    val albumKey: String? = null,
    val tags: Set<String> = emptySet(),
    val releaseYear: Int? = null,
    val language: String? = null,
    val affinityScore: Double = 0.0,
    val shortTermScore: Double = 0.0,
    val playCount: Int = 0,
    val completionCount: Int = 0,
    val earlySkipCount: Int = 0,
    val midSkipCount: Int = 0,
    val repeatCount: Int = 0,
    val consecutiveSkipCount: Int = 0,
    val consecutiveCompletionCount: Int = 0,
    val totalListenedMs: Long = 0L,
    val isLiked: Boolean = false,
    val isDisliked: Boolean = false,
    val addedToPlaylistCount: Int = 0,
    val ignoredImpressionCount: Int = 0,
    val lastRecommendedAtMs: Long? = null,
    val firstInteractedAtMs: Long = 0L,
    val lastInteractedAtMs: Long = 0L,
    val lastInteractionSeq: Long = 0L,
    val lastPlayedAtMs: Long? = null,
    val lastSkippedAtMs: Long? = null,
    val suggestLessUntilMs: Long? = null,
    val suggestLessCount: Int = 0
)

@Serializable
data class EntityAffinityState(
    val key: String,
    val displayName: String,
    val externalIds: Set<String> = emptySet(),
    val affinityScore: Double = 0.0,
    val shortTermScore: Double = 0.0,
    val playCount: Int = 0,
    val completionCount: Int = 0,
    val earlySkipCount: Int = 0,
    val midSkipCount: Int = 0,
    val consecutiveSkipCount: Int = 0,
    val consecutiveCompletionCount: Int = 0,
    val searchSelectionCount: Int = 0,
    val likeCount: Int = 0,
    val dislikeCount: Int = 0,
    val isFollowed: Boolean = false,
    val isBlocked: Boolean = false,
    val ignoredImpressionCount: Int = 0,
    val lastRecommendedAtMs: Long? = null,
    val lastInteractedAtMs: Long = 0L,
    val lastInteractionSeq: Long = 0L,
    val suggestLessUntilMs: Long? = null,
    val suggestLessCount: Int = 0
)

@Serializable
data class SearchIntentRecord(
    val query: String,
    val normalizedQuery: String,
    val targetType: SearchTargetType,
    val selectedTrackId: String? = null,
    val selectedAlbumKey: String? = null,
    val selectedArtistKeys: List<String> = emptyList(),
    val selectedPlaylistKey: String? = null,
    val fromSuggestion: Boolean = false,
    val timestampMs: Long
)

@Serializable
data class SourceReactionStats(
    val shownCount: Int = 0,
    val openedCount: Int = 0,
    val playedCount: Int = 0,
    val completedCount: Int = 0,
    val instantSkippedCount: Int = 0,
    val dismissedCount: Int = 0
)

@Serializable
data class LearningTimelineState(
    val learningStartedAtMs: Long = 0L,
    val activeDayEpochs: Set<Long> = emptySet(),
    val innertubeTrackStats: SourceReactionStats = SourceReactionStats(),
    val piperTrackStats: SourceReactionStats = SourceReactionStats(),
    val innertubeAlbumStats: SourceReactionStats = SourceReactionStats(),
    val piperAlbumStats: SourceReactionStats = SourceReactionStats(),
    val innertubeArtistStats: SourceReactionStats = SourceReactionStats(),
    val piperArtistStats: SourceReactionStats = SourceReactionStats(),
    val innertubePlaylistStats: SourceReactionStats = SourceReactionStats(),
    val piperPlaylistStats: SourceReactionStats = SourceReactionStats(),
    val searchSuggestionSelections: Int = 0,
    val searchResultSelections: Int = 0
)

@Serializable
data class PlaybackHistoryEntry(
    val trackId: String,
    val artistKeys: List<String> = emptyList(),
    val albumKey: String? = null,
    val completionRatio: Double,
    val endReason: PlaybackEndReason,
    val isRepeat: Boolean = false,
    val timeBucket: TimeBucket? = null,
    val timestampMs: Long
)

@Serializable
data class PiperProfile(
    val version: Int = CURRENT_VERSION,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val totalInteractions: Long = 0L,
    /** Last [PiperJournal] entry already folded into this profile; newer entries are replayed on load. */
    val journalSeq: Long = 0L,
    val tracks: Map<String, TrackAffinityState> = emptyMap(),
    val trackIdsBySignature: Map<String, String> = emptyMap(),
    val artists: Map<String, EntityAffinityState> = emptyMap(),
    val artistsById: Map<String, String> = emptyMap(),
    val albums: Map<String, EntityAffinityState> = emptyMap(),
    val albumsById: Map<String, String> = emptyMap(),
    val playlists: Map<String, EntityAffinityState> = emptyMap(),
    val playlistsById: Map<String, String> = emptyMap(),
    val tags: Map<String, EntityAffinityState> = emptyMap(),
    val languages: Map<String, EntityAffinityState> = emptyMap(),
    val artistLanguages: Map<String, String> = emptyMap(),
    val artistLanguageCounts: Map<String, Map<String, Double>> = emptyMap(),
    val eraAffinity: Map<Int, Double> = emptyMap(),
    val contextArtistAffinity: Map<TimeBucket, Map<String, Double>> = emptyMap(),
    val contextTagAffinity: Map<TimeBucket, Map<String, Double>> = emptyMap(),
    val contextLanguageAffinity: Map<TimeBucket, Map<String, Double>> = emptyMap(),
    val artistCoOccurrence: Map<String, Map<String, Double>> = emptyMap(),
    val recentSearches: List<SearchIntentRecord> = emptyList(),
    val recentHistory: List<PlaybackHistoryEntry> = emptyList(),
    val learningTimeline: LearningTimelineState = LearningTimelineState(),
    val tinyMl: PiperTinyMlState = PiperTinyMlState()
) {
    companion object {
        const val CURRENT_VERSION: Int = 7
    }
}

object PiperProfileSerializer {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    fun encodeToJson(profile: PiperProfile): String =
        json.encodeToString(PiperProfile.serializer(), profile)

    fun decodeFromJson(rawJson: String): PiperProfile =
        migrate(json.decodeFromString(PiperProfile.serializer(), rawJson))

    /**
     * Upgrades profiles written by older versions. Add one `if (p.version < N)` step per schema
     * change, in ascending order, each transforming the profile to version N.
     * Fields added with defaults (v1..v3) need no transformation.
     */
    fun migrate(profile: PiperProfile): PiperProfile {
        var p = profile
        if (p.version < 4) {
            val languagesMap = p.languages.toMutableMap()
            val artistLangs = p.artistLanguages.toMutableMap()
            val updatedTracks = p.tracks.mapValues { (_, track) ->
                val inferred = PiperLanguage.canonicalizeExplicit(track.language)
                    ?: track.tags.firstNotNullOfOrNull { PiperLanguage.canonicalizeExplicit(it) ?: PiperLanguage.inferFromText(it) }
                    ?: PiperLanguage.inferFromText(track.title)
                    ?: track.artistKeys.firstNotNullOfOrNull { artistLangs[it] }
                if (inferred != null) {
                    val langKey = PiperLanguage.languageKey(inferred)
                    val cur = languagesMap[langKey]
                    languagesMap[langKey] = (cur ?: EntityAffinityState(
                        key = langKey,
                        displayName = PiperLanguage.displayName(inferred),
                        lastInteractedAtMs = track.lastInteractedAtMs,
                        lastInteractionSeq = track.lastInteractionSeq
                    )).copy(
                        affinityScore = (cur?.affinityScore ?: 0.0) + track.affinityScore * 0.35,
                        playCount = (cur?.playCount ?: 0) + track.playCount,
                        likeCount = (cur?.likeCount ?: 0) + if (track.isLiked) 1 else 0,
                        lastInteractedAtMs = maxOf(cur?.lastInteractedAtMs ?: 0L, track.lastInteractedAtMs),
                        lastInteractionSeq = maxOf(cur?.lastInteractionSeq ?: 0L, track.lastInteractionSeq)
                    )
                    for (artistKey in track.artistKeys) {
                        artistLangs.putIfAbsent(artistKey, inferred)
                    }
                    track.copy(language = inferred)
                } else {
                    track
                }
            }
            p = p.copy(
                version = 4,
                tracks = updatedTracks,
                languages = languagesMap,
                artistLanguages = artistLangs
            )
        }
        if (p.version < 5) {
            val counts = p.artistLanguageCounts.mapValues { (_, dist) -> dist.toMutableMap() }.toMutableMap()
            for (track in p.tracks.values) {
                val lang = PiperLanguage.canonicalizeExplicit(track.language) ?: continue
                val weight = (track.playCount.coerceAtLeast(1) + if (track.isLiked) 1 else 0).toDouble()
                for (artistKey in track.artistKeys) {
                    val dist = counts.getOrPut(artistKey) { mutableMapOf() }
                    dist[lang] = (dist[lang] ?: 0.0) + weight
                }
            }
            for ((artistKey, legacyLang) in p.artistLanguages) {
                val canonical = PiperLanguage.canonicalizeExplicit(legacyLang) ?: continue
                val dist = counts.getOrPut(artistKey) { mutableMapOf() }
                if (dist.isEmpty()) {
                    dist[canonical] = 1.0
                }
            }
            val derivedDominant = buildMap {
                for ((artistKey, dist) in counts) {
                    PiperLanguage.dominantArtistLanguage(dist)?.let { put(artistKey, it) }
                }
            }
            p = p.copy(
                version = 5,
                artistLanguages = derivedDominant,
                artistLanguageCounts = counts.mapValues { (_, dist) -> dist.toMap() }
            )
        }
        if (p.version < 6) {
            val seededMl = if (p.tinyMl.embeddingUpdates == 0 && (p.tracks.isNotEmpty() || p.artists.isNotEmpty())) {
                PiperTinyMl.seedFromLegacyProfile(p, PiperConfig())
            } else {
                p.tinyMl
            }
            p = p.copy(
                version = 6,
                tinyMl = seededMl
            )
        }
        if (p.version < 7) {
            val defaultConfig = PiperConfig()
            val existingTimeline = p.learningTimeline
            val derivedStart = existingTimeline.learningStartedAtMs.takeIf { it > 0L }
                ?: p.createdAtMs.takeIf { it > 0L }
                ?: listOfNotNull(
                    p.recentHistory.minOfOrNull { it.timestampMs },
                    p.recentSearches.minOfOrNull { it.timestampMs },
                    p.tracks.values.mapNotNull { it.firstInteractedAtMs.takeIf { ts -> ts > 0L } }.minOrNull()
                ).minOrNull()
                ?: 0L
            val epochs = existingTimeline.activeDayEpochs.toMutableSet()
            for (entry in p.recentHistory) {
                if (entry.timestampMs > 0L) epochs.add(defaultConfig.epochDayAt(entry.timestampMs))
            }
            for (search in p.recentSearches) {
                if (search.timestampMs > 0L) epochs.add(defaultConfig.epochDayAt(search.timestampMs))
            }
            for (track in p.tracks.values) {
                if (track.firstInteractedAtMs > 0L) epochs.add(defaultConfig.epochDayAt(track.firstInteractedAtMs))
                if (track.lastInteractedAtMs > 0L) epochs.add(defaultConfig.epochDayAt(track.lastInteractedAtMs))
            }
            val boundedEpochs = if (epochs.size > 400) epochs.sortedDescending().take(400).toSet() else epochs.toSet()
            p = p.copy(
                version = 7,
                learningTimeline = existingTimeline.copy(
                    learningStartedAtMs = derivedStart,
                    activeDayEpochs = boundedEpochs
                )
            )
        }
        if (p.version < PiperProfile.CURRENT_VERSION) {
            p = p.copy(version = PiperProfile.CURRENT_VERSION)
        }
        return p
    }
}
