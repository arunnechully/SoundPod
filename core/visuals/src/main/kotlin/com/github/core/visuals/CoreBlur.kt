package com.github.core.visuals

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.core.graphics.createBitmap
import kotlin.math.ceil
import kotlin.math.roundToInt
import android.graphics.RenderEffect as AndroidRenderEffect

/**
 * Styling parameters for an iOS-inspired frosted glass backdrop rendered via [CoreBlurBackdrop].
 */
@Immutable
data class CoreBlurStyle(
    val blurRadius: Dp = 24.dp,
    val tint: Color = Color(0xFF1C1C1E).copy(alpha = 0.28f),
    val fallbackTint: Color = tint.copy(alpha = (tint.alpha + 0.30f).coerceAtMost(0.92f)),
    val saturation: Float = 1.65f,
    val noiseAlpha: Float = 0.028f,
    val borderColorTop: Color = Color.White.copy(alpha = 0.36f),
    val borderColorBottom: Color = Color.White.copy(alpha = 0.10f),
    val borderAlpha: Float = 1f,
    val borderWidth: Dp = 0.8.dp,
    val shadowElevation: Dp = 4.dp,
    val downsampleFactor: Float = 0.5f,
)

object CoreBlurDefaults {
    fun iosDarkGlass(
        tintAlpha: Float = 0.24f,
        blurRadius: Dp = 24.dp,
        shadowElevation: Dp = 6.dp,
        borderAlpha: Float = 1f,
    ): CoreBlurStyle = CoreBlurStyle(
        blurRadius = blurRadius,
        tint = Color(0xFF141416).copy(alpha = tintAlpha),
        fallbackTint = Color(0xFF141416).copy(alpha = (tintAlpha + 0.20f).coerceAtMost(0.88f)),
        saturation = 1.65f,
        noiseAlpha = 0.028f,
        borderColorTop = Color.White.copy(alpha = 0.38f),
        borderColorBottom = Color.White.copy(alpha = 0.08f),
        borderAlpha = borderAlpha,
        shadowElevation = shadowElevation,
    )

    fun iosLightGlass(
        tintAlpha: Float = 0.62f,
        blurRadius: Dp = 24.dp,
        shadowElevation: Dp = 4.dp,
        borderAlpha: Float = 0.85f,
    ): CoreBlurStyle = CoreBlurStyle(
        blurRadius = blurRadius,
        tint = Color(0xFFF6F6F9).copy(alpha = tintAlpha),
        fallbackTint = Color(0xFFF6F6F9).copy(alpha = (tintAlpha + 0.24f).coerceAtMost(0.94f)),
        saturation = 1.65f,
        noiseAlpha = 0.022f,
        borderColorTop = Color.White.copy(alpha = 0.72f),
        borderColorBottom = Color.Black.copy(alpha = 0.10f),
        borderAlpha = borderAlpha,
        shadowElevation = shadowElevation,
    )

    fun lerpStyle(start: CoreBlurStyle, stop: CoreBlurStyle, fraction: Float): CoreBlurStyle {
        val t = fraction.coerceIn(0f, 1f)
        return CoreBlurStyle(
            blurRadius = androidx.compose.ui.unit.lerp(start.blurRadius, stop.blurRadius, t),
            tint = lerp(start.tint, stop.tint, t),
            fallbackTint = lerp(start.fallbackTint, stop.fallbackTint, t),
            saturation = lerp(start.saturation, stop.saturation, t),
            noiseAlpha = lerp(start.noiseAlpha, stop.noiseAlpha, t),
            borderColorTop = lerp(start.borderColorTop, stop.borderColorTop, t),
            borderColorBottom = lerp(start.borderColorBottom, stop.borderColorBottom, t),
            borderAlpha = lerp(start.borderAlpha, stop.borderAlpha, t),
            borderWidth = androidx.compose.ui.unit.lerp(start.borderWidth, stop.borderWidth, t),
            shadowElevation = androidx.compose.ui.unit.lerp(
                start.shadowElevation,
                stop.shadowElevation,
                t
            ),
            downsampleFactor = lerp(start.downsampleFactor, stop.downsampleFactor, t),
        )
    }
}

