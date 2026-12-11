@file:kotlin.OptIn(ExperimentalAnimationApi::class)

package com.github.soundpod.ui.screens.player.layout.main

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.github.core.ui.LocalAppearance
import com.github.innertube.Innertube
import com.github.innertube.requests.likeData
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.github.DownloadProgressBar
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.models.SongLikeData
import com.github.soundpod.query
import com.github.soundpod.ui.animations.LoadingAnimation
import com.github.soundpod.ui.components.NonQueuedMediaItemMenu
import com.github.soundpod.ui.screens.player.ActionChipItem
import com.github.soundpod.ui.screens.player.PlayerMediaItem
import com.github.soundpod.ui.screens.player.PlayerMetrics
import com.github.soundpod.ui.screens.player.PlayerSeekBarDefault
import com.github.soundpod.ui.screens.player.PlayerTabs
import com.github.soundpod.ui.screens.player.lyrics.SyncedLyricsList
import com.github.soundpod.ui.styling.Dimensions
import com.github.soundpod.utils.LyricsData
import com.github.soundpod.utils.forceSeekToNext
import com.github.soundpod.utils.forceSeekToPrevious
import com.github.soundpod.utils.queueLoopEnabledKey
import com.github.soundpod.utils.rememberPreference
import com.github.soundpod.utils.shuffleQueue
import com.github.soundpod.utils.toast
import com.github.soundpod.utils.trackLoopEnabledKey
import com.github.soundpod.utils.verticalFadingEdge
import com.github.soundpod.viewmodels.LyricsViewModel
import com.github.soundpod.viewmodels.PlayerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

