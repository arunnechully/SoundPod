package com.github.innertube.requests

import com.github.innertube.Innertube
import com.github.innertube.models.Context
import com.github.innertube.models.YouTubeClient
import com.github.innertube.utils.runCatchingNonCancellable
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.serialization.Serializable

@Serializable
private data class SubscriptionRequestBody(
    val context: Context,
    val channelIds: List<String>,
)

private suspend fun Innertube.sendSubscriptionMutation(
    endpoint: String,
    channelId: String,
): Result<Unit>? {
    val normalizedChannelId = channelId.removePrefix("MPLA")
    if (!isLoggedIn || normalizedChannelId.isBlank() || normalizedChannelId.startsWith("local_artist:")) {
        return null
    }
    return runCatchingNonCancellable {
        client.post(endpoint) {
            setBody(
                SubscriptionRequestBody(
                    context = YouTubeClient.WEB_REMIX.toContext(
                        localized = true,
                        gl = resolvedRegionCode(),
                        hl = resolvedLanguageCode(),
                        visitorData = visitorData,
                    ),
                    channelIds = listOf(normalizedChannelId),
                )
            )
        }.let {}
    }
}

suspend fun Innertube.subscribeChannel(channelId: String): Result<Unit>? =
    sendSubscriptionMutation(endpoint = SUBSCRIBE, channelId = channelId)

suspend fun Innertube.unsubscribeChannel(channelId: String): Result<Unit>? =
    sendSubscriptionMutation(endpoint = UNSUBSCRIBE, channelId = channelId)
