package com.github.soundpod.utils

import com.github.betterlyrics.BetterLyricLine
import com.github.betterlyrics.LrcParser
import com.github.betterlyrics.SyncType

sealed interface LyricsData {
    data class Synced(
        val lines: List<BetterLyricLine>,
        val isWordSynced: Boolean,
        val source: String? = null
    ) : LyricsData

    data class Unsynced(val text: String) : LyricsData
    data object None : LyricsData
}

object LyricsParser {

    fun parse(syncedLyrics: String?, fixedLyrics: String?, source: String? = null): LyricsData {
        if (!syncedLyrics.isNullOrBlank()) {
            val parsed = LrcParser.parseAny(syncedLyrics)
            if (parsed != null && parsed.lines.isNotEmpty()) {
                if (parsed.syncType != SyncType.UNSYNCED) {
                    return LyricsData.Synced(
                        lines = parsed.lines,
                        isWordSynced = parsed.syncType == SyncType.WORD,
                        source = source
                    )
                }
                val plain = parsed.toPlainText()
                if (plain.isNotBlank()) {
                    return LyricsData.Unsynced(plain)
                }
            }
        }

        if (!fixedLyrics.isNullOrBlank()) {
            val maybeSynced = LrcParser.parseAny(fixedLyrics)
            if (maybeSynced != null && maybeSynced.syncType != SyncType.UNSYNCED && maybeSynced.lines.isNotEmpty()) {
                return LyricsData.Synced(
                    lines = maybeSynced.lines,
                    isWordSynced = maybeSynced.syncType == SyncType.WORD,
                    source = source
                )
            }
            return LyricsData.Unsynced(fixedLyrics)
        }

        return LyricsData.None
    }
}
