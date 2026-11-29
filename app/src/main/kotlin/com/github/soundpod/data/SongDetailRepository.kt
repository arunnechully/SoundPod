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
            val isPermanent = cached.hasSavedResolution ||
                (cached.resolutionVersion >= SongCredits.CURRENT_RESOLUTION_VERSION &&
                    cached.hasMeaningfulCredit() && !cached.isStale)
            val isRecentFallback = cached.resolutionVersion >= SongCredits.CURRENT_RESOLUTION_VERSION &&
                !cached.creditsSource.isNullOrBlank() &&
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
        val (webResult, mbResult, ytAlbumAuthor) = coroutineScope {
            val webDeferred = async {
                InternetSongSearchService.searchBySongId(
                    songId = songId,
                    fallbackTitle = songTitle.ifBlank { null },
                    fallbackAlbum = albumTitle,
                    fallbackArtist = ytTrackArtist,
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
        val mbCredits = mbResult?.credits

        val mergedCredits = InternetSongSearchService.mergeCredits(
            songId = songId,
            title = effectiveTitle.orEmpty(),
            webResult.wikiCredits,
            mbCredits,
            webResult.descCredits,
            webResult.ddgCredits,
        )

        // ── 3. Band vs Solo Artist vs Film/Soundtrack Music Director resolution ──
        val isBand = mbResult?.isBand == true || webResult.isBand
        val isSoundtrack = mbResult?.isSoundtrack == true || webResult.isSoundtrack

        val resolution = resolveDisplayCredit(
            isBand = isBand,
            isSoundtrack = isSoundtrack,
            ytTrackArtist = ytTrackArtist,
            ytAlbumAuthor = ytAlbumAuthor,
            mbArtist = mbResult?.primaryArtist,
            wikiArtist = webResult.wikiArtist,
            wikiDirector = webResult.wikiCredits?.explicitDirector(allowComposer = isSoundtrack),
            mbDirector = mbCredits?.explicitDirector(allowComposer = isSoundtrack),
            descDirector = webResult.descCredits?.explicitDirector(allowComposer = isSoundtrack),
            ddgDirector = webResult.ddgCredits?.explicitDirector(allowComposer = isSoundtrack),
        )

        // ── 4. Always save the resolved metadata to Room DB for future plays ──
        val cleanDirector = resolution.musicDirector?.let { InternetSongSearchService.sanitizeNameFragment(it) }
        val cleanPrimary = resolution.primaryArtist?.let { InternetSongSearchService.sanitizeNameFragment(it) }
        val creditsToSave = SongCredits(
            songId = songId,
            lookupKey = MusicBrainzService.lookupKey(effectiveTitle.orEmpty(), ytTrackArtist.orEmpty()),
            musicDirector = cleanDirector,
            composer = mergedCredits?.composer,
            lyricist = mergedCredits?.lyricist,
            arranger = mergedCredits?.arranger,
            producer = mergedCredits?.producer,
            conductor = mergedCredits?.conductor,
            singer = mergedCredits?.singer ?: ytTrackArtist,
            creditsSource = resolution.source.name,
            primaryArtist = cleanPrimary,
            isBand = isBand,
            resolutionVersion = SongCredits.CURRENT_RESOLUTION_VERSION,
        )
        db.upsert(creditsToSave)

        val albumAuthorToSave = cleanPrimary?.takeIf { isBand }
            ?: cleanDirector
            ?: cleanPrimary
        if (albumId != null && !albumAuthorToSave.isNullOrBlank()) {
            val localAlbum = db.getAlbum(albumId)
            if (localAlbum != null && localAlbum.authorsText.isNullOrBlank()) {
                db.update(localAlbum.copy(authorsText = albumAuthorToSave))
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

    private data class CreditResolution(
        val musicDirector: String?,
        val primaryArtist: String?,
        val source: CreditsSource,
    )

    private fun resolveDisplayCredit(
        isBand: Boolean,
        isSoundtrack: Boolean,
        ytTrackArtist: String?,
        ytAlbumAuthor: String?,
        mbArtist: String?,
        wikiArtist: String?,
        wikiDirector: String?,
        mbDirector: String?,
        descDirector: String?,
        ddgDirector: String?,
    ): CreditResolution {
        // Rule A: Band / Group song (e.g. "Believer" by Imagine Dragons)
        // Always show the band name — never an individual band member or songwriter.
        if (isBand) {
            val bandCandidates = listOfNotNull(
                mbArtist?.let { it to CreditsSource.MUSICBRAINZ },
                wikiArtist?.let { it to CreditsSource.INTERNET_SEARCH },
                ytAlbumAuthor?.let { it to CreditsSource.YOUTUBE_MUSIC },
                ytTrackArtist?.let { it to CreditsSource.TRACK_ARTIST },
            ).filter { it.first.isNotBlank() }

            val distinctNormalized = bandCandidates.map { normalizeName(it.first) }.distinct()
            val winner = if (bandCandidates.size >= 2 && distinctNormalized.size == 1) {
                bandCandidates.first().first to CreditsSource.CONSENSUS
            } else {
                val voted = bandCandidates
                    .groupBy { normalizeName(it.first) }
                    .filterKeys { it.isNotBlank() }
                    .values
                    .maxByOrNull { it.size }
                    ?.firstOrNull()
                voted ?: (ytTrackArtist to CreditsSource.NONE)
            }

            return CreditResolution(
                musicDirector = null,
                primaryArtist = winner.first,
                source = winner.second,
            )
        }

        // Rule B: Explicit Music Director / Soundtrack song (e.g. film songs where YTM shows singer first)
        val onlineDirectorCandidates = listOfNotNull(
            wikiDirector?.let { it to CreditsSource.INTERNET_SEARCH },
            mbDirector?.let { it to CreditsSource.MUSICBRAINZ },
            descDirector?.let { it to CreditsSource.INTERNET_SEARCH },
            ddgDirector?.let { it to CreditsSource.INTERNET_SEARCH },
        ).filter { it.first.isNotBlank() }

        if (isSoundtrack || onlineDirectorCandidates.isNotEmpty()) {
            val allDirectorSources = buildList {
                ytTrackArtist?.takeIf { it.isNotBlank() }?.let { add(it) }
                ytAlbumAuthor?.takeIf { it.isNotBlank() }?.let { add(it) }
                onlineDirectorCandidates.forEach { (name, _) -> add(name) }
            }

            if (allDirectorSources.size >= 2) {
                val distinctNormalized = allDirectorSources.map { normalizeName(it) }.distinct()
                if (distinctNormalized.size == 1 && distinctNormalized.first().isNotBlank()) {
                    val agreed = onlineDirectorCandidates.firstOrNull()?.first
                        ?: ytAlbumAuthor
                        ?: ytTrackArtist
                    return CreditResolution(
                        musicDirector = agreed,
                        primaryArtist = mbArtist ?: wikiArtist ?: ytAlbumAuthor ?: ytTrackArtist,
                        source = CreditsSource.CONSENSUS,
                    )
                }
            }

            if (onlineDirectorCandidates.isNotEmpty()) {
                val winningGroup = onlineDirectorCandidates
                    .groupBy { normalizeName(it.first) }
                    .filterKeys { it.isNotBlank() }
                    .values
                    .maxByOrNull { it.size }
                    ?.firstOrNull()

                if (winningGroup != null) {
                    return CreditResolution(
                        musicDirector = winningGroup.first,
                        primaryArtist = mbArtist ?: wikiArtist ?: ytAlbumAuthor ?: ytTrackArtist,
                        source = winningGroup.second,
                    )
                }
            }
        }

        // Rule C: Solo Artist / Person song (e.g. Ed Sheeran) — keep the recording artist, not co-writers.
        val artistCandidates = listOfNotNull(
            mbArtist?.let { it to CreditsSource.MUSICBRAINZ },
            wikiArtist?.let { it to CreditsSource.INTERNET_SEARCH },
            ytAlbumAuthor?.let { it to CreditsSource.YOUTUBE_MUSIC },
            ytTrackArtist?.let { it to CreditsSource.TRACK_ARTIST },
        ).filter { it.first.isNotBlank() }

        if (artistCandidates.size >= 2) {
            val distinctNormalized = artistCandidates.map { normalizeName(it.first) }.distinct()
            if (distinctNormalized.size == 1 && distinctNormalized.first().isNotBlank()) {
                return CreditResolution(
                    musicDirector = null,
                    primaryArtist = artistCandidates.first().first,
                    source = CreditsSource.CONSENSUS,
                )
            }
        }

        val bestArtist = artistCandidates.firstOrNull()
        return CreditResolution(
            musicDirector = null,
            primaryArtist = bestArtist?.first,
            source = bestArtist?.second ?: CreditsSource.NONE,
        )
    }

    private fun SongCredits.explicitDirector(allowComposer: Boolean): String? {
        val raw = musicDirector
            ?: (if (allowComposer) composer else null)
            ?: conductor
        return raw?.firstCredit()?.takeIf { it.isNotBlank() }
    }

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
        primaryArtist = credits.primaryArtist?.firstCredit(),
        isBand = credits.isBand,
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
            !primaryArtist.isNullOrBlank() ||
            !composer.isNullOrBlank() ||
            !arranger.isNullOrBlank() ||
            !conductor.isNullOrBlank()
}
