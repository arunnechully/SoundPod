@file:OptIn(ExperimentalMaterial3Api::class)

package com.github.soundpod.ui.screens.favorites

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import coil3.compose.AsyncImage
import com.github.core.ui.LocalAppearance
import com.github.core.visuals.CoreBlurBackdrop
import com.github.core.visuals.CoreBlurDefaults
import com.github.core.visuals.CoreBlurStyle
import com.github.core.visuals.LocalCoreBlurState
import com.github.core.visuals.coreBlurSource
import com.github.core.visuals.rememberCoreBlurState
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.R
import com.github.soundpod.ui.components.CustomDropdownMenu
import com.github.soundpod.ui.components.CustomDropdownMenuScope
import com.github.soundpod.utils.isLandscape
import com.github.soundpod.utils.rememberThumbnailRequest

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
internal fun HeaderGlassButton(
    shape: Shape,
    modifier: Modifier = Modifier,
    pressedShape: Shape = shape,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val (colorPalette) = LocalAppearance.current
    val isPressed = interactionSource?.collectIsPressedAsState()?.value == true
    val activeShape = if (isPressed) pressedShape else shape

    val glassStyle = remember {
        CoreBlurDefaults.iosDarkGlass(
            tintAlpha = 0.24f,
            blurRadius = 24.dp,
            shadowElevation = 6.dp,
            borderAlpha = 1f,
        )
    }

    CoreBlurBackdrop(
        shape = activeShape,
        style = glassStyle,
        fallbackBackground = colorPalette.mainBackground,
        modifier = modifier,
        content = content,
    )
}

