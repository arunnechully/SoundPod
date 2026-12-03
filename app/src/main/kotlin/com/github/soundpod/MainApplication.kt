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
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.crossfade
import coil3.size.Dimension
import coil3.size.Size
import com.github.innertube.Innertube
import com.github.soundpod.enums.CoilDiskCacheMaxSize
import com.github.soundpod.service.AudioMetadataTagger
import com.github.soundpod.service.DownloadManager
import com.github.soundpod.service.SoundcoreWebViewManager
import com.github.soundpod.utils.AppIconManager
import com.github.soundpod.utils.coilDiskCacheMaxSizeKey
import com.github.soundpod.utils.getEnum
import com.github.soundpod.utils.pauseImageCacheKey
import com.github.soundpod.utils.preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.NewPipe


class MainApplication : Application(), SingletonImageLoader.Factory {

    override fun onCreate() {
        super.onCreate()
        instance = this
        AppIconManager.init(this)

        Thread {
            DatabaseInitializer.get(this)
            NewPipe.init(NewPipeDownloader.getInstance())
            SoundcoreWebViewManager.initialize(this)

            Innertube.visitorData = preferences.getString("visitor_data", null)
            Innertube.onVisitorDataChanged = { visitorData: String? ->
                preferences.edit { putString("visitor_data", visitorData) }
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

                    if (rawUrl != null && (rawUrl.startsWith("http://") || rawUrl.startsWith("https://"))) {
                        val cacheKey = request.diskCacheKey ?: rawUrl
                        val hasDiskCacheHit = request.diskCachePolicy.readEnabled &&
                            runCatching { diskCache.openSnapshot(cacheKey)?.use { true } }.getOrNull() == true

                        if (!hasDiskCacheHit) {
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
                    }

                    val result = chain.withRequest(request).proceed()
                    if (result is ErrorResult && rawUrl != null &&
                        (rawUrl.startsWith("http://") || rawUrl.startsWith("https://"))
                    ) {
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
                    result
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
    }
}
