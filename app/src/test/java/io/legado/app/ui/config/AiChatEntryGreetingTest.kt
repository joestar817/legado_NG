package io.legado.app.ui.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiChatEntryGreetingTest {
    @Test
    fun freshExternalEntriesGetTheirOwnGreeting() {
        assertEquals(ChatEntryGreeting.BOOK_SEARCH, resolveChatEntryGreeting(AiChatActivity.ENTRY_BOOK_SEARCH, false, true, false))
        assertEquals(ChatEntryGreeting.BOOK_SCAN, resolveChatEntryGreeting(AiChatActivity.ENTRY_BOOK_SCAN, false, true, false))
        assertEquals(ChatEntryGreeting.BOOKSHELF, resolveChatEntryGreeting(AiChatActivity.ENTRY_BOOKSHELF, false, true, false))
        assertEquals(ChatEntryGreeting.GENERAL, resolveChatEntryGreeting(null, true, true, false))
        assertNull(resolveChatEntryGreeting(null, false, true, false))
        assertNull(resolveChatEntryGreeting(AiChatActivity.ENTRY_TEXT_SELECTION, false, true, false))
    }

    @Test
    fun restoredInternalNewAndForkedChatsDoNotReceiveAnotherGreeting() {
        listOf(null, AiChatActivity.ENTRY_BOOK_SCAN, AiChatActivity.ENTRY_BOOK_SEARCH, AiChatActivity.ENTRY_BOOKSHELF).forEach { source ->
            assertNull(resolveChatEntryGreeting(source, true, false, false))
            assertNull(resolveChatEntryGreeting(source, true, true, true))
        }
    }
}
