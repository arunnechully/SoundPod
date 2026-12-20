package com.github.innertube.requests

import com.github.innertube.Innertube
import com.github.innertube.models.Context
import com.github.innertube.models.YouTubeClient
import com.github.innertube.utils.runCatchingNonCancellable
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.serialization.Serializable

@Serializable
private data class LikeRequestBody(
    val context: Context,
    val target: Target,
) {
    @Serializable
    data class Target(
        val videoId: String,
    )
}

private suspend fun Innertube.sendLikeMutation(
    endpoint: String,
    videoId: String,
): Result<Unit>? {
    if (!isLoggedIn || videoId.isBlank() || videoId.startsWith("content://")) {
        return null
    }
    return runCatchingNonCancellable {
        client.post(endpoint) {
            setBody(
                LikeRequestBody(
                    context = YouTubeClient.WEB_REMIX.toContext(
                        localized = true,
                        gl = resolvedRegionCode(),
                        hl = resolvedLanguageCode(),
                        visitorData = visitorData,
                    ),
                    target = LikeRequestBody.Target(videoId = videoId),
                )
            )
        }
        Unit
    }
}

suspend fun Innertube.likeVideo(videoId: String): Result<Unit>? =
    sendLikeMutation(endpoint = LIKE, videoId = videoId)

suspend fun Innertube.removeLikeVideo(videoId: String): Result<Unit>? =
    sendLikeMutation(endpoint = REMOVE_LIKE, videoId = videoId)
