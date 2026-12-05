@file:Suppress("SpellCheckingInspection")

package com.github.soundpod.ui.screens.home

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.Animation
import android.view.animation.AnimationUtils
import android.view.animation.PathInterpolator
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.Fragment
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.MainActivity
import com.github.soundpod.enums.AppThemeColor
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.ui.screens.favorites.FavoriteTracksScreen
import com.github.soundpod.ui.styling.AppTheme
import com.github.soundpod.utils.appTheme
import com.github.soundpod.utils.rememberPreference

class FavoritesTracksFragment : Fragment() {

    override fun onCreateAnimation(transit: Int, enter: Boolean, nextAnim: Int): Animation? {
        if (nextAnim == 0) {
            if (enter) {
                (activity as? MainActivity)?.isSearchOpen = true
            }
            return super.onCreateAnimation(transit, enter, nextAnim)
        }

        val animation = AnimationUtils.loadAnimation(requireContext(), nextAnim).apply {
            interpolator = PathInterpolator(0.2f, 0.0f, 0.0f, 1.0f)
        }
        animation.setAnimationListener(object : Animation.AnimationListener {
            override fun onAnimationStart(animation: Animation?) {
                view?.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                (activity as? MainActivity)?.isSearchOpen = enter
            }

            override fun onAnimationEnd(animation: Animation?) {
                view?.setLayerType(View.LAYER_TYPE_NONE, null)
            }

            override fun onAnimationRepeat(animation: Animation?) = Unit
        })
        return animation
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val mainActivity = activity as? MainActivity

                val appTheme by rememberPreference(appTheme, AppThemeColor.System)
                val darkTheme = when (appTheme) {
                    AppThemeColor.System -> isSystemInDarkTheme()
                    AppThemeColor.Dark -> true
                    AppThemeColor.Light -> false
                }

                AppTheme(
                    darkTheme = darkTheme,
                    usePureBlack = false,
                    useMaterialNeutral = false,
                ) {
                    CompositionLocalProvider(
                        LocalPlayerServiceBinder provides mainActivity?.binder,
                        LocalPlayerPadding provides (mainActivity?.playerBottomPadding ?: 0.dp),
                        LocalMenuState provides (mainActivity?.menuState ?: LocalMenuState.current)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.background,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            FavoriteTracksScreen(
                                onBackClick = {
                                    if (isAdded && !parentFragmentManager.isStateSaved) {
                                        parentFragmentManager.popBackStack()
                                    }
                                },
//                                onFavoriteTracksClick = {
//                                    mainActivity?.navigateToFavoriteTracksAction?.invoke()
//                                },
                                onGoToAlbum = { browseId ->
                                    mainActivity?.navigateToAlbumAction?.invoke(browseId)
                                },
                                onGoToArtist = { browseId ->
                                    mainActivity?.navigateToArtistAction?.invoke(browseId)
                                }
                            )

                            BackHandler(enabled = mainActivity?.isPlayerExpanded == true) {
                                mainActivity?.collapsePlayerAction?.invoke()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        postponeEnterTransition()
        view.doOnPreDraw {
            startPostponedEnterTransition()
        }
    }

    companion object {
        const val TAG = "favorites"
    }
}
