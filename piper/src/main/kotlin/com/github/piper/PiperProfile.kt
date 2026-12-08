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
    val lastSkippedAtMs: Long? = null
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
    val lastInteractedAtMs: Long = 0L,
    val lastInteractionSeq: Long = 0L
)

@Serializable
data class SearchIntentRecord(
    val query: String,
    val normalizedQuery: String,
    val targetType: SearchTargetType,
    val selectedTrackId: String? = null,
    val selectedAlbumKey: String? = null,
    val selectedArtistKeys: List<String> = emptyList(),
    val timestampMs: Long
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
    val tracks: Map<String, TrackAffinityState> = emptyMap(),
    val trackIdsBySignature: Map<String, String> = emptyMap(),
    val artists: Map<String, EntityAffinityState> = emptyMap(),
    val artistsById: Map<String, String> = emptyMap(),
    val albums: Map<String, EntityAffinityState> = emptyMap(),
    val albumsById: Map<String, String> = emptyMap(),
    val tags: Map<String, EntityAffinityState> = emptyMap(),
    val eraAffinity: Map<Int, Double> = emptyMap(),
    val contextArtistAffinity: Map<TimeBucket, Map<String, Double>> = emptyMap(),
    val contextTagAffinity: Map<TimeBucket, Map<String, Double>> = emptyMap(),
    val artistCoOccurrence: Map<String, Map<String, Double>> = emptyMap(),
    val recentSearches: List<SearchIntentRecord> = emptyList(),
    val recentHistory: List<PlaybackHistoryEntry> = emptyList()
) {
    companion object {
        const val CURRENT_VERSION: Int = 3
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
    internal fun migrate(profile: PiperProfile): PiperProfile {
        var p = profile
        // if (p.version < 4) p = p.copy(/* transform */ version = 4)
        if (p.version < PiperProfile.CURRENT_VERSION) {
            p = p.copy(version = PiperProfile.CURRENT_VERSION)
        }
        return p
    }
}
