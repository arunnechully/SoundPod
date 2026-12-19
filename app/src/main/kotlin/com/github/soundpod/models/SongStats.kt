package com.github.soundpod.models

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.Calendar

enum class TimeOfDay {
    MORNING,   // 05:00 - 11:59
    AFTERNOON, // 12:00 - 16:59
    EVENING,   // 17:00 - 20:59
    NIGHT,     // 21:00 - 04:59
    ;

    companion object {
        fun fromTimestamp(timestampMs: Long = System.currentTimeMillis()): TimeOfDay {
            val hour = Calendar.getInstance().apply { timeInMillis = timestampMs }
                .get(Calendar.HOUR_OF_DAY)
            return when (hour) {
                in 5..11 -> MORNING
                in 12..16 -> AFTERNOON
                in 17..20 -> EVENING
                else -> NIGHT
            }
        }
    }
}

@Immutable
@Entity
data class SongStats(
    @PrimaryKey val songId: String,
    val repeatCount: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val skipCount: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val quickSkipCount: Int = 0,
    val totalPlayTimeMs: Long = 0L,
    val morningPlays: Int = 0,
    val afternoonPlays: Int = 0,
    val eveningPlays: Int = 0,
    val nightPlays: Int = 0,
    val albumId: String? = null,
    val albumTitle: String? = null,
    val artistId: String? = null,
    val artistName: String? = null,
    val lastPlayedAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val mostFrequentTimeOfDay: TimeOfDay?
        get() {
            val counts = listOf(
                TimeOfDay.MORNING to morningPlays,
                TimeOfDay.AFTERNOON to afternoonPlays,
                TimeOfDay.EVENING to eveningPlays,
                TimeOfDay.NIGHT to nightPlays,
            )
            val best = counts.maxByOrNull { it.second } ?: return null
            return if (best.second > 0) best.first else null
        }
}
