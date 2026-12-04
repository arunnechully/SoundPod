package com.github.soundpod.database.dao

import androidx.room.Query
import androidx.room.Upsert
import com.github.soundpod.models.Lyrics
import kotlinx.coroutines.flow.Flow

interface LyricsDao {
    @Query("SELECT * FROM Lyrics WHERE songId = :songId")
    fun lyrics(songId: String): Flow<Lyrics?>

    @Upsert
    suspend fun upsert(lyrics: Lyrics)
}
