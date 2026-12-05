@file:Suppress("SpellCheckingInspection")

package com.github.soundpod.ui.screens.search

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.Animation
import android.view.animation.AnimationUtils
import android.view.animation.PathInterpolator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.toRoute
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.MainActivity
import com.github.soundpod.SettingsActivity
import com.github.soundpod.enums.AppThemeColor
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.ui.navigation.Routes
import com.github.soundpod.ui.navigation.Transitions
import com.github.soundpod.ui.screens.album.AlbumScreen
import com.github.soundpod.ui.screens.artist.ArtistScreen
import com.github.soundpod.ui.screens.playlist.OnlinePlaylistScreen
import com.github.soundpod.ui.styling.AppTheme
import com.github.soundpod.utils.appTheme
import com.github.soundpod.utils.rememberPreference
import kotlin.reflect.KClass

class SearchFragment : Fragment() {

    private var isEnterAnimationFinished by mutableStateOf(false)

    override fun onCreateAnimation(transit: Int, enter: Boolean, nextAnim: Int): Animation? {
        if (nextAnim == 0) {
            if (enter) {
                isEnterAnimationFinished = true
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
                if (enter) {
                    isEnterAnimationFinished = true
                }
            }

            override fun onAnimationRepeat(animation: Animation?) = Unit
        })
        return animation
    }

    @UnstableApi
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val initialQuery = arguments?.getString(ARG_QUERY) ?: ""

        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val context = LocalContext.current
                val mainActivity = activity as? MainActivity
                val navController = rememberNavController()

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
                            val navigateToSettings = {
                                val settingsIntent = Intent(context, SettingsActivity::class.java)
                                context.startActivity(settingsIntent)
                            }

                            val closeSearch = {
                                if (isAdded && !parentFragmentManager.isStateSaved) {
                                    parentFragmentManager.popBackStack()
                                }
                            }

                            NavHost(
                                navController = navController,
                                startDestination = Routes.Search,
                                enterTransition = { Transitions.enter(this) },
                                exitTransition = { Transitions.exit(this) },
                                popEnterTransition = { Transitions.popEnter(this) },
                                popExitTransition = { Transitions.popExit(this) }
                            ) {
                                val navigateToAlbum = { browseId: String ->
                                    navController.navigate(route = Routes.Album(id = browseId)) {
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }

                                val navigateToArtist = { browseId: String ->
                                    navController.navigate(route = Routes.Artist(id = browseId)) {
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }

                                val navigateBackToSearch = {
                                    navController.popBackStack(route = Routes.Search, inclusive = false)
                                    Unit
                                }

                                val popDestination = {
                                    if (navController.currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) {
                                        navController.popBackStack()
                                    }
                                }

                                fun <T : Any> NavGraphBuilder.playerComposable(
                                    route: KClass<T>,
                                    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit
                                ) {
                                    composable(route = route) { navBackStackEntry ->
                                        content(navBackStackEntry)

                                        BackHandler(enabled = mainActivity?.isPlayerExpanded == true) {
                                            mainActivity?.collapsePlayerAction?.invoke()
                                        }
                                    }
                                }

                                playerComposable(route = Routes.Search::class) {
                                    NewSearchLayout(
                                        initialTextInput = initialQuery,
                                        focusWhenReady = isEnterAnimationFinished,
                                        navController = navController,
                                        onBack = closeSearch,
                                        onAlbumClick = navigateToAlbum,
                                        onArtistClick = navigateToArtist,
                                        onPlaylistClick = { browseId ->
                                            navController.navigate(route = Routes.Playlist(id = browseId))
                                        }
                                    )
                                }

                                composable(
                                    route = "${Routes.SearchResult}/{query}/{type}",
                                    arguments = listOf(
                                        navArgument("query") { type = NavType.StringType },
                                        navArgument("type") { type = NavType.StringType }
                                    )
                                ) { backStackEntry ->
                                    val query = backStackEntry.arguments?.getString("query") ?: ""
                                    val type = backStackEntry.arguments?.getString("type")

                                    SearchResult(
                                        navController = navController,
                                        query = query,
                                        resultType = type
                                    )

                                    BackHandler(enabled = mainActivity?.isPlayerExpanded == true) {
                                        mainActivity?.collapsePlayerAction?.invoke()
                                    }
                                }

                                playerComposable(route = Routes.Album::class) { navBackStackEntry ->
                                    val route: Routes.Album = navBackStackEntry.toRoute()

                                    AlbumScreen(
                                        browseId = route.id,
                                        onGoToArtist = navigateToArtist,
                                        onSearchClick = navigateBackToSearch,
                                        onSettingsClick = navigateToSettings,
                                        onBack = { navController.popBackStack() }
                                    )
                                }

                                playerComposable(route = Routes.Artist::class) { navBackStackEntry ->
                                    val route: Routes.Artist = navBackStackEntry.toRoute()

                                    ArtistScreen(
                                        browseId = route.id,
                                        onBack = { navController.popBackStack() },
                                        onSearchClick = navigateBackToSearch,
                                        onSettingsClick = navigateToSettings,
                                        onAlbumClick = navigateToAlbum,
                                        onArtistClick = navigateToArtist
                                    )
                                }

                                playerComposable(route = Routes.Playlist::class) { navBackStackEntry ->
                                    val route: Routes.Playlist = navBackStackEntry.toRoute()

                                    OnlinePlaylistScreen(
                                        browseId = route.id,
                                        onBack = popDestination,
                                        onGoToAlbum = navigateToAlbum,
                                        onGoToArtist = navigateToArtist
                                    )
                                }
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
        private const val ARG_QUERY = "QUERY"
        const val TAG = "search"
    }
}
