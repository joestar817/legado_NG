package io.legado.app.help.book

import io.legado.app.constant.AppPattern
import io.legado.app.model.analyzeRule.AnalyzeUrl.Companion.paramPattern
import java.util.regex.Pattern

internal object HtmlImageTags {

    private const val PLACEHOLDER_START = '\uE000'
    private const val PLACEHOLDER_END = '\uE001'

    val anyImageTag = Regex(
        pattern = """<img\b(?:[^>\"']|\"[^\"]*\"|'[^']*')*>""",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val formattedImagePattern = Pattern.compile(
        AppPattern.imgPattern.pattern(),
        Pattern.CASE_INSENSITIVE,
    )

    /**
     * 在系统隐式文本处理期间将完整图片标签视为不可分割内容。
     * 显式用户替换规则应在本方法返回后执行，以继续支持主动删图或改写图片地址。
     */
    fun preserveDuringTextTransform(
        content: String,
        trace: ContentPositionMap? = null,
        transform: (String) -> String,
    ): String {
        if (!content.contains("<img", ignoreCase = true)) {
            return transform(content)
        }
        val tags = anyImageTag.toPattern().matcher(content)
        if (!tags.find()) return transform(content)
        val imageTags = ArrayList<IntRange>()
        val edits = trace?.let { ArrayList<ContentEdit>() }
        val placeholderPrefix = uniquePlaceholderPrefix(content)
        // 这里只存文字和占位符，不按包含原始图片数据的整章长度预分配缓冲区。
        val protectedContent = buildString {
            var cursor = 0
            do {
                val placeholder = "$placeholderPrefix${imageTags.size}$PLACEHOLDER_END"
                append(content, cursor, tags.start())
                append(placeholder)
                imageTags.add(tags.start() until tags.end())
                edits?.add(ContentEdit(tags.start(), tags.end(), placeholder))
                cursor = tags.end()
            } while (tags.find())
            append(content, cursor, content.length)
        }
        trace?.record(content, protectedContent, edits.orEmpty(), display = false)
        val transformedContent = transform(protectedContent)
        // 没有文字变化时直接复用含原图的正文。位置映射仍需配对记录占位和还原。
        if (trace == null && transformedContent == protectedContent) return content
        val placeholderRegex = Regex(
            "${Regex.escape(placeholderPrefix)}(\\d+)${Regex.escape(PLACEHOLDER_END.toString())}"
        )
        val restore: (MatchResult) -> String = { matchResult ->
            val index = matchResult.groupValues[1].toIntOrNull()
            index?.let(imageTags::getOrNull)?.let { content.substring(it) } ?: matchResult.value
        }
        return trace?.regex(transformedContent, placeholderRegex, display = false, replace = restore)
            ?: placeholderRegex.replace(transformedContent, restore)
    }

    private fun uniquePlaceholderPrefix(content: String): String {
        var version = 0
        while (true) {
            val prefix = "${PLACEHOLDER_START}LEGADOIMG$version"
            if (!content.contains(prefix)) {
                return prefix
            }
            version++
        }
    }

    fun removeEmptySources(content: String, trace: ContentPositionMap? = null): String {
        require(trace == null || trace.text == content) { "Content provenance belongs to another input" }
        val tags = anyImageTag.toPattern().matcher(content)
        if (!tags.find()) return content
        // 在原文范围内检查 src，不为有效的 Base64 图片复制标签、地址和整章正文。
        val image = formattedImagePattern.matcher(content)
        val options by lazy(LazyThreadSafetyMode.NONE) { paramPattern.matcher(content) }
        val removals = ArrayList<ContentEdit>()
        do {
            if (!image.region(tags.start(), tags.end()).find()) continue
            val start = image.start(1)
            val end = image.end(1)
            // http、data 等常见地址的首字符已能排除空地址，无需再扫描整段查找选项。
            if (start < end && content[start].isLetterOrDigit()) continue
            val urlEnd = if (options.region(start, end).find()) options.start() else end
            if ((start until urlEnd).all { content[it].isWhitespace() }) {
                removals.add(ContentEdit(tags.start(), tags.end(), ""))
            }
        } while (tags.find())
        if (removals.isEmpty()) return content

        val result = buildString(content.length - removals.sumOf { it.end - it.start }) {
            var cursor = 0
            for (edit in removals) {
                append(content, cursor, edit.start)
                cursor = edit.end
            }
            append(content, cursor, content.length)
        }
        trace?.record(content, result, removals)
        return result
    }
}
