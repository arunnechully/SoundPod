package com.github.innertube.requests

import com.github.innertube.Innertube
import com.github.innertube.models.Context
import com.github.innertube.models.YouTubeClient
import com.github.innertube.utils.runCatchingNonCancellable
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.TimeUnit

private const val TRACKING_FIELD_MASK =
    "playabilityStatus.status,playbackTracking(videostatsPlaybackUrl.baseUrl,videostatsWatchtimeUrl.baseUrl)"

private val STS_HTML_REGEX = Regex(""""STS"\s*:\s*(\d+)""")
private val BASE_JS_REGEX = Regex("""(/s/player/[^"\\]+/base\.js)""")
private val STS_JS_REGEX = Regex("""signatureTimestamp[:=]\s*(\d+)""")
private val STS_CACHE_TTL_MS = TimeUnit.HOURS.toMillis(6)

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
    val playbackContext: PlaybackContext? = null,
    val contentCheckOk: Boolean = true,
    val racyCheckOk: Boolean = true,
) {
    @Serializable
    data class PlaybackContext(
        val contentPlaybackContext: ContentPlaybackContext,
    ) {
        @Serializable
        data class ContentPlaybackContext(
            val signatureTimestamp: Int,
        )
    }
}

private suspend fun fetchSignatureTimestamp(): Int? {
    val now = System.currentTimeMillis()
    val cached = Innertube.signatureTimestamp
    if (cached != null && (now - Innertube.signatureTimestampAtMs) < STS_CACHE_TTL_MS) {
        return cached
    }
    return runCatching {
        val html = Innertube.client.get("https://music.youtube.com/") {
            header("User-Agent", YouTubeClient.WEB_REMIX.userAgent)
        }.bodyAsText()

        val stsFromHtml = STS_HTML_REGEX.find(html)?.groupValues?.get(1)?.toIntOrNull()
        val sts = stsFromHtml ?: run {
            val jsPath = BASE_JS_REGEX.find(html)?.groupValues?.get(1) ?: return@run null
            val js = Innertube.client.get("https://music.youtube.com$jsPath") {
                header("User-Agent", YouTubeClient.WEB_REMIX.userAgent)
            }.bodyAsText()
            STS_JS_REGEX.find(js)?.groupValues?.get(1)?.toIntOrNull()
        }

        if (sts != null) {
            Innertube.signatureTimestamp = sts
            Innertube.signatureTimestampAtMs = now
            Innertube.onSignatureTimestampChanged?.invoke(sts, now)
        }
        sts
    }.getOrNull() ?: cached
}

private fun normalizeToMusicStatsHost(url: String?): String? {
    if (url.isNullOrBlank()) return null
    return url
        .replace(Regex("^https://s\\.youtube\\.com"), "https://music.youtube.com")
        .replace(Regex("^https://www\\.youtube\\.com"), "https://music.youtube.com")
}

suspend fun Innertube.playbackTracking(videoId: String): Result<PlaybackTrackingUrls?>? {
    if (!isLoggedIn || videoId.isBlank() ||
        videoId.startsWith("http") || videoId.startsWith("content://") || videoId.startsWith("file://")
    ) {
        return null
    }
    return runCatchingNonCancellable {
        val sts = fetchSignatureTimestamp()
        val webRemixContext = YouTubeClient.WEB_REMIX.toContext(
            localized = true,
            gl = resolvedRegionCode(),
            hl = resolvedLanguageCode(),
            visitorData = visitorData,
        )

        val root = client.post("https://music.youtube.com$PLAYER") {
            header("User-Agent", YouTubeClient.WEB_REMIX.userAgent)
            header("Referer", "https://music.youtube.com/")
            setBody(
                PlayerTrackingBody(
                    context = webRemixContext,
                    videoId = videoId,
                    playbackContext = sts?.let {
                        PlayerTrackingBody.PlaybackContext(
                            PlayerTrackingBody.PlaybackContext.ContentPlaybackContext(
                                signatureTimestamp = it
                            )
                        )
                    },
                )
            )
            mask(TRACKING_FIELD_MASK)
        }.body<JsonObject>()

        val tracking =
            root["playbackTracking"] as? JsonObject ?: return@runCatchingNonCancellable null
        val playbackUrl = normalizeToMusicStatsHost(
            ((tracking["videostatsPlaybackUrl"] as? JsonObject)?.get("baseUrl"))
                ?.jsonPrimitive?.contentOrNull
        )
        val watchtimeUrl = normalizeToMusicStatsHost(
            ((tracking["videostatsWatchtimeUrl"] as? JsonObject)?.get("baseUrl"))
                ?.jsonPrimitive?.contentOrNull
        )
        if (playbackUrl.isNullOrBlank() && watchtimeUrl.isNullOrBlank()) {
            null
        } else {
            PlaybackTrackingUrls(
                playbackUrl = playbackUrl,
                watchtimeUrl = watchtimeUrl,
                clientName = YouTubeClient.WEB_REMIX.clientName,
                clientVersion = YouTubeClient.WEB_REMIX.clientVersion,
            )
        }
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
            header("User-Agent", YouTubeClient.WEB_REMIX.userAgent)
            header("Referer", "https://music.youtube.com/")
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
            header("User-Agent", YouTubeClient.WEB_REMIX.userAgent)
            header("Referer", "https://music.youtube.com/")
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
