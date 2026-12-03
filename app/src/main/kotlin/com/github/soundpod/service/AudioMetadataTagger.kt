package com.github.soundpod.service

import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
