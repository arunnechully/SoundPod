package com.github.core.visuals

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.core.graphics.createBitmap
import com.github.core.ui.ColorPalette
import com.github.core.ui.DarkGlassTintColor
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import android.graphics.RenderEffect as AndroidRenderEffect

private val BlurRevealTweenSpec = tween<Float>(durationMillis = 180)
private const val MIN_EFFECT_EPSILON = 0.01f
private const val SATURATION_EPSILON = 0.001f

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
    private const val GLASS_SATURATION = 1.65f
    private const val DARK_NOISE_ALPHA = 0.025f
    private const val LIGHT_NOISE_ALPHA = 0.020f
    private const val OVER_MEDIA_NOISE_ALPHA = 0.028f

    fun iosDarkGlass(
        tintAlpha: Float = 0.24f,
        blurRadius: Dp = 24.dp,
        shadowElevation: Dp = 6.dp,
        borderAlpha: Float = 1f,
    ): CoreBlurStyle = CoreBlurStyle(
        blurRadius = blurRadius,
        tint = DarkGlassTintColor.copy(alpha = tintAlpha),
        fallbackTint = DarkGlassTintColor.copy(alpha = (tintAlpha + 0.20f).coerceAtMost(0.88f)),
        saturation = GLASS_SATURATION,
        noiseAlpha = OVER_MEDIA_NOISE_ALPHA,
        borderColorTop = Color.White.copy(alpha = 0.38f),
        borderColorBottom = Color.White.copy(alpha = 0.08f),
        borderAlpha = borderAlpha,
        shadowElevation = shadowElevation,
    )

    fun topBarGlass(
        colorPalette: ColorPalette,
        blurRadius: Dp = 24.dp,
    ): CoreBlurStyle = CoreBlurStyle(
        blurRadius = blurRadius,
        tint = colorPalette.mainBackground.copy(
            alpha = if (colorPalette.isDark) 0.44f else 0.56f,
        ),
        fallbackTint = colorPalette.mainBackground.copy(
            alpha = if (colorPalette.isDark) 0.86f else 0.90f,
        ),
        saturation = GLASS_SATURATION,
        noiseAlpha = if (colorPalette.isDark) DARK_NOISE_ALPHA else LIGHT_NOISE_ALPHA,
        borderAlpha = 0f,
        borderWidth = 0.dp,
        shadowElevation = 0.dp,
        downsampleFactor = 0.5f,
    )

    fun adaptiveGlassButton(
        colorPalette: ColorPalette,
        darkGlassFraction: Float,
        blurRadius: Dp = 24.dp,
        shadowElevation: Dp = 6.dp,
    ): CoreBlurStyle {
        val darkStyle = iosDarkGlass(
            tintAlpha = 0.24f,
            blurRadius = blurRadius,
            shadowElevation = shadowElevation,
            borderAlpha = 1f,
        )
        if (colorPalette.isDark) return darkStyle

        val t = darkGlassFraction.coerceIn(0f, 1f)
        if (t >= 1f) return darkStyle

        val lightStyle = CoreBlurStyle(
            blurRadius = blurRadius,
            tint = colorPalette.mainBackground.copy(alpha = 0.72f),
            fallbackTint = colorPalette.mainBackground.copy(alpha = 0.92f),
            saturation = GLASS_SATURATION,
            noiseAlpha = LIGHT_NOISE_ALPHA,
            borderColorTop = Color.White.copy(alpha = 0.85f),
            borderColorBottom = Color.Black.copy(alpha = 0.10f),
            borderAlpha = 1f,
            borderWidth = 0.8.dp,
            shadowElevation = 4.dp,
            downsampleFactor = 0.5f,
        )
        if (t <= 0f) return lightStyle
        return lerpStyle(lightStyle, darkStyle, t)
    }

    fun menuGlass(
        colorPalette: ColorPalette,
        shadowElevation: Dp = 8.dp,
        darkGlassFraction: Float = 0f,
    ): CoreBlurStyle {
        if (colorPalette.isDark) {
            return CoreBlurStyle(
                blurRadius = 26.dp,
                tint = colorPalette.mainBackground.copy(alpha = 0.44f),
                fallbackTint = colorPalette.mainBackground.copy(alpha = 0.86f),
                saturation = GLASS_SATURATION,
                noiseAlpha = DARK_NOISE_ALPHA,
                borderColorTop = Color.White.copy(alpha = 0.28f),
                borderColorBottom = Color.White.copy(alpha = 0.08f),
                borderAlpha = 1f,
                borderWidth = 0.8.dp,
                shadowElevation = shadowElevation,
                downsampleFactor = 0.5f,
            )
        }

        val t = darkGlassFraction.coerceIn(0f, 1f)
        if (t >= 1f) {
            return iosDarkGlass(
                tintAlpha = 0.36f,
                blurRadius = 26.dp,
                shadowElevation = shadowElevation,
                borderAlpha = 1f,
            )
        }

        val lightStyle = CoreBlurStyle(
            blurRadius = 26.dp,
            tint = colorPalette.mainBackground.copy(alpha = 0.85f),
            fallbackTint = colorPalette.mainBackground.copy(alpha = 0.96f),
            saturation = GLASS_SATURATION,
            noiseAlpha = LIGHT_NOISE_ALPHA,
            borderColorTop = Color.White.copy(alpha = 0.75f),
            borderColorBottom = Color.Black.copy(alpha = 0.10f),
            borderAlpha = 0.90f,
            borderWidth = 0.8.dp,
            shadowElevation = shadowElevation,
            downsampleFactor = 0.5f,
        )
        if (t <= 0f) return lightStyle

        val overMediaDarkStyle = iosDarkGlass(
            tintAlpha = 0.36f,
            blurRadius = 26.dp,
            shadowElevation = shadowElevation,
            borderAlpha = 1f,
        )
        return lerpStyle(lightStyle, overMediaDarkStyle, t)
    }

    fun menuFallbackColor(
        colorPalette: ColorPalette,
        darkGlassFraction: Float = 0f,
    ): Color {
        if (colorPalette.isDark) return colorPalette.mainBackground
        val t = darkGlassFraction.coerceIn(0f, 1f)
        if (t <= 0f) return colorPalette.mainBackground
        if (t >= 1f) return DarkGlassTintColor
        return lerp(colorPalette.mainBackground, DarkGlassTintColor, t)
    }

    fun lerpStyle(start: CoreBlurStyle, stop: CoreBlurStyle, fraction: Float): CoreBlurStyle {
        if (start == stop) return start
        val t = fraction.coerceIn(0f, 1f)
        if (t == 0f) return start
        if (t == 1f) return stop

        return CoreBlurStyle(
            blurRadius = if (start.blurRadius == stop.blurRadius) {
                start.blurRadius
            } else {
                androidx.compose.ui.unit.lerp(start.blurRadius, stop.blurRadius, t)
            },
            tint = if (start.tint == stop.tint) start.tint else lerp(start.tint, stop.tint, t),
            fallbackTint = if (start.fallbackTint == stop.fallbackTint) {
                start.fallbackTint
            } else {
                lerp(start.fallbackTint, stop.fallbackTint, t)
            },
            saturation = if (start.saturation == stop.saturation) {
                start.saturation
            } else {
                lerp(start.saturation, stop.saturation, t)
            },
            noiseAlpha = if (start.noiseAlpha == stop.noiseAlpha) {
                start.noiseAlpha
            } else {
                lerp(start.noiseAlpha, stop.noiseAlpha, t)
            },
            borderColorTop = if (start.borderColorTop == stop.borderColorTop) {
                start.borderColorTop
            } else {
                lerp(start.borderColorTop, stop.borderColorTop, t)
            },
            borderColorBottom = if (start.borderColorBottom == stop.borderColorBottom) {
                start.borderColorBottom
            } else {
                lerp(start.borderColorBottom, stop.borderColorBottom, t)
            },
            borderAlpha = if (start.borderAlpha == stop.borderAlpha) {
                start.borderAlpha
            } else {
                lerp(start.borderAlpha, stop.borderAlpha, t)
            },
            borderWidth = if (start.borderWidth == stop.borderWidth) {
                start.borderWidth
            } else {
                androidx.compose.ui.unit.lerp(start.borderWidth, stop.borderWidth, t)
            },
            shadowElevation = if (start.shadowElevation == stop.shadowElevation) {
                start.shadowElevation
            } else {
                androidx.compose.ui.unit.lerp(start.shadowElevation, stop.shadowElevation, t)
            },
            downsampleFactor = if (start.downsampleFactor == stop.downsampleFactor) {
                start.downsampleFactor
            } else {
                lerp(start.downsampleFactor, stop.downsampleFactor, t)
            },
        )
    }
}

