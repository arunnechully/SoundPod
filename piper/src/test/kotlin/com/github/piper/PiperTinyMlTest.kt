package com.github.piper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class PiperTinyMlTest {

    private val utcConfig = PiperConfig(zoneId = ZoneOffset.UTC)

    private fun utcTimestamp(hour: Int, dayOffset: Int = 0): Long =
        ZonedDateTime.of(2026, 6, 1 + dayOffset, hour, 0, 0, 0, ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()

    @Test
    fun `tiny ml neural ranker learns non-linear time and style preferences and improves accuracy`() {
        val engine = PiperEngine(config = utcConfig)

        // Train across 12 days: user loves "electronic" in the MORNING and skips it LATE_NIGHT,
        // while loving "acoustic" LATE_NIGHT and skipping it in the MORNING.
        repeat(12) { day ->
            val morningTs = utcTimestamp(hour = 9, dayOffset = day)
            val nightTs = utcTimestamp(hour = 23, dayOffset = day)

            val mElec = PiperTrack(
                id = "m_elec_$day",
                title = "Morning Synth $day",
                artists = listOf(PiperArtist(name = "Morning DJ $day")),
                genres = setOf("electronic"),
                durationMs = 200_000L
            )
            val mAcou = PiperTrack(
                id = "m_acou_$day",
                title = "Morning Ballad $day",
                artists = listOf(PiperArtist(name = "Morning Folk $day")),
                genres = setOf("acoustic"),
                durationMs = 200_000L
            )
            val nAcou = PiperTrack(
                id = "n_acou_$day",
                title = "Night Ballad $day",
                artists = listOf(PiperArtist(name = "Night Folk $day")),
                genres = setOf("acoustic"),
                durationMs = 200_000L
            )
            val nElec = PiperTrack(
                id = "n_elec_$day",
                title = "Night Synth $day",
                artists = listOf(PiperArtist(name = "Night DJ $day")),
                genres = setOf("electronic"),
                durationMs = 200_000L
            )

            engine.recordPlayback(mElec, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = morningTs)
            engine.recordPlayback(mAcou, 5_000L, endReason = PlaybackEndReason.SKIPPED, timestampMs = morningTs + 60_000L)
            engine.recordPlayback(nAcou, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = nightTs)
            engine.recordPlayback(nElec, 5_000L, endReason = PlaybackEndReason.SKIPPED, timestampMs = nightTs + 60_000L)
        }

        val profile = engine.snapshot()
        assertEquals(48, profile.tinyMl.trainedSamples)
        assertTrue("Expected ML accuracy > 0.60, got ${profile.tinyMl.emaAccuracy}", profile.tinyMl.emaAccuracy > 0.60)
        assertTrue("Expected ML loss < 0.693, got ${profile.tinyMl.emaLoss}", profile.tinyMl.emaLoss < 0.693)

        val unseenElectronic = PiperTrack(
            id = "unseen_elec",
            title = "Brand New Pulse",
            artists = listOf(PiperArtist(name = "Brand New Synth Artist")),
            genres = setOf("electronic"),
            durationMs = 200_000L
        )
        val unseenAcoustic = PiperTrack(
            id = "unseen_acou",
            title = "Brand New Strings",
            artists = listOf(PiperArtist(name = "Brand New Folk Artist")),
            genres = setOf("acoustic"),
            durationMs = 200_000L
        )

        val testMorning = utcTimestamp(hour = 9, dayOffset = 15)
        val morningRecs = engine.recommend(
            candidates = listOf(unseenAcoustic, unseenElectronic),
            request = RecommendationRequest(
                limit = 2,
                includeExplorationSlots = false,
                nowMs = testMorning
            )
        )
        assertEquals("unseen_elec", morningRecs.first().track.id)
        assertTrue((morningRecs.first().breakdown[ScoreComponent.NEURAL_ML] ?: 0.0) != 0.0)
        assertEquals(morningRecs.first().score, morningRecs.first().breakdown.values.sum(), 1e-9)

        val testNight = utcTimestamp(hour = 23, dayOffset = 15)
        val nightRecs = engine.recommend(
            candidates = listOf(unseenElectronic, unseenAcoustic),
            request = RecommendationRequest(
                limit = 2,
                includeExplorationSlots = false,
                nowMs = testNight
            )
        )
        assertEquals("unseen_acou", nightRecs.first().track.id)
        assertTrue((nightRecs.first().breakdown[ScoreComponent.LATENT_TASTE] ?: 0.0) > 0.0)
    }

    @Test
    fun `latent embeddings learn transitive taste alignment and session momentum`() {
        val engine = PiperEngine(config = utcConfig)
        var now = utcTimestamp(hour = 20, dayOffset = 0)

        val artistA = PiperArtist(name = "Artist Alpha")
        val artistB = PiperArtist(name = "Artist Beta")
        val artistC = PiperArtist(name = "Artist Gamma")
        val artistD = PiperArtist(name = "Artist Delta")

        // Session 1: A -> B completed (no explicit tags!)
        repeat(3) { i ->
            engine.recordPlayback(
                PiperTrack("a_$i", "Alpha $i", listOf(artistA), durationMs = 200_000L),
                200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now
            )
            now += 4.minutes.inWholeMilliseconds
            engine.recordPlayback(
                PiperTrack("b_$i", "Beta $i", listOf(artistB), durationMs = 200_000L),
                200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now
            )
            now += 4.minutes.inWholeMilliseconds
        }

        // Session 2 (next day): B -> C completed (A and C never played in the same session)
        now += 24.hours.inWholeMilliseconds
        repeat(3) { i ->
            engine.recordPlayback(
                PiperTrack("b2_$i", "Beta Two $i", listOf(artistB), durationMs = 200_000L),
                200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now
            )
            now += 4.minutes.inWholeMilliseconds
            engine.recordPlayback(
                PiperTrack("c_$i", "Gamma $i", listOf(artistC), durationMs = 200_000L),
                200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now
            )
            now += 4.minutes.inWholeMilliseconds
        }

        // Unrelated artist D was early-skipped
        engine.recordPlayback(
            PiperTrack("d_0", "Delta 0", listOf(artistD), durationMs = 200_000L),
            5_000L, endReason = PlaybackEndReason.SKIPPED, timestampMs = now + 10_000L
        )

        val profile = engine.snapshot()
        assertTrue(profile.tinyMl.embeddingUpdates >= 12)
        assertTrue(profile.tinyMl.entityEmbeddings.containsKey("artist:artist gamma"))

        // Latent alignment of Artist C should be clearly positive vs Artist D
        val alignC = PiperTinyMl.entityTasteAlignment(profile, "artist:artist gamma", TimeBucket.EVENING, now + 20_000L, utcConfig)
        val alignD = PiperTinyMl.entityTasteAlignment(profile, "artist:artist delta", TimeBucket.EVENING, now + 20_000L, utcConfig)
        assertTrue("Expected Artist C latent alignment ($alignC) > Artist D ($alignD)", alignC > alignD)
    }

    @Test
    fun `tiny ml learns preferred track duration per time bucket`() {
        val engine = PiperEngine(config = utcConfig)
        var now = utcTimestamp(hour = 19, dayOffset = 0)

        // User completes ~180s tracks in EVENING and skips 540s tracks
        repeat(6) { i ->
            engine.recordPlayback(
                PiperTrack("short_$i", "Crisp Song $i", listOf(PiperArtist(name = "ShortArtist $i")), durationMs = 180_000L),
                180_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now
            )
            now += 5.minutes.inWholeMilliseconds
            engine.recordPlayback(
                PiperTrack("long_$i", "Long Jam $i", listOf(PiperArtist(name = "LongArtist $i")), durationMs = 540_000L),
                10_000L, endReason = PlaybackEndReason.SKIPPED, timestampMs = now
            )
            now += 5.minutes.inWholeMilliseconds
        }

        val eveningPref = engine.snapshot().tinyMl.bucketDurations[TimeBucket.EVENING]
        assertNotNull(eveningPref)
        assertTrue("Expected preferred evening duration around 180s, got ${eveningPref!!.emaSeconds}", eveningPref.emaSeconds in 120.0..240.0)
    }

    @Test
    fun `selfImprove calibrates ignored impressions idempotently and updates ml tuning metrics`() {
        val dir: File = Files.createTempDirectory("piper-ml-journal").toFile().also { it.deleteOnExit() }
        val journal = FilePiperJournal(dir)
        var now = utcTimestamp(hour = 14, dayOffset = 0)
        val engine = PiperEngine(config = utcConfig, clock = { now }, journal = journal)

        val ignoredTrack = PiperTrack("ignored_1", "Ignored Track", listOf(PiperArtist(name = "Ignored Artist")), genres = setOf("jazz"), durationMs = 200_000L)
        engine.recordImpressions(listOf(ignoredTrack), timestampMs = now)

        // Advance past 24h impression window and record a search so journal lastTimestamp > 24h later
        now += 30.hours.inWholeMilliseconds
        engine.recordSearchQuery("synthwave", timestampMs = now)

        val tuning1 = engine.selfImprove()
        assertNotNull(tuning1)
        val samplesAfterFirst = engine.snapshot().tinyMl.trainedSamples
        assertTrue("Expected impression miss calibration to train ML model", samplesAfterFirst >= 1)
        assertTrue(engine.snapshot().tinyMl.lastImpressionCalibratedSeq >= 1L)
        assertEquals(samplesAfterFirst, tuning1!!.mlTrainedSamples)

        // Calling selfImprove again without new impressions must NOT double-train the same impression
        val tuning2 = engine.selfImprove()
        assertNotNull(tuning2)
        assertEquals(samplesAfterFirst, engine.snapshot().tinyMl.trainedSamples)
    }

    @Test
    fun `tiny ml survives deterministic journal replay and v5 migration`() {
        val dir: File = Files.createTempDirectory("piper-ml-replay").toFile().also { it.deleteOnExit() }
        val first = PiperEngine(config = utcConfig, journal = FilePiperJournal(dir))
        val ts = utcTimestamp(hour = 21, dayOffset = 0)
        val t1 = PiperTrack("t1", "Song 1", listOf(PiperArtist(name = "A1")), genres = setOf("indie"), releaseYear = 2021, durationMs = 195_000L)
        val t2 = PiperTrack("t2", "Song 2", listOf(PiperArtist(name = "A2")), genres = setOf("rock"), releaseYear = 1995, durationMs = 240_000L)

        first.recordPlayback(t1, 195_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = ts)
        val checkpoint = first.snapshot()

        first.likeTrack(t1, timestampMs = ts + 10_000L)
        first.recordPlayback(t2, 6_000L, endReason = PlaybackEndReason.SKIPPED, timestampMs = ts + 20_000L)
        val expected = first.snapshot()

        val replayed = PiperEngine(initialProfile = checkpoint, config = utcConfig, journal = FilePiperJournal(dir))
        assertEquals(expected, replayed.snapshot())

        // Legacy v5 profile migrates to v6 and seeds tinyMl embeddings
        val legacyV5 = PiperProfile(
            version = 5,
            totalInteractions = 3L,
            tracks = mapOf(
                "v5_1" to TrackAffinityState(
                    trackId = "v5_1",
                    title = "Legacy Hit",
                    artistKeys = listOf("artist:legacy"),
                    tags = setOf("synthpop"),
                    releaseYear = 2016,
                    language = "english",
                    affinityScore = 3.0,
                    playCount = 4,
                    completionCount = 3,
                    isLiked = true,
                    lastInteractedAtMs = ts
                )
            ),
            artists = mapOf(
                "artist:legacy" to EntityAffinityState(key = "artist:legacy", displayName = "Legacy", affinityScore = 2.5, playCount = 4)
            )
        )
        val migrated = PiperProfileSerializer.decodeFromJson(PiperProfileSerializer.encodeToJson(legacyV5))
        assertEquals(PiperProfile.CURRENT_VERSION, migrated.version)
        assertTrue(migrated.tinyMl.embeddingUpdates >= 1)
        assertTrue(migrated.tinyMl.entityEmbeddings.containsKey("artist:legacy"))
    }
}
