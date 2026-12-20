package com.github.soundpod.music.newpipe

import com.github.soundpod.music.api.ResolvedStream
import com.github.soundpod.music.api.StreamQuality
import com.github.soundpod.music.api.StreamResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.abs

/**
 * [StreamResolver] implementation backed by NewPipeExtractor.
 * Call [init] once at app startup (off the main thread is recommended) before resolving streams.
 */
object NewPipeStreamResolver : StreamResolver {

    @Volatile
    private var initialized = false

    fun init(cacheDir: File) {
        if (initialized) return
        synchronized(this) {
            if (!initialized) {
                NewPipe.init(NewPipeDownloader.getInstance(cacheDir))
                initialized = true
            }
        }
    }

    override suspend fun resolveStream(
        videoId: String,
        preferMp4: Boolean,
        preferredQuality: StreamQuality,
        preferOpus: Boolean,
    ): Result<ResolvedStream> = withContext(Dispatchers.IO) {
        runCatching {
            extract(
                ytVideoId = videoId,
                preferMp4 = preferMp4,
                preferredQuality = preferredQuality,
                preferOpus = preferOpus,
            )
        }
    }

    /**
     * Blocking variant for call sites that are already on a background thread.
     */
    fun resolveStreamBlocking(
        videoId: String,
        preferMp4: Boolean = false,
        preferredQuality: StreamQuality = StreamQuality.High,
        preferOpus: Boolean = false,
    ): ResolvedStream = extract(
        ytVideoId = videoId,
        preferMp4 = preferMp4,
        preferredQuality = preferredQuality,
        preferOpus = preferOpus,
    )

    private fun AudioStream.kbps(): Int {
        return averageBitrate.takeIf { it > 0 }
            ?: itagItem?.bitrate?.takeIf { it > 0 }?.div(1000)
            ?: 0
    }

    private fun AudioStream.isMp4Container(): Boolean {
        val mime = format?.mimeType?.lowercase(Locale.ROOT).orEmpty()
        val codecName = codec?.lowercase(Locale.ROOT).orEmpty()
        return mime.contains("mp4") || mime.contains("m4a") || codecName.startsWith("mp4a")
    }

    private fun AudioStream.isOpus(): Boolean = codec?.lowercase(Locale.ROOT) == "opus"

    private fun extract(
        ytVideoId: String,
        preferMp4: Boolean,
        preferredQuality: StreamQuality,
        preferOpus: Boolean,
    ): ResolvedStream {
        val streamExtractor =
            ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$ytVideoId")
        streamExtractor.fetchPage()

        val extractedTitle =
            runCatching { streamExtractor.name }.getOrNull()?.takeIf { it.isNotBlank() }
        val extractedArtist =
            runCatching { streamExtractor.uploaderName }.getOrNull()?.takeIf { it.isNotBlank() }
        val extractedThumbnailUrl = runCatching {
            streamExtractor.thumbnails
                .maxByOrNull { it.width * it.height }
                ?.url
        }.getOrNull()?.takeIf { it.isNotBlank() }
        val extractedYear = runCatching {
            streamExtractor.uploadDate?.offsetDateTime()?.year?.toString()
        }.getOrNull()?.takeIf { it.isNotBlank() }

        val audioStreams = streamExtractor.audioStreams
        val progressiveAudio = audioStreams.filter {
            it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
        }
        val candidateAudio = progressiveAudio.ifEmpty { audioStreams.filter { it.isUrl } }

        val bestAudio = if (preferOpus) {
            candidateAudio
                .filter { it.isOpus() }
                .maxByOrNull { it.averageBitrate }
                ?: candidateAudio.maxByOrNull { it.averageBitrate }
        } else {
            when (preferredQuality) {
                StreamQuality.Low -> {
                    val positiveStreams = candidateAudio.filter { it.kbps() > 0 }
                    val minKbps = positiveStreams.minOfOrNull { it.kbps() }
                    val preferredMp4 = if (preferMp4) {
                        positiveStreams.filter { it.isMp4Container() }.minByOrNull { it.kbps() }
                    } else null
                    preferredMp4 ?: if (minKbps != null) {
                        val lowTier = positiveStreams.filter { it.kbps() <= minKbps + 12 }
                        lowTier.firstOrNull { it.isOpus() }
                            ?: positiveStreams.minByOrNull { it.kbps() }
                    } else {
                        candidateAudio.firstOrNull()
                    }
                }

                StreamQuality.Medium -> {
                    val midTier = candidateAudio.filter { it.kbps() in 65..135 }
                    val preferredMp4 = if (preferMp4) {
                        midTier.filter { it.isMp4Container() }.minByOrNull { abs(it.kbps() - 80) }
                            ?: candidateAudio.filter { it.kbps() > 0 && it.isMp4Container() }
                                .minByOrNull { abs(it.kbps() - 80) }
                    } else null
                    preferredMp4
                        ?: midTier.minByOrNull { abs(it.kbps() - 80) }
                        ?: candidateAudio.filter { it.kbps() > 0 }
                            .minByOrNull { abs(it.kbps() - 80) }
                        ?: candidateAudio.firstOrNull()
                }

                StreamQuality.High -> {
                    val bestM4a = candidateAudio
                        .filter { it.isMp4Container() }
                        .maxByOrNull { it.kbps() }

                    val bestOpus = candidateAudio
                        .filter { it.isOpus() }
                        .maxByOrNull { it.kbps() }

                    bestM4a ?: bestOpus ?: candidateAudio.maxByOrNull { it.kbps() }
                }
            }
        }

        if (bestAudio != null) {
            val bitrateBps = bestAudio.itagItem?.bitrate?.takeIf { it > 0 }?.toLong()
                ?: bestAudio.averageBitrate.takeIf { it > 0 }?.let { it * 1000L }
            return ResolvedStream(
                url = bestAudio.content,
                contentLength = bestAudio.itagItem?.contentLength?.takeIf { it > 0L } ?: -1L,
                bitrate = bitrateBps,
                itag = bestAudio.itag.takeIf { it > 0 },
                mimeType = bestAudio.format?.mimeType ?: "audio/mp4",
                extractedTitle = extractedTitle,
                extractedArtist = extractedArtist,
                extractedThumbnailUrl = extractedThumbnailUrl,
                extractedYear = extractedYear,
            )
        }

        val videoStreams = streamExtractor.videoStreams
        val progressiveVideo = videoStreams.filter {
            it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
        }
        val candidateVideo = progressiveVideo.ifEmpty { videoStreams.filter { it.isUrl } }
        val bestVideo = candidateVideo.maxByOrNull { it.bitrate }
            ?: throw IOException("No playable streams found by NewPipe for $ytVideoId")

        return ResolvedStream(
            url = bestVideo.content,
            contentLength = bestVideo.itagItem?.contentLength?.takeIf { it > 0L } ?: -1L,
            bitrate = bestVideo.bitrate.takeIf { it > 0 }?.toLong(),
            itag = bestVideo.itag.takeIf { it > 0 },
            mimeType = bestVideo.format?.mimeType ?: "video/mp4",
            extractedTitle = extractedTitle,
            extractedArtist = extractedArtist,
            extractedThumbnailUrl = extractedThumbnailUrl,
            extractedYear = extractedYear,
        )
    }
}
