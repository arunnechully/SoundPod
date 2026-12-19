package com.github.soundpod

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.github.soundpod.database.Converters
import com.github.soundpod.database.From10To11Migration
import com.github.soundpod.database.From11To12Migration
import com.github.soundpod.database.From14To15Migration
import com.github.soundpod.database.From20To21Migration
import com.github.soundpod.database.From21To22Migration
import com.github.soundpod.database.From22To23Migration
import com.github.soundpod.database.From23To24Migration
import com.github.soundpod.database.From3To4Migration
import com.github.soundpod.database.From7To8Migration
import com.github.soundpod.database.From8To9Migration
import com.github.soundpod.models.Album
import com.github.soundpod.models.Artist
import com.github.soundpod.models.DownloadedSong
import com.github.soundpod.models.Event
import com.github.soundpod.models.Format
import com.github.soundpod.models.Lyrics
import com.github.soundpod.models.Playlist
import com.github.soundpod.models.PrecachedSong
import com.github.soundpod.models.QueuedMediaItem
import com.github.soundpod.models.SearchQuery
import com.github.soundpod.models.Song
import com.github.soundpod.models.SongAlbumMap
import com.github.soundpod.models.SongArtistMap
import com.github.soundpod.models.SongCredits
import com.github.soundpod.models.SongLikeData
import com.github.soundpod.models.SongPlaylistMap
import com.github.soundpod.models.SongStats
import com.github.soundpod.models.SortedSongPlaylistMap

@androidx.room.Database(
    entities = [
        Song::class, SongPlaylistMap::class, Playlist::class, Artist::class,
        SongArtistMap::class, Album::class, SongAlbumMap::class, SearchQuery::class,
        QueuedMediaItem::class, Format::class, Event::class, Lyrics::class,
        PrecachedSong::class, DownloadedSong::class, SongLikeData::class,
        SongCredits::class, SongStats::class
    ],
    views = [SortedSongPlaylistMap::class],
    version = 37,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4, spec = From3To4Migration::class),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8, spec = From7To8Migration::class),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 11, to = 12, spec = From11To12Migration::class),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 13, to = 14),
        AutoMigration(from = 15, to = 16),
        AutoMigration(from = 16, to = 17),
        AutoMigration(from = 17, to = 18),
        AutoMigration(from = 18, to = 19),
        AutoMigration(from = 19, to = 20),
        AutoMigration(from = 20, to = 21, spec = From20To21Migration::class),
        AutoMigration(from = 21, to = 22, spec = From21To22Migration::class),
        AutoMigration(from = 24, to = 25),
        AutoMigration(from = 25, to = 26),
        AutoMigration(from = 26, to = 27),
        AutoMigration(from = 27, to = 28),
        AutoMigration(from = 28, to = 29),
        AutoMigration(from = 29, to = 30),
        AutoMigration(from = 30, to = 31),
        AutoMigration(from = 31, to = 32),
        AutoMigration(from = 32, to = 33),
        AutoMigration(from = 33, to = 34),
        AutoMigration(from = 34, to = 35),
        AutoMigration(from = 35, to = 36),
        AutoMigration(from = 36, to = 37),
    ],
)
@TypeConverters(Converters::class)
abstract class DatabaseInitializer : RoomDatabase() {

    abstract fun database(): Database

    companion object {
        const val DATABASE_NAME = "data.db"

        @Volatile
        private var INSTANCE: DatabaseInitializer? = null

        fun get(context: Context): DatabaseInitializer {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    DatabaseInitializer::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(
                        From8To9Migration(),
                        From10To11Migration(),
                        From14To15Migration(),
                        From22To23Migration(),
                        From23To24Migration()
                    )
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