@Composable
fun NewScreenLayout(
    title: @Composable (() -> Unit)? = null,
    actions: @Composable RowScope.(topBarScrimAlpha: Float) -> Unit = {},
    dropDownMenuContent: @Composable (CustomDropdownMenuScope.(dismissMenu: () -> Unit) -> Unit)? = null,
    thumbnailUrl: String? = null,
    listState: LazyListState = rememberLazyListState(),
    onBackClick: (() -> Unit)? = null,
    backIcon: Int = R.drawable.arrow_back,
    content: @Composable (headerHeightDp: Dp) -> Unit,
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
            val headerHeightPx = remember(fullHeightPx, landscape) {
                if (landscape) {
                    (fullHeightPx * 0.50f).coerceIn(
                        with(density) { 200.dp.toPx() },
                        with(density) { 280.dp.toPx() },
                    )
                } else {
                    (fullHeightPx * 0.50f).coerceIn(
                        with(density) { 380.dp.toPx() },
                        with(density) { 500.dp.toPx() },
                    )
                }
            }
            val headerHeightDp = with(density) { headerHeightPx.toDp() }

            val remainingHeaderPx by remember(headerHeightPx) {
                derivedStateOf {
                    if (listState.firstVisibleItemIndex > 0) {
                        0f
                    } else {
                        (headerHeightPx - listState.firstVisibleItemScrollOffset).coerceAtLeast(0f)
                    }
                }
            }

            val isAtTop by remember(topBarHeightPx) {
                derivedStateOf { remainingHeaderPx <= (topBarHeightPx + 2f) }
            }

            val topBarScrimAlpha by remember(topBarHeightPx) {
                derivedStateOf {
                    if (topBarHeightPx <= 0f) {
                        0f
                    } else {
                        ((topBarHeightPx - remainingHeaderPx) / topBarHeightPx).coerceIn(0f, 1f)
                    }
                }
            }

            val useLightStatusBars by remember(thumbnailUrl, topBarHeightPx) {
                derivedStateOf {
                    val overThumbnail = (!thumbnailUrl.isNullOrBlank()) &&
                            (remainingHeaderPx > (topBarHeightPx * 0.5f))
                    !overThumbnail && !colorPalette.isDark
                }
            }

            if (!view.isInEditMode) {
                DisposableEffect(view, useLightStatusBars, colorPalette.isDark) {
                    val window = view.context.findActivity()?.window
                    val controller = window?.let { WindowCompat.getInsetsController(it, view) }
                    controller?.isAppearanceLightStatusBars = useLightStatusBars
                    onDispose {
                        controller?.isAppearanceLightStatusBars = !colorPalette.isDark
                    }
                }
            }

            var showDropDown by remember { mutableStateOf(false) }

            val blurState = rememberCoreBlurState(
                enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                drawInvalidationReader = {
                    listState.firstVisibleItemIndex
                    listState.firstVisibleItemScrollOffset
                },
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .coreBlurSource(blurState)
            ) {
                content(headerHeightDp)
            }

            if (topBarHeight > 0.dp) {
                val blurBarHeight = topBarHeight
                val fadeStart = remember(statusBarHeight, blurBarHeight) {
                    (statusBarHeight / blurBarHeight).coerceIn(0.25f, 0.55f)
                }
                val topBarFadeBrush = remember(fadeStart) {
                    val steps = 16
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

                val topBarBlurStyle = remember(colorPalette.mainBackground, colorPalette.isDark) {
                    CoreBlurStyle(
                        blurRadius = 24.dp,
                        tint = colorPalette.mainBackground.copy(
                            alpha = if (colorPalette.isDark) 0.44f else 0.56f,
                        ),
                        fallbackTint = colorPalette.mainBackground.copy(
                            alpha = if (colorPalette.isDark) 0.86f else 0.90f,
                        ),
                        saturation = 1.65f,
                        noiseAlpha = if (colorPalette.isDark) 0.025f else 0.020f,
                        borderAlpha = 0f,
                        borderWidth = 0.dp,
                        shadowElevation = 0.dp,
                        downsampleFactor = 0.5f,
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(blurBarHeight)
                        .graphicsLayer {
                            alpha = topBarScrimAlpha
                            compositingStrategy = CompositingStrategy.Offscreen
                        }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = topBarFadeBrush,
                                blendMode = BlendMode.DstIn,
                            )
                        }
                ) {
                    CoreBlurBackdrop(
                        shape = RectangleShape,
                        state = blurState,
                        style = topBarBlurStyle,
                        fallbackBackground = colorPalette.mainBackground,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            val topBarContentColor = lerp(
                if (thumbnailUrl.isNullOrBlank()) colorPalette.text else Color.White,
                colorPalette.text,
                topBarScrimAlpha,
            )

            val navButtonContentColor = Color.White

            CompositionLocalProvider(LocalCoreBlurState provides blurState) {
                TopAppBar(
                    windowInsets = WindowInsets.statusBars,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent,
                    ),
                    navigationIcon = {
                        onBackClick?.let {
                            val backInteractionSource = remember { MutableInteractionSource() }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.size(48.dp),
                            ) {
                                HeaderGlassButton(
                                    shape = CircleShape,
                                    interactionSource = backInteractionSource,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    FilledIconButton(
                                        onClick = it,
                                        shape = CircleShape,
                                        interactionSource = backInteractionSource,
                                        colors = IconButtonColors(
                                            containerColor = Color.Transparent,
                                            contentColor = navButtonContentColor,
                                            disabledContainerColor = Color.Transparent,
                                            disabledContentColor = navButtonContentColor,
                                        ),
                                        modifier = Modifier.fillMaxSize(),
                                    ) {
                                        Icon(
                                            painter = painterResource(backIcon),
                                            contentDescription = "Back",
                                            modifier = Modifier.size(18.dp),
                                            tint = navButtonContentColor,
                                        )
                                    }
                                }
                            }
                        }
                    },
                    title = {
                        AnimatedVisibility(
                            visible = isAtTop,
                            enter = fadeIn(),
                            exit = fadeOut(),
                        ) {
                            title?.invoke()
                        }
                    },
                    actions = {
                        actions(topBarScrimAlpha)
                        if (dropDownMenuContent != null) {
                            Box(contentAlignment = Alignment.TopEnd) {
                                IconButton(onClick = { showDropDown = true }) {
                                    Icon(
                                        imageVector = Icons.Default.MoreVert,
                                        contentDescription = "More Options",
                                        tint = topBarContentColor,
                                        modifier = Modifier.size(24.dp),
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
                    },
                )
            }
        }
    }
}

@Composable
fun NewScreenHeader(
    headerHeightDp: Dp,
    headerTitle: String?,
    headerSubtitle: String?,
    thumbnailUrl: String?,
    thumbnailCacheKey: String?,
    modifier: Modifier = Modifier,
) {
    val (colorPalette) = LocalAppearance.current
    val density = LocalDensity.current
    val statusBarHeight = with(density) { WindowInsets.statusBars.getTop(this).toDp() }

    val thumbnailRequest = rememberThumbnailRequest(
        url = thumbnailUrl,
        cacheKey = thumbnailCacheKey,
        crossfade = false,
    )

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

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(headerHeightDp)
            .clipToBounds()
            .background(colorPalette.mainBackground),
    ) {
        if (thumbnailRequest != null) {
            AsyncImage(
                model = thumbnailRequest,
                contentDescription = headerTitle,
                contentScale = ContentScale.Crop,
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

        Box(
            modifier = Modifier
                .fillMaxSize()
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
}