@Stable
class CoreBlurState internal constructor(
    val sourceLayer: GraphicsLayer,
    isEnabled: Boolean = true,
    internal var drawInvalidationReader: (() -> Unit)? = null,
) {
    var sourceCoordinates by mutableStateOf<LayoutCoordinates?>(null)
        internal set

    var isEnabled by mutableStateOf(isEnabled)

    internal var recordVersion: Int = 0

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
    val state = remember(sourceLayer) {
        CoreBlurState(
            sourceLayer = sourceLayer,
            isEnabled = enabled,
            drawInvalidationReader = drawInvalidationReader,
        )
    }
    if (state.isEnabled != enabled) {
        state.isEnabled = enabled
    }
    if (state.drawInvalidationReader !== drawInvalidationReader) {
        state.drawInvalidationReader = drawInvalidationReader
    }
    return state
}
fun Modifier.coreBlurSource(state: CoreBlurState): Modifier =
    this.then(CoreBlurSourceElement(state))

private data class CoreBlurSourceElement(
    val state: CoreBlurState,
) : ModifierNodeElement<CoreBlurSourceNode>() {
    override fun create(): CoreBlurSourceNode = CoreBlurSourceNode(state)

    override fun update(node: CoreBlurSourceNode) {
        node.updateState(state)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "coreBlurSource"
        properties["state"] = state
    }
}

