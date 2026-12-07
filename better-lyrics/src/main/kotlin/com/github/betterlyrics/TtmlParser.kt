package com.github.betterlyrics

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import kotlin.math.roundToLong

object TtmlParser {

    private val whitespaceRegex = Regex("\\s+")

    fun looksLikeTtml(raw: String): Boolean {
        val trimmed = raw.trimStart()
        return trimmed.startsWith("<tt", ignoreCase = true) ||
            (trimmed.startsWith("<?xml", ignoreCase = true) && trimmed.contains("<tt", ignoreCase = true))
    }

    fun parse(ttml: String): ParsedBetterLyrics? {
        if (ttml.isBlank()) return null

        val document = runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                isExpandEntityReferences = false
                runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(ttml.trim())))
        }.getOrNull() ?: return null

        val root = document.documentElement ?: return null
        val language = root.getAttribute("xml:lang").ifBlank { null }
        val timingAttr = root.getAttribute("itunes:timing").ifBlank { null }

        val songwriters = buildList {
            val nodes = document.getElementsByTagName("songwriter")
            for (i in 0 until nodes.length) {
                val text = nodes.item(i)?.textContent?.trim()
                if (!text.isNullOrBlank()) add(text)
            }
        }

        val rawParagraphs = document.getElementsByTagName("p")
        if (rawParagraphs.length == 0) return null

        val parsedLines = mutableListOf<BetterLyricLine>()
        var hasWordTiming = false

        for (i in 0 until rawParagraphs.length) {
            val pElement = rawParagraphs.item(i) as? Element ?: continue
            val parentDiv = pElement.parentNode as? Element
            val songPart = parentDiv
                ?.takeIf { it.tagName.equals("div", ignoreCase = true) }
                ?.getAttribute("itunes:songPart")
                ?.ifBlank { null }
            val agent = pElement.getAttribute("ttm:agent")
                .ifBlank { pElement.getAttribute("agent") }
                .ifBlank { null }

            val pBeginMs = parseTimestampMs(pElement.getAttribute("begin"))
            val pEndMs = parseTimestampMs(pElement.getAttribute("end"))

            val state = ParagraphExtractState()

            extractParagraphContent(
                node = pElement,
                isBackgroundContext = false,
                state = state
            )

            val mainWords = state.mainWords
            val bgWords = state.bgWords
            val mainText = state.mainText.toString().replace(whitespaceRegex, " ").trim()
            val bgText = state.bgText.toString().replace(whitespaceRegex, " ").trim().ifBlank { null }

            if (mainText.isEmpty() && bgText == null) continue

            val effectiveText = mainText.ifEmpty { bgText.orEmpty() }
            val startMs = pBeginMs
                ?: mainWords.firstOrNull()?.startTimeMs
                ?: bgWords.firstOrNull()?.startTimeMs
                ?: 0L
            val endMs = pEndMs
                ?: mainWords.lastOrNull()?.endTimeMs
                ?: bgWords.lastOrNull()?.endTimeMs
                ?: startMs

            if (mainWords.isNotEmpty() || bgWords.isNotEmpty()) {
                hasWordTiming = true
            }

            parsedLines += BetterLyricLine(
                text = effectiveText,
                startTimeMs = startMs,
                endTimeMs = endMs.coerceAtLeast(startMs),
                words = if (mainWords.isNotEmpty()) mainWords else bgWords,
                backgroundText = if (mainText.isNotEmpty()) bgText else null,
                agent = agent,
                songPart = songPart
            )
        }

        if (parsedLines.isEmpty()) return null

        val sorted = parsedLines.sortedBy { it.startTimeMs }
        val normalized = sorted.mapIndexed { index, line ->
            val nextStart = sorted.getOrNull(index + 1)?.startTimeMs
            val fixedEnd = when {
                line.endTimeMs > line.startTimeMs -> line.endTimeMs
                nextStart != null && nextStart > line.startTimeMs -> nextStart
                else -> line.startTimeMs + 5_000L
            }
            if (fixedEnd == line.endTimeMs) line else line.copy(endTimeMs = fixedEnd)
        }

        val hasLineTiming = normalized.any { it.startTimeMs > 0L || it.endTimeMs > 0L }
        val syncType = when {
            timingAttr.equals("None", ignoreCase = true) || !hasLineTiming -> SyncType.UNSYNCED
            hasWordTiming && (timingAttr.equals("Word", ignoreCase = true) || normalized.any { it.words.size > 1 }) -> SyncType.WORD
            else -> SyncType.LINE
        }

        return ParsedBetterLyrics(
            lines = normalized,
            syncType = syncType,
            language = language,
            songwriters = songwriters
        )
    }

    private class ParagraphExtractState {
        val mainWords = mutableListOf<BetterLyricWord>()
        val bgWords = mutableListOf<BetterLyricWord>()
        val mainText = StringBuilder()
        val bgText = StringBuilder()
        var pendingMainSpace = false
        var pendingBgSpace = false

        fun markSpace(isBg: Boolean) {
            if (isBg) {
                if (bgWords.isNotEmpty()) pendingBgSpace = true
            } else {
                if (mainWords.isNotEmpty()) pendingMainSpace = true
            }
        }

        fun appendWord(word: BetterLyricWord, isBg: Boolean, endsWithSpace: Boolean) {
            val words = if (isBg) bgWords else mainWords
            val pending = if (isBg) pendingBgSpace else pendingMainSpace
            if (pending && words.isNotEmpty()) {
                val lastIdx = words.lastIndex
                words[lastIdx] = words[lastIdx].copy(hasTrailingSpace = true)
            }
            words += word
            if (isBg) {
                pendingBgSpace = endsWithSpace
            } else {
                pendingMainSpace = endsWithSpace
            }
        }
    }

    private fun extractParagraphContent(
        node: Element,
        isBackgroundContext: Boolean,
        state: ParagraphExtractState
    ) {
        val children = node.childNodes
        for (idx in 0 until children.length) {
            val child = children.item(idx)
            when (child.nodeType) {
                Node.TEXT_NODE -> {
                    val raw = child.textContent ?: continue
                    val normalized = raw.replace(whitespaceRegex, " ")
                    if (normalized.isEmpty()) continue
                    val targetBuilder = if (isBackgroundContext) state.bgText else state.mainText
                    if (normalized == " ") {
                        if (targetBuilder.isNotEmpty() && targetBuilder.last() != ' ') {
                            targetBuilder.append(' ')
                        }
                        state.markSpace(isBackgroundContext)
                    } else {
                        if (normalized.startsWith(" ")) state.markSpace(isBackgroundContext)
                        targetBuilder.append(normalized)
                        if (normalized.endsWith(" ")) state.markSpace(isBackgroundContext)
                    }
                }

                Node.ELEMENT_NODE -> {
                    val el = child as Element
                    when {
                        el.tagName.equals("br", ignoreCase = true) -> {
                            val targetBuilder = if (isBackgroundContext) state.bgText else state.mainText
                            if (targetBuilder.isNotEmpty() && targetBuilder.last() != ' ') {
                                targetBuilder.append(' ')
                            }
                            state.markSpace(isBackgroundContext)
                        }

                        el.tagName.equals("span", ignoreCase = true) -> {
                            val role = el.getAttribute("ttm:role").ifBlank { el.getAttribute("role") }
                            val childBg = isBackgroundContext || role.equals("x-bg", ignoreCase = true)

                            // Nested spans (for example x-bg wrapper containing timed word spans)
                            val hasChildSpans = (0 until el.childNodes.length).any { childIdx ->
                                val childNode = el.childNodes.item(childIdx)
                                childNode.nodeType == Node.ELEMENT_NODE &&
                                    (childNode as Element).tagName.equals("span", ignoreCase = true)
                            }
                            if (hasChildSpans) {
                                extractParagraphContent(
                                    node = el,
                                    isBackgroundContext = childBg,
                                    state = state
                                )
                            } else {
                                val spanText = (el.textContent ?: "").replace(whitespaceRegex, " ")
                                val trimmedSpanText = spanText.trim()
                                val targetBuilder = if (childBg) state.bgText else state.mainText

                                if (trimmedSpanText.isNotEmpty()) {
                                    if (spanText.startsWith(" ")) {
                                        if (targetBuilder.isNotEmpty() && targetBuilder.last() != ' ') {
                                            targetBuilder.append(' ')
                                        }
                                        state.markSpace(childBg)
                                    }
                                    targetBuilder.append(trimmedSpanText)
                                    val endsWithSpace = spanText.endsWith(" ")
                                    if (endsWithSpace) {
                                        targetBuilder.append(' ')
                                    }

                                    val beginMs = parseTimestampMs(el.getAttribute("begin"))
                                    val endMs = parseTimestampMs(el.getAttribute("end"))
                                    if (beginMs != null) {
                                        state.appendWord(
                                            word = BetterLyricWord(
                                                text = trimmedSpanText,
                                                startTimeMs = beginMs,
                                                endTimeMs = (endMs ?: beginMs).coerceAtLeast(beginMs),
                                                hasTrailingSpace = false,
                                                isBackground = childBg
                                            ),
                                            isBg = childBg,
                                            endsWithSpace = endsWithSpace
                                        )
                                    }
                                }
                            }
                        }

                        else -> {
                            extractParagraphContent(
                                node = el,
                                isBackgroundContext = isBackgroundContext,
                                state = state
                            )
                        }
                    }
                }
            }
        }
    }

    internal fun parseTimestampMs(raw: String?): Long? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null

        if (value.endsWith("ms", ignoreCase = true)) {
            return value.dropLast(2).toDoubleOrNull()?.roundToLong()
        }
        if (value.endsWith("s", ignoreCase = true)) {
            return value.dropLast(1).toDoubleOrNull()?.let { (it * 1000.0).roundToLong() }
        }

        val parts = value.split(":")
        return when (parts.size) {
            1 -> parts[0].toDoubleOrNull()?.let { (it * 1000.0).roundToLong() }
            2 -> {
                val mins = parts[0].toLongOrNull() ?: return null
                val secs = parts[1].toDoubleOrNull() ?: return null
                (mins * 60_000L) + (secs * 1000.0).roundToLong()
            }
            3 -> {
                val hours = parts[0].toLongOrNull() ?: return null
                val mins = parts[1].toLongOrNull() ?: return null
                val secs = parts[2].toDoubleOrNull() ?: return null
                (hours * 3_600_000L) + (mins * 60_000L) + (secs * 1000.0).roundToLong()
            }
            else -> null
        }
    }
}
