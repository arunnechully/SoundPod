package com.github.soundpod.database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE
import androidx.core.database.getFloatOrNull
import androidx.core.database.getLongOrNull
import androidx.room.DeleteColumn
import androidx.room.DeleteTable
import androidx.room.RenameColumn
import androidx.room.RenameTable
import androidx.room.migration.AutoMigrationSpec
import androidx.room.migration.Migration
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase

@DeleteTable.Entries(DeleteTable(tableName = "QueuedMediaItem"))
class From3To4Migration : AutoMigrationSpec

@RenameColumn.Entries(RenameColumn("Song", "albumInfoId", "albumId"))
class From7To8Migration : AutoMigrationSpec

class From8To9Migration : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.query(SimpleSQLiteQuery("SELECT DISTINCT browseId, text, Info.id FROM Info JOIN Song ON Info.id = Song.albumId;"))
            .use { cursor ->
                val albumValues = ContentValues(2)
                while (cursor.moveToNext()) {
                    albumValues.put("id", cursor.getString(0))
                    albumValues.put("title", cursor.getString(1))
                    db.insert("Album", CONFLICT_IGNORE, albumValues)

                    db.execSQL(
                        "UPDATE Song SET albumId = ? WHERE albumId = ?",
                        arrayOf<Any>(cursor.getString(0), cursor.getLong(2))
                    )
                }
            }

        db.query(SimpleSQLiteQuery("SELECT GROUP_CONCAT(text, ''), SongWithAuthors.songId FROM Info JOIN SongWithAuthors ON Info.id = SongWithAuthors.authorInfoId GROUP BY songId;"))
            .use { cursor ->
                val songValues = ContentValues(1)
                while (cursor.moveToNext()) {
                    songValues.put("artistsText", cursor.getString(0))
                    db.update("Song", CONFLICT_IGNORE, songValues, "id = ?", arrayOf(cursor.getString(1)))
                }
            }

        db.query(SimpleSQLiteQuery("SELECT browseId, text, Info.id FROM Info JOIN SongWithAuthors ON Info.id = SongWithAuthors.authorInfoId WHERE browseId NOT NULL;"))
            .use { cursor ->
                val artistValues = ContentValues(2)
                while (cursor.moveToNext()) {
                    artistValues.put("id", cursor.getString(0))
                    artistValues.put("name", cursor.getString(1))
                    db.insert("Artist", CONFLICT_IGNORE, artistValues)

                    db.execSQL(
                        "UPDATE SongWithAuthors SET authorInfoId = ? WHERE authorInfoId = ?",
                        arrayOf<Any>(cursor.getString(0), cursor.getLong(2))
                    )
                }
            }

        db.execSQL("INSERT INTO SongArtistMap(songId, artistId) SELECT songId, authorInfoId FROM SongWithAuthors")
        db.execSQL("DROP TABLE Info;")
        db.execSQL("DROP TABLE SongWithAuthors;")
    }
}

class From10To11Migration : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.query(SimpleSQLiteQuery("SELECT id, albumId FROM Song;")).use { cursor ->
            val songAlbumMapValues = ContentValues(2)
            while (cursor.moveToNext()) {
                songAlbumMapValues.put("songId", cursor.getString(0))
                songAlbumMapValues.put("albumId", cursor.getString(1))
                db.insert("SongAlbumMap", CONFLICT_IGNORE, songAlbumMapValues)
            }
        }

        db.execSQL("CREATE TABLE IF NOT EXISTS `Song_new` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `artistsText` TEXT, `durationText` TEXT NOT NULL, `thumbnailUrl` TEXT, `lyrics` TEXT, `likedAt` INTEGER, `totalPlayTimeMs` INTEGER NOT NULL, `loudnessDb` REAL, `contentLength` INTEGER, PRIMARY KEY(`id`))")
        db.execSQL("INSERT INTO Song_new(id, title, artistsText, durationText, thumbnailUrl, lyrics, likedAt, totalPlayTimeMs, loudnessDb, contentLength) SELECT id, title, artistsText, durationText, thumbnailUrl, lyrics, likedAt, totalPlayTimeMs, loudnessDb, contentLength FROM Song;")
        db.execSQL("DROP TABLE Song;")
        db.execSQL("ALTER TABLE Song_new RENAME TO Song;")
    }
}