private class CoreBlurSourceNode(
    private var state: CoreBlurState,
) : DrawModifierNode, GlobalPositionAwareModifierNode, Modifier.Node() {
    override val shouldAutoInvalidate: Boolean = false
    private var lastCoordinates: LayoutCoordinates? = null

    fun updateState(newState: CoreBlurState) {
        if (state !== newState) {
            val coords = lastCoordinates
            if ((coords != null) && (state.sourceCoordinates === coords)) {
                state.sourceCoordinates = null
            }
            state = newState
            if ((coords != null) && coords.isAttached && (newState.sourceCoordinates !== coords)) {
                newState.sourceCoordinates = coords
            }
            invalidateDraw()
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        lastCoordinates = coordinates
        if (state.sourceCoordinates !== coordinates) {
            state.sourceCoordinates = coordinates
        }
    }

    override fun ContentDrawScope.draw() {
        if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) && state.isEnabled &&
            (size.width >= 1f) && (size.height >= 1f)
        ) {
            val sourceLayer = state.sourceLayer
            sourceLayer.record {
                this@draw.drawContent()
            }
            state.recordVersion++
            drawLayer(sourceLayer)
        } else {
            drawContent()
        }
    }

    override fun onDetach() {
        val coords = lastCoordinates
        if ((coords != null) && (state.sourceCoordinates === coords)) {
            state.sourceCoordinates = null
        }
        lastCoordinates = null
    }
}

private object FrostedNoisePattern {
    private const val SIZE = 64

    val brush: ShaderBrush = run {
        val pixels = IntArray(SIZE * SIZE)
        var seed = 0x5DEECE66DL
        for (i in pixels.indices) {
            seed = (seed * 0x5DEECE66DL + 0xBL) and 0xFFFFFFFFFFFFL
            val lum = ((seed ushr 24) and 0xFFL).toInt()
            val alpha = if ((lum and 1) == 0) 0xFF else 0xC8
            pixels[i] = (alpha shl 24) or (lum shl 16) or (lum shl 8) or lum
        }
        val bitmap = createBitmap(SIZE, SIZE).apply {
            setPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        }.asImageBitmap()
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
    colorFilter: ColorMatrixColorFilter?,
): RenderEffect {
    val blurInput = colorFilter?.let { AndroidRenderEffect.createColorFilterEffect(it) }
    val nativeEffect = when {
        (radiusX > 0f) && (radiusY > 0f) && (blurInput != null) -> {
            AndroidRenderEffect.createBlurEffect(
                radiusX,
                radiusY,
                blurInput,
                Shader.TileMode.CLAMP,
            )
        }

        (radiusX > 0f) && (radiusY > 0f) -> {
            AndroidRenderEffect.createBlurEffect(
                radiusX,
                radiusY,
                Shader.TileMode.CLAMP,
            )
        }

        else -> requireNotNull(blurInput)
    }
    return nativeEffect.asComposeRenderEffect()
}

private fun computeOffsetInSource(
    state: CoreBlurState,
    self: LayoutCoordinates?,
): Offset {
    val src = state.sourceCoordinates?.takeIf { it.isAttached }
    val selfAttached = self?.takeIf { it.isAttached }
    return if ((src != null) && (selfAttached != null)) {
        src.localPositionOf(selfAttached, Offset.Zero)
    } else {
        Offset.Zero
    }
}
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
    val hasBlurState = supportsNativeBlur && (state != null)

