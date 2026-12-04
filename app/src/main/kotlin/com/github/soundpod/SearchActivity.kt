@file:Suppress("SpellCheckingInspection")

package com.github.soundpod

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.toRoute
import com.github.soundpod.enums.AppThemeColor
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.models.MenuState
import com.github.soundpod.service.PlayerService
import com.github.soundpod.ui.navigation.Routes
import com.github.soundpod.ui.navigation.SettingsDestinations
import com.github.soundpod.ui.navigation.Transitions
import com.github.soundpod.ui.screens.album.AlbumScreen
import com.github.soundpod.ui.screens.artist.ArtistScreen
import com.github.soundpod.ui.screens.player.SharedPlayer
import com.github.soundpod.ui.screens.playlist.OnlinePlaylistScreen
import com.github.soundpod.ui.screens.search.NewSearchLayout
import com.github.soundpod.ui.screens.search.SearchResult
import com.github.soundpod.ui.styling.AppTheme
import com.github.soundpod.utils.appTheme
import com.github.soundpod.utils.intent
import com.github.soundpod.utils.rememberPreference
import kotlinx.coroutines.launch
import kotlin.reflect.KClass

class SearchActivity : ComponentActivity() {
    private var binder by mutableStateOf<PlayerService.Binder?>(null)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service is PlayerService.Binder) {
                this@SearchActivity.binder = service
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            binder = null
        }
    }

    override fun onStart() {
        super.onStart()
        bindService(intent<PlayerService>(), serviceConnection, BIND_AUTO_CREATE)
    }

    override fun onStop() {
        unbindService(serviceConnection)
        super.onStop()
    }

    @UnstableApi
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        val navBarDarkScrim =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Color.TRANSPARENT else Color.BLACK
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, navBarDarkScrim)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        super.onCreate(savedInstanceState)

        val initialQuery = intent?.getStringExtra("QUERY") ?: ""

        setContent {
            val context = LocalContext.current
            val navController = rememberNavController()
            val scope = rememberCoroutineScope()

            val playerState = rememberBottomSheetState(
                initialValue = SheetValue.PartiallyExpanded,
                enabledValues = setOf(SheetValue.PartiallyExpanded, SheetValue.Expanded),
                confirmValueChange = { value ->
                    value != SheetValue.Hidden
                }
            )

            val appTheme by rememberPreference(appTheme, AppThemeColor.System)
            val darkTheme = when (appTheme) {
                AppThemeColor.System -> isSystemInDarkTheme()
                AppThemeColor.Dark -> true
                AppThemeColor.Light -> false
            }

            LaunchedEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(navBarDarkScrim)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, navBarDarkScrim)
                    }
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
            }

            val menuState = remember { MenuState() }

            AppTheme(
                darkTheme = darkTheme,
                usePureBlack = false,
                useMaterialNeutral = false,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    CompositionLocalProvider(
                        LocalPlayerServiceBinder provides binder,
                        LocalMenuState provides menuState
                    ) {
                        val navigateToSettings = {
                            val settingsIntent = Intent(context, SettingsActivity::class.java)
                            context.startActivity(settingsIntent)
                        }

                        SharedPlayer(
                            navController = navController,
                            sheetState = playerState,
                            scaffoldPadding = WindowInsets.navigationBars.asPaddingValues(),
                            showPlayer = true,
                            onNavigateToSettings = navigateToSettings,
                            onNavigateToSleepTimer = {
                                val sleepTimerIntent = Intent(context, SettingsActivity::class.java).apply {
                                    putExtra("SCREEN_ID", SettingsDestinations.SLEEP_TIMER)
                                }
                                context.startActivity(sleepTimerIntent)
                            }
                        ) {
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

                                        BackHandler(enabled = playerState.currentValue == SheetValue.Expanded) {
                                            scope.launch {
                                                playerState.partialExpand()
                                            }
                                        }
                                    }
                                }

                                playerComposable(route = Routes.Search::class) {
                                    NewSearchLayout(
                                        initialTextInput = initialQuery,
                                        navController = navController,
                                        onBack = { finish() },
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

                                    BackHandler(enabled = playerState.currentValue == SheetValue.Expanded) {
                                        scope.launch {
                                            playerState.partialExpand()
                                        }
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

                        if (menuState.isDisplayed) {
                            ModalBottomSheet(
                                onDismissRequest = menuState::hide,
                                sheetState = rememberBottomSheetState(
                                    initialValue = SheetValue.Hidden,
                                    enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
                                ),
                                dragHandle = {
                                    Surface(
                                        modifier = Modifier.padding(vertical = 12.dp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        shape = MaterialTheme.shapes.extraLarge
                                    ) {
                                        Box(modifier = Modifier.size(width = 32.dp, height = 4.dp))
                                    }
                                }
                            ) {
                                menuState.content()
                            }
                        }
                    }
                }
            }

            DisposableEffect(binder?.player) {
                val player = binder?.player ?: return@DisposableEffect onDispose { }

                var lastMediaItem: MediaItem? = player.currentMediaItem

                val listener = object : Player.Listener {
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && mediaItem != null) {
                            if (lastMediaItem == null) {
                                if (mediaItem.mediaMetadata.extras?.getBoolean("isFromPersistentQueue") != true) {
                                    scope.launch { playerState.expand() }
                                }
                            }
                        }
                        lastMediaItem = mediaItem
                    }
                }

                player.addListener(listener)
                onDispose { player.removeListener(listener) }
            }
        }
    }
}
