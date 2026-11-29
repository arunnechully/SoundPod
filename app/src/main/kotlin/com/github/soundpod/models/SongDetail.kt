package com.github.soundpod.models

data class SongDetail(
    val songId: String,
    val title: String? = null,
    val artistsText: String? = null,
    val albumTitle: String? = null,
    val albumId: String? = null,
    val musicDirector: String? = null,
    val primaryArtist: String? = null,
    val isBand: Boolean = false,
    val singer: String? = null,
    val composer: String? = null,
    val lyricist: String? = null,
    val arranger: String? = null,
    val producer: String? = null,
    val conductor: String? = null,
    val creditsSource: CreditsSource = CreditsSource.NONE,
) {
    val bestCreditLine: String?
        get() = if (isBand) {
            primaryArtist?.firstCredit() ?: musicDirector?.firstCredit()
        } else {
            musicDirector?.firstCredit()
                ?: primaryArtist?.firstCredit()
                ?: composer?.firstCredit()
                ?: arranger?.firstCredit()
                ?: conductor?.firstCredit()
        }

    enum class CreditsSource { NONE, CONSENSUS, YOUTUBE_MUSIC, MUSICBRAINZ, INTERNET_SEARCH, TRACK_ARTIST }
}

fun String.firstCredit(): String = split('|').first().trim()

fun String.formattedCredits(): String =
    split('|').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
