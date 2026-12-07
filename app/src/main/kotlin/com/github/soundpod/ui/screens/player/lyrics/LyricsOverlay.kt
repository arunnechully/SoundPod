package com.github.soundpod.ui.screens.player.lyrics

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.ui.animations.LoadingAnimation
import com.github.soundpod.ui.components.Overlay
import com.github.soundpod.utils.LyricsData
import com.github.soundpod.viewmodels.LyricsViewModel

@Composable
fun LyricsOverlay(
    modifier: Modifier = Modifier,
    mediaId: String?,
    mediaMetadata: MediaMetadata?,
    viewModel: LyricsViewModel = viewModel()
) {
    val lazyListState = rememberLazyListState()
    val binder = LocalPlayerServiceBinder.current
    val player = binder?.player

    val (colorPalette) = LocalAppearance.current
    val lyricsData by viewModel.lyricsData.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()

    var knownDurationMs by remember(mediaId, player) {
        mutableStateOf(player?.duration?.takeIf { it > 0L })
    }

    DisposableEffect(mediaId, player) {
        if (player == null) return@DisposableEffect onDispose {}
        val current = player.duration.takeIf { it > 0L }
        if (current != null) knownDurationMs = current
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                val updated = player.duration.takeIf { it > 0L }
                if (updated != null && updated != knownDurationMs) {
                    knownDurationMs = updated
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    val knownDurationSeconds = knownDurationMs?.let { ((it + 500L) / 1000L).toInt() }
    LaunchedEffect(mediaId, knownDurationSeconds) {
        viewModel.loadLyrics(
            mediaId = mediaId,
            mediaMetadata = mediaMetadata,
            durationMs = knownDurationMs
        )
    }

    Overlay(
        modifier = modifier,
        lazyListState = lazyListState,
        enableScrollbar = false,
        headerContent = {
            Text(
                text = mediaMetadata?.title?.toString() ?: stringResource(R.string.lyrics),
                style = MaterialTheme.typography.titleMedium,
                color = colorPalette.text,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 20.dp, bottom = 12.dp),
                maxLines = 1
            )
        }
    ) {
        if (isLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingAnimation(modifier = Modifier.size(50.dp))
            }
        } else {
            when (val currentLyrics = lyricsData) {
                is LyricsData.Synced -> {
                    SyncedLyricsList(
                        lines = currentLyrics.lines,
                        isWordSynced = currentLyrics.isWordSynced,
                        player = player,
                        onLineClick = { startMs -> player?.seekTo(startMs) }
                    )
                }

                is LyricsData.Unsynced -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(24.dp)
                    ) {
                        item {
                            Text(
                                text = currentLyrics.text,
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
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
