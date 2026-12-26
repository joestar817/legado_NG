package io.legado.app.help.tts

import java.io.File

/**
 * Shared budget for generated listening audio, across books. Keep the files
 * a service may still queue or open until the last service and its producers
 * have stopped. A fresh session cancels eviction based on an old snapshot.
 */
internal class ReadAloudAudioCacheRetention(
    maxBytes: Long = ReadAloudAudioCacheBudget.bytes(ReadAloudAudioCacheBudget.DEFAULT_GIB),
    private val now: () -> Long = System::currentTimeMillis,
) {
    init { require(maxBytes >= 0L) }

    data class TrimResult(val beforeBytes: Long, val afterBytes: Long, val removed: Int, val deferred: Boolean)
    private data class Entry(val file: File, val audioBytes: Long, val lastUsed: Long) {
        val bytes = audioBytes + file.speechMarksFile().length()
    }

    private val gate = Any()
    private val maintenance = Any()
    private var limitBytes = maxBytes
    private var activeSessions = 0
    private var generation = 0L

    fun beginSession() = synchronized(gate) {
        activeSessions++
        generation++
    }

    fun endSession() = synchronized(gate) {
        check(activeSessions > 0)
        activeSessions--
    }

    /** A changed budget invalidates an in-flight maintenance snapshot. */
    fun updateBudget(maxBytes: Long) = synchronized(gate) {
        require(maxBytes >= 0L)
        if (limitBytes != maxBytes) {
            limitBytes = maxBytes
            generation++
        }
    }

    fun usageBytes(root: File): Long = entries(root).sumOf(Entry::bytes)

    /** File mtime is the persistent LRU marker, updated on reuse, not on age alone. */
    fun markUsed(file: File) {
        if (file.isFile) {
            runCatching { file.setLastModified(now()) }
        }
    }

    private val audioName = Regex("[0-9a-f]{16}_[0-9a-f]{16}\\.mp3")
    private val bookName = Regex("[0-9a-f]{32}")

    private fun entries(root: File): List<Entry> {
        val children = root.listFiles().orEmpty()
        // Older flat cache and current work-key directories; never traverse
        // unrelated caches or delete partial writes.
        val files = children.asSequence().flatMap { child ->
            if (child.isDirectory && bookName.matches(child.name))
                child.listFiles().orEmpty().asSequence()
            else sequenceOf(child)
        }
        return files.filter { it.isFile && audioName.matches(it.name) }
            .map { Entry(it, it.length(), it.lastModified()) }.toList()
    }

    fun trimIfIdle(root: File): TrimResult = synchronized(maintenance) outer@{
        val snapshot = synchronized(gate) {
            (generation to limitBytes).takeIf { activeSessions == 0 }
        } ?: return@outer TrimResult(0L, 0L, 0, true)

        val entries = entries(root)
        val before = entries.sumOf { it.bytes }
        var remaining = before
        var removed = 0
        for (entry in entries.sortedWith(compareBy<Entry> { it.lastUsed }.thenBy { it.file.path })) {
            if (remaining <= snapshot.second) break
            synchronized(gate) {
                if (activeSessions != 0 || generation != snapshot.first) {
                    return@outer TrimResult(before, remaining, removed, true)
                }
                if (!entry.file.exists()) {
                    remaining -= entry.bytes
                } else if (entry.file.length() == entry.audioBytes &&
                    entry.file.lastModified() == entry.lastUsed && entry.file.delete()
                ) {
                    val marks = entry.file.speechMarksFile()
                    if (marks.exists()) marks.delete()
                    remaining -= entry.bytes - marks.length()
                    removed++
                }
            }
        }
        TrimResult(before, remaining, removed, false)
    }
}
