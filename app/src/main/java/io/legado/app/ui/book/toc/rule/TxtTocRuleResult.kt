package io.legado.app.ui.book.toc.rule

import android.app.Activity.RESULT_OK
import android.content.Context
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContract
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.TxtTocRule
import io.legado.app.help.book.isLocalTxt
import io.legado.app.model.localBook.TextFile

/** 仅本地 TXT 可以把拆章规则写回本书。在线书的 tocUrl 是目录地址。 */
internal class TxtTocRuleResult :
    ActivityResultContract<Book, TxtTocRuleResult.Selection?>() {

    class Selection(val bookUrl: String, val regex: String) {
        fun matches(book: Book) = book.isLocalTxt && book.bookUrl == bookUrl
    }

    override fun createIntent(context: Context, input: Book): Intent =
        managementIntent(context).apply {
            if (input.isLocalTxt) {
                putExtra(BOOK_URL, input.bookUrl)
                putExtra(TOC_REGEX, input.tocUrl)
            }
        }

    override fun parseResult(resultCode: Int, intent: Intent?): Selection? {
        if (resultCode != RESULT_OK || intent == null) return null
        val url = intent.getStringExtra(BOOK_URL) ?: return null
        val regex = intent.getStringExtra(TOC_REGEX) ?: return null
        return Selection(url, regex)
    }

    companion object {
        private const val BOOK_URL = "bookUrl"
        private const val TOC_REGEX = "tocRegex"

        /** 全屏管理页沿用应用主题。只有选择本书规则时才附加拆章参数。 */
        fun managementIntent(context: Context): Intent = Intent(context, TxtTocRuleActivity::class.java)

        fun currentRule(intent: Intent): String? =
            if (intent.hasExtra(BOOK_URL)) intent.getStringExtra(TOC_REGEX) else null

        fun result(request: Intent, rule: TxtTocRule): Intent? {
            val url = request.getStringExtra(BOOK_URL) ?: return null
            return Intent().putExtra(BOOK_URL, url).putExtra(TOC_REGEX, rule.tocRegex())
        }
    }
}

internal fun TxtTocRule.tocRegex(): String = rule + TextFile.spaceChars + replacement
