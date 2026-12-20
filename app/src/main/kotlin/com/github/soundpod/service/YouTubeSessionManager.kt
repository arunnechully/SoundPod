package com.github.soundpod.service

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import com.github.innertube.Innertube
import com.github.innertube.requests.AccountInfo
import com.github.innertube.requests.accountMenu
import com.github.soundpod.enums.QuickPicksSource
import com.github.soundpod.utils.ScreenCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class YouTubeAuthState(
    val isSessionReady: Boolean = false,
    val isLoggedIn: Boolean = false,
    val accountName: String? = null,
    val accountHandle: String? = null,
    val accountAvatarUrl: String? = null,
    val lastSyncAt: Long? = null,
    val autoSyncOnLaunch: Boolean = false,
    val syncListenHistory: Boolean = false,
    val authRevision: Int = 0,
)

object YouTubeSessionManager {
    private val _isSessionReady = MutableStateFlow(false)
    val isSessionReady = _isSessionReady.asStateFlow()

    private val _authState = MutableStateFlow(YouTubeAuthState())
    val authState = _authState.asStateFlow()

    private var cachedStoredSession: StoredYouTubeSession = StoredYouTubeSession()

    fun restore(context: Context) {
        val stored = YouTubeAuthStorage.load(context)
        cachedStoredSession = stored

        if (!stored.visitorData.isNullOrBlank()) {
            Innertube.visitorData = stored.visitorData
        }
        if (!stored.apiKey.isNullOrBlank()) {
            Innertube.apiKey = stored.apiKey
        }

        val loggedIn = Innertube.hasAuthCookies(stored.cookies)
        if (loggedIn) {
            Innertube.cookies = stored.cookies
            Innertube.authUser = stored.authUser
            Innertube.dataSyncId = stored.dataSyncId
            Innertube.pageId = stored.pageId
        }

        _isSessionReady.value = !Innertube.visitorData.isNullOrBlank() || loggedIn
        _authState.value = YouTubeAuthState(
            isSessionReady = _isSessionReady.value,
            isLoggedIn = loggedIn,
            accountName = if (loggedIn) stored.accountName else null,
            accountHandle = if (loggedIn) stored.accountHandle else null,
            accountAvatarUrl = if (loggedIn) stored.accountAvatarUrl else null,
            lastSyncAt = if (loggedIn) stored.lastSyncAt else null,
            autoSyncOnLaunch = stored.autoSyncOnLaunch,
            syncListenHistory = stored.syncListenHistory,
            authRevision = _authState.value.authRevision + if (loggedIn) 1 else 0,
        )
    }

    /**
     * Updates anonymous session tokens (from hidden background WebView).
     * Never overwrites an active authenticated session with anonymous cookies.
     */
    fun updateSession(
        visitorData: String? = null,
        cookies: String? = null
    ) {
        visitorData?.takeIf { it.isNotBlank() }?.let { Innertube.visitorData = it }

        val incomingIsAuth = Innertube.hasAuthCookies(cookies)
        val currentlyLoggedIn = Innertube.isLoggedIn
        if (incomingIsAuth || !currentlyLoggedIn) {
            cookies?.takeIf { it.isNotBlank() }?.let { Innertube.cookies = it }
        }

        if (Innertube.visitorData != null || Innertube.isLoggedIn) {
            _isSessionReady.value = true
            _authState.value = _authState.value.copy(isSessionReady = true)
        }
    }

