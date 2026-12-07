package com.github.betterlyrics

import kotlin.math.roundToLong

object LrcParser {

    private val timeTagRegex = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val enhancedWordRegex = Regex("""<(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?>([^<\r\n]*)""")
    private val offsetRegex = Regex("""^\[offset:([+-]?\d+)]$""", RegexOption.IGNORE_CASE)
    private val metaTagRegex = Regex("""^\[[a-zA-Z]{2,}:.*]$""")

    fun looksLikeLrc(raw: String): Boolean = timeTagRegex.containsMatchIn(raw)

    fun parse(raw: String): ParsedBetterLyrics? {
        if (raw.isBlank()) return null

        val lines = raw.lineSequence().map { it.trim() }.toList()
        var offsetMs = 0L
        val timedLines = mutableListOf<BetterLyricLine>()
        val breakMarkers = mutableListOf<Long>()
        val plainLines = mutableListOf<String>()

        for (line in lines) {
            if (line.isEmpty()) continue

            offsetRegex.matchEntire(line)?.let { match ->
                offsetMs = match.groupValues[1].toLongOrNull() ?: 0L
                continue
            }

            val timeMatches = timeTagRegex.findAll(line).toList()
            if (timeMatches.isEmpty()) {
                if (!metaTagRegex.matches(line)) {
                    plainLines += line
                }
                continue
            }

            val content = line.substring(timeMatches.last().range.last + 1).trim()
            if (content.isEmpty()) {
                for (match in timeMatches) {
                    val markerMs = (parseLrcTime(
                        minutes = match.groupValues[1],
                        seconds = match.groupValues[2],
                        fraction = match.groupValues[3]
                    ) - offsetMs).coerceAtLeast(0L)
                    breakMarkers += markerMs
                }
                continue
            }

            val wordMatches = enhancedWordRegex.findAll(content).toList()
            val cleanText: String
            val parsedWords: List<BetterLyricWord>

            if (wordMatches.isNotEmpty()) {
                val wordTimes = wordMatches.map { match ->
                    val startMs = (parseLrcTime(
                        minutes = match.groupValues[1],
                        seconds = match.groupValues[2],
                        fraction = match.groupValues[3]
                    ) - offsetMs).coerceAtLeast(0L)
                    startMs to match.groupValues[4]
                }
                val rebuilt = StringBuilder()
                parsedWords = wordTimes.mapIndexed { idx, (wordStart, wordRaw) ->
                    val nextStart = wordTimes.getOrNull(idx + 1)?.first ?: (wordStart + 400L)
                    val trimmed = wordRaw.trim()
                    val endsWithSpace = wordRaw.endsWith(" ")
                    if (rebuilt.isNotEmpty() && !rebuilt.endsWith(" ") && wordRaw.startsWith(" ")) {
                        rebuilt.append(' ')
                    }
                    rebuilt.append(trimmed)
                    if (endsWithSpace) rebuilt.append(' ')
                    BetterLyricWord(
                        text = trimmed,
                        startTimeMs = wordStart,
                        endTimeMs = nextStart.coerceAtLeast(wordStart),
                        hasTrailingSpace = endsWithSpace
                    )
                }.filter { it.text.isNotEmpty() }
                cleanText = rebuilt.toString().trim()
            } else {
                parsedWords = emptyList()
                cleanText = content
            }

            if (cleanText.isEmpty()) continue

            for (match in timeMatches) {
                val timestampMs = (parseLrcTime(
                    minutes = match.groupValues[1],
                    seconds = match.groupValues[2],
                    fraction = match.groupValues[3]
                ) - offsetMs).coerceAtLeast(0L)

                timedLines += BetterLyricLine(
                    text = cleanText,
                    startTimeMs = timestampMs,
                    endTimeMs = timestampMs,
                    words = parsedWords
                )
            }
        }

        if (timedLines.isNotEmpty()) {
            val sorted = timedLines.sortedBy { it.startTimeMs }
            val sortedMarkers = breakMarkers.sorted()
            val withEnds = sorted.mapIndexed { index, item ->
                val nextStart = sorted.getOrNull(index + 1)?.startTimeMs
                val markerAfter = sortedMarkers.firstOrNull { marker ->
                    marker > item.startTimeMs && (nextStart == null || marker <= nextStart)
                }
                val endMs = when {
                    markerAfter != null -> markerAfter
                    nextStart != null && nextStart > item.startTimeMs -> nextStart
                    else -> item.words.lastOrNull()?.endTimeMs ?: (item.startTimeMs + 5_000L)
                }
                item.copy(endTimeMs = endMs.coerceAtLeast(item.startTimeMs))
            }
            val syncType = if (withEnds.any { it.words.size > 1 }) SyncType.WORD else SyncType.LINE
            return ParsedBetterLyrics(lines = withEnds, syncType = syncType)
        }

        if (plainLines.isNotEmpty()) {
            return parsePlain(plainLines.joinToString("\n"))
        }

        return null
    }

    fun parsePlain(raw: String): ParsedBetterLyrics? {
        val items = raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { text ->
                BetterLyricLine(
                    text = text,
                    startTimeMs = 0L,
                    endTimeMs = 0L
                )
            }
            .toList()
        if (items.isEmpty()) return null
        return ParsedBetterLyrics(lines = items, syncType = SyncType.UNSYNCED)
    }

    fun parseAny(raw: String): ParsedBetterLyrics? {
        if (raw.isBlank()) return null
        if (TtmlParser.looksLikeTtml(raw)) {
            TtmlParser.parse(raw)?.let { return it }
        }
        if (LrcLibLyricsFileParser.looksLikeLyricsFile(raw)) {
            LrcLibLyricsFileParser.parse(raw)?.let { return it }
        }
        if (looksLikeLrc(raw)) {
            parse(raw)?.let { return it }
        }
        return parsePlain(raw)
    }

    private fun parseLrcTime(minutes: String, seconds: String, fraction: String): Long {
        val mins = minutes.toLongOrNull() ?: 0L
        val secs = seconds.toLongOrNull() ?: 0L
        val millis = when (fraction.length) {
            0 -> 0L
            1 -> (fraction.toLongOrNull() ?: 0L) * 100L
            2 -> (fraction.toLongOrNull() ?: 0L) * 10L
            else -> fraction.take(3).toLongOrNull() ?: 0L
        }
        return (mins * 60_000L) + (secs * 1_000L) + millis
    }
}
