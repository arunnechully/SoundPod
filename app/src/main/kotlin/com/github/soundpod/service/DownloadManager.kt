package com.github.soundpod.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import com.github.innertube.Innertube
import com.github.innertube.requests.searchPage
import com.github.innertube.requests.song
import com.github.innertube.utils.from
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.enums.DownloadQuality
import com.github.soundpod.models.Album
import com.github.soundpod.models.DownloadedSong
import com.github.soundpod.models.Format
import com.github.soundpod.models.SongAlbumMap
import com.github.soundpod.models.firstCredit
import com.github.soundpod.models.formattedCredits
import com.github.soundpod.utils.downloadQualityKey
import com.github.soundpod.utils.downloadToLocalFolderKey
import com.github.soundpod.utils.getEnum
import com.github.soundpod.utils.preferences
import com.github.soundpod.utils.thumbnail
import com.github.soundpod.utils.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@UnstableApi
class DownloadManager private constructor(context: Context) {

    data class DownloadProgress(
        val songId: String,
        val title: String,
        val progress: Float
    )

    private data class ResolvedStream(
        val uri: Uri,
        val contentLength: Long,
        val bitrate: Long?,
        val itag: Int?,
        val mimeType: String?,
        val extractedTitle: String? = null,
        val extractedArtist: String? = null,
        val extractedThumbnailUrl: String? = null,
        val extractedYear: String? = null
    )

    private class HttpStatusException(
        val code: Int,
        override val message: String
    ) : IOException("HTTP $code $message")

    private val appContext = context.applicationContext

    private val privateDownloadsDir: File = appContext.filesDir.resolve("downloads").apply {
        if (!exists()) mkdirs()
        val nomedia = File(this, ".nomedia")
        if (!nomedia.exists()) {
            runCatching { nomedia.createNewFile() }
        }
    }

    private val tempPartsDir: File = appContext.cacheDir.resolve("download_parts").apply {
        if (!exists()) mkdirs()
    }

    private val uriPrefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val artworkPrefs = appContext.getSharedPreferences(ARTWORK_PREFS_NAME, Context.MODE_PRIVATE)
    private val artworkToSongCache = ConcurrentHashMap<String, String>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val semaphore = Semaphore(2)
    private val activeTasks = ConcurrentHashMap<String, Job>()
    private val activeDownloadIds = ConcurrentHashMap.newKeySet<String>()

