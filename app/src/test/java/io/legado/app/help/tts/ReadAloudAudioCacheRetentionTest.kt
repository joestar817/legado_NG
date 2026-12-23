package io.legado.app.help.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class ReadAloudAudioCacheRetentionTest {
    private fun audio(directory: File, number: Int, bytes: Int, time: Long): File {
        directory.mkdirs()
        val hash = number.toString(16).padStart(16, '0')
        return File(directory, "${hash}_${hash}.mp3").apply {
            writeBytes(ByteArray(bytes))
            check(setLastModified(time))
        }
    }

    private fun withRoot(block: (File) -> Unit) {
        val root = createTempDirectory("tts-cache-budget-").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }

    @Test fun oldChaptersSurviveWhenBelowBudget() = withRoot { root ->
        val retention = ReadAloudAudioCacheRetention(maxBytes = 100)
        val book = File(root, "a".repeat(32))
        val old = audio(book, 1, 20, 1_000)
        val new = audio(book, 2, 30, 2_000)
        val result = retention.trimIfIdle(root)
        assertEquals(50L, result.beforeBytes)
        assertEquals(50L, result.afterBytes)
        assertEquals(0, result.removed)
        assertTrue(old.exists())
        assertTrue(new.exists())
    }

    @Test fun globalBudgetEvictsLeastRecentlyUsedAcrossBooksAndLegacyFiles() = withRoot { root ->
        val a = File(root, "a".repeat(32))
        val b = File(root, "b".repeat(32))
        val oldest = audio(a, 1, 30, 1_000)
        val legacy = audio(root, 2, 30, 2_000)
        val recent = audio(b, 3, 30, 3_000)
        val latest = audio(a, 4, 30, 4_000)
        val result = ReadAloudAudioCacheRetention(75).trimIfIdle(root)
        assertEquals(120L, result.beforeBytes)
        assertEquals(60L, result.afterBytes)
        assertEquals(2, result.removed)
        assertFalse(oldest.exists())
        assertFalse(legacy.exists())
        assertTrue(recent.exists())
        assertTrue(latest.exists())
    }

    @Test fun reuseRefreshesEvictionOrder() = withRoot { root ->
        val a = File(root, "a".repeat(32))
        val oldButReused = audio(a, 1, 40, 1_000)
        val unused = audio(a, 2, 40, 2_000)
        val retention = ReadAloudAudioCacheRetention(40, now = { 5_000 })
        retention.markUsed(oldButReused)
        assertEquals(5_000L, oldButReused.lastModified())
        retention.trimIfIdle(root)
        assertTrue(oldButReused.exists())
        assertFalse(unused.exists())
    }

    @Test fun overlappingSessionsPreventDeletionUntilAllStop() = withRoot { root ->
        val retention = ReadAloudAudioCacheRetention(0)
        val file = audio(root, 1, 20, 1_000)
        retention.beginSession()
        retention.beginSession()
        assertTrue(retention.trimIfIdle(root).deferred)
        retention.endSession()
        assertTrue(retention.trimIfIdle(root).deferred)
        assertTrue(file.exists())
        retention.endSession()
        val result = retention.trimIfIdle(root)
        assertFalse(result.deferred)
        assertEquals(1, result.removed)
        assertFalse(file.exists())
    }

    @Test fun incompleteAndUnrecognizedFilesAreNotEvicted() = withRoot { root ->
        val book = File(root, "a".repeat(32)).apply { mkdirs() }
        val complete = audio(book, 1, 10, 1_000)
        val part = File(book, complete.name + ".123.part").apply { writeBytes(ByteArray(30)) }
        val unrelated = File(book, "readme.mp3").apply { writeBytes(ByteArray(10)) }
        val outsideCacheName = audio(File(root, "unrelated"), 2, 40, 2_000)
        val result = ReadAloudAudioCacheRetention(0).trimIfIdle(root)
        assertEquals(10L, result.beforeBytes)
        assertFalse(complete.exists())
        assertTrue(part.exists())
        assertTrue(unrelated.exists())
        assertTrue(outsideCacheName.exists())
    }

    @Test fun changedBudgetUsesNewLimitWithoutRecreatingRetention() = withRoot { root ->
        val book = File(root, "a".repeat(32))
        val oldest = audio(book, 1, 30, 1_000)
        val latest = audio(book, 2, 30, 2_000)
        val retention = ReadAloudAudioCacheRetention(100)
        assertEquals(60L, retention.usageBytes(root))
        retention.beginSession()
        retention.updateBudget(30)
        assertTrue(retention.trimIfIdle(root).deferred)
        assertTrue(oldest.exists())
        retention.endSession()
        assertEquals(1, retention.trimIfIdle(root).removed)
        assertFalse(oldest.exists())
        assertTrue(latest.exists())
        assertEquals(30L, retention.usageBytes(root))
        retention.updateBudget(100)
        val added = audio(book, 3, 30, 3_000)
        assertEquals(0, retention.trimIfIdle(root).removed)
        assertTrue(added.exists())
    }

    @Test fun defaultAndCustomBudgetAreBinaryAndBounded() {
        assertEquals(5, ReadAloudAudioCacheBudget.DEFAULT_GIB)
        assertEquals(5L * 1024 * 1024 * 1024, ReadAloudAudioCacheBudget.bytes(5))
        assertEquals(20L * 1024 * 1024 * 1024, ReadAloudAudioCacheBudget.bytes(20))
        assertEquals(5, ReadAloudAudioCacheBudget.normalize(0))
        assertEquals(5, ReadAloudAudioCacheBudget.normalize(Int.MAX_VALUE))
        assertEquals(7, ReadAloudAudioCacheBudget.customValue(" 7 "))
        assertEquals(1024, ReadAloudAudioCacheBudget.customValue("1024"))
        assertEquals(null, ReadAloudAudioCacheBudget.customValue("0"))
        assertEquals(null, ReadAloudAudioCacheBudget.customValue("1025"))
        assertEquals(null, ReadAloudAudioCacheBudget.customValue("2.5"))
        assertEquals(null, ReadAloudAudioCacheBudget.customValue("99999999999999"))
    }
}
