package com.github.soundpod.piper

import android.util.Log
import androidx.media3.common.MediaItem
import com.github.innertube.Innertube
import com.github.piper.InteractionContext
import com.github.piper.PiperAlbum
import com.github.piper.PiperAlbumCandidate
import com.github.piper.PiperArtist
import com.github.piper.PiperArtistCandidate
import com.github.piper.FilePiperJournal
import com.github.piper.PiperEngine
import com.github.piper.PiperJournal
import com.github.piper.PiperJournalEntry
import com.github.piper.PiperPlaylistCandidate
import com.github.piper.PiperProfile
import com.github.piper.PiperProfileSerializer
import com.github.piper.PiperProfileSummary
import com.github.piper.PiperTrack
import com.github.piper.PiperTuning
import com.github.piper.PiperTuningSerializer
import com.github.piper.PlaybackEndReason
import com.github.piper.RecommendationMode
import com.github.piper.RecommendationRequest
import com.github.piper.SearchTargetType
import com.github.piper.WarmStartSeed
import com.github.soundpod.appContext
import com.github.soundpod.db
import com.github.soundpod.models.Song
import com.github.soundpod.utils.isRadioQueued
import com.github.soundpod.utils.isUserQueued
import com.github.soundpod.utils.pauseSearchHistoryKey
import com.github.soundpod.utils.preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

object PiperManager {
    private const val TAG = "PiperManager"
    private const val PROFILE_FILE_NAME = "piper_profile.json"
    private const val TUNING_FILE_NAME = "piper_tuning.json"
    private const val JOURNAL_DIR_NAME = "piper_history"
    private const val SAVE_DEBOUNCE_MS = 2_000L
    private const val REVIEW_EVERY_EVENTS = 200

