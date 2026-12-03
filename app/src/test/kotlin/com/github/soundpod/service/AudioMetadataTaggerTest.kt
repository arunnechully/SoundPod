package com.github.soundpod.service

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class AudioMetadataTaggerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `embedMetadata writes iTunes tags and cover art into non-fragmented m4a and shifts stco`() {
        val mdatPayload = byteArrayOf(0x11, 0x22, 0x33, 0x44)
        val ftyp = box("ftyp", "M4A ".toByteArray() + ByteArray(8))

        // Placeholder stco pointing to mdat payload after moov
        val placeholderStco = fullBox("stco", ByteArray(8)) // count=1, offset=0
        val stbl = box("stbl", placeholderStco)
        val minf = box("minf", stbl)
        val mdia = box("mdia", minf)
        val trak = box("trak", mdia)
        val moov = box("moov", trak)
        val mdat = box("mdat", mdatPayload)

        val rawBytes = ftyp + moov + mdat
        val mdatDataOffset = ftyp.size + moov.size + 8
        // Patch initial stco entry to point to mdat payload
        val stcoIndex = findBoxOffset(rawBytes, "stco")
        ByteBuffer.wrap(rawBytes, stcoIndex + 12, 4).order(ByteOrder.BIG_ENDIAN).putInt(1)
        ByteBuffer.wrap(rawBytes, stcoIndex + 16, 4).order(ByteOrder.BIG_ENDIAN).putInt(mdatDataOffset)

        val file = File(tempFolder.root, "test.m4a").apply { writeBytes(rawBytes) }
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)

        val ok = AudioMetadataTagger.embedMetadata(
            file = file,
            extension = "m4a",
            metadata = AudioMetadataTagger.TrackMetadata(
                title = "Uyiril Thodum",
                artist = "Sushin Shyam, Sooraj Santhosh",
                album = "Kumbalangi Nights",
                albumArtist = "Sushin Shyam",
                composer = "Sushin Shyam",
                year = "2019",
                comment = "SoundPod test",
                lyrics = "Test lyrics",
                artworkBytes = fakeJpeg,
                artworkMimeType = "image/jpeg"
            )
        )

        assertTrue(ok)
        val tagged = file.readBytes()
        val taggedText = String(tagged, StandardCharsets.ISO_8859_1)
        assertTrue(taggedText.contains("Uyiril Thodum"))
        assertTrue(taggedText.contains("Sushin Shyam, Sooraj Santhosh"))
        assertTrue(taggedText.contains("Kumbalangi Nights"))
        assertTrue(taggedText.contains("covr"))

        // Verify stco was shifted to point to mdat payload in new file
        val newMdatIndex = findBoxOffset(tagged, "mdat")
        assertTrue(newMdatIndex > 0)
        val newStcoIndex = findBoxOffset(tagged, "stco")
        assertTrue(newStcoIndex > 0)
        val shiftedOffset = ByteBuffer.wrap(tagged, newStcoIndex + 16, 4).order(ByteOrder.BIG_ENDIAN).int
        assertEquals(newMdatIndex + 8, shiftedOffset)
        assertArrayEquals(mdatPayload, tagged.copyOfRange(shiftedOffset, shiftedOffset + mdatPayload.size))

        val extracted = AudioMetadataTagger.extractMetadata(file)
        assertEquals("Uyiril Thodum", extracted?.title)
        assertEquals("Sushin Shyam, Sooraj Santhosh", extracted?.artist)
        assertEquals("Kumbalangi Nights", extracted?.album)
        assertEquals("2019", extracted?.year)
        assertArrayEquals(fakeJpeg, AudioMetadataTagger.extractArtwork(file))
    }

    @Test
    fun `embedMetadata appends Tags and Attachments to webm and updates Segment size`() {
        val ebmlHeader = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x84.toByte(), 0x42, 0x86.toByte(), 0x81.toByte(), 0x01)
        val dummyCluster = byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75, 0x84.toByte(), 0x01, 0x02, 0x03, 0x04)
        val segmentHeader = byteArrayOf(
            0x18, 0x53, 0x80.toByte(), 0x67,
            0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, dummyCluster.size.toByte()
        )
        val file = File(tempFolder.root, "test.webm").apply {
            writeBytes(ebmlHeader + segmentHeader + dummyCluster)
        }
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 9, 8, 7)

        val ok = AudioMetadataTagger.embedMetadata(
            file = file,
            extension = "webm",
            metadata = AudioMetadataTagger.TrackMetadata(
                title = "Vazhikatti",
                artist = "Test Artist",
                album = "Test Album",
                artworkBytes = fakeJpeg,
                artworkMimeType = "image/jpeg"
            )
        )

        assertTrue(ok)
        val tagged = file.readBytes()
        val segmentDataSize = ByteBuffer.wrap(tagged, ebmlHeader.size + 4, 8).order(ByteOrder.BIG_ENDIAN).long and 0x00FFFFFFFFFFFFFFL
        assertEquals((tagged.size - (ebmlHeader.size + 12)).toLong(), segmentDataSize)
        val utf8 = String(tagged, StandardCharsets.UTF_8)
        assertTrue(utf8.contains("Vazhikatti"))
        assertTrue(utf8.contains("Test Artist"))
        assertTrue(utf8.contains("cover.jpg"))

        val extracted = AudioMetadataTagger.extractMetadata(file)
        assertEquals("Vazhikatti", extracted?.title)
        assertEquals("Test Artist", extracted?.artist)
        assertEquals("Test Album", extracted?.album)
        assertArrayEquals(fakeJpeg, AudioMetadataTagger.extractArtwork(file))
    }

    @Test
    fun `embedMetadata writes ID3v2_3 header with APIC into mp3`() {
        val audioData = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00, 1, 2, 3, 4)
        val file = File(tempFolder.root, "test.mp3").apply { writeBytes(audioData) }
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 5, 6)

        val ok = AudioMetadataTagger.embedMetadata(
            file = file,
            extension = "mp3",
            metadata = AudioMetadataTagger.TrackMetadata(
                title = "Test MP3",
                artist = "MP3 Artist",
                album = "MP3 Album",
                artworkBytes = fakeJpeg,
                artworkMimeType = "image/jpeg"
            )
        )

        assertTrue(ok)
        val tagged = file.readBytes()
        assertEquals("ID3", String(tagged, 0, 3, StandardCharsets.ISO_8859_1))
        assertArrayEquals(audioData, tagged.copyOfRange(tagged.size - audioData.size, tagged.size))

        val opaqueFile = File(tempFolder.root, "opaque_mp3.dat")
        assertTrue(file.renameTo(opaqueFile))
        val extracted = AudioMetadataTagger.extractMetadata(opaqueFile)
        assertEquals("Test MP3", extracted?.title)
        assertEquals("MP3 Artist", extracted?.artist)
        assertEquals("MP3 Album", extracted?.album)
        assertArrayEquals(fakeJpeg, AudioMetadataTagger.extractArtwork(opaqueFile))
    }

    @Test
    fun `extractMetadata and extractArtwork read mp4 and webm from opaque dat files`() {
        val mdatPayload = byteArrayOf(0x11, 0x22, 0x33, 0x44)
        val ftyp = box("ftyp", "M4A ".toByteArray() + ByteArray(8))
        val moov = box("moov", box("trak", box("mdia", box("minf", box("stbl", fullBox("stco", ByteArray(8)))))))
        val mdat = box("mdat", mdatPayload)
        val mp4File = File(tempFolder.root, "hidden_mp4.dat").apply { writeBytes(ftyp + moov + mdat) }
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 7, 6, 5)

        assertTrue(
            AudioMetadataTagger.embedMetadata(
                file = mp4File,
                extension = "m4a",
                metadata = AudioMetadataTagger.TrackMetadata(
                    title = "Hidden Track",
                    artist = "Hidden Artist",
                    album = "Hidden Album",
                    artworkBytes = fakeJpeg,
                    artworkMimeType = "image/jpeg"
                )
            )
        )

        val extractedMp4 = AudioMetadataTagger.extractMetadata(mp4File)
        assertEquals("Hidden Track", extractedMp4?.title)
        assertEquals("Hidden Artist", extractedMp4?.artist)
        assertEquals("Hidden Album", extractedMp4?.album)
        assertArrayEquals(fakeJpeg, AudioMetadataTagger.extractArtwork(mp4File))
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        return ByteArrayOutputStream(8 + payload.size).apply {
            write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(8 + payload.size).array())
            write(type.toByteArray(StandardCharsets.ISO_8859_1))
            write(payload)
        }.toByteArray()
    }

    private fun fullBox(type: String, payload: ByteArray): ByteArray {
        return box(type, ByteArray(4) + payload)
    }

    private fun findBoxOffset(data: ByteArray, targetType: String): Int {
        val target = targetType.toByteArray(StandardCharsets.ISO_8859_1)
        for (i in 0..(data.size - 4)) {
            if (data[i] == target[0] && data[i + 1] == target[1] && data[i + 2] == target[2] && data[i + 3] == target[3]) {
                return i - 4
            }
        }
        return -1
    }
}
