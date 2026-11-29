package com.github.soundpod.data

import com.github.innertube.Innertube
import com.github.innertube.requests.albumPage
import com.github.soundpod.db
import com.github.soundpod.models.SongCredits
import com.github.soundpod.models.SongDetail
import com.github.soundpod.models.SongDetail.CreditsSource
import com.github.soundpod.models.firstCredit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

object SongDetailRepository {

    private const val NEGATIVE_CACHE_TTL_MS = 24L * 60 * 60 * 1000 // 1 day for fallback misses

    suspend fun getSongDetail(
        songId: String,
        fallbackTitle: String? = null,
        fallbackArtist: String? = null,
        fallbackAlbum: String? = null,
    ): SongDetail = withContext(Dispatchers.IO) {

        val artistInfoList = db.songArtistInfo(songId)
        val albumInfo = db.songAlbumInfo(songId)
        val song = db.getSong(songId)

        val artistsText: String? = artistInfoList
            .mapNotNull { it.name }
            .takeIf { it.isNotEmpty() }
            ?.joinToString(" & ")
            ?: song?.artistsText
            ?: fallbackArtist

        val albumId = albumInfo?.id
        val albumTitle = albumInfo?.name ?: fallbackAlbum
        val songTitle = song?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle.orEmpty()
        val ytTrackArtist = artistsText?.firstCredit()?.takeIf { it.isNotBlank() }

        // ── 1. Check saved local metadata first (no web or YTM calls needed) ──
        val cached = db.getSongCredits(songId)
        if (cached != null) {
            val isPermanent = cached.hasSavedResolution || (cached.hasMeaningfulCredit() && !cached.isStale)
            val isRecentFallback = !cached.creditsSource.isNullOrBlank() &&
                ((System.currentTimeMillis() - cached.fetchedAt) < NEGATIVE_CACHE_TTL_MS)

            if (isPermanent || isRecentFallback) {
                val savedSource = cached.creditsSource
                    ?.let { name -> runCatching { CreditsSource.valueOf(name) }.getOrNull() }
                    ?: CreditsSource.INTERNET_SEARCH
                return@withContext buildDetailFromCredits(
                    songId = songId,
                    title = songTitle.ifBlank { null },
                    artistsText = artistsText,
                    albumTitle = albumTitle,
                    albumId = albumId,
                    credits = cached,
                    source = savedSource,
                )
            }
        }

        // ── 2. Gather details from all sources first (Web, MusicBrainz, YTM) ──
        val (webResult, mbCredits, ytAlbumAuthor) = coroutineScope {
            val webDeferred = async {
                InternetSongSearchService.searchBySongId(
                    songId = songId,
                    fallbackTitle = songTitle.ifBlank { null },
                    fallbackAlbum = albumTitle,
                )
            }
            val mbDeferred = async {
                MusicBrainzService.fetchCredits(
                    songId = songId,
                    title = songTitle,
                    artist = ytTrackArtist.orEmpty(),
                    album = albumTitle,
                )
            }
            val ytmDeferred = async {
                albumId?.let { resolveYtMusicDirector(it) }
            }
            Triple(webDeferred.await(), mbDeferred.await(), ytmDeferred.await())
        }

        val effectiveTitle = webResult.resolvedTitle ?: songTitle.ifBlank { null }
        val effectiveAlbum = albumTitle ?: webResult.resolvedAlbum

        // Merge rich credits (singer, composer, lyricist, arranger, producer, conductor)
        val mergedCredits = InternetSongSearchService.mergeCredits(
            songId = songId,
            title = effectiveTitle.orEmpty(),
            webResult.wikiCredits,
            mbCredits,
            webResult.descCredits,
            webResult.ddgCredits,
        )

        // ── 3. Consensus algorithm: check if "Music by" / artist is same everywhere ──
        val resolution = resolveMusicDirector(
            ytTrackArtist = ytTrackArtist,
            ytAlbumAuthor = ytAlbumAuthor,
            wikiDirector = webResult.wikiCredits?.bestDirectorOrComposer(),
            mbDirector = mbCredits?.bestDirectorOrComposer(),
            descDirector = webResult.descCredits?.bestDirectorOrComposer(),
            ddgDirector = webResult.ddgCredits?.bestDirectorOrComposer(),
        )

        // ── 4. Always save the resolved metadata to Room DB for future plays ──
        val creditsToSave = SongCredits(
            songId = songId,
            lookupKey = MusicBrainzService.lookupKey(effectiveTitle.orEmpty(), ytTrackArtist.orEmpty()),
            musicDirector = resolution.musicDirector,
            composer = mergedCredits?.composer,
            lyricist = mergedCredits?.lyricist,
            arranger = mergedCredits?.arranger,
            producer = mergedCredits?.producer,
            conductor = mergedCredits?.conductor,
            singer = mergedCredits?.singer ?: ytTrackArtist,
            creditsSource = resolution.source.name,
        )
        db.upsert(creditsToSave)

        // Also persist album authorsText locally if album exists and was empty
        if (albumId != null && !resolution.musicDirector.isNullOrBlank()) {
            val localAlbum = db.getAlbum(albumId)
            if (localAlbum != null && localAlbum.authorsText.isNullOrBlank()) {
                db.update(localAlbum.copy(authorsText = resolution.musicDirector))
            }
        }

        buildDetailFromCredits(
            songId = songId,
            title = effectiveTitle,
            artistsText = artistsText,
            albumTitle = effectiveAlbum,
            albumId = albumId,
            credits = creditsToSave,
            source = resolution.source,
        )
    }

