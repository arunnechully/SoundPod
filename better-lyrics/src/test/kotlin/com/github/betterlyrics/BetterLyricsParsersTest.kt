package com.github.betterlyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BetterLyricsParsersTest {

    @Test
    fun `parses word-synced TTML with split syllables, mm ss timestamps, and background vocals`() {
        val sampleTtml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" itunes:timing="Word" xml:lang="en">
              <head>
                <metadata>
                  <iTunesMetadata xmlns="http://music.apple.com/lyric-ttml-internal">
                    <songwriters>
                      <songwriter>Abel Tesfaye</songwriter>
                    </songwriters>
                  </iTunesMetadata>
                </metadata>
              </head>
              <body dur="3:21.570">
                <div begin="27.395" end="2:23.809" itunes:songPart="Verse">
                  <p begin="27.395" end="28.960" itunes:key="L1" ttm:agent="v1">
                    <span begin="27.395" end="27.549">I</span> <span begin="27.549" end="27.740">been</span> <span begin="27.740" end="28.077">tryna</span> <span begin="28.077" end="28.960">call</span>
                  </p>
                  <p begin="30.189" end="32.529" itunes:key="L2" ttm:agent="v1">
                    <span begin="30.189" end="30.396">long</span> <span begin="31.839" end="31.996">e</span><span begin="31.996" end="32.529">nough</span>
                  </p>
                  <p begin="2:19.610" end="2:23.809" itunes:key="L27" ttm:agent="v1">
                    <span begin="2:19.610" end="2:22.261">I'm just calling</span> <span ttm:role="x-bg"><span begin="2:21.720" end="2:22.154">(Back</span> <span begin="2:22.154" end="2:23.809">to let you know)</span></span>
                  </p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        val parsed = TtmlParser.parse(sampleTtml)
        assertNotNull(parsed)
        parsed!!

        assertEquals(SyncType.WORD, parsed.syncType)
        assertEquals("en", parsed.language)
        assertEquals(listOf("Abel Tesfaye"), parsed.songwriters)
        assertEquals(3, parsed.lines.size)

        val line1 = parsed.lines[0]
        assertEquals("I been tryna call", line1.text)
        assertEquals(27_395L, line1.startTimeMs)
        assertEquals(28_960L, line1.endTimeMs)
        assertEquals(4, line1.words.size)
        assertTrue(line1.words[0].hasTrailingSpace)
        assertFalse(line1.words[3].hasTrailingSpace)

        val line2 = parsed.lines[1]
        assertEquals("long enough", line2.text)
        assertEquals(3, line2.words.size)
        assertTrue(line2.words[0].hasTrailingSpace)
        assertFalse(line2.words[1].hasTrailingSpace) // "e" + "nough"

        val line3 = parsed.lines[2]
        assertEquals("I'm just calling", line3.text)
        assertEquals("(Back to let you know)", line3.backgroundText)
        assertEquals(139_610L, line3.startTimeMs)
        assertEquals(143_809L, line3.endTimeMs)
    }

    @Test
    fun `parses line-synced LRC and enhanced LRC`() {
        val lrc = """
            [ar:Artist]
            [00:10.50]First line
            [00:15.250]Second line
            [00:20.00][01:00.00]Repeated chorus
        """.trimIndent()

        val parsed = LrcParser.parse(lrc)
        assertNotNull(parsed)
        parsed!!

        assertEquals(SyncType.LINE, parsed.syncType)
        assertEquals(4, parsed.lines.size)
        assertEquals(10_500L, parsed.lines[0].startTimeMs)
        assertEquals(15_250L, parsed.lines[0].endTimeMs)
        assertEquals("Repeated chorus", parsed.lines[2].text)
        assertEquals(60_000L, parsed.lines[3].startTimeMs)
    }

    @Test
    fun `parses timestamps in various TTML formats`() {
        assertEquals(27_395L, TtmlParser.parseTimestampMs("27.395"))
        assertEquals(27_395L, TtmlParser.parseTimestampMs("27.395s"))
        assertEquals(27_395L, TtmlParser.parseTimestampMs("27395ms"))
        assertEquals(60_964L, TtmlParser.parseTimestampMs("1:00.964"))
        assertEquals(3_723_450L, TtmlParser.parseTimestampMs("01:02:03.450"))
    }

    @Test
    fun `extracts kugou lyrics from plain and double-encoded json payloads`() {
        val plainLrc = "[00:07.86]First things first"
        assertEquals(plainLrc, BetterLyricsClient.extractProviderLyricsText(plainLrc))

        val doubleEncoded = """{"lyrics":"[00:07.86]First things first","status":200}"""
        assertEquals(plainLrc, BetterLyricsClient.extractProviderLyricsText(doubleEncoded))
    }

    @Test
    fun `picks closest duration non-instrumental synced LRCLib record`() {
        val records = listOf(
            BetterLyricsClient.LrcLibRecord(
                id = 1,
                trackName = "Believer",
                artistName = "Imagine Dragons",
                duration = 204.0,
                instrumental = true,
                syncedLyrics = "[00:01.00]Instrumental"
            ),
            BetterLyricsClient.LrcLibRecord(
                id = 2,
                trackName = "Believer (Remix)",
                artistName = "Imagine Dragons",
                duration = 260.0,
                instrumental = false,
                syncedLyrics = "[00:05.00]Remix line"
            ),
            BetterLyricsClient.LrcLibRecord(
                id = 3,
                trackName = "Believer",
                artistName = "Imagine Dragons",
                duration = 204.0,
                instrumental = false,
                syncedLyrics = "[00:07.82]First things first"
            )
        )

        val picked = BetterLyricsClient.pickBestLrcLibRecord(
            records = records,
            targetSongs = listOf("Believer"),
            targetArtists = listOf("Imagine Dragons"),
            durationSeconds = 205
        )
        assertNotNull(picked)
        assertEquals(3L, picked!!.id)
    }

    @Test
    fun `strips noise tags and movie suffixes from song candidates`() {
        val candidates = BetterLyricsClient.buildSongCandidates("""Malare (From "Premam") (Official Audio)""")
        assertTrue(candidates.contains("Malare"))
    }

    @Test
    fun `parses LRCLib word-sync lyricsfile yaml payload`() {
        val lyricsFile = """
            version: '1.0'
            metadata:
              title: Test Song
              language: en
            lines:
            - text: Hello world
              start_ms: 1000
              end_ms: 2500
              words:
              - text: 'Hello '
                start_ms: 1000
              - text: world
                start_ms: 1750
        """.trimIndent()

        val parsed = LrcParser.parseAny(lyricsFile)
        assertNotNull(parsed)
        parsed!!

        assertEquals(SyncType.WORD, parsed.syncType)
        assertEquals("en", parsed.language)
        assertEquals(1, parsed.lines.size)
        assertEquals("Hello world", parsed.lines[0].text)
        assertEquals(2, parsed.lines[0].words.size)
        assertEquals("Hello", parsed.lines[0].words[0].text)
        assertTrue(parsed.lines[0].words[0].hasTrailingSpace)
        assertEquals(1750L, parsed.lines[0].words[0].endTimeMs)
        assertEquals(2500L, parsed.lines[0].words[1].endTimeMs)
    }

    @Test
    fun `preserves LRC blank break markers as line end timestamps and prefers word-synced LRCLib records`() {
        val lrcWithBreaks = """
            [01:05.64] First vocal line
            [01:14.87]
            [01:41.94] After interlude
            [01:50.00]
        """.trimIndent()

        val parsed = LrcParser.parse(lrcWithBreaks)
        assertNotNull(parsed)
        parsed!!
        assertEquals(2, parsed.lines.size)
        assertEquals(65_640L, parsed.lines[0].startTimeMs)
        assertEquals(74_870L, parsed.lines[0].endTimeMs)
        assertEquals(101_940L, parsed.lines[1].startTimeMs)
        assertEquals(110_000L, parsed.lines[1].endTimeMs)

        val lineOnlyRecord = BetterLyricsClient.LrcLibRecord(
            id = 10,
            trackName = "Song",
            artistName = "Artist",
            duration = 200.0,
            hasWordSync = false,
            syncedLyrics = "[00:01.00] Line"
        )
        val wordRecord = BetterLyricsClient.LrcLibRecord(
            id = 11,
            trackName = "Song",
            artistName = "Artist",
            duration = 200.0,
            hasWordSync = true,
            syncedLyrics = "[00:01.00] Line",
            lyricsfile = "version: '1.0'\nlines:\n- text: Line\n  start_ms: 1000\n  words:\n  - text: Line\n    start_ms: 1000\n    end_ms: 2000"
        )
        val picked = BetterLyricsClient.pickBestLrcLibRecord(
            records = listOf(lineOnlyRecord, wordRecord),
            targetSongs = listOf("Song"),
            targetArtists = listOf("Artist"),
            durationSeconds = 200
        )
        assertEquals(11L, picked?.id)
    }
}