    val blurLayer: GraphicsLayer?
    val blurRevealAlphaState: State<Float>?
    val downsample: Float
    val upscale: Float
    val padInt: Int
    val cachedRenderEffect: RenderEffect?

    if (hasBlurState) {
        blurLayer = rememberGraphicsLayer()
        blurRevealAlphaState = animateFloatAsState(
            targetValue = if (state.isEnabled) 1f else 0f,
            animationSpec = BlurRevealTweenSpec,
            label = "CoreBlurRevealAlpha",
        )
        val blurRadiusPx = with(density) { style.blurRadius.toPx() }.coerceAtLeast(0f)
        val hasBlur = blurRadiusPx >= MIN_EFFECT_EPSILON
        downsample = if (hasBlur) style.downsampleFactor.coerceIn(0.25f, 1f) else 1f
        upscale = 1f / downsample
        val quantizedScaledRadiusPx = if (hasBlur) {
            ((blurRadiusPx * downsample * 4f).roundToInt() * 0.25f).coerceAtLeast(0.5f)
        } else {
            0f
        }
        padInt = if (hasBlur) (blurRadiusPx * 1.35f).roundToInt().coerceAtLeast(1) else 0
        val needsSaturation = abs(style.saturation - 1f) > SATURATION_EPSILON
        val cachedColorFilter = if (needsSaturation) {
            remember(style.saturation) {
                val matrix = ColorMatrix().apply { setSaturation(style.saturation) }
                ColorMatrixColorFilter(matrix)
            }
        } else {
            null
        }
        cachedRenderEffect = if ((quantizedScaledRadiusPx > 0f) || (cachedColorFilter != null)) {
            remember(quantizedScaledRadiusPx, cachedColorFilter) {
                buildIosBlurRenderEffect(
                    radiusX = quantizedScaledRadiusPx,
                    radiusY = quantizedScaledRadiusPx,
                    colorFilter = cachedColorFilter,
                )
            }
        } else {
            null
        }
    } else {
        blurLayer = null
        blurRevealAlphaState = null
        downsample = 1f
        upscale = 1f
        padInt = 0
        cachedRenderEffect = null
    }

    val shadowElevationPx = with(density) { style.shadowElevation.toPx() }
    val drawBorder = (style.borderWidth > 0.dp) && (style.borderAlpha > MIN_EFFECT_EPSILON) &&
            ((style.borderColorTop.alpha > 0f) || (style.borderColorBottom.alpha > 0f))
    val hasBorderGradient = drawBorder && (style.borderColorTop != style.borderColorBottom)
    val rimBrush = if (hasBorderGradient) {
        remember(style.borderColorTop, style.borderColorBottom) {
            Brush.verticalGradient(
                0.0f to style.borderColorTop,
                1.0f to style.borderColorBottom,
            )
        }
    } else {
        null
    }
    val borderStroke = if (drawBorder) {
        val strokeWidthPx = with(density) { (style.borderWidth * 1.5f).toPx() }
        remember(strokeWidthPx) { Stroke(width = strokeWidthPx) }
    } else {
        null
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                shadowElevation = shadowElevationPx
                this.shape = shape
                clip = true
            }
            .then(
                CoreBlurBackdropElement(
                    state = state,
                    blurLayer = blurLayer,
                    blurRevealAlphaState = blurRevealAlphaState,
                    tint = style.tint,
                    fallbackTint = style.fallbackTint,
                    noiseAlpha = style.noiseAlpha,
                    borderAlpha = style.borderAlpha,
                    borderColor = style.borderColorTop,
                    fallbackBackground = fallbackBackground,
                    shape = shape,
                    renderEffect = cachedRenderEffect,
                    rimBrush = rimBrush,
                    borderStroke = borderStroke,
                    downsample = downsample,
                    upscale = upscale,
                    padPx = padInt,
                    drawBorder = drawBorder,
                )
            ),
        content = content,
    )
}

