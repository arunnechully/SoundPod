package com.github.soundpod.backup

import org.junit.Assert.assertEquals
import org.junit.Test

class SoundPodBackupManagerTest {

    @Test
    fun `soundpod backup json round-trips library`() {
        val now = 1_750_000_000_000L
        val backup = SoundPodBackup(
            exportedAtMs = now + 2_000L,
            appVersion = "2.1.0-test",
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
        val restored = SoundPodBackupManager.parseJsonBackup(rawJson)

        assertEquals(SoundPodBackupManager.FORMAT_ID, restored.format)
        assertEquals("2.1.0-test", restored.appVersion)
        assertEquals(1, restored.library.songs.size)
        assertEquals("Illuminati", restored.library.songs.first().title)
        assertEquals(7L, restored.library.playlists.first().id)
        assertEquals("Malayalam Hits", restored.library.playlists.first().name)
    }

    @Test
    fun `backup json with unknown legacy fields still parses`() {
        val legacyJsonWithBom = "\uFEFF" + """
            {
              "format": "soundpod_backup",
              "backupVersion": 1,
              "legacyProfile": {"version": 4},
              "legacyHistory": [],
              "legacyTuning": {"ratio": 0.12},
              "library": {
                "songs": [{"id": "t1", "title": "Song 1"}]
              }
            }
        """.trimIndent()

        val restored = SoundPodBackupManager.parseJsonBackup(legacyJsonWithBom)
        assertEquals(1, restored.library.songs.size)
        assertEquals("Song 1", restored.library.songs.first().title)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invalid json backup rejects unrecognized structure`() {
        SoundPodBackupManager.parseJsonBackup("""{"hello": "world"}""")
    }
}
