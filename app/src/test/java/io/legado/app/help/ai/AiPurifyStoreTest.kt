package io.legado.app.help.ai

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AiPurifyStoreTest {
    @Test
    fun undoRestoresThePreviousBatchAndKeepsOtherBooksAndChapters() {
        ApplicationProvider.getApplicationContext<Application>().injectAsAppCtx()
        val book = "fixture:" + UUID.randomUUID()
        val other = "$book-other"
        val raw = "　甲同甲。"
        val first = AiPurifyStore.append(book, listOf(patch("one", "甲同甲。", 2, "甲", "乙")))
        val second = AiPurifyStore.append(book, listOf(patch("one", "甲同乙。", 0, "甲", "丙")))
        AiPurifyStore.append(other, listOf(patch("one", "甲同甲。", 0, "甲", "丁")))

        assertEquals("　丙同乙。", AiPurifyStore.apply(book, "one", raw, null))
        assertEquals(raw, AiPurifyStore.apply(book, "two", raw, null))
        assertEquals("　丁同甲。", AiPurifyStore.apply(other, "one", raw, null))
        assertFalse(AiPurifyStore.undoLatest(book, first.id))

        // Evict this book to exercise a fresh load and the on-disk chapter lookup.
        repeat(5) { AiPurifyStore.latest("$book-empty-$it") }
        assertEquals(second.id, AiPurifyStore.latest(book)?.id)
        assertTrue(AiPurifyStore.undoLatest(book, second.id))
        assertEquals("　甲同乙。", AiPurifyStore.apply(book, "one", raw, null))
        assertTrue(AiPurifyStore.undoLatest(book, first.id))
        assertEquals(raw, AiPurifyStore.apply(book, "one", raw, null))
        assertEquals("　丁同甲。", AiPurifyStore.apply(other, "one", raw, null))
    }

    private fun patch(url: String, source: String, start: Int, old: String, new: String) = AiPurifyChapterPatch(
        url, 0, AiPurifyChapterPatch.digest(listOf(source)), listOf(AiPurifyEdit(1, start, old, new, "typo")),
    )
}
