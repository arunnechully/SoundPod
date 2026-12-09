package com.github.soundpod.piper

import android.util.Log
import androidx.media3.common.MediaItem
import com.github.innertube.Innertube
import com.github.piper.InteractionContext
import com.github.piper.KnowledgeLevel
import com.github.piper.PiperAlbum
import com.github.piper.PiperAlbumCandidate
import com.github.piper.PiperAlbumCandidatePlan
import com.github.piper.PiperArtist
import com.github.piper.PiperArtistCandidate
import com.github.piper.PiperArtistCandidatePlan
import com.github.piper.FilePiperJournal
import com.github.piper.PiperEngine
import com.github.piper.PiperHomeCandidatePlan
import com.github.piper.PiperJournal
import com.github.piper.PiperJournalEntry
import com.github.piper.PiperPlaylist
import com.github.piper.PiperPlaylistCandidate
import com.github.piper.PiperProfile
import com.github.piper.PiperProfileSerializer
import com.github.piper.PiperProfileSummary
import com.github.piper.PiperRadioCandidatePlan
import com.github.piper.PiperTakeoverStatus
import com.github.piper.PiperTrack
import com.github.piper.PiperTuning
import com.github.piper.PiperTuningSerializer
import com.github.piper.PlaybackEndReason
import com.github.piper.ProfileMaturity
import com.github.piper.Recommendation
import com.github.piper.RecommendationMode
import com.github.piper.RecommendationReason
import com.github.piper.RecommendationRequest
import com.github.piper.SearchTargetType
import com.github.piper.SuggestionSource
import com.github.piper.WarmStartSeed
import com.github.soundpod.appContext
import com.github.soundpod.data.MusicBrainzService
import com.github.soundpod.db
import com.github.soundpod.models.Song
import com.github.soundpod.utils.isPiperSuggested
import com.github.soundpod.utils.isRadioQueued
import com.github.soundpod.utils.isUserQueued
import com.github.soundpod.utils.pauseSearchHistoryKey
import com.github.soundpod.utils.preferences
import com.github.soundpod.utils.sourcePlaylist
import com.github.soundpod.utils.suggestionSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.milliseconds

object PiperManager {
    private const val TAG = "PiperManager"
    private const val PROFILE_FILE_NAME = "piper_profile.json"
    private const val TUNING_FILE_NAME = "piper_tuning.json"
    private const val METADATA_CACHE_FILE_NAME = "piper_metadata_cache.json"
    private const val JOURNAL_DIR_NAME = "piper_history"
    private const val SAVE_DEBOUNCE_MS = 2_000L
    private const val REVIEW_EVERY_EVENTS = 200
    private const val MAX_CACHED_SONGS = 3_000
    private const val MAX_CACHED_ARTISTS = 1_500
    private const val METADATA_HIT_TTL_MS = 90L * 24 * 60 * 60 * 1_000L
    private const val METADATA_MISS_TTL_MS = 7L * 24 * 60 * 60 * 1_000L

