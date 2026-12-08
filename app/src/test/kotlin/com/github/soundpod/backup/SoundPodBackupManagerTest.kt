package com.github.soundpod.backup

import com.github.piper.PiperArtist
import com.github.piper.PiperEngine
import com.github.piper.PiperEvent
import com.github.piper.PiperJournalEntry
import com.github.piper.PiperProfile
import com.github.piper.PiperProfileSerializer
import com.github.piper.PiperTrack
import com.github.piper.PiperTuning
import com.github.piper.PlaybackEndReason
import com.github.piper.TrackAffinityState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundPodBackupManagerTest {

    @Test
    fun `full soundpod backup json round-trips library and piper profile`() {
        val now = 1_750_000_000_000L
        val engine = PiperEngine(clock = { now })
        val track = PiperTrack(
            id = "ml_1",
            title = "Illuminati",
            artists = listOf(PiperArtist(id = "art_1", name = "Sushin Shyam")),
            genres = setOf("Malayalam")
        )
        engine.recordPlayback(track, 200_000L, endReason = PlaybackEndReason.COMPLETED, timestampMs = now)
        engine.likeTrack(track, timestampMs = now + 1_000L)

        val backup = SoundPodBackup(
            exportedAtMs = now + 2_000L,
            appVersion = "2.1.0-test",
            piperProfile = engine.snapshot(),
            library = LibraryBackup(
                songs = listOf(
                    SongBackup(
                        id = "ml_1",
                        title = "Illuminati",
                        artistsText = "Sushin Shyam",
                        durationText = "3:20",
                        likedAt = now + 1_000L,
                        totalPlayTimeMs = 200_000L
                    )
                ),
                artists = listOf(ArtistBackup(id = "art_1", name = "Sushin Shyam", followedAt = now)),
                albums = listOf(AlbumBackup(id = "alb_1", title = "Aavesham", year = "2024")),
                playlists = listOf(PlaylistBackup(id = 7L, name = "Malayalam Hits")),
                songArtistMaps = listOf(SongArtistMapBackup(songId = "ml_1", artistId = "art_1")),
                songAlbumMaps = listOf(SongAlbumMapBackup(songId = "ml_1", albumId = "alb_1", position = 0)),
                songPlaylistMaps = listOf(SongPlaylistMapBackup(songId = "ml_1", playlistId = 7L, position = 0)),
                events = listOf(EventBackup(id = 1L, songId = "ml_1", timestamp = now, playTime = 200_000L)),
                searchQueries = listOf(SearchQueryBackup(id = 1L, query = "sushin shyam")),
                lyrics = listOf(LyricsBackup(songId = "ml_1", fixed = "Lyrics text", synced = null))
            )
        )

        val rawJson = SoundPodBackupManager.encodeBackup(backup)
        val parsed = SoundPodBackupManager.parseJsonBackup(rawJson)

        assertTrue(parsed is ParsedJsonBackup.Full)
        val restored = (parsed as ParsedJsonBackup.Full).backup
        assertEquals(SoundPodBackupManager.FORMAT_ID, restored.format)
        assertEquals("2.1.0-test", restored.appVersion)
        assertEquals(1, restored.library.songs.size)
        assertEquals("Illuminati", restored.library.songs.first().title)
        assertEquals(7L, restored.library.playlists.first().id)
        assertEquals("Malayalam Hits", restored.library.playlists.first().name)
        assertEquals("malayalam", restored.piperProfile?.artistLanguages?.get("artist:sushin shyam"))
        assertTrue(restored.piperProfile?.tracks?.get("ml_1")?.isLiked == true)
    }

    @Test
    fun `backup round-trips piper history and tuning and old backups still parse`() {
        val entries = listOf(
            PiperJournalEntry(1L, PiperEvent.SearchSubmitted("sushin shyam", 1_000L)),
            PiperJournalEntry(
                2L,
                PiperEvent.TrackPlayed(
                    track = PiperTrack(id = "ml_1", title = "Illuminati", artists = listOf(PiperArtist(name = "Sushin Shyam"))),
                    listenedMs = 200_000L,
                    endReason = PlaybackEndReason.COMPLETED,
                    timestampMs = 2_000L
                )
            )
        )
        val tuning = PiperTuning(explorationRatio = 0.12, impressionFatiguePenaltyPerMiss = 0.4, generation = 3)
        val backup = SoundPodBackup(piperProfile = PiperProfile(journalSeq = 2L), piperHistory = entries, piperTuning = tuning)

        val restored = (SoundPodBackupManager.parseJsonBackup(SoundPodBackupManager.encodeBackup(backup))
            as ParsedJsonBackup.Full).backup
        assertEquals(entries, restored.piperHistory)
        assertEquals(tuning, restored.piperTuning)
        assertEquals(2L, restored.piperProfile?.journalSeq)

        val old = (SoundPodBackupManager.parseJsonBackup("""{"format":"soundpod_backup","library":{}}""")
            as ParsedJsonBackup.Full).backup
        assertTrue(old.piperHistory.isEmpty())
        assertEquals(null, old.piperTuning)
    }

    @Test
    fun `standalone piper profile json with BOM parses as PiperOnly and migrates v3`() {
        val legacyV3 = PiperProfile(
            version = 3,
            totalInteractions = 4L,
            tracks = mapOf(
                "t1" to TrackAffinityState(
                    trackId = "t1",
                    title = "Shape of You",
                    artistKeys = listOf("artist:ed sheeran"),
                    tags = setOf("English"),
                    affinityScore = 3.0,
                    playCount = 2,
                    lastInteractedAtMs = 1_000_000L
                )
            )
        )
        val rawWithBom = "\uFEFF" + PiperProfileSerializer.encodeToJson(legacyV3)
        val parsed = SoundPodBackupManager.parseJsonBackup(rawWithBom)

        assertTrue(parsed is ParsedJsonBackup.PiperOnly)
        val profile = (parsed as ParsedJsonBackup.PiperOnly).profile
        assertEquals(PiperProfile.CURRENT_VERSION, profile.version)
        assertEquals("english", profile.artistLanguages["artist:ed sheeran"])
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invalid json backup rejects unrecognized structure`() {
        SoundPodBackupManager.parseJsonBackup("""{"hello": "world"}""")
    }
}
