package com.github.soundpod.ui.screens.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.github.core.ui.LocalAppearance
import com.github.core.visuals.CoreBlurBackdrop
import com.github.core.visuals.CoreBlurDefaults
import com.github.soundpod.R
import com.github.soundpod.ui.components.common.SongListItemRow
import com.github.soundpod.ui.components.common.rememberDownloadedSongIds
import com.github.soundpod.viewmodels.PlaylistViewModel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val QueueSheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

@Composable
fun QueueBlurSheet(
    visible: Boolean,
    viewModel: PlaylistViewModel,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (colorPalette) = LocalAppearance.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsState()
    val listState = rememberLazyListState()
    var revealedItemKey by remember { mutableStateOf<Long?>(null) }

    val darkGlassFraction = if (colorPalette.isDark) 1f else 0f
    val sheetGlassStyle = remember(
        colorPalette.mainBackground,
        colorPalette.isDark,
        darkGlassFraction,
    ) {
        CoreBlurDefaults.menuGlass(
            colorPalette = colorPalette,
            shadowElevation = 12.dp,
            darkGlassFraction = darkGlassFraction,
        )
    }
    val fallbackBackground = remember(
        colorPalette.mainBackground,
        colorPalette.isDark,
        darkGlassFraction,
    ) {
        CoreBlurDefaults.menuFallbackColor(
            colorPalette = colorPalette,
            darkGlassFraction = darkGlassFraction,
        )
    }
    val dividerColor = remember(colorPalette.text) {
        colorPalette.text.copy(alpha = 0.22f)
    }
    val thumbSizePx = remember(density) {
        with(density) { 56.dp.toPx() }.roundToInt().coerceAtLeast(1)
    }
    val dismissThresholdPx = remember(density) { with(density) { 96.dp.toPx() } }
    val dragOffsetY = remember { Animatable(0f) }

    LaunchedEffect(visible) {
        if (visible) {
            revealedItemKey = null
            dragOffsetY.snapTo(0f)
            val targetIndex = uiState.currentIndex
            if (targetIndex in uiState.items.indices) {
                listState.scrollToItem(targetIndex)
            }
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = 220)),
        exit = fadeOut(animationSpec = tween(durationMillis = 180)),
        modifier = modifier.fillMaxSize(),
    ) {
        val downloadedSongIds = rememberDownloadedSongIds()

        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(0.75f)
                    .offset { IntOffset(x = 0, y = dragOffsetY.value.roundToInt()) }
                    .animateEnterExit(
                        enter = slideInVertically(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            initialOffsetY = { it },
                        ),
                        exit = slideOutVertically(
                            animationSpec = tween(durationMillis = 200),
                            targetOffsetY = { it },
                        ),
                    ),
            ) {
                CoreBlurBackdrop(
                    shape = QueueSheetShape,
                    style = sheetGlassStyle,
                    fallbackBackground = fallbackBackground,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    val navBarBottom =
                        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    val queueItems = uiState.items

                    Column(modifier = Modifier.fillMaxSize()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .pointerInput(dismissThresholdPx) {
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            scope.launch { dragOffsetY.stop() }
                                        },
                                        onDragCancel = {
                                            scope.launch {
                                                dragOffsetY.animateTo(
                                                    targetValue = 0f,
                                                    animationSpec = spring(
                                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                                        stiffness = Spring.StiffnessMediumLow,
                                                    ),
                                                )
                                            }
                                        },
                                        onDragEnd = {
                                            if (dragOffsetY.value >= dismissThresholdPx) {
                                                onDismiss()
                                            } else {
                                                scope.launch {
                                                    dragOffsetY.animateTo(
                                                        targetValue = 0f,
                                                        animationSpec = spring(
                                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                                            stiffness = Spring.StiffnessMediumLow,
                                                        ),
                                                    )
                                                }
                                            }
                                        },
                                        onVerticalDrag = { change, dragAmount ->
                                            change.consume()
                                            val updated =
                                                (dragOffsetY.value + dragAmount).coerceAtLeast(0f)
                                            scope.launch { dragOffsetY.snapTo(updated) }
                                        },
                                    )
                                },
                        ) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Box(
                                modifier = Modifier
                                    .width(38.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(colorPalette.text.copy(alpha = 0.28f)),
                            )

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
                            ) {
                                Column {
                                    Text(
                                        text = stringResource(id = R.string.playlist),
                                        style = typography.titleMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = colorPalette.text,
                                    )
                                    Text(
                                        text = pluralStringResource(
                                            id = R.plurals.number_of_songs,
                                            count = queueItems.size,
                                            queueItems.size,
                                        ),
                                        style = typography.bodySmall,
                                        color = colorPalette.text.copy(alpha = 0.70f),
                                    )
                                }

                                if (queueItems.isNotEmpty()) {
                                    TextButton(
                                        onClick = {
                                            viewModel.clearQueue()
                                            onDismiss()
                                        },
                                    ) {
                                        Text(
                                            text = stringResource(id = R.string.clear_queue),
                                            color = colorPalette.text,
                                            style = typography.labelLarge,
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            thickness = 0.8.dp,
                            color = dividerColor,
                        )

                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(
                                top = 6.dp,
                                bottom = navBarBottom + 24.dp,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        ) {
                            itemsIndexed(
                                items = queueItems,
                                key = { _, item -> item.key },
                                contentType = { _, _ -> "song" },
                            ) { index, item ->
                                val itemKey = item.key
                                val isCurrentPlaying =
                                    uiState.isPlaying && (index == uiState.currentIndex)

                                Column(modifier = Modifier.animateItem()) {
                                    SongListItemRow(
                                        songId = item.songId,
                                        rowKey = itemKey,
                                        title = item.title,
                                        subtitle = item.subtitle,
                                        thumbnailUrl = item.artworkUrl,
                                        thumbSizePx = thumbSizePx,
                                        isDownloaded = item.songId in downloadedSongIds,
                                        isRevealed = revealedItemKey == itemKey,
                                        isPlaying = isCurrentPlaying,
                                        containerColor = Color.Transparent,
                                        onRevealChange = { revealed ->
                                            revealedItemKey = when {
                                                revealed -> itemKey
                                                revealedItemKey == itemKey -> null
                                                else -> revealedItemKey
                                            }
                                        },
                                        onClick = {
                                            revealedItemKey = null
                                            viewModel.handleItemClickByKey(itemKey)
                                        },
                                        onRemove = {
                                            if (revealedItemKey == itemKey) {
                                                revealedItemKey = null
                                            }
                                            if (viewModel.removeItemByKey(itemKey)) {
                                                onDismiss()
                                            }
                                        },
                                    )
                                    if (index < queueItems.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(start = 76.dp, end = 16.dp),
                                            thickness = 0.8.dp,
                                            color = dividerColor,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