@Stable
class CoreBlurState internal constructor(
    val sourceLayer: GraphicsLayer,
    isEnabled: Boolean = true,
    private val drawInvalidationReader: (() -> Unit)? = null,
) {
    var sourceCoordinates by mutableStateOf<LayoutCoordinates?>(null)
        internal set

    var isEnabled by mutableStateOf(isEnabled)

    internal fun readDrawInvalidation() {
        drawInvalidationReader?.invoke()
    }
}

val LocalCoreBlurState = staticCompositionLocalOf<CoreBlurState?> { null }

@Composable
fun rememberCoreBlurState(
    enabled: Boolean = true,
    drawInvalidationReader: (() -> Unit)? = null,
): CoreBlurState {
    val sourceLayer = rememberGraphicsLayer()
    val state = remember(sourceLayer, drawInvalidationReader) {
        CoreBlurState(
            sourceLayer = sourceLayer,
            isEnabled = enabled,
            drawInvalidationReader = drawInvalidationReader,
        )
    }
    state.isEnabled = enabled
    return state
}

/**
 * Records this subtree into [CoreBlurState.sourceLayer] so descendant/sibling
 * [CoreBlurBackdrop] surfaces can render a live, expanded iOS-style backdrop blur.
 */
fun Modifier.coreBlurSource(state: CoreBlurState): Modifier = this
    .onGloballyPositioned { coords ->
        state.sourceCoordinates = coords
    }
    .then(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Modifier.drawWithContent {
                if (state.isEnabled) {
                    state.sourceLayer.record {
                        this@drawWithContent.drawContent()
                    }
                    drawLayer(state.sourceLayer)
                } else {
                    drawContent()
                }
            }
        } else {
            Modifier
        }
    )

private object FrostedNoisePattern {
    private const val SIZE = 64

    private val bitmap: ImageBitmap by lazy {
        val pixels = IntArray(SIZE * SIZE)
        var seed = 0x5DEECE66DL
        for (i in pixels.indices) {
            seed = (seed * 0x5DEECE66DL + 0xBL) and 0xFFFFFFFFFFFFL
            val lum = ((seed ushr 24) and 0xFFL).toInt()
            val alpha = if ((lum and 1) == 0) 0xFF else 0xC8
            pixels[i] = (alpha shl 24) or (lum shl 16) or (lum shl 8) or lum
        }
        createBitmap(SIZE, SIZE).apply {
            setPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        }.asImageBitmap()
    }

    val brush: ShaderBrush by lazy {
        ShaderBrush(
            ImageShader(
                image = bitmap,
                tileModeX = TileMode.Repeated,
                tileModeY = TileMode.Repeated,
            )
        )
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun buildIosBlurRenderEffect(
    radiusX: Float,
    radiusY: Float,
    saturation: Float,
): RenderEffect {
    val safeRx = radiusX.coerceAtLeast(0.5f)
    val safeRy = radiusY.coerceAtLeast(0.5f)
    val blurInput = if (saturation != 1f) {
        val matrix = ColorMatrix().apply { setSaturation(saturation) }
        AndroidRenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix))
    } else {
        null
    }
    val nativeEffect = if (blurInput != null) {
        AndroidRenderEffect.createBlurEffect(
            safeRx,
            safeRy,
            blurInput,
            Shader.TileMode.CLAMP,
        )
    } else {
        AndroidRenderEffect.createBlurEffect(
            safeRx,
            safeRy,
            Shader.TileMode.CLAMP,
        )
    }
    return nativeEffect.asComposeRenderEffect()
}

/**
 * Renders an iOS-style frosted glass surface behind [content] by sampling an expanded region
 * around this composable from [state] at downsampled resolution, applying GPU blur + vibrance
 * saturation boost, subtle micro-noise grain, translucent tint, specular border, and elevation.
 */