    // Single-threaded so events reach the engine in the order they were issued; the profile
    // is order-sensitive (skip streaks, co-occurrence, session windows).
    private val piperDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + piperDispatcher)
    // Separate dispatcher for rate-limited HTTP tag lookups so network delays never stall Piper events.
    private val metadataScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val initialized = AtomicBoolean(false)
    private val pendingContext = AtomicReference(InteractionContext.UNKNOWN)
    private var saveJob: Job? = null
    private var metadataSaveJob: Job? = null

    private val eventsSinceReview = AtomicInteger(0)

    private val metadataJson = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val albumYearsById = ConcurrentHashMap<String, Int>()
    private val albumTitlesById = ConcurrentHashMap<String, String>()
    private val songAlbumIdBySongId = ConcurrentHashMap<String, String>()
    private val songMetadataCache = ConcurrentHashMap<String, CachedSongMetadata>()
    private val artistTagsCache = ConcurrentHashMap<String, CachedArtistMetadata>()
    private val inFlightSongLookups = ConcurrentHashMap.newKeySet<String>()
    private val inFlightArtistLookups = ConcurrentHashMap.newKeySet<String>()

    // Last-seen suggestion provenance for Innertube vs Piper attribution across screens and playback.
    private val songSourceById = ConcurrentHashMap<String, SuggestionSource>()
    private val albumSourceById = ConcurrentHashMap<String, SuggestionSource>()
    private val artistSourceById = ConcurrentHashMap<String, SuggestionSource>()
    private val playlistSourceById = ConcurrentHashMap<String, SuggestionSource>()

    @Serializable
    private data class CachedSongMetadata(
        val tags: Set<String> = emptySet(),
        val releaseYear: Int? = null,
        val updatedAtMs: Long = 0L
    )

    @Serializable
    private data class CachedArtistMetadata(
        val tags: Set<String> = emptySet(),
        val updatedAtMs: Long = 0L
    )

    @Serializable
    private data class PiperMetadataCacheSnapshot(
        val songs: Map<String, CachedSongMetadata> = emptyMap(),
        val artists: Map<String, CachedArtistMetadata> = emptyMap()
    )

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
            loadMetadataCacheFromDisk()
            runCatching { seedAlbumMetadataFromDatabase() }
                .onFailure { Log.w(TAG, "Seeding album metadata failed", it) }

            val current = engine.snapshot()
            if (current.totalInteractions == 0L) {
                runCatching { warmStartFromDatabase() }
                    .onFailure { Log.w(TAG, "Warm start failed", it) }
            } else {
                runCatching { syncFollowedArtistsFromDatabase() }
                    .onFailure { Log.w(TAG, "Syncing followed artists failed", it) }
            }
            reviewOwnHistory()
            scheduleInitialProfileEnrichment()
        }
    }

    private suspend fun syncFollowedArtistsFromDatabase() {
        val dbFollowed = db.followedArtists().first()
        var updated = false
        for ((id, name) in dbFollowed) {
            val cleanName = name?.trim().orEmpty()
            if (cleanName.isEmpty() && id.isBlank()) continue
            val piperArtist = PiperArtist(
                id = id.takeIf { it.isNotBlank() },
                name = cleanName.ifEmpty { id }
            )
            if (!engine.isArtistFollowed(piperArtist)) {
                engine.followArtist(piperArtist)
                updated = true
            }
        }
        if (updated) {
            saveProfileToDisk()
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
                    "hitRate=${tuning.impressionHitRate}, earlySkipRate=${tuning.suggestedEarlySkipRate}, " +
                    "mlSamples=${tuning.mlTrainedSamples}, mlAcc=${tuning.mlAccuracy}, mlLoss=${tuning.mlLogLoss}"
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

    fun registerSuggestionProvenance(
        songIds: Collection<String> = emptyList(),
        albumIds: Collection<String> = emptyList(),
        artistIds: Collection<String> = emptyList(),
        playlistIds: Collection<String> = emptyList(),
        source: SuggestionSource
    ) {
        if (source == SuggestionSource.UNKNOWN) return
        songIds.forEach { id -> if (id.isNotBlank()) songSourceById[id] = source }
        albumIds.forEach { id -> if (id.isNotBlank()) albumSourceById[id] = source }
        artistIds.forEach { id -> if (id.isNotBlank()) artistSourceById[id] = source }
        playlistIds.forEach { id -> if (id.isNotBlank()) playlistSourceById[id] = source }
    }

    fun resolveTrackSuggestionSource(mediaItem: MediaItem): SuggestionSource {
        val explicit = mediaItem.suggestionSource()
        if (explicit != SuggestionSource.UNKNOWN) return explicit
        songSourceById[mediaItem.mediaId]?.let { return it }
        val albumId = mediaItem.mediaMetadata.extras?.getString("albumId")?.trim()?.takeIf { it.isNotEmpty() }
            ?: songAlbumIdBySongId[mediaItem.mediaId]
        if (albumId != null) {
            albumSourceById[albumId]?.let { return it }
        }
        return SuggestionSource.UNKNOWN
    }

    fun suggestionSourceForAlbum(albumId: String): SuggestionSource =
        albumSourceById[albumId] ?: SuggestionSource.UNKNOWN

    fun suggestionSourceForArtist(artistId: String): SuggestionSource =
        artistSourceById[artistId] ?: SuggestionSource.UNKNOWN

    fun suggestionSourceForPlaylist(playlistId: String): SuggestionSource =
        playlistSourceById[playlistId] ?: SuggestionSource.UNKNOWN

    fun recordPlayback(
        mediaItem: MediaItem,
        listenedMs: Long,
        trackDurationMs: Long? = null,
        endReason: PlaybackEndReason = PlaybackEndReason.UNKNOWN,
        explicitRepeat: Boolean = false,
        suggestionSource: SuggestionSource = SuggestionSource.UNKNOWN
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
            mediaItem.isPiperSuggested() -> InteractionContext.PIPER_QUEUE_SUGGESTION
            else -> InteractionContext.UNKNOWN
        }
        val resolvedSource = if (suggestionSource != SuggestionSource.UNKNOWN) {
            suggestionSource
        } else {
            resolveTrackSuggestionSource(mediaItem)
        }
        val playlist = mediaItem.sourcePlaylist()
        scope.launch {
            engine.recordPlayback(
                track = track,
                listenedMs = listenedMs,
                trackDurationMs = track.durationMs,
                endReason = endReason,
                sourceContext = context,
                explicitRepeat = explicitRepeat,
                suggestionSource = resolvedSource,
                playlist = playlist
            )
            scheduleSave()
        }
        if (endReason != PlaybackEndReason.SKIPPED || listenedMs >= 30_000L) {
            enqueueTrackEnrichment(track)
        }
    }

    fun onTrackRemovedFromQueue(mediaItem: MediaItem) {
        ensureInitialized()
        val track = mediaItem.toPiperTrack()
        val fromRadio = mediaItem.isRadioQueued() || mediaItem.isPiperSuggested()
        val source = resolveTrackSuggestionSource(mediaItem)
        scope.launch {
            engine.dismissTrack(
                track = track,
                fromRadio = fromRadio,
                suggestionSource = source
            )
            scheduleSave()
        }
    }

    fun onTrackDismissed(song: Innertube.SongItem, source: SuggestionSource? = null) {
        ensureInitialized()
        val track = song.toPiperTrack()
        val resolvedSource = source ?: songSourceById[song.key] ?: SuggestionSource.UNKNOWN
        scope.launch {
            engine.dismissTrack(
                track = track,
                fromRadio = false,
                suggestionSource = resolvedSource
            )
            scheduleSave()
        }
    }

    fun onEntityDismissed(
        targetType: SearchTargetType,
        id: String,
        title: String,
        subtitle: String? = null,
        source: SuggestionSource? = null
    ) {
        if (id.isBlank() && title.isBlank()) return
        ensureInitialized()
        val resolvedSource = source ?: when (targetType) {
            SearchTargetType.ALBUM -> albumSourceById[id]
            SearchTargetType.ARTIST -> artistSourceById[id]
            SearchTargetType.PLAYLIST -> playlistSourceById[id]
            else -> null
        } ?: SuggestionSource.UNKNOWN
        val album = if (targetType == SearchTargetType.ALBUM) PiperAlbum(id = id.takeIf { it.isNotBlank() }, title = title.ifBlank { id }) else null
        val artist = if (targetType == SearchTargetType.ARTIST) PiperArtist(id = id.takeIf { it.isNotBlank() }, name = title.ifBlank { id }) else null
        val playlist = if (targetType == SearchTargetType.PLAYLIST) PiperPlaylist(id = id.takeIf { it.isNotBlank() }, title = title.ifBlank { id }, subtitle = subtitle) else null
        scope.launch {
            engine.dismissEntity(
                targetType = targetType,
                source = resolvedSource,
                album = album,
                artist = artist,
                playlist = playlist
            )
            scheduleSave()
        }
    }

    fun onTrackEnqueued(mediaItem: MediaItem, playNext: Boolean = false) {
        ensureInitialized()
        val track = mediaItem.toPiperTrack()
        scope.launch {
            engine.enqueueTrack(track = track, playNext = playNext)
            scheduleSave()
        }
    }

    fun recordSearchQuery(query: String, fromSuggestion: Boolean = false) {
        if (query.isBlank() || appContext.preferences.getBoolean(pauseSearchHistoryKey, false)) return
        ensureInitialized()
        scope.launch {
            engine.recordSearchQuery(query = query, fromSuggestion = fromSuggestion)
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
        artistName: String? = null,
        playlistId: String? = null,
        playlistTitle: String? = null,
        fromSuggestion: Boolean = false
    ) {
        ensureInitialized()
        val interactionContext = when (targetType) {
            SearchTargetType.ALBUM -> InteractionContext.SEARCH_ALBUM
            SearchTargetType.ARTIST -> InteractionContext.SEARCH_ARTIST
            SearchTargetType.TRACK -> InteractionContext.SEARCH_TRACK
            SearchTargetType.PLAYLIST -> InteractionContext.PLAYLIST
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
        val playlist = playlistTitle?.takeIf { it.isNotBlank() }?.let { PiperPlaylist(id = playlistId, title = it) }
            ?: playlistId?.takeIf { it.isNotBlank() }?.let { PiperPlaylist(id = it, title = it) }

        scope.launch {
            engine.recordSearchSelection(
                query = query,
                targetType = targetType,
                track = track,
                album = album,
                artist = artist,
                playlist = playlist,
                fromSuggestion = fromSuggestion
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
        if (liked) {
            enqueueTrackEnrichment(track)
        }
    }

    fun onSongIdLiked(songId: String, liked: Boolean) {
        ensureInitialized()
        scope.launch {
            val song = db.getSong(songId) ?: return@launch
            val track = song.toPiperTrack()
            if (liked) engine.likeTrack(track) else engine.unlikeTrack(track)
            scheduleSave()
            if (liked) {
                enqueueTrackEnrichment(track)
            }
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

    fun onAlbumLiked(albumId: String, albumTitle: String?, liked: Boolean) {
        ensureInitialized()
        val album = PiperAlbum(id = albumId, title = albumTitle ?: albumId)
        scope.launch {
            if (liked) engine.likeAlbum(album) else engine.unlikeAlbum(album)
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

    fun onTrackAddedToPlaylist(mediaItem: MediaItem, playlistName: String? = null) {
        ensureInitialized()
        val track = mediaItem.toPiperTrack()
        scope.launch {
            engine.addToPlaylist(track, playlistName = playlistName)
            scheduleSave()
        }
    }

    fun onPlaylistBookmarked(
        playlistId: String?,
        playlistTitle: String?,
        subtitle: String? = null,
        bookmarked: Boolean
    ) {
        val cleanTitle = playlistTitle?.trim().orEmpty()
        if (cleanTitle.isEmpty() && playlistId.isNullOrBlank()) return
        ensureInitialized()
        val playlist = PiperPlaylist(
            id = playlistId?.takeIf { it.isNotBlank() },
            title = cleanTitle.ifEmpty { playlistId.orEmpty() },
            subtitle = subtitle
        )
        scope.launch {
            if (bookmarked) engine.bookmarkPlaylist(playlist) else engine.unbookmarkPlaylist(playlist)
            scheduleSave()
        }
    }

    fun onPlaylistDisliked(
        playlistId: String?,
        playlistTitle: String?,
        subtitle: String? = null,
        disliked: Boolean
    ) {
        val cleanTitle = playlistTitle?.trim().orEmpty()
        if (cleanTitle.isEmpty() && playlistId.isNullOrBlank()) return
        ensureInitialized()
        val playlist = PiperPlaylist(
            id = playlistId?.takeIf { it.isNotBlank() },
            title = cleanTitle.ifEmpty { playlistId.orEmpty() },
            subtitle = subtitle
        )
        scope.launch {
            if (disliked) engine.blockPlaylist(playlist) else engine.unblockPlaylist(playlist)
            scheduleSave()
        }
    }

    fun onArtistBookmarked(artistId: String?, artistName: String?, bookmarked: Boolean) {
        val cleanName = artistName?.trim().orEmpty()
        if (cleanName.isEmpty() && artistId.isNullOrBlank()) return
        ensureInitialized()
        val artist = PiperArtist(
            id = artistId?.takeIf { it.isNotBlank() },
            name = cleanName.ifEmpty { artistId.orEmpty() }
        )
        scope.launch {
            if (bookmarked) engine.bookmarkArtist(artist) else engine.unbookmarkArtist(artist)
            scheduleSave()
        }
        if (bookmarked && cleanName.isNotEmpty()) {
            enqueueArtistEnrichment(cleanName)
        }
    }

    fun recordImpressions(
        songs: List<Innertube.SongItem> = emptyList(),
        albums: List<Innertube.AlbumItem> = emptyList(),
        artists: List<Innertube.ArtistItem> = emptyList(),
        playlists: List<Innertube.PlaylistItem> = emptyList(),
        source: SuggestionSource = SuggestionSource.UNKNOWN
    ) {
        if (songs.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty()) return
        ensureInitialized()
        registerSuggestionProvenance(
            songIds = songs.map { it.key },
            albumIds = albums.map { it.key },
            artistIds = artists.map { it.key },
            playlistIds = playlists.map { it.key },
            source = source
        )
        val tracks = songs.map { it.toPiperTrack() }
        val piperAlbums = albums.mapNotNull { item ->
            val title = item.info?.name?.trim()?.takeIf { it.isNotEmpty() } ?: item.key.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            PiperAlbum(id = item.key.takeIf { it.isNotBlank() }, title = title)
        }
        val piperArtists = artists.mapNotNull { item ->
            val name = item.info?.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            PiperArtist(id = item.key.takeIf { it.isNotBlank() }, name = name)
        }
        val piperPlaylists = playlists.mapNotNull { item ->
            val title = item.info?.name?.trim()?.takeIf { it.isNotEmpty() } ?: item.key.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            PiperPlaylist(id = item.key.takeIf { it.isNotBlank() }, title = title, subtitle = item.channel?.name)
        }
        scope.launch {
            engine.recordImpressions(
                tracks = tracks,
                albums = piperAlbums,
                artists = piperArtists,
                playlists = piperPlaylists,
                source = source
            )
            scheduleSave()
        }
    }

    fun onSuggestionOpened(
        targetType: SearchTargetType,
        song: Innertube.SongItem? = null,
        album: Innertube.AlbumItem? = null,
        artist: Innertube.ArtistItem? = null,
        playlist: Innertube.PlaylistItem? = null,
        source: SuggestionSource? = null
    ) {
        ensureInitialized()
        val resolvedSource = source ?: when (targetType) {
            SearchTargetType.TRACK -> song?.let { songSourceById[it.key] }
            SearchTargetType.ALBUM -> album?.let { albumSourceById[it.key] }
            SearchTargetType.ARTIST -> artist?.let { artistSourceById[it.key] }
            SearchTargetType.PLAYLIST -> playlist?.let { playlistSourceById[it.key] }
            else -> null
        } ?: SuggestionSource.UNKNOWN
        val piperTrack = song?.toPiperTrack()
        val piperAlbum = album?.let { item ->
            PiperAlbum(
                id = item.key.takeIf { it.isNotBlank() },
                title = item.info?.name?.trim()?.takeIf { it.isNotEmpty() } ?: item.key
            )
        }
        val piperArtist = artist?.let { item ->
            PiperArtist(
                id = item.key.takeIf { it.isNotBlank() },
                name = item.info?.name?.trim()?.takeIf { it.isNotEmpty() } ?: item.key
            )
        }
        val piperPlaylist = playlist?.let { item ->
            PiperPlaylist(
                id = item.key.takeIf { it.isNotBlank() },
                title = item.info?.name?.trim()?.takeIf { it.isNotEmpty() } ?: item.key,
                subtitle = item.channel?.name
            )
        }
        scope.launch {
            engine.recordSuggestionOpened(
                targetType = targetType,
                source = resolvedSource,
                track = piperTrack,
                album = piperAlbum,
                artist = piperArtist,
                playlist = piperPlaylist
            )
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
        if (followed && cleanName.isNotEmpty()) {
            enqueueArtistEnrichment(cleanName)
        }
    }

    data class QuickPicksSongReason(
        val reason: RecommendationReason,
        val matchedTag: String? = null,
        val releaseYear: Int? = null
    )

    data class QuickPicksRankedSongs(
        val songs: List<Innertube.SongItem>,
        val reasonsBySongId: Map<String, QuickPicksSongReason>
    )

    fun rankQuickPicksSongs(
        songs: List<Innertube.SongItem>,
        limit: Int = songs.size,
        recordImpressions: Boolean = true
    ): List<Innertube.SongItem> = rankQuickPicksSongsWithReasons(
        songs = songs,
        limit = limit,
        recordImpressions = recordImpressions
    ).songs

    fun rankQuickPicksSongsWithReasons(
        songs: List<Innertube.SongItem>,
        limit: Int = songs.size,
        recordImpressions: Boolean = true,
        sourceBySongId: Map<String, SuggestionSource> = emptyMap()
    ): QuickPicksRankedSongs {
        if (songs.isEmpty()) return QuickPicksRankedSongs(emptyList(), emptyMap())
        ensureInitialized()
        sourceBySongId.forEach { (id, src) ->
            if (id.isNotBlank() && src != SuggestionSource.UNKNOWN) songSourceById[id] = src
        }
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
            val grouped = ranked.take(8).groupBy { rec ->
                sourceBySongId[rec.track.id] ?: songSourceById[rec.track.id] ?: SuggestionSource.UNKNOWN
            }
            scope.launch {
                grouped.forEach { (src, recs) ->
                    engine.recordImpressions(tracks = recs.map { it.track }, source = src)
                }
                scheduleSave()
            }
        }
        // Background-enrich top uncached candidate artists so future rankings match genres/moods
        var queuedArtists = 0
        for (item in ranked) {
            if (queuedArtists >= 4) break
            val artistName = item.track.artists.firstOrNull()?.name?.trim().orEmpty()
            if (artistName.isNotEmpty() && !isArtistTagsFresh(artistName.lowercase())) {
                enqueueArtistEnrichment(artistName)
                queuedArtists++
            }
        }

        val summary = engine.summarizeProfile(limit = 8)
        val topTagNamesByNorm = summary.topGenresAndMoods
            .associate { it.name.trim().lowercase() to it.name }
        val reasonsBySongId = buildMap {
            for (rec in ranked) {
                pickPrimaryReason(rec, topTagNamesByNorm)?.let { put(rec.track.id, it) }
            }
        }

        return QuickPicksRankedSongs(
            songs = ranked.mapNotNull { byId[it.track.id] },
            reasonsBySongId = reasonsBySongId
        )
    }

    private fun pickPrimaryReason(
        recommendation: Recommendation,
        topTagNamesByNorm: Map<String, String>
    ): QuickPicksSongReason? {
        val priorityOrder = listOf(
            RecommendationReason.FOLLOWED_ARTIST,
            RecommendationReason.MATCHING_TAG,
            RecommendationReason.DECADE_MATCH,
            RecommendationReason.FAVORITE_ARTIST,
            RecommendationReason.FAVORITE_ALBUM,
            RecommendationReason.CONTEXT_MATCH,
            RecommendationReason.SESSION_FLOW,
            RecommendationReason.SEARCHED_INTENT,
            RecommendationReason.SIMILAR_TO_SEED,
            RecommendationReason.TASTE_MATCH,
            RecommendationReason.REPEATED_TRACK,
            RecommendationReason.COMPLETED_OFTEN,
            RecommendationReason.LIKED_TRACK,
            RecommendationReason.FRESH_DISCOVERY,
            RecommendationReason.EXPLORATION_PICK
        )
        val reason = priorityOrder.firstOrNull { it in recommendation.reasons } ?: return null
        val matchedTag = if (reason == RecommendationReason.MATCHING_TAG) {
            recommendation.track.allTags
                .firstNotNullOfOrNull { tag -> topTagNamesByNorm[tag.trim().lowercase()] }
                ?: recommendation.track.allTags.firstOrNull()?.takeIf { it.isNotBlank() }
        } else null
        return QuickPicksSongReason(
            reason = reason,
            matchedTag = matchedTag,
            releaseYear = recommendation.track.releaseYear
        )
    }

    suspend fun rankFollowedArtistsSongs(
        songs: List<Innertube.SongItem>,
        followedArtistCount: Int,
        limit: Int = 50
    ): List<Innertube.SongItem> = withContext(piperDispatcher) {
        if (songs.isEmpty()) return@withContext emptyList()
        ensureInitialized()
        val byId = songs.associateBy { it.key }
        val candidates = songs.map { it.toPiperTrack() }
        val perArtistLimit = (limit / followedArtistCount.coerceAtLeast(1)).coerceAtLeast(10)
        val ranked = engine.recommend(
            candidates = candidates,
            request = RecommendationRequest(
                limit = limit,
                mode = RecommendationMode.HOME_MIX,
                allowRecentlyPlayed = false,
                includeExplorationSlots = false,
                maxPerArtist = perArtistLimit
            )
        )
        ranked.mapNotNull { byId[it.track.id] }
    }

    fun rankQuickPicksAlbums(
        albums: List<Innertube.AlbumItem>,
        limit: Int = albums.size
    ): List<Innertube.AlbumItem> {
        if (albums.isEmpty()) return emptyList()
        ensureInitialized()
        cacheInnertubeAlbums(albums)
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
                releaseYear = parseValidYear(item.year)
            )
        }
        return engine.recommendAlbums(candidates = candidates, limit = limit)
            .mapNotNull { byId[it.id] }
    }

    fun cacheAlbumMetadata(
        albumId: String?,
        year: String?,
        songIds: List<String> = emptyList(),
        albumTitle: String? = null
    ) {
        val cleanAlbumId = albumId?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val cleanTitle = albumTitle?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanTitle != null) {
            albumTitlesById[cleanAlbumId] = cleanTitle
        }
        for (songId in songIds) {
            if (songId.isNotBlank()) {
                songAlbumIdBySongId[songId] = cleanAlbumId
            }
        }
        val parsedYear = parseValidYear(year) ?: return
        val previousYear = albumYearsById.put(cleanAlbumId, parsedYear)
        if (previousYear == parsedYear && songIds.isEmpty()) return

        ensureInitialized()
        scope.launch {
            val profile = engine.snapshot()
            val candidateSongIds = if (songIds.isNotEmpty()) {
                songIds
            } else {
                songAlbumIdBySongId.entries
                    .asSequence()
                    .filter { it.value == cleanAlbumId }
                    .map { it.key }
                    .toList()
            }
            var updated = false
            for (songId in candidateSongIds) {
                val existing = profile.tracks[songId] ?: continue
                if (existing.releaseYear != null) continue
                val artists = existing.artistKeys.mapNotNull { key ->
                    profile.artists[key]?.displayName?.let { PiperArtist(name = it) }
                }
                engine.enrichTrackMetadata(
                    PiperTrack(
                        id = existing.trackId,
                        title = existing.title,
                        artists = artists,
                        album = PiperAlbum(id = cleanAlbumId, title = cleanTitle ?: albumTitlesById[cleanAlbumId] ?: cleanAlbumId),
                        releaseYear = parsedYear
                    )
                )
                updated = true
            }
            if (updated) {
                scheduleSave()
            }
        }
    }

    fun cacheInnertubeAlbums(albums: List<Innertube.AlbumItem>) {
        if (albums.isEmpty()) return
        val newlyCachedYears = mutableMapOf<String, Int>()
        for (album in albums) {
            val id = album.key.trim().takeIf { it.isNotEmpty() } ?: continue
            album.info?.name?.trim()?.takeIf { it.isNotEmpty() }?.let { albumTitlesById[id] = it }
            val parsedYear = parseValidYear(album.year) ?: continue
            if (albumYearsById.put(id, parsedYear) != parsedYear) {
                newlyCachedYears[id] = parsedYear
            }
        }
        if (newlyCachedYears.isEmpty() || !initialized.get()) return
        scope.launch {
            val profile = engine.snapshot()
            var updated = false
            for ((songId, albumId) in songAlbumIdBySongId) {
                val year = newlyCachedYears[albumId] ?: continue
                val existing = profile.tracks[songId] ?: continue
                if (existing.releaseYear != null) continue
                val artists = existing.artistKeys.mapNotNull { key ->
                    profile.artists[key]?.displayName?.let { PiperArtist(name = it) }
                }
                engine.enrichTrackMetadata(
                    PiperTrack(
                        id = existing.trackId,
                        title = existing.title,
                        artists = artists,
                        album = PiperAlbum(id = albumId, title = albumTitlesById[albumId] ?: albumId),
                        releaseYear = year
                    )
                )
                updated = true
            }
            if (updated) {
                scheduleSave()
            }
        }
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

    suspend fun recommendOfflineMix(limit: Int = 20): List<Song> = withContext(piperDispatcher) {
        if (limit <= 0) return@withContext emptyList()
        ensureInitialized()
        val downloaded = db.downloadedSongs().first().map { it.song }
        val localFiles = db.getAllSongs()
            .filter { it.blacklistedAt == null && it.id.startsWith("content://") }
        val offlineSongs = (downloaded + localFiles)
            .filter { it.blacklistedAt == null }
            .distinctBy { it.id }
        if (offlineSongs.size < 3) return@withContext emptyList()
        recommendLocalSongs(
            songs = offlineSongs,
            limit = limit,
            mode = RecommendationMode.HOME_MIX
        )
    }

    suspend fun recommendRediscoverSongs(limit: Int = 20): List<Song> = withContext(piperDispatcher) {
        if (limit <= 0) return@withContext emptyList()
        ensureInitialized()
        val songs = db.getAllSongs()
            .filter { it.blacklistedAt == null && !it.id.startsWith("content://") }
        if (songs.isEmpty()) return@withContext emptyList()
        val byId = songs.associateBy { it.id }
        val candidates = songs.map { it.toPiperTrack() }
        val ranked = engine.recommend(
            candidates = candidates,
            request = RecommendationRequest(
                limit = limit,
                mode = RecommendationMode.REDISCOVER,
                allowRecentlyPlayed = false,
                includeExplorationSlots = false
            )
        )
        ranked.mapNotNull { byId[it.track.id] }
    }

    suspend fun recommendHeavyRotationSongs(limit: Int = 20): List<Song> = withContext(piperDispatcher) {
        if (limit <= 0) return@withContext emptyList()
        ensureInitialized()
        val trackIds = engine.recommendHeavyRotationTrackIds(limit = limit)
        if (trackIds.isEmpty()) return@withContext emptyList()
        trackIds.mapNotNull { id ->
            db.getSong(id)?.takeIf { it.blacklistedAt == null }
        }
    }

    data class PersonalizationProgress(
        val progress: Float = 0f,
        val level: KnowledgeLevel = KnowledgeLevel.DISCOVERING,
        val knowsUser: Boolean = false
    )

    val profileMaturityFlow: Flow<ProfileMaturity>
        get() {
            ensureInitialized()
            return engine.profileFlow
                .map { engine.maturityFor(it) }
                .distinctUntilChanged()
        }

    val personalizationProgressFlow: Flow<PersonalizationProgress>
        get() = flow {
            ensureInitialized()
            emitAll(
                engine.profileFlow.map { profile ->
                    val assessment = engine.assessUserKnowledge(profile = profile)
                    PersonalizationProgress(
                        progress = assessment.score,
                        level = assessment.level,
                        knowsUser = assessment.knowsUser
                    )
                }
            )
        }
            .distinctUntilChanged()
            .flowOn(piperDispatcher)

    val takeoverStatusFlow: Flow<PiperTakeoverStatus>
        get() = flow {
            ensureInitialized()
            emitAll(
                engine.profileFlow.map { profile ->
                    engine.assessTakeoverStatus(profile = profile)
                }
            )
        }
            .distinctUntilChanged()
            .flowOn(piperDispatcher)

    fun takeoverStatus(): PiperTakeoverStatus {
        ensureInitialized()
        return engine.assessTakeoverStatus()
    }

    fun isProfileMature(): Boolean {
        ensureInitialized()
        return engine.maturityFor() == ProfileMaturity.PERSONALIZED
    }

    suspend fun hasEnoughDataForCandidateGeneration(): Boolean = withContext(piperDispatcher) {
        ensureInitialized()
        engine.hasEnoughDataForCandidateGeneration()
    }

    suspend fun selectQueueSuggestionTrackIds(
        seed: MediaItem? = null,
        excludeTrackIds: Set<String> = emptySet(),
        limit: Int = 1
    ): List<String> = withContext(piperDispatcher) {
        ensureInitialized()
        engine.selectQueueSuggestionTrackIds(
            seedTrack = seed?.toPiperTrack(),
            excludeTrackIds = excludeTrackIds,
            limit = limit
        )
    }

    suspend fun buildHomeCandidatePlan(
        maxArtists: Int = 6,
        maxQueries: Int = 4,
        maxRediscover: Int = 8
    ): PiperHomeCandidatePlan = withContext(piperDispatcher) {
        ensureInitialized()
        engine.buildHomeCandidatePlan(
            maxArtists = maxArtists,
            maxQueries = maxQueries,
            maxRediscover = maxRediscover
        )
    }

    suspend fun buildHomeAlbumCandidatePlan(
        maxArtists: Int = 5,
        maxQueries: Int = 4
    ): PiperAlbumCandidatePlan = withContext(piperDispatcher) {
        ensureInitialized()
        engine.buildHomeAlbumCandidatePlan(
            maxArtists = maxArtists,
            maxQueries = maxQueries
        )
    }

    suspend fun buildHomeArtistCandidatePlan(
        maxArtists: Int = 5,
        maxQueries: Int = 4
    ): PiperArtistCandidatePlan = withContext(piperDispatcher) {
        ensureInitialized()
        engine.buildHomeArtistCandidatePlan(
            maxArtists = maxArtists,
            maxQueries = maxQueries
        )
    }

    suspend fun buildRadioCandidatePlan(
        seed: MediaItem,
        maxArtists: Int = 4,
        maxQueries: Int = 2,
        maxProfileTracks: Int = 12
    ): PiperRadioCandidatePlan = withContext(piperDispatcher) {
        ensureInitialized()
        engine.buildRadioCandidatePlan(
            seedTrack = seed.toPiperTrack(),
            maxArtists = maxArtists,
            maxQueries = maxQueries,
            maxProfileTracks = maxProfileTracks
        )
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

        val seeds = buildMap {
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
            delay(SAVE_DEBOUNCE_MS.milliseconds)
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

        val explicitAlbumId = extras?.getString("albumId")?.trim()?.takeIf { it.isNotEmpty() }
        val albumId = explicitAlbumId ?: songAlbumIdBySongId[mediaId]
        val albumTitle = mediaMetadata.albumTitle?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: albumId?.let { albumTitlesById[it] }
        val genreTag = mediaMetadata.genre?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val explicitLanguage = extras?.getString("language")?.trim()?.takeIf { it.isNotEmpty() }
        val explicitYear = extras?.getInt("releaseYear", 0)?.takeIf { it in 1900..2100 }
        val resolvedYear = explicitYear
            ?: songMetadataCache[mediaId]?.releaseYear
            ?: albumId?.let { albumYearsById[it] }
        val resolvedGenres = buildSet {
            genreTag?.let(::add)
            addAll(resolveCachedTags(mediaId, resolvedArtists.map { it.name }))
        }
        val durationMs = explicitDurationMs?.takeIf { it > 0L }
            ?: parseDurationTextMs(extras?.getString("durationText"))

        return PiperTrack(
            id = mediaId,
            title = mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() } ?: mediaId,
            artists = resolvedArtists,
            album = albumTitle?.let { PiperAlbum(id = albumId, title = it) }
                ?: albumId?.let { PiperAlbum(id = it, title = it) },
            genres = resolvedGenres,
            releaseYear = resolvedYear,
            language = explicitLanguage,
            durationMs = durationMs
        )
    }

    fun Song.toPiperTrack(): PiperTrack {
        val mappedAlbumId = songAlbumIdBySongId[id]
        val mappedAlbumTitle = mappedAlbumId?.let { albumTitlesById[it] }
        val resolvedYear = songMetadataCache[id]?.releaseYear
            ?: mappedAlbumId?.let { albumYearsById[it] }
        val parsedArtists = PiperArtist.parseList(artistsText)
        val resolvedGenres = resolveCachedTags(id, parsedArtists.map { it.name })
        return PiperTrack.fromMetadata(
            id = id,
            title = title,
            artistsText = artistsText,
            albumId = mappedAlbumId,
            albumTitle = mappedAlbumTitle,
            durationMs = parseDurationTextMs(durationText),
            genres = resolvedGenres,
            releaseYear = resolvedYear
        )
    }

    private fun Innertube.SongItem.toPiperTrack(): PiperTrack {
        val artistList = authors?.mapNotNull { author ->
            val name = author.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            PiperArtist(id = author.endpoint?.browseId, name = name)
        }.orEmpty()
        val albumId = album?.endpoint?.browseId?.trim()?.takeIf { it.isNotEmpty() }
            ?: songAlbumIdBySongId[key]
        val albumTitle = album?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: albumId?.let { albumTitlesById[it] }
        val albumObj = albumTitle?.let { PiperAlbum(id = albumId, title = it) }
            ?: albumId?.let { PiperAlbum(id = it, title = it) }
        val resolvedYear = songMetadataCache[key]?.releaseYear
            ?: albumId?.let { albumYearsById[it] }
        val resolvedGenres = resolveCachedTags(key, artistList.map { it.name })
        return PiperTrack(
            id = key,
            title = info?.name?.takeIf { it.isNotBlank() } ?: key,
            artists = artistList,
            album = albumObj,
            genres = resolvedGenres,
            releaseYear = resolvedYear,
            durationMs = parseDurationTextMs(durationText)
        )
    }

    private suspend fun seedAlbumMetadataFromDatabase() {
        val albums = db.getAllAlbums()
        for (album in albums) {
            val id = album.id.trim()
            if (id.isEmpty()) continue
            album.title?.trim()?.takeIf { it.isNotEmpty() }?.let { albumTitlesById[id] = it }
            parseValidYear(album.year)?.let { albumYearsById[id] = it }
        }
        val maps = db.getAllSongAlbumMaps()
        for (map in maps) {
            if (map.songId.isNotBlank() && map.albumId.isNotBlank()) {
                songAlbumIdBySongId[map.songId] = map.albumId
            }
        }
    }

    private fun scheduleInitialProfileEnrichment() {
        val summary = engine.summarizeProfile(limit = 10)
        val snapshot = engine.snapshot()

        summary.topArtists
            .asSequence()
            .map { it.name }
            .filter { !isArtistTagsFresh(it.trim().lowercase()) }
            .take(6)
            .forEach { enqueueArtistEnrichment(it) }

        summary.topTracks
            .asSequence()
            .mapNotNull { snapshot.tracks[it.key] }
            .filter { !isTrackMetadataFresh(it.trackId) && (it.tags.isEmpty() || it.releaseYear == null) }
            .take(6)
            .forEach { state ->
                val artists = state.artistKeys.mapNotNull { artistKey ->
                    snapshot.artists[artistKey]?.displayName?.let { PiperArtist(name = it) }
                }
                enqueueTrackEnrichment(
                    PiperTrack(
                        id = state.trackId,
                        title = state.title,
                        artists = artists,
                        tags = state.tags,
                        releaseYear = state.releaseYear
                    )
                )
            }
    }

    private fun enqueueTrackEnrichment(track: PiperTrack) {
        val cleanTitle = track.title.trim()
        if (cleanTitle.length < 2 || cleanTitle == track.id || cleanTitle.equals("<unknown>", ignoreCase = true)) {
            return
        }
        if (isTrackMetadataFresh(track.id)) {
            // Still ensure primary artist has cached tags if missing
            val primaryArtist = track.artists.firstOrNull()?.name?.trim().orEmpty()
            if (primaryArtist.isNotEmpty() && !isArtistTagsFresh(primaryArtist.lowercase())) {
                enqueueArtistEnrichment(primaryArtist)
            }
            return
        }
        if (!inFlightSongLookups.add(track.id)) return

        metadataScope.launch {
            try {
                val primaryArtist = track.artists.firstOrNull()?.name?.trim().orEmpty()
                val result = MusicBrainzService.fetchTrackTagsAndYear(
                    songId = track.id,
                    title = cleanTitle,
                    artist = primaryArtist,
                    album = track.album?.title
                ) ?: return@launch

                val now = System.currentTimeMillis()
                val fallbackArtistTags = if (result.tags.isEmpty() && primaryArtist.length >= 2) {
                    val artistKey = primaryArtist.lowercase()
                    val existingArtist = artistTagsCache[artistKey]
                    if (existingArtist != null && isArtistTagsFresh(artistKey)) {
                        existingArtist.tags
                    } else {
                        MusicBrainzService.fetchArtistTags(primaryArtist)?.also { fetched ->
                            artistTagsCache[artistKey] = CachedArtistMetadata(tags = fetched, updatedAtMs = now)
                        }.orEmpty()
                    }
                } else {
                    emptySet()
                }

                for ((name, tags) in result.artistTags) {
                    if (tags.isNotEmpty()) {
                        artistTagsCache[name.trim().lowercase()] = CachedArtistMetadata(tags = tags, updatedAtMs = now)
                    }
                }

                val combinedTags = (result.tags + fallbackArtistTags).take(8).toSet()
                songMetadataCache[track.id] = CachedSongMetadata(
                    tags = combinedTags,
                    releaseYear = result.releaseYear,
                    updatedAtMs = now
                )
                scheduleMetadataCacheSave()

                val mergedTags = track.genres + combinedTags
                val mergedYear = track.releaseYear ?: result.releaseYear
                if (combinedTags.isNotEmpty() || mergedYear != track.releaseYear) {
                    scope.launch {
                        engine.enrichTrackMetadata(
                            track.copy(
                                genres = mergedTags,
                                releaseYear = mergedYear
                            )
                        )
                        scheduleSave()
                    }
                }
            } finally {
                inFlightSongLookups.remove(track.id)
            }
        }
    }

    private fun enqueueArtistEnrichment(artistName: String) {
        val cleanName = artistName.trim()
        val key = cleanName.lowercase()
        if (cleanName.length < 2 || key == "<unknown>" || key == "various artists") return
        if (isArtistTagsFresh(key)) return
        if (!inFlightArtistLookups.add(key)) return

        metadataScope.launch {
            try {
                val tags = MusicBrainzService.fetchArtistTags(cleanName) ?: return@launch
                artistTagsCache[key] = CachedArtistMetadata(
                    tags = tags,
                    updatedAtMs = System.currentTimeMillis()
                )
                scheduleMetadataCacheSave()

                if (tags.isNotEmpty()) {
                    scope.launch {
                        val profile = engine.snapshot()
                        val targetArtistKey = "artist:$key"
                        var updated = false
                        for (trackState in profile.tracks.values) {
                            if (targetArtistKey !in trackState.artistKeys) continue
                            if (trackState.isDisliked) continue
                            val artists = trackState.artistKeys.mapNotNull { k ->
                                profile.artists[k]?.displayName?.let { PiperArtist(name = it) }
                            }
                            engine.enrichTrackMetadata(
                                PiperTrack(
                                    id = trackState.trackId,
                                    title = trackState.title,
                                    artists = artists,
                                    genres = tags
                                )
                            )
                            updated = true
                        }
                        if (updated) {
                            scheduleSave()
                        }
                    }
                }
            } finally {
                inFlightArtistLookups.remove(key)
            }
        }
    }

    private fun resolveCachedTags(songId: String, artistNames: List<String>): Set<String> {
        val songTags = songMetadataCache[songId]?.tags.orEmpty()
        if (artistNames.isEmpty()) return songTags
        val combined = LinkedHashSet<String>(songTags.size + 4)
        combined.addAll(songTags)
        for (name in artistNames) {
            artistTagsCache[name.trim().lowercase()]?.tags?.let { combined.addAll(it) }
        }
        return combined
    }

    private fun isTrackMetadataFresh(songId: String): Boolean {
        val cached = songMetadataCache[songId] ?: return false
        val hasData = cached.tags.isNotEmpty() || cached.releaseYear != null
        val ttl = if (hasData) METADATA_HIT_TTL_MS else METADATA_MISS_TTL_MS
        return (System.currentTimeMillis() - cached.updatedAtMs) < ttl
    }

    private fun isArtistTagsFresh(normalizedArtistKey: String): Boolean {
        val cached = artistTagsCache[normalizedArtistKey] ?: return false
        val ttl = if (cached.tags.isNotEmpty()) METADATA_HIT_TTL_MS else METADATA_MISS_TTL_MS
        return (System.currentTimeMillis() - cached.updatedAtMs) < ttl
    }

    private fun parseValidYear(raw: String?): Int? =
        raw?.trim()?.toIntOrNull()?.takeIf { it in 1900..2100 }

    private fun metadataCacheFile(): File = File(appContext.filesDir, METADATA_CACHE_FILE_NAME)

    private fun loadMetadataCacheFromDisk() {
        val file = metadataCacheFile()
        if (!file.exists()) return
        runCatching {
            val snapshot = metadataJson.decodeFromString(PiperMetadataCacheSnapshot.serializer(), file.readText())
            songMetadataCache.putAll(snapshot.songs)
            artistTagsCache.putAll(snapshot.artists)
        }.onFailure { error ->
            Log.w(TAG, "Ignoring unreadable Piper metadata cache", error)
        }
    }

    private fun scheduleMetadataCacheSave() {
        metadataSaveJob?.cancel()
        metadataSaveJob = metadataScope.launch {
            delay(SAVE_DEBOUNCE_MS.milliseconds)
            saveMetadataCacheToDisk()
        }
    }

    private fun saveMetadataCacheToDisk() {
        runCatching {
            val prunedSongs = if (songMetadataCache.size > MAX_CACHED_SONGS) {
                songMetadataCache.entries
                    .sortedByDescending { it.value.updatedAtMs }
                    .take(MAX_CACHED_SONGS)
                    .associate { it.key to it.value }
            } else {
                songMetadataCache.toMap()
            }
            val prunedArtists = if (artistTagsCache.size > MAX_CACHED_ARTISTS) {
                artistTagsCache.entries
                    .sortedByDescending { it.value.updatedAtMs }
                    .take(MAX_CACHED_ARTISTS)
                    .associate { it.key to it.value }
            } else {
                artistTagsCache.toMap()
            }
            val snapshot = PiperMetadataCacheSnapshot(songs = prunedSongs, artists = prunedArtists)
            val file = metadataCacheFile()
            val temp = File(file.parentFile, "$METADATA_CACHE_FILE_NAME.tmp")
            temp.writeText(metadataJson.encodeToString(PiperMetadataCacheSnapshot.serializer(), snapshot))
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.onFailure { error ->
            Log.w(TAG, "Failed to persist Piper metadata cache", error)
        }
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
