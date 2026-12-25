@file:Suppress("DEPRECATION")

package com.github.soundpod.service

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.ContextCompat.startForegroundService
import androidx.core.content.edit
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.analytics.PlaybackStatsListener
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink.DefaultAudioProcessorChain
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.github.innertube.models.NavigationEndpoint
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.query
import com.github.soundpod.utils.InvincibleService
import com.github.soundpod.utils.broadCastPendingIntent
import com.github.soundpod.utils.forceSeekToNext
import com.github.soundpod.utils.forceSeekToPrevious
import com.github.soundpod.utils.formatAsDuration
import com.github.soundpod.utils.intent
import com.github.soundpod.utils.isAtLeastAndroid13
import com.github.soundpod.utils.isAtLeastAndroid8
import com.github.soundpod.utils.isInvincibilityEnabledKey
import com.github.soundpod.utils.isShowingThumbnailInLockscreenKey
import com.github.soundpod.utils.pauseOnAppCloseKey
import com.github.soundpod.utils.persistentQueueKey
import com.github.soundpod.utils.playbackPitchKey
import com.github.soundpod.utils.playbackSpeedKey
import com.github.soundpod.utils.preferences
import com.github.soundpod.utils.queueLoopEnabledKey
import com.github.soundpod.utils.resumePlaybackWhenDeviceConnectedKey
import com.github.soundpod.utils.shouldBePlaying
import com.github.soundpod.utils.shuffleModeEnabledKey
import com.github.soundpod.utils.skipSilenceKey
import com.github.soundpod.utils.stopAfterCurrentKey
import com.github.soundpod.utils.trackLoopEnabledKey
import com.github.soundpod.utils.volumeNormalizationKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.cancellable
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapMerge
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import android.os.Binder as AndroidBinder

