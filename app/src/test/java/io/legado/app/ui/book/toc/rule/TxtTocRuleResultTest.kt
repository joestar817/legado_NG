package io.legado.app.ui.book.toc.rule

import android.app.Activity.RESULT_CANCELED
import android.app.Activity.RESULT_OK
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.TxtTocRule
import io.legado.app.model.localBook.TextFile
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class TxtTocRuleResultTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val rule = TxtTocRule(rule = "^第.+章", replacement = "title.trim()")
    private val local = Book(
        bookUrl = "content://test/a",
        type = BookType.text or BookType.local,
        originName = "示例.TXT",
        tocUrl = "original",
    )

    @Test
    fun selectedRuleRoundTripsOnlyToItsLocalBook() {
        val contract = TxtTocRuleResult()
        val request = contract.createIntent(context, local)
        assertEquals(TxtTocRuleActivity::class.java.name, request.component?.className)
        assertFalse(request.hasExtra("fromReader"))
        assertEquals("original", TxtTocRuleResult.currentRule(request))
        val data = TxtTocRuleResult.result(request, rule)
        assertNull(contract.parseResult(RESULT_CANCELED, data))
        assertNull(contract.parseResult(RESULT_OK, Intent()))
        val result = requireNotNull(contract.parseResult(RESULT_OK, data))
        assertEquals(rule.rule + TextFile.spaceChars + rule.replacement, result.regex)
        assertTrue(result.matches(local))
        assertFalse(result.matches(local.copy(bookUrl = "content://test/b")))
        assertFalse(result.matches(local.copy(originName = "示例.epub")))
        assertFalse(result.matches(local.copy(origin = "https://example.invalid", type = BookType.text)))
        assertEquals("original", local.tocUrl)
    }

    @Test
    fun readingContentAlwaysOpensManagementWithoutAPreselection() {
        val request = TxtTocRuleResult.managementIntent(context)
        assertEquals(TxtTocRuleActivity::class.java.name, request.component?.className)
        assertNull(request.extras)
        assertNull(TxtTocRuleResult.currentRule(request))
        assertNull(TxtTocRuleResult.result(request, rule))
    }

    @Test
    fun managementAndOnlineBooksCannotReturnSplitRules() {
        val contract = TxtTocRuleResult()
        val online = local.copy(
            type = BookType.text,
            origin = "https://example.invalid",
            tocUrl = "https://example.invalid/chapters",
        )
        val request = contract.createIntent(context, online)
        assertEquals(TxtTocRuleActivity::class.java.name, request.component?.className)
        assertNull(request.extras)
        for (intent in listOf(Intent(), request, contract.createIntent(context, local.copy(originName = "示例.epub")))) {
            assertNull(TxtTocRuleResult.currentRule(intent))
            assertNull(TxtTocRuleResult.result(intent, rule))
        }
        assertEquals("https://example.invalid/chapters", online.tocUrl)
    }
}
