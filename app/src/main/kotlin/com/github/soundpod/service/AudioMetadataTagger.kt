package com.github.soundpod.service

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets

@UnstableApi
object AudioMetadataTagger {

    private const val TAG = "SoundPod-Metadata"

    data class TrackMetadata(
        val title: String,
        val artist: String? = null,
        val album: String? = null,
        val albumArtist: String? = null,
        val composer: String? = null,
        val year: String? = null,
        val comment: String? = null,
        val lyrics: String? = null,
        val artworkBytes: ByteArray? = null,
        val artworkMimeType: String? = null
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is TrackMetadata) return false
            return title == other.title &&
                artist == other.artist &&
                album == other.album &&
                albumArtist == other.albumArtist &&
                composer == other.composer &&
                year == other.year &&
                comment == other.comment &&
                lyrics == other.lyrics &&
                artworkBytes.contentEquals(other.artworkBytes) &&
                artworkMimeType == other.artworkMimeType
        }

        override fun hashCode(): Int {
            var result = title.hashCode()
            result = 31 * result + (artist?.hashCode() ?: 0)
            result = 31 * result + (album?.hashCode() ?: 0)
            result = 31 * result + (albumArtist?.hashCode() ?: 0)
            result = 31 * result + (composer?.hashCode() ?: 0)
            result = 31 * result + (year?.hashCode() ?: 0)
            result = 31 * result + (comment?.hashCode() ?: 0)
            result = 31 * result + (lyrics?.hashCode() ?: 0)
            result = 31 * result + (artworkBytes?.contentHashCode() ?: 0)
            result = 31 * result + (artworkMimeType?.hashCode() ?: 0)
            return result
        }
    }

    fun embedMetadata(file: File, extension: String, metadata: TrackMetadata): Boolean {
        if (!file.exists() || !file.isFile || file.length() == 0L) return false
        return runCatching {
            when (extension.lowercase()) {
                "m4a", "mp4", "aac" -> embedMp4(file, metadata)
                "webm", "mkv", "mka" -> embedWebm(file, metadata)
                "mp3" -> embedMp3(file, metadata)
                else -> false
            }
        }.onFailure { e ->
            Log.w(TAG, "Failed to embed metadata into ${file.name}", e)
        }.getOrDefault(false)
    }

    fun extractArtwork(context: Context, uri: Uri): ByteArray? {
        val retrieverPicture = runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.embeddedPicture?.takeIf { it.isNotEmpty() }
            } finally {
                runCatching { retriever.release() }
            }
        }.getOrNull()

        if (retrieverPicture != null) return retrieverPicture

        return extractContainerMetadata(context, uri)?.artworkBytes
    }

    fun extractArtwork(file: File): ByteArray? {
        if (!file.exists() || !file.isFile || file.length() == 0L) return null
        return runCatching {
            FileInputStream(file).use { input ->
                extractContainerMetadataFromChannel(input.channel)?.artworkBytes
            }
        }.getOrNull()
    }

    fun extractMetadata(context: Context, uri: Uri): TrackMetadata? {
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var albumArtist: String? = null
        var composer: String? = null
        var year: String? = null
        var artwork: ByteArray? = null

        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }
                albumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)?.takeIf { it.isNotBlank() }
                composer = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COMPOSER)?.takeIf { it.isNotBlank() }
                year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)?.takeIf { it.isNotBlank() }
                artwork = retriever.embeddedPicture?.takeIf { it.isNotEmpty() }
            } finally {
                runCatching { retriever.release() }
            }
        }

        if (artwork == null || title == null || artist == null || album == null) {
            val containerMeta = extractContainerMetadata(context, uri)
            if (containerMeta != null) {
                title = title ?: containerMeta.title.takeIf { it.isNotBlank() }
                artist = artist ?: containerMeta.artist
                album = album ?: containerMeta.album
                albumArtist = albumArtist ?: containerMeta.albumArtist
                composer = composer ?: containerMeta.composer
                year = year ?: containerMeta.year
                artwork = artwork ?: containerMeta.artworkBytes
            }
        }

        val resolvedTitle = title ?: return if (artwork == null && artist == null && album == null) null else {
            TrackMetadata(
                title = "",
                artist = artist,
                album = album,
                albumArtist = albumArtist,
                composer = composer,
                year = year,
                artworkBytes = artwork,
                artworkMimeType = detectImageMimeType(artwork)
            )
        }

        return TrackMetadata(
            title = resolvedTitle,
            artist = artist,
            album = album,
            albumArtist = albumArtist,
            composer = composer,
            year = year,
            artworkBytes = artwork,
            artworkMimeType = detectImageMimeType(artwork)
        )
    }

    fun extractMetadata(file: File): TrackMetadata? {
        if (!file.exists() || !file.isFile || file.length() == 0L) return null
        return runCatching {
            FileInputStream(file).use { input ->
                extractContainerMetadataFromChannel(input.channel)
            }
        }.getOrNull()
    }

    private fun extractContainerMetadata(context: Context, uri: Uri): TrackMetadata? {
        return runCatching {
            when (uri.scheme) {
                "file" -> {
                    val path = uri.path ?: return@runCatching null
                    extractMetadata(File(path))
                }
                "content" -> {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        FileInputStream(pfd.fileDescriptor).use { input ->
                            extractContainerMetadataFromChannel(input.channel)
                        }
                    }
                }
                else -> null
            }
        }.getOrNull()
    }

    private fun extractContainerMetadataFromChannel(channel: FileChannel): TrackMetadata? {
        val fileSize = channel.size()
        if (fileSize < 12L) return null
        channel.position(0L)
        val probe = ByteArray(12)
        if (!readFully(channel, probe)) return null

        return when {
            probe[0] == 0x1A.toByte() && probe[1] == 0x45.toByte() &&
                probe[2] == 0xDF.toByte() && probe[3] == 0xA3.toByte() -> {
                extractMatroskaMetadata(channel, fileSize)
            }
            String(probe, 4, 4, StandardCharsets.ISO_8859_1) == "ftyp" -> {
                extractMp4Metadata(channel, fileSize)
            }
            probe[0] == 'I'.code.toByte() && probe[1] == 'D'.code.toByte() &&
                probe[2] == '3'.code.toByte() -> {
                extractId3v2Metadata(channel, fileSize, probe)
            }
            else -> null
        }
    }

    private fun extractMp4Metadata(channel: FileChannel, fileSize: Long): TrackMetadata? {
        var pos = 0L
        val headerBuf = ByteArray(16)
        while (pos + 8L <= fileSize) {
            channel.position(pos)
            if (!readBytes(channel, headerBuf, 8)) break
            val size32 = readIntBE(headerBuf, 0).toLong() and 0xFFFFFFFFL
            val type = String(headerBuf, 4, 4, StandardCharsets.ISO_8859_1)
            val headerSize: Int
            val boxSize: Long
            when (size32) {
                0L -> {
                    headerSize = 8
                    boxSize = fileSize - pos
                }
                1L -> {
                    if (!readBytes(channel, headerBuf, 8, 8)) break
                    headerSize = 16
                    boxSize = readLongBE(headerBuf, 8)
                }
                else -> {
                    headerSize = 8
                    boxSize = size32
                }
            }
            if (boxSize < headerSize) break
            if (type == "moov" && boxSize <= 32L * 1024L * 1024L) {
                val payload = ByteArray((boxSize - headerSize).toInt())
                channel.position(pos + headerSize)
                if (!readFully(channel, payload)) return null
                return parseMp4MoovMetadata(payload)
            }
            pos += boxSize
        }
        return null
    }

    private fun parseMp4MoovMetadata(moovPayload: ByteArray): TrackMetadata? {
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var albumArtist: String? = null
        var composer: String? = null
        var year: String? = null
        var comment: String? = null
        var lyrics: String? = null
        var artwork: ByteArray? = null
        var artworkMime: String? = null

        iterateMemoryBoxes(moovPayload, 0, moovPayload.size) { type, boxStart, boxSize, headerSize ->
            if (type == "udta") {
                iterateMemoryBoxes(moovPayload, boxStart + headerSize, boxStart + boxSize) { uType, uStart, uSize, uHdr ->
                    if (uType == "meta" && uSize > uHdr + 4) {
                        iterateMemoryBoxes(moovPayload, uStart + uHdr + 4, uStart + uSize) { mType, mStart, mSize, mHdr ->
                            if (mType == "ilst") {
                                iterateMemoryBoxes(moovPayload, mStart + mHdr, mStart + mSize) { itemType, iStart, iSize, iHdr ->
                                    iterateMemoryBoxes(moovPayload, iStart + iHdr, iStart + iSize) { dType, dStart, dSize, dHdr ->
                                        if (dType == "data" && dSize > dHdr + 8) {
                                            val dataType = readIntBE(moovPayload, dStart + dHdr)
                                            val valueStart = dStart + dHdr + 8
                                            val valueEnd = dStart + dSize
                                            if (itemType == "covr" && (dataType == 13 || dataType == 14 || dataType == 0)) {
                                                artwork = moovPayload.copyOfRange(valueStart, valueEnd)
                                                artworkMime = if (dataType == 14) "image/png" else detectImageMimeType(artwork)
                                            } else if (dataType == 1) {
                                                val text = String(moovPayload, valueStart, valueEnd - valueStart, StandardCharsets.UTF_8)
                                                when (itemType) {
                                                    "\u00A9nam" -> title = text
                                                    "\u00A9ART" -> artist = text
                                                    "aART" -> albumArtist = text
                                                    "\u00A9alb" -> album = text
                                                    "\u00A9wrt" -> composer = text
                                                    "\u00A9day" -> year = text
                                                    "\u00A9cmt" -> comment = text
                                                    "\u00A9lyr" -> lyrics = text
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (title == null && artist == null && album == null && artwork == null) return null
        return TrackMetadata(
            title = title.orEmpty(),
            artist = artist,
            album = album,
            albumArtist = albumArtist,
            composer = composer,
            year = year,
            comment = comment,
            lyrics = lyrics,
            artworkBytes = artwork,
            artworkMimeType = artworkMime
        )
    }

    private fun extractMatroskaMetadata(channel: FileChannel, fileSize: Long): TrackMetadata? {
        var pos = 0L
        var segmentDataStart = -1L
        var segmentEnd = fileSize

        while (pos < fileSize) {
            channel.position(pos)
            val id = readEbmlIdFromChannel(channel) ?: break
            val size = readEbmlSizeFromChannel(channel) ?: break
            val dataStart = channel.position()
            if (id == 0x18538067) {
                segmentDataStart = dataStart
                segmentEnd = if (size.isUnknown) fileSize else minOf(fileSize, dataStart + size.value)
                break
            }
            if (size.isUnknown) break
            pos = dataStart + size.value
        }

        if (segmentDataStart < 0L) return null

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var albumArtist: String? = null
        var composer: String? = null
        var year: String? = null
        var comment: String? = null
        var lyrics: String? = null
        var artwork: ByteArray? = null
        var artworkMime: String? = null

        pos = segmentDataStart
        while (pos < segmentEnd) {
            channel.position(pos)
            val id = readEbmlIdFromChannel(channel) ?: break
            val size = readEbmlSizeFromChannel(channel) ?: break
            val dataStart = channel.position()
            val payloadSize = if (size.isUnknown) segmentEnd - dataStart else size.value
            val nextPos = dataStart + payloadSize

            when (id) {
                0x1254C367 -> if (payloadSize in 1L..(4L * 1024L * 1024L)) {
                    val bytes = ByteArray(payloadSize.toInt())
                    if (readFully(channel, bytes)) {
                        parseMatroskaTags(bytes) { key, value ->
                            when (key.uppercase()) {
                                "TITLE" -> title = value
                                "ARTIST" -> artist = value
                                "ALBUM" -> album = value
                                "ALBUM_ARTIST" -> albumArtist = value
                                "COMPOSER" -> composer = value
                                "DATE_RELEASED" -> year = value
                                "COMMENT" -> comment = value
                                "LYRICS" -> lyrics = value
                            }
                        }
                    }
                }
                0x1941A469 -> if (payloadSize in 1L..(16L * 1024L * 1024L)) {
                    val bytes = ByteArray(payloadSize.toInt())
                    if (readFully(channel, bytes)) {
                        parseMatroskaAttachments(bytes)?.let { (artBytes, mime) ->
                            artwork = artBytes
                            artworkMime = mime
                        }
                    }
                }
            }

            if (size.isUnknown || nextPos <= pos) break
            pos = nextPos
        }

        if (title == null && artist == null && album == null && artwork == null) return null
        return TrackMetadata(
            title = title.orEmpty(),
            artist = artist,
            album = album,
            albumArtist = albumArtist,
            composer = composer,
            year = year,
            comment = comment,
            lyrics = lyrics,
            artworkBytes = artwork,
            artworkMimeType = artworkMime
        )
    }

    private fun extractId3v2Metadata(channel: FileChannel, fileSize: Long, probe: ByteArray): TrackMetadata? {
        val majorVersion = probe[3].toInt() and 0xFF
        if (majorVersion !in 3..4) return null
        val tagSize = ((probe[6].toInt() and 0x7F) shl 21) or
            ((probe[7].toInt() and 0x7F) shl 14) or
            ((probe[8].toInt() and 0x7F) shl 7) or
            (probe[9].toInt() and 0x7F)
        if (tagSize <= 0 || 10L + tagSize > fileSize || tagSize > 16 * 1024 * 1024) return null

        val payload = ByteArray(tagSize)
        channel.position(10L)
        if (!readFully(channel, payload)) return null

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var albumArtist: String? = null
        var composer: String? = null
        var year: String? = null
        var artwork: ByteArray? = null
        var artworkMime: String? = null

        var pos = 0
        while (pos + 10 <= payload.size) {
            if (payload[pos] == 0.toByte()) break
            val frameId = String(payload, pos, 4, StandardCharsets.ISO_8859_1)
            val frameSize = if (majorVersion == 4) {
                ((payload[pos + 4].toInt() and 0x7F) shl 21) or
                    ((payload[pos + 5].toInt() and 0x7F) shl 14) or
                    ((payload[pos + 6].toInt() and 0x7F) shl 7) or
                    (payload[pos + 7].toInt() and 0x7F)
            } else {
                readIntBE(payload, pos + 4)
            }
            pos += 10
            if (frameSize <= 0 || pos + frameSize > payload.size) break

            when (frameId) {
                "TIT2" -> title = decodeId3Text(payload, pos, frameSize)
                "TPE1" -> artist = decodeId3Text(payload, pos, frameSize)
                "TALB" -> album = decodeId3Text(payload, pos, frameSize)
                "TPE2" -> albumArtist = decodeId3Text(payload, pos, frameSize)
                "TCOM" -> composer = decodeId3Text(payload, pos, frameSize)
                "TYER", "TDRC" -> year = decodeId3Text(payload, pos, frameSize)
                "APIC" -> if (frameSize > 4) {
                    val encoding = payload[pos].toInt() and 0xFF
                    var idx = pos + 1
                    val frameEnd = pos + frameSize
                    while (idx < frameEnd && payload[idx] != 0.toByte()) idx++
                    val mime = String(payload, pos + 1, idx - (pos + 1), StandardCharsets.ISO_8859_1)
                    idx += 2 // null terminator + picture type byte
                    if (idx < frameEnd) {
                        if (encoding == 1 || encoding == 2) {
                            while (idx + 1 < frameEnd && (payload[idx] != 0.toByte() || payload[idx + 1] != 0.toByte())) {
                                idx += 2
                            }
                            idx += 2
                        } else {
                            while (idx < frameEnd && payload[idx] != 0.toByte()) idx++
                            idx += 1
                        }
                        if (idx < frameEnd) {
                            artwork = payload.copyOfRange(idx, frameEnd)
                            artworkMime = mime.takeIf { it.startsWith("image/") } ?: detectImageMimeType(artwork)
                        }
                    }
                }
            }
            pos += frameSize
        }

        if (title == null && artist == null && album == null && artwork == null) return null
        return TrackMetadata(
            title = title.orEmpty(),
            artist = artist,
            album = album,
            albumArtist = albumArtist,
            composer = composer,
            year = year,
            artworkBytes = artwork,
            artworkMimeType = artworkMime
        )
    }

    private fun decodeId3Text(data: ByteArray, start: Int, length: Int): String? {
        if (length <= 1) return null
        val encoding = data[start].toInt() and 0xFF
        val textStart = start + 1
        val textLen = length - 1
        val raw = when (encoding) {
            0 -> String(data, textStart, textLen, StandardCharsets.ISO_8859_1)
            1 -> String(data, textStart, textLen, StandardCharsets.UTF_16)
            2 -> String(data, textStart, textLen, StandardCharsets.UTF_16BE)
            3 -> String(data, textStart, textLen, StandardCharsets.UTF_8)
            else -> String(data, textStart, textLen, StandardCharsets.UTF_8)
        }
        return raw.trimEnd('\u0000').takeIf { it.isNotBlank() }
    }

    private inline fun iterateEbmlMemory(
        data: ByteArray,
        start: Int,
        end: Int,
        onElement: (id: Int, payloadStart: Int, payloadSize: Int) -> Unit
    ) {
        var pos = start
        while (pos < end) {
            val firstId = data[pos].toInt() and 0xFF
            var idMask = 0x80
            var idLen = 1
            while ((firstId and idMask) == 0 && idLen <= 4) {
                idMask = idMask shr 1
                idLen++
            }
            if (idLen > 4 || pos + idLen >= end) break
            var id = firstId
            for (i in 1 until idLen) {
                id = (id shl 8) or (data[pos + i].toInt() and 0xFF)
            }
            pos += idLen

            val firstSize = data[pos].toInt() and 0xFF
            var szMask = 0x80
            var szLen = 1
            while ((firstSize and szMask) == 0 && szLen <= 8) {
                szMask = szMask shr 1
                szLen++
            }
            if (szLen > 8 || pos + szLen > end) break
            var sizeVal = (firstSize and (szMask - 1)).toLong()
            for (i in 1 until szLen) {
                sizeVal = (sizeVal shl 8) or (data[pos + i].toInt() and 0xFF).toLong()
            }
            pos += szLen
            if (sizeVal < 0L || pos + sizeVal > end) break
            val payloadSize = sizeVal.toInt()
            onElement(id, pos, payloadSize)
            pos += payloadSize
        }
    }

    private inline fun parseMatroskaTags(
        tagsPayload: ByteArray,
        onSimpleTag: (name: String, value: String) -> Unit
    ) {
        iterateEbmlMemory(tagsPayload, 0, tagsPayload.size) { tagId, tagStart, tagSize ->
            if (tagId == 0x7373) {
                iterateEbmlMemory(tagsPayload, tagStart, tagStart + tagSize) { childId, childStart, childSize ->
                    if (childId == 0x67C8) {
                        var name: String? = null
                        var value: String? = null
                        iterateEbmlMemory(tagsPayload, childStart, childStart + childSize) { stId, stStart, stSize ->
                            when (stId) {
                                0x45A3 -> name = String(tagsPayload, stStart, stSize, StandardCharsets.UTF_8)
                                0x4487 -> value = String(tagsPayload, stStart, stSize, StandardCharsets.UTF_8)
                            }
                        }
                        val tagName = name
                        val tagValue = value
                        if (!tagName.isNullOrBlank() && tagValue != null) {
                            onSimpleTag(tagName, tagValue)
                        }
                    }
                }
            }
        }
    }

    private fun parseMatroskaAttachments(attachmentsPayload: ByteArray): Pair<ByteArray, String>? {
        var result: Pair<ByteArray, String>? = null
        iterateEbmlMemory(attachmentsPayload, 0, attachmentsPayload.size) { afId, afStart, afSize ->
            if (afId == 0x61A7 && result == null) {
                var mime: String? = null
                var data: ByteArray? = null
                iterateEbmlMemory(attachmentsPayload, afStart, afStart + afSize) { fId, fStart, fSize ->
                    when (fId) {
                        0x4660 -> mime = String(attachmentsPayload, fStart, fSize, StandardCharsets.ISO_8859_1)
                        0x465C -> data = attachmentsPayload.copyOfRange(fStart, fStart + fSize)
                    }
                }
                val bytes = data
                if (bytes != null && bytes.isNotEmpty()) {
                    val resolvedMime = mime?.takeIf { it.startsWith("image/") }
                        ?: detectImageMimeType(bytes)
                        ?: "image/jpeg"
                    result = bytes to resolvedMime
                }
            }
        }
        return result
    }

    private fun readEbmlIdFromChannel(channel: FileChannel): Int? {
        val buf = ByteBuffer.allocate(1)
        if (channel.read(buf) != 1) return null
        val first = buf.get(0).toInt() and 0xFF
        var mask = 0x80
        var length = 1
        while ((first and mask) == 0 && length <= 4) {
            mask = mask shr 1
            length++
        }
        if (length > 4) return null
        var value = first
        if (length > 1) {
            val rest = ByteBuffer.allocate(length - 1)
            while (rest.hasRemaining()) {
                if (channel.read(rest) <= 0) return null
            }
            rest.flip()
            repeat(length - 1) {
                value = (value shl 8) or (rest.get().toInt() and 0xFF)
            }
        }
        return value
    }

    private fun readEbmlSizeFromChannel(channel: FileChannel): EbmlVint? {
        val buf = ByteBuffer.allocate(1)
        if (channel.read(buf) != 1) return null
        val first = buf.get(0).toInt() and 0xFF
        var mask = 0x80
        var length = 1
        while ((first and mask) == 0 && length <= 8) {
            mask = mask shr 1
            length++
        }
        if (length > 8) return null
        var value = (first and (mask - 1)).toLong()
        var allOnes = (first and (mask - 1)) == (mask - 1)
        if (length > 1) {
            val rest = ByteBuffer.allocate(length - 1)
            while (rest.hasRemaining()) {
                if (channel.read(rest) <= 0) return null
            }
            rest.flip()
            repeat(length - 1) {
                val next = rest.get().toInt() and 0xFF
                if (next != 0xFF) allOnes = false
                value = (value shl 8) or next.toLong()
            }
        }
        return EbmlVint(value = value, byteLength = length, isUnknown = allOnes)
    }

    private fun readFully(channel: FileChannel, dst: ByteArray): Boolean {
        val buf = ByteBuffer.wrap(dst)
        while (buf.hasRemaining()) {
            if (channel.read(buf) <= 0) return false
        }
        return true
    }

    private fun readBytes(channel: FileChannel, dst: ByteArray, length: Int, offset: Int = 0): Boolean {
        val buf = ByteBuffer.wrap(dst, offset, length)
        while (buf.hasRemaining()) {
            if (channel.read(buf) <= 0) return false
        }
        return true
    }

    private fun detectImageMimeType(bytes: ByteArray?): String? {
        if (bytes == null || bytes.size < 4) return null
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return "image/jpeg"
        }
        if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) {
            return "image/png"
        }
        return null
    }

    // -------------------------------------------------------------------------
    // MP4 / M4A (iTunes moov -> udta -> meta -> ilst)
    // -------------------------------------------------------------------------

    private data class Mp4BoxHeader(
        val offset: Long,
        val size: Long,
        val headerSize: Int,
        val type: String
    )

    private fun readMp4BoxHeader(raf: RandomAccessFile, offset: Long, fileLength: Long): Mp4BoxHeader? {
        if (offset + 8L > fileLength) return null
        raf.seek(offset)
        val size32 = raf.readInt().toLong() and 0xFFFFFFFFL
        val typeBytes = ByteArray(4)
        raf.readFully(typeBytes)
        val type = String(typeBytes, StandardCharsets.ISO_8859_1)

        return when (size32) {
            0L -> Mp4BoxHeader(offset, fileLength - offset, 8, type)
            1L -> {
                if (offset + 16L > fileLength) return null
                val size64 = raf.readLong()
                if (size64 < 16L) return null
                Mp4BoxHeader(offset, size64, 16, type)
            }
            else -> {
                if (size32 < 8L) return null
                Mp4BoxHeader(offset, size32, 8, type)
            }
        }
    }

    private fun embedMp4(file: File, metadata: TrackMetadata): Boolean {
        val fileLength = file.length()
        val moovHeader = RandomAccessFile(file, "r").use { raf ->
            var pos = 0L
            var found: Mp4BoxHeader? = null
            while (pos + 8L <= fileLength) {
                val hdr = readMp4BoxHeader(raf, pos, fileLength) ?: break
                if (hdr.type == "moov") {
                    found = hdr
                    break
                }
                if (hdr.size <= 0L) break
                pos += hdr.size
            }
            found
        } ?: return false

        val oldMoovSize = moovHeader.size
        if (oldMoovSize > 32L * 1024L * 1024L) return false

        val oldMoovPayload = ByteArray((oldMoovSize - moovHeader.headerSize).toInt())
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(moovHeader.offset + moovHeader.headerSize)
            raf.readFully(oldMoovPayload)
        }

        val preservedMoovChildren = ByteArrayOutputStream()
        var existingUdtaPayload: ByteArray? = null
        iterateMemoryBoxes(oldMoovPayload, 0, oldMoovPayload.size) { type, start, size, headerSize ->
            if (type == "udta") {
                existingUdtaPayload = oldMoovPayload.copyOfRange(start + headerSize, start + size)
            } else {
                preservedMoovChildren.write(oldMoovPayload, start, size)
            }
        }

        val udtaChildren = ByteArrayOutputStream()
        existingUdtaPayload?.let { udtaBytes ->
            iterateMemoryBoxes(udtaBytes, 0, udtaBytes.size) { type, start, size, _ ->
                if (type != "meta") {
                    udtaChildren.write(udtaBytes, start, size)
                }
            }
        }

        val metaBox = buildMp4MetaBox(metadata)
        udtaChildren.write(metaBox)
        val udtaBox = wrapMp4Box("udta", udtaChildren.toByteArray())

        val newMoovPayload = preservedMoovChildren.toByteArray() + udtaBox
        val newMoovBytes = wrapMp4Box("moov", newMoovPayload)
        val newMoovSize = newMoovBytes.size.toLong()
        val delta = newMoovSize - oldMoovSize
        val oldMoovEnd = moovHeader.offset + oldMoovSize

        if (delta != 0L) {
            adjustMp4MoovChunkOffsets(newMoovBytes, 8, newMoovBytes.size, oldMoovEnd, delta)
        }

        val tempFile = File(file.parentFile, "${file.name}.tagtmp")
        try {
            RandomAccessFile(file, "r").use { raf ->
                FileOutputStream(tempFile, false).use { out ->
                    // 1. Copy everything before moov
                    copyRange(raf, out, 0L, moovHeader.offset)

                    // 2. Write updated moov
                    out.write(newMoovBytes)

                    // 3. Copy remaining top-level boxes after moov, adjusting tfhd base_data_offset if present
                    var pos = oldMoovEnd
                    while (pos < fileLength) {
                        val hdr = readMp4BoxHeader(raf, pos, fileLength)
                        if (hdr == null) {
                            copyRange(raf, out, pos, fileLength - pos)
                            break
                        }
                        if (delta != 0L && hdr.type == "moof" && hdr.size <= 16L * 1024L * 1024L) {
                            val moofBytes = ByteArray(hdr.size.toInt())
                            raf.seek(hdr.offset)
                            raf.readFully(moofBytes)
                            adjustMp4MoofBaseOffsets(moofBytes, hdr.headerSize, moofBytes.size, oldMoovEnd, delta)
                            out.write(moofBytes)
                        } else {
                            copyRange(raf, out, hdr.offset, hdr.size)
                        }
                        pos += hdr.size
                    }
                    out.flush()
                    out.fd.sync()
                }
            }

            if (!replaceFile(tempFile, file)) {
                tempFile.delete()
                return false
            }
            return true
        } catch (e: Exception) {
            tempFile.delete()
            throw e
        }
    }

    private inline fun iterateMemoryBoxes(
        data: ByteArray,
        startOffset: Int,
        endOffset: Int,
        onBox: (type: String, boxStart: Int, boxSize: Int, headerSize: Int) -> Unit
    ) {
        var pos = startOffset
        while (pos + 8 <= endOffset) {
            val size32 = readIntBE(data, pos).toLong() and 0xFFFFFFFFL
            val type = String(data, pos + 4, 4, StandardCharsets.ISO_8859_1)
            val headerSize: Int
            val boxSizeLong: Long
            when (size32) {
                0L -> {
                    headerSize = 8
                    boxSizeLong = (endOffset - pos).toLong()
                }
                1L -> {
                    if (pos + 16 > endOffset) break
                    headerSize = 16
                    boxSizeLong = readLongBE(data, pos + 8)
                }
                else -> {
                    headerSize = 8
                    boxSizeLong = size32
                }
            }
            if (boxSizeLong < headerSize || pos + boxSizeLong > endOffset) break
            val boxSize = boxSizeLong.toInt()
            onBox(type, pos, boxSize, headerSize)
            pos += boxSize
        }
    }

    private fun adjustMp4MoovChunkOffsets(
        data: ByteArray,
        start: Int,
        end: Int,
        oldMoovEnd: Long,
        delta: Long
    ) {
        iterateMemoryBoxes(data, start, end) { type, boxStart, boxSize, headerSize ->
            val payloadStart = boxStart + headerSize
            val boxEnd = boxStart + boxSize
            when (type) {
                "trak", "mdia", "minf", "stbl" -> {
                    adjustMp4MoovChunkOffsets(data, payloadStart, boxEnd, oldMoovEnd, delta)
                }
                "stco" -> {
                    if (payloadStart + 8 <= boxEnd) {
                        val count = readIntBE(data, payloadStart + 4)
                        var entryPos = payloadStart + 8
                        repeat(count) {
                            if (entryPos + 4 > boxEnd) return@repeat
                            val oldOffset = readIntBE(data, entryPos).toLong() and 0xFFFFFFFFL
                            if (oldOffset >= oldMoovEnd) {
                                val newOffset = oldOffset + delta
                                if (newOffset in 0L..0xFFFFFFFFL) {
                                    writeIntBE(data, entryPos, newOffset.toInt())
                                }
                            }
                            entryPos += 4
                        }
                    }
                }
                "co64" -> {
                    if (payloadStart + 8 <= boxEnd) {
                        val count = readIntBE(data, payloadStart + 4)
                        var entryPos = payloadStart + 8
                        repeat(count) {
                            if (entryPos + 8 > boxEnd) return@repeat
                            val oldOffset = readLongBE(data, entryPos)
                            if (oldOffset >= oldMoovEnd) {
                                writeLongBE(data, entryPos, oldOffset + delta)
                            }
                            entryPos += 8
                        }
                    }
                }
            }
        }
    }

    private fun adjustMp4MoofBaseOffsets(
        data: ByteArray,
        start: Int,
        end: Int,
        oldMoovEnd: Long,
        delta: Long
    ) {
        iterateMemoryBoxes(data, start, end) { type, boxStart, boxSize, headerSize ->
            val payloadStart = boxStart + headerSize
            val boxEnd = boxStart + boxSize
            when (type) {
                "traf" -> adjustMp4MoofBaseOffsets(data, payloadStart, boxEnd, oldMoovEnd, delta)
                "tfhd" -> {
                    if (payloadStart + 8 <= boxEnd) {
                        val flags = ((data[payloadStart + 1].toInt() and 0xFF) shl 16) or
                            ((data[payloadStart + 2].toInt() and 0xFF) shl 8) or
                            (data[payloadStart + 3].toInt() and 0xFF)
                        if ((flags and 0x000001) != 0 && payloadStart + 16 <= boxEnd) {
                            val baseOffset = readLongBE(data, payloadStart + 8)
                            if (baseOffset >= oldMoovEnd) {
                                writeLongBE(data, payloadStart + 8, baseOffset + delta)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun buildMp4MetaBox(metadata: TrackMetadata): ByteArray {
        val hdlr = ByteArrayOutputStream().apply {
            writeIntBE(0) // version + flags
            writeIntBE(0) // pre_defined
            write("mdir".toByteArray(StandardCharsets.ISO_8859_1))
            write("appl".toByteArray(StandardCharsets.ISO_8859_1))
            write(ByteArray(8)) // reserved
            write(0) // null-terminated empty name
        }.toByteArray().let { wrapMp4Box("hdlr", it) }

        val ilstChildren = ByteArrayOutputStream()
        fun addTextTag(tag: ByteArray, value: String?) {
            val clean = value?.trim()?.takeIf { it.isNotEmpty() } ?: return
            ilstChildren.write(buildMp4IlstDataItem(tag, 1, clean.toByteArray(StandardCharsets.UTF_8)))
        }

        addTextTag(itunesTag("nam"), metadata.title)
        addTextTag(itunesTag("ART"), metadata.artist)
        addTextTag(rawTag("aART"), metadata.albumArtist ?: metadata.artist)
        addTextTag(itunesTag("alb"), metadata.album)
        addTextTag(itunesTag("wrt"), metadata.composer)
        addTextTag(itunesTag("day"), metadata.year)
        addTextTag(itunesTag("cmt"), metadata.comment)
        addTextTag(itunesTag("lyr"), metadata.lyrics)
        addTextTag(itunesTag("too"), "SoundPod")

        metadata.artworkBytes?.takeIf { it.isNotEmpty() }?.let { artBytes ->
            val dataType = if (metadata.artworkMimeType == "image/png") 14 else 13
            ilstChildren.write(buildMp4IlstDataItem(rawTag("covr"), dataType, artBytes))
        }

        val ilst = wrapMp4Box("ilst", ilstChildren.toByteArray())

        val metaPayload = ByteArrayOutputStream().apply {
            writeIntBE(0) // FullBox version + flags
            write(hdlr)
            write(ilst)
        }.toByteArray()

        return wrapMp4Box("meta", metaPayload)
    }

    private fun itunesTag(threeChars: String): ByteArray {
        val suffix = threeChars.toByteArray(StandardCharsets.ISO_8859_1)
        return byteArrayOf(0xA9.toByte(), suffix[0], suffix[1], suffix[2])
    }

    private fun rawTag(fourChars: String): ByteArray =
        fourChars.toByteArray(StandardCharsets.ISO_8859_1)

    private fun buildMp4IlstDataItem(tag: ByteArray, dataType: Int, valueBytes: ByteArray): ByteArray {
        val dataPayloadSize = 8 + valueBytes.size
        val dataBoxSize = 8 + dataPayloadSize
        val itemSize = 8 + dataBoxSize
        return ByteArrayOutputStream(itemSize).apply {
            writeIntBE(itemSize)
            write(tag)
            writeIntBE(dataBoxSize)
            write("data".toByteArray(StandardCharsets.ISO_8859_1))
            writeIntBE(dataType)
            writeIntBE(0) // locale
            write(valueBytes)
        }.toByteArray()
    }

    private fun wrapMp4Box(type: String, payload: ByteArray): ByteArray {
        val size = 8 + payload.size
        return ByteArrayOutputStream(size).apply {
            writeIntBE(size)
            write(type.toByteArray(StandardCharsets.ISO_8859_1))
            write(payload)
        }.toByteArray()
    }

    // -------------------------------------------------------------------------
    // WebM / Matroska (Segment -> Tags + Attachments)
    // -------------------------------------------------------------------------

    private data class EbmlVint(
        val value: Long,
        val byteLength: Int,
        val isUnknown: Boolean
    )

    private fun readEbmlId(raf: RandomAccessFile): Int? {
        val first = raf.read()
        if (first == -1) return null
        var mask = 0x80
        var length = 1
        while ((first and mask) == 0 && length <= 4) {
            mask = mask shr 1
            length++
        }
        if (length > 4) return null
        var value = first
        for (i in 1 until length) {
            val next = raf.read()
            if (next == -1) return null
            value = (value shl 8) or next
        }
        return value
    }

    private fun readEbmlSize(raf: RandomAccessFile): EbmlVint? {
        val first = raf.read()
        if (first == -1) return null
        var mask = 0x80
        var length = 1
        while ((first and mask) == 0 && length <= 8) {
            mask = mask shr 1
            length++
        }
        if (length > 8) return null
        var value = (first and (mask - 1)).toLong()
        var allOnes = (first and (mask - 1)) == (mask - 1)
        for (i in 1 until length) {
            val next = raf.read()
            if (next == -1) return null
            if (next != 0xFF) allOnes = false
            value = (value shl 8) or next.toLong()
        }
        return EbmlVint(value = value, byteLength = length, isUnknown = allOnes)
    }

    private fun embedWebm(file: File, metadata: TrackMetadata): Boolean {
        val fileLength = file.length()
        val segmentInfo = RandomAccessFile(file, "r").use { raf ->
            var pos = 0L
            var result: Triple<Long, EbmlVint, Long>? = null
            while (pos < fileLength) {
                raf.seek(pos)
                val id = readEbmlId(raf) ?: break
                val sizeOffset = raf.filePointer
                val size = readEbmlSize(raf) ?: break
                val dataStart = raf.filePointer
                if (id == 0x18538067) { // Segment
                    result = Triple(sizeOffset, size, dataStart)
                    break
                }
                if (size.isUnknown) break
                pos = dataStart + size.value
            }
            result
        } ?: return false

        val (segmentSizeOffset, segmentVint, segmentDataStart) = segmentInfo

        val tagsElement = buildMatroskaTags(metadata)
        val attachmentsElement = metadata.artworkBytes
            ?.takeIf { it.isNotEmpty() }
            ?.let { buildMatroskaAttachments(it, metadata.artworkMimeType ?: "image/jpeg") }

        val appended = ByteArrayOutputStream().apply {
            if (tagsElement.isNotEmpty()) write(tagsElement)
            if (attachmentsElement != null) write(attachmentsElement)
        }.toByteArray()

        if (appended.isEmpty()) return false

        if (segmentVint.isUnknown) {
            FileOutputStream(file, true).use { out ->
                out.write(appended)
                out.flush()
                out.fd.sync()
            }
            return true
        }

        val currentSegmentEnd = segmentDataStart + segmentVint.value
        val newSegmentDataSize = (fileLength - segmentDataStart).coerceAtLeast(segmentVint.value) + appended.size
        val maxForWidth = (1L shl (7 * segmentVint.byteLength)) - 2L

        if (newSegmentDataSize <= maxForWidth && currentSegmentEnd <= fileLength) {
            val encodedSize = encodeEbmlVintFixedWidth(newSegmentDataSize, segmentVint.byteLength)
            RandomAccessFile(file, "rw").use { raf ->
                raf.seek(segmentSizeOffset)
                raf.write(encodedSize)
                raf.seek(fileLength)
                raf.write(appended)
                raf.fd.sync()
            }
            return true
        }

        return false
    }

    private fun buildMatroskaTags(metadata: TrackMetadata): ByteArray {
        val tagChildren = ByteArrayOutputStream()

        // Targets -> TargetTypeValue (30 = Track)
        val targetTypeValue = ebmlElement(0x68CA, byteArrayOf(30))
        tagChildren.write(ebmlElement(0x63C0, targetTypeValue))

        fun addSimpleTag(name: String, value: String?) {
            val clean = value?.trim()?.takeIf { it.isNotEmpty() } ?: return
            val payload = ByteArrayOutputStream().apply {
                write(ebmlElement(0x45A3, name.toByteArray(StandardCharsets.UTF_8)))
                write(ebmlElement(0x4487, clean.toByteArray(StandardCharsets.UTF_8)))
            }.toByteArray()
            tagChildren.write(ebmlElement(0x67C8, payload))
        }

        addSimpleTag("TITLE", metadata.title)
        addSimpleTag("ARTIST", metadata.artist)
        addSimpleTag("ALBUM", metadata.album)
        addSimpleTag("ALBUM_ARTIST", metadata.albumArtist ?: metadata.artist)
        addSimpleTag("COMPOSER", metadata.composer)
        addSimpleTag("DATE_RELEASED", metadata.year)
        addSimpleTag("COMMENT", metadata.comment)
        addSimpleTag("LYRICS", metadata.lyrics)
        addSimpleTag("ENCODER", "SoundPod")

        val tagElement = ebmlElement(0x7373, tagChildren.toByteArray())
        return ebmlElement(0x1254C367, tagElement)
    }

    private fun buildMatroskaAttachments(artworkBytes: ByteArray, mimeType: String): ByteArray {
        val fileName = if (mimeType == "image/png") "cover.png" else "cover.jpg"
        val attachedFilePayload = ByteArrayOutputStream().apply {
            write(ebmlElement(0x467E, "Cover".toByteArray(StandardCharsets.UTF_8)))
            write(ebmlElement(0x466E, fileName.toByteArray(StandardCharsets.UTF_8)))
            write(ebmlElement(0x4660, mimeType.toByteArray(StandardCharsets.ISO_8859_1)))
            write(ebmlElement(0x465C, artworkBytes))
            write(ebmlElement(0x46AE, byteArrayOf(1))) // FileUID
        }.toByteArray()
        val attachedFile = ebmlElement(0x61A7, attachedFilePayload)
        return ebmlElement(0x1941A469, attachedFile)
    }

    private fun ebmlElement(id: Int, payload: ByteArray): ByteArray {
        val idBytes = encodeEbmlId(id)
        val sizeBytes = encodeEbmlVintMinWidth(payload.size.toLong())
        return ByteArrayOutputStream(idBytes.size + sizeBytes.size + payload.size).apply {
            write(idBytes)
            write(sizeBytes)
            write(payload)
        }.toByteArray()
    }

    private fun encodeEbmlId(id: Int): ByteArray {
        return when {
            id <= 0xFF -> byteArrayOf(id.toByte())
            id <= 0xFFFF -> byteArrayOf((id ushr 8).toByte(), id.toByte())
            id <= 0xFFFFFF -> byteArrayOf((id ushr 16).toByte(), (id ushr 8).toByte(), id.toByte())
            else -> byteArrayOf((id ushr 24).toByte(), (id ushr 16).toByte(), (id ushr 8).toByte(), id.toByte())
        }
    }

    private fun encodeEbmlVintMinWidth(value: Long): ByteArray {
        var width = 1
        while (width < 8) {
            val max = (1L shl (7 * width)) - 2L
            if (value <= max) break
            width++
        }
        return encodeEbmlVintFixedWidth(value, width)
    }

    private fun encodeEbmlVintFixedWidth(value: Long, width: Int): ByteArray {
        val result = ByteArray(width)
        var v = value
        for (i in width - 1 downTo 0) {
            result[i] = (v and 0xFFL).toByte()
            v = v ushr 8
        }
        val marker = 1 shl (8 - width)
        result[0] = (result[0].toInt() or marker).toByte()
        return result
    }

    // -------------------------------------------------------------------------
    // MP3 (ID3v2.3)
    // -------------------------------------------------------------------------

    private fun embedMp3(file: File, metadata: TrackMetadata): Boolean {
        val frames = ByteArrayOutputStream()

        fun addTextFrame(frameId: String, value: String?) {
            val clean = value?.trim()?.takeIf { it.isNotEmpty() } ?: return
            val textBytes = clean.toByteArray(StandardCharsets.UTF_16LE)
            val payload = ByteArrayOutputStream(3 + textBytes.size).apply {
                write(0x01) // UTF-16 with BOM
                write(0xFF)
                write(0xFE)
                write(textBytes)
            }.toByteArray()
            frames.write(buildId3v23Frame(frameId, payload))
        }

        addTextFrame("TIT2", metadata.title)
        addTextFrame("TPE1", metadata.artist)
        addTextFrame("TPE2", metadata.albumArtist ?: metadata.artist)
        addTextFrame("TALB", metadata.album)
        addTextFrame("TCOM", metadata.composer)
        addTextFrame("TYER", metadata.year?.take(4))
        addTextFrame("TSSE", "SoundPod")

        metadata.comment?.trim()?.takeIf { it.isNotEmpty() }?.let { comment ->
            val commentBytes = comment.toByteArray(StandardCharsets.UTF_16LE)
            val payload = ByteArrayOutputStream(9 + commentBytes.size).apply {
                write(0x01) // UTF-16 with BOM
                write("eng".toByteArray(StandardCharsets.ISO_8859_1))
                write(0xFF)
                write(0xFE)
                write(0x00) // empty short content descriptor
                write(0x00)
                write(0xFF)
                write(0xFE)
                write(commentBytes)
            }.toByteArray()
            frames.write(buildId3v23Frame("COMM", payload))
        }

        metadata.lyrics?.trim()?.takeIf { it.isNotEmpty() }?.let { lyrics ->
            val lyricsBytes = lyrics.toByteArray(StandardCharsets.UTF_16LE)
            val payload = ByteArrayOutputStream(9 + lyricsBytes.size).apply {
                write(0x01) // UTF-16 with BOM
                write("eng".toByteArray(StandardCharsets.ISO_8859_1))
                write(0xFF)
                write(0xFE)
                write(0x00) // empty content descriptor
                write(0x00)
                write(0xFF)
                write(0xFE)
                write(lyricsBytes)
            }.toByteArray()
            frames.write(buildId3v23Frame("USLT", payload))
        }

        metadata.artworkBytes?.takeIf { it.isNotEmpty() }?.let { artBytes ->
            val mime = metadata.artworkMimeType ?: "image/jpeg"
            val payload = ByteArrayOutputStream(4 + mime.length + artBytes.size).apply {
                write(0x00) // ISO-8859-1
                write(mime.toByteArray(StandardCharsets.ISO_8859_1))
                write(0x00) // MIME null terminator
                write(0x03) // Front cover
                write(0x00) // empty description
                write(artBytes)
            }.toByteArray()
            frames.write(buildId3v23Frame("APIC", payload))
        }

        val frameBytes = frames.toByteArray()
        if (frameBytes.isEmpty()) return false

        val id3Header = ByteArrayOutputStream(10 + frameBytes.size).apply {
            write("ID3".toByteArray(StandardCharsets.ISO_8859_1))
            write(0x03) // v2.3
            write(0x00)
            write(0x00) // flags
            write(encodeSynchsafeInt(frameBytes.size))
            write(frameBytes)
        }.toByteArray()

        val audioStartOffset = detectExistingId3v2Length(file)
        val tempFile = File(file.parentFile, "${file.name}.tagtmp")
        try {
            FileInputStream(file).use { input ->
                var skipped = 0L
                while (skipped < audioStartOffset) {
                    val s = input.skip(audioStartOffset - skipped)
                    if (s <= 0L) break
                    skipped += s
                }
                FileOutputStream(tempFile, false).use { out ->
                    out.write(id3Header)
                    input.copyTo(out)
                    out.flush()
                    out.fd.sync()
                }
            }
            if (!replaceFile(tempFile, file)) {
                tempFile.delete()
                return false
            }
            return true
        } catch (e: Exception) {
            tempFile.delete()
            throw e
        }
    }

    private fun buildId3v23Frame(frameId: String, payload: ByteArray): ByteArray {
        return ByteArrayOutputStream(10 + payload.size).apply {
            write(frameId.toByteArray(StandardCharsets.ISO_8859_1))
            writeIntBE(payload.size)
            write(0x00)
            write(0x00)
            write(payload)
        }.toByteArray()
    }

    private fun detectExistingId3v2Length(file: File): Long {
        if (file.length() < 10L) return 0L
        val header = ByteArray(10)
        FileInputStream(file).use { input ->
            if (input.read(header) != 10) return 0L
        }
        if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) {
            return 0L
        }
        val flags = header[5].toInt() and 0xFF
        val hasFooter = (flags and 0x10) != 0
        val tagSize = ((header[6].toInt() and 0x7F) shl 21) or
            ((header[7].toInt() and 0x7F) shl 14) or
            ((header[8].toInt() and 0x7F) shl 7) or
            (header[9].toInt() and 0x7F)
        return (10L + tagSize + if (hasFooter) 10L else 0L).coerceAtMost(file.length())
    }

    private fun encodeSynchsafeInt(value: Int): ByteArray {
        return byteArrayOf(
            ((value ushr 21) and 0x7F).toByte(),
            ((value ushr 14) and 0x7F).toByte(),
            ((value ushr 7) and 0x7F).toByte(),
            (value and 0x7F).toByte()
        )
    }

    // -------------------------------------------------------------------------
    // Shared Helpers
    // -------------------------------------------------------------------------

    private fun copyRange(raf: RandomAccessFile, out: FileOutputStream, start: Long, length: Long) {
        if (length <= 0L) return
        raf.seek(start)
        val buffer = ByteArray(64 * 1024)
        var remaining = length
        while (remaining > 0L) {
            val toRead = minOf(remaining, buffer.size.toLong()).toInt()
            val read = raf.read(buffer, 0, toRead)
            if (read == -1) break
            out.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun replaceFile(source: File, destination: File): Boolean {
        if (destination.exists() && !destination.delete()) {
            return false
        }
        if (source.renameTo(destination)) return true
        source.copyTo(destination, overwrite = true)
        source.delete()
        return destination.exists()
    }

    private fun readIntBE(data: ByteArray, offset: Int): Int {
        return ByteBuffer.wrap(data, offset, 4).order(ByteOrder.BIG_ENDIAN).int
    }

    private fun readLongBE(data: ByteArray, offset: Int): Long {
        return ByteBuffer.wrap(data, offset, 8).order(ByteOrder.BIG_ENDIAN).long
    }

    private fun writeIntBE(data: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(data, offset, 4).order(ByteOrder.BIG_ENDIAN).putInt(value)
    }

    private fun writeLongBE(data: ByteArray, offset: Int, value: Long) {
        ByteBuffer.wrap(data, offset, 8).order(ByteOrder.BIG_ENDIAN).putLong(value)
    }

    private fun ByteArrayOutputStream.writeIntBE(value: Int) {
        write((value ushr 24) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 8) and 0xFF)
        write(value and 0xFF)
    }
}
