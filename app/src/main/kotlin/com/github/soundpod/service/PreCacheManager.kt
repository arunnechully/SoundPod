package com.github.soundpod.service

import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.github.soundpod.db
import com.github.soundpod.models.PrecachedSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@UnstableApi
class PreCacheManager(
    context: Context,
    private val cacheManager: PlayerCacheManager,
    private val mediaSourceProvider: PlayerMediaSourceProvider,
    private val downloadManager: DownloadManager
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val semaphore = Semaphore(1)
    private val prioritySemaphore = Semaphore(1)
    private val activeTasks = ConcurrentHashMap<String, Job>()

    internal val cache: Cache
        field: SimpleCache = SimpleCache(
            context.cacheDir.resolve("precache").apply {
                if (!exists()) mkdirs()
            },
            LeastRecentlyUsedCacheEvictor(MAX_PRECACHE_SIZE_BYTES),
            cacheManager.databaseProvider
        )

    private val okHttpClient = okhttp3.OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun preCache(mediaItems: List<MediaItem>, prioritize: Boolean = false) {
        val activeSemaphore = if (prioritize) prioritySemaphore else semaphore
        mediaItems.take(5).forEach { mediaItem ->
            val videoId = mediaItem.mediaId
            if (videoId.isBlank() ||
                videoId.length != 11 ||
                videoId.startsWith("http") ||
                videoId.startsWith("content://") ||
                videoId.startsWith("file://")
            ) return@forEach

            if (downloadManager.isDownloaded(videoId)) return@forEach
            if (activeTasks.containsKey(videoId)) return@forEach

            val job = scope.launch {
                try {
                    activeSemaphore.withPermit {
                        preCacheSong(videoId, PRECACHE_BYTES)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("SoundPod-PreCache", "Pre-caching failed for $videoId", e)
                } finally {
                    activeTasks.remove(videoId)
                }
            }
            activeTasks[videoId] = job
        }
    }

    private suspend fun preCacheSong(videoId: String, length: Long) {
        if (downloadManager.isDownloaded(videoId)) return

        if (cacheManager.isCached(videoId, 0, length) || cache.isCached(videoId, 0, length)) {
            Log.i("SoundPod-PreCache", "$videoId is already partially cached, skipping.")
            return
        }

        Log.d("SoundPod-PreCache", "Pre-caching $videoId with NewPipe (requested length: $length)...")

        var finalUri: android.net.Uri? = null

        runCatching {
            val streamExtractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$videoId")
            streamExtractor.fetchPage()

            val audioStreams = streamExtractor.audioStreams
            val progressiveAudio = audioStreams.filter {
                it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
            }
            val candidateAudio = progressiveAudio.ifEmpty { audioStreams.filter { it.isUrl } }
            val bestAudio = candidateAudio
                .filter { it.codec?.lowercase(Locale.ROOT) == "opus" }
                .maxByOrNull { it.averageBitrate }
                ?: candidateAudio.maxByOrNull { it.averageBitrate }

            if (bestAudio != null) {
                finalUri = bestAudio.content.toUri()
            } else {
                val progressiveVideo = streamExtractor.videoStreams.filter {
                    it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
                }
                val candidateVideo = progressiveVideo.ifEmpty { streamExtractor.videoStreams.filter { it.isUrl } }
                val bestVideo = candidateVideo.maxByOrNull { it.bitrate }
                    ?: throw Exception("No playable streams found by NewPipe for $videoId")
                finalUri = bestVideo.content.toUri()
            }
        }.onFailure { e ->
            Log.w("SoundPod-PreCache", "NewPipe resolution failed in PreCache for $videoId", e)
            return
        }

        val uri = finalUri ?: return
        currentCoroutineContext().ensureActive()

        mediaSourceProvider.injectUrl(videoId, uri)

        val isYouTubeStream = uri.toString().contains("googlevideo.com") || uri.toString().contains("youtube.com")
        val headers = if (isYouTubeStream) {
            mapOf(
                "Referer" to "https://www.youtube.com/",
                "Origin" to "https://www.youtube.com"
            )
        } else {
            emptyMap()
        }

        val dataSpec = DataSpec.Builder()
            .setUri(uri)
            .setKey(videoId)
            .setPosition(0)
            .setLength(length)
            .setHttpRequestHeaders(headers)
            .build()

        val upstreamDataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
            .setUserAgent(PlayerMediaSourceProvider.DEFAULT_USER_AGENT)
            .setDefaultRequestProperties(headers)

        val cacheDataSource = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamDataSourceFactory)
            .setCacheWriteDataSinkFactory(CacheDataSink.Factory().setCache(cache))
            .createDataSource()

        try {
            val writer = CacheWriter(cacheDataSource, dataSpec, null, null)
            writer.cache()
            db.insert(PrecachedSong(videoId))
            Log.i("SoundPod-PreCache", "Successfully pre-cached $videoId")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e.message?.contains("403") == true) {
                Log.w("SoundPod-PreCache", "Hit 403 for $videoId, evicting URL.")
                mediaSourceProvider.evictUrl(videoId)
            }
            Log.e("SoundPod-PreCache", "Pre-caching failed for $videoId: ${e.message}")
        }
    }

    internal fun removeCache(videoId: String) {
        cache.removeResource(videoId)
    }

    fun cleanUp() {
        scope.launch {
            val threshold = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(24)
            val oldSongs = db.oldPrecachedSongs(threshold)

            oldSongs.forEach { song ->
                currentCoroutineContext().ensureActive()
                cache.removeResource(song.id)
                db.deletePrecachedSong(song.id)
                Log.d("SoundPod-PreCache", "Cleaned up expired pre-cache for ${song.id}")
            }
        }
    }

    fun release() {
        scope.cancel()
        activeTasks.clear()
        try {
            this@PreCacheManager.cache.release()
        } catch (_: Exception) {
        }
    }

    private companion object {
        const val PRECACHE_BYTES = 128 * 1024L
        const val MAX_PRECACHE_SIZE_BYTES = 64L * 1024 * 1024
    }
}
