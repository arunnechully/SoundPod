package com.github.soundpod.service

import android.database.SQLException
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.PlaybackStats
import androidx.media3.exoplayer.analytics.PlaybackStatsListener
import com.github.innertube.Innertube
import com.github.soundpod.db
import com.github.soundpod.models.Event
import com.github.soundpod.transaction

@UnstableApi
class PlaybackAnalyticsTracker : PlaybackStatsListener.Callback {

    override fun onPlaybackStatsReady(
        eventTime: AnalyticsListener.EventTime,
        playbackStats: PlaybackStats
    ) {
        val window = eventTime.timeline.getWindow(eventTime.windowIndex, Timeline.Window())
        val mediaItem = window.mediaItem
        val totalPlayTimeMs = playbackStats.totalPlayTimeMs

        if (totalPlayTimeMs <= 5000) return

        val now = System.currentTimeMillis()
        val metadata = mediaItem.mediaMetadata
        val albumId = metadata.extras?.getString("albumId")
        val albumTitle = metadata.albumTitle?.toString()
        val artistId = metadata.extras?.getStringArrayList("artistIds")?.firstOrNull()
        val artistName = Innertube.Info.cleanName(metadata.artist?.toString())

        transaction {
            db.incrementTotalPlayTimeMs(mediaItem.mediaId, totalPlayTimeMs)
            db.incrementPlayTime(mediaItem.mediaId, totalPlayTimeMs, now)
            db.recordSongPlay(mediaItem.mediaId, now)
            db.updateSongRelation(
                songId = mediaItem.mediaId,
                albumId = albumId,
                albumTitle = albumTitle,
                artistId = artistId,
                artistName = artistName,
                updatedAt = now,
            )
            if (totalPlayTimeMs > 30000) {
                try {
                    db.insert(
                        Event(
                            songId = mediaItem.mediaId,
                            timestamp = now,
                            playTime = totalPlayTimeMs
                        )
                    )
                } catch (_: SQLException) {
                }
            }
        }
    }
}
