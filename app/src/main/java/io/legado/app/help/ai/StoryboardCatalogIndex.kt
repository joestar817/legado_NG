package io.legado.app.help.ai

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.io.File

private val storyboardKeyPattern = Regex("[0-9a-fA-F]{32}")

internal fun isStoryboardCatalogKey(key: String): Boolean = storyboardKeyPattern.matches(key)

/** 目录只需要章节号，不加载全书正文、角色或片段。文件索引随目录的订阅释放。 */
internal class StoryboardCatalogIndex(
    private val version: Int,
    private val directory: () -> File,
) {
    class Generation(val book: String, val chapter: Int)

    private val running = MutableStateFlow(emptySet<Generation>())
    private val revision = MutableStateFlow(0L)

    fun started(book: String, chapter: Int): Generation =
        Generation(book, chapter).also { job -> running.update { it + job } }

    fun finished(job: Generation) {
        running.update { it - job }
        invalidate()
    }

    fun invalidate() = revision.update { it + 1 }

    fun generating(book: String): Flow<Set<Int>> = running.map { jobs ->
        jobs.filter { it.book == book }.mapTo(mutableSetOf()) { it.chapter }
    }.distinctUntilChanged()

    data class CachedChapter(val index: Int, val key: String, val generatedAt: Long)
    private data class Stamp(val modified: Long, val bytes: Long, val chapter: CachedChapter?)

    fun cached(book: String): Flow<Map<Int, CachedChapter>> = flow {
        val known = mutableMapOf<String, Stamp>()
        revision.collect {
            val files = directory().listFiles { file ->
                file.extension == "json" && isStoryboardCatalogKey(file.nameWithoutExtension)
            }.orEmpty()
            val chapters = mutableMapOf<Int, CachedChapter>()
            val names = mutableSetOf<String>()
            for (file in files) {
                currentCoroutineContext().ensureActive()
                val modified = file.lastModified()
                val bytes = file.length()
                val stamp = known[file.name]?.takeIf { it.modified == modified && it.bytes == bytes }
                    ?: Stamp(modified, bytes, readChapter(file, book)).also { known[file.name] = it }
                names += file.name
                stamp.chapter?.let { chapter ->
                    val old = chapters[chapter.index]
                    if (old == null || chapter.generatedAt > old.generatedAt) chapters[chapter.index] = chapter
                }
            }
            known.keys.retainAll(names)
            emit(chapters)
        }
    }.flowOn(Dispatchers.IO).distinctUntilChanged()

    private fun readChapter(file: File, book: String): CachedChapter? = runCatching {
        JsonReader(file.bufferedReader()).use { json ->
            var matchesBook = false
            var matchesVersion = false
            var index = -1
            var generatedAt = 0L
            var key = ""
            json.beginObject()
            while (json.hasNext()) {
                when (json.nextName()) {
                    "cacheVersion" -> if (json.nextInt() == version) matchesVersion = true else return null
                    "bookUrl" -> if (json.nextString() == book) matchesBook = true else return null
                    "chapterIndex" -> index = json.nextInt()
                    "generatedAt" -> generatedAt = json.nextLong()
                    "key" -> key = json.nextString()
                    else -> json.skipValue()
                }
            }
            json.endObject()
            if (!matchesBook || !matchesVersion || index < 0 || key != file.nameWithoutExtension ||
                json.peek() != JsonToken.END_DOCUMENT) return null
            CachedChapter(index, key, generatedAt)
        }
    }.getOrNull()
}
