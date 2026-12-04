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
    fun getLikeData(songId: String): SongLikeData?

    @Upsert
    fun upsert(likeData: SongLikeData)

    @Query("SELECT * FROM SongCredits WHERE songId = :songId")
    fun getSongCredits(songId: String): SongCredits?

    @Upsert
    fun upsert(songCredits: SongCredits)
}
