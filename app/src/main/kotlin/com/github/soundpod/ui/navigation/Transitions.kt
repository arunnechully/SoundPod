package com.github.soundpod.ui.navigation

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.view.View
import android.view.animation.PathInterpolator
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.fragment.app.Fragment
import com.github.soundpod.MainActivity

object Transitions {
    private val Easing = FastOutSlowInEasing
    private const val DURATION = 400

    fun enter(scope: AnimatedContentTransitionScope<*>): EnterTransition = scope.slideIntoContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.Left,
        animationSpec = tween(DURATION, easing = Easing)
    )

    fun exit(scope: AnimatedContentTransitionScope<*>): ExitTransition = scope.slideOutOfContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.Left,
        animationSpec = tween(DURATION, easing = Easing)
    )

    fun popEnter(scope: AnimatedContentTransitionScope<*>): EnterTransition = scope.slideIntoContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.Right,
        animationSpec = tween(DURATION, easing = Easing)
    )

    fun popExit(scope: AnimatedContentTransitionScope<*>): ExitTransition = scope.slideOutOfContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.Right,
        animationSpec = tween(DURATION, easing = Easing)
    )
}

fun Fragment.createSlideAnimator(
    enter: Boolean,
    nextAnim: Int,
    onEnterFinished: (() -> Unit)? = null
): Animator? {
    val mainActivity = activity as? MainActivity
    if (nextAnim == 0) {
        if (enter) {
            mainActivity?.searchTransitionProgress = 1f
            onEnterFinished?.invoke()
        } else if (parentFragmentManager.backStackEntryCount == 0) {
            mainActivity?.searchTransitionProgress = 0f
        }
        return null
    }

    val targetView = view
    val container = targetView?.parent as? View
    val width = (targetView?.width?.takeIf { it > 0 }
        ?: container?.width?.takeIf { it > 0 }
        ?: resources.displayMetrics.widthPixels).toFloat()

    val startX = if (enter) width else (targetView?.translationX ?: 0f)
    val endX = if (enter) 0f else width

    if (enter) {
        targetView?.translationX = width
    }

    return ObjectAnimator.ofFloat(targetView, View.TRANSLATION_X, startX, endX).apply {
        duration = if (enter) 450L else 420L
        interpolator = PathInterpolator(0.2f, 0.0f, 0.0f, 1.0f)
        addUpdateListener { anim ->
            container?.invalidate()
            val tx = anim.animatedValue as Float
            mainActivity?.searchTransitionProgress = (1f - (tx / width)).coerceIn(0f, 1f)
        }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                val finalTx = animatedValue as? Float ?: endX
                val finalProgress = (1f - (finalTx / width)).coerceIn(0f, 1f)
                mainActivity?.searchTransitionProgress = finalProgress
                container?.invalidate()
                if (enter && finalProgress >= 0.99f) {
                    onEnterFinished?.invoke()
                }
            }
        })
    }
}