@Composable
fun CoreBlurBackdrop(
    shape: Shape,
    modifier: Modifier = Modifier,
    state: CoreBlurState? = LocalCoreBlurState.current,
    style: CoreBlurStyle = CoreBlurDefaults.iosDarkGlass(),
    fallbackBackground: Color = Color.Unspecified,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val density = LocalDensity.current
    val supportsNativeBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val blurActive = supportsNativeBlur && (state != null) && state.isEnabled

    val blurRevealAlpha by animateFloatAsState(
        targetValue = if (blurActive) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "CoreBlurRevealAlpha",
    )

    var selfCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val downsample = style.downsampleFactor.coerceIn(0.25f, 1f)
    val upscale = 1f / downsample
    val blurRadiusPx = with(density) { style.blurRadius.toPx() }
    val padInt = (blurRadiusPx * 1.35f).roundToInt().coerceAtLeast(1)

    val cachedRenderEffect = if (supportsNativeBlur) {
        remember(blurRadiusPx, downsample, style.saturation) {
            val scaledRadius = blurRadiusPx * downsample
            buildIosBlurRenderEffect(
                radiusX = scaledRadius,
                radiusY = scaledRadius,
                saturation = style.saturation,
            )
        }
    } else {
        null
    }

    val activeTint = lerp(style.fallbackTint, style.tint, blurRevealAlpha)
    val rimBrush = remember(style.borderColorTop, style.borderColorBottom) {
        Brush.verticalGradient(
            0.0f to style.borderColorTop,
            1.0f to style.borderColorBottom,
        )
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                selfCoordinates = coords
            }
            .graphicsLayer {
                shadowElevation = style.shadowElevation.toPx()
                this.shape = shape
                clip = true
            }
    ) {
        if (supportsNativeBlur && (state != null) && (blurRevealAlpha > 0.01f)) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .then(
                        DownsampledBackdropElement(
                            padPx = padInt,
                            downsample = downsample,
                        )
                    )
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = upscale
                        scaleY = upscale
                        alpha = blurRevealAlpha
                        renderEffect = cachedRenderEffect
                    }
                    .drawWithContent {
                        state.readDrawInvalidation()
                        if (fallbackBackground != Color.Unspecified) {
                            drawRect(fallbackBackground)
                        }
                        val src = state.sourceCoordinates?.takeIf { it.isAttached }
                        val self = selfCoordinates?.takeIf { it.isAttached }
                        val offsetInSource = if ((src != null) && (self != null)) {
                            src.localPositionOf(self, Offset.Zero)
                        } else {
                            Offset.Zero
                        }
                        scale(
                            scaleX = downsample,
                            scaleY = downsample,
                            pivot = Offset.Zero,
                        ) {
                            translate(
                                left = -offsetInSource.x + padInt.toFloat(),
                                top = -offsetInSource.y + padInt.toFloat(),
                            ) {
                                drawLayer(state.sourceLayer)
                            }
                        }
                    }
            )
        }

        Box(
            modifier = Modifier
                .matchParentSize()
                .background(activeTint)
                .drawBehind {
                    if (style.noiseAlpha > 0f) {
                        drawRect(
                            brush = FrostedNoisePattern.brush,
                            alpha = style.noiseAlpha,
                        )
                    }
                }
        )

        content()

        if ((style.borderWidth > 0.dp) && (style.borderAlpha > 0.01f)) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawWithContent {
                        val outline = shape.createOutline(size, layoutDirection, this)
                        drawOutline(
                            outline = outline,
                            brush = rimBrush,
                            alpha = style.borderAlpha,
                            style = Stroke(width = (style.borderWidth * 1.5f).toPx()),
                        )
                    }
            )
        }
    }
}

@Stable
internal class CoreBlurOverlayEntry(
    val id: Any,
    locals: CompositionLocalContext,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    var locals by mutableStateOf(locals)
    var onDismiss by mutableStateOf(onDismiss)
    var content by mutableStateOf(content)
}

@Stable
class CoreBlurOverlayHostState internal constructor() {
    internal val entries = mutableStateListOf<CoreBlurOverlayEntry>()

    var hostCoordinates by mutableStateOf<LayoutCoordinates?>(null)
        internal set

    val hasActiveEntries: Boolean
        get() = entries.isNotEmpty()

