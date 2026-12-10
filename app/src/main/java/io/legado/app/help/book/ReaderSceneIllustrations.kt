package io.legado.app.help.book

import android.graphics.BitmapFactory
import android.util.AtomicFile
import com.google.gson.annotations.SerializedName
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookChapter
import io.legado.app.utils.GSON
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import okio.ByteString.Companion.encodeUtf8
import splitties.init.appCtx
import java.io.File

/** Saved inline illustrations are kept outside the book text. */
internal object ReaderSceneIllustrations {
    data class Image(val file: File, val width: Int, val height: Int, val mimeType: String) {
        val id = digest("${file.absolutePath}\u0000${file.lastModified()}\u0000${file.length()}")
    }

    data class Saved(
        val chapter: BookChapter,
        val paragraph: Int,
        val image: Image,
        internal val storeKey: String = chapterKey(chapter),
    ) {
        val fromPreviousSource: Boolean get() = storeKey != chapterKey(chapter)
    }

    private data class SourceChapter(
        @SerializedName("key") val key: String,
        @SerializedName("title") val title: String,
        @SerializedName("index") val index: Int,
        @SerializedName("uniqueTitle") val uniqueTitle: Boolean,
        @SerializedName("targetUrl") val targetUrl: String? = null,
    )

    private data class SourceLinks(
        @SerializedName("chapters") val chapters: List<SourceChapter> = emptyList(),
    )

    private data class Slot(val index: Int, val hash: String, val file: File)

    private val storeRoot get() = File(appCtx.filesDir, "reader-scene-illustrations")
    private val slotPattern = Regex("""(\d+)_([a-f0-9]{64})\.image""")
    private val storeKeyPattern = Regex("[a-f0-9]{64}")

    fun saved(bookUrl: String, chapters: List<BookChapter>): List<Saved> {
        val storedKeys = storeRoot.list().orEmpty().toHashSet()
        if (storedKeys.isEmpty()) return emptyList()
        val localKeys = chapters.associateBy(::chapterKey)
        val owned = localKeys.filterKeys { it in storedKeys }.flatMap { (key, chapter) ->
            slots(key).mapNotNull { slot -> readImage(slot.file)?.let { Saved(chapter, slot.index, it, key) } }
        }
        val inherited = links(bookUrl).filter { it.key !in localKeys && it.key in storedKeys }.flatMap { source ->
            val chapter = BookChapter(bookUrl = bookUrl, title = source.title, index = source.index)
            slots(source.key).mapNotNull { slot ->
                readImage(slot.file)?.let { Saved(chapter, slot.index, it, source.key) }
            }
        }
        return (owned + inherited).sortedWith(compareBy({ it.chapter.index }, { it.paragraph }))
    }

    fun resolveChapter(
        saved: Saved,
        findChapter: (String, String) -> BookChapter? = appDb.bookChapterDao::getChapterByUrl,
    ): BookChapter? {
        val chapter = saved.chapter
        val url = if (saved.fromPreviousSource && chapter.url.isEmpty()) {
            links(chapter.bookUrl).firstOrNull { it.key == saved.storeKey }?.targetUrl ?: return null
        } else chapter.url
        return findChapter(chapter.bookUrl, url)?.takeUnless { it.isVolume }
    }

    /**
     * Keep each existing file at its original storage path. Only an explicit source switch can
     * make it part of another book URL. A unique chapter title and unique paragraph are needed
     * for an inherited illustration to appear in the new source's text.
     */
    @Synchronized
    fun inherit(
        oldBookUrl: String,
        newBookUrl: String,
        newChapters: List<BookChapter>,
        loadOldChapters: () -> List<BookChapter> = { appDb.bookChapterDao.getChapterList(oldBookUrl) },
    ) {
        if (oldBookUrl == newBookUrl) return
        val storedKeys = storeRoot.list().orEmpty().toHashSet()
        if (storedKeys.isEmpty()) return
        val oldChapters = loadOldChapters()
        val oldByTitle = oldChapters.filterNot { it.isVolume }.groupBy { sceneChapterTitle(it.title) }
        val newByTitle = newChapters.filterNot { it.isVolume }.groupBy { sceneChapterTitle(it.title) }
        val newKeys = newChapters.mapTo(hashSetOf(), ::chapterKey)
        val owned = oldChapters.mapNotNull { chapter ->
            val key = chapterKey(chapter)
            if (key !in storedKeys || slots(key).isEmpty()) return@mapNotNull null
            val title = sceneChapterTitle(chapter.title)
            SourceChapter(key, chapter.title, chapter.index, title.isNotBlank() &&
                oldByTitle[title]?.singleOrNull() == chapter)
        }
        val previousTargetLinks = links(newBookUrl)
        val sources = (owned + links(oldBookUrl) + previousTargetLinks).distinctBy { it.key }
            .filter { it.key !in newKeys && it.key in storedKeys }
            .map { source ->
                val match = newByTitle[sceneChapterTitle(source.title)]
                    ?.singleOrNull()?.takeIf { source.uniqueTitle }
                source.copy(targetUrl = match?.url)
            }
        if (sources.isNotEmpty() || previousTargetLinks.isNotEmpty()) {
            appCtx.putPrefString(linkPreference(newBookUrl), GSON.toJson(SourceLinks(sources)))
        }
    }

