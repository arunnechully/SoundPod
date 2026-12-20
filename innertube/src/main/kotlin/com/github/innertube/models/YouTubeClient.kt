package com.github.innertube.models

import com.github.innertube.Innertube
import java.util.Locale

enum class YouTubeClient(
    val clientName: String,
    val clientVersion: String,
    val userAgent: String,
    val platform: String? = null,
    val osVersion: String? = null,
    val clientId: String? = null
) {
    WEB_REMIX(
        clientName = "WEB_REMIX",
        clientVersion = "1.20260818.08.00",
        userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36",
        platform = "DESKTOP",
        clientId = "67"
    ),
    ANDROID_VR(
        clientName = "ANDROID_VR",
        clientVersion = "1.74.31",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.74.31 (Linux; U; Android 14; eureka-user Build/SQ3A.220605.009.A1) gzip",
        platform = "MOBILE",
        osVersion = "14",
        clientId = "28"
    );

    fun toContext(
        localized: Boolean = true,
        visitorData: String? = null,
        gl: String? = null,
        hl: String? = null
    ) = Context(
        client = Context.Client(
            clientName = clientName,
            clientVersion = clientVersion,
            clientId = clientId ?: when (this) {
                ANDROID_VR -> "28"
                WEB_REMIX -> "67"
            },
            osVersion = osVersion ?: when (this) {
                ANDROID_VR -> "14"
                WEB_REMIX -> "13"
            },
            platform = platform ?: when (this) {
                ANDROID_VR -> "MOBILE"
                WEB_REMIX -> "DESKTOP"
            },
            userAgent = userAgent,
            gl = gl?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 && it.all(Char::isLetter) }
                ?: Innertube.resolvedRegionCode(),
            hl = hl?.trim()?.takeIf { it.isNotBlank() }
                ?: if (localized) Innertube.resolvedLanguageCode() else "en",
            visitorData = visitorData ?: Innertube.visitorData
        ),
        user = if (this == WEB_REMIX && Innertube.isLoggedIn && !Innertube.pageId.isNullOrBlank()) {
            Context.User(onBehalfOfUser = Innertube.pageId)
        } else {
            null
        }
    )
}
