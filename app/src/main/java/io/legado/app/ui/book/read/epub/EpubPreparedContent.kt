package io.legado.app.ui.book.read.epub

import android.os.SystemClock
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.help.book.BookHelp
import io.legado.app.model.epub.EpubContentLine
import io.legado.app.model.epub.EpubContentProjection
import io.legado.app.model.epub.EpubMappedContent
import io.legado.app.model.epub.EpubPublicationSession
import io.legado.app.model.epub.EpubSingleDocumentSource
import io.legado.app.model.epub.EpubSourceChapter
import io.legado.app.model.epub.EpubResourceLink
import io.legado.app.model.epub.EpubPageSize
import io.legado.app.model.epub.bindNativeContent
import io.legado.app.model.localBook.EpubFile
import io.legado.app.ui.book.read.page.entities.TextChapter
import org.json.JSONObject
import java.util.UUID
import org.jsoup.Jsoup
import splitties.init.appCtx
import io.legado.app.ui.book.read.page.provider.ReadHighlightMatcher
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.EpubReadStylePackage
import io.legado.app.help.book.ContentPositionMap
import io.legado.app.help.book.ReaderSceneIllustrations
import io.legado.app.help.book.ReaderSceneDraft
import io.legado.app.help.book.ReaderSceneDrafts
import org.json.JSONArray

internal fun ReaderSceneDraft.webState(): JSONObject = JSONObject().apply {
    put("id", id)
    when (val value = frame) {
        is ReaderSceneDraft.Frame.Waiting -> {
            put("stage", "waiting").put("label", value.label)
                .put("elapsed", (SystemClock.elapsedRealtime() - value.startedAt).coerceAtLeast(0L))
        }
        is ReaderSceneDraft.Frame.Failed -> {
            put("stage", "failed").put("label", value.label).put("restore", value.canRestore)
            put("retry", appCtx.getString(R.string.retry))
            put("secondary", appCtx.getString(if (value.canRestore) R.string.reader_scene_restore else R.string.cancel))
        }
        is ReaderSceneDraft.Frame.Picture -> {
            put("stage", if (value.confirmed) "confirmed" else "picture").put("image", value.image.id)
            put("label", appCtx.getString(R.string.reader_scene_pending_confirm))
            put("redraw", appCtx.getString(R.string.reader_scene_redraw))
            put("discard", appCtx.getString(R.string.reader_scene_discard))
            put("confirm", appCtx.getString(R.string.confirm))
        }
        null -> put("stage", "empty")
    }
}

