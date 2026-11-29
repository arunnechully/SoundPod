package com.github.soundpod.models

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity
data class SongCredits(
    @PrimaryKey val songId: String,
    val lookupKey: String,
    val fetchedAt: Long = System.currentTimeMillis(),
    val musicDirector: String? = null,
    val composer: String? = null,
    val lyricist: String? = null,
    val arranger: String? = null,
    val producer: String? = null,
    val conductor: String? = null,
    val singer: String? = null,
    @ColumnInfo(defaultValue = "NULL")
    val creditsSource: String? = null,
) {
    val hasSavedResolution: Boolean
        get() = creditsSource in PERMANENT_SOURCES ||
            (songId.startsWith("content://") && !creditsSource.isNullOrBlank())

    val isStale: Boolean
        get() = (System.currentTimeMillis() - fetchedAt) > CACHE_TTL_MS

    companion object {
        const val CACHE_TTL_MS = 30L * 24 * 60 * 60 * 1000 // 30 days
        private val PERMANENT_SOURCES = setOf(
            SongDetail.CreditsSource.CONSENSUS.name,
            SongDetail.CreditsSource.INTERNET_SEARCH.name,
            SongDetail.CreditsSource.MUSICBRAINZ.name,
            SongDetail.CreditsSource.YOUTUBE_MUSIC.name,
        )
    }
}
