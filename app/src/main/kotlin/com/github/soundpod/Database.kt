package com.github.soundpod

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.room.Dao
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.github.innertube.Innertube
import com.github.soundpod.database.dao.AlbumDao
import com.github.soundpod.database.dao.ArtistDao
import com.github.soundpod.database.dao.BackupDao
import com.github.soundpod.database.dao.EventDao
import com.github.soundpod.database.dao.LyricsDao
import com.github.soundpod.database.dao.OfflineDao
import com.github.soundpod.database.dao.PlaylistDao
import com.github.soundpod.database.dao.QueueDao
import com.github.soundpod.database.dao.SearchQueryDao
import com.github.soundpod.database.dao.SongDao
import com.github.soundpod.database.dao.SongMetadataDao
import com.github.soundpod.database.dao.SongStatsDao
import com.github.soundpod.enums.BuiltInPlaylist
import com.github.soundpod.models.Album
import com.github.soundpod.models.Artist
import com.github.soundpod.models.Song
import com.github.soundpod.models.SongAlbumMap
import com.github.soundpod.models.SongArtistMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@Dao
interface Database :
    SongDao,
    AlbumDao,
    ArtistDao,
    PlaylistDao,
    QueueDao,
    SearchQueryDao,
    LyricsDao,
    EventDao,
    OfflineDao,
    SongMetadataDao,
    SongStatsDao,
    BackupDao {

    @Transaction
    suspend fun insert(mediaItem: MediaItem, block: (Song) -> Song = { it }) {
        val song = Song(
            id = mediaItem.mediaId,
            title = mediaItem.mediaMetadata.title?.toString() ?: mediaItem.mediaId,
            artistsText = Innertube.Info.cleanName(mediaItem.mediaMetadata.artist?.toString()),
            durationText = mediaItem.mediaMetadata.extras?.getString("durationText"),
            thumbnailUrl = mediaItem.mediaMetadata.artworkUri?.toString(),
        ).let(block).also { songInstance ->
            if (insert(songInstance) == -1L) return
        }

        mediaItem.mediaMetadata.extras?.getString("albumId")?.let { albumId ->
            insert(
                Album(id = albumId, title = mediaItem.mediaMetadata.albumTitle?.toString()),
                SongAlbumMap(songId = song.id, albumId = albumId, position = null)
            )
        }

        mediaItem.mediaMetadata.extras?.getStringArrayList("artistNames")?.let { artistNames ->
            mediaItem.mediaMetadata.extras?.getStringArrayList("artistIds")?.let { artistIds ->
                if (artistNames.size == artistIds.size) {
                    insert(
                        artistNames.mapIndexed { index, artistName ->
                            Artist(id = artistIds[index], name = artistName)
                        },
                        artistIds.map { artistId ->
                            SongArtistMap(songId = song.id, artistId = artistId)
                        }
                    )
                }
            }
        }
    }

    @Transaction
    suspend fun removeSongsFromPlaylist(playlist: BuiltInPlaylist, songIds: List<String>) {
        when (playlist) {
            BuiltInPlaylist.Favorites -> removeFavorites(songIds)
            BuiltInPlaylist.Offline -> removeOffline(songIds)
        }
    }

    @Transaction
    suspend fun clearPlaylist(playlist: BuiltInPlaylist) {
        when (playlist) {
            BuiltInPlaylist.Favorites -> clearFavorites()
            BuiltInPlaylist.Offline -> clearOfflineAll()
        }
    }

    @RawQuery
    suspend fun raw(supportSQLiteQuery: SupportSQLiteQuery): Int

    suspend fun checkpoint() {
        raw(SimpleSQLiteQuery("PRAGMA wal_checkpoint(FULL)"))
    }
}

val appContext: Context
    get() = MainApplication.appContext

val db: Database
    get() = DatabaseInitializer.get(appContext).database()

val internal: DatabaseInitializer
    get() = DatabaseInitializer.get(appContext)

private val dbScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

fun query(block: suspend () -> Unit) {
    dbScope.launch { block() }
}

fun transaction(block: suspend () -> Unit) {
    dbScope.launch { internal.withTransaction { block() } }
}

suspend fun <R> withDbTransaction(block: suspend () -> R): R =
    internal.withTransaction(block)