@androidx.annotation.OptIn(UnstableApi::class)
class PlayerService : InvincibleService(), Player.Listener,
    SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var mediaSessionManager: PlayerMediaSessionManager

    private lateinit var cacheManager: PlayerCacheManager
    private lateinit var player: ExoPlayer

    private lateinit var widgetUpdater: WidgetUpdater

    private lateinit var audioEffectManager: AudioEffectManager

    private lateinit var playerNotificationManager: PlayerNotificationManager

    private lateinit var sleepTimerManager: SleepTimerManager

    private lateinit var radioManager: YouTubeRadioManager

    private lateinit var queueManager: QueuePersistenceManager
    private lateinit var bitmapProvider: BitmapProvider
    private lateinit var mediaSourceProvider: PlayerMediaSourceProvider
    private lateinit var downloadManager: DownloadManager
    private lateinit var preCacheManager: PreCacheManager
    private lateinit var analyticsTracker: PlaybackAnalyticsTracker

    private val coroutineScope = CoroutineScope(Dispatchers.IO) + SupervisorJob()

    private var positionSaveJob: Job? = null

    private var isPersistentQueueEnabled = true
    private var isShowingThumbnailInLockscreen = true
    override var isInvincibilityEnabled = false

    private var audioManager: AudioManager? = null
    private var audioDeviceCallback: AudioDeviceCallback? = null

    private val binder = Binder()

    private var isNotificationStarted = false
    private var pendingWidgetAction: String? = null

    private val widgetActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_REPEAT -> loopAction()
                ACTION_SHUFFLE -> player.shuffleModeEnabled = !player.shuffleModeEnabled
                ACTION_SYNC_WIDGET -> syncWidget()
            }
        }
    }

    override val notificationId: Int
        get() = NOTIFICATION_ID

    private val mediaItemState = MutableStateFlow<MediaItem?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val isLikedState = mediaItemState
        .flatMapMerge { item ->
            item?.mediaId?.let {
                db
                    .likedAt(it)
                    .distinctUntilChanged()
                    .cancellable()
            } ?: flowOf(null)
        }
        .map { it != null }
        .stateIn(
            scope = coroutineScope,
            started = SharingStarted.Eagerly,
            initialValue = false
        )

    override fun onBind(intent: Intent?): AndroidBinder {
        super.onBind(intent)
        return binder
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        widgetUpdater = WidgetUpdater(applicationContext, coroutineScope)

        bitmapProvider = BitmapProvider(
            context = applicationContext,
            bitmapSize = (256 * resources.displayMetrics.density).roundToInt(),
            colorProvider = { isSystemInDarkMode ->
                if (isSystemInDarkMode) Color.BLACK else Color.WHITE
            }
        )

        preferences.registerOnSharedPreferenceChangeListener(this)

        val preferences = preferences
        isPersistentQueueEnabled = preferences.getBoolean(persistentQueueKey, true)
        isInvincibilityEnabled = preferences.getBoolean(isInvincibilityEnabledKey, false)
        isShowingThumbnailInLockscreen = preferences.getBoolean(isShowingThumbnailInLockscreenKey, false)

        cacheManager = PlayerCacheManager(this)
        downloadManager = DownloadManager.getInstance(this)

        mediaSourceProvider = PlayerMediaSourceProvider(this, cacheManager, downloadManager)
        preCacheManager = PreCacheManager(this, cacheManager, mediaSourceProvider, downloadManager)
        mediaSourceProvider.setPreCacheManager(preCacheManager)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                1000, // minBufferMs
                5000, // maxBufferMs
                500, // bufferForPlaybackMs
                1000 // bufferForPlaybackAfterRebufferMs
            )
            .build()

        player = ExoPlayer.Builder(this, createRendersFactory(), mediaSourceProvider.createMediaSourceFactory())
            .setLoadControl(loadControl)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setUsePlatformDiagnostics(false)
            .build()

        player.repeatMode = when {
            preferences.getBoolean(trackLoopEnabledKey, false) -> Player.REPEAT_MODE_ONE
            preferences.getBoolean(queueLoopEnabledKey, false) -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }

        player.shuffleModeEnabled = preferences.getBoolean(shuffleModeEnabledKey, false)
        player.skipSilenceEnabled = preferences.getBoolean(skipSilenceKey, false)
        player.pauseAtEndOfMediaItems = preferences.getBoolean(stopAfterCurrentKey, false)
        player.playbackParameters = androidx.media3.common.PlaybackParameters(
            preferences.getFloat(playbackSpeedKey, 1f),
            preferences.getFloat(playbackPitchKey, 1f)
        )
        player.addListener(this)
        analyticsTracker = PlaybackAnalyticsTracker()
        player.addAnalyticsListener(PlaybackStatsListener(false, analyticsTracker))

        audioEffectManager = AudioEffectManager(this, player, coroutineScope)
        radioManager = YouTubeRadioManager(player, coroutineScope)

        mediaSessionManager = PlayerMediaSessionManager(
            context = this,
            player = player,
            coroutineScope = coroutineScope,
            onPlayAction = { play() },
            onLikeAction = { likeAction() },
            onLoopAction = { loopAction() }
        )

        playerNotificationManager = PlayerNotificationManager(
            context = this,
            player = player,
            mediaSessionToken = mediaSessionManager.mediaSession.sessionToken,
            bitmapProvider = bitmapProvider,
            onPlayAction = { play() },
            onCoverArtReady = {
                maybeShowSongCoverInLockScreen()
                syncWidget()
            }
        )

        sleepTimerManager = SleepTimerManager(this, coroutineScope, playerNotificationManager.notificationManager) {
            player.pause()
            stopForeground(true)
            stopSelf()
        }

        ContextCompat.registerReceiver(
            this,
            widgetActionReceiver,
            IntentFilter().apply {
                addAction(ACTION_REPEAT)
                addAction(ACTION_SHUFFLE)
                addAction(ACTION_SYNC_WIDGET)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        queueManager = QueuePersistenceManager(player, coroutineScope)

        queueManager.restoreQueue(isPersistentQueueEnabled) {
            pendingWidgetAction?.let { action ->
                pendingWidgetAction = null
                handleWidgetPlaybackAction(action)
            }
        }

        coroutineScope.launch {
            isLikedState
                .onEach { withContext(Dispatchers.Main) { updatePlaybackState() } }
                .collect()
        }

        maybeResumePlaybackWhenDeviceConnected()
        preCacheManager.cleanUp()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_PLAY || action == ACTION_NEXT || action == ACTION_PREVIOUS || action == ACTION_PAUSE) {
            if (!isNotificationStarted) {
                val fgNotification = notification() ?: createBootstrapNotification()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        fgNotification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else {
                    startForeground(NOTIFICATION_ID, fgNotification)
                }
            }
            if (queueManager.isRestoreFinished) {
                handleWidgetPlaybackAction(action)
            } else {
                pendingWidgetAction = action
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        queueManager.saveQueue(isPersistentQueueEnabled, immediate = true)
        if (preferences.getBoolean(pauseOnAppCloseKey, false)) {
            stopSelf()
        } else if (!player.shouldBePlaying) {
            broadCastPendingIntent<NotificationDismissReceiver>().send()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        WidgetUpdater.markStopped(applicationContext)
        try {
            unregisterReceiver(widgetActionReceiver)
        } catch (_: Exception) {
        }

        positionSaveJob?.cancel()
        YouTubePlaybackHistoryReporter.release()
        queueManager.saveQueue(isPersistentQueueEnabled, immediate = true)
        preferences.unregisterOnSharedPreferenceChangeListener(this)

        player.removeListener(this)
        player.stop()
        player.release()

        playerNotificationManager.notificationManager?.cancel(NOTIFICATION_ID)
        playerNotificationManager.release()

        mediaSessionManager.release()
        preCacheManager.release()
        cacheManager.release()

        audioEffectManager.release()

        super.onDestroy()
    }

    override fun shouldBeInvincible(): Boolean {
        return !player.shouldBePlaying
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        if (bitmapProvider.setDefaultBitmap() && player.currentMediaItem != null) {
            playerNotificationManager.notificationManager?.notify(NOTIFICATION_ID, notification())
        }
        super.onConfigurationChanged(newConfig)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        mediaItemState.update { mediaItem }
        val isRestoringQueue = queueManager.isRestoring
        if (!isRestoringQueue) {
            queueManager.saveQueue(isPersistentQueueEnabled)
        }

        maybeRecoverPlaybackError()
        audioEffectManager.maybeNormalizeVolume()
        if (!isRestoringQueue) {
            maybeProcessRadio(mediaItem, reason)
            prefetchNextTrack()
        } else {
            radioManager.syncCurrentIndex()
        }
        maybeFetchLyrics(mediaItem)
        if (!isRestoringQueue) {
            YouTubePlaybackHistoryReporter.onTrackChanged(mediaItem?.mediaId, player.isPlaying)
        }

        mediaItem?.mediaId?.let { videoId ->
            coroutineScope.launch {
                db.updatePrecachedTimestamp(videoId)
                if (!isRestoringQueue && reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                    db.incrementRepeatCount(videoId)
                }
            }
        }

        if (mediaItem == null) {
            bitmapProvider.listener?.invoke(null)
        } else if (mediaItem.mediaMetadata.artworkUri == bitmapProvider.lastUri) {
            bitmapProvider.listener?.invoke(bitmapProvider.lastBitmap)
        }

        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) {
            mediaSessionManager.updateQueue(player.currentTimeline)
        }
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int
    ) {
        if (queueManager.isRestoring) return
        if (reason != Player.DISCONTINUITY_REASON_SEEK && reason != Player.DISCONTINUITY_REASON_SKIP) return

        val oldMediaId = oldPosition.mediaItem?.mediaId ?: return
        val newMediaId = newPosition.mediaItem?.mediaId
        if (oldMediaId == newMediaId) return

        val isQuickSkip = oldPosition.positionMs in 0L..15_000L
        coroutineScope.launch {
            db.incrementSkipCount(oldMediaId, isQuickSkip)
        }
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED || reason == Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) {
            mediaSessionManager.updateQueue(timeline)
            if (!queueManager.isRestoring && reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                queueManager.saveQueue(isPersistentQueueEnabled)
            }
            if (!queueManager.isRestoring && player.shouldBePlaying) {
                prefetchNextTrack()
            }
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        positionSaveJob?.cancel()
        YouTubePlaybackHistoryReporter.onIsPlayingChanged(
            isPlaying = isPlaying,
            currentVideoId = player.currentMediaItem?.mediaId,
        )
        if (isPlaying) {
            prefetchNextTrack()
            positionSaveJob = coroutineScope.launch {
                while (isActive) {
                    delay(15.seconds)
                    withContext(Dispatchers.Main) {
                        queueManager.savePositionOnly(isPersistentQueueEnabled)
                    }
                }
            }
        } else {
            positionSaveJob = null
        }
    }

    private fun prefetchNextTrack() {
        val currentIndex = player.currentMediaItemIndex
        val totalItems = player.mediaItemCount

        val mediaItemsToPrefetch = mutableListOf<MediaItem>()

        for (i in 1..3) { // Prefetch next 3 tracks
            val nextIndex = currentIndex + i
            if (nextIndex >= totalItems) break

            val nextMediaItem = player.getMediaItemAt(nextIndex)
            val videoId = nextMediaItem.mediaId

            if (videoId.isBlank() || videoId.startsWith("http") || videoId.startsWith("content://") || videoId.startsWith("file://")) continue

            mediaItemsToPrefetch.add(nextMediaItem)
        }

        if (mediaItemsToPrefetch.isNotEmpty()) {
            Log.d("SoundPod-Prefetch", "Triggering prefetch for: ${mediaItemsToPrefetch.map { it.mediaId }}")
            preCacheManager.preCache(mediaItemsToPrefetch, prioritize = true)

            // Also pre-fetch lyrics and artwork for the very next track
            coroutineScope.launch {
                val nextTrack = mediaItemsToPrefetch.first()
                LyricsFetcher.fetchLyrics(
                    mediaId = nextTrack.mediaId,
                    mediaItem = nextTrack,
                    mediaMetadata = nextTrack.mediaMetadata
                )
            }
        }
    }

    private fun maybeRecoverPlaybackError() {
        if (player.playerError != null) {
            player.currentMediaItem?.mediaId?.let { videoId ->
                mediaSourceProvider.evictUrl(videoId)
                cacheManager.removeCache(videoId)
            }
            player.prepare()
        }
    }
    private fun maybeProcessRadio(mediaItem: MediaItem?, reason: Int) {
        radioManager.onMediaItemTransition(mediaItem, reason)
    }

    private fun maybePersistDuration(mediaItem: MediaItem?, durationMs: Long) {
        val mediaId = mediaItem?.mediaId
            ?.takeIf { it.isNotBlank() && !it.startsWith("content://") }
            ?: return
        if (durationMs <= 0L) return
        val formattedDuration = formatAsDuration(durationMs)

        coroutineScope.launch(Dispatchers.IO) {
            val existing = db.getSong(mediaId) ?: return@launch
            if (existing.durationText.isNullOrBlank()) {
                db.updateDurationText(mediaId, formattedDuration)
            }
        }
    }

    private fun maybeFetchLyrics(mediaItem: MediaItem?) {
        val mediaId = mediaItem?.mediaId ?: return
        val durationMs = player.duration.takeIf { it > 0L }

        coroutineScope.launch(Dispatchers.IO) {
            LyricsFetcher.fetchLyrics(
                mediaId = mediaId,
                mediaItem = mediaItem,
                durationMs = durationMs,
                persistIfMissingSong = true
            )
        }
    }

    private fun maybeShowSongCoverInLockScreen() {
        mediaSessionManager.updateMetadata(
            bitmapProvider = bitmapProvider,
            isAtLeastAndroid13 = isAtLeastAndroid13,
            isShowingThumbnailInLockscreen = isShowingThumbnailInLockscreen
        )
    }

    private fun maybeResumePlaybackWhenDeviceConnected() {

        if (preferences.getBoolean(resumePlaybackWhenDeviceConnectedKey, false)) {
            if (audioManager == null) {
                audioManager = getSystemService(AUDIO_SERVICE) as AudioManager?
            }

            audioDeviceCallback = object : AudioDeviceCallback() {
                private fun canPlayMusic(audioDeviceInfo: AudioDeviceInfo): Boolean {
                    return audioDeviceInfo.isSink && (audioDeviceInfo.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                            audioDeviceInfo.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            audioDeviceInfo.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            (isAtLeastAndroid8 && audioDeviceInfo.type == AudioDeviceInfo.TYPE_USB_HEADSET))
                }

                override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
                    if (!player.isPlaying && addedDevices.any(::canPlayMusic)) {
                        player.play()
                    }
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) = Unit
            }

            audioManager?.registerAudioDeviceCallback(audioDeviceCallback, handler)

        } else {
            audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback)
            audioDeviceCallback = null
        }
    }

    private fun updatePlaybackState() = coroutineScope.launch {
        mediaSessionManager.updatePlaybackState(isLikedState.value)
    }


    override fun onEvents(player: Player, events: Player.Events) {

        if (events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_MEDIA_METADATA_CHANGED,
                Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_PLAYBACK_STATE_CHANGED
            )) {
            mediaSessionManager.updateMetadata(bitmapProvider, isAtLeastAndroid13, isShowingThumbnailInLockscreen)
        }

        if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) &&
            player.playbackState == Player.STATE_READY &&
            player.duration > 0L
        ) {
            if (!player.isCurrentMediaItemLive && !player.isCurrentMediaItemDynamic) {
                maybePersistDuration(player.currentMediaItem, player.duration)
            }
            maybeFetchLyrics(player.currentMediaItem)
        }

        //Playback state updates
        if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_POSITION_DISCONTINUITY)) {
            updatePlaybackState()
        }

        if (events.contains(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) {
            preferences.edit { putBoolean(shuffleModeEnabledKey, player.shuffleModeEnabled) }
        }

        //Widget updates
        if (events.containsAny(
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_MEDIA_METADATA_CHANGED,
                Player.EVENT_REPEAT_MODE_CHANGED,
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED
            )
        ) {
            syncWidget()
        }

        //Notification Lifecycle
        if (events.containsAny(
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_POSITION_DISCONTINUITY
            )
        ) {
            if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) && !player.playWhenReady && !queueManager.isRestoring) {
                queueManager.saveQueue(isPersistentQueueEnabled, immediate = true)
            } else if (events.contains(Player.EVENT_POSITION_DISCONTINUITY) && !queueManager.isRestoring) {
                queueManager.saveQueue(isPersistentQueueEnabled)
            }
            val notification = notification()

            if (notification == null) {
                isNotificationStarted = false
                makeInvincible(false)

                stopForeground(STOP_FOREGROUND_REMOVE)

                audioEffectManager.sendCloseEqualizerIntent()
                playerNotificationManager.notificationManager?.cancel(NOTIFICATION_ID)
                return
            }

            if (player.shouldBePlaying && !isNotificationStarted) {
                isNotificationStarted = true
                startForegroundService(this@PlayerService, intent<PlayerService>())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                makeInvincible(false)
                audioEffectManager.sendOpenEqualizerIntent()
            } else {
                if (!player.shouldBePlaying) {
                    isNotificationStarted = false

                    stopForeground(STOP_FOREGROUND_DETACH)

                    makeInvincible(true)
                    audioEffectManager.sendCloseEqualizerIntent()
                }
                playerNotificationManager.notificationManager?.notify(NOTIFICATION_ID, notification)
            }
        }
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        when (key) {
            persistentQueueKey -> if (sharedPreferences != null) {
                isPersistentQueueEnabled =
                    sharedPreferences.getBoolean(key, true)
                if (isPersistentQueueEnabled) {
                    queueManager.saveQueue(true, immediate = true)
                } else {
                    queueManager.clearQueue(clearPlayer = false)
                }
            }

            shuffleModeEnabledKey -> if (sharedPreferences != null) {
                player.shuffleModeEnabled = sharedPreferences.getBoolean(key, false)
            }

            volumeNormalizationKey -> audioEffectManager.maybeNormalizeVolume()

            playbackSpeedKey, playbackPitchKey -> if (sharedPreferences != null) {
                player.playbackParameters = androidx.media3.common.PlaybackParameters(
                    sharedPreferences.getFloat(playbackSpeedKey, 1f),
                    sharedPreferences.getFloat(playbackPitchKey, 1f)
                )
            }

            resumePlaybackWhenDeviceConnectedKey -> maybeResumePlaybackWhenDeviceConnected()

            isInvincibilityEnabledKey -> if (sharedPreferences != null) {
                isInvincibilityEnabled =
                    sharedPreferences.getBoolean(key, isInvincibilityEnabled)
            }

            skipSilenceKey -> if (sharedPreferences != null) {
                player.skipSilenceEnabled = sharedPreferences.getBoolean(key, false)
            }

            stopAfterCurrentKey -> if (sharedPreferences != null) {
                player.pauseAtEndOfMediaItems = sharedPreferences.getBoolean(key, false)
            }

            isShowingThumbnailInLockscreenKey -> {
                if (sharedPreferences != null) {
                    isShowingThumbnailInLockscreen = sharedPreferences.getBoolean(key, true)
                }
                maybeShowSongCoverInLockScreen()
            }

            trackLoopEnabledKey, queueLoopEnabledKey -> {
                player.repeatMode = when {
                    preferences.getBoolean(trackLoopEnabledKey, false) -> Player.REPEAT_MODE_ONE
                    preferences.getBoolean(queueLoopEnabledKey, false) -> Player.REPEAT_MODE_ALL
                    else -> Player.REPEAT_MODE_OFF
                }
                updatePlaybackState()
            }
        }
    }

    override fun notification(): Notification? {
        return playerNotificationManager.getNotification()
    }
    private fun createRendersFactory(): RenderersFactory {
        val audioSink = DefaultAudioSink.Builder(applicationContext)
            .setEnableFloatOutput(false)
            .setAudioProcessorChain(
                DefaultAudioProcessorChain(
                    arrayOf(VisualizerAudioProcessor()),
                    SilenceSkippingAudioProcessor(2_000_000, 0.01f, 2_000_000, 0, 256),
                    SonicAudioProcessor()
                )
            )
            .build()

        return RenderersFactory { handler: Handler?, _, audioListener: AudioRendererEventListener?, _, _ ->
            arrayOf(
                MediaCodecAudioRenderer(
                    this,
                    MediaCodecSelector.DEFAULT,
                    handler,
                    audioListener,
                    audioSink
                )
            )
        }
    }

    @androidx.compose.runtime.Stable
    inner class Binder : AndroidBinder() {
        val player get() = this@PlayerService.player
        val cache get() = this@PlayerService.cacheManager.cache
        val mediaSourceProvider get() = this@PlayerService.mediaSourceProvider
        val downloadManager get() = this@PlayerService.downloadManager
        val preCacheManager get() = this@PlayerService.preCacheManager
        val mediaSession get() = this@PlayerService.mediaSessionManager.mediaSession

        val sleepTimerMillisLeft get() = this@PlayerService.sleepTimerManager.millisLeft

        val downloadChanges get() = this@PlayerService.downloadManager.downloadChanges
        val activeDownloads get() = this@PlayerService.downloadManager.activeDownloads

        fun clearPersistentQueue() {
            this@PlayerService.radioManager.stop()
            this@PlayerService.queueManager.clearQueue(clearPlayer = true)
        }

        fun startSleepTimer(delay: Long) = sleepTimerManager.startTimer(delay)
        fun cancelSleepTimer() = sleepTimerManager.cancelTimer()

        fun setupRadio(
            endpoint: NavigationEndpoint.Endpoint.Watch?,
            title: String? = null,
            artist: String? = null
        ) = radioManager.setupRadio(endpoint, title, artist)
        fun stopRadio() = radioManager.stop()
    }

    private fun likeAction() = mediaItemState.value?.let { mediaItem ->
        val newLiked = !isLikedState.value
        query {
            try {
                db.like(
                    songId = mediaItem.mediaId,
                    likedAt = if (newLiked) System.currentTimeMillis() else null
                )
            } catch (_: Exception) {
            }
        }
        YouTubeLibrarySyncManager.syncLikeStatusAsync(mediaItem.mediaId, newLiked)
    }

    private fun loopAction() {
        preferences.edit {
            when (player.repeatMode) {
                Player.REPEAT_MODE_OFF -> {
                    putBoolean(queueLoopEnabledKey, true)
                }

                Player.REPEAT_MODE_ALL -> {
                    putBoolean(queueLoopEnabledKey, false)
                    putBoolean(trackLoopEnabledKey, true)
                }

                Player.REPEAT_MODE_ONE -> {
                    putBoolean(trackLoopEnabledKey, false)
                }
            }
        }
    }


    private fun syncWidget() {
        val currentArtworkUri = player.currentMediaItem?.mediaMetadata?.artworkUri
        val matchingBitmap = if (currentArtworkUri == bitmapProvider.lastUri) {
            bitmapProvider.lastBitmap
        } else {
            null
        }
        widgetUpdater.updateWidget(
            player = player,
            currentBitmap = matchingBitmap,
            artworkSourceKey = currentArtworkUri?.toString()
        )
    }

    private fun handleWidgetPlaybackAction(action: String) {
        if (player.mediaItemCount == 0) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        when (action) {
            ACTION_PLAY -> play()
            ACTION_PAUSE -> player.pause()
            ACTION_NEXT -> {
                player.forceSeekToNext()
                play()
            }
            ACTION_PREVIOUS -> {
                player.forceSeekToPrevious()
                play()
            }
        }
    }

    private fun createBootstrapNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, PlayerNotificationManager.NOTIFICATION_CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(R.drawable.app_icon)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.loading_message))
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun play() {
        if (player.playerError != null) {
            player.currentMediaItem?.mediaId?.let { videoId ->
                mediaSourceProvider.evictUrl(videoId)
                cacheManager.removeCache(videoId)
            }
            player.prepare()
        } else if (player.playbackState == Player.STATE_IDLE) {
            player.prepare()
        } else if (player.playbackState == Player.STATE_ENDED) {
            player.seekToDefaultPosition(0)
        }
        player.play()
    }

    companion object {
        const val NOTIFICATION_ID = 1001
        const val ACTION_PLAY = "com.github.soundpod.play"
        const val ACTION_PAUSE = "com.github.soundpod.pause"
        const val ACTION_NEXT = "com.github.soundpod.next"
        const val ACTION_PREVIOUS = "com.github.soundpod.previous"
        const val ACTION_REPEAT = "com.github.soundpod.repeat"
        const val ACTION_SHUFFLE = "com.github.soundpod.shuffle"
        const val ACTION_SYNC_WIDGET = "com.github.soundpod.SYNC_WIDGET"

        @Volatile
        var isRunning: Boolean = false
            private set
    }
}