    fun load(chapter: BookChapter, paragraphs: List<String>): Map<Int, Saved> {
        val key = chapterKey(chapter)
        val matched = mutableMapOf<Int, Saved>()
        for (slot in slots(key)) {
            val paragraph = paragraphs.getOrNull(slot.index) ?: continue
            if (slot.hash != digest(paragraph)) continue
            readImage(slot.file)?.let { matched[slot.index] = Saved(chapter, slot.index, it, key) }
        }
        val inherited = links(chapter.bookUrl).filter { it.targetUrl == chapter.url && it.key != key }
        if (inherited.isNotEmpty()) {
            val indicesByHash = paragraphs.indices.groupBy { digest(paragraphs[it]) }
            val candidates = inherited.flatMap { source ->
                slots(source.key).mapNotNull { slot ->
                    val index = indicesByHash[slot.hash]?.singleOrNull() ?: return@mapNotNull null
                    if (index in matched) return@mapNotNull null
                    readImage(slot.file)?.let { Saved(chapter, index, it, source.key) }
                }
            }
            candidates.groupBy { it.paragraph }.forEach { (index, images) ->
                images.singleOrNull()?.let { matched[index] = it }
            }
        }
        return matched
    }

    @Synchronized
    fun insert(
        chapter: BookChapter,
        index: Int,
        paragraphs: List<String>,
        preview: File,
        expected: Saved?,
    ): Saved {
        val paragraph = paragraphs[index]
        require(paragraph.isNotBlank())
        val image = requireNotNull(readImage(preview))
        val current = load(chapter, paragraphs)[index]
        check(current?.image?.id == expected?.image?.id) { "Illustration changed before insertion" }
        val storage = current?.storeKey ?: chapterKey(chapter)
        val target = current?.image?.file ?: File(File(storeRoot, storage), "${index}_${digest(paragraph)}.image")
        target.parentFile?.let { check(it.mkdirs() || it.isDirectory) }
        writeImage(target, preview)
        return Saved(chapter, index, image.copy(file = target), storage)
    }

    @Synchronized
    fun remove(saved: Saved): Boolean = checkedFile(saved)?.delete() == true

    private fun checkedFile(saved: Saved): File? = saved.image.file.takeIf { file ->
        file.parentFile == File(storeRoot, saved.storeKey) && readImage(file)?.id == saved.image.id
    }

    private fun writeImage(file: File, source: File) {
        val previousTime = file.lastModified()
        val target = AtomicFile(file)
        val stream = target.startWrite()
        try {
            source.inputStream().use { it.copyTo(stream) }
            target.finishWrite(stream)
        } catch (error: Exception) {
            target.failWrite(stream)
            throw error
        }
        if (file.lastModified() <= previousTime) file.setLastModified(previousTime + 1)
    }

    private fun slots(key: String): List<Slot> = File(storeRoot, key).listFiles().orEmpty().mapNotNull { file ->
        val slot = slotPattern.matchEntire(file.name) ?: return@mapNotNull null
        val index = slot.groupValues[1].toIntOrNull() ?: return@mapNotNull null
        Slot(index, slot.groupValues[2], file)
    }

    private fun links(bookUrl: String): List<SourceChapter> = runCatching {
        appCtx.getPrefString(linkPreference(bookUrl))
            ?.let { GSON.fromJson(it, SourceLinks::class.java)?.chapters.orEmpty() }
            .orEmpty().filter { storeKeyPattern.matches(it.key) }
    }.getOrDefault(emptyList())

    private fun linkPreference(bookUrl: String) = "readerSceneSourceLinks:" + digest(bookUrl)

    private fun sceneChapterTitle(title: String) = title.filterNot(Char::isWhitespace)

    private fun chapterKey(chapter: BookChapter) = digest("${chapter.bookUrl}\u0000${chapter.url}")

    private fun digest(value: String) = value.encodeUtf8().sha256().hex()

    fun readImage(file: File): Image? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val mime = bounds.outMimeType?.takeIf { it in setOf("image/png", "image/jpeg", "image/webp") } ?: return null
        return Image(file, bounds.outWidth, bounds.outHeight, mime).takeIf { it.width > 0 && it.height > 0 }
    }
}
