package com.github.soundpod.ui.components

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem as Material3DropdownMenuItem
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.github.core.ui.LocalAppearance

@Stable
class CustomDropdownMenuScope internal constructor(
    private val columnScope: ColumnScope,
    private val onDismissRequest: () -> Unit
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

@Composable
fun CustomDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    topPadding: Dp = 12.dp,
    endPadding: Dp = 12.dp,
    content: @Composable CustomDropdownMenuScope.() -> Unit
) {
    val (colorPalette) = LocalAppearance.current
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)

    val transitionState = remember { MutableTransitionState(false) }
    transitionState.targetState = expanded

    if (transitionState.currentState || transitionState.targetState) {
        val transition =
            rememberTransition(transitionState = transitionState, label = "PopupTransition")

        val scale by transition.animateFloat(
            transitionSpec = { tween(300, easing = LinearOutSlowInEasing) },
            label = "PopupScale"
        ) { if (it) 1f else 0.8f }

        val alpha by transition.animateFloat(
            transitionSpec = { tween(300, easing = LinearOutSlowInEasing) },
            label = "PopupAlpha"
        ) { if (it) 1f else 0f }
        val elevation by transition.animateDp(
            transitionSpec = { tween(300, easing = LinearOutSlowInEasing) },
            label = "PopupElevation"
        ) { if (it) 8.dp else 0.dp }

        val popupPositionProvider = remember {
            object : PopupPositionProvider {
                override fun calculatePosition(
                    anchorBounds: IntRect,
                    windowSize: IntSize,
                    layoutDirection: LayoutDirection,
                    popupContentSize: IntSize
                ): IntOffset {
                    return IntOffset(
                        x = anchorBounds.left,
                        y = anchorBounds.top
                    )
                }
            }
        }

        Popup(
            popupPositionProvider = popupPositionProvider,
            onDismissRequest = currentOnDismissRequest,
            properties = PopupProperties(focusable = true)
        ) {
            Box(
                modifier = Modifier
                    .padding(top = topPadding, end = endPadding)
            ) {
                Surface(
                    modifier = modifier
                        .width(IntrinsicSize.Max)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(1f, 0f)
                            scaleX = scale
                            scaleY = scale
                            this.alpha = alpha
                            shadowElevation = elevation.toPx()
                            shape = RoundedCornerShape(18.dp)
                            clip = false
                        },
                    color = colorPalette.boxColor,
                    shape = RoundedCornerShape(18.dp),
                    shadowElevation = 0.dp
                ) {
                    Column(modifier = Modifier) {
                        val scope = remember(this) {
                            CustomDropdownMenuScope(
                                columnScope = this,
                                onDismissRequest = { currentOnDismissRequest() }
                            )
                        }
                        scope.content()
                    }
                }
            }
        }
    }
}