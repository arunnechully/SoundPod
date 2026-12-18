package com.github.soundpod.service

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import com.github.innertube.Innertube
import com.github.innertube.requests.searchPage
import com.github.innertube.utils.from
import com.github.soundpod.db
import com.github.soundpod.utils.pauseSongCacheKey
import com.github.soundpod.utils.preferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@UnstableApi
class PlayerMediaSourceProvider(
    private val context: Context,
    private val cacheManager: PlayerCacheManager,
    private val downloadManager: DownloadManager
) {
    private val urlCache = ConcurrentHashMap<String, Pair<Uri, Long>>()
    private val resolutionLocks = ConcurrentHashMap<String, ReentrantLock>()
    private val sourceTracker = ConcurrentHashMap<String, Int>()
    private var preCacheManager: PreCacheManager? = null

    fun setPreCacheManager(manager: PreCacheManager) {
        preCacheManager = manager
    }

    fun getPlaybackSource(videoId: String): Int? = sourceTracker[videoId]

    fun injectUrl(videoId: String, uri: Uri) {
        urlCache[videoId] = Pair(uri, System.currentTimeMillis())
    }

    fun evictUrl(videoId: String) {
        urlCache.remove(videoId)
    }

    companion object {
        const val CACHE_EXPIRATION_MS = 4 * 3600000L
        const val DEFAULT_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }

    fun createMediaSourceFactory(): MediaSource.Factory {
        return DefaultMediaSourceFactory(createDataSourceFactory(), DefaultExtractorsFactory())
            .setLoadErrorHandlingPolicy(YouTubeLoadErrorPolicy(urlCache, cacheManager, preCacheManager))
    }

    private fun createDataSourceFactory(): DataSource.Factory {
        val okHttpClient = okhttp3.OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val httpDataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
            .setUserAgent(DEFAULT_USER_AGENT)

        val upstreamFactory = androidx.media3.datasource.DefaultDataSource.Factory(context, httpDataSourceFactory)

        val resolvingUpstreamFactory = ResolvingDataSource.Factory(upstreamFactory) { dataSpec ->
            val videoId = dataSpec.key ?: throw java.io.IOException("A key must be set")
            
            Log.d("SoundPod-DataSource", "Resolving URI for key: $videoId")
            val targetUri = if (videoId.startsWith("http") || videoId.startsWith("content://") || videoId.startsWith("file://") || dataSpec.uri.toString().contains("videoplayback")) {
                dataSpec.uri
            } else {
                resolveUrl(videoId)
            }

            val isYouTubeStream = targetUri.toString().contains("googlevideo.com") || targetUri.toString().contains("youtube.com")

            val headers = if (isYouTubeStream) {
                mapOf(
                    "Referer" to "https://www.youtube.com/",
                    "Origin" to "https://www.youtube.com"
                )
            } else {
                emptyMap()
            }

            dataSpec.buildUpon()
                .setUri(targetUri)
                .setHttpRequestHeaders(headers)
                .build()
        }

        return DataSource.Factory {
            val pauseSongCache = context.preferences.getBoolean(pauseSongCacheKey, false)

            val preCacheReadOnlyFactory = preCacheManager?.let { manager ->
                CacheDataSource.Factory()
                    .setCache(manager.cache)
                    .setUpstreamDataSourceFactory(resolvingUpstreamFactory)
                    .setCacheWriteDataSinkFactory(null)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            } ?: resolvingUpstreamFactory

            val cacheDataSource = CacheDataSource.Factory()
                .setCache(cacheManager.cache)
                .setUpstreamDataSourceFactory(preCacheReadOnlyFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .apply {
                    if (pauseSongCache) {
                        setCacheWriteDataSinkFactory(null)
                    } else {
                        setCacheWriteDataSinkFactory(CacheDataSink.Factory().setCache(cacheManager.cache))
                    }
                }
                .createDataSource()

            val fileDataSource = FileDataSource()
            val contentDataSource = ContentDataSource(context)

            object : DataSource {
                private var activeDataSource: DataSource? = null

                override fun addTransferListener(transferListener: TransferListener) {
                    cacheDataSource.addTransferListener(transferListener)
                    fileDataSource.addTransferListener(transferListener)
                    contentDataSource.addTransferListener(transferListener)
                }

                override fun open(dataSpec: DataSpec): Long {
                    val key = dataSpec.key ?: dataSpec.uri.toString().takeIf {
                        it.isNotBlank() && !it.startsWith("http") && !it.startsWith("content://") && !it.startsWith("file://")
                    }
                    val downloadedUri = key?.let { downloadManager.getDownloadedUri(it) }
                    return if (downloadedUri != null) {
                        sourceTracker[key] = com.github.soundpod.R.string.downloaded
                        val localSpec = dataSpec.buildUpon()
                            .setUri(downloadedUri)
                            .build()
                        val ds = if (downloadedUri.scheme == "content") contentDataSource else fileDataSource
                        activeDataSource = ds
                        ds.open(localSpec)
                    } else {
                        activeDataSource = cacheDataSource
                        cacheDataSource.open(dataSpec)
                    }
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    return activeDataSource?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
                }

                override fun getUri(): Uri? = activeDataSource?.uri

                override fun getResponseHeaders(): Map<String, List<String>> {
                    return activeDataSource?.responseHeaders ?: emptyMap()
                }

                override fun close() {
                    activeDataSource?.close()
                    activeDataSource = null
                }
            }
        }
    }

    fun resolveUrl(videoId: String): Uri {
        if (videoId.startsWith("http") || videoId.startsWith("content://") || videoId.startsWith("file://")) {
            return videoId.toUri()
        }

        downloadManager.getDownloadedUri(videoId)?.let { downloadedUri ->
            sourceTracker[videoId] = com.github.soundpod.R.string.downloaded
            return downloadedUri
        }

        // Check if fully cached first to avoid network calls in offline mode
        val metadata = cacheManager.cache.getContentMetadata(videoId)
        val metadataLength = ContentMetadata.getContentLength(metadata)
        val formatLength = if (metadataLength > 0) metadataLength else {
            runCatching { runBlocking { db.format(videoId).first()?.contentLength } }.getOrNull() ?: -1L
        }
        if (formatLength > 0 && cacheManager.cache.isCached(videoId, 0, formatLength)) {
            Log.d("SoundPod-DataSource", "Cache HIT for $videoId ($formatLength bytes), bypassing resolution")
            sourceTracker[videoId] = com.github.soundpod.R.string.cache
            return urlCache[videoId]?.first ?: "https://www.youtube.com/watch?v=$videoId".toUri()
        }

        urlCache[videoId]?.let { (uri, timestamp) ->
            if (System.currentTimeMillis() - timestamp < CACHE_EXPIRATION_MS) {
                Log.d("SoundPod-DataSource", "URL cache hit for $videoId")
                return uri
            }
        }

        val lock = resolutionLocks.getOrPut(videoId) { ReentrantLock() }

        lock.withLock {
            urlCache[videoId]?.let { (uri, timestamp) ->
                if (System.currentTimeMillis() - timestamp < CACHE_EXPIRATION_MS) {
                    return uri
                }
            }

            val isYouTubeTrack = videoId.length == 11 && !videoId.startsWith("http")

            val ytVideoId = if (!isYouTubeTrack) {
                runCatching {
                    val localSong = runCatching { runBlocking { db.getSong(videoId) } }.getOrNull()
                    val t = localSong?.title
                    val a = localSong?.artistsText
                    val query = listOfNotNull(t, a).filter { it.isNotBlank() }.joinToString(" ").trim()
                    if (query.isNotBlank()) {
                        runBlocking {
                            Innertube.searchPage(
                                query = query,
                                params = Innertube.SearchFilter.Song.value,
                                fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                            )?.getOrNull()?.items?.firstOrNull()?.info?.endpoint?.videoId
                        }
                    } else null
                }.getOrNull() ?: videoId
            } else {
                videoId
            }

            val rawUrl = runCatching {
                    val streamExtractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$ytVideoId")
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
                    bestAudio.content
                } else {
                    val videoStreams = streamExtractor.videoStreams
                    val progressiveVideo = videoStreams.filter {
                        it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
                    }
                    val candidateVideo =
                        progressiveVideo.ifEmpty { videoStreams.filter { it.isUrl } }
                    candidateVideo.maxByOrNull { it.bitrate }?.content
                        ?: throw Exception("No playable streams found by NewPipe for $ytVideoId")
                }
                }.getOrElse { e ->
                    Log.e("SoundPod-Debug", "All resolution methods failed for $videoId (yt: $ytVideoId)", e)
                    throw java.io.IOException("Failed to resolve playable stream for $videoId", e)
                }

                val newUri = rawUrl.toUri()
                urlCache[videoId] = Pair(newUri, System.currentTimeMillis())
                sourceTracker[videoId] = com.github.soundpod.R.string.newpipe

                return newUri
        }
    }
}

@UnstableApi
private class YouTubeLoadErrorPolicy(
    private val urlCache: ConcurrentHashMap<String, Pair<Uri, Long>>,
    private val cacheManager: PlayerCacheManager,
    private val preCacheManager: PreCacheManager?
) : DefaultLoadErrorHandlingPolicy() {

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val exception = loadErrorInfo.exception
        val httpException = exception as? HttpDataSource.InvalidResponseCodeException
            ?: exception.cause as? HttpDataSource.InvalidResponseCodeException

        if (httpException != null) {
            val responseCode = httpException.responseCode
            if (responseCode == 403 || responseCode == 416 || responseCode == 410) {
                val videoId = loadErrorInfo.loadEventInfo.dataSpec.key
                Log.w("SoundPod-Debug", "Hit HTTP $responseCode for $videoId! Evicting URL cache and player cache, retrying...")

                if (videoId != null) {
                    urlCache.remove(videoId)
                    try {
                        cacheManager.removeCache(videoId)
                    } catch (_: Exception) {
                    }
                    try {
                        preCacheManager?.removeCache(videoId)
                    } catch (_: Exception) {
                    }
                } else {
                    urlCache.clear()
                }
                return 1000L
            }
        }

        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}
