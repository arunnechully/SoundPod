package com.github.soundpod.ui.components

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.color.ColorProvider as DayNightColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.media3.common.Player
import com.github.soundpod.MainActivity
import com.github.soundpod.R
import com.github.soundpod.service.PlayerService
import com.github.soundpod.utils.preferences
import com.github.soundpod.utils.queueLoopEnabledKey
import com.github.soundpod.utils.shuffleModeEnabledKey
import com.github.soundpod.utils.trackLoopEnabledKey
import java.io.File

const val WIDGET_BG_IS_WHITE_PREF = "widget_bg_is_white"
const val WIDGET_BG_OPACITY_PREF = "widget_bg_opacity"
const val WIDGET_MATCH_DARK_PREF = "widget_match_dark"

val widgetSongTitleKey = stringPreferencesKey("widget_song_title")
val widgetArtistKey = stringPreferencesKey("widget_artist")
val widgetIsPlayingKey = booleanPreferencesKey("widget_is_playing")
val widgetArtworkPathKey = stringPreferencesKey("widget_artwork_path")
val widgetArtworkSourceKey = stringPreferencesKey("widget_artwork_source")
val widgetRepeatModeKey = intPreferencesKey("widget_repeat_mode")
val widgetShuffleEnabledKey = booleanPreferencesKey("widget_shuffle_enabled")

val isPlayingParamKey = ActionParameters.Key<Boolean>("is_playing_param")
private val expandPlayerParamKey = ActionParameters.Key<Boolean>("expandPlayerBottomSheet")

val widgetBgColorIsWhiteKey = booleanPreferencesKey("widget_bg_is_white")
val widgetBgOpacityKey = floatPreferencesKey("widget_bg_opacity")
val widgetMatchDarkKey = booleanPreferencesKey("widget_match_dark")

private data class WidgetColors(
    val background: ColorProvider,
    val primaryContent: ColorProvider,
    val secondaryContent: ColorProvider,
    val inactiveContent: ColorProvider,
    val playButtonBackground: ColorProvider,
    val placeholderBackground: ColorProvider
)

class MusicPlayerWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(COMPACT_SIZE, EXPANDED_SIZE)
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            GlanceTheme {
                val prefs = currentState<Preferences>()
                val appPrefs = context.preferences

                val songTitle = prefs[widgetSongTitleKey] ?: context.getString(R.string.not_playing)
                val artist = prefs[widgetArtistKey] ?: context.getString(R.string.app_name)
                val isPlaying = prefs[widgetIsPlayingKey] ?: false
                val artworkPath = prefs[widgetArtworkPathKey]
                val repeatMode = prefs[widgetRepeatModeKey] ?: when {
                    appPrefs.getBoolean(trackLoopEnabledKey, false) -> Player.REPEAT_MODE_ONE
                    appPrefs.getBoolean(queueLoopEnabledKey, false) -> Player.REPEAT_MODE_ALL
                    else -> Player.REPEAT_MODE_OFF
                }
                val shuffleEnabled = prefs[widgetShuffleEnabledKey]
                    ?: appPrefs.getBoolean(shuffleModeEnabledKey, false)

                val isWhite = prefs[widgetBgColorIsWhiteKey]
                    ?: appPrefs.getBoolean(WIDGET_BG_IS_WHITE_PREF, false)
                val opacity = (prefs[widgetBgOpacityKey]
                    ?: appPrefs.getFloat(WIDGET_BG_OPACITY_PREF, 0.5f)).coerceIn(0f, 1f)
                val matchDark = prefs[widgetMatchDarkKey]
                    ?: appPrefs.getBoolean(WIDGET_MATCH_DARK_PREF, true)

                val bitmap = loadOptimizedBitmap(artworkPath)
                val colors = resolveWidgetColors(isWhite = isWhite, opacity = opacity, matchDark = matchDark)

                val isCompact = LocalSize.current.height < 96.dp
                if (isCompact) {
                    CompactWidgetLayout(
                        songTitle = songTitle,
                        artist = artist,
                        isPlaying = isPlaying,
                        bitmap = bitmap,
                        colors = colors
                    )
                } else {
                    ExpandedWidgetLayout(
                        songTitle = songTitle,
                        artist = artist,
                        isPlaying = isPlaying,
                        repeatMode = repeatMode,
                        shuffleEnabled = shuffleEnabled,
                        bitmap = bitmap,
                        colors = colors
                    )
                }
            }
        }
    }

    private fun resolveWidgetColors(
        isWhite: Boolean,
        opacity: Float,
        matchDark: Boolean
    ): WidgetColors {
        val darkCardBase = Color(0xFF121212)
        val lightCardBase = Color.White
        val lightText = Color.White
        val darkText = Color(0xFF141414)

        val dayBaseBg = if (isWhite) lightCardBase else darkCardBase
        val nightBaseBg = if (matchDark || !isWhite) darkCardBase else lightCardBase

        val dayPrimary = if (isWhite) darkText else lightText
        val nightPrimary = if (matchDark || !isWhite) lightText else darkText

        return WidgetColors(
            background = DayNightColorProvider(
                day = dayBaseBg.copy(alpha = opacity),
                night = nightBaseBg.copy(alpha = opacity)
            ),
            primaryContent = DayNightColorProvider(day = dayPrimary, night = nightPrimary),
            secondaryContent = DayNightColorProvider(
                day = dayPrimary.copy(alpha = 0.72f),
                night = nightPrimary.copy(alpha = 0.72f)
            ),
            inactiveContent = DayNightColorProvider(
                day = dayPrimary.copy(alpha = 0.44f),
                night = nightPrimary.copy(alpha = 0.44f)
            ),
            playButtonBackground = DayNightColorProvider(
                day = dayPrimary.copy(alpha = 0.14f),
                night = nightPrimary.copy(alpha = 0.16f)
            ),
            placeholderBackground = DayNightColorProvider(
                day = dayPrimary.copy(alpha = 0.10f),
                night = nightPrimary.copy(alpha = 0.12f)
            )
        )
    }

    private fun loadOptimizedBitmap(path: String?): Bitmap? {
        if (path == null) return null
        return try {
            val file = File(path)
            if (!file.exists()) return null

            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, boundsOptions)

            var sampleSize = 1
            while (boundsOptions.outWidth / sampleSize > 256 && boundsOptions.outHeight / sampleSize > 256) {
                sampleSize *= 2
            }

            val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeFile(path, decodeOptions)
        } catch (_: Exception) {
            null
        }
    }

    @Composable
    private fun CompactWidgetLayout(
        songTitle: String,
        artist: String,
        isPlaying: Boolean,
        bitmap: Bitmap?,
        colors: WidgetColors
    ) {
        val openPlayerAction = actionStartActivity<MainActivity>(
            actionParametersOf(expandPlayerParamKey to true)
        )

        Box(
            modifier = GlanceModifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(colors.background)
                    .cornerRadius(20.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .clickable(openPlayerAction),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AlbumArtView(
                        bitmap = bitmap,
                        size = 44.dp,
                        cornerRadius = 12.dp,
                        colors = colors
                    )

                    Spacer(modifier = GlanceModifier.width(10.dp))

                    Column(
                        modifier = GlanceModifier.defaultWeight(),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text(
                            text = songTitle,
                            maxLines = 1,
                            style = TextStyle(
                                color = colors.primaryContent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Spacer(modifier = GlanceModifier.height(2.dp))
                        Text(
                            text = artist,
                            maxLines = 1,
                            style = TextStyle(
                                color = colors.secondaryContent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Normal
                            )
                        )
                    }
                }

                Spacer(modifier = GlanceModifier.width(8.dp))

                ControlButton(
                    iconRes = R.drawable.skip_previous,
                    iconSize = 20.dp,
                    touchSize = 34.dp,
                    tint = colors.primaryContent,
                    contentDescription = "Previous",
                    actionModifier = GlanceModifier.clickable(actionRunCallback<SkipPreviousAction>())
                )
                Spacer(modifier = GlanceModifier.width(2.dp))
                PlayPauseButton(
                    isPlaying = isPlaying,
                    iconSize = 22.dp,
                    touchSize = 38.dp,
                    colors = colors
                )
                Spacer(modifier = GlanceModifier.width(2.dp))
                ControlButton(
                    iconRes = R.drawable.skip_next,
                    iconSize = 20.dp,
                    touchSize = 34.dp,
                    tint = colors.primaryContent,
                    contentDescription = "Next",
                    actionModifier = GlanceModifier.clickable(actionRunCallback<SkipNextAction>())
                )
            }
        }
    }

    @Composable
    private fun ExpandedWidgetLayout(
        songTitle: String,
        artist: String,
        isPlaying: Boolean,
        repeatMode: Int,
        shuffleEnabled: Boolean,
        bitmap: Bitmap?,
        colors: WidgetColors
    ) {
        val context = LocalContext.current
        val openPlayerAction = actionStartActivity<MainActivity>(
            actionParametersOf(expandPlayerParamKey to true)
        )

        val repeatIconRes = when (repeatMode) {
            Player.REPEAT_MODE_ONE -> R.drawable.repeat_one
            Player.REPEAT_MODE_ALL -> R.drawable.repeat
            else -> R.drawable.repeat_off
        }
        val repeatTint = if (repeatMode == Player.REPEAT_MODE_OFF) {
            colors.inactiveContent
        } else {
            colors.primaryContent
        }
        val shuffleTint = if (shuffleEnabled) {
            colors.primaryContent
        } else {
            colors.inactiveContent
        }

        Box(
            modifier = GlanceModifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(colors.background)
                    .cornerRadius(24.dp)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = GlanceModifier.clickable(openPlayerAction),
                    contentAlignment = Alignment.Center
                ) {
                    AlbumArtView(
                        bitmap = bitmap,
                        size = 76.dp,
                        cornerRadius = 16.dp,
                        colors = colors
                    )
                }

                Spacer(modifier = GlanceModifier.width(14.dp))

                Column(
                    modifier = GlanceModifier.defaultWeight(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .clickable(openPlayerAction),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text(
                            text = songTitle,
                            maxLines = 1,
                            style = TextStyle(
                                color = colors.primaryContent,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Spacer(modifier = GlanceModifier.height(2.dp))
                        Text(
                            text = artist,
                            maxLines = 1,
                            style = TextStyle(
                                color = colors.secondaryContent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Normal
                            )
                        )
                    }

                    Spacer(modifier = GlanceModifier.height(10.dp))

                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ControlButton(
                            iconRes = R.drawable.shuffle,
                            iconSize = 18.dp,
                            touchSize = 32.dp,
                            tint = shuffleTint,
                            contentDescription = context.getString(R.string.shuffle),
                            actionModifier = GlanceModifier.clickable(actionRunCallback<ToggleShuffleAction>())
                        )
                        Spacer(modifier = GlanceModifier.defaultWeight())
                        ControlButton(
                            iconRes = R.drawable.skip_previous,
                            iconSize = 22.dp,
                            touchSize = 36.dp,
                            tint = colors.primaryContent,
                            contentDescription = "Previous",
                            actionModifier = GlanceModifier.clickable(actionRunCallback<SkipPreviousAction>())
                        )
                        Spacer(modifier = GlanceModifier.defaultWeight())
                        PlayPauseButton(
                            isPlaying = isPlaying,
                            iconSize = 24.dp,
                            touchSize = 42.dp,
                            colors = colors
                        )
                        Spacer(modifier = GlanceModifier.defaultWeight())
                        ControlButton(
                            iconRes = R.drawable.skip_next,
                            iconSize = 22.dp,
                            touchSize = 36.dp,
                            tint = colors.primaryContent,
                            contentDescription = "Next",
                            actionModifier = GlanceModifier.clickable(actionRunCallback<SkipNextAction>())
                        )
                        Spacer(modifier = GlanceModifier.defaultWeight())
                        ControlButton(
                            iconRes = repeatIconRes,
                            iconSize = 18.dp,
                            touchSize = 32.dp,
                            tint = repeatTint,
                            contentDescription = "Repeat",
                            actionModifier = GlanceModifier.clickable(actionRunCallback<ToggleRepeatAction>())
                        )
                    }
                }
            }
        }
    }

    companion object {
        private val COMPACT_SIZE = DpSize(180.dp, 64.dp)
        private val EXPANDED_SIZE = DpSize(250.dp, 110.dp)
    }
}

