package com.github.piper

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

/** One durable, ordered record of something Piper observed. [seq] is strictly increasing. */
@Serializable
data class PiperJournalEntry(
    val seq: Long,
    val event: PiperEvent
)

/**
 * Piper's own append-only history. Every event is recorded as it happens and entries are never
 * rewritten, so the engine can rebuild its profile after a crash and look back over past
 * behaviour (see [PiperSelfTuner]).
 */
interface PiperJournal {
    /** Sequence number of the newest entry, or 0 when the journal is empty. */
    val lastSeq: Long

    /** Appends [event] and returns its sequence number. */
    fun append(event: PiperEvent): Long

    /** Entries with `seq > seq`, oldest first. */
    fun readAfter(seq: Long): List<PiperJournalEntry>

    /** The newest [limit] entries, oldest first. */
    fun readRecent(limit: Int): List<PiperJournalEntry>

    /**
     * Discards the current history and adopts [entries] (original sequence numbers preserved).
     * Used when restoring a backup; empty [entries] clears the history and restarts at seq 0.
     */
    fun replaceAll(entries: List<PiperJournalEntry>)
}

/**
 * JSON-lines journal split into fixed-size segment files (`journal-<firstSeq>.jsonl`).
 *
 * Writes only ever append to the newest segment. Retention drops whole old segments instead of
 * compacting, so no file is ever rewritten. Lines torn by a crash are skipped on read.
 */
class FilePiperJournal(
    private val directory: File,
    private val entriesPerSegment: Int = 1_000,
    private val maxSegments: Int = 100
) : PiperJournal {

    private val lock = Any()
    private var currentSegment: File? = null
    private var currentSegmentCount = 0
    private var seq = 0L

    init {
        require(entriesPerSegment > 0 && maxSegments > 0) { "Segment limits must be positive" }
        directory.mkdirs()
        val newest = segments().lastOrNull()
        if (newest != null) {
            terminateTornLine(newest)
            val entries = readSegment(newest)
            currentSegment = newest
            currentSegmentCount = entries.size
            seq = entries.lastOrNull()?.seq
                ?: (segmentFirstSeq(newest) - 1L).coerceAtLeast(0L)
        }
    }

    override val lastSeq: Long
        get() = synchronized(lock) { seq }

    override fun append(event: PiperEvent): Long = synchronized(lock) {
        val next = seq + 1L
        var target = currentSegment
        if (target == null || currentSegmentCount >= entriesPerSegment) {
            target = File(directory, segmentName(next))
            currentSegment = target
            currentSegmentCount = 0
        }
        val line = json.encodeToString(PiperJournalEntry.serializer(), PiperJournalEntry(next, event)) + "\n"
        FileOutputStream(target, true).use { out ->
            out.write(line.toByteArray(Charsets.UTF_8))
            out.flush()
            runCatching { out.fd.sync() }
        }
        seq = next
        currentSegmentCount++
        if (currentSegmentCount == 1) dropOldSegments()
        next
    }

    override fun readAfter(seq: Long): List<PiperJournalEntry> = synchronized(lock) {
        val all = segments()
        // Skip whole segments that end before `seq`: a segment's successor starts after its last entry.
        val start = all.indexOfLast { segmentFirstSeq(it) <= seq + 1L }.coerceAtLeast(0)
        all.drop(start).flatMap { readSegment(it) }.filter { it.seq > seq }
    }

    override fun readRecent(limit: Int): List<PiperJournalEntry> = synchronized(lock) {
        if (limit <= 0) return emptyList()
        val collected = ArrayDeque<PiperJournalEntry>()
        var remaining = limit
        for (segment in segments().asReversed()) {
            val entries = readSegment(segment)
            val take = entries.takeLast(remaining)
            take.asReversed().forEach { collected.addFirst(it) }
            remaining -= take.size
            if (remaining <= 0) break
        }
        collected.toList()
    }

    override fun replaceAll(entries: List<PiperJournalEntry>) = synchronized(lock) {
        val clean = entries.sortedBy { it.seq }.distinctBy { it.seq }
            .takeLast(entriesPerSegment * maxSegments)
        segments().forEach { runCatching { it.delete() } }
        currentSegment = null
        currentSegmentCount = 0
        seq = clean.lastOrNull()?.seq ?: 0L
        for (chunk in clean.chunked(entriesPerSegment)) {
            val file = File(directory, segmentName(chunk.first().seq))
            file.writeText(
                chunk.joinToString(separator = "", postfix = "") {
                    json.encodeToString(PiperJournalEntry.serializer(), it) + "\n"
                },
                Charsets.UTF_8
            )
            currentSegment = file
            currentSegmentCount = chunk.size
        }
    }

    private fun dropOldSegments() {
        val all = segments()
        if (all.size <= maxSegments) return
        all.take(all.size - maxSegments).forEach { runCatching { it.delete() } }
    }

    private fun segments(): List<File> =
        directory.listFiles { f -> f.isFile && SEGMENT_REGEX.matches(f.name) }
            ?.sortedBy { segmentFirstSeq(it) }
            .orEmpty()

    private fun readSegment(file: File): List<PiperJournalEntry> =
        runCatching {
            file.useLines(Charsets.UTF_8) { lines ->
                lines.mapNotNull { line ->
                    if (line.isBlank()) null
                    else runCatching { json.decodeFromString(PiperJournalEntry.serializer(), line) }.getOrNull()
                }.toList()
            }
        }.getOrDefault(emptyList())

    /** A crash mid-write can leave a partial last line; end it so the next append starts cleanly. */
    private fun terminateTornLine(file: File) {
        runCatching {
            if (file.length() == 0L) return
            val lastByte = java.io.RandomAccessFile(file, "r").use { raf ->
                raf.seek(raf.length() - 1L)
                raf.read()
            }
            if (lastByte != '\n'.code) {
                FileOutputStream(file, true).use { it.write('\n'.code) }
            }
        }
    }

    private fun segmentName(firstSeq: Long) = "journal-%012d.jsonl".format(firstSeq)

    private fun segmentFirstSeq(file: File): Long =
        SEGMENT_REGEX.matchEntire(file.name)?.groupValues?.get(1)?.toLongOrNull() ?: 0L

    private companion object {
        val SEGMENT_REGEX = Regex("journal-(\\d{12})\\.jsonl")
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
