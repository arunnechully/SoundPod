package com.github.soundpod.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.github.core.ui.ColorPalette
import com.github.core.ui.LocalAppearance
import com.github.core.visuals.CoreBlurBackdrop
import com.github.core.visuals.CoreBlurDefaults
import com.github.core.visuals.CoreBlurStyle
import com.github.core.visuals.LocalCoreBlurOverlayHost
import kotlin.math.roundToInt
import androidx.compose.material3.DropdownMenuItem as Material3DropdownMenuItem

private val MenuCornerRadius = 18.dp
private val MenuCornerShape = RoundedCornerShape(MenuCornerRadius)
private val ExpandSpringSpec = spring(
    dampingRatio = 0.90f,
    stiffness = 360f,
    visibilityThreshold = 0.002f,
)
private val CollapseTweenSpec = tween<Float>(durationMillis = 220, easing = FastOutSlowInEasing)
private val StandardPopupTweenFloat = tween<Float>(300, easing = LinearOutSlowInEasing)
private val StandardPopupTweenDp = tween<Dp>(300, easing = LinearOutSlowInEasing)

private fun menuGlassBlurStyle(
    colorPalette: ColorPalette,
    shadowElevation: Dp,
): CoreBlurStyle = if (colorPalette.isDark) {
    CoreBlurStyle(
        blurRadius = 26.dp,
        tint = colorPalette.boxColor.copy(alpha = 0.60f),
        fallbackTint = colorPalette.boxColor,
        saturation = 1.65f,
        noiseAlpha = 0.025f,
        borderColorTop = Color.White.copy(alpha = 0.28f),
        borderColorBottom = Color.White.copy(alpha = 0.08f),
        borderAlpha = 1f,
        borderWidth = 0.8.dp,
        shadowElevation = shadowElevation,
        downsampleFactor = 0.5f,
    )
} else {
    CoreBlurStyle(
        blurRadius = 26.dp,
        tint = colorPalette.boxColor.copy(alpha = 0.72f),
        fallbackTint = colorPalette.boxColor,
        saturation = 1.65f,
        noiseAlpha = 0.020f,
        borderColorTop = Color.White.copy(alpha = 0.75f),
        borderColorBottom = Color.Black.copy(alpha = 0.08f),
        borderAlpha = 0.90f,
        borderWidth = 0.8.dp,
        shadowElevation = shadowElevation,
        downsampleFactor = 0.5f,
    )
}

@Stable
class CustomDropdownMenuScope internal constructor(
    private val columnScope: ColumnScope,
    private val onDismissRequest: () -> Unit,
) : ColumnScope by columnScope {
    @Composable
    fun DropdownMenuItem(
        text: @Composable () -> Unit,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        leadingIcon: @Composable (() -> Unit)? = null,
        trailingIcon: @Composable (() -> Unit)? = null,
        enabled: Boolean = true,
        colors: MenuItemColors = MenuDefaults.itemColors(),
        contentPadding: PaddingValues = MenuDefaults.DropdownMenuItemContentPadding,
        interactionSource: MutableInteractionSource? = null,
    ) {
        Material3DropdownMenuItem(
            text = text,
            onClick = {
                onClick()
                onDismissRequest()
            },
            modifier = modifier,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            enabled = enabled,
            colors = colors,
            contentPadding = contentPadding,
            interactionSource = interactionSource,
        )
    }
}

/**
 * Places this menu within the full-screen overlay host, clamping inside finite bounds and
 * avoiding unbounded dimensions if an ancestor queries intrinsic measurements.
 */
private fun Modifier.placeInOverlayHost(
    anchor: IntRect,
    alignRightEdgeToAnchor: Boolean,
    rightPadPx: Int = 0,
    topPadPx: Int = 0,
): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    val hostWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width
    val hostHeight = if (constraints.hasBoundedHeight) constraints.maxHeight else placeable.height
    val rawX = if (alignRightEdgeToAnchor) {
        (anchor.right + rightPadPx) - placeable.width
    } else {
        anchor.left
    }
    val rawY = anchor.top - topPadPx
    val x = rawX.coerceIn(0, (hostWidth - placeable.width).coerceAtLeast(0))
    val y = rawY.coerceIn(0, (hostHeight - placeable.height).coerceAtLeast(0))
    layout(hostWidth, hostHeight) {
        placeable.place(x, y)
    }
}