private val LIKE_DATA_CACHE_TTL_MS = TimeUnit.DAYS.toMillis(3)
@OptIn(UnstableApi::class)
@Composable
fun YoutubeMusicPlayer(
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit,
    onBack: () -> Unit,
    showPlaylist: Boolean,
    onAddToPlaylist: () -> Unit = {},
    onTogglePlaylist: (Boolean) -> Unit,
    onLyricsClick: () -> Unit = {},
    showLyrics: Boolean = false
) {
    val binder = LocalPlayerServiceBinder.current
    val player = binder?.player ?: return
    val context = LocalContext.current
    val menuState = LocalMenuState.current
    val (colorPalette) = LocalAppearance.current

    val playerViewModel = remember(player) { PlayerViewModel(player) }
    val uiState by playerViewModel.uiState.collectAsState()

    val mediaItem = uiState.mediaItem
    val lyricsViewModel: LyricsViewModel = viewModel()
    val lyricsData by lyricsViewModel.lyricsData.collectAsStateWithLifecycle()
    val isLyricsLoading by lyricsViewModel.isLoading.collectAsStateWithLifecycle()

    val knownDurationMs = uiState.durationMs.takeIf { it > 0L }
    val knownDurationSeconds = knownDurationMs?.let { ((it + 500L) / 1000L).toInt() }
    LaunchedEffect(mediaItem?.mediaId, knownDurationSeconds) {
        lyricsViewModel.loadLyrics(
            mediaId = mediaItem?.mediaId,
            mediaMetadata = mediaItem?.mediaMetadata,
            durationMs = knownDurationMs
        )
    }
    val artistId = uiState.artistId
    val isSingleArtist = uiState.isSingleArtist
    val albumId = uiState.albumId
    val shouldBePlaying =
        uiState.playWhenReady && uiState.playbackState != Player.STATE_ENDED
    val currentPositionMs = uiState.currentPositionMs
    val durationMs = uiState.durationMs

    var trackLoopEnabled by rememberPreference(trackLoopEnabledKey, defaultValue = false)
    var queueLoopEnabled by rememberPreference(queueLoopEnabledKey, defaultValue = false)

    val handleGoToAlbum: (String) -> Unit = remember(onGoToAlbum, onBack) {
        { targetId -> onBack(); onGoToAlbum(targetId) }
    }

    val handleGoToArtist: (String) -> Unit = remember(onGoToArtist, onBack) {
        { targetId -> onBack(); onGoToArtist(targetId) }
    }

    BackHandler(enabled = true) {
        if (showPlaylist) onTogglePlaylist(false) else onBack()
    }

    var isDraggingSeekBar by remember { mutableStateOf(false) }

    var isFullyCached by remember { mutableStateOf(false) }
    val activeDownloads by binder.activeDownloads.collectAsState()
    LaunchedEffect(mediaItem?.mediaId, binder) {
        val videoId = mediaItem?.mediaId ?: return@LaunchedEffect

        combine(
            db.isDownloaded(videoId),
            binder.downloadChanges.onStart { emit(Unit) }
        ) { downloaded, _ ->
            downloaded && binder.downloadManager.isDownloaded(videoId)
        }.distinctUntilChanged().collect {
            isFullyCached = it
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .padding(
                bottom = WindowInsets.navigationBars.asPaddingValues()
                    .calculateBottomPadding() + 48.dp
            )
    ) {
        Spacer(modifier = Modifier.height(Dimensions.spacer))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(PlayerMetrics.topControlHeight)
                .padding(horizontal = 15.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    painter = painterResource(id = R.drawable.arrow_down),
                    tint = colorPalette.iconColor,
                    contentDescription = stringResource(id = R.string.minimize),
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            Box(contentAlignment = Alignment.TopEnd) {
                IconButton(
                    onClick = {
                        val currentSong = mediaItem ?: return@IconButton
                        menuState.display {
                            NonQueuedMediaItemMenu(
                                onDismiss = menuState::hide,
                                mediaItem = currentSong,
                                onGoToAlbum = albumId?.let { targetId -> { handleGoToAlbum(targetId) } },
                                onGoToArtist = if (isSingleArtist && artistId != null) {
                                    { handleGoToArtist(artistId) }
                                } else null,
                            )
                        }
                    }
                ){
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(id = R.string.more_settings),
                        tint = colorPalette.text,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }

        Box(Modifier.weight(1f)) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showLyrics && mediaItem != null,
                        enter = fadeIn(animationSpec = tween(durationMillis = 350, delayMillis = 60)) +
                            scaleIn(
                                initialScale = 0.96f,
                                animationSpec = tween(durationMillis = 350, delayMillis = 60)
                            ),
                        exit = fadeOut(animationSpec = tween(durationMillis = 250)) +
                            scaleOut(
                                targetScale = 0.96f,
                                animationSpec = tween(durationMillis = 250)
                            ),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        val lyricsState = when {
                            isLyricsLoading -> null
                            else -> lyricsData
                        }
                        Crossfade(
                            targetState = Pair(mediaItem?.mediaId, lyricsState),
                            animationSpec = tween(durationMillis = 250),
                            label = "YoutubeLyricsCrossfade",
                            modifier = Modifier.fillMaxSize()
                        ) { [_, state] ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(Unit) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                awaitPointerEvent(PointerEventPass.Initial)
                                                    .changes
                                                    .forEach { it.consume() }
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                when (state) {
                                    null -> LoadingAnimation(modifier = Modifier.size(50.dp))
                                    is LyricsData.Synced -> {
                                        SyncedLyricsList(
                                            lines = state.lines,
                                            isWordSynced = state.isWordSynced,
                                            player = player
                                        )
                                    }

                                    is LyricsData.Unsynced -> {
                                        LazyColumn(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .verticalFadingEdge(),
                                            contentPadding = PaddingValues(
                                                horizontal = 24.dp,
                                                vertical = 16.dp
                                            )
                                        ) {
                                            item {
                                                Text(
                                                    text = state.text,
                                                    color = colorPalette.text,
                                                    fontSize = 18.sp,
                                                    lineHeight = 32.sp,
                                                    textAlign = TextAlign.Center,
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                        }
                                    }

                                    LyricsData.None -> {
                                        Text(
                                            text = stringResource(R.string.no_lyrics_found),
                                            color = colorPalette.textDisabled,
                                            fontSize = 16.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                PlayerMediaItem(
                    onGoToArtist = if (isSingleArtist && artistId != null) {
                        { handleGoToArtist(artistId) }
                    } else null,
                    contentAlignment = Alignment.Start
                )

                Spacer(modifier = Modifier.height(Dimensions.spacer))

                val mediaId = mediaItem?.mediaId

                var likedAt by remember(mediaId) { mutableStateOf<Long?>(null) }
                var blacklistedAt by remember(mediaId) { mutableStateOf<Long?>(null) }
                var likeData by remember(mediaId) { mutableStateOf<SongLikeData?>(null) }

                LaunchedEffect(mediaId) {
                    if (mediaId != null) {
                        db.likedAt(mediaId).distinctUntilChanged().collect { likedAt = it }
                    } else {
                        likedAt = null
                    }
                }

                LaunchedEffect(mediaId) {
                    if (mediaId != null) {
                        db.blacklistedAt(mediaId).distinctUntilChanged()
                            .collect { blacklistedAt = it }
                    } else {
                        blacklistedAt = null
                    }
                }

                LaunchedEffect(mediaId) {
                    if (mediaId != null) {
                        db.likeData(mediaId).distinctUntilChanged().collect { likeData = it }
                    } else {
                        likeData = null
                    }
                }

                LaunchedEffect(mediaId) {
                    if (!mediaId.isNullOrBlank() &&
                        !mediaId.startsWith("http") &&
                        !mediaId.startsWith("content://") &&
                        !mediaId.startsWith("file://")
                    ) {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                val cached = db.getLikeData(mediaId)
                                val now = System.currentTimeMillis()
                                val isExpired = cached == null ||
                                        (now - cached.updatedAt) >= LIKE_DATA_CACHE_TTL_MS
                                if (isExpired) {
                                    val result = Innertube.likeData(mediaId)
                                    val fetched = result?.getOrNull()
                                    ensureActive()
                                    if (fetched != null) {
                                        db.upsert(
                                            SongLikeData(
                                                songId = mediaId,
                                                likeCountIfIndifferent = fetched.likeCountIfIndifferent,
                                                likeCountIfLiked = fetched.likeCountIfLiked,
                                                likeCountIfDisliked = fetched.likeCountIfDisliked,
                                                expandedLikeCountIfIndifferent = fetched.expandedLikeCountIfIndifferent,
                                                expandedLikeCountIfLiked = fetched.expandedLikeCountIfLiked,
                                                expandedLikeCountIfDisliked = fetched.expandedLikeCountIfDisliked,
                                                likeCountNumber = fetched.likeCountNumber,
                                                likeCountIfLikedNumber = fetched.likeCountIfLikedNumber,
                                                likeCountIfDislikedNumber = fetched.likeCountIfDislikedNumber,
                                                updatedAt = now
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val isLiked = likedAt != null
                val isDisliked = blacklistedAt != null
                val likeCount = when {
                    isLiked -> likeData?.likeCountIfLiked ?: likeData?.likeCountIfIndifferent
                    isDisliked -> likeData?.likeCountIfDisliked ?: likeData?.likeCountIfIndifferent
                    else -> likeData?.likeCountIfIndifferent
                }


                val downloadingOfflineMessage = stringResource(id = R.string.downloading_offline)
                val currentDownload = mediaItem?.mediaId?.let { activeDownloads[it] }
                val downloadLabel = stringResource(
                    id = if (isFullyCached) R.string.downloaded else R.string.download
                )

                PlayerTabs(
                    isLiked = isLiked,
                    isDisliked = isDisliked,
                    onLikeClick = {
                        val currentItem = player.currentMediaItem ?: return@PlayerTabs
                        val songId = currentItem.mediaId
                        val newLikedAt =
                            if (likedAt == null) System.currentTimeMillis() else null
                        query {
                            if (db.like(songId, newLikedAt) == 0) {
                                db.insert(currentItem) { song ->
                                    song.copy(likedAt = newLikedAt, blacklistedAt = null)
                                }
                            }
                        }
                    },
                    onDislikeClick = {
                        val currentItem = player.currentMediaItem ?: return@PlayerTabs
                        val songId = currentItem.mediaId
                        val isCurrentlyBlacklisted = blacklistedAt != null
                        query {
                            val newBlacklistedAt =
                                if (isCurrentlyBlacklisted) null else System.currentTimeMillis()
                            if (db.blacklist(songId, newBlacklistedAt) == 0) {
                                db.insert(currentItem) { song ->
                                    song.copy(blacklistedAt = newBlacklistedAt, likedAt = null)
                                }
                            }
                        }
                        if (!isCurrentlyBlacklisted) {
                            val currentIndex = player.currentMediaItemIndex
                            if (currentIndex in 0 until player.mediaItemCount) {
                                player.removeMediaItem(currentIndex)
                            }
                        }
                    },
                    likeIcon = R.drawable.like,
                    likeFilledIcon = R.drawable.like_filled,
                    likeCount = likeCount,
                    dislikeIcon = R.drawable.dislike,
                    dislikeFilledIcon = R.drawable.dislike_filled,
                    pillBackgroundColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                    contentColor = colorPalette.text,
                    extraActions = listOf(
                        ActionChipItem(
                            id = stringResource(id = R.string.save),
                            icon = R.drawable.save_playlist,
                            label = stringResource(id = R.string.save),
                            onClick = { onAddToPlaylist() }
                        ),
                        ActionChipItem(
                            id = stringResource(id = R.string.share),
                            icon = R.drawable.share,
                            label = stringResource(id = R.string.share),
                            onClick = {
                                val sendIntent = Intent().apply {
                                    action = Intent.ACTION_SEND
                                    type = "text/plain"
                                    putExtra(
                                        Intent.EXTRA_TEXT,
                                        "https://music.youtube.com/watch?v=${mediaItem?.mediaId}"
                                    )
                                }
                                context.startActivity(Intent.createChooser(sendIntent, null))
                            }
                        ),
                        ActionChipItem(
                            id = "download",
                            icon = if (isFullyCached) R.drawable.circle_check_filled else R.drawable.download,
                            label = downloadLabel,
                            isSelected = isFullyCached,
                            onClick = {
                                mediaItem?.let { item ->
                                    if (!isFullyCached) {
                                        if (currentDownload == null) {
                                            binder.downloadManager.download(item)
                                        }
                                        context.toast(downloadingOfflineMessage)
                                    }
                                }
                            },
                            customContent = if (!isFullyCached && currentDownload != null) {
                                {
                                    DownloadProgressBar(
                                        progress = currentDownload.progress,
                                        height = 38.dp,
                                        width = 120.dp,
                                        onClick = {
                                            context.toast(downloadingOfflineMessage)
                                        }
                                    )
                                }
                            } else null
                        ),

                        ActionChipItem(
                            id = stringResource(id = R.string.lyrics),
                            icon = R.drawable.quote,
                            label = stringResource(id = R.string.lyrics),
                            isSelected = showLyrics,
                            onClick = { onLyricsClick() }
                        )
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(Dimensions.spacer))

        PlayerSeekBarDefault(
            mediaId = mediaItem?.mediaId ?: "",
            position = currentPositionMs,
            duration = durationMs,
            onDraggingStateChange = { isDraggingSeekBar = it }
        )

        Spacer(modifier = Modifier.height(Dimensions.spacer))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
        ) {
            IconButton(
                onClick = {
                    player.shuffleModeEnabled = !player.shuffleModeEnabled
                    player.shuffleQueue()
                },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.shuffle),
                    contentDescription = stringResource(id = R.string.shuffle),
                    tint = colorPalette.iconColor,
                    modifier = Modifier.size(34.dp)
                )
            }

            IconButton(
                onClick = { player.forceSeekToPrevious() },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.play_skip_back),
                    contentDescription = stringResource(id = R.string.play_back),
                    tint = colorPalette.iconColor,
                    modifier = Modifier.size(44.dp)
                )
            }

            IconButton(
                onClick = { playerViewModel.togglePlayPause() },
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(colorPalette.iconColor)
            ) {
                Icon(
                    painter = painterResource(id = if (shouldBePlaying) R.drawable.pause else R.drawable.play),
                    contentDescription = null,
                    tint = colorPalette.background4.copy(alpha = 1f),
                    modifier = Modifier.size(44.dp)
                )
            }

            IconButton(
                onClick = { player.forceSeekToNext() },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.play_skip_forward),
                    contentDescription = stringResource(id = R.string.play_next),
                    tint = colorPalette.iconColor,
                    modifier = Modifier.size(44.dp)
                )
            }

            IconButton(
                onClick = {
                    if (trackLoopEnabled) {
                        trackLoopEnabled = false
                    } else if (queueLoopEnabled) {
                        queueLoopEnabled = false
                        trackLoopEnabled = true
                    } else {
                        queueLoopEnabled = true
                    }
                },
                modifier = Modifier.size(48.dp)
            ) {
                val repeatMode = when {
                    trackLoopEnabled -> Player.REPEAT_MODE_ONE
                    queueLoopEnabled -> Player.REPEAT_MODE_ALL
                    else -> Player.REPEAT_MODE_OFF
                }
                val icon = when (repeatMode) {
                    Player.REPEAT_MODE_ONE -> painterResource(R.drawable.repeat_one)
                    Player.REPEAT_MODE_ALL -> painterResource(R.drawable.repeat)
                    else -> painterResource(R.drawable.repeat_off)
                }
                Icon(
                    painter = icon,
                    tint = colorPalette.iconColor,
                    contentDescription = null,
                    modifier = Modifier.size(34.dp)
                )
            }
        }
    }
}