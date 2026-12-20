package com.github.innertube.requests

import com.github.innertube.Innertube
import com.github.innertube.models.Context
import com.github.innertube.models.YouTubeClient
import com.github.innertube.utils.runCatchingNonCancellable
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

private const val TRACKING_ANDROID_CLIENT = "ANDROID"
private const val TRACKING_ANDROID_VERSION = "20.10.38"
private const val TRACKING_FIELD_MASK =
    "playbackTracking(videostatsPlaybackUrl.baseUrl,videostatsWatchtimeUrl.baseUrl)"

data class PlaybackTrackingUrls(
    val playbackUrl: String? = null,
    val watchtimeUrl: String? = null,
    val clientName: String = YouTubeClient.WEB_REMIX.clientName,
    val clientVersion: String = YouTubeClient.WEB_REMIX.clientVersion,
)

@Serializable
private data class PlayerTrackingBody(
    val context: Context,
    val videoId: String,
    val contentCheckOk: Boolean = true,
    val racyCheckOk: Boolean = true,
)

private fun normalizeToMusicStatsHost(url: String?): String? {
    if (url.isNullOrBlank()) return null
    return url
        .replace(Regex("^https://s\\.youtube\\.com"), "https://music.youtube.com")
        .replace(Regex("^https://www\\.youtube\\.com"), "https://music.youtube.com")
}

private suspend fun fetchTrackingForContext(
    url: String,
    videoId: String,
    context: Context,
): PlaybackTrackingUrls? {
    val root = Innertube.client.post(url) {
        setBody(
            PlayerTrackingBody(
                context = context,
                videoId = videoId,
            )
        )
        Innertube.run { mask(TRACKING_FIELD_MASK) }
    }.body<JsonObject>()

    val tracking = root["playbackTracking"] as? JsonObject ?: return null
    val playbackUrl = normalizeToMusicStatsHost(
        ((tracking["videostatsPlaybackUrl"] as? JsonObject)?.get("baseUrl"))
            ?.jsonPrimitive?.contentOrNull
    )
    val watchtimeUrl = normalizeToMusicStatsHost(
        ((tracking["videostatsWatchtimeUrl"] as? JsonObject)?.get("baseUrl"))
            ?.jsonPrimitive?.contentOrNull
    )
    if (playbackUrl.isNullOrBlank() && watchtimeUrl.isNullOrBlank()) return null

    return PlaybackTrackingUrls(
        playbackUrl = playbackUrl,
        watchtimeUrl = watchtimeUrl,
        clientName = context.client.clientName,
        clientVersion = context.client.clientVersion,
    )
}

suspend fun Innertube.playbackTracking(videoId: String): Result<PlaybackTrackingUrls?>? {
    if (!isLoggedIn || videoId.isBlank() ||
        videoId.startsWith("http") || videoId.startsWith("content://") || videoId.startsWith("file://")
    ) {
        return null
    }
    return runCatchingNonCancellable {
        // Try WEB_REMIX first so the tracking URL matches our authenticated music.youtube.com session.
        val webRemixContext = YouTubeClient.WEB_REMIX.toContext(
            localized = true,
            gl = resolvedRegionCode(),
            hl = resolvedLanguageCode(),
            visitorData = visitorData,
        )
        runCatching {
            fetchTrackingForContext(
                url = "https://music.youtube.com$PLAYER",
                videoId = videoId,
                context = webRemixContext,
            )
        }.getOrNull()?.let { return@runCatchingNonCancellable it }

        // Fallback to ANDROID client on www.youtube.com (so Innertube skips WEB_REMIX cookies/auth
        // headers that trigger 400 INVALID_ARGUMENT on ANDROID client), then rewrite stats host
        // to music.youtube.com when sending playback/watchtime pings.
        val androidContext = Context(
            client = Context.Client(
                clientName = TRACKING_ANDROID_CLIENT,
                clientVersion = TRACKING_ANDROID_VERSION,
                osVersion = "14",
                platform = "MOBILE",
                userAgent = "com.google.android.youtube/$TRACKING_ANDROID_VERSION (Linux; U; Android 14) gzip",
                gl = resolvedRegionCode(),
                hl = resolvedLanguageCode(),
                visitorData = visitorData,
            )
        )
        fetchTrackingForContext(
            url = "https://www.youtube.com$PLAYER",
            videoId = videoId,
            context = androidContext,
        )?.copy(
            clientName = YouTubeClient.WEB_REMIX.clientName,
            clientVersion = YouTubeClient.WEB_REMIX.clientVersion,
        )
    }
}

suspend fun Innertube.reportPlayback(
    baseUrl: String,
    cpn: String,
    clientName: String = YouTubeClient.WEB_REMIX.clientName,
    clientVersion: String = YouTubeClient.WEB_REMIX.clientVersion,
): Result<Int>? {
    if (!isLoggedIn || baseUrl.isBlank()) return null
    val url = normalizeToMusicStatsHost(baseUrl) ?: return null
    return runCatchingNonCancellable {
        val response = client.get(url) {
            parameter("cpn", cpn)
            parameter("ver", "2")
            parameter("c", clientName)
            parameter("cver", clientVersion)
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
    clientName: String = YouTubeClient.WEB_REMIX.clientName,
    clientVersion: String = YouTubeClient.WEB_REMIX.clientVersion,
): Result<Int>? {
    if (!isLoggedIn || baseUrl.isBlank() || endSeconds <= startSeconds) return null
    val url = normalizeToMusicStatsHost(baseUrl) ?: return null
    return runCatchingNonCancellable {
        val response = client.get(url) {
            parameter("cpn", cpn)
            parameter("ver", "2")
            parameter("c", clientName)
            parameter("cver", clientVersion)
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
