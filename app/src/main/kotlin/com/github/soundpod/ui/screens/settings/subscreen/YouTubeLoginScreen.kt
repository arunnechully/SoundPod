package com.github.soundpod.ui.screens.settings.subscreen

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.github.core.ui.LocalAppearance
import com.github.innertube.Innertube
import com.github.soundpod.R
import com.github.soundpod.service.YouTubeLibrarySyncManager
import com.github.soundpod.service.YouTubeSessionManager
import com.github.soundpod.utils.toast
import kotlinx.coroutines.launch
import org.json.JSONObject

private const val YOUTUBE_MUSIC_LOGIN_URL =
    "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"

private val EXTRACT_YT_SESSION_JS = """
    (function() {
        try {
            var cfg = (window.ytcfg && window.ytcfg.data_) || (window.yt && window.yt.config_) || {};
            var get = function(k) {
                if (window.ytcfg && typeof window.ytcfg.get === 'function') {
                    var v = window.ytcfg.get(k);
                    if (v !== undefined && v !== null) return String(v);
                }
                return cfg[k] !== undefined && cfg[k] !== null ? String(cfg[k]) : null;
            };
            return JSON.stringify({
                visitorData: get('VISITOR_DATA'),
                dataSyncId: get('DATASYNC_ID'),
                authUser: get('SESSION_INDEX'),
                pageId: get('DELEGATED_SESSION_ID'),
                apiKey: get('INNERTUBE_API_KEY')
            });
        } catch (e) {
            return JSON.stringify({ error: String(e) });
        }
    })();
""".trimIndent()

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeLoginContent(
    onLoginSuccess: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val (colorPalette) = LocalAppearance.current

    val loginIncompleteText = stringResource(R.string.youtube_login_incomplete)
    val loginSuccessText = stringResource(R.string.youtube_login_success)
    val loginFailedText = stringResource(R.string.youtube_login_failed)
    val signedInAsFormat = stringResource(R.string.youtube_login_signed_in_as, "%s")

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var hasDetectedSession by remember { mutableStateOf(false) }
    var latestUrl by remember { mutableStateOf(YOUTUBE_MUSIC_LOGIN_URL) }

    fun captureAndSaveSession(view: WebView) {
        if (isSaving) return
        val cookieManager = CookieManager.getInstance()
        cookieManager.flush()
        val cookies = cookieManager.getCookie("https://music.youtube.com")
        if (!Innertube.hasAuthCookies(cookies)) {
            context.toast(loginIncompleteText)
            return
        }

        isSaving = true
        view.evaluateJavascript(EXTRACT_YT_SESSION_JS) { rawResult ->
            val parsed = runCatching {
                val cleaned =
                    if (rawResult != null && rawResult.startsWith("\"") && rawResult.endsWith("\"")) {
                        JSONObject("{\"v\":$rawResult}").getString("v")
                    } else {
                        rawResult ?: "{}"
                    }
                JSONObject(cleaned)
            }.getOrNull()

            fun JSONObject?.optNonBlank(key: String): String? =
                this?.optString(key)?.takeIf { it.isNotBlank() && it != "null" }

            scope.launch {
                val saveResult = YouTubeSessionManager.saveAuthenticatedSession(
                    context = context,
                    cookies = cookies!!,
                    visitorData = parsed.optNonBlank("visitorData"),
                    dataSyncId = parsed.optNonBlank("dataSyncId"),
                    authUser = parsed.optNonBlank("authUser"),
                    pageId = parsed.optNonBlank("pageId"),
                    apiKey = parsed.optNonBlank("apiKey"),
                )
                isSaving = false
                if (saveResult.isSuccess) {
                    val name = saveResult.getOrNull()?.name
                    val msg = if (!name.isNullOrBlank()) {
                        signedInAsFormat.format(name)
                    } else {
                        loginSuccessText
                    }
                    context.toast(msg)
                    YouTubeLibrarySyncManager.startSync(context)
                    onLoginSuccess()
                } else {
                    context.toast(loginFailedText)
                }
            }
        }
    }

    BackHandler(enabled = webViewRef?.canGoBack() == true) {
        webViewRef?.goBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (isLoading || isSaving) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = colorPalette.accent,
            )
        }

        if (hasDetectedSession) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.youtube_login_ready_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorPalette.text,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                )
                Button(
                    enabled = !isSaving,
                    onClick = { webViewRef?.let(::captureAndSaveSession) }
                ) {
                    Text(text = stringResource(R.string.youtube_login_finish))
                }
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        val cookieManager = CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        cookieManager.setAcceptThirdPartyCookies(this, true)

                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false

                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(
                                view: WebView,
                                url: String?,
                                favicon: Bitmap?
                            ) {
                                isLoading = true
                                if (url != null) latestUrl = url
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                isLoading = false
                                if (url != null) {
                                    latestUrl = url
                                    if (url.startsWith("https://music.youtube.com")) {
                                        val cookies = CookieManager.getInstance()
                                            .getCookie("https://music.youtube.com")
                                        if (Innertube.hasAuthCookies(cookies)) {
                                            hasDetectedSession = true
                                        }
                                    }
                                }
                            }
                        }

                        loadUrl(YOUTUBE_MUSIC_LOGIN_URL)
                        webViewRef = this
                    }
                }
            )
        }
    }
}
