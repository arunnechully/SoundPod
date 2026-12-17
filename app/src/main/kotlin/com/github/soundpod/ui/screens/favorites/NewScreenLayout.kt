package com.github.soundpod.ui.screens.favorites

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.R
import com.github.soundpod.ui.components.CustomDropdownMenu
import com.github.soundpod.ui.components.CustomDropdownMenuScope
import com.github.soundpod.ui.navigation.LocalDeferHeavyContent
import com.github.soundpod.utils.isLandscape
import com.github.soundpod.utils.thumbnail
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Suppress("UNUSED_PARAMETER")
@Composable
fun NewScreenLayout(
    title: @Composable (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    dropDownMenuContent: @Composable (CustomDropdownMenuScope.(dismissMenu: () -> Unit) -> Unit)? = null,
    isLoading: Boolean = false,
    thumbnailUrl: String? = null,
    footerHeaderContent: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
    onBackClick: (() -> Unit)? = null,
    backIcon: Int = R.drawable.arrow_back,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    headerTitle: String? = null,
) {
    val (colorPalette) = LocalAppearance.current
    val density = LocalDensity.current
    val view = LocalView.current
    val landscape = isLandscape
    val scope = rememberCoroutineScope()

    val statusBarHeight = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val topBarHeight = remember(statusBarHeight) { 64.dp + statusBarHeight }
    val topBarHeightPx = with(density) { remember(topBarHeight) { topBarHeight.toPx() } }

    Scaffold(
        containerColor = colorPalette.mainBackground,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { innerPadding ->
        val playerPadding = LocalPlayerPadding.current

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding() + playerPadding),
        ) {
            val fullHeightPx = constraints.maxHeight.toFloat()
            val viewportHeightDp = maxHeight
            val peekHeightPx = remember(fullHeightPx, landscape) {
                if (landscape) {
                    (fullHeightPx * 0.50f).coerceIn(
                        with(density) { 200.dp.toPx() },
                        with(density) { 280.dp.toPx() }
                    )
                } else {
                    (fullHeightPx * 0.50f).coerceIn(
                        with(density) { 380.dp.toPx() },
                        with(density) { 500.dp.toPx() }
                    )
                }
            }
            val maxOverscrollPx = with(density) { 140.dp.toPx() }

            var sheetOffset by remember(peekHeightPx) { mutableFloatStateOf(peekHeightPx) }
            var overscrollOffset by remember { mutableFloatStateOf(0f) }
            val overscrollAnimatable = remember { Animatable(0f) }

            val springBack: (Float) -> Unit = remember(scope) {
                { initialVelocity ->
                    scope.launch {
                        overscrollAnimatable.snapTo(overscrollOffset)
                        overscrollAnimatable.animateTo(
                            targetValue = 0f,
                            initialVelocity = initialVelocity,
                            animationSpec = spring(
                                dampingRatio = 0.78f,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        ) {
                            overscrollOffset = value
                        }
                    }
                }
            }

            val isAtTop by remember {
                derivedStateOf { (sheetOffset + overscrollOffset) <= (topBarHeightPx + 2f) }
            }

            val topBarScrimAlpha by remember(topBarHeightPx) {
                derivedStateOf {
                    if (topBarHeightPx <= 0f) {
                        0f
                    } else {
                        ((topBarHeightPx - (sheetOffset + overscrollOffset)) / topBarHeightPx)
                            .coerceIn(0f, 1f)
                    }
                }
            }

            val useLightStatusBars by remember(thumbnailUrl) {
                derivedStateOf {
                    val overThumbnail = (!thumbnailUrl.isNullOrBlank()) &&
                        ((sheetOffset + overscrollOffset) > (topBarHeightPx * 0.5f))
                    !overThumbnail && !colorPalette.isDark
                }
            }

            val deferParent = LocalDeferHeavyContent.current
            var enablePostSettleEffects by remember { mutableStateOf(!deferParent) }
            LaunchedEffect(deferParent) {
                if (deferParent) {
                    enablePostSettleEffects = false
                } else {
                    withFrameNanos { }
                    enablePostSettleEffects = true
                }
            }

            if (!view.isInEditMode && enablePostSettleEffects) {
                DisposableEffect(view, useLightStatusBars, colorPalette.isDark) {
                    val window = view.context.findActivity()?.window
                    val controller = window?.let { WindowCompat.getInsetsController(it, view) }
                    controller?.isAppearanceLightStatusBars = useLightStatusBars
                    onDispose {
                        controller?.isAppearanceLightStatusBars = !colorPalette.isDark
                    }
                }
            }

            val nestedScrollConnection = remember(peekHeightPx, maxOverscrollPx) {
                object : NestedScrollConnection {
                    override fun onPreScroll(
                        available: Offset,
                        source: NestedScrollSource
                    ): Offset {
                        if (source == NestedScrollSource.UserInput) {
                            scope.launch { overscrollAnimatable.stop() }
                        }

                        val delta = available.y
                        var consumed = 0f

                        if (overscrollOffset > 0f && delta < 0f) {
                            val newOverscroll = (overscrollOffset + delta).coerceAtLeast(0f)
                            consumed += newOverscroll - overscrollOffset
                            overscrollOffset = newOverscroll
                        } else if (overscrollOffset < 0f && delta > 0f) {
                            val newOverscroll = (overscrollOffset + delta).coerceAtMost(0f)
                            consumed += newOverscroll - overscrollOffset
                            overscrollOffset = newOverscroll
                        }

                        val remaining = delta - consumed
                        if (remaining < 0f && sheetOffset > 0f) {
                            val newOffset = (sheetOffset + remaining).coerceAtLeast(0f)
                            consumed += newOffset - sheetOffset
                            sheetOffset = newOffset
                        }

                        return Offset(0f, consumed)
                    }

                    override fun onPostScroll(
                        consumed: Offset,
                        available: Offset,
                        source: NestedScrollSource
                    ): Offset {
                        val delta = available.y
                        if (delta == 0f) return Offset.Zero

                        var totalConsumed = 0f
                        var remaining = delta

                        if (remaining > 0f && sheetOffset < peekHeightPx) {
                            val newOffset = (sheetOffset + remaining).coerceAtMost(peekHeightPx)
                            val sheetConsumed = newOffset - sheetOffset
                            sheetOffset = newOffset
                            totalConsumed += sheetConsumed
                            remaining -= sheetConsumed
                        }

                        if ((source == NestedScrollSource.UserInput) && (remaining != 0f)) {
                            val canOverscrollDown =
                                remaining > 0f && sheetOffset >= peekHeightPx - 0.5f
                            val canOverscrollUp = remaining < 0f && sheetOffset <= 0.5f
                            if (canOverscrollDown || canOverscrollUp) {
                                val resistance =
                                    (1f - (abs(overscrollOffset) / maxOverscrollPx))
                                        .coerceIn(0.12f, 0.55f)
                                overscrollOffset = (overscrollOffset + (remaining * resistance))
                                    .coerceIn(-maxOverscrollPx, maxOverscrollPx)
                                totalConsumed += remaining
                            }
                        }

                        return Offset(0f, totalConsumed)
                    }

                    override suspend fun onPostFling(
                        consumed: Velocity,
                        available: Velocity
                    ): Velocity {
                        val velocityY = available.y
                        val hitTopEdge = velocityY > 200f && sheetOffset >= peekHeightPx - 1f
                        val hitBottomEdge = velocityY < -200f && sheetOffset <= 1f

                        if (overscrollOffset != 0f || hitTopEdge || hitBottomEdge) {
                            val flingVelocity = (velocityY * 0.35f).coerceIn(-2500f, 2500f)
                            springBack(flingVelocity)
                            return available
                        }
                        return Velocity.Zero
                    }
                }
            }

            var showDropDown by remember { mutableStateOf(value = false) }

            val context = LocalContext.current
            var useFallbackThumbnail by remember(thumbnailUrl) { mutableStateOf(false) }
            val resolvedThumbnailUrl = remember(thumbnailUrl, useFallbackThumbnail) {
                if (useFallbackThumbnail) thumbnailUrl else thumbnailUrl?.thumbnail(512)
            }
            val thumbnailRequest = remember(resolvedThumbnailUrl) {
                resolvedThumbnailUrl?.let { url ->
                    ImageRequest.Builder(context)
                        .data(url)
                        .crossfade(enable = true)
                        .build()
                }
            }

            val blurMaskBrush = remember {
                val blurStart = 0.62f
                val blurFull = 0.92f
                val steps = 14
                val stops = buildList {
                    add(0.0f to Color.Transparent)
                    add(blurStart to Color.Transparent)
                    for (i in 1..steps) {
                        val t = i.toFloat() / steps.toFloat()
                        val smoothT = t * t * (3f - (2f * t))
                        val stopPos = blurStart + ((blurFull - blurStart) * t)
                        add(stopPos to Color.Black.copy(alpha = smoothT))
                    }
                    add(1.0f to Color.Black)
                }.toTypedArray()
                Brush.verticalGradient(*stops)
            }

            val headerBrush = remember(colorPalette.mainBackground) {
                val fadeStart = 0.66f
                val fadeEnd = 1.0f
                val transparentMainBg = colorPalette.mainBackground.copy(alpha = 0f)
                val steps = 18
                val stops = buildList {
                    add(0.0f to transparentMainBg)
                    add(fadeStart to transparentMainBg)
                    for (i in 1..steps) {
                        val t = i.toFloat() / steps.toFloat()
                        val smoothT = t * t * (3f - (2f * t))
                        val stopPos = fadeStart + ((fadeEnd - fadeStart) * t)
                        add(stopPos to lerp(transparentMainBg, colorPalette.mainBackground, smoothT))
                    }
                    add(1.0f to colorPalette.mainBackground)
                }.toTypedArray()
                Brush.verticalGradient(*stops)
            }

            val recordForBlur =
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) && enablePostSettleEffects
            val contentLayer = rememberGraphicsLayer()

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (recordForBlur) {
                            Modifier.drawWithContent {
                                contentLayer.record {
                                    this@drawWithContent.drawContent()
                                }
                                drawLayer(contentLayer)
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                val topBackdropHeightPx = (sheetOffset + overscrollOffset).coerceAtLeast(0f)
                if (topBackdropHeightPx > 0f && thumbnailRequest != null) {
                    val backdropHeightPx = peekHeightPx + overscrollOffset.coerceAtLeast(0f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(with(density) { backdropHeightPx.toDp() })
                            .offset {
                                IntOffset(0, (sheetOffset - peekHeightPx).coerceAtMost(0f).roundToInt())
                            }
                            .background(colorPalette.mainBackground)
                    ) {
                        AsyncImage(
                            model = thumbnailRequest,
                            contentDescription = headerTitle,
                            contentScale = ContentScale.Crop,
                            onError = {
                                if (!useFallbackThumbnail && (resolvedThumbnailUrl != thumbnailUrl)) {
                                    useFallbackThumbnail = true
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            AsyncImage(
                                model = thumbnailRequest,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        compositingStrategy = CompositingStrategy.Offscreen
                                    }
                                    .drawWithContent {
                                        drawContent()
                                        drawRect(
                                            brush = blurMaskBrush,
                                            blendMode = BlendMode.DstIn,
                                        )
                                    }
                                    .blur(
                                        radius = 22.dp,
                                        edgeTreatment = BlurredEdgeTreatment.Rectangle,
                                    ),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(statusBarHeight + 48.dp)
                                .background(
                                    Brush.verticalGradient(
                                        0.0f to Color.Black.copy(alpha = 0.24f),
                                        0.6f to Color.Black.copy(alpha = 0.08f),
                                        1.0f to Color.Transparent,
                                    )
                                )
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentHeight(unbounded = true, align = Alignment.Top)
                        .offset {
                            IntOffset(0, (sheetOffset - peekHeightPx + overscrollOffset).roundToInt())
                        }
                        .nestedScroll(nestedScrollConnection)
                ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(with(density) { peekHeightPx.toDp() })
                        .background(headerBrush)
                        .draggable(
                            orientation = Orientation.Vertical,
                            onDragStarted = {
                                scope.launch { overscrollAnimatable.stop() }
                            },
                            state = rememberDraggableState { delta ->
                                var remaining = delta
                                if (overscrollOffset > 0f && remaining < 0f) {
                                    val newOverscroll =
                                        (overscrollOffset + remaining).coerceAtLeast(0f)
                                    remaining -= (newOverscroll - overscrollOffset)
                                    overscrollOffset = newOverscroll
                                } else if (overscrollOffset < 0f && remaining > 0f) {
                                    val newOverscroll =
                                        (overscrollOffset + remaining).coerceAtMost(0f)
                                    remaining -= (newOverscroll - overscrollOffset)
                                    overscrollOffset = newOverscroll
                                }

                                val newSheet = (sheetOffset + remaining).coerceIn(0f, peekHeightPx)
                                val sheetDelta = newSheet - sheetOffset
                                sheetOffset = newSheet
                                remaining -= sheetDelta

                                if (remaining != 0f) {
                                    val resistance =
                                        (1f - (abs(overscrollOffset) / maxOverscrollPx))
                                            .coerceIn(0.12f, 0.55f)
                                    overscrollOffset = (overscrollOffset + (remaining * resistance))
                                        .coerceIn(-maxOverscrollPx, maxOverscrollPx)
                                }
                            },
                            onDragStopped = { velocity ->
                                val hitTopEdge = velocity > 200f && sheetOffset >= peekHeightPx - 1f
                                val hitBottomEdge = velocity < -200f && sheetOffset <= 1f
                                if (overscrollOffset != 0f || hitTopEdge || hitBottomEdge) {
                                    val flingVelocity = (velocity * 0.35f).coerceIn(-2500f, 2500f)
                                    springBack(flingVelocity)
                                }
                            }
                        ),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    if (!headerTitle.isNullOrBlank()) {
                        Text(
                            text = headerTitle,
                            style = typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = colorPalette.text,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(
                                start = 24.dp,
                                end = 24.dp,
                                bottom = 12.dp,
                            )
                        )
                    }
                }

                footerHeaderContent?.invoke()

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(viewportHeightDp)
                        .background(colorPalette.mainBackground)
                ) {
                    content()
                }
            }
            }

            // Soft blur behind system status bar icons only (above TopAppBar icons)
            if (statusBarHeight > 0.dp) {
                val statusBarFadeBrush = remember {
                    val fadeStart = 0.35f
                    val steps = 10
                    val stops = buildList {
                        add(0.0f to Color.Black)
                        add(fadeStart to Color.Black)
                        for (i in 1..steps) {
                            val t = i.toFloat() / steps.toFloat()
                            val smoothT = t * t * (3f - (2f * t))
                            val stopPos = fadeStart + ((1f - fadeStart) * t)
                            add(stopPos to Color.Black.copy(alpha = 1f - smoothT))
                        }
                    }.toTypedArray()
                    Brush.verticalGradient(*stops)
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(statusBarHeight + 28.dp)
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.Offscreen
                        }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = statusBarFadeBrush,
                                blendMode = BlendMode.DstIn
                            )
                        }
                ) {
                    if (recordForBlur) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clipToBounds()
                                .blur(radius = 20.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle)
                                .drawWithContent {
                                    drawLayer(contentLayer)
                                }
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    colorPalette.mainBackground.copy(alpha = 0.42f * topBarScrimAlpha)
                                )
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    colorPalette.mainBackground.copy(alpha = 0.82f * topBarScrimAlpha)
                                )
                        )
                    }
                }
            }

            val topBarContentColor = lerp(
                if (thumbnailUrl.isNullOrBlank()) colorPalette.text else Color.White,
                colorPalette.text,
                topBarScrimAlpha
            )

            TopAppBar(
                windowInsets = WindowInsets.statusBars,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent
                ),
                navigationIcon = {
                    onBackClick?.let {
                        FilledIconButton(
                            onClick = it,
                            colors = IconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = colorPalette.iconColor,
                                disabledContainerColor = colorPalette.iconColor,
                                disabledContentColor = colorPalette.iconColor,
                            )
                        ) {
                            Icon(
                                painter = painterResource(backIcon),
                                contentDescription = "Back",
                                modifier = Modifier
                                    .size(18.dp),
                                tint = colorPalette.iconColor,
                            )
                        }
                    }
                },
                title = {
                    AnimatedVisibility(
                        visible = isAtTop,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        title?.invoke()
                    }
                },
                actions = {
                    actions()
                    if (dropDownMenuContent != null) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            IconButton(onClick = { showDropDown = true }) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "More Options",
                                    tint = topBarContentColor,
                                    modifier = Modifier.size(24.dp)
                                )
                            }

                            CustomDropdownMenu(
                                expanded = showDropDown,
                                onDismissRequest = { showDropDown = false },
                            ) {
                                dropDownMenuContent { showDropDown = false }
                            }
                        }
                    }
                }
            )
        }
    }
}
