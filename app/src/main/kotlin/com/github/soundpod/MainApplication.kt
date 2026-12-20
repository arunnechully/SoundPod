package com.github.soundpod

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.util.UnstableApi
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.intercept.Interceptor
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.crossfade
import coil3.size.Dimension
import coil3.size.Size
import com.github.innertube.Innertube
import com.github.innertube.models.Thumbnail
import com.github.soundpod.enums.CoilDiskCacheMaxSize
import com.github.soundpod.music.newpipe.NewPipeStreamResolver
import com.github.soundpod.service.AudioMetadataTagger
import com.github.soundpod.service.DownloadManager
import com.github.soundpod.utils.AppIconManager
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.coilDiskCacheMaxSizeKey
import com.github.soundpod.utils.getEnum
import com.github.soundpod.utils.pauseImageCacheKey
import com.github.soundpod.utils.preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext


class MainApplication : Application(), SingletonImageLoader.Factory {

    override fun onCreate() {
        super.onCreate()
        instance = this
        AppIconManager.init(this)

        Thread {
            DatabaseInitializer.get(this)
            NewPipeStreamResolver.init(cacheDir)

            Innertube.visitorData = preferences.getString("visitor_data", null)
            Innertube.onVisitorDataChanged = { visitorData: String? ->
                preferences.edit { putString("visitor_data", visitorData) }
            }
            Innertube.signatureTimestamp = preferences.getInt("signature_timestamp", -1)
                .takeIf { it > 0 }
            Innertube.signatureTimestampAtMs = preferences.getLong("signature_timestamp_at_ms", 0L)
            Innertube.onSignatureTimestampChanged = { sts: Int, timestampMs: Long ->
                preferences.edit {
                    putInt("signature_timestamp", sts)
                    putLong("signature_timestamp_at_ms", timestampMs)
                }
            }
            com.github.soundpod.service.YouTubeSessionManager.restore(this)
            if (com.github.soundpod.service.YouTubeSessionManager.authState.value.let {
                    it.isLoggedIn && it.autoSyncOnLaunch
                }
            ) {
                com.github.soundpod.service.YouTubeLibrarySyncManager.startSync(this)
            }
        }.start()
    }

    @OptIn(UnstableApi::class)
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val diskCache = DiskCache.Builder()
            .directory(cacheDir.resolve("coil"))
            .maxSizeBytes(
                preferences.getEnum(
                    coilDiskCacheMaxSizeKey,
                    CoilDiskCacheMaxSize.`128MB`
                ).bytes
            )
            .build()

