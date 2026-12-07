package com.github.betterlyrics

enum class SyncType {
    WORD,
    LINE,
    UNSYNCED
}

enum class LyricsFormat {
    TTML,
    LRC,
    PLAIN
}

data class BetterLyricWord(
    val text: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val hasTrailingSpace: Boolean = false,
    val isBackground: Boolean = false
)

data class BetterLyricLine(
    val text: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val words: List<BetterLyricWord> = emptyList(),
    val backgroundText: String? = null,
    val agent: String? = null,
    val songPart: String? = null
)

data class ParsedBetterLyrics(
    val lines: List<BetterLyricLine>,
    val syncType: SyncType,
    val language: String? = null,
    val songwriters: List<String> = emptyList()
) {
    fun toPlainText(): String =
        lines.mapNotNull { line ->
            line.text.trim().takeIf { it.isNotEmpty() }
        }.joinToString("\n")
}

data class BetterLyricsResult(
    val rawLyrics: String,
    val format: LyricsFormat,
    val source: String,
    val parsed: ParsedBetterLyrics
)
