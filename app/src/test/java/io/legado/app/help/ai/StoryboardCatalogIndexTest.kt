package io.legado.app.help.ai

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class StoryboardCatalogIndexTest {
    @Test fun catalogOnlyListsTheLatestValidLocalCacheForThisBook() = runBlocking {
        val folder = createTempDirectory("catalog-index").toFile()
        try {
            val index = StoryboardCatalogIndex(17) { folder }
            fun write(key: String, book: String, number: Int, version: Int, time: Long) {
                File(folder, "$key.json").writeText(
                    """{"key":"$key","cacheVersion":$version,"chapterIndex":$number,"generatedAt":$time,
                        "bookUrl":"$book","paragraphs":[{"text":"正文"}],"scenes":[]}"""
                )
            }
            write("1".repeat(32), "other", 1, 17, 1000L)
            write("2".repeat(32), "book", 2, 16, 2L)
            write("3".repeat(32), "book", 3, 17, 3L)
            val newest = "a".repeat(32)
            write(newest, "book", 3, 17, 4L)
            write("4".repeat(32), "book", -1, 17, 5L)
            // 详情无法打开的非标准文件不能盖过有效分镜。
            write("z".repeat(32), "book", 3, 17, 6L)
            write("abcd", "book", 3, 17, 7L)
            val broken = "b".repeat(32)
            File(folder, "$broken.json").writeText("""{"cacheVersion":17,"bookUrl":"book","chapterIndex":4,"key":"$broken","scenes":[""")
            File(folder, "identity").mkdir()
            File(folder, "identity/layer.json").writeText("""{"cacheVersion":17,"chapterIndex":0}""")
            val found = index.cached("book").first()
            assertEquals(setOf(3), found.keys)
            assertEquals(newest, found[3]?.key)
            assertEquals(setOf(1), index.cached("other").first().keys)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun generationTokensAreIsolatedAcrossRequestsAndBooks() = runBlocking {
        val index = StoryboardCatalogIndex(17) { error("generation tracking must not read files") }
        val a = index.started("one", 3)
        val b = index.started("one", 3)
        val other = index.started("two", 7)
        index.finished(a)
        assertEquals(setOf(3), index.generating("one").first())
        index.finished(b)
        assertTrue(index.generating("one").first().isEmpty())
        assertEquals(setOf(7), index.generating("two").first())
        index.finished(other)
    }

    @Test fun openCatalogUpdatesAfterGenerationAndDeletion() = runBlocking {
        val folder = createTempDirectory("catalog-live").toFile()
        try {
            withTimeout(5000) {
                val index = StoryboardCatalogIndex(17) { folder }
                val values = mutableListOf<Map<Int, StoryboardCatalogIndex.CachedChapter>>()
                val job = launch { index.cached("one").take(3).toList(values) }
                while (values.isEmpty()) yield()
                val token = index.started("one", 12)
                val key = "e".repeat(32)
                val file = File(folder, "$key.json")
                file.writeText("""{"bookUrl":"one","cacheVersion":17,"key":"$key","chapterIndex":12}""")
                index.finished(token)
                while (values.size < 2) yield()
                file.delete()
                index.invalidate()
                job.join()
                assertEquals(listOf(emptySet(), setOf(12), emptySet()), values.map { it.keys })
            }
        } finally {
            folder.deleteRecursively()
        }
    }
}