@RenameTable("SongInPlaylist", "SongPlaylistMap")
@RenameTable("SortedSongInPlaylist", "SortedSongPlaylistMap")
class From11To12Migration : AutoMigrationSpec

class From14To15Migration : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.query(SimpleSQLiteQuery("SELECT id, loudnessDb, contentLength FROM Song;"))
            .use { cursor ->
                val formatValues = ContentValues(3)
                while (cursor.moveToNext()) {
                    formatValues.put("songId", cursor.getString(0))
                    formatValues.put("loudnessDb", cursor.getFloatOrNull(1))
                    formatValues.put("contentLength", cursor.getLongOrNull(2))
                    db.insert("Format", CONFLICT_IGNORE, formatValues)
                }
            }

        db.execSQL("CREATE TABLE IF NOT EXISTS `Song_new` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `artistsText` TEXT, `durationText` TEXT NOT NULL, `thumbnailUrl` TEXT, `lyrics` TEXT, `likedAt` INTEGER, `totalPlayTimeMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("INSERT INTO Song_new(id, title, artistsText, durationText, thumbnailUrl, lyrics, likedAt, totalPlayTimeMs) SELECT id, title, artistsText, durationText, thumbnailUrl, lyrics, likedAt, totalPlayTimeMs FROM Song;")
        db.execSQL("DROP TABLE Song;")
        db.execSQL("ALTER TABLE Song_new RENAME TO Song;")
    }
}

@DeleteColumn.Entries(
    DeleteColumn("Artist", "shuffleVideoId"),
    DeleteColumn("Artist", "shufflePlaylistId"),
    DeleteColumn("Artist", "radioVideoId"),
    DeleteColumn("Artist", "radioPlaylistId"),
)
class From20To21Migration : AutoMigrationSpec

@DeleteColumn.Entries(DeleteColumn("Artist", "info"))
class From21To22Migration : AutoMigrationSpec

class From22To23Migration : Migration(22, 23) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS Lyrics (`songId` TEXT NOT NULL, `fixed` TEXT, `synced` TEXT, PRIMARY KEY(`songId`), FOREIGN KEY(`songId`) REFERENCES `Song`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
        db.query(SimpleSQLiteQuery("SELECT id, lyrics, synchronizedLyrics FROM Song;"))
            .use { cursor ->
                val lyricsValues = ContentValues(3)
                while (cursor.moveToNext()) {
                    lyricsValues.put("songId", cursor.getString(0))
                    lyricsValues.put("fixed", cursor.getString(1))
                    lyricsValues.put("synced", cursor.getString(2))
                    db.insert("Lyrics", CONFLICT_IGNORE, lyricsValues)
                }
            }

        db.execSQL("CREATE TABLE IF NOT EXISTS Song_new (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `artistsText` TEXT, `durationText` TEXT, `thumbnailUrl` TEXT, `likedAt` INTEGER, `totalPlayTimeMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("INSERT INTO Song_new(id, title, artistsText, durationText, thumbnailUrl, likedAt, totalPlayTimeMs) SELECT id, title, artistsText, durationText, thumbnailUrl, likedAt, totalPlayTimeMs FROM Song;")
        db.execSQL("DROP TABLE Song;")
        db.execSQL("ALTER TABLE Song_new RENAME TO Song;")
    }
}

class From23To24Migration : Migration(23, 24) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.query(SimpleSQLiteQuery("PRAGMA table_info(Album)")).use { cursor ->
            var hasArtistId = false
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == "artistId") {
                    hasArtistId = true
                    break
                }
            }
            if (!hasArtistId) {
                db.execSQL("ALTER TABLE Album ADD COLUMN artistId TEXT DEFAULT NULL")
            }
        }
    }
}
