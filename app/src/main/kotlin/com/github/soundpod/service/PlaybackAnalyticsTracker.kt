package com.github.soundpod.service

import android.database.SQLException
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.PlaybackStats
import androidx.media3.exoplayer.analytics.PlaybackStatsListener
import com.github.piper.PlaybackEndReason
import com.github.soundpod.db
import com.github.soundpod.models.Event
import com.github.soundpod.piper.PiperManager
import com.github.soundpod.transaction

@UnstableApi
class PlaybackAnalyticsTracker : PlaybackStatsListener.Callback {

    @Volatile
    var lastTransitionReason: Int = Player.MEDIA_ITEM_TRANSITION_REASON_AUTO

    @Volatile
    var lastSeekWasBackward: Boolean = false

    override fun onPlaybackStatsReady(
        eventTime: AnalyticsListener.EventTime,
        playbackStats: PlaybackStats
    ) {
        val window = eventTime.timeline.getWindow(eventTime.windowIndex, Timeline.Window())
        val mediaItem = window.mediaItem
        val totalPlayTimeMs = playbackStats.totalPlayTimeMs
        val durationMs = window.durationMs.takeIf { it != C.TIME_UNSET && it > 0L }

        if (totalPlayTimeMs >= 1_000L) {
            val transitionReason = lastTransitionReason
            val explicitRepeat = transitionReason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            val endReason = when (transitionReason) {
                Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
                Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> PlaybackEndReason.COMPLETED
                Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> {
                    if (lastSeekWasBackward) PlaybackEndReason.INTERRUPTED else PlaybackEndReason.SKIPPED
                }
                Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> {
                    if (durationMs != null && totalPlayTimeMs < durationMs * 0.75) {
                        PlaybackEndReason.SKIPPED
                    } else {
                        PlaybackEndReason.REPLACED
                    }
                }
                else -> PlaybackEndReason.UNKNOWN
            }
            PiperManager.recordPlayback(
                mediaItem = mediaItem,
                listenedMs = totalPlayTimeMs,
                trackDurationMs = durationMs,
                endReason = endReason,
                explicitRepeat = explicitRepeat
            )
        }

        if (totalPlayTimeMs <= 5000) return

        transaction {
            db.incrementTotalPlayTimeMs(mediaItem.mediaId, totalPlayTimeMs)
            if (totalPlayTimeMs > 30000) {
                try {
                    db.insert(
                        Event(
                            songId = mediaItem.mediaId,
                            timestamp = System.currentTimeMillis(),
                            playTime = totalPlayTimeMs
                        )
                    )
                } catch (_: SQLException) {
                }
            }
        }
    }
}
