package com.github.soundpod.service

import android.util.Log
import com.github.innertube.Innertube
import com.github.innertube.requests.PlaybackTrackingUrls
import com.github.innertube.requests.playbackTracking
import com.github.innertube.requests.reportPlayback
import com.github.innertube.requests.reportWatchtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.security.SecureRandom
import kotlin.time.Duration.Companion.seconds

/**
 * Reports opt-in playback history pings (videostatsPlaybackUrl + videostatsWatchtimeUrl)
 * to YouTube Music so listening on SoundPod personalizes Home, Listen again, and Recap.
 *
 * Uses at most 1 playback ping (after 10s of real play) and 1 watchtime ping per pause/change
 * to keep network traffic minimal and avoid polluting history with quick skips.
 */
object YouTubePlaybackHistoryReporter {
    private const val TAG = "SoundPod-PlaybackSync"
    private const val PLAYBACK_THRESHOLD_SECONDS = 10L
    private const val CPN_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"

    private val random = SecureRandom()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeVideoId: String? = null

    @Volatile
    private var activeCpn: String? = null

    @Volatile
    private var activeUrls: PlaybackTrackingUrls? = null

    @Volatile
    private var playbackReported = false

    @Volatile
    private var accumulatedPlaySeconds = 0L

    @Volatile
    private var lastReportedWatchtimeSeconds = 0L

    @Volatile
    private var playStartedAtMs: Long? = null

    private var reportTimerJob: Job? = null

    private fun isEligible(videoId: String?): Boolean {
        return !videoId.isNullOrBlank() &&
                !videoId.startsWith("http") &&
                !videoId.startsWith("content://") &&
                !videoId.startsWith("file://") &&
                Innertube.isLoggedIn &&
                YouTubeSessionManager.authState.value.syncListenHistory
    }

    private fun generateCpn(): String = buildString(16) {
        repeat(16) { append(CPN_CHARS[random.nextInt(CPN_CHARS.length)]) }
    }

    private fun snapshotPlayedSeconds(): Long {
        val started = playStartedAtMs
        return if (started != null) {
            accumulatedPlaySeconds + ((System.currentTimeMillis() - started).coerceAtLeast(0L) / 1000L)
        } else {
            accumulatedPlaySeconds
        }
    }

    private fun commitElapsed() {
        accumulatedPlaySeconds = snapshotPlayedSeconds()
        playStartedAtMs = null
    }

    private fun flushWatchtime(isFinal: Boolean) {
        val videoId = activeVideoId
        val urls = activeUrls ?: return
        val watchtimeUrl = urls.watchtimeUrl ?: return
        val cpn = activeCpn ?: return
        if (!playbackReported) return

        val endSeconds = snapshotPlayedSeconds()
        val startSeconds = lastReportedWatchtimeSeconds
        if (endSeconds <= startSeconds) return
        lastReportedWatchtimeSeconds = endSeconds

        scope.launch {
            val result = Innertube.reportWatchtime(
                baseUrl = watchtimeUrl,
                cpn = cpn,
                startSeconds = startSeconds,
                endSeconds = endSeconds,
                isFinal = isFinal,
                clientName = urls.clientName,
                clientVersion = urls.clientVersion,
            )
            if (result?.isSuccess == true) {
                Log.d(
                    TAG,
                    "Reported watchtime for $videoId (st=$startSeconds et=$endSeconds final=$isFinal status=${result.getOrNull()})"
                )
            } else {
                Log.w(TAG, "Failed to report watchtime for $videoId", result?.exceptionOrNull())
            }
        }
    }

    private fun schedulePlaybackReport() {
        reportTimerJob?.cancel()
        val videoId = activeVideoId ?: return
        if (!isEligible(videoId) || playbackReported) return

        val remaining = (PLAYBACK_THRESHOLD_SECONDS - snapshotPlayedSeconds()).coerceAtLeast(0L)
        Log.d(TAG, "Scheduled playback report for $videoId in ${remaining}s")
        reportTimerJob = scope.launch {
            if (remaining > 0L) delay(remaining.seconds)
            if (activeVideoId != videoId || !isEligible(videoId) || playbackReported) return@launch

            val cpn = activeCpn ?: return@launch
            val urls = activeUrls ?: run {
                val trackingResult = Innertube.playbackTracking(videoId)
                if (trackingResult == null) {
                    Log.w(
                        TAG,
                        "playbackTracking returned null for $videoId (loggedIn=${Innertube.isLoggedIn})"
                    )
                    return@launch
                }
                if (trackingResult.isFailure) {
                    Log.w(
                        TAG,
                        "playbackTracking failed for $videoId",
                        trackingResult.exceptionOrNull()
                    )
                    return@launch
                }
                val fetched = trackingResult.getOrNull()
                if (fetched == null) {
                    Log.w(TAG, "No playbackTracking URLs returned for $videoId")
                    return@launch
                }
                if (activeVideoId == videoId) activeUrls = fetched
                fetched
            }

            val playbackUrl = urls.playbackUrl
            if (playbackUrl.isNullOrBlank()) {
                Log.w(TAG, "Empty playbackUrl for $videoId")
                return@launch
            }
            val result = Innertube.reportPlayback(
                baseUrl = playbackUrl,
                cpn = cpn,
                clientName = urls.clientName,
                clientVersion = urls.clientVersion,
            )
            if (result?.isSuccess == true) {
                playbackReported = true
                Log.d(
                    TAG,
                    "Reported playback for $videoId (client=${urls.clientName}, status=${result.getOrNull()})"
                )
            } else {
                Log.w(TAG, "Failed to report playback for $videoId", result?.exceptionOrNull())
            }
        }
    }

    fun onTrackChanged(newVideoId: String?, isPlaying: Boolean) {
        reportTimerJob?.cancel()
        reportTimerJob = null
        commitElapsed()
        flushWatchtime(isFinal = true)

        activeVideoId = newVideoId
        activeCpn = null
        activeUrls = null
        playbackReported = false
        accumulatedPlaySeconds = 0L
        lastReportedWatchtimeSeconds = 0L
        playStartedAtMs = null

        if (isEligible(newVideoId)) {
            activeCpn = generateCpn()
            if (isPlaying) {
                playStartedAtMs = System.currentTimeMillis()
                schedulePlaybackReport()
            }
        }
    }

    fun onIsPlayingChanged(isPlaying: Boolean, currentVideoId: String? = activeVideoId) {
        if (isPlaying && currentVideoId != null && currentVideoId != activeVideoId) {
            onTrackChanged(currentVideoId, true)
            return
        }
        val videoId = activeVideoId
        if (!isEligible(videoId)) {
            reportTimerJob?.cancel()
            reportTimerJob = null
            playStartedAtMs = null
            return
        }

        if (isPlaying) {
            if (activeCpn == null) activeCpn = generateCpn()
            if (playStartedAtMs == null) playStartedAtMs = System.currentTimeMillis()
            schedulePlaybackReport()
        } else {
            reportTimerJob?.cancel()
            reportTimerJob = null
            commitElapsed()
            flushWatchtime(isFinal = false)
        }
    }

    fun release() {
        reportTimerJob?.cancel()
        reportTimerJob = null
        commitElapsed()
        flushWatchtime(isFinal = true)
        activeVideoId = null
        activeCpn = null
        activeUrls = null
        playbackReported = false
        accumulatedPlaySeconds = 0L
        lastReportedWatchtimeSeconds = 0L
    }
}
