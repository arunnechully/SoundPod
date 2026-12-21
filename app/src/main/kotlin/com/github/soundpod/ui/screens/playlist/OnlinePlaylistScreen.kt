package com.github.soundpod.ui.screens.playlist

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.github.core.ui.LocalAppearance
import com.github.innertube.Innertube
import com.github.innertube.requests.playlistPage
import com.github.innertube.requests.playlistPageContinuation
import com.github.innertube.utils.plus
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.models.Playlist
import com.github.soundpod.models.SongPlaylistMap
import com.github.soundpod.query
import com.github.soundpod.ui.components.TextFieldDialog
import com.github.soundpod.ui.components.common.ParallaxScreenLayout
import com.github.soundpod.utils.ScreenCache
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.completeSongsPages
import com.github.soundpod.utils.completed
import com.github.soundpod.utils.isMixBrowseId
import com.github.soundpod.utils.isNetworkError
import com.github.soundpod.utils.isScreenCacheEnabledKey
import com.github.soundpod.utils.preferences
import com.github.soundpod.utils.toast
import com.github.soundpod.withDbTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

@UnstableApi
@OptIn(ExperimentalFoundationApi::class, ExperimentalAnimationApi::class)
@Composable
fun OnlinePlaylistScreen(
    browseId: String,
    onBack: () -> Unit,
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit,
) {
    val context = LocalContext.current
    val (colorPalette) = LocalAppearance.current
    val networkErrorText = stringResource(R.string.network_error)
    val genericErrorText = stringResource(R.string.home_error)
    val isMix = remember(browseId) { browseId.isMixBrowseId() }
    var playlistPage: Innertube.PlaylistOrAlbumPage? by remember(browseId) { mutableStateOf(null) }
    var isLoading by remember(browseId) { mutableStateOf(true) }
    var loadError: Throwable? by remember(browseId) { mutableStateOf(null) }
    var retryKey by remember(browseId) { mutableIntStateOf(0) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var localPlaylist: Playlist? by remember { mutableStateOf(null) }
    var isImportingPlaylist by rememberSaveable { mutableStateOf(false) }
    val cachedThumbnailUrl = remember(browseId) { ScreenCache.loadPlaylistThumbnail(browseId) }

    val scope = rememberCoroutineScope()

    LaunchedEffect(browseId) {
        db.playlistMatchingBrowseId(browseId).collect { localPlaylist = it }
    }

    LaunchedEffect(browseId, retryKey) {
        val isScreenCacheEnabled = context.preferences.getBoolean(isScreenCacheEnabledKey, true)
        val cacheKey = "playlist_$browseId"

        loadError = null
        // Dynamic mixes stay strictly online so offline opens fail explicitly instead of showing stale tracks.
        if (!isMix && playlistPage == null && isScreenCacheEnabled) {
            playlistPage = ScreenCache.load(cacheKey)
        }
        isLoading = playlistPage == null

        withContext(Dispatchers.IO) {
            val result = Innertube.playlistPage(browseId = browseId)
            if (result == null) {
                withContext(Dispatchers.Main) {
                    if (playlistPage == null) {
                        loadError = IOException("Request cancelled")
                    }
                    isLoading = false
                }
                return@withContext
            }

            result.onSuccess { fetchedPage ->
                ScreenCache.savePlaylistThumbnail(browseId, fetchedPage.thumbnail?.url)
                withContext(Dispatchers.Main) {
                    playlistPage = fetchedPage
                    loadError = null
                    isLoading = false
                }

                if (!isMix) {
                    val finalPage = if (fetchedPage.songsPage?.continuation != null) {
                        withContext(Dispatchers.Main) {
                            isLoadingMore = true
                        }
                        fetchedPage.completeSongsPages(
                            maxPages = 20,
                            onPageUpdated = { updatedPage ->
                                withContext(Dispatchers.Main) {
                                    playlistPage = updatedPage
                                }
                            }
                        )
                    } else {
                        fetchedPage
                    }

                    withContext(Dispatchers.Main) {
                        isLoadingMore = false
                    }
                    if (isScreenCacheEnabled) {
                        ScreenCache.save(cacheKey, finalPage)
                    }
                }
            }.onFailure { throwable ->
                withContext(Dispatchers.Main) {
                    if (playlistPage == null) {
                        loadError = throwable
                    }
                    isLoading = false
                    isLoadingMore = false
                }
            }
        }
    }

    val loadMore: () -> Unit = {
        val continuation = playlistPage?.songsPage?.continuation
        if (continuation != null && !isLoadingMore) {
            isLoadingMore = true
            scope.launch(Dispatchers.IO) {
                val result = Innertube.playlistPageContinuation(continuation)
                withContext(Dispatchers.Main) {
                    result?.onSuccess { continuationResult ->
                        if (continuationResult != null) {
                            val currentSongsPage = playlistPage?.songsPage
                            val updatedSongsPage = currentSongsPage + continuationResult
                            val updatedPage = playlistPage?.copy(songsPage = updatedSongsPage)
                            playlistPage = updatedPage
                            if (!isMix &&
                                context.preferences.getBoolean(isScreenCacheEnabledKey, true) &&
                                updatedPage != null
                            ) {
                                ScreenCache.save("playlist_$browseId", updatedPage)
                            }
                        }
                    }?.onFailure { throwable ->
                        context.toast(
                            if (throwable.isNetworkError()) networkErrorText else genericErrorText
                        )
                    }
                    isLoadingMore = false
                }
            }
        }
    }

    BackHandler(onBack = onBack)

    val resolvedTitle = playlistPage?.title ?: localPlaylist?.name.orEmpty()

    ParallaxScreenLayout(
        title = {
            Text(
                text = resolvedTitle,
                color = colorPalette.text,
                style = typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        actions = {
            if (playlistPage != null || localPlaylist != null) {
                val isBookmarked = localPlaylist != null
                IconButton(
                    onClick = {
                        if (isBookmarked) {
                            query { localPlaylist?.let { db.delete(it) } }
                        } else {
                            isImportingPlaylist = true
                        }
                    }
                ) {
                    Icon(
                        painter = painterResource(
                            id = if (isBookmarked) R.drawable.heart else R.drawable.heart_outline
                        ),
                        contentDescription = stringResource(
                            if (isBookmarked) R.string.remove_from_favorites else R.string.add_to_playlist
                        ),
                        tint = if (isBookmarked) colorPalette.accent else colorPalette.text,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        },
        dropDownMenuContent = { dismissMenu ->
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(id = R.string.share),
                        color = colorPalette.text,
                        style = typography.bodyLarge
                    )
                },
                onClick = {
                    val url = playlistPage?.url
                        ?: "https://music.youtube.com/playlist?list=${browseId.removePrefix("VL")}"
                    val sendIntent = Intent().apply {
                        action = Intent.ACTION_SEND
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, url)
                    }
                    context.startActivity(Intent.createChooser(sendIntent, null))
                    dismissMenu()
                }
            )
        },
        isLoading = isLoading && playlistPage == null,
        thumbnailUrl = playlistPage?.thumbnail?.url ?: cachedThumbnailUrl,
        thumbnailCacheKey = ThumbnailCache.playlistKey(browseId),
        headerTitle = resolvedTitle,
        content = {
            if (loadError != null && playlistPage == null) {
                OnlinePlaylistErrorContent(
                    isMix = isMix,
                    isNetworkError = loadError.isNetworkError(),
                    onRetry = { retryKey++ }
                )
            } else {
                OnlinePlaylistSongs(
                    playlistPage = playlistPage,
                    isLoadingMore = isLoadingMore,
                    onLoadMore = loadMore,
                    onGoToAlbum = onGoToAlbum,
                    onGoToArtist = onGoToArtist
                )
            }
        },
        onBackClick = onBack,
    )

    if (isImportingPlaylist) {
        TextFieldDialog(
            title = stringResource(id = R.string.import_playlist),
            hintText = stringResource(id = R.string.playlist_name_hint),
            initialTextInput = playlistPage?.title ?: localPlaylist?.name ?: "",
            onDismiss = { isImportingPlaylist = false },
            onDone = { text ->
                scope.launch(Dispatchers.IO) {
                    if (isMix) {
                        ScreenCache.savePlaylistThumbnail(browseId, playlistPage?.thumbnail?.url)
                        withDbTransaction {
                            val existing = db.playlistMatchingBrowseId(browseId).first()
                            if (existing != null) {
                                db.clearPlaylist(existing.id)
                                db.update(existing.copy(name = text, browseId = browseId))
                            } else {
                                db.insert(
                                    Playlist(
                                        name = text,
                                        browseId = browseId
                                    )
                                )
                            }
                        }
                    } else {
                        val fullPage = playlistPage?.let { page ->
                            Result.success(page).completed()?.getOrNull() ?: page
                        } ?: playlistPage
                        withDbTransaction {
                            val playlistId = db.insert(
                                Playlist(
                                    name = text,
                                    browseId = browseId
                                )
                            )

                            fullPage?.songsPage?.items
                                ?.map(Innertube.SongItem::asMediaItem)
                                ?.onEach { db.insert(it) }
                                ?.mapIndexed { index, mediaItem ->
                                    SongPlaylistMap(
                                        songId = mediaItem.mediaId,
                                        playlistId = playlistId,
                                        position = index
                                    )
                                }?.let { db.insertSongPlaylistMaps(it) }
                        }
                    }
                    withContext(Dispatchers.Main) {
                        isImportingPlaylist = false
                    }
                }
            }
        )
    }
}

@Composable
private fun OnlinePlaylistErrorContent(
    isMix: Boolean,
    isNetworkError: Boolean,
    onRetry: () -> Unit,
) {
    val (colorPalette) = LocalAppearance.current
    val playerPadding = LocalPlayerPadding.current
    val messageRes = when {
        isNetworkError && isMix -> R.string.online_mix_no_internet
        isNetworkError -> R.string.online_playlist_no_internet
        isMix -> R.string.online_mix_load_error
        else -> R.string.online_playlist_load_error
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, top = 32.dp, bottom = 32.dp + playerPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = if (isNetworkError) Icons.Outlined.WifiOff else Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = colorPalette.accent,
            modifier = Modifier.size(48.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(id = messageRes),
            color = colorPalette.text,
            style = typography.titleMedium,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(onClick = onRetry) {
            Icon(
                imageVector = Icons.Outlined.Refresh,
                contentDescription = null
            )
            Spacer(modifier = Modifier.size(ButtonDefaults.IconSpacing))
            Text(text = stringResource(id = R.string.retry))
        }
    }
}
