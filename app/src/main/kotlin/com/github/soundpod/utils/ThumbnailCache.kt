package com.github.soundpod.utils

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Size
import com.github.innertube.models.Thumbnail

object ThumbnailCache {
    const val MASTER_SIZE_PX = 1024
    private const val KEY_PREFIX = "thumb:"
    private val YT_IMG_ID_REGEX = Regex("/vi(?:_webp)?/([^/]+)/")

    fun songKey(id: String): String = "${KEY_PREFIX}song:$id"
    fun videoKey(id: String): String = "${KEY_PREFIX}video:$id"
    fun albumKey(id: String): String = "${KEY_PREFIX}album:$id"
    fun artistKey(id: String): String = "${KEY_PREFIX}artist:$id"
    fun playlistKey(id: String): String = "${KEY_PREFIX}playlist:$id"

    fun isRemoteUrl(url: String?): Boolean =
        url != null && (url.startsWith("http://") || url.startsWith("https://"))

    fun extractYtVideoId(url: String): String? =
        if (Thumbnail.isYtImgUrl(url)) YT_IMG_ID_REGEX.find(url)?.groupValues?.get(1) else null

    fun fallbackKeyForUrl(url: String): String {
        extractYtVideoId(url)?.let { return "${KEY_PREFIX}ytimg:$it" }
        if (Thumbnail.isGoogleImageUrl(url)) {
            return "${KEY_PREFIX}gimg:${url.substringBefore("=")}"
        }
        return url
    }

    fun resolveCacheKey(url: String, explicitKey: String?): String =
        if (!explicitKey.isNullOrBlank()) explicitKey else fallbackKeyForUrl(url)

    fun candidateUrls(rawUrl: String): List<String> = when {
        Thumbnail.isYtImgUrl(rawUrl) -> listOf(
            Thumbnail.resizeUrl(rawUrl, MASTER_SIZE_PX),
            Thumbnail.resizeUrl(rawUrl, 640),
            Thumbnail.resizeUrl(rawUrl, 480),
            rawUrl,
        ).distinct()

        Thumbnail.isGoogleImageUrl(rawUrl) -> listOf(
            Thumbnail.resizeUrl(rawUrl, MASTER_SIZE_PX),
            Thumbnail.resizeUrl(rawUrl, 512),
            rawUrl,
        ).distinct()

        else -> listOf(rawUrl)
    }

    fun request(
        context: Context,
        url: String?,
        cacheKey: String? = null,
        sizePx: Int? = null,
        size: Size? = null,
        crossfade: Boolean? = null,
        placeholderMemoryCacheKey: String? = null,
    ): ImageRequest? {
        if (url.isNullOrBlank()) return null
        return ImageRequest.Builder(context)
            .data(url)
            .apply {
                if (isRemoteUrl(url)) {
                    val resolvedKey = resolveCacheKey(url, cacheKey)
                    val resolvedMemoryKey = if (size == null && sizePx != null && sizePx > 0) {
                        "$resolvedKey@$sizePx"
                    } else {
                        resolvedKey
                    }
                    diskCacheKey(resolvedKey)
                    memoryCacheKey(resolvedMemoryKey)
                    placeholderMemoryCacheKey(placeholderMemoryCacheKey ?: resolvedMemoryKey)
                }
                when {
                    size != null -> size(size)
                    sizePx != null && sizePx > 0 -> size(sizePx)
                }
                if (crossfade != null) {
                    crossfade(crossfade)
                }
            }
            .build()
    }
}

@Composable
fun rememberThumbnailRequest(
    url: String?,
    cacheKey: String? = null,
    sizePx: Int? = null,
    size: Size? = null,
    crossfade: Boolean? = null,
    placeholderMemoryCacheKey: String? = null,
): ImageRequest? {
    val context = LocalContext.current
    return remember(context, url, cacheKey, sizePx, size, crossfade, placeholderMemoryCacheKey) {
        ThumbnailCache.request(
            context = context,
            url = url,
            cacheKey = cacheKey,
            sizePx = sizePx,
            size = size,
            crossfade = crossfade,
            placeholderMemoryCacheKey = placeholderMemoryCacheKey,
        )
    }
}
