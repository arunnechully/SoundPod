package com.github.innertube.requests

import com.github.innertube.Innertube
import com.github.innertube.models.Context
import com.github.innertube.models.YouTubeClient
import com.github.innertube.utils.runCatchingNonCancellable
import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.serialization.Serializable

@Serializable
data class LikeData(
    val likeCountIfIndifferent: String? = null,
    val likeCountIfLiked: String? = null,
    val likeCountIfDisliked: String? = null,
    val expandedLikeCountIfIndifferent: String? = null,
    val expandedLikeCountIfLiked: String? = null,
    val expandedLikeCountIfDisliked: String? = null,
    val likeCountNumber: Long? = null,
    val likeCountIfLikedNumber: Long? = null,
    val likeCountIfDislikedNumber: Long? = null
)

suspend fun Innertube.likeData(videoId: String): Result<LikeData?>? = runCatchingNonCancellable {
    if (videoId.isBlank()) return@runCatchingNonCancellable null

    val response = client.post("https://www.youtube.com$NEXT") {
        header("User-Agent", YouTubeClient.WEB_REMIX.userAgent)
        setBody(LikeDataBody(videoId = videoId))
        mask("frameworkUpdates.entityBatchUpdate.mutations.payload.likeCountEntity")
    }.body<LikeDataResponse>()

    val entity = response
        .frameworkUpdates
        ?.entityBatchUpdate
        ?.mutations
        ?.firstNotNullOfOrNull { it.payload?.likeCountEntity }
        ?: return@runCatchingNonCancellable null

    val indifferentText = entity.likeCountIfIndifferent?.content?.takeIf { it.any(Char::isDigit) }
    val likedText = entity.likeCountIfLiked?.content?.takeIf { it.any(Char::isDigit) }
    val dislikedText = entity.likeCountIfDisliked?.content?.takeIf { it.any(Char::isDigit) }

    val indifferentNumber = entity.likeCountIfIndifferentNumber?.toLongOrNull()
    val likedNumber = entity.likeCountIfLikedNumber?.toLongOrNull()
    val dislikedNumber = entity.likeCountIfDislikedNumber?.toLongOrNull()

    if (
        indifferentText == null &&
        likedText == null &&
        dislikedText == null &&
        indifferentNumber == null
    ) {
        return@runCatchingNonCancellable null
    }

    LikeData(
        likeCountIfIndifferent = indifferentText,
        likeCountIfLiked = likedText,
        likeCountIfDisliked = dislikedText,
        expandedLikeCountIfIndifferent = entity.expandedLikeCountIfIndifferent?.content?.takeIf { it.any(Char::isDigit) },
        expandedLikeCountIfLiked = entity.expandedLikeCountIfLiked?.content?.takeIf { it.any(Char::isDigit) },
        expandedLikeCountIfDisliked = entity.expandedLikeCountIfDisliked?.content?.takeIf { it.any(Char::isDigit) },
        likeCountNumber = indifferentNumber,
        likeCountIfLikedNumber = likedNumber,
        likeCountIfDislikedNumber = dislikedNumber
    )
}

@Serializable
private data class LikeDataBody(
    val context: Context = YouTubeClient.WEB_REMIX.toContext(localized = false),
    val videoId: String
)

@Serializable
private data class LikeDataResponse(
    val frameworkUpdates: FrameworkUpdates? = null
) {
    @Serializable
    data class FrameworkUpdates(
        val entityBatchUpdate: EntityBatchUpdate? = null
    ) {
        @Serializable
        data class EntityBatchUpdate(
            val mutations: List<Mutation>? = null
        ) {
            @Serializable
            data class Mutation(
                val payload: Payload? = null
            ) {
                @Serializable
                data class Payload(
                    val likeCountEntity: LikeCountEntity? = null
                ) {
                    @Serializable
                    data class LikeCountEntity(
                        val likeCountIfIndifferent: ContentText? = null,
                        val likeCountIfLiked: ContentText? = null,
                        val likeCountIfDisliked: ContentText? = null,
                        val expandedLikeCountIfIndifferent: ContentText? = null,
                        val expandedLikeCountIfLiked: ContentText? = null,
                        val expandedLikeCountIfDisliked: ContentText? = null,
                        val likeCountIfIndifferentNumber: String? = null,
                        val likeCountIfLikedNumber: String? = null,
                        val likeCountIfDislikedNumber: String? = null
                    ) {
                        @Serializable
                        data class ContentText(
                            val content: String? = null
                        )
                    }
                }
            }
        }
    }
}