    // Single-threaded so events reach the engine in the order they were issued; the profile
    // is order-sensitive (skip streaks, co-occurrence, session windows).
    private val piperDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + piperDispatcher)
    private val initialized = AtomicBoolean(false)
    private val pendingContext = AtomicReference(InteractionContext.UNKNOWN)
    private var saveJob: Job? = null

    private val eventsSinceReview = AtomicInteger(0)

    // Piper's own append-only history: every event is written the moment it happens, so the
    // snapshot file below is only a checkpoint and nothing is lost between debounced saves.
    private val journal: PiperJournal by lazy {
        FilePiperJournal(File(appContext.filesDir, JOURNAL_DIR_NAME))
    }

    val engine: PiperEngine by lazy {
        val loaded = loadProfileFromDisk()
        PiperEngine(
            initialProfile = loaded,
            journal = journal,
            initialTuning = loadTuningFromDisk()
        )
    }

    fun ensureInitialized() {
        if (!initialized.compareAndSet(false, true)) return
        scope.launch {
            val current = engine.snapshot()
            if (current.totalInteractions == 0L) {
                runCatching { warmStartFromDatabase() }
                    .onFailure { Log.w(TAG, "Warm start failed", it) }
            }
            reviewOwnHistory()
        }
    }

    /** Looks back over Piper's journal and lets it retune itself; persisted so it survives restarts. */
    private fun reviewOwnHistory() {
        runCatching {
            val tuning = engine.selfImprove() ?: return
            saveTuningToDisk(tuning)
            Log.d(
                TAG,
                "Self review #${tuning.generation}: exploration=${tuning.explorationRatio}, " +
                    "fatigue=${tuning.impressionFatiguePenaltyPerMiss}, " +
                    "hitRate=${tuning.impressionHitRate}, earlySkipRate=${tuning.suggestedEarlySkipRate}"
            )
        }.onFailure { Log.w(TAG, "Self review failed", it) }
    }

    private fun noteEventRecorded() {
        if (eventsSinceReview.incrementAndGet() >= REVIEW_EVERY_EVENTS) {
            eventsSinceReview.set(0)
            reviewOwnHistory()
        }
    }

    fun setPendingInteractionContext(context: InteractionContext) {
        pendingContext.set(context)
    }

    fun recordPlayback(
        mediaItem: MediaItem,
        listenedMs: Long,
        trackDurationMs: Long? = null,
        endReason: PlaybackEndReason = PlaybackEndReason.UNKNOWN,
        explicitRepeat: Boolean = false
    ) {
        if (listenedMs < 1_000L && endReason != PlaybackEndReason.SKIPPED) return
        ensureInitialized()
        val track = mediaItem.toPiperTrack(trackDurationMs)
        val pending = pendingContext.getAndSet(InteractionContext.UNKNOWN)
        val context = if (pending != InteractionContext.UNKNOWN) {
            pending
        } else when {
            mediaItem.isUserQueued() -> InteractionContext.USER_QUEUE
            mediaItem.isRadioQueued() -> InteractionContext.RADIO_AUTOPLAY
            else -> InteractionContext.UNKNOWN
        }
        scope.launch {
            engine.recordPlayback(
                track = track,
                listenedMs = listenedMs,
                trackDurationMs = track.durationMs,
                endReason = endReason,
                sourceContext = context,
                explicitRepeat = explicitRepeat
            )
            scheduleSave()
        }
    }

    fun onTrackRemovedFromQueue(mediaItem: MediaItem) {
        ensureInitialized()
        val track = mediaItem.toPiperTrack()
        val fromRadio = mediaItem.isRadioQueued()
        scope.launch {
            engine.dismissTrack(track = track, fromRadio = fromRadio)
            scheduleSave()
        }
    }

    fun recordSearchQuery(query: String) {
        if (query.isBlank() || appContext.preferences.getBoolean(pauseSearchHistoryKey, false)) return
        ensureInitialized()
        scope.launch {
            engine.recordSearchQuery(query = query)
            scheduleSave()
        }
    }

    fun removeSearchQuery(query: String) {
        if (query.isBlank()) return
        ensureInitialized()
        scope.launch {
            engine.removeSearchHistory(query = query)
            scheduleSave()
        }
    }

    fun clearSearchHistory() {
        ensureInitialized()
        scope.launch {
            engine.clearSearchHistory()
            scheduleSave()
        }
    }

    fun recordSearchSelection(
        query: String,
        targetType: SearchTargetType,
        mediaItem: MediaItem? = null,
        albumId: String? = null,
        albumTitle: String? = null,
        artistId: String? = null,
        artistName: String? = null
    ) {
        ensureInitialized()
        val interactionContext = when (targetType) {
            SearchTargetType.ALBUM -> InteractionContext.SEARCH_ALBUM
            SearchTargetType.ARTIST -> InteractionContext.SEARCH_ARTIST
            SearchTargetType.TRACK -> InteractionContext.SEARCH_TRACK
            else -> InteractionContext.UNKNOWN
        }
        if (mediaItem != null) {
            pendingContext.set(interactionContext)
        }
        val track = mediaItem?.toPiperTrack()
        val album = albumTitle?.takeIf { it.isNotBlank() }?.let { PiperAlbum(id = albumId, title = it) }
            ?: albumId?.takeIf { it.isNotBlank() }?.let { PiperAlbum(id = it, title = it) }
        val artist = artistName?.takeIf { it.isNotBlank() }?.let { PiperArtist(id = artistId, name = it) }
            ?: artistId?.takeIf { it.isNotBlank() }?.let { PiperArtist(id = it, name = it) }

        scope.launch {
            engine.recordSearchSelection(
                query = query,
                targetType = targetType,
                track = track,
                album = album,
                artist = artist
            )
            scheduleSave()
        }
    }

    fun onMediaItemLiked(mediaItem: MediaItem, liked: Boolean) {
        ensureInitialized()
        val track = mediaItem.toPiperTrack()
        scope.launch {
            if (liked) engine.likeTrack(track) else engine.unlikeTrack(track)
            scheduleSave()
        }
    }

    fun onSongIdLiked(songId: String, liked: Boolean) {
        ensureInitialized()
        scope.launch {
            val song = db.getSong(songId) ?: return@launch
            val track = song.toPiperTrack()
            if (liked) engine.likeTrack(track) else engine.unlikeTrack(track)
            scheduleSave()
        }
    }

    fun onMediaItemDisliked(mediaItem: MediaItem, disliked: Boolean) {
        ensureInitialized()
        val track = mediaItem.toPiperTrack()
        scope.launch {
            if (disliked) engine.dislikeTrack(track) else engine.undislikeTrack(track)
            scheduleSave()
        }
    }

    fun onSongIdDisliked(songId: String, disliked: Boolean) {
        ensureInitialized()
        scope.launch {
            val song = db.getSong(songId) ?: return@launch
            val track = song.toPiperTrack()
            if (disliked) engine.dislikeTrack(track) else engine.undislikeTrack(track)
            scheduleSave()
        }
    }

    fun onAlbumDisliked(albumId: String, albumTitle: String?, disliked: Boolean) {
        ensureInitialized()
        val album = PiperAlbum(id = albumId, title = albumTitle ?: albumId)
        scope.launch {
            if (disliked) engine.blockAlbum(album) else engine.unblockAlbum(album)
            scheduleSave()
        }
    }

    fun onSongsUnblacklisted(songIds: List<String>) {
        if (songIds.isEmpty()) return
        ensureInitialized()
        scope.launch {
            for (songId in songIds) {
                val song = db.getSong(songId) ?: continue
                engine.undislikeTrack(song.toPiperTrack())
            }
            scheduleSave()
        }
    }

    fun onTrackAddedToPlaylist(mediaItem: MediaItem) {
        ensureInitialized()
        val track = mediaItem.toPiperTrack()
        scope.launch {
            engine.addToPlaylist(track)
            scheduleSave()
        }
    }

    fun onArtistFollowed(artistId: String?, artistName: String?, followed: Boolean) {
        val cleanName = artistName?.trim().orEmpty()
        if (cleanName.isEmpty() && artistId.isNullOrBlank()) return
        ensureInitialized()
        val artist = PiperArtist(
            id = artistId?.takeIf { it.isNotBlank() },
            name = cleanName.ifEmpty { artistId.orEmpty() }
        )
        scope.launch {
            if (followed) engine.followArtist(artist) else engine.unfollowArtist(artist)
            scheduleSave()
        }
    }

    fun rankQuickPicksSongs(
        songs: List<Innertube.SongItem>,
        limit: Int = songs.size,
        recordImpressions: Boolean = true
    ): List<Innertube.SongItem> {
        if (songs.isEmpty()) return emptyList()
        ensureInitialized()
        val byId = songs.associateBy { it.key }
        val candidates = songs.map { it.toPiperTrack() }
        val ranked = engine.recommend(
            candidates = candidates,
            request = RecommendationRequest(
                limit = limit,
                mode = RecommendationMode.HOME_MIX,
                allowRecentlyPlayed = false
            )
        )
        if (recordImpressions && ranked.isNotEmpty()) {
            // Only record impressions for the first ~8 visible grid slots (2 columns x 4 rows)
            // so off-screen items aren't penalized before the user even scrolls to them.
            scope.launch {
                engine.recordImpressions(ranked.take(8).map { it.track })
                scheduleSave()
            }
        }
        return ranked.mapNotNull { byId[it.track.id] }
    }

    fun rankQuickPicksAlbums(
        albums: List<Innertube.AlbumItem>,
        limit: Int = albums.size
    ): List<Innertube.AlbumItem> {
        if (albums.isEmpty()) return emptyList()
        ensureInitialized()
        val byId = albums.associateBy { it.key }
        val candidates = albums.mapNotNull { item ->
            val id = item.key.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = item.info?.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val artists = item.authors?.mapNotNull { author ->
                val name = author.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                PiperArtist(id = author.endpoint?.browseId, name = name)
            }.orEmpty()
            PiperAlbumCandidate(
                id = id,
                title = title,
                artists = artists,
                releaseYear = item.year?.trim()?.toIntOrNull()
            )
        }
        return engine.recommendAlbums(candidates = candidates, limit = limit)
            .mapNotNull { byId[it.id] }
    }

    fun rankQuickPicksArtists(
        artists: List<Innertube.ArtistItem>,
        limit: Int = artists.size
    ): List<Innertube.ArtistItem> {
        if (artists.isEmpty()) return emptyList()
        ensureInitialized()
        val byId = artists.associateBy { it.key }
        val candidates = artists.mapNotNull { item ->
            val id = item.key.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = item.info?.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            PiperArtistCandidate(id = id, name = name)
        }
        return engine.recommendArtists(candidates = candidates, limit = limit)
            .mapNotNull { byId[it.id] }
    }

    fun rankQuickPicksPlaylists(
        playlists: List<Innertube.PlaylistItem>,
        limit: Int = playlists.size
    ): List<Innertube.PlaylistItem> {
        if (playlists.isEmpty()) return emptyList()
        ensureInitialized()
        val byId = playlists.associateBy { it.key }
        val candidates = playlists.mapNotNull { item ->
            val id = item.key.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = item.info?.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            PiperPlaylistCandidate(
                id = id,
                title = title,
                subtitle = item.channel?.name
            )
        }
        return engine.recommendPlaylists(candidates = candidates, limit = limit)
            .mapNotNull { byId[it.id] }
    }

    fun rankMediaItems(
        items: List<MediaItem>,
        seed: MediaItem? = null,
        mode: RecommendationMode = RecommendationMode.UP_NEXT_RADIO,
        limit: Int = items.size
    ): List<MediaItem> {
        if (items.isEmpty()) return emptyList()
        ensureInitialized()
        val byId = items.associateBy { it.mediaId }
        val candidates = items.map { it.toPiperTrack() }
        val ranked = engine.recommend(
            candidates = candidates,
            request = RecommendationRequest(
                limit = limit,
                mode = mode,
                seedTrack = seed?.toPiperTrack()
            )
        )
        return ranked.mapNotNull { byId[it.track.id] }
    }

    /**
     * Ranks [items] on Piper's sequential dispatcher so any queued playback/completion events
     * (e.g., from PlaybackAnalyticsTracker) are applied before scoring.
     */
    suspend fun rankMediaItemsAfterPending(
        items: List<MediaItem>,
        seed: MediaItem? = null,
        mode: RecommendationMode = RecommendationMode.UP_NEXT_RADIO,
        limit: Int = items.size
    ): List<MediaItem> = withContext(piperDispatcher) {
        rankMediaItems(items = items, seed = seed, mode = mode, limit = limit)
    }

    fun recommendLocalSongs(
        songs: List<Song>,
        limit: Int = 20,
        mode: RecommendationMode = RecommendationMode.HOME_MIX
    ): List<Song> {
        if (songs.isEmpty()) return emptyList()
        ensureInitialized()
        val byId = songs.associateBy { it.id }
        val candidates = songs.map { it.toPiperTrack() }
        val ranked = engine.recommend(
            candidates = candidates,
            request = RecommendationRequest(limit = limit, mode = mode)
        )
        return ranked.mapNotNull { byId[it.track.id] }
    }

    fun profileSummary(limit: Int = 10): PiperProfileSummary {
        ensureInitialized()
        return engine.summarizeProfile(limit = limit)
    }

    private suspend fun warmStartFromDatabase() {
        val favorites = db.favorites().first().take(50)
        val blacklisted = db.blacklistedSongs().first().take(50)
        val history = db.history(limit = 50, minPlayTimeMs = 10_000L).first()
        val followedArtists = db.followedArtists().first().mapNotNull { artist ->
            val name = artist.name?.trim().orEmpty()
            if (name.isEmpty()) null else PiperArtist(id = artist.id, name = name)
        }
        val artistsById = db.getAllArtists().associateBy { it.id }
        val albumsById = db.getAllAlbums().associateBy { it.id }
        val songArtistIds = db.getAllSongArtistMaps().groupBy({ it.songId }, { it.artistId })
        val songAlbumId = db.getAllSongAlbumMaps().associate { it.songId to it.albumId }
        val playlistSongIds = db.getAllSongPlaylistMaps().mapTo(HashSet()) { it.songId }
        val songsById = db.getAllSongs().associateBy { it.id }

        fun Song.toEnrichedPiperTrack(): PiperTrack {
            val mappedArtists = songArtistIds[id].orEmpty().mapNotNull { artistId ->
                val a = artistsById[artistId]
                val name = a?.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                PiperArtist(id = artistId, name = name)
            }.ifEmpty { PiperArtist.parseList(artistsText) }
            val mappedAlbum = songAlbumId[id]?.let { albId ->
                albumsById[albId]?.title?.trim()?.takeIf { it.isNotEmpty() }?.let { albTitle ->
                    PiperAlbum(id = albId, title = albTitle)
                }
            }
            val mappedYear = songAlbumId[id]?.let { albumsById[it]?.year?.trim()?.toIntOrNull() }
            return PiperTrack(
                id = id,
                title = title,
                artists = mappedArtists,
                album = mappedAlbum,
                durationMs = parseDurationTextMs(durationText),
                releaseYear = mappedYear
            )
        }

        val seeds = buildMap<String, WarmStartSeed> {
            for (song in history) {
                put(
                    song.id,
                    WarmStartSeed(
                        track = song.toEnrichedPiperTrack(),
                        playCount = 2,
                        totalListenedMs = song.totalPlayTimeMs.coerceAtLeast(60_000L),
                        isLiked = song.likedAt != null,
                        isDisliked = song.blacklistedAt != null,
                        lastPlayedAtMs = song.likedAt ?: System.currentTimeMillis()
                    )
                )
            }
            for (song in favorites) {
                val existing = get(song.id)
                put(
                    song.id,
                    (existing ?: WarmStartSeed(
                        track = song.toEnrichedPiperTrack(),
                        playCount = 1,
                        totalListenedMs = song.totalPlayTimeMs
                    )).copy(
                        isLiked = true,
                        lastPlayedAtMs = song.likedAt ?: existing?.lastPlayedAtMs ?: System.currentTimeMillis()
                    )
                )
            }
            for (songId in playlistSongIds.take(40)) {
                val song = songsById[songId] ?: continue
                if (song.blacklistedAt != null) continue
                val existing = get(songId)
                if (existing == null) {
                    put(
                        songId,
                        WarmStartSeed(
                            track = song.toEnrichedPiperTrack(),
                            playCount = 1,
                            totalListenedMs = song.totalPlayTimeMs.coerceAtLeast(60_000L),
                            isLiked = song.likedAt != null,
                            lastPlayedAtMs = song.likedAt ?: System.currentTimeMillis()
                        )
                    )
                }
            }
            for (song in blacklisted) {
                put(
                    song.id,
                    WarmStartSeed(
                        track = song.toEnrichedPiperTrack(),
                        isDisliked = true,
                        lastPlayedAtMs = song.blacklistedAt ?: System.currentTimeMillis()
                    )
                )
            }
        }.values.toList()

        val searchQueries = if (!appContext.preferences.getBoolean(pauseSearchHistoryKey, false)) {
            db.queries("%%").first().take(30).reversed().map { it.query }
        } else {
            emptyList()
        }

        if (seeds.isNotEmpty() || followedArtists.isNotEmpty() || searchQueries.isNotEmpty()) {
            engine.warmStart(
                seeds = seeds,
                followedArtists = followedArtists,
                searchQueries = searchQueries
            )
        }

        val blacklistedAlbumIds = db.getBlacklistedAlbumIds()
        for (albumId in blacklistedAlbumIds) {
            val album = db.getAlbum(albumId)
            engine.blockAlbum(PiperAlbum(id = albumId, title = album?.title ?: albumId))
        }
        saveProfileToDisk()
    }

    private fun scheduleSave() {
        noteEventRecorded()
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(SAVE_DEBOUNCE_MS)
            saveProfileToDisk()
        }
    }

    fun flush() {
        if (!initialized.get()) return
        saveJob?.cancel()
        scope.launch {
            saveProfileToDisk()
        }
    }

    suspend fun exportProfileSnapshot(): PiperProfile = withContext(piperDispatcher) {
        ensureInitialized()
        val current = engine.snapshot()
        if (current.totalInteractions == 0L) {
            runCatching { warmStartFromDatabase() }
                .onFailure { Log.w(TAG, "Warm start failed during export", it) }
        }
        engine.snapshot()
    }

    /** Profile, Piper's own history and learned tuning, captured together so they stay consistent. */
    class BackupSnapshot(
        val profile: PiperProfile,
        val history: List<PiperJournalEntry>,
        val tuning: PiperTuning?
    )

    suspend fun exportBackupSnapshot(): BackupSnapshot = withContext(piperDispatcher) {
        val profile = exportProfileSnapshot()
        BackupSnapshot(profile = profile, history = engine.exportHistory(), tuning = engine.currentTuning())
    }

    /**
     * Replaces the profile. [history] and [tuning] come from the same backup; a backup without them
     * (older or profile-only) clears the local history so it never disagrees with the profile.
     */
    suspend fun importProfileSnapshot(
        profile: PiperProfile,
        history: List<PiperJournalEntry> = emptyList(),
        tuning: PiperTuning? = null
    ) = withContext(piperDispatcher) {
        saveJob?.cancel()
        initialized.set(true)
        engine.restore(profile, history, tuning)
        saveProfileToDisk()
        if (tuning != null) saveTuningToDisk(tuning) else runCatching { tuningFile().delete() }
    }

    suspend fun resetAndWarmStartFromDatabase() = withContext(piperDispatcher) {
        saveJob?.cancel()
        initialized.set(true)
        engine.reset()
        runCatching { warmStartFromDatabase() }
            .onFailure { Log.w(TAG, "Warm start failed after restore", it) }
        saveProfileToDisk()
    }

    private fun profileFile(): File = File(appContext.filesDir, PROFILE_FILE_NAME)

    private fun tuningFile(): File = File(appContext.filesDir, TUNING_FILE_NAME)

    private fun loadTuningFromDisk(): PiperTuning? {
        val file = tuningFile()
        if (!file.exists()) return null
        return runCatching { PiperTuningSerializer.decode(file.readText()) }
            .onFailure { Log.w(TAG, "Ignoring unreadable Piper tuning", it) }
            .getOrNull()
    }

    private fun saveTuningToDisk(tuning: PiperTuning) {
        runCatching {
            val file = tuningFile()
            val temp = File(file.parentFile, "$TUNING_FILE_NAME.tmp")
            temp.writeText(PiperTuningSerializer.encode(tuning))
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.onFailure { Log.w(TAG, "Failed to persist Piper tuning", it) }
    }

    private fun loadProfileFromDisk(): PiperProfile {
        val file = profileFile()
        if (!file.exists()) return PiperProfile()
        return runCatching {
            PiperProfileSerializer.decodeFromJson(file.readText())
        }.getOrElse { error ->
            Log.w(TAG, "Failed to decode Piper profile, starting fresh", error)
            // Keep the unreadable file so learned taste isn't destroyed by the next save.
            runCatching {
                val backup = File(file.parentFile, "$PROFILE_FILE_NAME.corrupt")
                Files.move(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            PiperProfile()
        }
    }

    private fun saveProfileToDisk() {
        runCatching {
            val file = profileFile()
            val temp = File(file.parentFile, "$PROFILE_FILE_NAME.tmp")
            temp.writeText(engine.exportJson())
            try {
                Files.move(
                    temp.toPath(), file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }.onFailure { error ->
            Log.w(TAG, "Failed to persist Piper profile", error)
        }
    }

    fun MediaItem.toPiperTrack(explicitDurationMs: Long? = null): PiperTrack {
        val extras = mediaMetadata.extras
        val artistNames = extras?.getStringArrayList("artistNames")
        val artistIds = extras?.getStringArrayList("artistIds")
        val resolvedArtists = if (!artistNames.isNullOrEmpty()) {
            artistNames.mapIndexedNotNull { idx, rawName ->
                val clean = rawName.trim()
                if (clean.isEmpty()) null else PiperArtist(id = artistIds?.getOrNull(idx), name = clean)
            }
        } else {
            PiperArtist.parseList(mediaMetadata.artist?.toString())
        }

        val albumTitle = mediaMetadata.albumTitle?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val albumId = extras?.getString("albumId")?.trim()?.takeIf { it.isNotEmpty() }
        val genreTag = mediaMetadata.genre?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val explicitLanguage = extras?.getString("language")?.trim()?.takeIf { it.isNotEmpty() }
        val durationMs = explicitDurationMs?.takeIf { it > 0L }
            ?: parseDurationTextMs(extras?.getString("durationText"))

        return PiperTrack(
            id = mediaId,
            title = mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() } ?: mediaId,
            artists = resolvedArtists,
            album = albumTitle?.let { PiperAlbum(id = albumId, title = it) },
            genres = setOfNotNull(genreTag),
            language = explicitLanguage,
            durationMs = durationMs
        )
    }

    fun Song.toPiperTrack(): PiperTrack = PiperTrack.fromMetadata(
        id = id,
        title = title,
        artistsText = artistsText,
        durationMs = parseDurationTextMs(durationText)
    )

    private fun Innertube.SongItem.toPiperTrack(): PiperTrack {
        val artistList = authors?.mapNotNull { author ->
            val name = author.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            PiperArtist(id = author.endpoint?.browseId, name = name)
        }.orEmpty()
        val albumObj = album?.name?.trim()?.takeIf { it.isNotEmpty() }?.let {
            PiperAlbum(id = album?.endpoint?.browseId, title = it)
        }
        return PiperTrack(
            id = key,
            title = info?.name?.takeIf { it.isNotBlank() } ?: key,
            artists = artistList,
            album = albumObj,
            durationMs = parseDurationTextMs(durationText)
        )
    }

    private fun parseDurationTextMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.trim().split(':').mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60L + parts[1]) * 1_000L
            3 -> (parts[0] * 3_600L + parts[1] * 60L + parts[2]) * 1_000L
            else -> null
        }?.takeIf { it > 0L }
    }
}