    private val _downloadChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 64)
    val downloadChanges = _downloadChanges.asSharedFlow()

    private val _activeDownloads = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val activeDownloads = _activeDownloads.asStateFlow()

    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    init {
        ensureNotificationChannel()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                appContext.getString(R.string.download_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = appContext.getString(R.string.download_channel_description)
                setShowBadge(false)
            }
            notificationManager?.createNotificationChannel(channel)
        }
    }

    private fun canPostNotifications(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
    }

    private fun notificationIdFor(songId: String): Int =
        2000 + (songId.hashCode() and 0x0FFF)

    @SuppressLint("MissingPermission")
    private fun showProgressNotification(songId: String, title: String, progress: Float) {
        if (!canPostNotifications()) return
        val indeterminate = progress < 0f
        val percent = (progress * 100).toInt().coerceIn(0, 100)
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.download)
            .setContentTitle(title)
            .setContentText(
                if (indeterminate) {
                    appContext.getString(R.string.downloading)
                } else {
                    "${appContext.getString(R.string.downloading)} $percent%"
                }
            )
            .setProgress(100, percent, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        runCatching {
            NotificationManagerCompat.from(appContext).notify(notificationIdFor(songId), notification)
        }
    }

    @SuppressLint("MissingPermission")
    private fun showCompletionNotification(songId: String, title: String, error: String? = null) {
        if (!canPostNotifications()) return
        val contentText = if (error == null) {
            appContext.getString(R.string.download_success, title)
        } else {
            appContext.getString(R.string.download_failed, title, error)
        }
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(if (error == null) R.drawable.offline_music else R.drawable.download)
            .setContentTitle(title)
            .setContentText(contentText)
            .setProgress(0, 0, false)
            .setOngoing(false)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        runCatching {
            NotificationManagerCompat.from(appContext).notify(notificationIdFor(songId), notification)
        }
    }

    private fun cancelNotification(songId: String) {
        runCatching {
            NotificationManagerCompat.from(appContext).cancel(notificationIdFor(songId))
        }
    }

    private fun updateProgress(songId: String, title: String, progress: Float) {
        _activeDownloads.update { current ->
            current + (songId to DownloadProgress(songId = songId, title = title, progress = progress))
        }
        showProgressNotification(songId, title, progress)
    }

    private fun clearProgress(songId: String) {
        _activeDownloads.update { current -> current - songId }
    }

    private fun sanitizeId(songId: String): String {
        return if (songId.matches(SAFE_ID_REGEX)) {
            songId
        } else {
            "b64_" + Base64.encodeToString(
                songId.toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
        }
    }

    private fun sanitizeFileName(name: String): String {
        return name
            .replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)
            .ifBlank { "Track" }
    }

    private fun isLocalFolderDownloadEnabled(): Boolean =
        appContext.preferences.getBoolean(downloadToLocalFolderKey, false)

    private fun extensionForMimeType(mimeType: String?, localFolderEnabled: Boolean): String {
        val normalized = mimeType?.lowercase(Locale.ROOT).orEmpty()
        return when {
            normalized.contains("mp4") || normalized.contains("m4a") -> if (localFolderEnabled) "mp4" else "m4a"
            normalized.contains("mpeg") || normalized.contains("mp3") -> "mp3"
            normalized.contains("ogg") -> "ogg"
            normalized.contains("aac") -> "aac"
            normalized.contains("webm") -> "webm"
            else -> if (localFolderEnabled) "mp4" else "m4a"
        }
    }

    private fun mimeTypeForExtension(ext: String, resolvedMimeType: String?): String {
        val lowerExt = ext.lowercase(Locale.ROOT)
        if (lowerExt == "mp4") {
            // Use video/mp4 in MediaStore.Downloads so Android keeps the .mp4 extension as requested.
            return "video/mp4"
        }
        val cleanResolved = resolvedMimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        if (!cleanResolved.isNullOrBlank() && cleanResolved.startsWith("audio/")) {
            return cleanResolved
        }
        return when (lowerExt) {
            "m4a" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            "aac" -> "audio/aac"
            "webm" -> "audio/webm"
            else -> "audio/mp4"
        }
    }

    private fun isUriReadable(uri: Uri): Boolean {
        return when (uri.scheme) {
            "file" -> {
                val path = uri.path ?: return false
                val file = File(path)
                file.exists() && file.isFile && file.length() > 0L
            }
            "content" -> {
                runCatching {
                    appContext.contentResolver.query(
                        uri,
                        arrayOf(MediaStore.MediaColumns.SIZE),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                            val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 1L
                            if (size > 0L) return true
                        }
                    }
                    appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                        afd.length != 0L
                    } ?: false
                }.getOrDefault(false)
            }
            else -> false
        }
    }

    private fun findInMediaStoreDownloads(baseName: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val projection = arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.SIZE
            )
            val selection = "${MediaStore.Downloads.DISPLAY_NAME} LIKE ? AND ${MediaStore.Downloads.SIZE} > 0"
            val selectionArgs = arrayOf("%[$baseName].%")
            appContext.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Downloads.DATE_ADDED} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID))
                    ContentUris.withAppendedId(collection, id)
                } else null
            }
        }.getOrNull()
    }

    fun getDownloadedUri(songId: String): Uri? {
        if (songId.isBlank()) return null

        val cachedUriStr = uriPrefs.getString(songId, null)
        if (!cachedUriStr.isNullOrBlank()) {
            val cachedUri = cachedUriStr.toUri()
            if (isUriReadable(cachedUri)) {
                return cachedUri
            } else {
                uriPrefs.edit { remove(songId) }
            }
        }

        val baseName = sanitizeId(songId)
        val opaqueFile = File(privateDownloadsDir, "$baseName.$OPAQUE_EXTENSION")
        if (opaqueFile.exists() && opaqueFile.isFile && opaqueFile.length() > 0L) {
            val uri = Uri.fromFile(opaqueFile)
            uriPrefs.edit { putString(songId, uri.toString()) }
            return uri
        }

        for (ext in KNOWN_EXTENSIONS) {
            val legacyFile = File(privateDownloadsDir, "$baseName.$ext")
            if (legacyFile.exists() && legacyFile.isFile && legacyFile.length() > 0L) {
                val uri = Uri.fromFile(legacyFile)
                uriPrefs.edit { putString(songId, uri.toString()) }
                return uri
            }
        }

        val mediaStoreUri = findInMediaStoreDownloads(baseName)
        if (mediaStoreUri != null && isUriReadable(mediaStoreUri)) {
            uriPrefs.edit { putString(songId, mediaStoreUri.toString()) }
            return mediaStoreUri
        }

        return null
    }

    fun isDownloaded(songId: String): Boolean = getDownloadedUri(songId) != null

    fun normalizeArtworkLookupKey(url: String): String {
        if (url.contains("i.ytimg.com")) {
            val match = YT_IMG_ID_REGEX.find(url)
            if (match != null) {
                return "ytimg:${match.groupValues[1]}"
            }
        }
        if (url.contains("googleusercontent.com") || url.contains("ggpht.com")) {
            return "gimg:${url.substringBefore("=")}"
        }
        return url
    }

    fun registerArtworkMapping(songId: String, artworkUrl: String?) {
        val url = artworkUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val key = normalizeArtworkLookupKey(url)
        artworkToSongCache[key] = songId
        artworkPrefs.edit { putString(key, songId) }
    }

    fun findDownloadedUriForArtworkUrl(url: String): Uri? {
        if (url.isBlank()) return null

        if (url.startsWith("soundpod://artwork/")) {
            val songId = url.removePrefix("soundpod://artwork/")
            return getDownloadedUri(songId)
        }

        val key = normalizeArtworkLookupKey(url)

        val cachedSongId = artworkToSongCache[key] ?: artworkPrefs.getString(key, null)
        if (!cachedSongId.isNullOrBlank()) {
            val uri = getDownloadedUri(cachedSongId)
            if (uri != null) {
                artworkToSongCache[key] = cachedSongId
                return uri
            }
        }

        if (key.startsWith("ytimg:")) {
            val videoId = key.removePrefix("ytimg:")
            val uri = getDownloadedUri(videoId)
            if (uri != null) {
                registerArtworkMapping(videoId, url)
                return uri
            }
        }

        val dbSongId = runCatching {
            when {
                key.startsWith("gimg:") -> db.findSongIdByThumbnailPrefix(key.removePrefix("gimg:"))
                key.startsWith("ytimg:") -> db.findSongIdByThumbnailPrefix("https://i.ytimg.com/vi/${key.removePrefix("ytimg:")}/")
                else -> db.findSongIdByThumbnailUrl(url)
            }
        }.getOrNull()

        if (!dbSongId.isNullOrBlank()) {
            val uri = getDownloadedUri(dbSongId)
            if (uri != null) {
                registerArtworkMapping(dbSongId, url)
                return uri
            }
        }

        return null
    }

    fun download(mediaItem: MediaItem) {
        val videoId = mediaItem.mediaId
        if (videoId.isBlank() ||
            videoId.startsWith("content://") ||
            videoId.startsWith("file://")
        ) return

        if (!activeDownloadIds.add(videoId)) return

        val displayTitle = mediaItem.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() } ?: videoId
        updateProgress(videoId, displayTitle, -1f)

        val job = scope.launch {
            try {
                downloadSong(videoId, displayTitle, mediaItem)
            } catch (e: CancellationException) {
                cancelNotification(videoId)
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Download failed for $videoId", e)
            } finally {
                clearProgress(videoId)
                activeDownloadIds.remove(videoId)
                activeTasks.remove(videoId)
            }
        }
        activeTasks[videoId] = job
    }

    fun removeDownloads(songIds: List<String>) {
        if (songIds.isEmpty()) return
        val removedSet = songIds.toSet()
        songIds.forEach { songId ->
            activeTasks.remove(songId)?.cancel()
            activeDownloadIds.remove(songId)
            clearProgress(songId)
            cancelNotification(songId)
            deleteStoredFilesForId(songId)
        }
        val keysToRemove = artworkPrefs.all.entries
            .filter { it.value in removedSet }
            .map { it.key }
        if (keysToRemove.isNotEmpty()) {
            artworkPrefs.edit {
                keysToRemove.forEach { remove(it) }
            }
            keysToRemove.forEach { artworkToSongCache.remove(it) }
        }
        _downloadChanges.tryEmit(Unit)
    }

    fun clearDownloads() {
        activeTasks.values.forEach { it.cancel() }
        activeTasks.clear()
        activeDownloadIds.clear()
        _activeDownloads.value = emptyMap()

        val storedIds = uriPrefs.all.keys.toList()
        storedIds.forEach { songId ->
            cancelNotification(songId)
            deleteStoredFilesForId(songId)
        }
        uriPrefs.edit { clear() }
        artworkPrefs.edit { clear() }
        artworkToSongCache.clear()

        privateDownloadsDir.listFiles()?.forEach { file ->
            if (file.name != ".nomedia") {
                runCatching { file.delete() }
            }
        }
        tempPartsDir.listFiles()?.forEach { file ->
            runCatching { file.delete() }
        }
        _downloadChanges.tryEmit(Unit)
    }

    private fun deleteStoredFilesForId(songId: String, preserveFile: File? = null) {
        val uriStr = uriPrefs.getString(songId, null)
        if (!uriStr.isNullOrBlank()) {
            val uri = uriStr.toUri()
            when (uri.scheme) {
                "content" -> runCatching { appContext.contentResolver.delete(uri, null, null) }
                "file" -> uri.path?.let { path -> runCatching { File(path).delete() } }
            }
            uriPrefs.edit { remove(songId) }
        }

        val baseName = sanitizeId(songId)
        findInMediaStoreDownloads(baseName)?.let { msUri ->
            runCatching { appContext.contentResolver.delete(msUri, null, null) }
        }

        File(privateDownloadsDir, "$baseName.$OPAQUE_EXTENSION").delete()
        File(privateDownloadsDir, "$baseName.$OPAQUE_EXTENSION.part").delete()
        KNOWN_EXTENSIONS.forEach { ext ->
            File(privateDownloadsDir, "$baseName.$ext").delete()
            File(privateDownloadsDir, "$baseName.$ext.part").delete()
            val tempFile = File(tempPartsDir, "$baseName.$ext.part")
            if (preserveFile == null || tempFile.absolutePath != preserveFile.absolutePath) {
                tempFile.delete()
            }
        }
        File(privateDownloadsDir, "$baseName.part").delete()
        val tempFallback = File(tempPartsDir, "$baseName.part")
        if (preserveFile == null || tempFallback.absolutePath != preserveFile.absolutePath) {
            tempFallback.delete()
        }
    }

    private fun ensureSongExists(videoId: String, mediaItem: MediaItem?) {
        mediaItem?.let { item ->
            com.github.soundpod.internal.runInTransaction {
                val existing = db.getSong(videoId)
                if (existing == null) {
                    db.insert(item)
                } else {
                    val duration = item.mediaMetadata.extras?.getString("durationText")
                        ?.takeIf { it.isNotBlank() }
                    val artwork = item.mediaMetadata.artworkUri?.toString()
                        ?.takeIf { it.isNotBlank() }

                    if (existing.durationText.isNullOrBlank() && duration != null) {
                        db.updateDurationText(videoId, duration)
                    }
                    if (existing.thumbnailUrl.isNullOrBlank() && artwork != null) {
                        db.updateThumbnailUrl(videoId, artwork)
                    }

                    item.mediaMetadata.extras?.getString("albumId")?.let { albumId ->
                        if (db.songAlbumInfo(videoId) == null) {
                            db.insert(
                                Album(id = albumId, title = item.mediaMetadata.albumTitle?.toString()),
                                SongAlbumMap(songId = videoId, albumId = albumId, position = null)
                            )
                        }
                    }
                }
            }
        }
    }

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

    private fun extractWithNewPipe(ytVideoId: String, preferMp4: Boolean = false): ResolvedStream {
        val streamExtractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$ytVideoId")
        streamExtractor.fetchPage()

        val extractedTitle = runCatching { streamExtractor.name }.getOrNull()?.takeIf { it.isNotBlank() }
        val extractedArtist = runCatching { streamExtractor.uploaderName }.getOrNull()?.takeIf { it.isNotBlank() }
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

        val downloadQuality = appContext.preferences.getEnum(downloadQualityKey, DownloadQuality.High)

        val bestAudio = when (downloadQuality) {
            DownloadQuality.Low -> {
                val positiveStreams = candidateAudio.filter { it.kbps() > 0 }
                val minKbps = positiveStreams.minOfOrNull { it.kbps() }
                val preferredMp4 = if (preferMp4) {
                    positiveStreams.filter { it.isMp4Container() }.minByOrNull { it.kbps() }
                } else null
                preferredMp4 ?: if (minKbps != null) {
                    val lowTier = positiveStreams.filter { it.kbps() <= minKbps + 12 }
                    lowTier.firstOrNull { it.codec?.lowercase(Locale.ROOT) == "opus" }
                        ?: positiveStreams.minByOrNull { it.kbps() }
                } else {
                    candidateAudio.firstOrNull()
                }
            }

            DownloadQuality.Medium -> {
                val midTier = candidateAudio.filter { it.kbps() in 65..135 }
                val preferredMp4 = if (preferMp4) {
                    midTier.filter { it.isMp4Container() }.minByOrNull { abs(it.kbps() - 80) }
                        ?: candidateAudio.filter { it.kbps() > 0 && it.isMp4Container() }
                            .minByOrNull { abs(it.kbps() - 80) }
                } else null
                preferredMp4
                    ?: midTier.minByOrNull { abs(it.kbps() - 80) }
                    ?: candidateAudio.filter { it.kbps() > 0 }.minByOrNull { abs(it.kbps() - 80) }
                    ?: candidateAudio.firstOrNull()
            }

            DownloadQuality.High -> {
                val bestM4a = candidateAudio
                    .filter { it.isMp4Container() }
                    .maxByOrNull { it.kbps() }

                val bestOpus = candidateAudio
                    .filter { it.codec?.lowercase(Locale.ROOT) == "opus" }
                    .maxByOrNull { it.kbps() }

                bestM4a ?: bestOpus ?: candidateAudio.maxByOrNull { it.kbps() }
            }
        }

        if (bestAudio != null) {
            val bitrateBps = bestAudio.itagItem?.bitrate?.takeIf { it > 0 }?.toLong()
                ?: bestAudio.averageBitrate.takeIf { it > 0 }?.let { it * 1000L }
            return ResolvedStream(
                uri = bestAudio.content.toUri(),
                contentLength = bestAudio.itagItem?.contentLength?.takeIf { it > 0L } ?: -1L,
                bitrate = bitrateBps,
                itag = bestAudio.itag.takeIf { it > 0 },
                mimeType = bestAudio.format?.mimeType ?: "audio/mp4",
                extractedTitle = extractedTitle,
                extractedArtist = extractedArtist,
                extractedThumbnailUrl = extractedThumbnailUrl,
                extractedYear = extractedYear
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
            uri = bestVideo.content.toUri(),
            contentLength = bestVideo.itagItem?.contentLength?.takeIf { it > 0L } ?: -1L,
            bitrate = bestVideo.bitrate.takeIf { it > 0 }?.toLong(),
            itag = bestVideo.itag.takeIf { it > 0 },
            mimeType = bestVideo.format?.mimeType ?: "video/mp4",
            extractedTitle = extractedTitle,
            extractedArtist = extractedArtist,
            extractedThumbnailUrl = extractedThumbnailUrl,
            extractedYear = extractedYear
        )
    }

    private suspend fun resolveStream(
        videoId: String,
        mediaItem: MediaItem?,
        preferMp4: Boolean
    ): ResolvedStream {
        if (videoId.startsWith("http")) {
            return ResolvedStream(
                uri = videoId.toUri(),
                contentLength = -1L,
                bitrate = null,
                itag = null,
                mimeType = null
            )
        }

        val isYouTubeTrack = videoId.length == 11
        val localSong = runCatching { db.getSong(videoId) }.getOrNull()
        val title = localSong?.title ?: mediaItem?.mediaMetadata?.title?.toString()
        val artistsText = localSong?.artistsText ?: mediaItem?.mediaMetadata?.artist?.toString()
        val albumTitle = mediaItem?.mediaMetadata?.albumTitle?.toString()
        val durationText = localSong?.durationText ?: mediaItem?.mediaMetadata?.extras?.getString("durationText")

        if (isYouTubeTrack) {
            return runCatching {
                extractWithNewPipe(videoId, preferMp4 = preferMp4)
            }.getOrElse { newPipeError ->
                val soundcoreUrl = runCatching {
                    com.github.soundcore.Soundcore.resolveSongUrl(
                        songId = videoId,
                        title = title,
                        artistsText = artistsText,
                        albumTitle = albumTitle,
                        durationText = durationText,
                    )
                }.getOrNull()

                if (soundcoreUrl != null) {
                    ResolvedStream(
                        uri = soundcoreUrl.toUri(),
                        contentLength = -1L,
                        bitrate = null,
                        itag = null,
                        mimeType = "audio/mp4"
                    )
                } else {
                    throw newPipeError
                }
            }
        } else {
            val soundcoreUrl = runCatching {
                com.github.soundcore.Soundcore.resolveSongUrl(
                    songId = videoId,
                    title = title,
                    artistsText = artistsText,
                    albumTitle = albumTitle,
                    durationText = durationText,
                )
            }.getOrNull()

            if (soundcoreUrl != null) {
                return ResolvedStream(
                    uri = soundcoreUrl.toUri(),
                    contentLength = -1L,
                    bitrate = null,
                    itag = null,
                    mimeType = "audio/mp4"
                )
            }

            val query = listOfNotNull(title, artistsText).filter { it.isNotBlank() }.joinToString(" ").trim()
            val ytVideoId = if (query.isNotBlank()) {
                Innertube.searchPage(
                    query = query,
                    params = Innertube.SearchFilter.Song.value,
                    fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                )?.getOrNull()?.items?.firstOrNull()?.info?.endpoint?.videoId
            } else null

            return extractWithNewPipe(ytVideoId ?: videoId, preferMp4 = preferMp4)
        }
    }

    private fun parseContentRangeTotal(contentRange: String?): Long {
        if (contentRange.isNullOrBlank()) return -1L
        val slashIndex = contentRange.lastIndexOf('/')
        if (slashIndex == -1 || slashIndex == contentRange.lastIndex) return -1L
        return contentRange.substring(slashIndex + 1).trim().toLongOrNull() ?: -1L
    }

    private suspend fun downloadInChunks(
        uri: Uri,
        headers: Map<String, String>,
        knownContentLength: Long,
        partFile: File,
        onProgress: (written: Long, total: Long) -> Unit
    ): Long = withContext(Dispatchers.IO) {
        if (partFile.exists()) partFile.delete()

        var offset = 0L
        var totalLength = knownContentLength
        var lastUiUpdateMs = 0L

        FileOutputStream(partFile, false).use { output ->
            val buffer = ByteArray(16 * 1024)

            while (true) {
                currentCoroutineContext().ensureActive()

                val rangeEnd = if (totalLength > 0L) {
                    minOf(offset + CHUNK_SIZE - 1L, totalLength - 1L)
                } else {
                    offset + CHUNK_SIZE - 1L
                }

                val requestBuilder = Request.Builder()
                    .url(uri.toString())
                    .header("User-Agent", PlayerMediaSourceProvider.DEFAULT_USER_AGENT)
                    .header("Range", "bytes=$offset-$rangeEnd")
                    .get()
                headers.forEach { (key, value) -> requestBuilder.header(key, value) }

                var chunkBytes = 0L
                var isFullResponse = false
                var reachedEnd = false

                okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                    if (response.code == 416 && offset > 0L) {
                        reachedEnd = true
                        return@use
                    }

                    if (!response.isSuccessful) {
                        throw HttpStatusException(response.code, response.message)
                    }

                    val body = response.body
                    val responseLength = body.contentLength()

                    if (response.code == 200) {
                        if (offset > 0L) {
                            throw IOException("Server returned 200 OK instead of 206 Partial Content at offset $offset")
                        }
                        isFullResponse = true
                        if (responseLength > 0L) {
                            totalLength = responseLength
                        }
                    } else if (response.code == 206) {
                        val crTotal = parseContentRangeTotal(response.header("Content-Range"))
                        if (crTotal > 0L) {
                            totalLength = crTotal
                        }
                    }

                    body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            offset += read
                            chunkBytes += read

                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdateMs >= 200L) {
                                lastUiUpdateMs = now
                                onProgress(offset, totalLength)
                            }
                        }
                    }
                }

                if (reachedEnd) break
                if (isFullResponse) break
                if (chunkBytes == 0L) break
                if (totalLength > 0L && offset >= totalLength) break
                if (totalLength <= 0L && chunkBytes < CHUNK_SIZE) break
            }

            output.flush()
            output.fd.sync()
        }

        if (offset <= 0L) {
            throw IOException("Empty response body")
        }
        if (totalLength > 0L && offset < totalLength) {
            throw IOException("Incomplete download ($offset / $totalLength bytes)")
        }

        onProgress(offset, totalLength.takeIf { it > 0L } ?: offset)
        offset
    }

    private fun savePartFileToStorage(
        videoId: String,
        displayTitle: String,
        ext: String,
        resolvedMimeType: String?,
        partFile: File,
        localFolderEnabled: Boolean
    ): Uri {
        val baseName = sanitizeId(videoId)
        deleteStoredFilesForId(videoId, preserveFile = partFile)

        if (localFolderEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val storageMimeType = mimeTypeForExtension(ext, resolvedMimeType)
            val publicFileName = "${sanitizeFileName(displayTitle)} [$baseName].$ext"

            val savedMediaStoreUri = runCatching {
                val resolver = appContext.contentResolver
                val contentValues = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, publicFileName)
                    put(MediaStore.Downloads.MIME_TYPE, storageMimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/SoundPod")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }

                val insertedUri = resolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    contentValues
                ) ?: throw IOException("MediaStore insert returned null")

                try {
                    resolver.openOutputStream(insertedUri)?.use { outputStream ->
                        partFile.inputStream().use { inputStream ->
                            inputStream.copyTo(outputStream)
                        }
                        outputStream.flush()
                    } ?: throw IOException("Failed to open output stream for $insertedUri")

                    val completeValues = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    resolver.update(insertedUri, completeValues, null, null)
                } catch (e: Exception) {
                    runCatching { resolver.delete(insertedUri, null, null) }
                    throw e
                }

                insertedUri
            }.onFailure { e ->
                Log.w(TAG, "MediaStore download save failed for $videoId, falling back to app storage", e)
            }.getOrNull()

            if (savedMediaStoreUri != null && isUriReadable(savedMediaStoreUri)) {
                partFile.delete()
                uriPrefs.edit { putString(videoId, savedMediaStoreUri.toString()) }
                return savedMediaStoreUri
            }
        }

        // Default private storage: save inside app files/downloads as an opaque garbage file (.dat)
        // with .nomedia so external music players and file managers cannot detect it.
        val privateFileName = if (localFolderEnabled) "$baseName.$ext" else "$baseName.$OPAQUE_EXTENSION"
        val finalFile = File(privateDownloadsDir, privateFileName)
        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }
        val finalUri = Uri.fromFile(finalFile)
        uriPrefs.edit { putString(videoId, finalUri.toString()) }
        return finalUri
    }

    private fun cleanArtistText(raw: String?): String? {
        return Innertube.Info.cleanName(raw)
            ?.replace(" • & • ", " & ")
            ?.replace(" • , • ", ", ")
            ?.replace(" • ", ", ")
            ?.replace(Regex("\\s*,\\s*,+"), ",")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private suspend fun resolveTrackMetadata(
        videoId: String,
        displayTitle: String,
        mediaItem: MediaItem?,
        resolved: ResolvedStream
    ): AudioMetadataTagger.TrackMetadata = withContext(Dispatchers.IO) {
        val localSong = runCatching { db.getSong(videoId) }.getOrNull()
        val albumInfo = runCatching { db.songAlbumInfo(videoId) }.getOrNull()
        val localAlbum = albumInfo?.id?.let { albumId -> runCatching { db.getAlbum(albumId) }.getOrNull() }
        val artistInfoNames = runCatching {
            db.songArtistInfo(videoId).mapNotNull { it.name?.takeIf(String::isNotBlank) }
        }.getOrDefault(emptyList())
        val songCredits = runCatching { db.getSongCredits(videoId) }.getOrNull()
        val localLyrics = runCatching { db.lyrics(videoId).firstOrNull() }.getOrNull()

        var title = mediaItem?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
            ?: localSong?.title?.takeIf { it.isNotBlank() }
            ?: resolved.extractedTitle
            ?: displayTitle

        var artist = cleanArtistText(mediaItem?.mediaMetadata?.artist?.toString())
            ?: cleanArtistText(localSong?.artistsText)
            ?: artistInfoNames.takeIf { it.isNotEmpty() }?.joinToString(", ")

        var album = mediaItem?.mediaMetadata?.albumTitle?.toString()?.takeIf { it.isNotBlank() }
            ?: albumInfo?.name?.takeIf { it.isNotBlank() }

        var artworkUrl = mediaItem?.mediaMetadata?.artworkUri?.toString()?.takeIf { it.isNotBlank() }
            ?: localSong?.thumbnailUrl?.takeIf { it.isNotBlank() }
            ?: localAlbum?.thumbnailUrl?.takeIf { it.isNotBlank() }

        val innertubeSong = if (videoId.length == 11 &&
            !videoId.startsWith("http") &&
            (album == null || artist == null || artworkUrl == null)
        ) {
            runCatching { Innertube.song(videoId)?.getOrNull() }.getOrNull()
        } else null

        innertubeSong?.let { ytSong ->
            if (title == videoId) {
                title = ytSong.info?.name?.takeIf { it.isNotBlank() } ?: title
            }
            if (artist == null) {
                artist = ytSong.authors
                    ?.mapNotNull { it.name?.takeIf(String::isNotBlank) }
                    ?.takeIf { it.isNotEmpty() }
                    ?.joinToString(", ")
                    ?.let { cleanArtistText(it) }
            }
            if (album == null) {
                album = ytSong.album?.name?.takeIf { it.isNotBlank() }
            }
            if (artworkUrl == null) {
                artworkUrl = ytSong.thumbnail?.url?.takeIf { it.isNotBlank() }
            }

            com.github.soundpod.internal.runInTransaction {
                if (localSong?.thumbnailUrl.isNullOrBlank() && !artworkUrl.isNullOrBlank()) {
                    db.updateThumbnailUrl(videoId, artworkUrl)
                }
                val ytAlbumId = ytSong.album?.endpoint?.browseId
                if (!ytAlbumId.isNullOrBlank() && db.songAlbumInfo(videoId) == null) {
                    db.insert(
                        Album(id = ytAlbumId, title = ytSong.album?.name, thumbnailUrl = ytSong.thumbnail?.url),
                        SongAlbumMap(songId = videoId, albumId = ytAlbumId, position = null)
                    )
                }
            }
        }

        if (artist == null) {
            artist = cleanArtistText(resolved.extractedArtist)
        }

        val albumArtist = localAlbum?.authorsText?.takeIf { it.isNotBlank() }
            ?: songCredits?.primaryArtist?.firstCredit()?.takeIf { it.isNotBlank() }
            ?: songCredits?.musicDirector?.firstCredit()?.takeIf { it.isNotBlank() }
            ?: artist

        val composer = songCredits?.musicDirector?.formattedCredits()?.takeIf { it.isNotBlank() }
            ?: songCredits?.composer?.formattedCredits()?.takeIf { it.isNotBlank() }

        val year = localAlbum?.year?.takeIf { it.isNotBlank() }
            ?: resolved.extractedYear

        val lyricsText = localLyrics?.synced?.takeIf { it.isNotBlank() }
            ?: localLyrics?.fixed?.takeIf { it.isNotBlank() }

        val comment = if (videoId.length == 11 && !videoId.startsWith("http")) {
            "Downloaded via SoundPod (https://youtu.be/$videoId)"
        } else {
            "Downloaded via SoundPod"
        }

        val candidateArtworkUrls = listOfNotNull(
            artworkUrl,
            localSong?.thumbnailUrl,
            localAlbum?.thumbnailUrl,
            resolved.extractedThumbnailUrl
        ).distinct()

        candidateArtworkUrls.forEach { registerArtworkMapping(videoId, it) }

        val (artworkBytes, artworkMimeType) = fetchAndNormalizeArtwork(candidateArtworkUrls)

        if (artworkBytes != null && localSong?.thumbnailUrl.isNullOrBlank() && artworkUrl.isNullOrBlank()) {
            com.github.soundpod.internal.runInTransaction {
                db.updateThumbnailUrl(videoId, "soundpod://artwork/$videoId")
            }
        }

        AudioMetadataTagger.TrackMetadata(
            title = title,
            artist = artist,
            album = album,
            albumArtist = albumArtist,
            composer = composer,
            year = year,
            comment = comment,
            lyrics = lyricsText,
            artworkBytes = artworkBytes,
            artworkMimeType = artworkMimeType
        )
    }

    private fun fetchAndNormalizeArtwork(candidateUrls: List<String>): Pair<ByteArray?, String?> {
        val urlsToTry = candidateUrls.flatMap { rawUrl ->
            val highRes = rawUrl.thumbnail(800)
            if (highRes != null && highRes != rawUrl) listOf(highRes, rawUrl) else listOf(rawUrl)
        }.distinct()

        for (url in urlsToTry) {
            val rawBytes = runCatching {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", PlayerMediaSourceProvider.DEFAULT_USER_AGENT)
                    .get()
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@runCatching null
                    val body = response.body
                    val contentLength = body.contentLength()
                    if (contentLength > 6L * 1024L * 1024L) return@runCatching null
                    body.bytes()
                }
            }.getOrNull() ?: continue

            val normalized = normalizeArtwork(rawBytes)
            if (normalized != null) return normalized
        }

        return null to null
    }

    private fun normalizeArtwork(rawBytes: ByteArray): Pair<ByteArray, String>? {
        if (rawBytes.size < 16) return null

        val isJpeg = rawBytes[0] == 0xFF.toByte() && rawBytes[1] == 0xD8.toByte() && rawBytes[2] == 0xFF.toByte()
        if (isJpeg && rawBytes.size <= 1024 * 1024) {
            return rawBytes to "image/jpeg"
        }

        val isPng = rawBytes[0] == 0x89.toByte() &&
            rawBytes[1] == 0x50.toByte() &&
            rawBytes[2] == 0x4E.toByte() &&
            rawBytes[3] == 0x47.toByte()
        if (isPng && rawBytes.size <= 1024 * 1024) {
            return rawBytes to "image/png"
        }

        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sampleSize = 1
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxDim / sampleSize > 1600) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                ?: return@runCatching null

            val scaled = if (maxOf(decoded.width, decoded.height) > 800) {
                val ratio = 800f / maxOf(decoded.width, decoded.height).toFloat()
                val targetW = (decoded.width * ratio).toInt().coerceAtLeast(1)
                val targetH = (decoded.height * ratio).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            try {
                ByteArrayOutputStream().use { out ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)
                    out.toByteArray() to "image/jpeg"
                }
            } finally {
                scaled.recycle()
            }
        }.getOrNull()
    }

    private suspend fun downloadSong(videoId: String, displayTitle: String, mediaItem: MediaItem) {
        ensureSongExists(videoId, mediaItem)

        val existingUri = getDownloadedUri(videoId)
        if (existingUri != null) {
            com.github.soundpod.internal.runInTransaction {
                if (db.getSong(videoId) != null) {
                    db.insert(DownloadedSong(videoId))
                }
            }
            _downloadChanges.tryEmit(Unit)
            Log.i(TAG, "$videoId already downloaded on storage ($existingUri)")
            showCompletionNotification(videoId, displayTitle)
            withContext(Dispatchers.Main) {
                appContext.toast(
                    appContext.getString(R.string.download_success, displayTitle)
                )
            }
            return
        }

        semaphore.withPermit {
            if (getDownloadedUri(videoId) != null) {
                _downloadChanges.tryEmit(Unit)
                return@withPermit
            }

            Log.d(TAG, "Starting storage download for $videoId...")
            updateProgress(videoId, displayTitle, -1f)

            val baseName = sanitizeId(videoId)
            val localFolderEnabled = isLocalFolderDownloadEnabled()
            var partFile: File? = null

            try {
                var attempt = 0
                var resolved: ResolvedStream
                var bytesWritten: Long

                while (true) {
                    resolved = resolveStream(videoId, mediaItem, preferMp4 = localFolderEnabled)
                    currentCoroutineContext().ensureActive()

                    val uri = resolved.uri
                    val isYouTubeStream = uri.toString().contains("googlevideo.com") || uri.toString().contains("youtube.com")
                    val headers = if (isYouTubeStream) {
                        mapOf(
                            "Referer" to "https://www.youtube.com/",
                            "Origin" to "https://www.youtube.com"
                        )
                    } else {
                        emptyMap()
                    }

                    val ext = extensionForMimeType(resolved.mimeType, localFolderEnabled)
                    partFile?.delete()
                    partFile = File(tempPartsDir, "$baseName.$ext.part")

                    try {
                        bytesWritten = downloadInChunks(
                            uri = uri,
                            headers = headers,
                            knownContentLength = resolved.contentLength,
                            partFile = partFile
                        ) { written, total ->
                            val fraction = if (total > 0L) {
                                (written.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            } else {
                                -1f
                            }
                            updateProgress(videoId, displayTitle, fraction)
                        }
                        break
                    } catch (e: HttpStatusException) {
                        if ((e.code == 403 || e.code == 410 || e.code == 416) && attempt == 0) {
                            attempt++
                            Log.w(TAG, "Hit HTTP ${e.code} for $videoId, re-resolving stream URL...")
                            continue
                        }
                        throw e
                    }
                }

                val completedPart = partFile
                val ext = extensionForMimeType(resolved.mimeType, localFolderEnabled)

                val trackMetadata = resolveTrackMetadata(
                    videoId = videoId,
                    displayTitle = displayTitle,
                    mediaItem = mediaItem,
                    resolved = resolved
                )
                if (AudioMetadataTagger.embedMetadata(completedPart, ext, trackMetadata)) {
                    bytesWritten = completedPart.length()
                    Log.d(TAG, "Embedded metadata into ${completedPart.name} (artwork=${trackMetadata.artworkBytes?.size ?: 0} bytes)")
                }

                val savedUri = savePartFileToStorage(
                    videoId = videoId,
                    displayTitle = trackMetadata.title,
                    ext = ext,
                    resolvedMimeType = resolved.mimeType,
                    partFile = completedPart,
                    localFolderEnabled = localFolderEnabled
                )

                com.github.soundpod.internal.runInTransaction {
                    db.insert(
                        Format(
                            songId = videoId,
                            itag = resolved.itag,
                            mimeType = resolved.mimeType,
                            bitrate = resolved.bitrate,
                            contentLength = bytesWritten,
                            lastModified = System.currentTimeMillis(),
                            loudnessDb = null
                        )
                    )
                    db.insert(DownloadedSong(videoId))
                    db.deletePrecachedSong(videoId)
                }

                _downloadChanges.tryEmit(Unit)
                Log.i(TAG, "Successfully downloaded $videoId to $savedUri ($bytesWritten bytes)")
                showCompletionNotification(videoId, displayTitle)

                withContext(Dispatchers.Main) {
                    appContext.toast(
                        appContext.getString(R.string.download_success, displayTitle)
                    )
                }
            } catch (e: CancellationException) {
                partFile?.delete()
                throw e
            } catch (e: Exception) {
                partFile?.delete()
                Log.e(TAG, "Storage download failed for $videoId: ${e.message}", e)
                val errorReason = e.message ?: "Unknown error"
                showCompletionNotification(videoId, displayTitle, errorReason)
                withContext(Dispatchers.Main) {
                    appContext.toast(
                        appContext.getString(
                            R.string.download_failed,
                            displayTitle,
                            errorReason
                        )
                    )
                }
            }
        }
    }

    companion object {
        private const val TAG = "SoundPod-Download"
        private const val PREFS_NAME = "soundpod_downloads"
        private const val ARTWORK_PREFS_NAME = "soundpod_download_artwork_map"
        private const val CHANNEL_ID = "soundpod_downloads_channel"
        private const val CHUNK_SIZE = 256 * 1024L
        private const val OPAQUE_EXTENSION = "dat"
        private val SAFE_ID_REGEX = Regex("[A-Za-z0-9_-]+")
        private val YT_IMG_ID_REGEX = Regex("/vi(?:_webp)?/([^/]+)/")
        private val KNOWN_EXTENSIONS = listOf("m4a", "webm", "mp4", "mp3", "ogg", "aac", "audio")

        @Volatile
        private var instance: DownloadManager? = null

        fun getInstance(context: Context): DownloadManager {
            return instance ?: synchronized(this) {
                instance ?: DownloadManager(context).also { instance = it }
            }
        }
    }
}
