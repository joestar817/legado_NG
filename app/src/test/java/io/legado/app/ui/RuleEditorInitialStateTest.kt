package io.legado.app.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.ui.book.toc.rule.TxtTocRuleEditDialog
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.dict.rule.DictRuleEditDialog
import io.legado.app.ui.replace.edit.ReplaceEditViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class RuleEditorInitialStateTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun newReplacementIsReadyOnReturnAndKeepsTheInitialSelection() {
        val model = ReplaceEditViewModel(app)
        val received = mutableListOf<ReplaceRule>()
        model.initData(-1, "选中文字", true, "本书") { received += it }
        val initial = received.single()
        assertEquals("选中文字", initial.name)
        assertEquals("选中文字", initial.pattern)
        assertEquals("本书", initial.scope)
        assertTrue(initial.isRegex)
        model.initData(-1, null, false, null) { received += it }
        assertSame(initial, received[1])
    }

    @Test
    fun emptyDictionaryAndTocDraftsNeedNoLoadingFrame() {
        val ready = mutableListOf<String>()
        DictRuleEditDialog.DictRuleEditViewModel(app).initData(null) {
            assertNull(it)
            ready += "dict"
        }
        TxtTocRuleEditDialog.ViewModel(app).initData(null) {
            assertNull(it)
            ready += "toc"
        }
        assertEquals(listOf("dict", "toc"), ready)
    }
}