@Composable
private fun AlbumArtView(
    bitmap: Bitmap?,
    size: Dp,
    cornerRadius: Dp,
    colors: WidgetColors
) {
    if (bitmap != null) {
        Image(
            provider = ImageProvider(bitmap),
            contentDescription = "Album Art",
            contentScale = ContentScale.Crop,
            modifier = GlanceModifier
                .size(size)
                .cornerRadius(cornerRadius)
        )
    } else {
        Box(
            modifier = GlanceModifier
                .size(size)
                .background(colors.placeholderBackground)
                .cornerRadius(cornerRadius),
            contentAlignment = Alignment.Center
        ) {
            Image(
                provider = ImageProvider(R.drawable.music_icon),
                contentDescription = "Album Art",
                colorFilter = ColorFilter.tint(colors.secondaryContent),
                modifier = GlanceModifier.size(size / 2)
            )
        }
    }
}

@Composable
private fun PlayPauseButton(
    isPlaying: Boolean,
    iconSize: Dp,
    touchSize: Dp,
    colors: WidgetColors
) {
    Box(
        modifier = GlanceModifier
            .size(touchSize)
            .background(colors.playButtonBackground)
            .cornerRadius(touchSize / 2)
            .clickable(
                actionRunCallback<TogglePlayAction>(
                    actionParametersOf(isPlayingParamKey to isPlaying)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Image(
            provider = ImageProvider(if (isPlaying) R.drawable.pause else R.drawable.play),
            contentDescription = if (isPlaying) "Pause" else "Play",
            colorFilter = ColorFilter.tint(colors.primaryContent),
            modifier = GlanceModifier.size(iconSize)
        )
    }
}

@Composable
private fun ControlButton(
    iconRes: Int,
    iconSize: Dp,
    touchSize: Dp,
    tint: ColorProvider,
    contentDescription: String?,
    actionModifier: GlanceModifier
) {
    Box(
        modifier = actionModifier.size(touchSize),
        contentAlignment = Alignment.Center
    ) {
        Image(
            provider = ImageProvider(iconRes),
            contentDescription = contentDescription,
            colorFilter = ColorFilter.tint(tint),
            modifier = GlanceModifier.size(iconSize)
        )
    }
}

private fun dispatchPlayerAction(context: Context, action: String) {
    if (PlayerService.isRunning) {
        context.sendBroadcast(Intent(action).setPackage(context.packageName))
    } else {
        ContextCompat.startForegroundService(
            context,
            Intent(context, PlayerService::class.java).setAction(action)
        )
    }
}

class TogglePlayAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val isPlaying = parameters[isPlayingParamKey] ?: false
        val actionString = if (isPlaying) PlayerService.ACTION_PAUSE else PlayerService.ACTION_PLAY
        if (!PlayerService.isRunning && isPlaying) {
            updateAppWidgetState(context, glanceId) { prefs ->
                prefs[widgetIsPlayingKey] = false
            }
            MusicPlayerWidget().update(context, glanceId)
            return
        }
        dispatchPlayerAction(context, actionString)
    }
}

class SkipNextAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        dispatchPlayerAction(context, PlayerService.ACTION_NEXT)
    }
}

class SkipPreviousAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        dispatchPlayerAction(context, PlayerService.ACTION_PREVIOUS)
    }
}

class ToggleRepeatAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        if (PlayerService.isRunning) {
            context.sendBroadcast(Intent(PlayerService.ACTION_REPEAT).setPackage(context.packageName))
        } else {
            val prefs = context.preferences
            val nextMode = when {
                prefs.getBoolean(trackLoopEnabledKey, false) -> {
                    prefs.edit {
                        putBoolean(trackLoopEnabledKey, false)
                        putBoolean(queueLoopEnabledKey, false)
                    }
                    Player.REPEAT_MODE_OFF
                }
                prefs.getBoolean(queueLoopEnabledKey, false) -> {
                    prefs.edit {
                        putBoolean(queueLoopEnabledKey, false)
                        putBoolean(trackLoopEnabledKey, true)
                    }
                    Player.REPEAT_MODE_ONE
                }
                else -> {
                    prefs.edit {
                        putBoolean(queueLoopEnabledKey, true)
                    }
                    Player.REPEAT_MODE_ALL
                }
            }
            updateAppWidgetState(context, glanceId) { state ->
                state[widgetRepeatModeKey] = nextMode
            }
            MusicPlayerWidget().update(context, glanceId)
        }
    }
}

class ToggleShuffleAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        if (PlayerService.isRunning) {
            context.sendBroadcast(Intent(PlayerService.ACTION_SHUFFLE).setPackage(context.packageName))
        } else {
            val prefs = context.preferences
            val nextShuffle = !prefs.getBoolean(shuffleModeEnabledKey, false)
            prefs.edit { putBoolean(shuffleModeEnabledKey, nextShuffle) }
            updateAppWidgetState(context, glanceId) { state ->
                state[widgetShuffleEnabledKey] = nextShuffle
            }
            MusicPlayerWidget().update(context, glanceId)
        }
    }
}
