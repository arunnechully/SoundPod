package com.github.betterlyrics

object LrcLibLyricsFileParser {

    fun looksLikeLyricsFile(raw: String): Boolean {
        val trimmed = raw.trimStart()
        return trimmed.startsWith("version:") && trimmed.contains("\nlines:")
    }

    fun parse(raw: String): ParsedBetterLyrics? {
        if (!looksLikeLyricsFile(raw)) return null

        val linesList = raw.lineSequence().toList()
        var inMetadata = false
        var inLines = false
        var inWords = false
        var language: String? = null

        val parsedLines = mutableListOf<BetterLyricLine>()

        var currentLineText: String? = null
        var currentLineStartMs: Long? = null
        var currentLineEndMs: Long? = null
        val currentWords = mutableListOf<RawWordEntry>()

        var currentWordText: String? = null
        var currentWordStartMs: Long? = null
        var currentWordEndMs: Long? = null

        fun flushWord() {
            val text = currentWordText
            val start = currentWordStartMs
            if (text != null && start != null) {
                currentWords += RawWordEntry(
                    rawText = text,
                    startMs = start.coerceAtLeast(0L),
                    endMs = currentWordEndMs?.coerceAtLeast(start)
                )
            }
            currentWordText = null
            currentWordStartMs = null
            currentWordEndMs = null
        }

        fun flushLine() {
            flushWord()
            val text = currentLineText?.trim()
            val start = currentLineStartMs
            if (!text.isNullOrEmpty() && start != null) {
                val safeStart = start.coerceAtLeast(0L)
                val safeEnd = (currentLineEndMs ?: safeStart).coerceAtLeast(safeStart)
                val words = buildWords(currentWords, safeEnd)
                parsedLines += BetterLyricLine(
                    text = text,
                    startTimeMs = safeStart,
                    endTimeMs = safeEnd,
                    words = words
                )
            }
            currentLineText = null
            currentLineStartMs = null
            currentLineEndMs = null
            currentWords.clear()
        }

        for (rawLine in linesList) {
            val line = rawLine.trimEnd('\r')
            if (line.isBlank()) continue

            when {
                line == "metadata:" -> {
                    inMetadata = true
                    inLines = false
                    inWords = false
                }
                line == "lines:" -> {
                    inMetadata = false
                    inLines = true
                    inWords = false
                }
                !line.startsWith(" ") && !line.startsWith("-") -> {
                    if (inLines) flushLine()
                    inMetadata = false
                    inLines = false
                    inWords = false
                }
                inMetadata -> {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("language:")) {
                        language = unquoteYaml(trimmed.substringAfter("language:")).ifBlank { null }
                    }
                }
                inLines -> {
                    when {
                        line.startsWith("- text:") -> {
                            flushLine()
                            inWords = false
                            currentLineText = unquoteYaml(line.substringAfter("- text:"))
                        }
                        line.startsWith("  words:") -> {
                            flushWord()
                            inWords = true
                        }
                        line.startsWith("  - text:") -> {
                            flushWord()
                            inWords = true
                            currentWordText = unquoteYaml(line.substringAfter("  - text:"))
                        }
                        inWords && line.startsWith("    start_ms:") -> {
                            currentWordStartMs = line.substringAfter("start_ms:").trim().toLongOrNull()
                        }
                        inWords && line.startsWith("    end_ms:") -> {
                            currentWordEndMs = line.substringAfter("end_ms:").trim().toLongOrNull()
                        }
                        line.startsWith("  start_ms:") -> {
                            inWords = false
                            currentLineStartMs = line.substringAfter("start_ms:").trim().toLongOrNull()
                        }
                        line.startsWith("  end_ms:") -> {
                            inWords = false
                            currentLineEndMs = line.substringAfter("end_ms:").trim().toLongOrNull()
                        }
                    }
                }
            }
        }
        flushLine()

        if (parsedLines.isEmpty()) return null

        val sorted = parsedLines.sortedBy { it.startTimeMs }
        val normalized = sorted.mapIndexed { index, item ->
            val nextStart = sorted.getOrNull(index + 1)?.startTimeMs
            val fixedEnd = when {
                item.endTimeMs > item.startTimeMs -> item.endTimeMs
                nextStart != null && nextStart > item.startTimeMs -> nextStart
                else -> item.startTimeMs + 4_000L
            }
            if (fixedEnd == item.endTimeMs) item else item.copy(endTimeMs = fixedEnd)
        }

        val hasWords = normalized.any { it.words.size > 1 }
        return ParsedBetterLyrics(
            lines = normalized,
            syncType = if (hasWords) SyncType.WORD else SyncType.LINE,
            language = language
        )
    }

    private data class RawWordEntry(
        val rawText: String,
        val startMs: Long,
        val endMs: Long?
    )

    private fun buildWords(rawWords: List<RawWordEntry>, lineEndMs: Long): List<BetterLyricWord> {
        if (rawWords.isEmpty()) return emptyList()
        val result = mutableListOf<BetterLyricWord>()
        var pendingSpace = false

        rawWords.forEachIndexed { idx, entry ->
            val rawText = entry.rawText
            val trimmed = rawText.trim()
            if (trimmed.isEmpty()) {
                if (result.isNotEmpty()) pendingSpace = true
                return@forEachIndexed
            }

            if ((pendingSpace || rawText.startsWith(" ")) && result.isNotEmpty()) {
                val last = result.lastIndex
                result[last] = result[last].copy(hasTrailingSpace = true)
            }

            val nextStart = rawWords.getOrNull(idx + 1)?.startMs
            val inferredEnd = entry.endMs
                ?: nextStart?.coerceAtLeast(entry.startMs)
                ?: lineEndMs.coerceAtLeast(entry.startMs + 350L)

            result += BetterLyricWord(
                text = trimmed,
                startTimeMs = entry.startMs,
                endTimeMs = inferredEnd.coerceAtLeast(entry.startMs),
                hasTrailingSpace = false
            )
            pendingSpace = rawText.endsWith(" ")
        }
        return result
    }

    private fun unquoteYaml(rawValue: String): String {
        val trimmed = rawValue.trim()
        return when {
            trimmed.length >= 2 && trimmed.startsWith("'") && trimmed.endsWith("'") ->
                trimmed.substring(1, trimmed.length - 1).replace("''", "'")
            trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"") ->
                trimmed.substring(1, trimmed.length - 1)
                    .replace("\\\"", "\"")
                    .replace("\\\\", "\\")
            else -> trimmed
        }
    }
}
