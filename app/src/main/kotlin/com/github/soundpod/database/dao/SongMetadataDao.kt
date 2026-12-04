package com.github.soundpod.database.dao

import androidx.room.Query
import androidx.room.Upsert
import com.github.soundpod.models.SongCredits
import com.github.soundpod.models.SongLikeData
import kotlinx.coroutines.flow.Flow

interface SongMetadataDao {
    @Query("SELECT * FROM SongLikeData WHERE songId = :songId")
    fun likeData(songId: String): Flow<SongLikeData?>

    @Query("SELECT * FROM SongLikeData WHERE songId = :songId")
    suspend fun getLikeData(songId: String): SongLikeData?

    @Upsert
    suspend fun upsert(likeData: SongLikeData)

    @Query("SELECT * FROM SongCredits WHERE songId = :songId")
    suspend fun getSongCredits(songId: String): SongCredits?

    @Upsert
    suspend fun upsert(songCredits: SongCredits)
}
