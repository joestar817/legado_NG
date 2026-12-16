package io.legado.app.help.ai

import android.util.AtomicFile
import android.util.LruCache
import com.google.gson.annotations.SerializedName
import io.legado.app.constant.AppLog
import io.legado.app.help.book.ContentPositionMap
import io.legado.app.utils.GSON
import okio.ByteString.Companion.encodeUtf8
import splitties.init.appCtx
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

internal data class AiPurifyBatch(
    @SerializedName("id") val id: String,
    @SerializedName("chapters") val chapters: List<AiPurifyChapterPatch>,
) {
    val editCount: Int get() = chapters.sumOf { it.edits.size }
}

/** Keeps immutable, reversible overlays. The original text file and user rules are independent. */
internal object AiPurifyStore {
    private data class BookState(@SerializedName("batches") val batches: List<AiPurifyBatch>) {
        @Transient
        val byChapter = batches.flatMap { it.chapters }.groupBy { it.url }
    }

    private val books = LruCache<String, BookState>(4)

    @Synchronized
    fun latest(bookUrl: String): AiPurifyBatch? = read(bookUrl).batches.lastOrNull()

    @Synchronized
    fun append(bookUrl: String, chapters: List<AiPurifyChapterPatch>): AiPurifyBatch {
        require(chapters.isNotEmpty() && chapters.all { it.edits.isNotEmpty() })
        val batch = AiPurifyBatch(UUID.randomUUID().toString(), chapters)
        write(bookUrl, BookState(read(bookUrl).batches + batch))
        return batch
    }

    @Synchronized
    fun undoLatest(bookUrl: String, id: String): Boolean {
        val batches = read(bookUrl).batches
        if (batches.lastOrNull()?.id != id) return false
        write(bookUrl, BookState(batches.dropLast(1)))
        return true
    }

    fun apply(bookUrl: String, chapterUrl: String, input: String, positions: ContentPositionMap?): String {
        val patches = try {
            synchronized(this) { read(bookUrl).byChapter[chapterUrl] }
        } catch (error: Exception) {
            AppLog.put("读取 AI 净化结果失败", error)
            return input
        }
        return patches.orEmpty().fold(input) { text, patch -> patch.apply(text, positions) }
    }

    private fun read(bookUrl: String): BookState {
        books.get(bookUrl)?.let { return it }
        val state = try {
            file(bookUrl).openRead().bufferedReader(Charsets.UTF_8).use { reader ->
                // Recreate the in-memory chapter index after Gson loads the batches.
                val saved = checkNotNull(GSON.fromJson(reader, BookState::class.java))
                BookState(saved.batches)
            }
        } catch (_: FileNotFoundException) {
            BookState(emptyList())
        }
        books.put(bookUrl, state)
        return state
    }

    private fun write(bookUrl: String, state: BookState) {
        val file = file(bookUrl)
        val stream = file.startWrite()
        try {
            stream.write(GSON.toJson(state).toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
        books.put(bookUrl, state)
    }

    private fun file(bookUrl: String): AtomicFile {
        val key = bookUrl.encodeUtf8().sha256().hex()
        return AtomicFile(File(appCtx.filesDir, "ai-purify/$key.json"))
    }
}