        return ImageLoader.Builder(this)
            .crossfade(true)
            .components {
                add(Interceptor { chain ->
                    val baseRequest = chain.request
                    val request = if (preferences.getBoolean(pauseImageCacheKey, false)) {
                        baseRequest.newBuilder()
                            .diskCachePolicy(CachePolicy.READ_ONLY)
                            .build()
                    } else {
                        baseRequest
                    }

                    val rawUrl = when (val data = request.data) {
                        is String -> data
                        is android.net.Uri -> data.toString()
                        is coil3.Uri -> data.toString()
                        else -> null
                    }

                    if (rawUrl != null && rawUrl.startsWith("soundpod://artwork/")) {
                        val downloadedUri = withContext(Dispatchers.IO) {
                            DownloadManager.getInstance(appContext)
                                .findDownloadedUriForArtworkUrl(rawUrl)
                        }
                        if (downloadedUri != null) {
                            decodeEmbeddedArtworkResult(request, chain.size, downloadedUri)?.let {
                                return@Interceptor it
                            }
                        }
                    }

                    if (ThumbnailCache.isRemoteUrl(rawUrl)) {
                        val url = rawUrl!!
                        val cacheKey = ThumbnailCache.resolveCacheKey(url, request.diskCacheKey)
                        val resolvedMemoryKey = request.memoryCacheKey ?: cacheKey
                        val keyedRequest = request.newBuilder()
                            .diskCacheKey(cacheKey)
                            .memoryCacheKey(resolvedMemoryKey)
                            .build()

                        suspend fun hasDiskCacheHit(): Boolean = withContext(Dispatchers.IO) {
                            keyedRequest.diskCachePolicy.readEnabled &&
                                    runCatching {
                                        diskCache.openSnapshot(cacheKey)?.use { true }
                                    }.getOrNull() == true
                        }

                        suspend fun tryServeFromDiskCache(): ImageResult? {
                            if (!hasDiskCacheHit()) return null
                            val cacheOnlyRequest = keyedRequest.newBuilder()
                                .networkCachePolicy(CachePolicy.DISABLED)
                                .build()
                            val cachedResult = chain.withRequest(cacheOnlyRequest).proceed()
                            if (cachedResult is SuccessResult) return cachedResult
                            if (keyedRequest.diskCachePolicy.writeEnabled) {
                                withContext(Dispatchers.IO) {
                                    runCatching { diskCache.remove(cacheKey) }
                                }
                            }
                            return null
                        }

                        tryServeFromDiskCache()?.let { return@Interceptor it }

                        val downloadedUri = withContext(Dispatchers.IO) {
                            DownloadManager.getInstance(appContext)
                                .findDownloadedUriForArtworkUrl(url)
                        }
                        if (downloadedUri != null) {
                            decodeEmbeddedArtworkResult(
                                keyedRequest,
                                chain.size,
                                downloadedUri
                            )?.let {
                                return@Interceptor it
                            }
                        }

                        var lastResult: ImageResult? = null
                        val fetchResult = lockForKey(cacheKey).withLock {
                            tryServeFromDiskCache()?.let { return@withLock it }

                            val candidates = ThumbnailCache.candidateUrls(url)
                            for (candidate in candidates) {
                                val candidateRequest = keyedRequest.newBuilder()
                                    .data(candidate)
                                    .build()
                                val result = chain.withRequest(candidateRequest).proceed()
                                if (result is SuccessResult) {
                                    val isTinyYtPlaceholder = Thumbnail.isYtImgUrl(url) &&
                                            candidate != url &&
                                            result.image.width <= 120 &&
                                            result.image.height <= 90
                                    if (!isTinyYtPlaceholder) {
                                        return@withLock result
                                    }
                                    if (keyedRequest.diskCachePolicy.writeEnabled) {
                                        withContext(Dispatchers.IO) {
                                            runCatching { diskCache.remove(cacheKey) }
                                        }
                                    }
                                } else {
                                    lastResult = result
                                }
                            }
                            null
                        }

                        if (fetchResult != null) return@Interceptor fetchResult
                        return@Interceptor lastResult ?: chain.withRequest(keyedRequest).proceed()
                    }

                    chain.withRequest(request).proceed()
                })
            }
            .diskCache(diskCache)
            .build()
    }

    @OptIn(UnstableApi::class)
    private suspend fun decodeEmbeddedArtworkResult(
        request: ImageRequest,
        size: Size,
        downloadedUri: android.net.Uri
    ): ImageResult? = withContext(Dispatchers.IO) {
        val artworkBytes = AudioMetadataTagger.extractArtwork(appContext, downloadedUri)
            ?.takeIf { it.isNotEmpty() }
            ?: return@withContext null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(artworkBytes, 0, artworkBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

        val targetWidth = (size.width as? Dimension.Pixels)?.px ?: 1024
        val targetHeight = (size.height as? Dimension.Pixels)?.px ?: 1024

        var sampleSize = 1
        while ((bounds.outWidth / (sampleSize * 2)) >= targetWidth &&
            (bounds.outHeight / (sampleSize * 2)) >= targetHeight
        ) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeByteArray(artworkBytes, 0, artworkBytes.size, decodeOptions)
            ?: return@withContext null

        SuccessResult(
            image = bitmap.asImage(),
            request = request,
            dataSource = DataSource.DISK,
            isSampled = sampleSize > 1,
            isPlaceholderCached = false
        )
    }

    companion object {
        private var instance: MainApplication? = null
        val appContext: Context get() = instance!!.applicationContext

        private val fetchLocks = Array(64) { Mutex() }

        private fun lockForKey(key: String): Mutex =
            fetchLocks[(key.hashCode() and 0x7FFFFFFF) % fetchLocks.size]
    }
}