    private data class DirectorResolution(
        val musicDirector: String?,
        val source: CreditsSource,
    )

    /**
     * Checks if the "Music by" / artist name is the same everywhere across local/YTM
     * and online sources. If it differs, selects the verified music director from the
     * online search sources by consensus vote / source authority.
     */
    private fun resolveMusicDirector(
        ytTrackArtist: String?,
        ytAlbumAuthor: String?,
        wikiDirector: String?,
        mbDirector: String?,
        descDirector: String?,
        ddgDirector: String?,
    ): DirectorResolution {
        val onlineCandidates = listOfNotNull(
            wikiDirector?.let { it to CreditsSource.INTERNET_SEARCH },
            mbDirector?.let { it to CreditsSource.MUSICBRAINZ },
            descDirector?.let { it to CreditsSource.INTERNET_SEARCH },
            ddgDirector?.let { it to CreditsSource.INTERNET_SEARCH },
        )

        val allSources = buildList {
            ytTrackArtist?.takeIf { it.isNotBlank() }?.let { add(it) }
            ytAlbumAuthor?.takeIf { it.isNotBlank() }?.let { add(it) }
            onlineCandidates.forEach { (name, _) ->
                if (name.isNotBlank()) add(name)
            }
        }

        // Case 1: "Music by" / artist name is the same everywhere across all available sources
        if (allSources.size >= 2) {
            val distinctNormalized = allSources.map { normalizeName(it) }.distinct()
            if (distinctNormalized.size == 1 && distinctNormalized.first().isNotBlank()) {
                val agreedName = onlineCandidates.firstOrNull()?.first
                    ?: ytAlbumAuthor
                    ?: ytTrackArtist
                return DirectorResolution(
                    musicDirector = agreedName,
                    source = CreditsSource.CONSENSUS,
                )
            }
        }

        // Case 2: Sources differ (e.g., YTM shows singer first) -> rely on online search data
        if (onlineCandidates.isNotEmpty()) {
            val groupedByNormalized = onlineCandidates.groupBy { normalizeName(it.first) }
                .filterKeys { it.isNotBlank() }

            // Prefer the online candidate that appears across the most online sources;
            // tie-breaker respects authority order (Wikipedia -> MusicBrainz -> YT Desc -> DDG)
            val winningGroup = groupedByNormalized.values
                .maxByOrNull { it.size }
                ?.firstOrNull()

            if (winningGroup != null) {
                return DirectorResolution(
                    musicDirector = winningGroup.first,
                    source = winningGroup.second,
                )
            }
        }

        // Case 3: No online "Music by" found -> fallback to YTM album author, then track artist
        if (!ytAlbumAuthor.isNullOrBlank()) {
            return DirectorResolution(
                musicDirector = ytAlbumAuthor,
                source = CreditsSource.YOUTUBE_MUSIC,
            )
        }

        if (!ytTrackArtist.isNullOrBlank()) {
            return DirectorResolution(
                musicDirector = ytTrackArtist,
                source = CreditsSource.TRACK_ARTIST,
            )
        }

        return DirectorResolution(
            musicDirector = null,
            source = CreditsSource.NONE,
        )
    }

    private fun SongCredits.bestDirectorOrComposer(): String? =
        (musicDirector ?: composer ?: arranger ?: conductor)
            ?.firstCredit()
            ?.takeIf { it.isNotBlank() }

    private fun normalizeName(name: String): String =
        name.lowercase()
            .replace(Regex("[\\s\\-–—]+topic$"), "")
            .replace(Regex("[^a-z0-9]"), "")

    private suspend fun resolveYtMusicDirector(albumId: String): String? =
        withContext(Dispatchers.IO) {
            val localAlbum = db.getAlbum(albumId)
            val cachedText = localAlbum?.authorsText
            if (!cachedText.isNullOrBlank()) return@withContext cachedText.firstCredit()

            runCatching {
                val page = Innertube.albumPage(albumId)?.getOrNull() ?: return@runCatching null
                val authors = page.authors?.mapNotNull { it.name }?.takeIf { it.isNotEmpty() }
                    ?: return@runCatching null
                val joined = authors.joinToString(" & ")
                localAlbum?.let { db.update(it.copy(authorsText = joined)) }
                authors.first()
            }.getOrNull()
        }

    private fun buildDetailFromCredits(
        songId: String,
        title: String?,
        artistsText: String?,
        albumTitle: String?,
        albumId: String?,
        credits: SongCredits,
        source: CreditsSource,
    ) = SongDetail(
        songId = songId,
        title = title,
        artistsText = artistsText,
        albumTitle = albumTitle,
        albumId = albumId,
        musicDirector = credits.musicDirector?.firstCredit(),
        singer = credits.singer?.firstCredit(),
        composer = credits.composer?.firstCredit(),
        lyricist = credits.lyricist?.firstCredit(),
        arranger = credits.arranger?.firstCredit(),
        producer = credits.producer?.firstCredit(),
        conductor = credits.conductor?.firstCredit(),
        creditsSource = source,
    )

    private fun SongCredits.hasMeaningfulCredit(): Boolean =
        !musicDirector.isNullOrBlank() ||
            !composer.isNullOrBlank() ||
            !arranger.isNullOrBlank() ||
            !conductor.isNullOrBlank()
}
