package com.github.soundpod.service

import android.content.Context
import android.graphics.Bitmap
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.media3.common.Player
import com.github.soundpod.R
import com.github.soundpod.ui.components.MusicPlayerWidget
import com.github.soundpod.ui.components.WIDGET_BG_IS_WHITE_PREF
import com.github.soundpod.ui.components.WIDGET_BG_OPACITY_PREF
import com.github.soundpod.ui.components.WIDGET_MATCH_DARK_PREF
import com.github.soundpod.ui.components.widgetArtistKey
import com.github.soundpod.ui.components.widgetArtworkPathKey
import com.github.soundpod.ui.components.widgetArtworkSourceKey
import com.github.soundpod.ui.components.widgetBgColorIsWhiteKey
import com.github.soundpod.ui.components.widgetBgOpacityKey
import com.github.soundpod.ui.components.widgetIsPlayingKey
import com.github.soundpod.ui.components.widgetMatchDarkKey
import com.github.soundpod.ui.components.widgetRepeatModeKey
import com.github.soundpod.ui.components.widgetShuffleEnabledKey
import com.github.soundpod.ui.components.widgetSongTitleKey
import com.github.soundpod.utils.preferences
import com.github.soundpod.utils.queueLoopEnabledKey
import com.github.soundpod.utils.shouldBePlaying
import com.github.soundpod.utils.shuffleModeEnabledKey
import com.github.soundpod.utils.trackLoopEnabledKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream

class WidgetUpdater(
    private val context: Context,
    private val coroutineScope: CoroutineScope
) {
    private val updateMutex = Mutex()
    private var lastArtworkSourceKey: String? = null
    private var lastArtworkFilePath: String? = null

    fun updateWidget(
        player: Player,
        currentBitmap: Bitmap?,
        artworkSourceKey: String? = player.currentMediaItem?.mediaMetadata?.artworkUri?.toString()
    ) {
        val hasMedia = player.currentMediaItem != null
        val currentTitle = if (hasMedia) {
            player.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.not_playing)
        } else {
            context.getString(R.string.not_playing)
        }
        val currentArtist = if (hasMedia) {
            player.mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.app_name)
        } else {
            context.getString(R.string.app_name)
        }
        val isCurrentlyPlaying = hasMedia && player.shouldBePlaying
        val repeatMode = player.repeatMode
        val shuffleEnabled = player.shuffleModeEnabled
        val bitmapCopy = currentBitmap?.takeIf { hasMedia && !it.isRecycled }

        coroutineScope.launch(Dispatchers.IO) {
            updateMutex.withLock {
                val finalArtworkPath = resolveArtworkFile(
                    hasMedia = hasMedia,
                    artworkSourceKey = if (hasMedia) artworkSourceKey else null,
                    bitmap = bitmapCopy
                )

                val sharedPrefs = context.preferences
                val isWhite = sharedPrefs.getBoolean(WIDGET_BG_IS_WHITE_PREF, false)
                val opacity = sharedPrefs.getFloat(WIDGET_BG_OPACITY_PREF, 0.5f)
                val matchDark = sharedPrefs.getBoolean(WIDGET_MATCH_DARK_PREF, true)

                val manager = GlanceAppWidgetManager(context)
                val widget = MusicPlayerWidget()
                manager.getGlanceIds(MusicPlayerWidget::class.java).forEach { glanceId ->
                    updateAppWidgetState(context, glanceId) { prefs ->
                        prefs[widgetSongTitleKey] = currentTitle
                        prefs[widgetArtistKey] = currentArtist
                        prefs[widgetIsPlayingKey] = isCurrentlyPlaying
                        prefs[widgetRepeatModeKey] = repeatMode
                        prefs[widgetShuffleEnabledKey] = shuffleEnabled
                        prefs[widgetBgColorIsWhiteKey] = isWhite
                        prefs[widgetBgOpacityKey] = opacity
                        prefs[widgetMatchDarkKey] = matchDark

                        if (finalArtworkPath != null) {
                            prefs[widgetArtworkPathKey] = finalArtworkPath
                        } else {
                            prefs.remove(widgetArtworkPathKey)
                        }
                        if (artworkSourceKey != null && hasMedia) {
                            prefs[widgetArtworkSourceKey] = artworkSourceKey
                        } else {
                            prefs.remove(widgetArtworkSourceKey)
                        }
                    }
                    widget.update(context, glanceId)
                }
            }
        }
    }

    private fun resolveArtworkFile(
        hasMedia: Boolean,
        artworkSourceKey: String?,
        bitmap: Bitmap?
    ): String? {
        if (!hasMedia || (artworkSourceKey == null && bitmap == null)) {
            lastArtworkSourceKey = null
            lastArtworkFilePath = null
            deleteWidgetThumbCache(keepFileName = null)
            return null
        }

        if (bitmap == null) {
            lastArtworkSourceKey = artworkSourceKey
            lastArtworkFilePath = null
            deleteWidgetThumbCache(keepFileName = null)
            return null
        }

        val existingPath = lastArtworkFilePath
        if (artworkSourceKey != null &&
            artworkSourceKey == lastArtworkSourceKey &&
            existingPath != null &&
            File(existingPath).exists()
        ) {
            return existingPath
        }

        val uniqueFileName = "widget_thumb_${System.currentTimeMillis()}.jpg"
        val thumbFile = File(context.cacheDir, uniqueFileName)

        return try {
            FileOutputStream(thumbFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)
            }
            deleteWidgetThumbCache(keepFileName = uniqueFileName)
            lastArtworkSourceKey = artworkSourceKey
            lastArtworkFilePath = thumbFile.absolutePath
            thumbFile.absolutePath
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun deleteWidgetThumbCache(keepFileName: String?) {
        context.cacheDir.listFiles { _, name ->
            name.startsWith("widget_thumb_") && name != keepFileName
        }?.forEach { it.delete() }
    }

    companion object {
        private val fallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun markStopped(context: Context) {
            val appContext = context.applicationContext
            fallbackScope.launch {
                runCatching {
                    val manager = GlanceAppWidgetManager(appContext)
                    val widget = MusicPlayerWidget()
                    manager.getGlanceIds(MusicPlayerWidget::class.java).forEach { glanceId ->
                        updateAppWidgetState(appContext, glanceId) { prefs ->
                            prefs[widgetIsPlayingKey] = false
                        }
                        widget.update(appContext, glanceId)
                    }
                }
            }
        }

        suspend fun syncFromPreferences(context: Context) {
            val appContext = context.applicationContext
            val sharedPrefs = appContext.preferences
            val isWhite = sharedPrefs.getBoolean(WIDGET_BG_IS_WHITE_PREF, false)
            val opacity = sharedPrefs.getFloat(WIDGET_BG_OPACITY_PREF, 0.5f)
            val matchDark = sharedPrefs.getBoolean(WIDGET_MATCH_DARK_PREF, true)
            val repeatMode = when {
                sharedPrefs.getBoolean(trackLoopEnabledKey, false) -> Player.REPEAT_MODE_ONE
                sharedPrefs.getBoolean(queueLoopEnabledKey, false) -> Player.REPEAT_MODE_ALL
                else -> Player.REPEAT_MODE_OFF
            }
            val shuffleEnabled = sharedPrefs.getBoolean(shuffleModeEnabledKey, false)

            val manager = GlanceAppWidgetManager(appContext)
            val widget = MusicPlayerWidget()
            manager.getGlanceIds(MusicPlayerWidget::class.java).forEach { glanceId ->
                updateAppWidgetState(appContext, glanceId) { prefs ->
                    prefs[widgetBgColorIsWhiteKey] = isWhite
                    prefs[widgetBgOpacityKey] = opacity
                    prefs[widgetMatchDarkKey] = matchDark
                    prefs[widgetRepeatModeKey] = repeatMode
                    prefs[widgetShuffleEnabledKey] = shuffleEnabled
                }
                widget.update(appContext, glanceId)
            }
        }
    }
}