    fun upsertOverlay(
        id: Any,
        locals: CompositionLocalContext,
        onDismiss: () -> Unit,
        content: @Composable () -> Unit,
    ) {
        val existing = entries.firstOrNull { it.id == id }
        if (existing != null) {
            existing.locals = locals
            existing.onDismiss = onDismiss
            existing.content = content
        } else {
            entries.add(
                CoreBlurOverlayEntry(
                    id = id,
                    locals = locals,
                    onDismiss = onDismiss,
                    content = content,
                )
            )
        }
    }

    fun removeOverlay(id: Any) {
        entries.removeAll { it.id == id }
    }

    fun dismissTop() {
        entries.lastOrNull()?.onDismiss?.invoke()
    }
}

val LocalCoreBlurOverlayHost = staticCompositionLocalOf<CoreBlurOverlayHostState?> { null }

/**
 * Hosts overlays (such as glass dropdown menus) in the same window as [content] so
 * [CoreBlurBackdrop] can sample live screen content across every screen without cross-window issues.
 */
@Composable
fun CoreBlurOverlayHost(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val hostState = remember { CoreBlurOverlayHostState() }
    val blurState = rememberCoreBlurState(enabled = hostState.hasActiveEntries)

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { hostState.hostCoordinates = it }
    ) {
        CompositionLocalProvider(LocalCoreBlurOverlayHost provides hostState) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .coreBlurSource(blurState)
            ) {
                content()
            }
        }

        if (hostState.hasActiveEntries) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(hostState) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            hostState.dismissTop()
                        }
                    }
            )
            hostState.entries.forEach { entry ->
                key(entry.id) {
                    CompositionLocalProvider(entry.locals) {
                        CompositionLocalProvider(LocalCoreBlurState provides blurState) {
                            entry.content()
                        }
                    }
                }
            }
        }
    }
}

/**
 * Measures the backdrop layer at padded, downsampled dimensions while reporting zero intrinsic size
 * so `matchParentSize` usage inside `IntrinsicSize` containers never measures with unbounded sizes.
 */
private data class DownsampledBackdropElement(
    val padPx: Int,
    val downsample: Float,
) : ModifierNodeElement<DownsampledBackdropNode>() {
    override fun create(): DownsampledBackdropNode =
        DownsampledBackdropNode(padPx = padPx, downsample = downsample)

    override fun update(node: DownsampledBackdropNode) {
        if ((node.padPx != padPx) || (node.downsample != downsample)) {
            node.padPx = padPx
            node.downsample = downsample
            node.invalidateMeasurement()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "downsampledExpandedBackdrop"
        properties["padPx"] = padPx
        properties["downsample"] = downsample
    }
}

private class DownsampledBackdropNode(
    var padPx: Int,
    var downsample: Float,
) : LayoutModifierNode, Modifier.Node() {
    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val w = if (constraints.hasBoundedWidth) {
            constraints.maxWidth.coerceAtLeast(1)
        } else {
            constraints.minWidth.coerceAtLeast(1)
        }
        val h = if (constraints.hasBoundedHeight) {
            constraints.maxHeight.coerceAtLeast(1)
        } else {
            constraints.minHeight.coerceAtLeast(1)
        }
        val paddedW = w + (padPx * 2)
        val paddedH = h + (padPx * 2)
        val scaledW = ceil(paddedW * downsample).toInt().coerceAtLeast(1)
        val scaledH = ceil(paddedH * downsample).toInt().coerceAtLeast(1)
        val placeable = measurable.measure(Constraints.fixed(scaledW, scaledH))
        return layout(w, h) {
            placeable.placeRelative(-padPx, -padPx)
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(
        measurable: IntrinsicMeasurable,
        height: Int,
    ): Int = 0

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(
        measurable: IntrinsicMeasurable,
        height: Int,
    ): Int = 0

    override fun IntrinsicMeasureScope.minIntrinsicHeight(
        measurable: IntrinsicMeasurable,
        width: Int,
    ): Int = 0

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(
        measurable: IntrinsicMeasurable,
        width: Int,
    ): Int = 0
}
