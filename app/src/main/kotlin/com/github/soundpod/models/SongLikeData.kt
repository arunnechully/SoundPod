package com.github.soundpod.models

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.PrimaryKey

@Immutable
@Entity
data class SongLikeData(
    @PrimaryKey val songId: String,
    val likeCountIfIndifferent: String? = null,
    val likeCountIfLiked: String? = null,
    val likeCountIfDisliked: String? = null,
    val expandedLikeCountIfIndifferent: String? = null,
    val expandedLikeCountIfLiked: String? = null,
    val expandedLikeCountIfDisliked: String? = null,
    val likeCountNumber: Long? = null,
    val likeCountIfLikedNumber: Long? = null,
    val likeCountIfDislikedNumber: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)