private data class CoreBlurBackdropElement(
    val state: CoreBlurState?,
    val blurLayer: GraphicsLayer?,
    val blurRevealAlphaState: State<Float>?,
    val tint: Color,
    val fallbackTint: Color,
    val noiseAlpha: Float,
    val borderAlpha: Float,
    val borderColor: Color,
    val fallbackBackground: Color,
    val shape: Shape,
    val renderEffect: RenderEffect?,
    val rimBrush: Brush?,
    val borderStroke: Stroke?,
    val downsample: Float,
    val upscale: Float,
    val padPx: Int,
    val drawBorder: Boolean,
) : ModifierNodeElement<CoreBlurBackdropNode>() {
    override fun create(): CoreBlurBackdropNode = CoreBlurBackdropNode(
        state = state,
        blurLayer = blurLayer,
        blurRevealAlphaState = blurRevealAlphaState,
        tint = tint,
        fallbackTint = fallbackTint,
        noiseAlpha = noiseAlpha,
        borderAlpha = borderAlpha,
        borderColor = borderColor,
        fallbackBackground = fallbackBackground,
        shape = shape,
        renderEffect = renderEffect,
        rimBrush = rimBrush,
        borderStroke = borderStroke,
        downsample = downsample,
        upscale = upscale,
        padPx = padPx,
        drawBorder = drawBorder,
    )

    override fun update(node: CoreBlurBackdropNode) {
        node.update(
            state = state,
            blurLayer = blurLayer,
            blurRevealAlphaState = blurRevealAlphaState,
            tint = tint,
            fallbackTint = fallbackTint,
            noiseAlpha = noiseAlpha,
            borderAlpha = borderAlpha,
            borderColor = borderColor,
            fallbackBackground = fallbackBackground,
            shape = shape,
            renderEffect = renderEffect,
            rimBrush = rimBrush,
            borderStroke = borderStroke,
            downsample = downsample,
            upscale = upscale,
            padPx = padPx,
            drawBorder = drawBorder,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "coreBlurBackdrop"
        properties["downsample"] = downsample
        properties["padPx"] = padPx
        properties["drawBorder"] = drawBorder
    }
}

private class CoreBlurBackdropNode(
    private var state: CoreBlurState?,
    private var blurLayer: GraphicsLayer?,
    private var blurRevealAlphaState: State<Float>?,
    private var tint: Color,
    private var fallbackTint: Color,
    private var noiseAlpha: Float,
    private var borderAlpha: Float,
    private var borderColor: Color,
    private var fallbackBackground: Color,
    private var shape: Shape,
    private var renderEffect: RenderEffect?,
    private var rimBrush: Brush?,
    private var borderStroke: Stroke?,
    private var downsample: Float,
    private var upscale: Float,
    private var padPx: Int,
    private var drawBorder: Boolean,
) : DrawModifierNode, GlobalPositionAwareModifierNode, Modifier.Node() {
    override val shouldAutoInvalidate: Boolean = false

    private var selfCoordinates: LayoutCoordinates? = null
    private var lastOffsetInSource: Offset = Offset.Unspecified
    private var recordedSourceLayer: GraphicsLayer? = null
    private var recordedSourceVersion: Int = 0
    private var recordedScaledW: Int = 0
    private var recordedScaledH: Int = 0
    private var recordedOffsetX: Float = Float.NaN
    private var recordedOffsetY: Float = Float.NaN
    private var recordedDownsample: Float = Float.NaN
    private var recordedPadPx: Float = Float.NaN
    private var recordedFallbackColor: Color = Color.Unspecified

    private val recordBlock: DrawScope.() -> Unit = {
        if (recordedFallbackColor != Color.Unspecified) {
            drawRect(color = recordedFallbackColor)
        }
        val source = recordedSourceLayer
        if ((source != null) && !source.isReleased) {
            scale(
                scaleX = recordedDownsample,
                scaleY = recordedDownsample,
                pivot = Offset.Zero,
            ) {
                translate(
                    left = -recordedOffsetX + recordedPadPx,
                    top = -recordedOffsetY + recordedPadPx,
                ) {
                    drawLayer(source)
                }
            }
        }
    }

    fun update(
        state: CoreBlurState?,
        blurLayer: GraphicsLayer?,
        blurRevealAlphaState: State<Float>?,
        tint: Color,
        fallbackTint: Color,
        noiseAlpha: Float,
        borderAlpha: Float,
        borderColor: Color,
        fallbackBackground: Color,
        shape: Shape,
        renderEffect: RenderEffect?,
        rimBrush: Brush?,
        borderStroke: Stroke?,
        downsample: Float,
        upscale: Float,
        padPx: Int,
        drawBorder: Boolean,
    ) {
        var dirty = false
        if (this.state !== state) {
            this.state = state
            recordedSourceLayer = null
            lastOffsetInSource = Offset.Unspecified
            dirty = true
        }
        if (this.blurLayer !== blurLayer) {
            this.blurLayer = blurLayer
            recordedSourceLayer = null
            dirty = true
        }
        if (this.blurRevealAlphaState !== blurRevealAlphaState) {
            this.blurRevealAlphaState = blurRevealAlphaState
            dirty = true
        }
        if (
            (this.tint != tint) ||
            (this.fallbackTint != fallbackTint) ||
            (this.noiseAlpha != noiseAlpha) ||
            (this.borderAlpha != borderAlpha) ||
            (this.borderColor != borderColor) ||
            (this.fallbackBackground != fallbackBackground) ||
            (this.shape != shape) ||
            (this.renderEffect != renderEffect) ||
            (this.rimBrush != rimBrush) ||
            (this.borderStroke != borderStroke) ||
            (this.downsample != downsample) ||
            (this.upscale != upscale) ||
            (this.padPx != padPx) ||
            (this.drawBorder != drawBorder)
        ) {
            this.tint = tint
            this.fallbackTint = fallbackTint
            this.noiseAlpha = noiseAlpha
            this.borderAlpha = borderAlpha
            this.borderColor = borderColor
            this.fallbackBackground = fallbackBackground
            this.shape = shape
            this.renderEffect = renderEffect
            this.rimBrush = rimBrush
            this.borderStroke = borderStroke
            this.downsample = downsample
            this.upscale = upscale
            this.padPx = padPx
            this.drawBorder = drawBorder
            dirty = true
        }
        if (dirty) {
            invalidateDraw()
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        selfCoordinates = coordinates
        val blurState = state ?: return
        val newOffset = computeOffsetInSource(blurState, coordinates)
        if (newOffset != lastOffsetInSource) {
            lastOffsetInSource = newOffset
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        val activeState = state
        val activeBlurLayer = blurLayer
        val revealAlpha = if ((activeState != null) && (activeBlurLayer != null)) {
            blurRevealAlphaState?.value ?: 0f
        } else {
            0f
        }

        if (
            (activeState != null) &&
            (activeBlurLayer != null) &&
            (revealAlpha > MIN_EFFECT_EPSILON) &&
            (size.width >= 1f) &&
            (size.height >= 1f)
        ) {
            activeState.readDrawInvalidation()
            val offsetInSource = computeOffsetInSource(activeState, selfCoordinates)
            lastOffsetInSource = offsetInSource
            val sourceLayer = activeState.sourceLayer

            if ((renderEffect == null) && (downsample == 1f) && (padPx == 0) && (revealAlpha >= 1f)) {
                if (fallbackBackground != Color.Unspecified) {
                    drawRect(color = fallbackBackground)
                }
                if (!sourceLayer.isReleased) {
                    translate(left = -offsetInSource.x, top = -offsetInSource.y) {
                        drawLayer(sourceLayer)
                    }
                }
            } else {
                val padPxFloat = padPx.toFloat()
                val paddedW = size.width + (padPx * 2)
                val paddedH = size.height + (padPx * 2)
                val scaledW = ceil(paddedW * downsample).toInt().coerceAtLeast(1)
                val scaledH = ceil(paddedH * downsample).toInt().coerceAtLeast(1)
                val sourceVersion = activeState.recordVersion

                activeBlurLayer.clip = true
                activeBlurLayer.renderEffect = renderEffect
                activeBlurLayer.pivotOffset = Offset.Zero
                activeBlurLayer.scaleX = upscale
                activeBlurLayer.scaleY = upscale
                activeBlurLayer.translationX = -padPxFloat
                activeBlurLayer.translationY = -padPxFloat
                activeBlurLayer.alpha = revealAlpha

                val needsRecord = (recordedSourceLayer !== sourceLayer) ||
                        (recordedSourceVersion != sourceVersion) ||
                        (recordedScaledW != scaledW) ||
                        (recordedScaledH != scaledH) ||
                        (recordedOffsetX != offsetInSource.x) ||
                        (recordedOffsetY != offsetInSource.y) ||
                        (recordedDownsample != downsample) ||
                        (recordedPadPx != padPxFloat) ||
                        (recordedFallbackColor != fallbackBackground)

                if (needsRecord) {
                    recordedSourceLayer = sourceLayer
                    recordedSourceVersion = sourceVersion
                    recordedScaledW = scaledW
                    recordedScaledH = scaledH
                    recordedOffsetX = offsetInSource.x
                    recordedOffsetY = offsetInSource.y
                    recordedDownsample = downsample
                    recordedPadPx = padPxFloat
                    recordedFallbackColor = fallbackBackground
                    activeBlurLayer.record(
                        size = IntSize(scaledW, scaledH),
                        block = recordBlock,
                    )
                }
                drawLayer(activeBlurLayer)
            }
        }

        val activeTint = when {
            revealAlpha >= 1f -> tint
            revealAlpha <= 0f -> fallbackTint
            else -> lerp(fallbackTint, tint, revealAlpha)
        }
        if (activeTint.alpha > 0f) {
            drawRect(color = activeTint)
        }

        if (noiseAlpha > 0f) {
            drawRect(
                brush = FrostedNoisePattern.brush,
                alpha = noiseAlpha,
            )
        }

        drawContent()

        if (drawBorder) {
            val stroke = borderStroke
            if (stroke != null) {
                val brush = rimBrush
                if (shape === RectangleShape) {
                    if (brush != null) {
                        drawRect(brush = brush, alpha = borderAlpha, style = stroke)
                    } else {
                        drawRect(color = borderColor, alpha = borderAlpha, style = stroke)
                    }
                } else {
                    val outline = shape.createOutline(size, layoutDirection, this)
                    if (brush != null) {
                        drawOutline(
                            outline = outline,
                            brush = brush,
                            alpha = borderAlpha,
                            style = stroke,
                        )
                    } else {
                        drawOutline(
                            outline = outline,
                            color = borderColor,
                            alpha = borderAlpha,
                            style = stroke,
                        )
                    }
                }
            }
        }
    }

    override fun onDetach() {
        selfCoordinates = null
        recordedSourceLayer = null
        lastOffsetInSource = Offset.Unspecified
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
        for (i in entries.indices) {
            val existing = entries[i]
            if (existing.id == id) {
                if (existing.locals != locals) existing.locals = locals
                if (existing.onDismiss !== onDismiss) existing.onDismiss = onDismiss
                if (existing.content !== content) existing.content = content
                return
            }
        }
        entries.add(
            CoreBlurOverlayEntry(
                id = id,
                locals = locals,
                onDismiss = onDismiss,
                content = content,
            )
        )
    }

    fun removeOverlay(id: Any) {
        for (i in entries.lastIndex downTo 0) {
            if (entries[i].id == id) {
                entries.removeAt(i)
            }
        }
    }

    fun dismissTop() {
        if (entries.isNotEmpty()) {
            entries[entries.lastIndex].onDismiss()
        }
    }
}

val LocalCoreBlurOverlayHost = staticCompositionLocalOf<CoreBlurOverlayHostState?> { null }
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
            .onGloballyPositioned { coords ->
                if (hostState.hostCoordinates !== coords) {
                    hostState.hostCoordinates = coords
                }
            }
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
