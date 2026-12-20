package com.github.innertube.requests

import com.github.innertube.Innertube
import com.github.innertube.models.Context
import com.github.innertube.utils.runCatchingNonCancellable
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

private const val TRACKING_CLIENT_NAME = "ANDROID"
private const val TRACKING_CLIENT_VERSION = "20.10.38"
private const val TRACKING_ORIGIN = "https://music.youtube.com"
private const val TRACKING_FIELD_MASK =
    "playbackTracking(videostatsPlaybackUrl.baseUrl,videostatsWatchtimeUrl.baseUrl)"

data class PlaybackTrackingUrls(
    val playbackUrl: String? = null,
    val watchtimeUrl: String? = null,
)

@Serializable
private data class PlayerTrackingBody(
    val context: Context,
    val videoId: String,
    val contentCheckOk: Boolean = true,
    val racyCheckOk: Boolean = true,
)

suspend fun Innertube.playbackTracking(videoId: String): Result<PlaybackTrackingUrls?>? {
    if (!isLoggedIn || videoId.isBlank() ||
        videoId.startsWith("http") || videoId.startsWith("content://") || videoId.startsWith("file://")
    ) {
        return null
    }
    return runCatchingNonCancellable {
        val root = client.post(PLAYER) {
            setBody(
                PlayerTrackingBody(
                    context = Context(
                        client = Context.Client(
                            clientName = TRACKING_CLIENT_NAME,
                            clientVersion = TRACKING_CLIENT_VERSION,
                            osVersion = "14",
                            platform = "MOBILE",
                            userAgent = "com.google.android.youtube/$TRACKING_CLIENT_VERSION (Linux; U; Android 14) gzip",
                            gl = resolvedRegionCode(),
                            hl = resolvedLanguageCode(),
                            visitorData = visitorData,
                        )
                    ),
                    videoId = videoId,
                )
            )
            mask(TRACKING_FIELD_MASK)
        }.body<JsonObject>()

        val tracking =
            root["playbackTracking"] as? JsonObject ?: return@runCatchingNonCancellable null
        val playbackUrl = ((tracking["videostatsPlaybackUrl"] as? JsonObject)?.get("baseUrl"))
            ?.jsonPrimitive?.contentOrNull
        val watchtimeUrl = ((tracking["videostatsWatchtimeUrl"] as? JsonObject)?.get("baseUrl"))
            ?.jsonPrimitive?.contentOrNull

        if (playbackUrl.isNullOrBlank() && watchtimeUrl.isNullOrBlank()) {
            null
        } else {
            PlaybackTrackingUrls(
                playbackUrl = playbackUrl,
                watchtimeUrl = watchtimeUrl,
            )
        }
    }
}

private fun io.ktor.client.request.HttpRequestBuilder.applyMusicAuthHeaders() {
    val cookieHeader = Innertube.cookies?.takeIf { it.isNotBlank() } ?: return
    header("Cookie", cookieHeader)
    Innertube.visitorData?.takeIf { it.isNotBlank() }?.let { header("X-Goog-Visitor-Id", it) }
    Innertube.generateAuthHeader(cookieHeader, origin = TRACKING_ORIGIN)?.let { auth ->
        header("Authorization", auth)
        header("Origin", TRACKING_ORIGIN)
        header("X-Origin", TRACKING_ORIGIN)
        header("X-Goog-AuthUser", Innertube.authUser?.takeIf { it.isNotBlank() } ?: "0")
        Innertube.pageId?.takeIf { it.isNotBlank() }?.let { header("X-Goog-PageId", it) }
    }
}

suspend fun Innertube.reportPlayback(baseUrl: String, cpn: String): Result<Int>? {
    if (!isLoggedIn || baseUrl.isBlank()) return null
    return runCatchingNonCancellable {
        val response = client.get(baseUrl) {
            applyMusicAuthHeaders()
            parameter("cpn", cpn)
            parameter("ver", "2")
            parameter("c", TRACKING_CLIENT_NAME)
            parameter("cver", TRACKING_CLIENT_VERSION)
            parameter("fmt", "251")
        }
        response.status.value
    }
}

suspend fun Innertube.reportWatchtime(
    baseUrl: String,
    cpn: String,
    startSeconds: Long,
    endSeconds: Long,
    isFinal: Boolean,
): Result<Int>? {
    if (!isLoggedIn || baseUrl.isBlank() || endSeconds <= startSeconds) return null
    return runCatchingNonCancellable {
        val response = client.get(baseUrl) {
            applyMusicAuthHeaders()
            parameter("cpn", cpn)
            parameter("ver", "2")
            parameter("c", TRACKING_CLIENT_NAME)
            parameter("cver", TRACKING_CLIENT_VERSION)
            parameter("fmt", "251")
            parameter("st", startSeconds.toString())
            parameter("et", endSeconds.toString())
            parameter("cmt", endSeconds.toString())
            parameter("state", if (isFinal) "paused" else "playing")
            parameter("final", if (isFinal) "1" else "0")
        }
        response.status.value
    }
}