    /**
     * Persists a user-initiated authenticated YouTube Music session and refreshes Home feed cache.
     */
    suspend fun saveAuthenticatedSession(
        context: Context,
        cookies: String,
        visitorData: String?,
        dataSyncId: String?,
        authUser: String?,
        pageId: String?,
        apiKey: String?,
    ): Result<AccountInfo?> {
        if (!Innertube.hasAuthCookies(cookies)) {
            return Result.failure(IllegalStateException("Missing required YouTube auth cookies"))
        }

        Innertube.cookies = cookies
        Innertube.authUser = authUser?.takeIf { it.isNotBlank() } ?: "0"
        Innertube.dataSyncId = dataSyncId?.takeIf { it.isNotBlank() }
        Innertube.pageId = pageId?.takeIf { it.isNotBlank() }
        visitorData?.takeIf { it.isNotBlank() }?.let { Innertube.visitorData = it }
        apiKey?.takeIf { it.isNotBlank() }?.let { Innertube.apiKey = it }

        val accountResult = Innertube.accountMenu()
        val accountInfo = accountResult?.getOrNull()

        val updated = cachedStoredSession.copy(
            cookies = cookies,
            visitorData = Innertube.visitorData,
            dataSyncId = Innertube.dataSyncId,
            authUser = Innertube.authUser,
            pageId = Innertube.pageId,
            apiKey = Innertube.apiKey,
            accountName = accountInfo?.name ?: cachedStoredSession.accountName,
            accountHandle = accountInfo?.channelHandle ?: accountInfo?.email
            ?: cachedStoredSession.accountHandle,
            accountAvatarUrl = accountInfo?.thumbnailUrl ?: cachedStoredSession.accountAvatarUrl,
        )
        cachedStoredSession = updated
        YouTubeAuthStorage.save(context, updated)

        clearQuickPicksCache()
        _isSessionReady.value = true
        _authState.value = YouTubeAuthState(
            isSessionReady = true,
            isLoggedIn = true,
            accountName = updated.accountName,
            accountHandle = updated.accountHandle,
            accountAvatarUrl = updated.accountAvatarUrl,
            lastSyncAt = updated.lastSyncAt,
            autoSyncOnLaunch = updated.autoSyncOnLaunch,
            syncListenHistory = updated.syncListenHistory,
            authRevision = _authState.value.authRevision + 1,
        )
        return Result.success(accountInfo)
    }

    suspend fun refreshAccountInfo(context: Context): AccountInfo? {
        if (!Innertube.isLoggedIn) return null
        val info = Innertube.accountMenu()?.getOrNull() ?: return null
        val updated = cachedStoredSession.copy(
            accountName = info.name,
            accountHandle = info.channelHandle ?: info.email,
            accountAvatarUrl = info.thumbnailUrl,
        )
        cachedStoredSession = updated
        YouTubeAuthStorage.save(context, updated)
        _authState.value = _authState.value.copy(
            accountName = updated.accountName,
            accountHandle = updated.accountHandle,
            accountAvatarUrl = updated.accountAvatarUrl,
        )
        return info
    }

    fun recordSyncCompleted(context: Context, timestamp: Long = System.currentTimeMillis()) {
        val updated = cachedStoredSession.copy(lastSyncAt = timestamp)
        cachedStoredSession = updated
        YouTubeAuthStorage.save(context, updated)
        _authState.value = _authState.value.copy(lastSyncAt = timestamp)
    }

    fun setAutoSyncOnLaunch(context: Context, enabled: Boolean) {
        val updated = cachedStoredSession.copy(autoSyncOnLaunch = enabled)
        cachedStoredSession = updated
        YouTubeAuthStorage.save(context, updated)
        _authState.value = _authState.value.copy(autoSyncOnLaunch = enabled)
    }

    fun setSyncListenHistory(context: Context, enabled: Boolean) {
        val updated = cachedStoredSession.copy(syncListenHistory = enabled)
        cachedStoredSession = updated
        YouTubeAuthStorage.save(context, updated)
        _authState.value = _authState.value.copy(syncListenHistory = enabled)
    }

    fun signOut(context: Context) {
        YouTubeAuthStorage.clear(context)
        val autoSync = cachedStoredSession.autoSyncOnLaunch
        val syncHistory = cachedStoredSession.syncListenHistory
        cachedStoredSession = StoredYouTubeSession(
            autoSyncOnLaunch = autoSync,
            syncListenHistory = syncHistory,
        )

        Innertube.cookies = null
        Innertube.authUser = null
        Innertube.dataSyncId = null
        Innertube.pageId = null
        Innertube.visitorData = null

        runCatching {
            val cookieManager = CookieManager.getInstance()
            cookieManager.removeAllCookies(null)
            cookieManager.flush()
            WebStorage.getInstance().deleteAllData()
        }

        clearQuickPicksCache()
        _isSessionReady.value = false
        _authState.value = YouTubeAuthState(
            isSessionReady = false,
            isLoggedIn = false,
            accountName = null,
            accountHandle = null,
            accountAvatarUrl = null,
            lastSyncAt = null,
            autoSyncOnLaunch = autoSync,
            syncListenHistory = syncHistory,
            authRevision = _authState.value.authRevision + 1,
        )
    }

    fun clearQuickPicksCache() {
        QuickPicksSource.entries.forEach { source ->
            ScreenCache.remove("quick_picks_cache_v5_${source.name}")
        }
        ScreenCache.remove("ytm_home_page_v1")
        ScreenCache.remove("ytm_home_page_v2")
        ScreenCache.remove("ytm_home_page_v3")
        ScreenCache.remove("ytm_home_page_v4")
    }
}
