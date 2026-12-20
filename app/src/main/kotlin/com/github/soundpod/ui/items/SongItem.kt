package com.github.soundpod.ui.items

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import coil3.compose.AsyncImage
import com.github.innertube.Innertube
import com.github.soundpod.R
import com.github.soundpod.models.Song
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.formatAuthors
import com.github.soundpod.utils.rememberThumbnailRequest

@Composable
fun SongItem(
    modifier: Modifier = Modifier,
    song: Innertube.SongItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    showThumbnail: Boolean = true,
    thumbnailContent: @Composable (() -> Unit)? = null,
    onThumbnailContent: @Composable (BoxScope.() -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null
) {
    val resolvedSubtitle = song.authors.formatAuthors()

    ListItemContainer(
        modifier = modifier,
        title = song.info?.name ?: "",
        subtitle = resolvedSubtitle,
        onClick = onClick,
        onLongClick = onLongClick,
        thumbnail = if (showThumbnail) {
            { size ->
                val density = LocalDensity.current
                val thumbnailSizePx = remember(density, size) { with(density) { size.roundToPx() } }
                Box(contentAlignment = Alignment.Center) {
                    if (thumbnailContent == null) {
                        Icon(
                            painter = painterResource(R.drawable.app_icon),
                            contentDescription = null,
                            modifier = Modifier.size(size / 2),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                        AsyncImage(
                            model = rememberThumbnailRequest(
                                url = song.thumbnail?.url,
                                cacheKey = song.key.takeIf { it.isNotBlank() }
                                    ?.let(ThumbnailCache::songKey),
                                sizePx = thumbnailSizePx,
                            ),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(MaterialTheme.shapes.medium)
                        )
                        onThumbnailContent?.invoke(this)
                    } else {
                        thumbnailContent()
                    }
                }
            }
        } else null,
        trailingContent = trailingContent
    )
}

@Composable
fun LocalSongItem(
    modifier: Modifier = Modifier,
    song: Song,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    showThumbnail: Boolean = true,
    showMoreVert: Boolean = true,
    thumbnailContent: @Composable (() -> Unit)? = null,
    onThumbnailContent: @Composable (BoxScope.() -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null
) {
    ListItemContainer(
        modifier = modifier,
        title = song.title,
        subtitle = listOfNotNull(song.artistsText, song.durationText).joinToString(" • "),
        onClick = onClick,
        onLongClick = onLongClick,
        thumbnail = if (showThumbnail) {
            { size ->
                val density = LocalDensity.current
                val thumbnailSizePx = remember(density, size) { with(density) { size.roundToPx() } }
                Box(contentAlignment = Alignment.Center) {
                    if (thumbnailContent == null) {
                        Icon(
                            painter = painterResource(R.drawable.app_icon),
                            contentDescription = null,
                            modifier = Modifier.size(size / 2),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                        AsyncImage(
                            model = rememberThumbnailRequest(
                                url = song.thumbnailUrl,
                                cacheKey = song.id.takeIf { it.isNotBlank() }
                                    ?.let(ThumbnailCache::songKey),
                                sizePx = thumbnailSizePx,
                            ),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(MaterialTheme.shapes.medium)
                        )
                        onThumbnailContent?.invoke(this)
                    } else {
                        thumbnailContent()
                    }
                }
            }
        } else null,
        showMoreVert = showMoreVert,
        trailingContent = trailingContent
    )
}
