package com.github.soundpod.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing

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




