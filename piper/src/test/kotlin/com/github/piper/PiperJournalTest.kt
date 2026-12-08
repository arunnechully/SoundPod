package com.github.piper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PiperJournalTest {

    private val artist = PiperArtist(name = "Daft Punk")

    private fun track(id: String) = PiperTrack(
        id = id,
        title = "Song $id",
        artists = listOf(artist),
        durationMs = 200_000L
    )

    private fun tempDir(): File = Files.createTempDirectory("piper-journal").toFile().also { it.deleteOnExit() }

    @Test
    fun `every event is appended and earlier lines are never rewritten`() {
        val dir = tempDir()
        val journal = FilePiperJournal(dir)
        val engine = PiperEngine(journal = journal)

        engine.likeTrack(track("a"), timestampMs = 1_000L)
        val segment = dir.listFiles()!!.single()
        val afterFirst = segment.readText()

        engine.likeTrack(track("b"), timestampMs = 2_000L)
        engine.recordSearchQuery("daft punk", timestampMs = 3_000L)

        val afterAll = segment.readText()
        assertTrue("earlier journal content must be preserved verbatim", afterAll.startsWith(afterFirst))
        assertEquals(3, afterAll.lines().count { it.isNotBlank() })
        assertEquals(3L, journal.lastSeq)
        assertEquals(3L, engine.snapshot().journalSeq)
    }

    @Test
    fun `stale snapshot is brought up to date by replaying the journal`() {
        val dir = tempDir()
        val first = PiperEngine(journal = FilePiperJournal(dir))
        first.likeTrack(track("a"), timestampMs = 1_000L)
        val checkpoint = first.snapshot() // what a debounced save would have written

        first.likeTrack(track("b"), timestampMs = 2_000L)
        first.dislikeTrack(track("c"), timestampMs = 3_000L)
        val expected = first.snapshot()

        // App killed before the next snapshot save: restart from the old checkpoint.
        val restarted = PiperEngine(initialProfile = checkpoint, journal = FilePiperJournal(dir))

        assertEquals(expected, restarted.snapshot())
        assertTrue(restarted.isTrackLiked("b"))
        assertTrue(restarted.isTrackDisliked("c"))
    }

    @Test
    fun `journal survives reopen, continues sequence and skips torn lines`() {
        val dir = tempDir()
        val journal = FilePiperJournal(dir)
        journal.append(PiperEvent.SearchSubmitted("one", 1L))
        journal.append(PiperEvent.SearchSubmitted("two", 2L))
        // Simulate a crash mid-write.
        File(dir, dir.list()!!.single()).appendText("{\"seq\":3,\"event\":{\"type\":\"com.git")

        val reopened = FilePiperJournal(dir)
        assertEquals(2L, reopened.lastSeq)
        assertEquals(3L, reopened.append(PiperEvent.SearchSubmitted("three", 3L)))

        val all = reopened.readAfter(0L)
        assertEquals(listOf(1L, 2L, 3L), all.map { it.seq })
        assertEquals(listOf(3L), reopened.readAfter(2L).map { it.seq })
    }

    @Test
    fun `segments roll over and old segments are dropped without rewriting`() {
        val dir = tempDir()
        val journal = FilePiperJournal(dir, entriesPerSegment = 2, maxSegments = 2)
        repeat(7) { journal.append(PiperEvent.SearchSubmitted("q$it", it.toLong())) }

        assertEquals(2, dir.listFiles()!!.size)
        assertEquals(listOf(5L, 6L, 7L), journal.readRecent(10).map { it.seq }.takeLast(3))
        assertEquals(listOf(6L, 7L), journal.readRecent(2).map { it.seq })
        assertEquals(7L, FilePiperJournal(dir, entriesPerSegment = 2, maxSegments = 2).lastSeq)
    }

    @Test
    fun `import and reset do not resurrect older journal entries`() {
        val dir = tempDir()
        val engine = PiperEngine(journal = FilePiperJournal(dir))
        engine.likeTrack(track("a"), timestampMs = 1_000L)
        engine.reset()

        val restarted = PiperEngine(initialProfile = engine.snapshot(), journal = FilePiperJournal(dir))
        assertEquals(false, restarted.isTrackLiked("a"))
    }

    @Test
    fun `restore adopts backed up profile and history and keeps appending after it`() {
        val source = PiperEngine(journal = FilePiperJournal(tempDir()))
        source.likeTrack(track("a"), timestampMs = 1_000L)
        source.dislikeTrack(track("b"), timestampMs = 2_000L)
        val profile = source.snapshot()
        val history = source.exportHistory()
        assertEquals(listOf(1L, 2L), history.map { it.seq })

        // A different device with its own unrelated local history.
        val targetDir = tempDir()
        val target = PiperEngine(journal = FilePiperJournal(targetDir))
        target.likeTrack(track("local"), timestampMs = 500L)
        val tuning = PiperTuning(explorationRatio = 0.1, impressionFatiguePenaltyPerMiss = 0.4)

        target.restore(profile, history, tuning)

        assertEquals(history, target.exportHistory())
        assertEquals(tuning, target.currentTuning())
        assertEquals(2L, target.snapshot().journalSeq)
        assertTrue(target.isTrackLiked("a"))
        assertEquals(false, target.isTrackLiked("local"))

        target.likeTrack(track("c"), timestampMs = 3_000L)
        assertEquals(listOf(1L, 2L, 3L), target.exportHistory().map { it.seq })

        // Survives a restart: reopen from the restored snapshot and journal on disk.
        val reopened = PiperEngine(initialProfile = target.snapshot(), journal = FilePiperJournal(targetDir))
        assertEquals(target.snapshot(), reopened.snapshot())
    }

    @Test
    fun `restoring a backup without history clears the local history`() {
        val engine = PiperEngine(journal = FilePiperJournal(tempDir()))
        engine.likeTrack(track("a"), timestampMs = 1_000L)

        engine.restore(PiperProfile(totalInteractions = 3L))

        assertEquals(emptyList<PiperJournalEntry>(), engine.exportHistory())
        assertNull(engine.currentTuning())
        engine.likeTrack(track("b"), timestampMs = 2_000L)
        assertEquals(listOf(1L), engine.exportHistory().map { it.seq })
    }

    @Test
    fun `self tuning lowers exploration when suggestions get skipped and relaxes when finished`() {
        val base = PiperConfig()
        fun play(i: Int, skip: Boolean) = PiperJournalEntry(
            seq = i.toLong(),
            event = PiperEvent.TrackPlayed(
                track = track("t$i"),
                listenedMs = if (skip) 4_000L else 190_000L,
                trackDurationMs = 200_000L,
                endReason = if (skip) PlaybackEndReason.SKIPPED else PlaybackEndReason.COMPLETED,
                sourceContext = InteractionContext.RADIO_AUTOPLAY,
                timestampMs = i * 1_000L
            )
        )

        val tooFew = PiperSelfTuner.tune(base, (1..5).map { play(it, skip = true) })
        assertEquals(base.explorationRatio, tooFew.explorationRatio, 1e-9)

        val skipped = PiperSelfTuner.tune(base, (1..40).map { play(it, skip = true) })
        assertTrue(skipped.explorationRatio < base.explorationRatio)
        assertEquals(1.0, skipped.suggestedEarlySkipRate, 1e-9)

        val loved = PiperSelfTuner.tune(base, (1..40).map { play(it, skip = false) })
        assertTrue(loved.explorationRatio > base.explorationRatio)

        // Repeated reviews stay within bounds of the base config.
        var tuning: PiperTuning? = null
        repeat(50) { tuning = PiperSelfTuner.tune(base, (1..40).map { play(it, skip = true) }, tuning) }
        assertTrue(tuning!!.explorationRatio >= base.explorationRatio * 0.4 - 1e-9)
        assertEquals(50, tuning!!.generation)
    }

    @Test
    fun `self tuning raises fatigue when shown recommendations are ignored`() {
        val base = PiperConfig()
        val day = 24L * 60 * 60 * 1000
        val shown = (1..60).map {
            PiperJournalEntry(it.toLong(), PiperEvent.RecommendationsShown(listOf(track("r$it")), timestampMs = 1_000L))
        }
        val lateEvent = PiperJournalEntry(
            100L, PiperEvent.SearchSubmitted("later", timestampMs = 3 * day)
        )
        val tuning = PiperSelfTuner.tune(base, shown + lateEvent)

        assertEquals(60, tuning.matureImpressions)
        assertEquals(0.0, tuning.impressionHitRate, 1e-9)
        assertTrue(tuning.impressionFatiguePenaltyPerMiss > base.impressionFatiguePenaltyPerMiss)
    }

    @Test
    fun `engine selfImprove applies and exposes tuning, no journal means no tuning`() {
        assertNull(PiperEngine().selfImprove())

        val engine = PiperEngine(journal = FilePiperJournal(tempDir()))
        val tuning = engine.selfImprove()
        assertNotNull(tuning)
        assertEquals(tuning, engine.currentTuning())
    }
}
