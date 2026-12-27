package io.legado.app.help.book

import android.os.Build
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.AppPattern.spaceRegex
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.exception.RegexTimeoutException
import io.legado.app.help.ai.AiPurifyChapterPatch
import io.legado.app.help.ai.AiPurifyStore
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.utils.ChineseUtils
import io.legado.app.utils.escapeRegex
import io.legado.app.utils.replace
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import splitties.init.appCtx
import java.lang.ref.WeakReference
import java.util.regex.Pattern

class ContentProcessor private constructor(
    private val bookName: String,
    private val bookOrigin: String
) {

    companion object {
        private const val LOG_TEXT_LIMIT = 80
        private val processors = hashMapOf<String, WeakReference<ContentProcessor>>()
        private val isAndroid8 = Build.VERSION.SDK_INT in 26..27

        fun get(book: Book) = get(book.name, book.origin)

        fun get(bookName: String, bookOrigin: String): ContentProcessor {
            val processorWr = processors[bookName + bookOrigin]
            var processor: ContentProcessor? = processorWr?.get()
            if (processor == null) {
                processor = ContentProcessor(bookName, bookOrigin)
                processors[bookName + bookOrigin] = WeakReference(processor)
            }
            return processor
        }

        fun upReplaceRules() {
            processors.forEach {
                it.value.get()?.upReplaceRules()
            }
        }

    }

    @Volatile
    private var replaceRuleSnapshot = ReplaceRuleSnapshot()

    private fun String.limitLogText(maxLength: Int = LOG_TEXT_LIMIT): String {
        return replace("\n", "\\n").let {
            if (it.length > maxLength) {
                it.take(maxLength) + "..."
            } else {
                it
            }
        }
    }

    private fun logReplaceRule(
        rule: ReplaceRule,
        chapter: BookChapter,
        beforeLength: Int,
        afterLength: Int,
        sample: String?
    ) {
        AppLog.putDebug(
            buildString {
                append("替换净化调试: 命中规则\n")
                append("书籍: ").append(bookName).append('\n')
                append("书源: ").append(bookOrigin).append('\n')
                append("章节: ").append(chapter.title).append('\n')
                append("规则: ").append(rule.name).append(" #").append(rule.id).append('\n')
                append("正则: ").append(rule.isRegex).append('\n')
                append("pattern: ").append(rule.pattern.limitLogText()).append('\n')
                append("replacement: ").append(rule.replacement.limitLogText()).append('\n')
                append("长度: ").append(beforeLength).append(" -> ").append(afterLength)
                sample?.let {
                    append('\n').append("样例: ").append(it.limitLogText())
                }
            }
        )
    }

    private fun logReplaceRuleMiss(rule: ReplaceRule, chapter: BookChapter) {
        AppLog.putDebug(
            buildString {
                append("替换净化调试: 未命中规则\n")
                append("书籍: ").append(bookName).append('\n')
                append("书源: ").append(bookOrigin).append('\n')
                append("章节: ").append(chapter.title).append('\n')
                append("规则: ").append(rule.name).append(" #").append(rule.id).append('\n')
                append("正则: ").append(rule.isRegex).append('\n')
                append("pattern: ").append(rule.pattern.limitLogText())
            }
        )
    }

    init {
        upReplaceRules()
    }

    @Synchronized
    fun upReplaceRules() {
        replaceRuleSnapshot = ReplaceRuleSnapshot(
            titleRules = appDb.replaceRuleDao.findEnabledByTitleScope(bookName, bookOrigin),
            contentRules = appDb.replaceRuleDao.findEnabledByContentScope(bookName, bookOrigin)
        )
    }

    fun getTitleReplaceRules(): List<ReplaceRule> {
        return replaceRuleSnapshot.titleRules
    }

    @Suppress("MemberVisibilityCanBePrivate")
    fun getContentReplaceRules(): List<ReplaceRule> {
        return replaceRuleSnapshot.contentRules
    }

    private data class ReplaceRuleSnapshot(
        val titleRules: List<ReplaceRule> = emptyList(),
        val contentRules: List<ReplaceRule> = emptyList()
    )

    @JvmOverloads
    fun getContent(
        book: Book,
        chapter: BookChapter,
        content: String,
        includeTitle: Boolean = true,
        useReplace: Boolean = true,
        chineseConvert: Boolean = true,
        reSegment: Boolean = true,
        positionMap: ContentPositionMap? = null,
    ): BookContent {
        val positions = positionMap ?: if (book.isEpub) ContentPositionMap(content) else null
        var mContent = content
        var sameTitleRemoved = false
        var effectiveReplaceRules: ArrayList<ReplaceRule>? = null
        val replaceBook by lazy { book.toReplaceBook() }
        if (content != "null") {
            //去除重复标题
            if (book.getRemoveSameTitle()) try {
                val name = Pattern.quote(book.name)
                var title = chapter.title.escapeRegex().replace(spaceRegex, "\\\\s*")
                var matcher = Pattern.compile("^(\\s|\\p{P}|${name})*${title}(\\s)*")
                    .matcher(mContent)
                val epubOpening = if (book.isEpub) EpubOpeningDuplicateTitle.find(mContent, chapter.title) else null
                if (epubOpening != null) {
                    mContent = EpubOpeningDuplicateTitle.remove(mContent, epubOpening, positions)
                    sameTitleRemoved = true
                } else if (matcher.find()) {
                    positions?.removedTitle = positions?.sourceRange(0, matcher.end())
                    mContent = positions?.slice(mContent, matcher.end(), display = false) ?: mContent.substring(matcher.end())
                    sameTitleRemoved = true
                } else if (useReplace && book.getUseReplaceRule()) {
                    val displayTitle = chapter.getDisplayTitle(
                        getTitleReplaceRules(), chineseConvert = false, replaceBook = replaceBook
                    )
                    title = Pattern.quote(displayTitle)
                    matcher = Pattern.compile("^(\\s|\\p{P}|${name})*${title}(\\s)*")
                        .matcher(mContent)
                    val displayedOpening = if (book.isEpub) EpubOpeningDuplicateTitle.find(mContent, displayTitle) else null
                    if (displayedOpening != null) {
                        mContent = EpubOpeningDuplicateTitle.remove(mContent, displayedOpening, positions)
                        sameTitleRemoved = true
                    } else if (matcher.find()) {
                        positions?.removedTitle = positions?.sourceRange(0, matcher.end())
                        mContent = positions?.slice(mContent, matcher.end(), display = false) ?: mContent.substring(matcher.end())
                        sameTitleRemoved = true
                    }
                }
            } catch (e: Exception) {
                AppLog.put("去除重复标题出错\n${e.localizedMessage}", e)
            }
            if (reSegment && book.getReSegment()) {
                //重新分段
                mContent = HtmlImageTags.preserveDuringTextTransform(mContent, positions) {
                    ContentHelp.reSegment(it, chapter.title, positions)
                }
            }
            if (chineseConvert) {
                //简繁转换
                try {
                    when (AppConfig.chineseConverterType) {
                        1 -> mContent = if (positions == null) ChineseUtils.t2s(mContent) else ChineseUtils.t2s(mContent, positions)
                        2 -> mContent = if (positions == null) ChineseUtils.s2t(mContent) else ChineseUtils.s2t(mContent, positions)
                    }
                } catch (_: Exception) {
                    appCtx.toastOnUi("简繁转换出错")
                }
            }
            val useHtmlMap = mutableMapOf<String, String>()
            if (AppConfig.adaptSpecialStyle) { //html处理
                val protect: (MatchResult) -> String = { matchResult ->
                    val placeholder = "特殊格式的占位不应该被看见${useHtmlMap.size}。"
                    useHtmlMap[placeholder] = "\n${matchResult.value.replace("\n","")}\n"
                    placeholder
                }
                mContent = positions?.regex(mContent, AppPattern.useHtmlRegex, display = false, replace = protect)
                    ?: AppPattern.useHtmlRegex.replace(mContent, protect)
            }
            if (useReplace && book.getUseReplaceRule()) {
                //替换
                effectiveReplaceRules = arrayListOf()
                val replaceRules = getContentReplaceRules()
                if (replaceRules.any { it.pattern.isNotEmpty() }) {
                    mContent = HtmlImageTags.preserveDuringTextTransform(mContent, positions) {
                        positions?.trimLines(it) ?: it.lines().joinToString("\n") { line -> line.trim() }
                    }
                }
                AppLog.putDebug(
                    "替换净化调试: 开始正文替换\n" +
                            "书籍: ${book.name}\n" +
                            "书源: ${book.origin}\n" +
                            "章节: ${chapter.title}\n" +
                            "规则数量: ${replaceRules.size}\n" +
                            "正文长度: ${mContent.length}"
                )
                replaceRules.forEach { item ->
                    if (item.pattern.isEmpty()) {
                        return@forEach
                    }
                    try {
                        val beforeLength = mContent.length
                        val sample = if (item.isRegex) {
                            item.regex.find(mContent)?.range?.let { range ->
                                // 日志只用短样例，额外保留一字符用于判断是否省略。
                                mContent.substring(range.first, minOf(range.last + 1, range.first + LOG_TEXT_LIMIT + 1))
                            }
                        } else {
                            val index = mContent.indexOf(item.pattern)
                            if (index >= 0) item.pattern else null
                        }
                        if (sample == null) {
                            logReplaceRuleMiss(item, chapter)
                            return@forEach
                        }
                        var recordedEdits: List<ContentEdit>? = null
                        val tmp = if (item.isRegex) {
                            mContent.replace(
                                item.name,
                                item.regex,
                                item.replacement,
                                item.getValidTimeoutMillisecond(),
                                chapter,
                                replaceBook,
                                onEdits = if (positions == null) null else { edits -> recordedEdits = edits },
                            )
                        } else {
                            positions?.literal(mContent, item.pattern, item.replacement)
                                ?: mContent.replace(item.pattern, item.replacement)
                        }
                        if (item.isRegex) recordedEdits?.let { positions?.record(mContent, tmp, it) }
                        if (mContent != tmp) {
                            effectiveReplaceRules.add(item)
                            logReplaceRule(item, chapter, beforeLength, tmp.length, sample)
                            mContent = tmp
                        } else {
                            logReplaceRuleMiss(item, chapter)
                        }
                    } catch (e: RegexTimeoutException) {
                        item.isEnabled = false
                        appDb.replaceRuleDao.update(item)
                        val errorText = item.name + e.stackTraceStr
                        positions?.record(mContent, errorText, listOf(ContentEdit(0, mContent.length, errorText)))
                        mContent = errorText
                    } catch (_: CancellationException) {
                    } catch (e: Exception) {
                        AppLog.put("替换净化: 规则 ${item.name}替换出错.\n${mContent}", e)
                        appCtx.toastOnUi("替换净化: 规则 ${item.name}替换出错")
                    }
                }
            }
            useHtmlMap.forEach { (placeholder, originalContent) ->
                mContent = positions?.literal(mContent, placeholder, originalContent, display = false)
                    ?: mContent.replace(placeholder, originalContent)
            }
            mContent = HtmlImageTags.removeEmptySources(mContent, positions)
            if (isAndroid8) {
                mContent = positions?.literal(mContent, "\u00A0", " ", display = false)
                    ?: mContent.replace('\u00A0', ' ')
            }
            if (useReplace) {
                mContent = AiPurifyStore.apply(book.bookUrl, chapter.url, mContent, positions)
            }
        }
        if (includeTitle) {
            //重新添加标题
            val title = chapter.getDisplayTitle(
                getTitleReplaceRules(),
                useReplace = useReplace && book.getUseReplaceRule(),
                replaceBook = replaceBook
            )
            val prefix = (if (isAndroid8) title.replace('\u00A0', ' ') else title) + "\n"
            val withTitle = prefix + mContent
            positions?.record(mContent, withTitle, listOf(ContentEdit(0, 0, prefix)), display = false)
            mContent = withTitle
        }
        val contents = arrayListOf<String>()
        val slices = if (positions != null) ArrayList<ContentPositionMap.Slice>() else null
        // 与净化共用段落边界，避免 split 和 trim 同时持有大图所在行的副本。
        AiPurifyChapterPatch.forEachBodyRange(mContent) { start, end ->
            val prefix = if (contents.isEmpty() && includeTitle) "" else ReadBookConfig.paragraphIndent
            slices?.add(ContentPositionMap.Slice(start, end, prefix))
            val prefixStart = start - prefix.length
            if (prefixStart >= 0 && mContent.regionMatches(prefixStart, prefix, 0, prefix.length)) {
                contents.add(mContent.substring(prefixStart, end))
            } else {
                contents.add(prefix + mContent.substring(start, end))
            }
        }
        val result = BookContent(sameTitleRemoved, contents, effectiveReplaceRules)
        if (slices != null) positions?.retain(mContent,
            slices.mapIndexed { index, slice -> slice.copy(suffix = if (index < slices.lastIndex) "\n" else "") },
            result.toString())
        return result.also { it.positionMap = positions }
    }

}
