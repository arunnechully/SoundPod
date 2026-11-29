package com.github.soundpod.ui.screens.player

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.utils.DisposableListener
import com.github.soundpod.viewmodels.SongDetailViewModel

@Composable
fun PlayerMediaItem(
    onGoToArtist: (() -> Unit)?,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment.Horizontal = Alignment.CenterHorizontally,
    horizontalPadding: Dp = 18.dp,
) {
    val binder = LocalPlayerServiceBinder.current
    val player = binder?.player

    var currentItem by remember(player) {
        mutableStateOf(player?.currentMediaItem, neverEqualPolicy())
    }
    player?.DisposableListener {
        object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                currentItem = mediaItem
            }
        }
    }

    val songDetailViewModel = remember(player) { SongDetailViewModel() }
    DisposableEffect(player) {
        songDetailViewModel.attachPlayer(player)
        onDispose { songDetailViewModel.detachPlayer() }
    }
    val songDetail by songDetailViewModel.detail.collectAsState()

    val displayedArtist: String = remember(songDetail, currentItem) {
        val matchingDetail = songDetail?.takeIf { it.songId == currentItem?.mediaId }
        matchingDetail?.bestCreditLine
            ?: run {
                val rawArtist = currentItem?.mediaMetadata?.artist?.toString().orEmpty()
                rawArtist
                    .split(Regex("\\s*(?:,|&|/|;|•|·|∙|feat\\.?|ft\\.?)\\s*", RegexOption.IGNORE_CASE))
                    .firstOrNull()
                    ?.trim()
                    ?.trimEnd { (it == '.') || (it == ',') || (it == '•') || (it == '·') || (it == '∙') }
                    ?.trim()
                    .orEmpty()
            }
    }

    Column(
        horizontalAlignment = contentAlignment,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding),
    ) {
        Text(
            text = currentItem?.mediaMetadata?.title?.toString()
                ?: stringResource(R.string.no_song_playing),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.basicMarquee(),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.ExtraBold,
            ),
            maxLines = 1,
        )

        Spacer(modifier = Modifier.height(4.dp))

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(
                    enabled = onGoToArtist != null && currentItem != null,
                    onClick = onGoToArtist ?: {},
                ),
        ) {
            Text(
                text = displayedArtist,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
