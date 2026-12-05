@file:Suppress("SpellCheckingInspection")

package com.github.soundpod

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import androidx.fragment.app.FragmentManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.github.innertube.Innertube
import com.github.innertube.requests.playlistPage
import com.github.innertube.requests.song
import com.github.soundpod.enums.AppThemeColor
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.models.MenuState
import com.github.soundpod.service.PlayerService
import com.github.soundpod.github.UpdateCheckWorker
import com.github.soundpod.ui.navigation.MainNavigation
import com.github.soundpod.ui.navigation.Routes
import com.github.soundpod.ui.navigation.SettingsDestinations
import com.github.soundpod.ui.screens.home.FavoritesTracksFragment
import com.github.soundpod.ui.screens.home.HistoryFragment
import com.github.soundpod.ui.screens.player.SharedPlayer
import com.github.soundpod.ui.screens.search.SearchFragment
import com.github.soundpod.ui.styling.AppTheme
import com.github.soundpod.utils.appTheme
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.forcePlay
import com.github.soundpod.utils.intent
import com.github.soundpod.utils.rememberPreference
import com.github.soundpod.service.YouTubeWebViewManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

class MainActivity : FragmentActivity() {
    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service is PlayerService.Binder) this@MainActivity.binder = service
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            binder = null
        }
    }
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ){}
    internal var binder by mutableStateOf<PlayerService.Binder?>(null)
    internal val menuState = MenuState()
    internal var playerBottomPadding by mutableStateOf(0.dp)
    internal var isPlayerExpanded by mutableStateOf(false)
    internal var collapsePlayerAction: (() -> Unit)? = null
    internal var navigateToAlbumAction: ((String) -> Unit)? = null
    internal var navigateToArtistAction: ((String) -> Unit)? = null
    internal var navigateToFavoriteTracksAction: (() -> Unit)? = null
    internal var isSearchOpen by mutableStateOf(false)
    private var data by mutableStateOf<Uri?>(null)

    override fun onStart() {
        super.onStart()
        bindService(intent<PlayerService>(), serviceConnection, BIND_AUTO_CREATE)
    }

    @UnstableApi
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            YouTubeWebViewManager.initialize(applicationContext)
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }
        } else {

            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.BLACK
        }
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val launchedFromNotification = intent?.extras?.getBoolean("expandPlayerBottomSheet") == true
        data = intent?.data ?: intent?.getStringExtra(Intent.EXTRA_TEXT)?.toUri()

        setContent {
            val context = LocalContext.current

            LaunchedEffect(Unit) {
                withContext(Dispatchers.IO) {
                    val updateFile = File(externalCacheDir, "update.apk")
                    if (updateFile.exists()) {
                        updateFile.delete()
                    }
                    externalCacheDir?.listFiles()?.forEach {
                        if (it.name.startsWith("update_") && it.name.endsWith(".apk")) it.delete()
                    }
                    if (BuildConfig.ENABLE_UPDATER) {
                        setupUpdateWorker()
                    }
                }
                reportFullyDrawn()
            }

            val navController = rememberNavController()
            val scope = rememberCoroutineScope()
            var isPlayerVisible by remember { mutableStateOf(true) }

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
                    statusBarStyle = if (darkTheme) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                    navigationBarStyle = if (darkTheme) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
            }

            val navBarsBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            LaunchedEffect(navBarsBottom) {
                playerBottomPadding = 60.dp + navBarsBottom
            }
            LaunchedEffect(playerState.currentValue) {
                isPlayerExpanded = playerState.currentValue == SheetValue.Expanded
            }
            DisposableEffect(scope, playerState) {
                collapsePlayerAction = {
                    scope.launch { playerState.partialExpand() }
                }
                onDispose { collapsePlayerAction = null }
            }
            DisposableEffect(navController) {
                navigateToAlbumAction = { browseId ->
                    navController.navigate(route = Routes.Album(id = browseId)) {
                        launchSingleTop = true
                        restoreState = true
                    }
                }
                navigateToArtistAction = { browseId ->
                    navController.navigate(route = Routes.Artist(id = browseId)) {
                        launchSingleTop = true
                        restoreState = true
                    }
                }
                navigateToFavoriteTracksAction = {
                    navController.navigate(route = Routes.FavoriteTracks) {
                        launchSingleTop = true
                        restoreState = true
                    }
                }
                val listener = NavController.OnDestinationChangedListener { _, _, _ ->
                    closeSearchFragment()
                }
                navController.addOnDestinationChangedListener(listener)
                onDispose {
                    navigateToAlbumAction = null
                    navigateToArtistAction = null
                    navigateToFavoriteTracksAction = null
                    navController.removeOnDestinationChangedListener(listener)
                }
            }

            DisposableEffect(supportFragmentManager) {
                val backStackListener = FragmentManager.OnBackStackChangedListener {
                    if (supportFragmentManager.backStackEntryCount == 0) {
                        isSearchOpen = false
                    }
                }
                supportFragmentManager.addOnBackStackChangedListener(backStackListener)
                onDispose {
                    supportFragmentManager.removeOnBackStackChangedListener(backStackListener)
                }
            }

            val searchTransitionProgress by animateFloatAsState(
                targetValue = if (isSearchOpen) 1f else 0f,
                animationSpec = tween(
                    durationMillis = if (isSearchOpen) 450 else 420,
                    easing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)
                ),
                label = "searchBackgroundTransition"
            )

            AppTheme(
                darkTheme = darkTheme,
                usePureBlack = false,
                useMaterialNeutral = false,
            ) {
                Box(
                    modifier = Modifier.fillMaxSize()
                ) {
                    CompositionLocalProvider(
                        LocalPlayerServiceBinder provides binder,
                        LocalMenuState provides menuState
                    ) {
                        SharedPlayer(
                            navController = navController,
                            sheetState = playerState,
                            scaffoldPadding = WindowInsets.navigationBars.asPaddingValues(),
                            showPlayer = isPlayerVisible,
                            onNavigateToSettings = {
                                val intent = Intent(context, SettingsActivity::class.java)
                                context.startActivity(intent)
                            },
                            onNavigateToSleepTimer = {
                                val intent = Intent(context, SettingsActivity::class.java).apply {
                                    putExtra("SCREEN_ID", SettingsDestinations.SLEEP_TIMER)
                                }
                                context.startActivity(intent)
                            }
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            translationX = -size.width * 0.25f * searchTransitionProgress
                                        }
                                ) {
                                    MainNavigation(
                                        navController = navController,
                                        sheetState = playerState,
                                        onNavigateToSettings = {
                                            val intent = Intent(context, SettingsActivity::class.java)
                                            context.startActivity(intent)
                                        },
                                        onNavigateToFavoritesTracks = {
                                            openFavoritesFragment()
                                        },
                                        onNavigateToSearch = {
                                            openSearchFragment()
                                        },
                                        onNavigateToHistory = {
                                            openHistoryFragment()
                                        }
                                    )
                                }

                                if (searchTransitionProgress > 0f) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(ComposeColor.Black.copy(alpha = 0.25f * searchTransitionProgress))
                                    )
                                }

                                AndroidView(
                                    factory = { ctx ->
                                        FragmentContainerView(ctx).apply {
                                            id = R.id.search_fragment_container
                                            isClickable = false
                                            isFocusable = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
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

                if (player.currentMediaItem != null) {
                    if (launchedFromNotification) {
                        intent.replaceExtras(Bundle())
                        scope.launch { playerState.expand() }
                    }
                }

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

            LaunchedEffect(data) {
                val uri = data ?: return@LaunchedEffect

                lifecycleScope.launch(Dispatchers.Main) {
                    when (val path = uri.pathSegments.firstOrNull()) {
                        "playlist" -> uri.getQueryParameter("list")?.let { playlistId ->
                            val browseId = "VL$playlistId"

                            if (playlistId.startsWith("OLAK5uy_")) {
                                Innertube.playlistPage(browseId = browseId)?.getOrNull()
                                    ?.let {
                                        it.songsPage?.items?.firstOrNull()?.album?.endpoint?.browseId?.let { browseId ->
                                            navController.navigate(
                                                route = Routes.Album(id = browseId)
                                            )
                                        }
                                    }
                            } else navController.navigate(
                                route = Routes.Playlist(id = browseId)
                            )
                        }

                        "channel", "c" -> uri.lastPathSegment?.let { channelId ->
                            navController.navigate(
                                route = Routes.Artist(id = channelId)
                            )
                        }

                        else -> when {
                            path == "watch" -> uri.getQueryParameter("v")
                            uri.host == "youtu.be" -> path
                            else -> null
                        }?.let { videoId ->
                            Innertube.song(videoId)?.getOrNull()?.let { song ->
                                val binder = snapshotFlow { binder }.filterNotNull().first()
                                withContext(Dispatchers.Main) {
                                    binder.player.forcePlay(song.asMediaItem)
                                }
                            }
                        }
                    }
                }

                data = null
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        data = intent.data ?: intent.getStringExtra(Intent.EXTRA_TEXT)?.toUri()


        if (intent.getBooleanExtra("NAVIGATE_TO_ABOUT", false)) {
            val settingsIntent = Intent(this, SettingsActivity::class.java).apply {
                putExtra("SCREEN_ID", SettingsDestinations.ABOUT)
            }
            startActivity(settingsIntent)
        }
        setIntent(intent)
    }

    override fun onStop() {
        unbindService(serviceConnection)
        super.onStop()
    }

    private fun setupUpdateWorker() {
        val workRequest = PeriodicWorkRequestBuilder<UpdateCheckWorker>(
            1, TimeUnit.DAYS
        )
            .setConstraints(
                androidx.work.Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        WorkManager.getInstance(applicationContext).enqueueUniquePeriodicWork(
            "UpdateCheckWork",
            ExistingPeriodicWorkPolicy.KEEP,
            workRequest
        )
    }

    private fun openSearchFragment() {
        if (supportFragmentManager.isStateSaved) return
        if (supportFragmentManager.findFragmentByTag(SearchFragment.TAG) != null) return

        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .setCustomAnimations(
                R.anim.search_enter,
                0,
                0,
                R.anim.search_pop_exit
            )
            .replace(R.id.search_fragment_container, SearchFragment(), SearchFragment.TAG)
            .addToBackStack(SearchFragment.TAG)
            .commit()
    }

    private fun openHistoryFragment() {
        if (supportFragmentManager.isStateSaved) return
        if (supportFragmentManager.findFragmentByTag(HistoryFragment.TAG) != null) return

        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .setCustomAnimations(
                R.anim.search_enter,
                0,
                0,
                R.anim.search_pop_exit
            )
            .replace(R.id.search_fragment_container, HistoryFragment(), HistoryFragment.TAG)
            .addToBackStack(HistoryFragment.TAG)
            .commit()
    }

    private fun openFavoritesFragment() {
        if (supportFragmentManager.isStateSaved) return
        if (supportFragmentManager.findFragmentByTag(FavoritesTracksFragment.TAG) != null) return

        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .setCustomAnimations(
                R.anim.search_enter,
                0,
                0,
                R.anim.search_pop_exit
            )
            .replace(R.id.search_fragment_container, FavoritesTracksFragment(), FavoritesTracksFragment.TAG)
            .addToBackStack(FavoritesTracksFragment.TAG)
            .commit()
    }

    private fun closeSearchFragment() {
        if (supportFragmentManager.isStateSaved) return
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack(
                null,
                FragmentManager.POP_BACK_STACK_INCLUSIVE
            )
        }
    }
}

val LocalPlayerServiceBinder = staticCompositionLocalOf<PlayerService.Binder?> { null }
val LocalPlayerPadding = compositionLocalOf { 0.dp }