/** One existing prepared chapter, projected onto its original documents without running rules again. */
internal class EpubPreparedContent private constructor(
    val chapter: TextChapter,
    val mapped: EpubMappedContent,
    val documents: List<Document>,
    private val cachePositions: ContentPositionMap? = null,
    val cacheRecord: EpubOpeningMappingFile.Record? = null,
) {
    // Include both the payload graph estimate and its retained serialized snapshot.
    fun estimatedBytes(): Long = mapped.text.length * 2L + documents.sumOf {
        it.html.length * 2L + it.payloadJson.length * 4L + it.styleFonts.values.sumOf { font -> font.size.toLong() }
    } + mapped.documents.sumOf { document -> document.nodes.sumOf { (it.starts.size + it.ends.size) * 4L } } +
        chapter.highlightInputs.asSequence().mapNotNull { it.context }.distinct().sumOf { it.text.length * 2L }
    /** Called only after the owner accepts this chapter; speculative work has no publication side effects. */
    fun publishMapping(book: Book, revision: String?) {
        cachePositions?.let { EpubOpeningMappingCache.put(book, chapter, revision, it, mapped) }
    }
    data class Document(val location: EpubResourceLink, val html: String, val payload: JSONObject,
                        val first: Int, val last: Int, val endFragment: String?, val spineIndex: Int,
                        val chapter: TextChapter, val text: String, val svgSize: EpubPageSize?,
                        val styleFonts: Map<String, ByteArray> = emptyMap(),
                        val nineSlices: Map<String, io.legado.app.model.epub.EpubNineSliceImage> = emptyMap(),
                        val backgrounds: Map<String, io.legado.app.model.epub.EpubBackgroundImage> = emptyMap(),
                        val titles: List<EpubTitleProjection> = emptyList(),
                        val sceneImages: Map<String, ReaderSceneIllustrations.Saved> = emptyMap(),
                        val sceneDrafts: List<ReaderSceneDraft> = emptyList()) {
        // Projection payloads are immutable after preparation. A style copy supplies a
        // new payload and computes its own snapshot before it reaches either surface.
        val payloadJson: String = payload.toString()
    }

    fun documentAt(position: Int): Int = documents.indexOfLast { it.first <= position }.coerceAtLeast(0)

    fun withHighlightStyles(matcher: ReadHighlightMatcher): EpubPreparedContent {
        val styles = EpubCharStyles { path -> runCatching { readEpubReaderFont(appCtx, path) }.getOrNull() }
        styles.rematch(chapter.highlightInputs, matcher)
        return EpubPreparedContent(chapter, mapped, documents.map { document ->
            document.copy(payload = JSONObject(document.payload.toString())
                .put("charStyles", styles.styles).put("nightCharStyles", styles.nightStyles)
                .put("styleRanges", styles.ranges).put("nightStyleRanges", styles.nightRanges),
                styleFonts = styles.fonts, nineSlices = styles.nineSlices, backgrounds = styles.backgrounds)
        })
    }

    companion object {
        fun create(book: Book, chapter: TextChapter, session: EpubPublicationSession,
                   openingSource: EpubSourceChapter? = null, sourceRevision: String? = null,
                   openingRecord: EpubOpeningMappingFile.Record? = null,
                   matcher: ReadHighlightMatcher = ReadHighlightMatcher(ReadBookConfig.highlightRules.map { it.copy() }),
                   checkCancelled: () -> Unit = {}): EpubPreparedContent {
            val startup = EpubStartupTiming("projection")
            checkCancelled()
            check(chapter.isCompleted) { "EPUB 正文尚未准备完成" }
            val publication = session.publication
            val prepared = checkNotNull(chapter.contentPositionMap) { "EPUB 正文缺少位置记录" }
            val memory = EpubOpeningMappingCache.find(book, chapter, sourceRevision) { source ->
                BookHelp.epubContentPositions(book, chapter.chapter, source, prepared.source)
            }
            val stored = openingRecord?.takeIf { memory == null && sourceRevision != null &&
                it.request == EpubOpeningMappingFile.request(book, chapter.chapter, sourceRevision) }
            val storedPositions = stored?.let { BookHelp.epubContentPositions(book, chapter.chapter, it.source, prepared.source) }
            val disk = stored?.takeIf { storedPositions != null &&
                EpubOpeningMappingFile.signature(chapter, storedPositions) == it.signature }?.mapped
            var cachePositions = if (disk != null) storedPositions else null
            var cacheRecord: EpubOpeningMappingFile.Record? = null
            val reused = memory ?: disk
            val mapped = reused ?: run {
                val path = chapter.chapter.url.substringBeforeLast('#')
                val direct = openingSource ?: runCatching {
                    EpubSingleDocumentSource.read(publication, path,
                        chapter.chapter.getVariable("nextUrl").substringBeforeLast('#'),
                        chapter.chapter.startFragmentId, chapter.chapter.endFragmentId,
                        book.getDelTag(Book.hTag), book.getDelTag(Book.rubyTag)) {
                        session.openResource(path).use { it.data.readBytes().toString(java.nio.charset.Charset.defaultCharset()) }
                    }
                }.getOrNull()
                val directPositions = direct?.let {
                    checkCancelled()
                    BookHelp.epubContentPositions(book, chapter.chapter, it.content, prepared.source)
                }
                val source = if (directPositions != null) checkNotNull(direct)
                    else EpubFile.getSourceChapter(book, chapter.chapter) ?: error("EPUB 原文不存在")
                checkCancelled()
                startup.mark(if (directPositions != null) "snapshot-source-ready" else "source-ready")
                val cached = directPositions ?: BookHelp.epubContentPositions(book, chapter.chapter, source.content, prepared.source)
                    ?: error("本章缺少可验证的正文位置记录，原编辑内容已保留，请在正文编辑器中检查")
                val projection = EpubContentProjection(source, cached.followedBy(prepared), checkCancelled,
                    preserveExportedTitleOwners = EpubReadStylePackage.styleLocation(publication) != null)
                val lines = chapter.pages.flatMap { page -> page.lines.map { line ->
                    checkCancelled()
                    EpubContentLine(line.chapterPosition, line.sourceParagraphIndex, line.text,
                        line.isTitle, line.isImage, line.isParagraphEnd)
                } }
                projection.bindNativeContent(chapter.sourceParagraphs, lines).also {
                    checkCancelled()
                    cachePositions = cached
                    if (sourceRevision != null) EpubOpeningMappingFile.signature(chapter, cached)?.let { signature ->
                        cacheRecord = EpubOpeningMappingFile.Record(
                            EpubOpeningMappingFile.request(book, chapter.chapter, sourceRevision), source.content, signature, it)
                    }
                }
            }
            startup.mark(if (disk != null) "mapping-disk-reused" else if (memory != null) "mapping-reused" else "mapping-ready")
            val charStyles = EpubCharStyles { path ->
                runCatching { readEpubReaderFont(appCtx, path) }.getOrNull()
            }.apply { checkCancelled(); rematch(chapter.highlightInputs, matcher); checkCancelled() }
            startup.mark("styles-ready")
            val key = UUID.randomUUID().toString()
            var last = 0
            var nextOccurrence = 0
            val titleLines = chapter.pages.flatMap { it.lines }.filter { it.isTitle }
            val drafts = ReaderSceneDrafts.forChapter(chapter.chapter, chapter.sourceParagraphs)
            val illustrations = ReaderSceneIllustrations.load(chapter.chapter, chapter.sourceParagraphs) - drafts.keys
            val imageOffsets = if (illustrations.isEmpty() && drafts.isEmpty()) emptyMap() else chapter.pages
                .asSequence().flatMap { it.lines.asSequence() }
                .filter { !it.isTitle && it.charSize > 0 && (it.sourceParagraphIndex in illustrations || it.sourceParagraphIndex in drafts) }
                .associate { it.sourceParagraphIndex to (it.chapterPosition + it.charSize - 1) }
            val anchoredImages = imageOffsets.mapNotNull { (paragraph, offset) -> illustrations[paragraph]?.let { offset to it } }
            val anchoredDrafts = imageOffsets.mapNotNull { (paragraph, offset) -> drafts[paragraph]?.let { offset to it } }
            val documents = mapped.documents.mapIndexed { index, document ->
                checkCancelled()
                val (first, end) = document.contentBounds(last)
                last = end
                val location = document.source.location.copy(
                    fragment = if (index == 0) chapter.chapter.startFragmentId else null)
                val spineIndex = document.source.spineOccurrence.takeIf { it >= 0 } ?: (nextOccurrence until publication.spine.size).firstOrNull {
                    publication.resourcesById[publication.spine[it].idref]?.location?.path == location.path
                } ?: -1
                if (spineIndex >= 0) nextOccurrence = spineIndex + 1
                val svgSize = if (publication.resourcesByPath[location.path]?.mediaType == "image/svg+xml") {
                    val svg = Jsoup.parse(document.source.html).selectFirst("svg") ?: error("SVG 正文不存在")
                    val box = svg.attr("viewBox").split(Regex("[ ,\\s]+")).mapNotNull(String::toFloatOrNull)
                    val width = if (box.size == 4) box[2] else svg.attr("width").removeSuffix("px").toFloatOrNull()
                    val height = if (box.size == 4) box[3] else svg.attr("height").removeSuffix("px").toFloatOrNull()
                    EpubPageSize(requireNotNull(width) { "固定 SVG 缺少宽度" }, requireNotNull(height) { "固定 SVG 缺少高度" })
                } else null
                val documentImages = anchoredImages.filter { (offset, _) -> svgSize == null && offset in first until end }
                val documentDrafts = anchoredDrafts.filter { (offset, _) -> svgSize == null && offset in first until end }
                val payload = document.toReaderJson("$key-$index").put("text", mapped.text)
                    .put("charStyles", charStyles.styles).put("nightCharStyles", charStyles.nightStyles)
                    .put("styleRanges", charStyles.ranges).put("nightStyleRanges", charStyles.nightRanges)
                if (documentImages.isNotEmpty()) {
                    payload.put("sceneImages", JSONArray().apply {
                        documentImages.forEach { (offset, saved) ->
                            put(JSONObject().put("offset", offset).put("id", saved.image.id)
                                .put("width", saved.image.width).put("height", saved.image.height))
                        }
                    })
                }
                if (documentDrafts.isNotEmpty()) payload.put("sceneDrafts", JSONArray().apply {
                    documentDrafts.forEach { (offset, draft) ->
                        val (width, height) = draft.dimensions
                        put(draft.webState().put("offset", offset).put("width", width).put("height", height))
                    }
                })
                Document(location, document.source.html, payload,
                    first, end, if (index == mapped.documents.lastIndex) chapter.chapter.endFragmentId else null,
                    spineIndex, chapter, mapped.text, svgSize, charStyles.fonts, charStyles.nineSlices, charStyles.backgrounds,
                    EpubTitleProjection.from(document, titleLines),
                    documentImages.associate { (_, saved) -> saved.image.id to saved },
                    documentDrafts.map { it.second })
            }
            check(documents.isNotEmpty()) { "EPUB 章节没有正文文档" }
            startup.mark("payload-ready")
            checkCancelled()
            return EpubPreparedContent(chapter, mapped, documents, cachePositions, cacheRecord)
        }
    }
}

internal fun EpubContentProjection.ProjectedDocument.contentBounds(fallback: Int): Pair<Int, Int> {
    var first = -1
    var end = -1
    for (node in nodes) {
        for (value in node.starts) if (value >= 0 && (first < 0 || value < first)) first = value
        for (value in node.ends) if (value >= 0 && value > end) end = value
    }
    for (item in media) {
        if (item.start >= 0 && (first < 0 || item.start < first)) first = item.start
        if (item.end >= 0 && item.end > end) end = item.end
    }
    if (first < 0) first = fallback
    if (end < 0) end = first
    return first to end
}
