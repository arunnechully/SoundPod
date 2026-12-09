package com.github.piper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class PiperEngineTest {

    private inline fun <reified T : Throwable> assertFailsWith(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return
            throw e
        }
        throw AssertionError("Expected ${T::class.java.simpleName} to be thrown")
    }

    private val artistA = PiperArtist(name = "Daft Punk")
    private val artistB = PiperArtist(name = "Tame Impala")
    private val artistC = PiperArtist(name = "Radiohead")

    private val albumDiscovery = PiperAlbum(title = "Discovery")
    private val albumCurrents = PiperAlbum(title = "Currents")
    private val albumOkComputer = PiperAlbum(title = "OK Computer")

    private fun track(
        id: String,
        title: String,
        artist: PiperArtist,
        album: PiperAlbum? = null,
        durationMs: Long = 200_000L,
        genres: Set<String> = emptySet(),
        releaseYear: Int? = null
    ) = PiperTrack(
        id = id,
        title = title,
        artists = listOf(artist),
        album = album,
        durationMs = durationMs,
        genres = genres,
        releaseYear = releaseYear
    )

    @Test
    fun `early skip vs mid skip vs completion and repeats shape user profile`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val earlySkipped = track("t1", "Skip Fast", artistC, albumOkComputer, durationMs = 200_000L)
        val midSkipped = track("t2", "Half Liked", artistB, albumCurrents, durationMs = 200_000L)
        val completedAndRepeated = track("t3", "One More Time", artistA, albumDiscovery, durationMs = 200_000L)

        // 1. User skips after 5 seconds -> early skip
        engine.recordPlayback(
            track = earlySkipped,
            listenedMs = 5.seconds.inWholeMilliseconds,
            endReason = PlaybackEndReason.SKIPPED,
            timestampMs = now
        )

        // 2. User listens to half (100s / 200s) then skips -> mid-play skip
        now += 10_000L
        engine.recordPlayback(
            track = midSkipped,
            listenedMs = 100.seconds.inWholeMilliseconds,
            endReason = PlaybackEndReason.SKIPPED,
            timestampMs = now
        )

        // 3. User listens completely and replays twice
        now += 210_000L
        engine.recordPlayback(
            track = completedAndRepeated,
            listenedMs = 200.seconds.inWholeMilliseconds,
            endReason = PlaybackEndReason.COMPLETED,
            timestampMs = now
        )
        now += 210_000L
        engine.recordPlayback(
            track = completedAndRepeated,
            listenedMs = 200.seconds.inWholeMilliseconds,
            endReason = PlaybackEndReason.COMPLETED,
            timestampMs = now
        )

        val profile = engine.snapshot()
        val earlyState = profile.tracks.getValue("t1")
        val midState = profile.tracks.getValue("t2")
        val repeatState = profile.tracks.getValue("t3")

        assertEquals(1, earlyState.earlySkipCount)
        assertEquals(1, midState.midSkipCount)
        assertEquals(2, repeatState.completionCount)
        assertTrue(repeatState.repeatCount >= 1)

        // Completed+repeated track scores highest, mid-skip > early-skip
        assertTrue(repeatState.affinityScore > midState.affinityScore)
        assertTrue(midState.affinityScore > earlyState.affinityScore)

        // Mid-skip artist stays slightly positive ("likes it a little"), early-skip artist is negative
        val summary = engine.summarizeProfile(nowMs = now)
        val daftScore = profile.artists.getValue("artist:daft punk").affinityScore
        val tameScore = profile.artists.getValue("artist:tame impala").affinityScore
        val radioScore = profile.artists.getValue("artist:radiohead").affinityScore

        assertTrue(daftScore > tameScore)
        assertTrue(tameScore > 0.0)
        assertTrue(radioScore < 0.0)
        assertEquals("Daft Punk", summary.topArtists.first().name)
    }

    @Test
    fun `search album and play specific song boosts album and recommends related album tracks`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val chosenSong = track("alb1", "Aerodynamic", artistA, albumDiscovery)
        val otherAlbumTrack = track("alb2", "Digital Love", artistA, albumDiscovery)
        val unrelatedTrack = track("unrel", "Random Song", artistC, albumOkComputer)

        engine.recordSearchSelection(
            query = "Discovery",
            targetType = SearchTargetType.ALBUM,
            track = chosenSong,
            album = albumDiscovery,
            artist = artistA,
            timestampMs = now
        )
        now += 180_000L
        engine.recordPlayback(
            track = chosenSong,
            listenedMs = 180_000L,
            endReason = PlaybackEndReason.COMPLETED,
            sourceContext = InteractionContext.SEARCH_ALBUM,
            timestampMs = now
        )

        val recs = engine.recommend(
            candidates = listOf(unrelatedTrack, otherAlbumTrack),
            request = RecommendationRequest(nowMs = now + 5_000L)
        )

        assertEquals(2, recs.size)
        assertEquals("alb2", recs.first().track.id)
        assertTrue(recs.first().reasons.contains(RecommendationReason.FAVORITE_ALBUM))
        assertTrue(recs.first().reasons.contains(RecommendationReason.FRESH_DISCOVERY))
    }

    @Test
    fun `like and dislike are remembered and dislike excludes track from recommendations`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val liked = track("like1", "Harder Better Faster", artistA, albumDiscovery)
        val disliked = track("dis1", "Annoying Track", artistB, albumCurrents)
        val neutral = track("neu1", "Neutral Track", artistC, albumOkComputer)

        engine.likeTrack(liked, now)
        now += 1_000L
        engine.dislikeTrack(disliked, now)

        assertTrue(engine.isTrackLiked("like1"))
        assertTrue(engine.isTrackDisliked("dis1"))

        val recs = engine.recommend(
            candidates = listOf(disliked, neutral, liked),
            request = RecommendationRequest(nowMs = now + 1_000L, allowRecentlyPlayed = true)
        )

        assertFalse(recs.any { it.track.id == "dis1" })
        assertEquals("like1", recs.first().track.id)
        assertTrue(recs.first().reasons.contains(RecommendationReason.LIKED_TRACK))

        // Un-disliking restores eligibility
        engine.undislikeTrack(disliked, now + 2_000L)
        assertFalse(engine.isTrackDisliked("dis1"))
        val recsAfter = engine.recommend(
            candidates = listOf(disliked, neutral, liked),
            request = RecommendationRequest(nowMs = now + 3_000L)
        )
        assertTrue(recsAfter.any { it.track.id == "dis1" })
    }

    @Test
    fun `source agnostic artist matching shares profile between local metadata and external id tracks`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        // Local track has no external artist/album IDs, only parsed metadata text
        val localTrack = PiperTrack.fromMetadata(
            id = "local:/storage/emulated/0/Music/daft_local.mp3",
            title = "Voyager",
            artistsText = "Daft Punk",
            albumTitle = "Discovery",
            durationMs = 227_000L,
            genres = setOf("Electronic")
        )
        engine.recordPlayback(localTrack, 227_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        engine.likeTrack(localTrack, now + 1_000L)

        // Candidate from any other source has external IDs + slightly different casing
        val externalCandidate = PiperTrack(
            id = "ext_track_99",
            title = "Veridis Quo",
            artists = listOf(PiperArtist(id = "ext_artist_dp", name = "daft punk")),
            album = PiperAlbum(id = "ext_album_disc", title = "Discovery"),
            durationMs = 345_000L,
            genres = setOf("electronic")
        )
        val otherTrack = track("other", "Other", artistC, albumOkComputer)

        val recs = engine.recommend(
            candidates = listOf(otherTrack, externalCandidate),
            request = RecommendationRequest(nowMs = now + 10_000L)
        )

        assertEquals("ext_track_99", recs.first().track.id)
        assertTrue(recs.first().reasons.contains(RecommendationReason.FAVORITE_ARTIST))
        assertTrue(recs.first().reasons.contains(RecommendationReason.FAVORITE_ALBUM))
    }

    @Test
    fun `diversity reranking prevents one artist from monopolizing top recommendations`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(
            config = PiperConfig(maxRecommendationsPerArtist = 2),
            clock = { now }
        )

        val seedA = track("seedA", "Seed A", artistA, albumDiscovery)
        val seedB = track("seedB", "Seed B", artistB, albumCurrents)

        repeat(4) {
            now += 200_000L
            engine.recordPlayback(seedA, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        repeat(2) {
            now += 200_000L
            engine.recordPlayback(seedB, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }

        val candidates = listOf(
            track("a1", "A1", artistA, albumDiscovery),
            track("a2", "A2", artistA, albumDiscovery),
            track("a3", "A3", artistA, albumDiscovery),
            track("a4", "A4", artistA, albumDiscovery),
            track("b1", "B1", artistB, albumCurrents),
            track("b2", "B2", artistB, albumCurrents)
        )

        val recs = engine.recommend(
            candidates = candidates,
            request = RecommendationRequest(limit = 4, nowMs = now + 60.minutes.inWholeMilliseconds)
        )

        assertEquals(4, recs.size)
        val artistACount = recs.count { it.track.artists.first().name == "Daft Punk" }
        val artistBCount = recs.count { it.track.artists.first().name == "Tame Impala" }
        assertEquals(2, artistACount)
        assertEquals(2, artistBCount)
    }

    @Test
    fun `profile serialization round trip preserves likes dislikes and affinities`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val t1 = track("t1", "Liked Song", artistA, albumDiscovery, genres = setOf("House"), releaseYear = 2001)
        val t2 = track("t2", "Disliked Song", artistB, albumCurrents)

        engine.recordPlayback(t1, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        engine.likeTrack(t1, now + 1_000L)
        engine.dislikeTrack(t2, now + 2_000L)
        engine.recordSearchSelection("Discovery", SearchTargetType.ALBUM, track = t1, album = albumDiscovery, timestampMs = now + 3_000L)

        val json = engine.exportJson()
        val restored = PiperEngine()
        restored.importJson(json)

        assertTrue(restored.isTrackLiked("t1"))
        assertTrue(restored.isTrackDisliked("t2"))
        assertEquals(engine.snapshot().totalInteractions, restored.snapshot().totalInteractions)
        assertEquals(
            engine.summarizeProfile(nowMs = now + 10_000L).topArtists.firstOrNull()?.name,
            restored.summarizeProfile(nowMs = now + 10_000L).topArtists.firstOrNull()?.name
        )
    }

    @Test
    fun `importing an older profile version migrates it to the current version`() {
        val old = PiperProfileSerializer.encodeToJson(PiperProfile(version = 1))
        val engine = PiperEngine()
        assertEquals(PiperProfile.CURRENT_VERSION, engine.importJson(old).version)
    }

    @Test
    fun `importing an oversized profile enforces capacity limits but keeps liked tracks`() {
        val config = PiperConfig(maxTrackedTracks = 5)
        val tracks = (1..20).associate { i ->
            "t$i" to TrackAffinityState(
                trackId = "t$i",
                title = "T$i",
                isLiked = i == 1,
                lastInteractedAtMs = i.toLong()
            )
        }
        val json = PiperProfileSerializer.encodeToJson(PiperProfile(tracks = tracks))
        val imported = PiperEngine(config = config).importJson(json)
        assertEquals(5, imported.tracks.size)
        assertTrue(imported.tracks.containsKey("t1"))
    }

    @Test(expected = Exception::class)
    fun `corrupt json fails to decode so callers can back it up`() {
        PiperProfileSerializer.decodeFromJson("{ not json")
    }

    @Test
    fun `score breakdown components sum to the total score`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })
        engine.recordPlayback(track("s", "Seed", artistA, albumDiscovery, genres = setOf("House")), 200_000L,
            endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        engine.recordSearchQuery("daft punk", timestampMs = now)
        now += 60_000L

        val rec = engine.scoreTrack(
            track("c", "Candidate", artistA, albumDiscovery, genres = setOf("House")),
            RecommendationRequest(nowMs = now, seedTrack = track("s", "Seed", artistA, albumDiscovery))
        )
        assertTrue(rec.breakdown.isNotEmpty())
        assertEquals(rec.score, rec.breakdown.values.sum(), 1e-9)
    }

    @Test
    fun `config validation rejects inconsistent thresholds`() {
        assertFailsWith<IllegalArgumentException> { PiperConfig(earlySkipMaxRatio = 0.9, midSkipMaxRatio = 0.5) }
        assertFailsWith<IllegalArgumentException> { PiperConfig(trackHalfLifeMs = 0L) }
        assertFailsWith<IllegalArgumentException> { PiperConfig(explorationRatio = 1.5) }
        assertFailsWith<IllegalArgumentException> { PiperConfig(maxTrackedTracks = 0) }
    }

    @Test
    fun `zone id takes precedence over fixed utc offset for time buckets`() {
        val midnightUtc = 1_767_225_600_000L // 2026-01-01T00:00:00Z
        val tokyo = PiperConfig(zoneId = java.time.ZoneId.of("Asia/Tokyo"), utcOffsetSeconds = 0)
        assertEquals(TimeBucket.MORNING, tokyo.timeBucketAt(midnightUtc)) // 09:00 JST
        assertEquals(TimeBucket.LATE_NIGHT, PiperConfig(utcOffsetSeconds = 0).timeBucketAt(midnightUtc))
    }

    @Test
    fun `long track skipped after thirty seconds is a mid skip not an early skip`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })
        val longTrack = track("long", "Epic", artistA, durationMs = 600_000L)
        engine.recordPlayback(longTrack, 60_000L, endReason = PlaybackEndReason.SKIPPED, timestampMs = now)
        val state = engine.snapshot().tracks.getValue("long")
        assertEquals(0, state.earlySkipCount)
        assertEquals(1, state.midSkipCount)
    }

    @Test
    fun `unknown duration playback uses absolute time thresholds`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })
        fun noDuration(id: String) = PiperTrack(id = id, title = id, artists = listOf(artistA))

        engine.recordPlayback(noDuration("u1"), 5_000L, trackDurationMs = null, endReason = PlaybackEndReason.SKIPPED, timestampMs = now)
        now += 1_000L
        engine.recordPlayback(noDuration("u2"), 60_000L, trackDurationMs = null, endReason = PlaybackEndReason.SKIPPED, timestampMs = now)
        now += 1_000L
        engine.recordPlayback(noDuration("u3"), 150_000L, trackDurationMs = null, endReason = PlaybackEndReason.UNKNOWN, timestampMs = now)

        val tracks = engine.snapshot().tracks
        assertEquals(1, tracks.getValue("u1").earlySkipCount)
        assertEquals(1, tracks.getValue("u2").midSkipCount)
        assertEquals(1, tracks.getValue("u3").completionCount)
    }

    @Test
    fun `concurrent recording from many threads loses no events`() {
        val engine = PiperEngine()
        val threads = (0 until 8).map { t ->
            Thread {
                repeat(25) { i ->
                    engine.recordPlayback(
                        track("c${t}_$i", "Song $t $i", artistA),
                        200_000L,
                        endReason = PlaybackEndReason.COMPLETED
                    )
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals(200, engine.snapshot().tracks.size)
    }

    @Test
    fun `profile capacity limits prune least recent tracks while keeping likes`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(config = PiperConfig(maxTrackedTracks = 3), clock = { now })
        engine.likeTrack(track("liked", "Liked", artistA), now)
        repeat(8) { i ->
            now += 1_000L
            engine.recordPlayback(track("p$i", "Song $i", artistB), 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        val tracks = engine.snapshot().tracks
        assertTrue(tracks.size <= 3)
        assertTrue(tracks.containsKey("liked"))
        assertTrue(tracks.containsKey("p7"))
    }

    @Test
    fun `recommend request edge cases limit exclusions and min score`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })
        val candidates = listOf(
            track("e1", "E1", artistA),
            track("e2", "E2", artistB),
            track("e3", "E3", artistC)
        )
        assertTrue(engine.recommend(candidates, RecommendationRequest(limit = 0, nowMs = now)).isEmpty())
        assertTrue(engine.recommend(emptyList(), RecommendationRequest(nowMs = now)).isEmpty())
        assertEquals(1, engine.recommend(candidates, RecommendationRequest(limit = 1, nowMs = now)).size)

        val excluded = engine.recommend(candidates, RecommendationRequest(excludeTrackIds = setOf("e1"), nowMs = now))
        assertFalse(excluded.any { it.track.id == "e1" })

        assertTrue(engine.recommend(candidates, RecommendationRequest(minScore = 100.0, nowMs = now)).isEmpty())
    }

    @Test
    fun `artist cap still fills the limit when the candidate pool is small`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(config = PiperConfig(maxRecommendationsPerArtist = 1), clock = { now })
        val candidates = (1..3).map { track("same$it", "Same $it", artistA) }
        val recs = engine.recommend(candidates, RecommendationRequest(limit = 3, nowMs = now, includeExplorationSlots = false))
        assertEquals(3, recs.size)
    }

    @Test
    fun `time decay shifts profile toward recent preferences`() {
        val start = 1_000_000_000L
        val engine = PiperEngine(clock = { start })

        val oldFav = track("old", "Old Fav", artistA, albumDiscovery)
        val newFav = track("new", "New Fav", artistB, albumCurrents)

        // Month 1: strong affinity for artistA
        repeat(3) { idx ->
            engine.recordPlayback(oldFav, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = start + idx * 300_000L)
        }

        // 90 days later: strong affinity for artistB
        val later = start + 90.days.inWholeMilliseconds
        repeat(3) { idx ->
            engine.recordPlayback(newFav, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = later + idx * 300_000L)
        }

        val summary = engine.summarizeProfile(nowMs = later + 1_000_000L)
        assertEquals("Tame Impala", summary.topArtists.first().name)
    }

    @Test
    fun `continuous learning adapts immediately on same-day habit shift even after heavy listening`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val oldHabitTrack = track("oldA", "Old Habit", artistA, albumDiscovery)

        // Heavy initial habit: 30 completions of Artist A
        repeat(30) {
            now += 200_000L
            engine.recordPlayback(oldHabitTrack, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        assertEquals("Daft Punk", engine.summarizeProfile(nowMs = now).topArtists.first().name)

        // Same day habit shift: user skips Artist A twice and completes 12 tracks of Artist B
        repeat(2) {
            now += 10_000L
            engine.recordPlayback(oldHabitTrack, 5_000L, endReason = PlaybackEndReason.SKIPPED, timestampMs = now)
        }
        repeat(12) { idx ->
            now += 200_000L
            engine.recordPlayback(
                track("b_play_$idx", "B Song $idx", artistB, albumCurrents),
                200_000L,
                endReason = PlaybackEndReason.COMPLETED,
                timestampMs = now
            )
        }

        val candA = track("candA", "Fresh A", artistA, albumDiscovery)
        val candB = track("candB", "Fresh B", artistB, albumCurrents)
        val recs = engine.recommend(
            candidates = listOf(candA, candB),
            request = RecommendationRequest(nowMs = now + 5_000L)
        )

        assertEquals("candB", recs.first().track.id)
        assertTrue(recs.first().reasons.contains(RecommendationReason.RECENT_HABIT))
        assertEquals("Tame Impala", engine.summarizeProfile(nowMs = now).topArtists.first().name)
    }

    @Test
    fun `repeatedly skipping a previously liked track attenuates it in favor of current taste`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val oldLiked = track("oldLiked", "Once Loved", artistA, albumDiscovery)
        val currentFav = track("curFav", "Current Jam", artistB, albumCurrents)

        engine.likeTrack(oldLiked, now)
        repeat(3) {
            now += 10_000L
            engine.recordPlayback(oldLiked, 4_000L, endReason = PlaybackEndReason.SKIPPED, timestampMs = now)
        }
        repeat(3) {
            now += 200_000L
            engine.recordPlayback(currentFav, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }

        val recs = engine.recommend(
            candidates = listOf(oldLiked, currentFav),
            request = RecommendationRequest(nowMs = now + 3.days.inWholeMilliseconds, allowRecentlyPlayed = true)
        )

        assertEquals("curFav", recs.first().track.id)
        assertTrue(engine.isTrackLiked("oldLiked"))
    }

    @Test
    fun `previously skipped artist recovers smoothly when user starts completing their songs`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val trackC1 = track("c1", "Track C1", artistC, albumOkComputer)
        val trackC2 = track("c2", "Track C2", artistC, albumOkComputer)

        // Initially skipped early 3 times
        repeat(3) {
            now += 10_000L
            engine.recordPlayback(trackC1, 5_000L, endReason = PlaybackEndReason.SKIPPED, timestampMs = now)
        }
        assertTrue(engine.snapshot().artists.getValue("artist:radiohead").affinityScore < 0.0)

        // Later user warms up and completes 4 plays
        repeat(4) {
            now += 200_000L
            engine.recordPlayback(trackC2, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }

        val state = engine.snapshot().artists.getValue("artist:radiohead")
        assertTrue(state.affinityScore > 0.0)
        assertTrue(state.shortTermScore > 0.0)
    }

    @Test
    fun `placeholder artist and album names are ignored for local tracks`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val localUnknown = PiperTrack.fromMetadata(
            id = "local:1",
            title = "Voice Memo 1",
            artistsText = "<unknown>",
            albumTitle = "Unknown Album",
            durationMs = 120_000L
        )
        val localUnknown2 = PiperTrack.fromMetadata(
            id = "local:2",
            title = "Random Recording",
            artistsText = "Unknown Artist",
            albumTitle = "Unknown",
            durationMs = 120_000L
        )

        assertTrue(localUnknown.artists.isEmpty())
        assertEquals(null, localUnknown.album)

        engine.recordPlayback(localUnknown, 120_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        val profile = engine.snapshot()
        assertTrue(profile.artists.isEmpty())
        assertTrue(profile.albums.isEmpty())

        val rec = engine.scoreTrack(localUnknown2, RecommendationRequest(nowMs = now + 1_000L))
        assertFalse(rec.reasons.contains(RecommendationReason.FAVORITE_ARTIST))
        assertFalse(rec.reasons.contains(RecommendationReason.FAVORITE_ALBUM))
    }

    @Test
    fun `normalized title signature links local track and cleaned video title`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val localSong = track("local:dp1", "One More Time", artistA, albumDiscovery)
        engine.likeTrack(localSong, now)

        val videoCandidate = track("yt:dp1", "One More Time (Official Video)", artistA, albumDiscovery)
        val rec = engine.scoreTrack(videoCandidate, RecommendationRequest(nowMs = now + 5_000L, allowRecentlyPlayed = true))

        assertTrue(rec.reasons.contains(RecommendationReason.LIKED_TRACK))
    }

    @Test
    fun `session co-occurrence bridges unrelated artists with zero tags`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val trackA = track("a", "Song A", artistA)
        val trackB = track("b", "Song B", artistB)

        // Repeatedly play Artist A followed by Artist B in the same session
        repeat(2) {
            engine.recordPlayback(trackA, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
            now += 210_000L
            engine.recordPlayback(trackB, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
            now += 3_600_000L // Next session
        }

        val freshB = track("b_fresh", "Fresh B", artistB)
        val freshC = track("c_fresh", "Fresh C", artistC)
        val radioRecs = engine.recommend(
            candidates = listOf(freshC, freshB),
            request = RecommendationRequest(
                mode = RecommendationMode.UP_NEXT_RADIO,
                seedTrack = trackA,
                nowMs = now + 10_000L
            )
        )

        assertEquals("b_fresh", radioRecs.first().track.id)
        assertTrue(radioRecs.first().reasons.contains(RecommendationReason.SESSION_FLOW))
    }

    @Test
    fun `time of day context adapts recommendations between morning and late night`() {
        val config = PiperConfig(utcOffsetSeconds = 0)
        // Base midnight UTC: 2026-01-01T00:00:00Z = 1767225600000L
        val midnight = 1_767_225_600_000L
        val engine = PiperEngine(config = config, clock = { midnight })

        val morningSong = track("m1", "Morning Energy", artistA)
        val nightSong = track("n1", "Late Night Chill", artistB)

        // Listen to Artist A at 08:00 UTC across 3 days, Artist B at 23:00 UTC across 3 days
        repeat(3) { day ->
            val morningTs = midnight + day.days.inWholeMilliseconds + 8 * 3_600_000L
            val nightTs = midnight + day.days.inWholeMilliseconds + 23 * 3_600_000L
            engine.recordPlayback(morningSong, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = morningTs)
            engine.recordPlayback(nightSong, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = nightTs)
        }

        val morningCandA = track("ca", "Cand A", artistA)
        val morningCandB = track("cb", "Cand B", artistB)

        val morningRecs = engine.recommend(
            candidates = listOf(morningCandB, morningCandA),
            request = RecommendationRequest(
                timeBucket = TimeBucket.MORNING,
                nowMs = midnight + 4.days.inWholeMilliseconds + 9 * 3_600_000L
            )
        )
        val nightRecs = engine.recommend(
            candidates = listOf(morningCandA, morningCandB),
            request = RecommendationRequest(
                timeBucket = TimeBucket.LATE_NIGHT,
                nowMs = midnight + 4.days.inWholeMilliseconds + 23 * 3_600_000L
            )
        )

        assertEquals("ca", morningRecs.first().track.id)
        assertTrue(morningRecs.first().reasons.contains(RecommendationReason.CONTEXT_MATCH))

        assertEquals("cb", nightRecs.first().track.id)
        assertTrue(nightRecs.first().reasons.contains(RecommendationReason.CONTEXT_MATCH))
    }

    @Test
    fun `artist blocking excludes all songs by blocked artist until unblocked`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val blockedSong = track("b1", "Blocked 1", artistB)
        val okSong = track("c1", "Ok 1", artistC)

        engine.blockArtist(artistB, now)
        assertTrue(engine.isArtistBlocked(artistB))

        val recs = engine.recommend(
            candidates = listOf(blockedSong, okSong),
            request = RecommendationRequest(nowMs = now + 1_000L)
        )
        assertFalse(recs.any { it.track.id == "b1" })

        engine.unblockArtist(artistB, now + 2_000L)
        assertFalse(engine.isArtistBlocked(artistB))
        val recsAfter = engine.recommend(
            candidates = listOf(blockedSong, okSong),
            request = RecommendationRequest(nowMs = now + 3_000L)
        )
        assertTrue(recsAfter.any { it.track.id == "b1" })
    }

    @Test
    fun `impression fatigue rotates ignored recommendations and resets when played`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val t1 = track("t1", "Song 1", artistA)
        val t2 = track("t2", "Song 2", artistA)

        engine.recordPlayback(track("seed", "Seed", artistA), 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        now += 1_000L

        // Show t1 repeatedly without user clicking it
        repeat(4) {
            now += 60_000L
            engine.recordImpressions(listOf(t1), timestampMs = now)
        }

        val recs = engine.recommend(listOf(t1, t2), RecommendationRequest(nowMs = now + 1_000L))
        assertEquals("t2", recs.first().track.id)

        // Playing t1 clears its impression fatigue
        engine.recordPlayback(t1, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now + 2_000L)
        assertEquals(0, engine.snapshot().tracks.getValue("t1").ignoredImpressionCount)
    }

    @Test
    fun `rediscover mode surfaces older favorites and home mix injects exploration`() {
        val start = 1_000_000_000L
        val engine = PiperEngine(clock = { start })

        val oldFav = track("oldFav", "Old Classic", artistA)
        val recentTrack = track("recent", "Played Today", artistA)

        repeat(3) { idx ->
            engine.recordPlayback(oldFav, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = start + idx * 300_000L)
        }
        val later = start + 25.days.inWholeMilliseconds
        engine.recordPlayback(recentTrack, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = later)

        val rediscoverRecs = engine.recommend(
            candidates = listOf(recentTrack, oldFav),
            request = RecommendationRequest(
                mode = RecommendationMode.REDISCOVER,
                nowMs = later + 10_000L
            )
        )
        assertEquals(listOf("oldFav"), rediscoverRecs.map { it.track.id })
        assertTrue(rediscoverRecs.first().reasons.contains(RecommendationReason.REDISCOVER))

        // Even a high-affinity recently played track must not displace or appear in REDISCOVER
        repeat(8) { idx ->
            engine.recordPlayback(
                recentTrack,
                200_000L,
                endReason = PlaybackEndReason.COMPLETED,
                timestampMs = later + (idx + 1) * 200_000L
            )
        }
        val filteredRediscover = engine.recommend(
            candidates = listOf(recentTrack, oldFav),
            request = RecommendationRequest(
                mode = RecommendationMode.REDISCOVER,
                nowMs = later + 2_000_000L
            )
        )
        assertEquals(listOf("oldFav"), filteredRediscover.map { it.track.id })

        // Home mix with limit 5 and 7 candidates should inject an exploration pick
        val candidates = listOf(
            track("a1", "A1", artistA),
            track("a2", "A2", artistA),
            track("a3", "A3", artistA),
            track("b1", "B1", artistB),
            track("b2", "B2", artistB),
            track("c1", "C1", artistC)
        )
        val homeMix = engine.recommend(
            candidates = candidates,
            request = RecommendationRequest(limit = 5, mode = RecommendationMode.HOME_MIX, nowMs = later + 10_000L)
        )
        assertEquals(5, homeMix.size)
        assertTrue(homeMix.any { it.reasons.contains(RecommendationReason.EXPLORATION_PICK) })
    }

    @Test
    fun `warmStart initializes profile from existing library history and likes`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val t1 = track("w1", "Warm Liked", artistA, albumDiscovery)
        val t2 = track("w2", "Warm Disliked", artistC, albumOkComputer)

        engine.warmStart(
            seeds = listOf(
                WarmStartSeed(track = t1, playCount = 4, totalListenedMs = 800_000L, isLiked = true, lastPlayedAtMs = now - 100_000L),
                WarmStartSeed(track = t2, isDisliked = true, lastPlayedAtMs = now - 50_000L)
            ),
            followedArtists = listOf(artistB),
            timestampMs = now
        )

        assertTrue(engine.isTrackLiked("w1"))
        assertTrue(engine.isTrackDisliked("w2"))
        val summary = engine.summarizeProfile(nowMs = now)
        assertTrue(summary.topArtists.any { it.name == "Daft Punk" })
        assertTrue(summary.topArtists.any { it.name == "Tame Impala" })
    }

    @Test
    fun `search history queries influence recommendations even without click and support multi word matching`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        // User submits multi-word search queries without immediately clicking a result
        engine.recordSearchQuery("daft punk discovery", timestampMs = now)
        now += 60_000L
        engine.recordSearchQuery("daft punk", timestampMs = now)

        val dpTrack = track("dp_1", "Aerodynamic", artistA, albumDiscovery)
        val otherTrack = track("other_1", "Something Else", artistC, albumOkComputer)

        val recs = engine.recommend(
            candidates = listOf(otherTrack, dpTrack),
            request = RecommendationRequest(nowMs = now + 5_000L)
        )

        assertEquals("dp_1", recs.first().track.id)
        assertTrue(recs.first().reasons.contains(RecommendationReason.SEARCHED_INTENT))
        val summary = engine.summarizeProfile(nowMs = now + 5_000L)
        assertTrue(summary.recentSearchQueries.contains("daft punk"))
        assertTrue(summary.suggestedDiscoveryQueries.contains("daft punk"))
    }

    @Test
    fun `search query merges with selection and respects remove or clear history`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        engine.recordSearchQuery("Currents", timestampMs = now)
        now += 10_000L
        val t1 = track("ti_1", "Let It Happen", artistB, albumCurrents)
        engine.recordSearchSelection(
            query = "Currents",
            targetType = SearchTargetType.ALBUM,
            track = t1,
            album = albumCurrents,
            artist = artistB,
            timestampMs = now
        )

        // Merged into a single enriched SearchIntentRecord rather than duplicating "Currents"
        assertEquals(1, engine.snapshot().recentSearches.size)
        assertEquals("ti_1", engine.snapshot().recentSearches.first().selectedTrackId)

        engine.recordSearchQuery("Radiohead", timestampMs = now + 20_000L)
        assertEquals(2, engine.snapshot().recentSearches.size)

        engine.removeSearchHistory("Currents", timestampMs = now + 30_000L)
        assertEquals(listOf("Radiohead"), engine.summarizeProfile(nowMs = now + 30_000L).recentSearchQueries)

        engine.clearSearchHistory(timestampMs = now + 40_000L)
        assertTrue(engine.snapshot().recentSearches.isEmpty())
    }

    @Test
    fun `warmStart imports existing search history queries`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        engine.warmStart(
            seeds = emptyList(),
            searchQueries = listOf("Tame Impala", "Radiohead"),
            timestampMs = now
        )

        val summary = engine.summarizeProfile(nowMs = now + 1_000L)
        assertEquals(listOf("Radiohead", "Tame Impala"), summary.recentSearchQueries)

        val radioheadTrack = track("rh_1", "Karma Police", artistC, albumOkComputer)
        val daftTrack = track("dp_1", "Around The World", artistA, albumDiscovery)
        val recs = engine.recommend(
            candidates = listOf(daftTrack, radioheadTrack),
            request = RecommendationRequest(nowMs = now + 2_000L)
        )
        assertEquals("rh_1", recs.first().track.id)
        assertTrue(recs.first().reasons.contains(RecommendationReason.SEARCHED_INTENT))
    }

    @Test
    fun `multi language inference learns artist languages from script tags and searches`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val sushin = PiperArtist(name = "Sushin Shyam")
        val edSheeran = PiperArtist(name = "Ed Sheeran")
        val imagineDragons = PiperArtist(name = "Imagine Dragons")
        val unknownArtist = PiperArtist(name = "Indie Unknown")

        // 1. Malayalam Unicode script in title teaches Sushin Shyam -> malayalam
        val mlScriptTrack = track("ml1", "ഉയിരിൻ നാഥനേ", sushin)
        engine.recordPlayback(mlScriptTrack, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)

        // 2. Explicit tag/genre teaches Ed Sheeran -> english
        now += 210_000L
        val edTagged = track("en1", "Shape of You", edSheeran, genres = setOf("English", "Pop"))
        engine.recordPlayback(edTagged, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)

        // 3. Search query with language keyword propagates to selected artist Imagine Dragons -> english
        now += 60_000L
        val idTrack = track("en2", "Believer", imagineDragons)
        engine.recordSearchSelection(
            query = "english songs imagine dragons",
            targetType = SearchTargetType.TRACK,
            track = idTrack,
            artist = imagineDragons,
            timestampMs = now
        )

        val profile = engine.snapshot()
        assertEquals("malayalam", profile.artistLanguages["artist:sushin shyam"])
        assertEquals("english", profile.artistLanguages["artist:ed sheeran"])
        assertEquals("english", profile.artistLanguages["artist:imagine dragons"])

        // 4. Subsequent untagged track by Ed Sheeran inherits english; unknown Latin-script track stays neutral
        val edUntagged = track("en3", "Perfect", edSheeran)
        val neutralLatin = track("u1", "Romanized Title", unknownArtist)
        val recEd = engine.scoreTrack(edUntagged, RecommendationRequest(nowMs = now + 5_000L))
        val recNeutral = engine.scoreTrack(neutralLatin, RecommendationRequest(nowMs = now + 5_000L))

        assertTrue(recEd.reasons.contains(RecommendationReason.LANGUAGE_MATCH))
        assertFalse(recNeutral.reasons.contains(RecommendationReason.LANGUAGE_MATCH))
        assertEquals(0.0, recNeutral.breakdown[ScoreComponent.LANGUAGE] ?: 0.0, 1e-9)
    }

    @Test
    fun `home mix balances primary malayalam and secondary english listening without starving english`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val sushin = PiperArtist(name = "Sushin Shyam")
        val thaikkudam = PiperArtist(name = "Thaikkudam Bridge")
        val vidyasagar = PiperArtist(name = "Vidyasagar")
        val edSheeran = PiperArtist(name = "Ed Sheeran")
        val imagineDragons = PiperArtist(name = "Imagine Dragons")

        // ~75-80% Malayalam listening
        val mlArtists = listOf(sushin, thaikkudam, vidyasagar)
        repeat(12) { idx ->
            now += 200_000L
            engine.recordPlayback(
                track("ml_play_$idx", "Malayalam Song $idx", mlArtists[idx % mlArtists.size], genres = setOf("Malayalam")),
                200_000L,
                endReason = PlaybackEndReason.COMPLETED,
                timestampMs = now
            )
        }

        // ~20-25% English listening (Ed Sheeran & Imagine Dragons)
        repeat(2) { idx ->
            now += 200_000L
            engine.recordPlayback(
                track("ed_play_$idx", "Ed Hit $idx", edSheeran, genres = setOf("English")),
                200_000L,
                endReason = PlaybackEndReason.COMPLETED,
                timestampMs = now
            )
        }
        repeat(2) { idx ->
            now += 200_000L
            engine.recordPlayback(
                track("id_play_$idx", "Dragons Hit $idx", imagineDragons, genres = setOf("English")),
                200_000L,
                endReason = PlaybackEndReason.COMPLETED,
                timestampMs = now
            )
        }

        val summary = engine.summarizeProfile(nowMs = now + 1_000L)
        assertEquals("Malayalam", summary.topLanguages.first().name)
        assertEquals("English", summary.topLanguages[1].name)
        assertTrue(summary.secondaryLanguageDiscoveryQuery != null)

        val candidates = buildList {
            repeat(10) { idx ->
                add(track("ml_cand_$idx", "Fresh Malayalam $idx", mlArtists[idx % mlArtists.size], genres = setOf("Malayalam")))
            }
            add(track("ed_cand_1", "Bad Habits", edSheeran, genres = setOf("English")))
            add(track("ed_cand_2", "Photograph", edSheeran, genres = setOf("English")))
            add(track("id_cand_1", "Thunder", imagineDragons, genres = setOf("English")))
            add(track("id_cand_2", "Demons", imagineDragons, genres = setOf("English")))
        }

        val homeMix = engine.recommend(
            candidates = candidates,
            request = RecommendationRequest(
                limit = 10,
                mode = RecommendationMode.HOME_MIX,
                nowMs = now + 10_000L
            )
        )

        assertEquals(10, homeMix.size)
        val mlCount = homeMix.count { it.track.genres.contains("Malayalam") }
        val enCount = homeMix.count { it.track.genres.contains("English") }
        assertTrue("Expected Malayalam to remain primary ($mlCount)", mlCount in 6..8)
        assertTrue("Expected secondary English tracks to be preserved ($enCount)", enCount >= 2)
    }

    @Test
    fun `up next radio stays in the playing seed language even when secondary`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val sushin = PiperArtist(name = "Sushin Shyam")
        val edSheeran = PiperArtist(name = "Ed Sheeran")
        val imagineDragons = PiperArtist(name = "Imagine Dragons")

        // Mostly Malayalam history, occasional English listening
        repeat(10) { idx ->
            now += 200_000L
            engine.recordPlayback(
                track("ml_$idx", "Malayalam $idx", sushin, genres = setOf("Malayalam")),
                200_000L,
                endReason = PlaybackEndReason.COMPLETED,
                timestampMs = now
            )
        }
        repeat(3) { idx ->
            now += 200_000L
            engine.recordPlayback(
                track("en_$idx", "English $idx", edSheeran, genres = setOf("English")),
                200_000L,
                endReason = PlaybackEndReason.COMPLETED,
                timestampMs = now
            )
        }

        val englishSeed = track("seed_en", "Shape of You", edSheeran, genres = setOf("English"))
        val malayalamSeed = track("seed_ml", "Illuminati", sushin, genres = setOf("Malayalam"))

        val radioPool = listOf(
            track("cand_ml", "Kuthanthram", sushin, genres = setOf("Malayalam")),
            track("cand_en_id", "Believer", imagineDragons, genres = setOf("English")),
            track("cand_en_ed", "Shivers", edSheeran, genres = setOf("English"))
        )

        val enRadio = engine.recommend(
            candidates = radioPool,
            request = RecommendationRequest(
                limit = 3,
                mode = RecommendationMode.UP_NEXT_RADIO,
                seedTrack = englishSeed,
                nowMs = now + 5_000L
            )
        )
        assertEquals(2, enRadio.size)
        assertTrue(enRadio.all { it.track.genres.contains("English") })
        assertFalse(enRadio.any { it.track.id == "cand_ml" })
        assertTrue(enRadio.first().reasons.contains(RecommendationReason.LANGUAGE_MATCH))

        val mlRadio = engine.recommend(
            candidates = radioPool,
            request = RecommendationRequest(
                limit = 3,
                mode = RecommendationMode.UP_NEXT_RADIO,
                seedTrack = malayalamSeed,
                nowMs = now + 5_000L
            )
        )
        assertEquals(listOf("cand_ml"), mlRadio.map { it.track.id })
        assertTrue(mlRadio.first().reasons.contains(RecommendationReason.LANGUAGE_MATCH))
    }

    @Test
    fun `up next radio isolates unrelated global history and infers seed language from radio pool`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val sushin = PiperArtist(name = "Sushin Shyam")
        val jakes = PiperArtist(name = "Jakes Bejoy")
        val hesham = PiperArtist(name = "Hesham Abdul Wahab")
        val edSheeran = PiperArtist(name = "Ed Sheeran")
        val coldplay = PiperArtist(name = "Coldplay")

        // Heavy English listening + likes + searches
        repeat(6) { idx ->
            now += 200_000L
            val edTrack = track("ed_hist_$idx", "Ed Song $idx", edSheeran, genres = setOf("English"))
            engine.recordPlayback(edTrack, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        val likedEd = track("ed_liked", "Perfect", edSheeran, genres = setOf("English"))
        engine.likeTrack(likedEd, now + 1_000L)
        engine.recordSearchQuery("Ed Sheeran", timestampMs = now + 2_000L)

        // Play an untagged Coldplay track so Coldplay has strong history without explicit language metadata
        val coldplayHit = track("cp_hit", "Yellow", coldplay)
        repeat(4) {
            now += 200_000L
            engine.recordPlayback(coldplayHit, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        engine.likeTrack(coldplayHit, now + 1_000L)
        engine.recordSearchQuery("Coldplay Yellow", timestampMs = now + 2_000L)

        // Malayalam listening + immediate session transition from English should NOT create cross-language co-occurrence
        now += 60_000L
        val mlIntro = track("ml_intro", "ഉയിരിൻ", sushin)
        engine.recordPlayback(mlIntro, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        now += 210_000L
        engine.recordPlayback(track("ml_jakes", "Malayalam Vibe", jakes, genres = setOf("Malayalam")), 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)

        assertFalse(engine.snapshot().artistCoOccurrence["artist:ed sheeran"]?.containsKey("artist:sushin shyam") == true)

        // Now play an untagged Romanized Malayalam seed ("Darshana" by Hesham, unseen artist)
        val untaggedMalayalamSeed = track("seed_darshana", "Darshana", hesham)
        val radioPool = listOf(
            track("cand_cp", "Fix You", coldplay),
            track("cand_ed", "Bad Habits", edSheeran),
            track("cand_ml_1", "Kuthanthram", sushin),
            track("cand_ml_2", "Kalapakkaara", jakes),
            track("cand_ml_new", "Aaradhike", PiperArtist(name = "Sooraj Santhosh"))
        )

        val radioRecs = engine.recommend(
            candidates = radioPool,
            request = RecommendationRequest(
                limit = radioPool.size,
                mode = RecommendationMode.UP_NEXT_RADIO,
                seedTrack = untaggedMalayalamSeed,
                nowMs = now + 10_000L
            )
        )

        // Ed Sheeran is known English -> strictly excluded via pool consensus ("malayalam")
        assertFalse(radioRecs.any { it.track.id == "cand_ed" })
        // Coldplay (no language tag, but unrelated to Malayalam seed) must NOT hijack the queue ahead of Malayalam tracks
        val mlIds = radioRecs.map { it.track.id }
        assertTrue(mlIds.indexOf("cand_ml_1") < mlIds.indexOf("cand_cp"))
        assertTrue(mlIds.indexOf("cand_ml_2") < mlIds.indexOf("cand_cp"))
        assertTrue(radioRecs.first { it.track.id == "cand_cp" }.score <= 0.0)
    }

    @Test
    fun `profile v3 migration backfills languages and artist languages`() {
        val v3 = PiperProfile(
            version = 3,
            tracks = mapOf(
                "ml_old" to TrackAffinityState(
                    trackId = "ml_old",
                    title = "ഉയിരിൻ",
                    artistKeys = listOf("artist:sushin shyam"),
                    affinityScore = 4.0,
                    playCount = 3,
                    lastInteractedAtMs = 1_000_000L
                ),
                "en_old" to TrackAffinityState(
                    trackId = "en_old",
                    title = "Shape of You",
                    artistKeys = listOf("artist:ed sheeran"),
                    tags = setOf("English"),
                    affinityScore = 2.0,
                    playCount = 2,
                    isLiked = true,
                    lastInteractedAtMs = 1_000_500L
                )
            )
        )
        val raw = PiperProfileSerializer.encodeToJson(v3)
        val migrated = PiperProfileSerializer.decodeFromJson(raw)

        assertEquals(PiperProfile.CURRENT_VERSION, migrated.version)
        assertEquals("malayalam", migrated.tracks.getValue("ml_old").language)
        assertEquals("english", migrated.tracks.getValue("en_old").language)
        assertEquals("malayalam", migrated.artistLanguages["artist:sushin shyam"])
        assertEquals("english", migrated.artistLanguages["artist:ed sheeran"])
        assertTrue(migrated.languages.containsKey("lang:malayalam"))
        assertTrue(migrated.languages.containsKey("lang:english"))
    }

    @Test
    fun `multilingual artist distribution avoids pinning singer to a single language`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })
        val shreya = PiperArtist(name = "Shreya Ghoshal")
        val vijayYesudas = PiperArtist(name = "Vijay Yesudas")

        // Shreya sings both Hindi and Malayalam tracks -> should become multilingual (no single dominant pin)
        val hiTrack = track("hi_1", "Tum Kya Mile", shreya, genres = setOf("Hindi"))
        val mlTrack = track("ml_1", "Poomuthole", shreya, genres = setOf("Malayalam"))
        engine.recordPlayback(hiTrack, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        now += 250_000L
        engine.recordPlayback(mlTrack, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)

        val profile = engine.snapshot()
        assertFalse(profile.artistLanguages.containsKey("artist:shreya ghoshal"))
        assertTrue((profile.artistLanguageCounts["artist:shreya ghoshal"]?.size ?: 0) == 2)

        // When playing Malayalam radio seed, a new Hindi track by Shreya is excluded if tagged Hindi,
        // while an untagged collab with Vijay Yesudas (known Malayalam) resolves to Malayalam!
        engine.recordPlayback(
            track("ml_vijay", "Malayalam Melody", vijayYesudas, genres = setOf("Malayalam")),
            200_000L,
            endReason = PlaybackEndReason.COMPLETED,
            timestampMs = now + 200_000L
        )
        val mlSeed = track("ml_seed", "Malayalam Seed", vijayYesudas, genres = setOf("Malayalam"))
        val collab = PiperTrack(id = "collab_1", title = "Kaathirunnu", artists = listOf(shreya, vijayYesudas))
        val explicitHindi = track("hi_new", "New Hindi Song", shreya, genres = setOf("Hindi"))

        val radioRecs = engine.recommend(
            candidates = listOf(collab, explicitHindi),
            request = RecommendationRequest(
                limit = 5,
                mode = RecommendationMode.UP_NEXT_RADIO,
                seedTrack = mlSeed,
                nowMs = now + 400_000L
            )
        )
        assertTrue(radioRecs.any { it.track.id == "collab_1" })
        assertFalse(radioRecs.any { it.track.id == "hi_new" })
    }

    @Test
    fun `style and version tags are inferred from titles without explicit genres`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val lofiA = track("lofi_1", "Rainy Night (Lo-Fi Mix)", PiperArtist(name = "LoArtist A"))
        val lofiB = track("lofi_2", "Midnight Coffee (Lofi)", PiperArtist(name = "LoArtist B"))
        val remixA = track("rem_1", "Club Anthem (DJ Remix)", PiperArtist(name = "RemArtist A"))

        engine.recordPlayback(lofiA, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        now += 220_000L
        engine.likeTrack(lofiA, now)
        now += 10_000L
        engine.recordPlayback(remixA, 10_000L, endReason = PlaybackEndReason.SKIPPED, timestampMs = now)

        val lofiCand = track("cand_lofi", "Quiet Walk (Lo-Fi)", PiperArtist(name = "Unheard Lo"))
        val remixCand = track("cand_remix", "Party Beat (Remix)", PiperArtist(name = "Unheard Rem"))

        val recs = engine.recommend(
            candidates = listOf(remixCand, lofiCand, lofiB),
            request = RecommendationRequest(limit = 3, mode = RecommendationMode.HOME_MIX, includeExplorationSlots = false, nowMs = now + 10_000L)
        )
        assertEquals("cand_lofi", recs.first().track.id)
        assertTrue(recs.first().reasons.contains(RecommendationReason.MATCHING_TAG))
    }

    @Test
    fun `dismissTrack cools down dismissed radio track without permanently blacklisting it`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })
        val t1 = track("t1", "Song One", artistA)
        val t2 = track("t2", "Song Two", artistB)

        engine.recordPlayback(t1, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        engine.recordPlayback(t2, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now + 10_000L)
        engine.dismissTrack(t1, fromRadio = true, timestampMs = now + 20_000L)

        assertFalse(engine.isTrackDisliked("t1"))
        val recs = engine.recommend(
            candidates = listOf(t1, t2),
            request = RecommendationRequest(limit = 2, mode = RecommendationMode.UP_NEXT_RADIO, nowMs = now + 30_000L)
        )
        assertEquals("t2", recs.first().track.id)
    }

    @Test
    fun `consecutive artist and album spacing prevents clustering in radio queues`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        // User likes both Artist A and Artist B (A slightly higher, B very close)
        repeat(3) {
            now += 200_000L
            engine.recordPlayback(track("seed_a_$it", "Hit A $it", artistA, albumDiscovery), 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        repeat(2) {
            now += 200_000L
            engine.recordPlayback(track("seed_b_$it", "Hit B $it", artistB, albumCurrents), 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }

        val candidates = listOf(
            track("a1", "Cand A1", artistA, albumDiscovery),
            track("a2", "Cand A2", artistA, albumDiscovery),
            track("b1", "Cand B1", artistB, albumCurrents),
            track("b2", "Cand B2", artistB, albumCurrents)
        )
        val recs = engine.recommend(
            candidates = candidates,
            request = RecommendationRequest(limit = 4, mode = RecommendationMode.HOME_MIX, includeExplorationSlots = false, nowMs = now + 10_000L)
        )
        val artistsOrder = recs.map { it.track.artists.first().name }
        assertTrue(artistsOrder[0] != artistsOrder[1])
        assertTrue(artistsOrder[1] != artistsOrder[2])
    }

    @Test
    fun `recommendAlbums recommendArtists and recommendPlaylists personalize entities`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })
        val sushin = PiperArtist(id = "art_ml", name = "Sushin Shyam")
        val aavesham = PiperAlbum(id = "alb_aav", title = "Aavesham")
        val mlTrack = track("t_ml", "Illuminati", sushin, aavesham, genres = setOf("Malayalam"))
        engine.recordPlayback(mlTrack, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        engine.likeTrack(mlTrack, now + 1_000L)
        engine.blockArtist(PiperArtist(id = "art_blk", name = "Blocked Artist"), now + 2_000L)

        val albums = engine.recommendAlbums(
            candidates = listOf(
                PiperAlbumCandidate(id = "alb_other", title = "Random Album", artists = listOf(artistC)),
                PiperAlbumCandidate(id = "alb_blk", title = "Blocked Album", artists = listOf(PiperArtist(id = "art_blk", name = "Blocked Artist"))),
                PiperAlbumCandidate(id = "alb_aav", title = "Aavesham", artists = listOf(sushin))
            ),
            nowMs = now + 3_000L
        )
        assertEquals(listOf("alb_aav", "alb_other"), albums.map { it.id })

        val artists = engine.recommendArtists(
            candidates = listOf(
                PiperArtistCandidate(id = "art_c", name = "Tame Impala"),
                PiperArtistCandidate(id = "art_blk", name = "Blocked Artist"),
                PiperArtistCandidate(id = "art_ml", name = "Sushin Shyam")
            ),
            nowMs = now + 3_000L
        )
        assertEquals(listOf("art_ml", "art_c"), artists.map { it.id })

        val playlists = engine.recommendPlaylists(
            candidates = listOf(
                PiperPlaylistCandidate(id = "pl_other", title = "Heavy Metal Hits"),
                PiperPlaylistCandidate(id = "pl_ml", title = "Malayalam Chill - Sushin Shyam Mix")
            ),
            nowMs = now + 3_000L
        )
        assertEquals("pl_ml", playlists.first().id)
    }

    @Test
    fun `blocking album removes album and its tracks from recommendations`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })
        val albumToBlock = PiperAlbum(id = "alb_blocked", title = "Disliked Album")
        val trackInBlockedAlbum = track("t_blocked", "Track In Blocked Album", artistA, albumToBlock)
        val normalTrack = track("t_normal", "Normal Track", artistB, albumCurrents)

        engine.blockAlbum(albumToBlock, timestampMs = now)

        val recs = engine.recommend(
            candidates = listOf(trackInBlockedAlbum, normalTrack),
            request = RecommendationRequest(nowMs = now + 1000L)
        )
        assertEquals(1, recs.size)
        assertEquals("t_normal", recs.first().track.id)

        val albumRecs = engine.recommendAlbums(
            candidates = listOf(
                PiperAlbumCandidate(id = "alb_blocked", title = "Disliked Album", artists = listOf(artistA)),
                PiperAlbumCandidate(id = "alb_normal", title = "Currents", artists = listOf(artistB))
            ),
            nowMs = now + 1000L
        )
        assertEquals(1, albumRecs.size)
        assertEquals("alb_normal", albumRecs.first().id)
    }

    @Test
    fun `followed artist is treated as liked artist with persistent recommendation boost`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        engine.followArtist(artistA, timestampMs = now)
        assertTrue(engine.isArtistFollowed(artistA))
        assertEquals(1, engine.snapshot().artists.getValue("artist:daft punk").likeCount)

        // Advance far in time (120 days) so time-decayed affinity alone would fade, yet follow persists
        now += 120.days.inWholeMilliseconds

        val followedTrack = track("dp_new", "Instant Crush", artistA, albumDiscovery)
        val neutralTrack = track("rh_new", "Creep", artistC, albumOkComputer)

        val recs = engine.recommend(
            candidates = listOf(neutralTrack, followedTrack),
            request = RecommendationRequest(nowMs = now)
        )
        assertEquals("dp_new", recs.first().track.id)
        assertTrue(recs.first().reasons.contains(RecommendationReason.FOLLOWED_ARTIST))
        assertTrue(recs.first().reasons.contains(RecommendationReason.FAVORITE_ARTIST))
        assertTrue(recs.first().reasons.contains(RecommendationReason.FRESH_DISCOVERY))

        val summary = engine.summarizeProfile(nowMs = now)
        assertTrue(summary.topArtists.any { it.name == "Daft Punk" })

        val albumRecs = engine.recommendAlbums(
            candidates = listOf(
                PiperAlbumCandidate(id = "alb_c", title = "OK Computer", artists = listOf(artistC)),
                PiperAlbumCandidate(id = "alb_a", title = "Discovery", artists = listOf(artistA))
            ),
            nowMs = now
        )
        assertEquals("alb_a", albumRecs.first().id)

        // Unfollowing clears liked-artist treatment
        engine.unfollowArtist(artistA, timestampMs = now + 1_000L)
        assertFalse(engine.isArtistFollowed(artistA))
        assertEquals(0, engine.snapshot().artists.getValue("artist:daft punk").likeCount)
    }

    @Test
    fun `maxPerArtist override allows surfacing full followed artist catalog`() {
        val now = 1_000_000_000L
        val engine = PiperEngine(
            config = PiperConfig(maxRecommendationsPerArtist = 3),
            clock = { now }
        )
        engine.followArtist(artistA, timestampMs = now)

        val dpSongs = (1..6).map { i -> track("dp_$i", "Daft Song $i", artistA) }
        val otherSongs = (1..4).map { i -> track("other_$i", "Other Song $i", artistC) }

        val recs = engine.recommend(
            candidates = dpSongs + otherSongs,
            request = RecommendationRequest(
                limit = 8,
                mode = RecommendationMode.HOME_MIX,
                includeExplorationSlots = false,
                maxPerArtist = 6,
                nowMs = now + 1_000L
            )
        )
        assertEquals(8, recs.size)
        assertEquals(6, recs.count { it.track.artists.first().name == "Daft Punk" })
    }

    @Test
    fun `maturityFor reflects interaction thresholds`() {
        val engine = PiperEngine()
        assertEquals(ProfileMaturity.COLD_START, engine.maturityFor())

        var now = 1_000_000_000L
        repeat(5) { idx ->
            now += 10_000L
            engine.recordPlayback(track("w_$idx", "Song $idx", artistA), 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        assertEquals(ProfileMaturity.WARMING_UP, engine.maturityFor())

        repeat(20) { idx ->
            now += 10_000L
            engine.recordPlayback(track("p_$idx", "Song P$idx", artistB), 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        assertEquals(ProfileMaturity.PERSONALIZED, engine.maturityFor())
    }

    @Test
    fun `hasEnoughDataForCandidateGeneration gates on maturity and positive artist signals`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        // Cold start -> false
        assertFalse(engine.hasEnoughDataForCandidateGeneration(nowMs = now))

        // Warming up (< 25 interactions) -> false even with a followed artist
        engine.followArtist(artistA, timestampMs = now)
        repeat(10) { idx ->
            now += 10_000L
            engine.recordPlayback(track("w_$idx", "Warmup $idx", artistA), 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        assertEquals(ProfileMaturity.WARMING_UP, engine.maturityFor())
        assertFalse(engine.hasEnoughDataForCandidateGeneration(nowMs = now))

        // Reaches PERSONALIZED (>= 25 interactions) with non-blocked positive artist -> true
        repeat(15) { idx ->
            now += 10_000L
            engine.recordPlayback(track("p_$idx", "Pers $idx", artistB), 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        assertEquals(ProfileMaturity.PERSONALIZED, engine.maturityFor())
        assertTrue(engine.hasEnoughDataForCandidateGeneration(nowMs = now))

        // If the only artists are blocked -> false
        engine.blockArtist(artistA, timestampMs = now + 1_000L)
        engine.blockArtist(artistB, timestampMs = now + 2_000L)
        assertFalse(engine.hasEnoughDataForCandidateGeneration(nowMs = now + 3_000L))
    }

    @Test
    fun `buildHomeCandidatePlan selects context followed co-occurring secondary language and rediscovery candidates`() {
        var now = 1_000_000_000L
        var clockNow = now
        val engine = PiperEngine(clock = { clockNow })

        val sushin = PiperArtist(id = "UC_sushin", name = "Sushin Shyam")
        val jakes = PiperArtist(id = "UC_jakes", name = "Jakes Bejoy")
        val edSheeran = PiperArtist(id = "UC_ed", name = "Ed Sheeran")
        val blockedArtist = PiperArtist(id = "UC_blk", name = "Blocked Band")

        // Old favorite track that qualifies for rediscovery (>= 14 days old)
        val oldMl = track("ml_old_fav", "Kumbalangi Nights", sushin, genres = setOf("Malayalam"))
        engine.recordPlayback(oldMl, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        engine.likeTrack(oldMl, timestampMs = now + 5_000L)

        // Old disliked track must NOT appear in rediscovery
        val oldDisliked = track("ml_old_bad", "Disliked Song", sushin, genres = setOf("Malayalam"))
        engine.recordPlayback(oldDisliked, 20_000L, endReason = PlaybackEndReason.SKIPPED, timestampMs = now + 10_000L)
        engine.dislikeTrack(oldDisliked, timestampMs = now + 15_000L)

        // Advance 20 days
        now += 20.days.inWholeMilliseconds
        clockNow = now

        // Build primary Malayalam session history + co-occurrence Sushin -> Jakes
        repeat(10) { idx ->
            now += 200_000L
            engine.recordPlayback(track("ml_s_$idx", "Sushin Track $idx", sushin, genres = setOf("Malayalam")), 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
            now += 200_000L
            engine.recordPlayback(track("ml_j_$idx", "Jakes Track $idx", jakes, genres = setOf("Malayalam")), 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        // Secondary English listening
        repeat(4) { idx ->
            now += 200_000L
            engine.recordPlayback(track("en_ed_$idx", "Ed Track $idx", edSheeran, genres = setOf("English")), 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        engine.followArtist(artistA.copy(id = "UC_daft"), timestampMs = now + 1_000L)
        engine.blockArtist(blockedArtist, timestampMs = now + 2_000L)
        engine.recordSearchQuery("Malayalam Chill", timestampMs = now + 3_000L)

        clockNow = now + 10_000L
        assertTrue(engine.hasEnoughDataForCandidateGeneration(nowMs = clockNow))

        val plan = engine.buildHomeCandidatePlan(maxArtists = 6, maxQueries = 4, maxRediscover = 8, nowMs = clockNow)
        val targetNames = plan.artistTargets.map { it.name }.toSet()
        assertTrue("Expected primary artist Sushin Shyam in $targetNames", "Sushin Shyam" in targetNames)
        assertTrue("Expected co-occurring Jakes Bejoy in $targetNames", "Jakes Bejoy" in targetNames)
        assertTrue("Expected secondary language Ed Sheeran in $targetNames", "Ed Sheeran" in targetNames)
        assertFalse("Blocked artist must not be targeted", "Blocked Band" in targetNames)

        assertTrue(plan.searchQueries.any { it.contains("Malayalam", ignoreCase = true) })
        assertTrue("Expected ml_old_fav in rediscovery ${plan.rediscoverTrackIds}", "ml_old_fav" in plan.rediscoverTrackIds)
        assertFalse("Disliked track must not be in rediscovery", "ml_old_bad" in plan.rediscoverTrackIds)
        assertTrue(plan.supplementSeedTrackIds.isNotEmpty())
    }

    @Test
    fun `buildRadioCandidatePlan stays language-scoped and excludes disliked or cooled-down tracks`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val sushin = PiperArtist(id = "UC_sushin", name = "Sushin Shyam")
        val jakes = PiperArtist(id = "UC_jakes", name = "Jakes Bejoy")
        val edSheeran = PiperArtist(id = "UC_ed", name = "Ed Sheeran")

        // Play Malayalam tracks across Sushin & Jakes so they co-occur in Malayalam
        val mlOldEnough = track("ml_eligible", "Aavesham Theme", jakes, genres = setOf("Malayalam"))
        engine.recordPlayback(mlOldEnough, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        engine.likeTrack(mlOldEnough, timestampMs = now + 5_000L)

        now += 200_000L
        val mlCoSeed = track("ml_co", "Kuthanthram", sushin, genres = setOf("Malayalam"))
        engine.recordPlayback(mlCoSeed, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)

        // Disliked Malayalam track
        val mlDisliked = track("ml_disliked", "Disliked ML", jakes, genres = setOf("Malayalam"))
        engine.dislikeTrack(mlDisliked, timestampMs = now + 5_000L)

        // Advance past recentPlayCooldownMs (45m) so ml_eligible and ml_co are out of cooldown
        now += 2.hours.inWholeMilliseconds

        // English listening right before the radio seed
        val enHit = track("en_hit", "Perfect", edSheeran, genres = setOf("English"))
        engine.recordPlayback(enHit, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)

        // Recently played Malayalam track (within cooldown -> excluded from profileTrackIds)
        now += 200_000L
        val mlJustPlayed = track("ml_recent", "Just Played ML", sushin, genres = setOf("Malayalam"))
        engine.recordPlayback(mlJustPlayed, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)

        val seed = track("seed_ml", "Illuminati", sushin, genres = setOf("Malayalam"))
        val plan = engine.buildRadioCandidatePlan(
            seedTrack = seed,
            maxArtists = 4,
            maxQueries = 2,
            maxProfileTracks = 12,
            nowMs = now + 10_000L
        )

        assertEquals("malayalam", plan.seedLanguage)
        val targetNames = plan.artistTargets.map { it.name }.toSet()
        assertTrue("Sushin Shyam" in targetNames)
        assertTrue("Jakes Bejoy" in targetNames)
        assertFalse("English artist Ed Sheeran must be excluded from Malayalam radio targets", "Ed Sheeran" in targetNames)

        assertTrue("ml_eligible" in plan.profileTrackIds)
        assertFalse("en_hit" in plan.profileTrackIds)
        assertFalse("ml_disliked" in plan.profileTrackIds)
        assertFalse("ml_recent" in plan.profileTrackIds)
        assertTrue(plan.searchQueries.isNotEmpty())
    }

    @Test
    fun `enrichTrackMetadata backfills tags and releaseYear without bumping totalInteractions and enables tag and era matching for unseen artists`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val bareLiked = track("bare_1", "Midnight Signal", artistA)
        val bareDisliked = track("bare_bad", "Bad Signal", artistC)
        val bareEarlySkipped = track("bare_skip", "Skipped Signal", artistC)

        engine.recordPlayback(bareLiked, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        now += 10_000L
        engine.likeTrack(bareLiked, timestampMs = now)

        now += 10_000L
        engine.recordPlayback(bareDisliked, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        engine.dislikeTrack(bareDisliked, timestampMs = now + 1_000L)

        now += 10_000L
        engine.recordPlayback(bareEarlySkipped, 5_000L, endReason = PlaybackEndReason.SKIPPED, timestampMs = now)

        val interactionsBefore = engine.snapshot().totalInteractions

        // Enrich the liked track
        now += 5_000L
        engine.enrichTrackMetadata(
            bareLiked.copy(genres = setOf("synthpop", "melancholic"), releaseYear = 1997),
            timestampMs = now
        )
        // Disliked and early-skipped-only tracks should be ignored
        engine.enrichTrackMetadata(
            bareDisliked.copy(genres = setOf("noise"), releaseYear = 1965),
            timestampMs = now
        )
        engine.enrichTrackMetadata(
            bareEarlySkipped.copy(genres = setOf("noise"), releaseYear = 1965),
            timestampMs = now
        )

        val after = engine.snapshot()
        assertEquals(interactionsBefore, after.totalInteractions)
        val enrichedState = after.tracks.getValue("bare_1")
        assertEquals(1997, enrichedState.releaseYear)
        assertTrue("synthpop" in enrichedState.tags)
        assertTrue("melancholic" in enrichedState.tags)
        assertFalse(after.tags.containsKey("tag:noise"))
        assertEquals(null, after.tracks.getValue("bare_bad").releaseYear)
        assertEquals(null, after.tracks.getValue("bare_skip").releaseYear)

        // Brand-new unseen artists should now be matched via tags + 1990s era!
        val unseenMatch = track(
            id = "unseen_match",
            title = "Neon Dreams",
            artist = PiperArtist(name = "Unseen Synth Act"),
            genres = setOf("synthpop", "melancholic"),
            releaseYear = 1998
        )
        val unseenMismatch = track(
            id = "unseen_other",
            title = "Modern Slam",
            artist = PiperArtist(name = "Unseen Metal Act"),
            genres = setOf("heavy metal"),
            releaseYear = 2024
        )

        val recs = engine.recommend(
            candidates = listOf(unseenMismatch, unseenMatch),
            request = RecommendationRequest(
                limit = 2,
                mode = RecommendationMode.HOME_MIX,
                includeExplorationSlots = false,
                nowMs = now + 5_000L
            )
        )
        assertEquals("unseen_match", recs.first().track.id)
        assertTrue(recs.first().reasons.contains(RecommendationReason.MATCHING_TAG))
        assertTrue((recs.first().breakdown[ScoreComponent.TAG] ?: 0.0) > 0.0)
        assertTrue((recs.first().breakdown[ScoreComponent.ERA] ?: 0.0) > 0.0)
    }

    @Test
    fun `enrichTrackMetadata is idempotent for already enriched tags and releaseYear`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })
        val song = track("song_1", "Digital Love", artistA)
        engine.recordPlayback(song, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        engine.likeTrack(song, timestampMs = now + 1_000L)

        now += 5_000L
        engine.enrichTrackMetadata(
            song.copy(genres = setOf("french house", "electronic"), releaseYear = 2001),
            timestampMs = now
        )
        val firstSnapshot = engine.snapshot()
        val firstTagScore = firstSnapshot.tags.getValue("tag:french house").affinityScore
        val firstEraScore = firstSnapshot.eraAffinity.getValue(2000)

        // Second enrichment with same tags (different case) and same year must not double-count
        now += 10_000L
        engine.enrichTrackMetadata(
            song.copy(genres = setOf("French House", "Electronic"), releaseYear = 2001),
            timestampMs = now
        )
        val secondSnapshot = engine.snapshot()
        assertEquals(firstSnapshot.totalInteractions, secondSnapshot.totalInteractions)
        assertEquals(firstTagScore, secondSnapshot.tags.getValue("tag:french house").affinityScore, 1e-9)
        assertEquals(firstEraScore, secondSnapshot.eraAffinity.getValue(2000), 1e-9)
    }

    @Test
    fun `summarizeProfile exposes topGenresAndMoods topEras and home candidate plan uses era tag queries`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        repeat(26) { idx ->
            now += 200_000L
            engine.recordPlayback(
                track(
                    id = "synth_$idx",
                    title = "Retro Track $idx",
                    artist = if (idx % 2 == 0) artistA else artistB,
                    genres = setOf("English", "synthpop", "dream pop"),
                    releaseYear = 1995
                ),
                200_000L,
                endReason = PlaybackEndReason.COMPLETED,
                timestampMs = now
            )
        }

        val summary = engine.summarizeProfile(limit = 5, nowMs = now + 1_000L)
        assertEquals(listOf(1990), summary.topEras)
        val genreNames = summary.topGenresAndMoods.map { it.name.lowercase() }
        assertTrue("synthpop" in genreNames)
        assertTrue("dream pop" in genreNames)
        assertFalse("Language tags should be filtered from topGenresAndMoods", "english" in genreNames)

        val plan = engine.buildHomeCandidatePlan(maxQueries = 6, nowMs = now + 1_000L)
        assertTrue(plan.searchQueries.any { it.contains("1990s", ignoreCase = true) })
    }

    @Test
    fun `recommendHeavyRotationTrackIds gates on maturity and ranks repeated and frequent tracks while excluding disliked or blocked`() {
        var now = 1_000_000_000L
        val engine = PiperEngine(clock = { now })

        val repeatedTrack = track("t_repeat", "Instant Crush", artistA)
        val frequentTrack = track("t_freq", "Let It Happen", artistB)
        val singlePlayTrack = track("t_single", "One Off", artistC)
        val dislikedRepeatTrack = track("t_disliked", "Disliked Repeat", artistA)
        val blockedArtist = PiperArtist(id = "art_blocked", name = "Blocked Band")
        val blockedRepeatTrack = track("t_blocked", "Blocked Repeat", blockedArtist)

        // Play repeatedTrack 2 times in quick succession -> triggers repeatCount + completionCount, but < 25 interactions
        repeat(2) {
            now += 200_000L
            engine.recordPlayback(repeatedTrack, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        assertEquals(ProfileMaturity.COLD_START, engine.maturityFor())
        assertTrue(engine.recommendHeavyRotationTrackIds(nowMs = now + 1_000L).isEmpty())

        // Repeat disliked and blocked tracks as well, plus a frequent track (3 completions)
        repeat(3) {
            now += 250_000L
            engine.recordPlayback(frequentTrack, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        repeat(2) {
            now += 200_000L
            engine.recordPlayback(dislikedRepeatTrack, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        engine.dislikeTrack(dislikedRepeatTrack, timestampMs = now + 1_000L)

        repeat(2) {
            now += 200_000L
            engine.recordPlayback(blockedRepeatTrack, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        engine.blockArtist(blockedArtist, timestampMs = now + 1_000L)

        // Single-play track
        now += 200_000L
        engine.recordPlayback(singlePlayTrack, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)

        // Reach PERSONALIZED maturity (>= 25 interactions) using distinct filler tracks
        repeat(16) { idx ->
            now += 200_000L
            engine.recordPlayback(
                track("filler_$idx", "Filler $idx", artistC),
                200_000L,
                endReason = PlaybackEndReason.COMPLETED,
                timestampMs = now
            )
        }
        assertEquals(ProfileMaturity.PERSONALIZED, engine.maturityFor())

        // Replay repeatedTrack twice more in a row to trigger another repeat + like boost
        repeat(2) {
            now += 200_000L
            engine.recordPlayback(repeatedTrack, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        engine.likeTrack(repeatedTrack, timestampMs = now + 1_000L)

        val heavyRotation = engine.recommendHeavyRotationTrackIds(limit = 10, nowMs = now + 2_000L)
        assertEquals(listOf("t_repeat", "t_freq"), heavyRotation)
        assertFalse("Single-play track should not appear in heavy rotation", "t_single" in heavyRotation)
        assertFalse("Disliked track should not appear in heavy rotation", "t_disliked" in heavyRotation)
        assertFalse("Blocked artist track should not appear in heavy rotation", "t_blocked" in heavyRotation)
    }

    @Test
    fun `assessUserKnowledge evaluates taste understanding rather than raw track counts`() {
        var now = 1_000_000_000L

        // 1. Empty profile
        val emptyEngine = PiperEngine(clock = { now })
        val emptyKnowledge = emptyEngine.assessUserKnowledge(nowMs = now)
        assertEquals(0f, emptyKnowledge.score)
        assertEquals(KnowledgeLevel.DISCOVERING, emptyKnowledge.level)
        assertFalse(emptyKnowledge.knowsUser)

        // 2. 25 early skips must NOT convince Piper it knows the user
        val skipEngine = PiperEngine(clock = { now })
        repeat(25) { idx ->
            now += 10_000L
            skipEngine.recordPlayback(
                track("skip_$idx", "Skipped $idx", PiperArtist(name = "Random $idx")),
                listenedMs = 4_000L,
                endReason = PlaybackEndReason.SKIPPED,
                timestampMs = now
            )
        }
        val skipKnowledge = skipEngine.assessUserKnowledge(nowMs = now + 1_000L)
        assertFalse("Skipping 25 tracks must not mark user as known", skipKnowledge.knowsUser)
        assertTrue("Skipping 25 tracks should keep confidence low, was ${skipKnowledge.score}", skipKnowledge.score < 0.25f)
        assertFalse(skipEngine.hasEnoughDataForCandidateGeneration(nowMs = now + 1_000L))

        // 3. Repeating a single song 25 times still lacks artist/taste breadth
        val narrowEngine = PiperEngine(clock = { now })
        val singleSong = track("only_one", "Only Song", artistA)
        repeat(25) {
            now += 200_000L
            narrowEngine.recordPlayback(singleSong, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }
        val narrowKnowledge = narrowEngine.assessUserKnowledge(nowMs = now + 1_000L)
        assertFalse("Playing 1 song 25 times should not pretend full knowledge", narrowKnowledge.knowsUser)

        // 4. Engaged multi-artist listening with anchors, tags, languages, eras, and multiple time buckets
        val engagedEngine = PiperEngine(clock = { now })
        val artists = (1..6).map { idx -> PiperArtist(id = "art_$idx", name = "Artist $idx") }
        val genres = listOf(
            setOf("English", "synthpop", "indie pop"),
            setOf("English", "dream pop", "electronic"),
            setOf("Malayalam", "melancholic", "acoustic"),
            setOf("English", "chillwave", "ambient"),
            setOf("English", "indie rock", "alt"),
            setOf("Malayalam", "folk", "cinematic")
        )
        val years = listOf(1998, 2004, 2015, 2019, 1995, 2022)

        // Session 1 (bucket A)
        artists.forEachIndexed { idx, artist ->
            repeat(2) { rep ->
                now += 210_000L
                val t = track(
                    id = "eng_s1_${idx}_$rep",
                    title = "Song $idx-$rep",
                    artist = artist,
                    genres = genres[idx],
                    releaseYear = years[idx]
                )
                engagedEngine.recordPlayback(t, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
                if (rep == 0 && idx < 4) engagedEngine.likeTrack(t, timestampMs = now + 1_000L)
            }
        }
        engagedEngine.followArtist(artists[0], timestampMs = now + 2_000L)
        engagedEngine.followArtist(artists[1], timestampMs = now + 3_000L)
        engagedEngine.recordSearchQuery("synthpop night drive", timestampMs = now + 4_000L)
        engagedEngine.recordSearchQuery("malayalam acoustic", timestampMs = now + 5_000L)

        // Session 2 (+8 hours -> different time bucket)
        now += 8.hours.inWholeMilliseconds
        artists.forEachIndexed { idx, artist ->
            now += 210_000L
            val t = track(
                id = "eng_s2_$idx",
                title = "Evening $idx",
                artist = artist,
                genres = genres[idx],
                releaseYear = years[idx]
            )
            engagedEngine.recordPlayback(t, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        }

        val engagedKnowledge = engagedEngine.assessUserKnowledge(nowMs = now + 1_000L)
        assertTrue("Expected engaged multi-dimension listener to reach ESTABLISHED, got $engagedKnowledge", engagedKnowledge.knowsUser)
        assertEquals(KnowledgeLevel.ESTABLISHED, engagedKnowledge.level)
        assertTrue(engagedKnowledge.score >= 0.70f)
        assertTrue(engagedEngine.hasEnoughDataForCandidateGeneration(nowMs = now + 1_000L))
    }

    private fun seedDeepTaste(
        engine: PiperEngine,
        startMs: Long = 1_700_000_000_000L,
        daySpan: Int,
        activeDays: Int
    ): Long {
        var now = startMs
        val artists = (1..7).map { idx -> PiperArtist(id = "art_deep_$idx", name = "Deep Artist $idx") }
        val genres = listOf(
            setOf("English", "synthpop", "indie pop"),
            setOf("English", "dream pop", "electronic"),
            setOf("Malayalam", "melancholic", "acoustic"),
            setOf("English", "chillwave", "ambient"),
            setOf("English", "indie rock", "alt"),
            setOf("Malayalam", "folk", "cinematic"),
            setOf("English", "shoegaze", "post-rock")
        )
        val years = listOf(1995, 2002, 2012, 2018, 2021, 1988, 2007)

        val stepDays = if (activeDays <= 1) 0.0 else daySpan.toDouble() / (activeDays - 1)
        for (d in 0 until activeDays) {
            val dayBase = startMs + (d * stepDays).toLong().days.inWholeMilliseconds
            val bucketOffset = if (d % 2 == 0) 0L else 8.hours.inWholeMilliseconds
            val a = artists[d % artists.size]
            val t = track(
                id = "deep_d${d}_a${d % artists.size}",
                title = "Deep Track $d",
                artist = a,
                album = PiperAlbum(id = "alb_deep_${d % 3}", title = "Deep Album ${d % 3}"),
                genres = genres[d % genres.size],
                releaseYear = years[d % years.size]
            )
            now = dayBase + bucketOffset + 10_000L
            engine.recordPlayback(
                t,
                200_000L,
                endReason = PlaybackEndReason.COMPLETED,
                suggestionSource = SuggestionSource.INNERTUBE,
                timestampMs = now
            )
            if (d < 4) {
                engine.likeTrack(t, timestampMs = now + 1_000L)
            }
        }
        engine.followArtist(artists[0], timestampMs = now + 2_000L)
        engine.followArtist(artists[1], timestampMs = now + 3_000L)
        engine.recordSearchQuery("synthpop night drive", fromSuggestion = true, timestampMs = now + 4_000L)
        engine.recordSearchQuery("malayalam acoustic", fromSuggestion = false, timestampMs = now + 5_000L)
        return now + 10_000L
    }

    @Test
    fun `takeover status locks Innertube observation for 30 days even with heavy single-day listening then ramps to full Piper control`() {
        val day0 = 1_700_000_000_000L
        val engine = PiperEngine(clock = { day0 })

        // Warm start with ancient historical DB timestamps must still anchor learning timeline to event.timestampMs (day0)
        engine.warmStart(
            seeds = listOf(
                WarmStartSeed(
                    track = track("ws_1", "Ancient Seed", artistA, genres = setOf("English", "synthpop"), releaseYear = 2001),
                    playCount = 10,
                    totalListenedMs = 2_000_000L,
                    isLiked = true,
                    lastPlayedAtMs = day0 - 365.days.inWholeMilliseconds
                )
            ),
            timestampMs = day0
        )
        assertEquals(day0, engine.snapshot().learningTimeline.learningStartedAtMs)

        // Heavy listening across only 1 day must stay in OBSERVING_INNERTUBE
        val afterDay0 = seedDeepTaste(engine, startMs = day0, daySpan = 0, activeDays = 1)
        val statusDay0 = engine.assessTakeoverStatus(nowMs = afterDay0)
        assertEquals(PiperLearningPhase.OBSERVING_INNERTUBE, statusDay0.phase)
        assertEquals(0.0, statusDay0.piperShare, 1e-6)
        assertEquals(1.0, statusDay0.innertubeShare, 1e-6)
        assertTrue(statusDay0.useInnertubeForRecommendations)
        assertFalse(statusDay0.allowAutoQueueSuggestions)
        assertEquals(30, statusDay0.daysRemainingToHybrid)

        // 15 days / 12 active days -> still observing (< 30 elapsed days)
        val hybridEngine = PiperEngine(clock = { day0 })
        val after15Days = seedDeepTaste(hybridEngine, startMs = day0, daySpan = 15, activeDays = 12)
        val status15 = hybridEngine.assessTakeoverStatus(nowMs = after15Days)
        assertEquals(PiperLearningPhase.OBSERVING_INNERTUBE, status15.phase)
        assertTrue(status15.daysRemainingToHybrid > 0)

        // 45 days / 15 active days -> HYBRID_BLENDING (~41% Piper share)
        val blendEngine = PiperEngine(clock = { day0 })
        val after45Days = seedDeepTaste(blendEngine, startMs = day0, daySpan = 45, activeDays = 15)
        val status45 = blendEngine.assessTakeoverStatus(nowMs = after45Days)
        assertEquals(PiperLearningPhase.HYBRID_BLENDING, status45.phase)
        assertTrue(status45.piperShare in 0.25..0.90)
        assertTrue(status45.useInnertubeForRecommendations)
        assertTrue(status45.allowAutoQueueSuggestions)

        // 95 days / 30 active days -> PIPER_CONTROLLED (Innertube only for song fetching, not recs)
        val fullEngine = PiperEngine(clock = { day0 })
        val after95Days = seedDeepTaste(fullEngine, startMs = day0, daySpan = 95, activeDays = 30)
        val status95 = fullEngine.assessTakeoverStatus(nowMs = after95Days)
        assertEquals(PiperLearningPhase.PIPER_CONTROLLED, status95.phase)
        assertEquals(1.0, status95.piperShare, 1e-6)
        assertEquals(0.0, status95.innertubeShare, 1e-6)
        assertFalse(status95.useInnertubeForRecommendations)
        assertTrue(status95.allowAutoQueueSuggestions)
        assertEquals(0, status95.daysRemainingToFullTakeover)
    }

    @Test
    fun `user inputs and source provenance reactions are captured across tracks albums artists playlists and searches`() {
        var now = 1_700_000_000_000L
        val engine = PiperEngine(clock = { now })

        val song = track("s_in", "Innertube Song", artistA, albumDiscovery)
        val playlist = PiperPlaylist(id = "VL_chill", title = "Chill Synthwave", subtitle = "Auto")

        engine.recordImpressions(
            tracks = listOf(song),
            albums = listOf(albumDiscovery),
            artists = listOf(artistA),
            playlists = listOf(playlist),
            source = SuggestionSource.INNERTUBE,
            timestampMs = now
        )
        now += 1_000L
        engine.recordSuggestionOpened(
            targetType = SearchTargetType.PLAYLIST,
            source = SuggestionSource.INNERTUBE,
            playlist = playlist,
            timestampMs = now
        )
        now += 1_000L
        engine.recordPlayback(
            track = song,
            listenedMs = 200_000L,
            endReason = PlaybackEndReason.COMPLETED,
            sourceContext = InteractionContext.RECOMMENDATION,
            suggestionSource = SuggestionSource.INNERTUBE,
            playlist = playlist,
            timestampMs = now
        )
        now += 1_000L
        engine.enqueueTrack(song, playNext = true, timestampMs = now)
        engine.likeAlbum(albumDiscovery, timestampMs = now + 500L)
        engine.bookmarkArtist(artistA, timestampMs = now + 1_000L)
        engine.bookmarkPlaylist(playlist, timestampMs = now + 1_500L)
        engine.recordSearchSelection(
            query = "chill synthwave",
            targetType = SearchTargetType.PLAYLIST,
            playlist = playlist,
            fromSuggestion = true,
            timestampMs = now + 2_000L
        )

        val profile = engine.snapshot()
        val timeline = profile.learningTimeline
        assertEquals(1, timeline.innertubeTrackStats.shownCount)
        assertEquals(1, timeline.innertubeTrackStats.completedCount)
        assertEquals(1, timeline.innertubeAlbumStats.shownCount)
        assertEquals(1, timeline.innertubeArtistStats.shownCount)
        assertEquals(1, timeline.innertubePlaylistStats.shownCount)
        assertEquals(1, timeline.innertubePlaylistStats.openedCount)
        assertEquals(1, timeline.innertubePlaylistStats.completedCount)
        assertEquals(1, timeline.searchSuggestionSelections)

        assertTrue(profile.tracks.getValue("s_in").affinityScore > 1.0)
        assertEquals(1, profile.albums.getValue(PiperNormalization.albumKey(albumDiscovery, profile.albumsById)!!).likeCount)
        assertEquals(1, profile.artists.getValue(PiperNormalization.artistKey(artistA, profile.artistsById)!!).likeCount)
        val plKey = PiperNormalization.playlistKey(playlist, profile.playlistsById)!!
        assertTrue(profile.playlists.getValue(plKey).isFollowed)

        // Block playlist excludes it from recommendPlaylists
        engine.blockPlaylist(playlist, timestampMs = now + 3_000L)
        val otherPl = PiperPlaylistCandidate(id = "VL_other", title = "Evening Mix")
        val rankedPlaylists = engine.recommendPlaylists(
            candidates = listOf(PiperPlaylistCandidate(id = "VL_chill", title = "Chill Synthwave"), otherPl),
            nowMs = now + 4_000L
        )
        assertEquals(listOf("VL_other"), rankedPlaylists.map { it.id })
    }

    @Test
    fun `instant skip triggers suggest-less cooldown for tracks artists albums and playlists while full play reinforces Piper queue suggestions`() {
        val day0 = 1_700_000_000_000L
        val engine = PiperEngine(clock = { day0 })
        var now = seedDeepTaste(engine, startMs = day0, daySpan = 45, activeDays = 15)

        val goodPiperSong = track("piper_good", "Piper Gem", artistA, albumDiscovery)
        val skipArtist = PiperArtist(id = "UC_skip", name = "Instant Skip Artist")
        val skipAlbum = PiperAlbum(id = "alb_skip", title = "Instant Skip Album")
        val skipSong = track("piper_bad", "Piper Skip", skipArtist, skipAlbum)
        val skipPlaylist = PiperPlaylist(id = "VL_bad", title = "Instant Skip Playlist")
        val skipPlaylistTrack = track("pl_bad_1", "Bad Playlist Song", PiperArtist(name = "Pl Artist"))

        // Full play of a Piper queue suggestion boosts affinity & Piper stats
        now += 10_000L
        engine.recordPlayback(
            track = goodPiperSong,
            listenedMs = 200_000L,
            endReason = PlaybackEndReason.COMPLETED,
            sourceContext = InteractionContext.PIPER_QUEUE_SUGGESTION,
            suggestionSource = SuggestionSource.PIPER,
            timestampMs = now
        )
        assertEquals(1, engine.snapshot().learningTimeline.piperTrackStats.completedCount)
        assertTrue(engine.snapshot().tracks.getValue("piper_good").affinityScore > 1.5)

        // Instant skip (<= 15s) of a Piper queue suggestion moves track, unestablished artist, album, and playlist to suggest-less
        now += 10_000L
        engine.recordPlayback(
            track = skipSong,
            listenedMs = 4_000L,
            endReason = PlaybackEndReason.SKIPPED,
            sourceContext = InteractionContext.PIPER_QUEUE_SUGGESTION,
            suggestionSource = SuggestionSource.PIPER,
            timestampMs = now
        )
        now += 10_000L
        engine.recordPlayback(
            track = skipPlaylistTrack,
            listenedMs = 3_000L,
            endReason = PlaybackEndReason.SKIPPED,
            sourceContext = InteractionContext.PLAYLIST,
            suggestionSource = SuggestionSource.INNERTUBE,
            playlist = skipPlaylist,
            timestampMs = now
        )

        val afterSkip = engine.snapshot()
        assertEquals(1, afterSkip.learningTimeline.piperTrackStats.instantSkippedCount)
        assertTrue((afterSkip.tracks.getValue("piper_bad").suggestLessUntilMs ?: 0L) > now)
        assertTrue((afterSkip.artists.getValue(PiperNormalization.artistKey(skipArtist, afterSkip.artistsById)!!).suggestLessUntilMs ?: 0L) > now)
        assertTrue((afterSkip.albums.getValue(PiperNormalization.albumKey(skipAlbum, afterSkip.albumsById)!!).suggestLessUntilMs ?: 0L) > now)
        assertTrue((afterSkip.playlists.getValue(PiperNormalization.playlistKey(skipPlaylist, afterSkip.playlistsById)!!).suggestLessUntilMs ?: 0L) > now)

        // Auto-queue selection must include goodPiperSong and exclude suggest-less piper_bad
        val queued = engine.selectQueueSuggestionTrackIds(limit = 5, nowMs = now + 50.minutes.inWholeMilliseconds)
        assertFalse("piper_bad" in queued)
        assertTrue("piper_good" in queued)

        // Suggest-less album & artist also get penalized in recommendAlbums / recommendArtists / recommendPlaylists
        val neutralAlbum = PiperAlbumCandidate(id = "alb_neutral", title = "Neutral Album", artists = listOf(artistB))
        val rankedAlbums = engine.recommendAlbums(
            candidates = listOf(PiperAlbumCandidate(id = "alb_skip", title = "Instant Skip Album", artists = listOf(skipArtist)), neutralAlbum),
            nowMs = now + 1_000L
        )
        assertEquals("alb_neutral", rankedAlbums.first().id)

        // EntityDismissed also puts an artist/album/playlist into suggest-less
        val dismissedArtist = PiperArtist(id = "UC_dism", name = "Dismissed Artist")
        engine.dismissEntity(SearchTargetType.ARTIST, source = SuggestionSource.INNERTUBE, artist = dismissedArtist, timestampMs = now + 2_000L)
        assertTrue((engine.snapshot().artists.getValue(PiperNormalization.artistKey(dismissedArtist, engine.snapshot().artistsById)!!).suggestLessUntilMs ?: 0L) > now + 2_000L)

        // Full completion clears track suggest-less
        now += 5_000L
        engine.recordPlayback(skipSong, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        assertEquals(null, engine.snapshot().tracks.getValue("piper_bad").suggestLessUntilMs)

        // Album & Artist candidate plans produce non-empty targets & queries
        val albumPlan = engine.buildHomeAlbumCandidatePlan(maxArtists = 4, maxQueries = 3, nowMs = now)
        val artistPlan = engine.buildHomeArtistCandidatePlan(maxArtists = 4, maxQueries = 3, nowMs = now)
        assertTrue(albumPlan.artistTargets.isNotEmpty() || albumPlan.searchQueries.isNotEmpty())
        assertTrue(artistPlan.seedArtistTargets.isNotEmpty() || artistPlan.searchQueries.isNotEmpty())
    }

    @Test
    fun `profile v6 migration backfills learningTimeline from createdAtMs and recentHistory`() {
        val created = 1_700_000_000_000L
        val v6 = PiperProfile(
            version = 6,
            createdAtMs = created,
            recentHistory = listOf(
                PlaybackHistoryEntry(
                    trackId = "t1",
                    artistKeys = listOf("artist:daft punk"),
                    completionRatio = 1.0,
                    endReason = PlaybackEndReason.COMPLETED,
                    timestampMs = created + 1.days.inWholeMilliseconds
                ),
                PlaybackHistoryEntry(
                    trackId = "t2",
                    artistKeys = listOf("artist:tame impala"),
                    completionRatio = 1.0,
                    endReason = PlaybackEndReason.COMPLETED,
                    timestampMs = created + 3.days.inWholeMilliseconds
                )
            )
        )
        val migrated = PiperProfileSerializer.decodeFromJson(PiperProfileSerializer.encodeToJson(v6))
        assertEquals(PiperProfile.CURRENT_VERSION, migrated.version)
        assertEquals(created, migrated.learningTimeline.learningStartedAtMs)
        assertEquals(2, migrated.learningTimeline.activeDayEpochs.size)
    }
}