@Composable
fun CustomDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    topPadding: Dp = 12.dp,
    endPadding: Dp = 12.dp,
    expandFromAnchor: Boolean = false,
    anchorSize: DpSize = DpSize(40.dp, 40.dp),
    anchorShape: Shape = CircleShape,
    anchorColor: Color = Color.Unspecified,
    anchorIcon: (@Composable () -> Unit)? = null,
    onAnchorCoveredChange: ((Boolean) -> Unit)? = null,
    content: @Composable CustomDropdownMenuScope.() -> Unit,
) {
    val (colorPalette) = LocalAppearance.current
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val currentOnAnchorCoveredChange by rememberUpdatedState(onAnchorCoveredChange)
    val overlayHost = LocalCoreBlurOverlayHost.current

    val useDirectHostMorph = expandFromAnchor && (overlayHost != null)
    var morphOverlayMounted by remember { mutableStateOf(false) }
    var morphActiveInHost by remember { mutableStateOf(false) }
    val morphProgress = remember { Animatable(0f) }

    val transitionState = remember { MutableTransitionState(initialState = false) }
    if (!useDirectHostMorph) {
        transitionState.targetState = expanded
    }

    val anchorBoundsState = remember { mutableStateOf<IntRect?>(null) }
    if (overlayHost != null) {
        Layout(
            content = {},
            modifier = Modifier.onGloballyPositioned { coords ->
                val parent = coords.parentLayoutCoordinates?.takeIf { it.isAttached }
                    ?: return@onGloballyPositioned
                val host = overlayHost.hostCoordinates?.takeIf { it.isAttached }
                    ?: return@onGloballyPositioned
                val box = host.localBoundingBoxOf(parent, clipBounds = false)
                anchorBoundsState.value = IntRect(
                    left = box.left.roundToInt(),
                    top = box.top.roundToInt(),
                    right = box.right.roundToInt(),
                    bottom = box.bottom.roundToInt(),
                )
            },
        ) { _, _ ->
            layout(0, 0) {}
        }
    }

    if (useDirectHostMorph) {
        LaunchedEffect(expanded, morphActiveInHost) {
            if (expanded) {
                morphOverlayMounted = true
                if (morphActiveInHost) {
                    morphProgress.animateTo(1f, ExpandSpringSpec)
                }
            } else if (morphActiveInHost) {
                morphProgress.animateTo(0f, CollapseTweenSpec)
                currentOnAnchorCoveredChange?.invoke(false)
                morphActiveInHost = false
                morphOverlayMounted = false
            } else if (morphOverlayMounted) {
                currentOnAnchorCoveredChange?.invoke(false)
                morphOverlayMounted = false
            }
        }
    }

    val shouldRenderMenu = if (useDirectHostMorph) {
        expanded || morphOverlayMounted
    } else {
        transitionState.currentState || transitionState.targetState
    }

    if (shouldRenderMenu) {
        if (overlayHost != null) {
            BackHandler(enabled = expanded) {
                currentOnDismissRequest()
            }

            val menuId = remember { Any() }
            val locals = currentCompositionLocalContext

            val overlayContent: @Composable () -> Unit = if (expandFromAnchor) {
                val density = LocalDensity.current

                val startColor =
                    if (anchorColor == Color.Unspecified) colorPalette.boxColor else anchorColor
                val startPad = 16.dp
                val topPad = 8.dp
                val endPad = 6.dp
                val bottomPad = 16.dp

                val endPadPx = with(density) { endPad.roundToPx() }
                val topPadPx = with(density) { topPad.roundToPx() }
                val anchorWidthPx = with(density) { anchorSize.width.toPx() }
                val anchorHeightPx = with(density) { anchorSize.height.toPx() }
                val targetCornerPx = with(density) { MenuCornerRadius.toPx() }
                val maxContentSlidePx = with(density) { 10.dp.toPx() }

                val anchorCorners = remember(anchorWidthPx, anchorHeightPx, anchorShape, density) {
                    val anchorRectSize = Size(anchorWidthPx, anchorHeightPx)
                    val cornerShape = anchorShape as? CornerBasedShape
                    val defaultRadius = anchorHeightPx * 0.5f
                    floatArrayOf(
                        cornerShape?.topStart?.toPx(anchorRectSize, density) ?: defaultRadius,
                        cornerShape?.topEnd?.toPx(anchorRectSize, density) ?: defaultRadius,
                        cornerShape?.bottomEnd?.toPx(anchorRectSize, density) ?: defaultRadius,
                        cornerShape?.bottomStart?.toPx(anchorRectSize, density) ?: defaultRadius,
                    )
                }

                val startStyle = remember(startColor) {
                    CoreBlurStyle(
                        blurRadius = 26.dp,
                        tint = startColor,
                        fallbackTint = startColor.copy(
                            alpha = (startColor.alpha + 0.20f).coerceAtMost(0.88f),
                        ),
                        saturation = 1.65f,
                        noiseAlpha = 0.028f,
                        borderColorTop = Color.White.copy(alpha = 0.38f),
                        borderColorBottom = Color.White.copy(alpha = 0.08f),
                        borderAlpha = 1f,
                        borderWidth = 0.8.dp,
                        shadowElevation = 6.dp,
                        downsampleFactor = 0.5f,
                    )
                }
                val endStyle = remember(colorPalette) {
                    menuGlassBlurStyle(colorPalette = colorPalette, shadowElevation = 8.dp)
                }

                val morphMenu: @Composable () -> Unit = {
                    val anchor = anchorBoundsState.value
                    if (anchor != null) {
                        SideEffect {
                            if (!morphActiveInHost && expanded) {
                                morphActiveInHost = true
                                currentOnAnchorCoveredChange?.invoke(true)
                            }
                        }

                        val activeAnchorWidthPx =
                            anchor.width.toFloat().coerceAtLeast(anchorWidthPx)
                        val activeAnchorHeightPx =
                            anchor.height.toFloat().coerceAtLeast(anchorHeightPx)
                        val activeShape = remember(
                            activeAnchorWidthPx,
                            activeAnchorHeightPx,
                            anchorCorners,
                            targetCornerPx,
                        ) {
                            object : Shape {
                                override fun createOutline(
                                    size: Size,
                                    layoutDirection: LayoutDirection,
                                    density: Density,
                                ): Outline {
                                    val rawProgress = morphProgress.value
                                    val minW = activeAnchorWidthPx.coerceAtMost(size.width)
                                    val minH = activeAnchorHeightPx.coerceAtMost(size.height)
                                    val sizeT = rawProgress.coerceIn(0f, 1.04f)
                                    val currentW = lerp(minW, size.width, sizeT)
                                        .coerceIn(minW, size.width)
                                    val currentH = lerp(minH, size.height, sizeT)
                                        .coerceIn(minH, size.height)
                                    val cornerT = rawProgress.coerceIn(0f, 1f)

                                    return Outline.Rounded(
                                        RoundRect(
                                            rect = Rect(
                                                left = size.width - currentW,
                                                top = 0f,
                                                right = size.width,
                                                bottom = currentH,
                                            ),
                                            topLeft = CornerRadius(
                                                lerp(anchorCorners[0], targetCornerPx, cornerT)
                                            ),
                                            topRight = CornerRadius(
                                                lerp(anchorCorners[1], targetCornerPx, cornerT)
                                            ),
                                            bottomRight = CornerRadius(
                                                lerp(anchorCorners[2], targetCornerPx, cornerT)
                                            ),
                                            bottomLeft = CornerRadius(
                                                lerp(anchorCorners[3], targetCornerPx, cornerT)
                                            ),
                                        )
                                    )
                                }
                            }
                        }

                        val hasAnchorCover = currentOnAnchorCoveredChange != null
                        Box(
                            modifier = Modifier.placeInOverlayHost(
                                anchor = anchor,
                                alignRightEdgeToAnchor = true,
                                rightPadPx = endPadPx,
                                topPadPx = topPadPx,
                            )
                        ) {
                            Box(
                                modifier = Modifier.padding(
                                    start = startPad,
                                    top = topPad,
                                    end = endPad,
                                    bottom = bottomPad,
                                )
                            ) {
                                val menuInteraction = remember { MutableInteractionSource() }
                                val p = morphProgress.value.coerceIn(0f, 1f)
                                val currentStyle = CoreBlurDefaults.lerpStyle(
                                    startStyle,
                                    endStyle,
                                    p,
                                )
                                Box(
                                    modifier = Modifier.graphicsLayer {
                                        alpha = when {
                                            !morphActiveInHost -> 0f
                                            hasAnchorCover || expanded -> 1f
                                            else -> (morphProgress.value / 0.22f).coerceIn(0f, 1f)
                                        }
                                    }
                                ) {
                                    CoreBlurBackdrop(
                                        shape = activeShape,
                                        style = currentStyle,
                                        fallbackBackground = colorPalette.mainBackground,
                                        modifier = modifier
                                            .width(IntrinsicSize.Max)
                                            .defaultMinSize(
                                                minWidth = with(density) { activeAnchorWidthPx.toDp() },
                                                minHeight = with(density) { activeAnchorHeightPx.toDp() },
                                            )
                                            .clickable(
                                                interactionSource = menuInteraction,
                                                indication = null,
                                            ) {},
                                    ) {
                                        Column(
                                            modifier = Modifier.graphicsLayer {
                                                val animP = morphProgress.value
                                                alpha = ((animP - 0.18f) / 0.55f).coerceIn(0f, 1f)
                                                translationY =
                                                    (1f - animP.coerceIn(
                                                        0f,
                                                        1f
                                                    )) * (-maxContentSlidePx)
                                            }
                                        ) {
                                            val scope = remember(this) {
                                                CustomDropdownMenuScope(
                                                    columnScope = this,
                                                    onDismissRequest = {
                                                        currentOnDismissRequest()
                                                    },
                                                )
                                            }
                                            scope.content()
                                        }

                                        if (anchorIcon != null) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .size(
                                                        width = with(density) {
                                                            activeAnchorWidthPx.toDp()
                                                        },
                                                        height = with(density) {
                                                            activeAnchorHeightPx.toDp()
                                                        },
                                                    )
                                                    .graphicsLayer {
                                                        val animP =
                                                            morphProgress.value.coerceIn(0f, 1f)
                                                        alpha = if (hasAnchorCover) {
                                                            ((0.28f - animP) / 0.28f).coerceIn(
                                                                0f,
                                                                1f
                                                            )
                                                        } else if (expanded) {
                                                            (1f - (animP * 3.5f)).coerceIn(0f, 1f)
                                                        } else {
                                                            0f
                                                        }
                                                    }
                                            ) {
                                                anchorIcon()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                morphMenu
            } else {
                val transition =
                    rememberTransition(transitionState = transitionState, label = "PopupTransition")
                val scaleState = transition.animateFloat(
                    transitionSpec = { StandardPopupTweenFloat },
                    label = "PopupScale",
                ) { if (it) 1f else 0.8f }

                val alphaState = transition.animateFloat(
                    transitionSpec = { StandardPopupTweenFloat },
                    label = "PopupAlpha",
                ) { if (it) 1f else 0f }

                val elevationState = transition.animateDp(
                    transitionSpec = { StandardPopupTweenDp },
                    label = "PopupElevation",
                ) { if (it) 8.dp else 0.dp }

                val standardMenu: @Composable () -> Unit = {
                    val anchor = anchorBoundsState.value
                    if (anchor != null) {
                        Box(
                            modifier = Modifier.placeInOverlayHost(
                                anchor = anchor,
                                alignRightEdgeToAnchor = false,
                            )
                        ) {
                            Box(
                                modifier = Modifier.padding(top = topPadding, end = endPadding)
                            ) {
                                val menuInteraction = remember { MutableInteractionSource() }
                                Box(
                                    modifier = Modifier.graphicsLayer {
                                        transformOrigin = TransformOrigin(1f, 0f)
                                        scaleX = scaleState.value
                                        scaleY = scaleState.value
                                        alpha = alphaState.value
                                    }
                                ) {
                                    CoreBlurBackdrop(
                                        shape = MenuCornerShape,
                                        style = menuGlassBlurStyle(
                                            colorPalette = colorPalette,
                                            shadowElevation = elevationState.value,
                                        ),
                                        fallbackBackground = colorPalette.mainBackground,
                                        modifier = modifier
                                            .width(IntrinsicSize.Max)
                                            .clickable(
                                                interactionSource = menuInteraction,
                                                indication = null,
                                            ) {},
                                    ) {
                                        Column {
                                            val scope = remember(this) {
                                                CustomDropdownMenuScope(
                                                    columnScope = this,
                                                    onDismissRequest = {
                                                        currentOnDismissRequest()
                                                    },
                                                )
                                            }
                                            scope.content()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                standardMenu
            }

            SideEffect {
                overlayHost.upsertOverlay(
                    id = menuId,
                    locals = locals,
                    onDismiss = { currentOnDismissRequest() },
                    content = overlayContent,
                )
            }

            DisposableEffect(overlayHost, menuId) {
                overlayHost.upsertOverlay(
                    id = menuId,
                    locals = locals,
                    onDismiss = { currentOnDismissRequest() },
                    content = overlayContent,
                )
                onDispose {
                    overlayHost.removeOverlay(menuId)
                    currentOnAnchorCoveredChange?.invoke(false)
                }
            }
            return
        }

        val transition =
            rememberTransition(transitionState = transitionState, label = "PopupTransition")

        // Fallback Popup path when rendered outside CoreBlurOverlayHost
        if (expandFromAnchor) {
            val density = LocalDensity.current
            val progressState = transition.animateFloat(
                transitionSpec = { ExpandSpringSpec },
                label = "AnchorMenuExpandProgress",
            ) { if (it) 1f else 0f }

            val startColor =
                if (anchorColor == Color.Unspecified) colorPalette.boxColor else anchorColor
            val endColor = colorPalette.boxColor

            val startPad = 16.dp
            val topPad = 8.dp
            val endPad = 6.dp
            val bottomPad = 16.dp

            val endPadPx = with(density) { endPad.roundToPx() }
            val topPadPx = with(density) { topPad.roundToPx() }
            val anchorWidthPx = with(density) { anchorSize.width.toPx() }
            val anchorHeightPx = with(density) { anchorSize.height.toPx() }
            val targetCornerPx = with(density) { MenuCornerRadius.toPx() }
            val maxElevationPx = with(density) { 8.dp.toPx() }
            val maxContentSlidePx = with(density) { 10.dp.toPx() }

            val anchorCorners = remember(anchorWidthPx, anchorHeightPx, anchorShape, density) {
                val anchorRectSize = Size(anchorWidthPx, anchorHeightPx)
                val cornerShape = anchorShape as? CornerBasedShape
                val defaultRadius = anchorHeightPx * 0.5f
                floatArrayOf(
                    cornerShape?.topStart?.toPx(anchorRectSize, density) ?: defaultRadius,
                    cornerShape?.topEnd?.toPx(anchorRectSize, density) ?: defaultRadius,
                    cornerShape?.bottomEnd?.toPx(anchorRectSize, density) ?: defaultRadius,
                    cornerShape?.bottomStart?.toPx(anchorRectSize, density) ?: defaultRadius,
                )
            }

            val popupPositionProvider = remember(endPadPx, topPadPx) {
                object : PopupPositionProvider {
                    override fun calculatePosition(
                        anchorBounds: IntRect,
                        windowSize: IntSize,
                        layoutDirection: LayoutDirection,
                        popupContentSize: IntSize,
                    ): IntOffset {
                        val x = ((anchorBounds.right + endPadPx) - popupContentSize.width)
                            .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
                        val y = (anchorBounds.top - topPadPx)
                            .coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0))
                        return IntOffset(x = x, y = y)
                    }
                }
            }

            val morphShape = remember(
                anchorWidthPx,
                anchorHeightPx,
                anchorCorners,
                targetCornerPx,
                progressState,
            ) {
                object : Shape {
                    override fun createOutline(
                        size: Size,
                        layoutDirection: LayoutDirection,
                        density: Density,
                    ): Outline {
                        val rawProgress = progressState.value
                        val minW = anchorWidthPx.coerceAtMost(size.width)
                        val minH = anchorHeightPx.coerceAtMost(size.height)
                        val sizeT = rawProgress.coerceIn(0f, 1.04f)
                        val currentW = lerp(minW, size.width, sizeT).coerceIn(minW, size.width)
                        val currentH = lerp(minH, size.height, sizeT).coerceIn(minH, size.height)
                        val cornerT = rawProgress.coerceIn(0f, 1f)

                        return Outline.Rounded(
                            RoundRect(
                                rect = Rect(
                                    left = size.width - currentW,
                                    top = 0f,
                                    right = size.width,
                                    bottom = currentH,
                                ),
                                topLeft = CornerRadius(lerp(anchorCorners[0], targetCornerPx, cornerT)),
                                topRight = CornerRadius(lerp(anchorCorners[1], targetCornerPx, cornerT)),
                                bottomRight = CornerRadius(
                                    lerp(anchorCorners[2], targetCornerPx, cornerT)
                                ),
                                bottomLeft = CornerRadius(
                                    lerp(anchorCorners[3], targetCornerPx, cornerT)
                                ),
                            )
                        )
                    }
                }
            }

            Popup(
                popupPositionProvider = popupPositionProvider,
                onDismissRequest = currentOnDismissRequest,
                properties = PopupProperties(focusable = true),
            ) {
                Box(
                    modifier = Modifier.padding(
                        start = startPad,
                        top = topPad,
                        end = endPad,
                        bottom = bottomPad,
                    )
                ) {
                    Box(
                        modifier = modifier
                            .width(IntrinsicSize.Max)
                            .defaultMinSize(
                                minWidth = anchorSize.width,
                                minHeight = anchorSize.height,
                            )
                            .graphicsLayer {
                                shape = morphShape
                                clip = true
                                shadowElevation =
                                    maxElevationPx * progressState.value.coerceIn(0f, 1f)
                            }
                            .drawBehind {
                                drawRect(
                                    color = lerp(
                                        startColor,
                                        endColor,
                                        progressState.value.coerceIn(0f, 1f),
                                    )
                                )
                            }
                    ) {
                        Column(
                            modifier = Modifier.graphicsLayer {
                                val p = progressState.value
                                alpha = ((p - 0.16f) / 0.60f).coerceIn(0f, 1f)
                                translationY = (1f - p.coerceIn(0f, 1f)) * (-maxContentSlidePx)
                            }
                        ) {
                            val scope = remember(this) {
                                CustomDropdownMenuScope(
                                    columnScope = this,
                                    onDismissRequest = { currentOnDismissRequest() },
                                )
                            }
                            scope.content()
                        }

                        if (anchorIcon != null) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(anchorSize)
                                    .graphicsLayer {
                                        alpha = (1f - (progressState.value * 3.5f)).coerceIn(0f, 1f)
                                    }
                            ) {
                                anchorIcon()
                            }
                        }
                    }
                }
            }
            return
        }

        val scaleState = transition.animateFloat(
            transitionSpec = { StandardPopupTweenFloat },
            label = "PopupScale",
        ) { if (it) 1f else 0.8f }

        val alphaState = transition.animateFloat(
            transitionSpec = { StandardPopupTweenFloat },
            label = "PopupAlpha",
        ) { if (it) 1f else 0f }

        val elevationState = transition.animateDp(
            transitionSpec = { StandardPopupTweenDp },
            label = "PopupElevation",
        ) { if (it) 8.dp else 0.dp }

        val popupPositionProvider = remember {
            object : PopupPositionProvider {
                override fun calculatePosition(
                    anchorBounds: IntRect,
                    windowSize: IntSize,
                    layoutDirection: LayoutDirection,
                    popupContentSize: IntSize,
                ): IntOffset {
                    return IntOffset(
                        x = anchorBounds.left,
                        y = anchorBounds.top,
                    )
                }
            }
        }

        Popup(
            popupPositionProvider = popupPositionProvider,
            onDismissRequest = currentOnDismissRequest,
            properties = PopupProperties(focusable = true),
        ) {
            Box(
                modifier = Modifier.padding(top = topPadding, end = endPadding)
            ) {
                Surface(
                    modifier = modifier
                        .width(IntrinsicSize.Max)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(1f, 0f)
                            scaleX = scaleState.value
                            scaleY = scaleState.value
                            alpha = alphaState.value
                            shadowElevation = elevationState.value.toPx()
                            shape = MenuCornerShape
                            clip = false
                        },
                    color = colorPalette.boxColor,
                    shape = MenuCornerShape,
                    shadowElevation = 0.dp,
                ) {
                    Column {
                        val scope = remember(this) {
                            CustomDropdownMenuScope(
                                columnScope = this,
                                onDismissRequest = { currentOnDismissRequest() },
                            )
                        }
                        scope.content()
                    }
                }
            }
        }
    }
}
