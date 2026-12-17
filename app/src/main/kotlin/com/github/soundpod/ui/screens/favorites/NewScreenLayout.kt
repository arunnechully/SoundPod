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
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.overscroll
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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
    headerSubtitle: String? = null,
    scrollEnabled: Boolean = true,
    onAvailableListHeightPx: ((Float) -> Unit)? = null,
    overscrollEffect: OverscrollEffect? = rememberOverscrollEffect(),
    isContentScrollable: () -> Boolean = { true },
) {
    val (colorPalette) = LocalAppearance.current
    val density = LocalDensity.current
    val view = LocalView.current
    val landscape = isLandscape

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
            val peekHeightDp = with(density) { peekHeightPx.toDp() }
            val availableListHeightPx = (fullHeightPx - peekHeightPx).coerceAtLeast(0f)
            LaunchedEffect(availableListHeightPx, onAvailableListHeightPx) {
                onAvailableListHeightPx?.invoke(availableListHeightPx)
            }

            var sheetOffset by remember(peekHeightPx) { mutableFloatStateOf(peekHeightPx) }

            LaunchedEffect(scrollEnabled, peekHeightPx) {
                if (!scrollEnabled && sheetOffset != peekHeightPx) {
                    val sheetAnimatable = Animatable(sheetOffset)
                    sheetAnimatable.animateTo(
                        targetValue = peekHeightPx,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    ) {
                        sheetOffset = value
                    }
                }
            }

            val coroutineScope = rememberCoroutineScope()
            val maxExpandPx = with(density) { 140.dp.toPx() }
            val maxShrinkPx = (peekHeightPx - (topBarHeightPx + with(density) { 56.dp.toPx() }))
                .coerceIn(0f, with(density) { 96.dp.toPx() })

            fun dampOverscroll(raw: Float): Float = when {
                raw > 0f && maxExpandPx > 0f -> (maxExpandPx * raw) / (maxExpandPx + raw)
                raw < 0f && maxShrinkPx > 0f -> -(maxShrinkPx * (-raw)) / (maxShrinkPx - raw)
                else -> 0f
            }

            fun invertOverscroll(damped: Float): Float = when {
                damped > 0f && maxExpandPx > 0f ->
                    (damped * maxExpandPx) / (maxExpandPx - damped).coerceAtLeast(1f)
                damped < 0f && maxShrinkPx > 0f ->
                    (damped * maxShrinkPx) / (maxShrinkPx + damped).coerceAtLeast(1f)
                else -> 0f
            }

            var rawOverscroll by remember(peekHeightPx) { mutableFloatStateOf(0f) }
            var overscrollOffset by remember(peekHeightPx) { mutableFloatStateOf(0f) }
            val overscrollAnimatable = remember(peekHeightPx) { Animatable(0f) }
            var springJob by remember { mutableStateOf<Job?>(null) }

            fun launchSpringBack(initialVelocity: Float = 0f) {
                if (overscrollOffset == 0f && initialVelocity == 0f) return
                springJob?.cancel()
                springJob = coroutineScope.launch {
                    overscrollAnimatable.snapTo(overscrollOffset)
                    overscrollAnimatable.animateTo(
                        targetValue = 0f,
                        initialVelocity = initialVelocity,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    ) {
                        val clamped = value.coerceIn(-maxShrinkPx, maxExpandPx)
                        overscrollOffset = clamped
                        rawOverscroll = invertOverscroll(clamped)
                    }
                    rawOverscroll = 0f
                    overscrollOffset = 0f
                }
            }

            val effectiveSheetOffset by remember {
                derivedStateOf { (sheetOffset + overscrollOffset).coerceAtLeast(0f) }
            }

            val isAtTop by remember {
                derivedStateOf { effectiveSheetOffset <= (topBarHeightPx + 2f) }
            }

            val topBarScrimAlpha by remember(topBarHeightPx) {
                derivedStateOf {
                    if (topBarHeightPx <= 0f) {
                        0f
                    } else {
                        ((topBarHeightPx - effectiveSheetOffset) / topBarHeightPx)
                            .coerceIn(0f, 1f)
                    }
                }
            }

            val useLightStatusBars by remember(thumbnailUrl) {
                derivedStateOf {
                    val overThumbnail = (!thumbnailUrl.isNullOrBlank()) &&
                        (effectiveSheetOffset > (topBarHeightPx * 0.5f))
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

            val nestedScrollConnection = remember(
                peekHeightPx,
                scrollEnabled,
                overscrollEffect,
                isContentScrollable,
            ) {
                var isApplyingNestedOverscroll = false
                object : NestedScrollConnection {
                    override fun onPreScroll(
                        available: Offset,
                        source: NestedScrollSource
                    ): Offset {
                        if (!scrollEnabled) return Offset.Zero
                        val delta = available.y
                        if (delta < 0f) {
                            var totalConsumed = 0f
                            if (rawOverscroll > 0f) {
                                springJob?.cancel()
                                val prevRaw = rawOverscroll
                                val newRaw = (prevRaw + delta).coerceAtLeast(0f)
                                rawOverscroll = newRaw
                                overscrollOffset = dampOverscroll(newRaw)
                                val overscrollConsumed = newRaw - prevRaw
                                totalConsumed += overscrollConsumed
                            }
                            val remaining = delta - totalConsumed
                            if (remaining < 0f && sheetOffset > 0f) {
                                val newOffset = (sheetOffset + remaining).coerceAtLeast(0f)
                                totalConsumed += newOffset - sheetOffset
                                sheetOffset = newOffset
                            }
                            if (totalConsumed != 0f) {
                                return Offset(0f, totalConsumed)
                            }
                        }
                        return Offset.Zero
                    }

                    override fun onPostScroll(
                        consumed: Offset,
                        available: Offset,
                        source: NestedScrollSource
                    ): Offset {
                        if (!scrollEnabled) return Offset.Zero
                        val delta = available.y
                        var sheetConsumed = 0f
                        if (delta > 0f && sheetOffset < peekHeightPx) {
                            val newOffset = (sheetOffset + delta).coerceAtMost(peekHeightPx)
                            sheetConsumed = newOffset - sheetOffset
                            sheetOffset = newOffset
                        }
                        val remaining = delta - sheetConsumed
                        if (remaining > 0f && sheetOffset >= peekHeightPx) {
                            if (source == NestedScrollSource.UserInput) {
                                springJob?.cancel()
                                rawOverscroll += remaining
                                overscrollOffset = dampOverscroll(rawOverscroll)
                            }
                            return Offset(0f, delta)
                        }
                        if (
                            overscrollEffect != null &&
                            !isApplyingNestedOverscroll &&
                            !isContentScrollable() &&
                            !overscrollEffect.isInProgress &&
                            remaining < 0f &&
                            sheetOffset <= 0f
                        ) {
                            isApplyingNestedOverscroll = true
                            try {
                                val overscrollConsumed = overscrollEffect.applyToScroll(
                                    delta = Offset(0f, remaining),
                                    source = source,
                                ) { Offset.Zero }
                                return Offset(0f, sheetConsumed + overscrollConsumed.y)
                            } finally {
                                isApplyingNestedOverscroll = false
                            }
                        }
                        return Offset(0f, sheetConsumed)
                    }

                    override suspend fun onPostFling(
                        consumed: Velocity,
                        available: Velocity
                    ): Velocity {
                        if (
                            overscrollOffset != 0f ||
                            (scrollEnabled && available.y > 0f && sheetOffset >= peekHeightPx)
                        ) {
                            val flingVelocity =
                                if (available.y > 0f) available.y.coerceAtMost(3500f) * 0.25f else 0f
                            launchSpringBack(initialVelocity = flingVelocity)
                            return if (available.y > 0f) available else Velocity.Zero
                        }
                        if (
                            scrollEnabled &&
                            overscrollEffect != null &&
                            !isApplyingNestedOverscroll &&
                            !isContentScrollable() &&
                            !overscrollEffect.isInProgress &&
                            available.y < 0f &&
                            sheetOffset <= 0f
                        ) {
                            isApplyingNestedOverscroll = true
                            try {
                                overscrollEffect.applyToFling(available) { Velocity.Zero }
                                return available
                            } finally {
                                isApplyingNestedOverscroll = false
                            }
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
                    .draggable(
                        orientation = Orientation.Vertical,
                        state = rememberDraggableState { delta ->
                            springJob?.cancel()
                            if (!scrollEnabled) {
                                rawOverscroll += delta
                                overscrollOffset = dampOverscroll(rawOverscroll)
                            } else if (delta > 0f) {
                                val newOffset = (sheetOffset + delta).coerceAtMost(peekHeightPx)
                                val consumed = newOffset - sheetOffset
                                sheetOffset = newOffset
                                val remaining = delta - consumed
                                if (remaining > 0f) {
                                    rawOverscroll += remaining
                                    overscrollOffset = dampOverscroll(rawOverscroll)
                                }
                            } else if (delta < 0f) {
                                var remaining = delta
                                if (rawOverscroll > 0f) {
                                    val prevRaw = rawOverscroll
                                    val newRaw = (prevRaw + remaining).coerceAtLeast(0f)
                                    rawOverscroll = newRaw
                                    overscrollOffset = dampOverscroll(newRaw)
                                    remaining -= (newRaw - prevRaw)
                                }
                                if (remaining < 0f) {
                                    sheetOffset = (sheetOffset + remaining).coerceAtLeast(0f)
                                }
                            }
                        },
                        onDragStopped = { velocity ->
                            if (overscrollOffset != 0f) {
                                val flingVelocity = if (!scrollEnabled) {
                                    velocity.coerceIn(-1800f, 1800f) * 0.15f
                                } else {
                                    0f
                                }
                                launchSpringBack(initialVelocity = flingVelocity)
                            }
                        },
                    )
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
                if (effectiveSheetOffset > 0f && thumbnailRequest != null) {
                    val thumbnailHeightDp = with(density) {
                        if (overscrollOffset != 0f) {
                            effectiveSheetOffset.toDp()
                        } else {
                            peekHeightDp
                        }
                    }
                    val thumbnailOffsetY = if (overscrollOffset != 0f) {
                        0
                    } else {
                        (sheetOffset - peekHeightPx).coerceAtMost(0f).roundToInt()
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(thumbnailHeightDp)
                            .offset {
                                IntOffset(0, thumbnailOffsetY)
                            }
                            .clipToBounds()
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
                        .fillMaxSize()
                        .nestedScroll(nestedScrollConnection)
                ) {
                    val headerOverlayHeightDp = with(density) {
                        if (overscrollOffset != 0f) {
                            effectiveSheetOffset.toDp()
                        } else {
                            peekHeightDp
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(with(density) { effectiveSheetOffset.toDp() })
                            .clipToBounds(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .wrapContentHeight(unbounded = true, align = Alignment.Bottom)
                                .height(headerOverlayHeightDp)
                                .background(headerBrush),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            if (!headerTitle.isNullOrBlank()) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(
                                        start = 24.dp,
                                        end = 24.dp,
                                        bottom = 10.dp,
                                    ),
                                ) {
                                    Text(
                                        text = headerTitle,
                                        style = typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                        color = colorPalette.text,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (!headerSubtitle.isNullOrBlank()) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = headerSubtitle,
                                            style = typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    footerHeaderContent?.invoke()

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .overscroll(overscrollEffect)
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
