package io.legado.app.ui.config

/** Presentation-only opening message; it never enters model context or chat history. */
internal enum class ChatEntryGreeting { GENERAL, BOOK_SEARCH, BOOK_SCAN, BOOKSHELF }

internal fun resolveChatEntryGreeting(
    entrySource: String?,
    launcherGreeting: Boolean,
    freshInitialSession: Boolean,
    hasMessages: Boolean,
): ChatEntryGreeting? {
    if (!freshInitialSession || hasMessages) return null
    return when (entrySource) {
        AiChatActivity.ENTRY_BOOK_SEARCH -> ChatEntryGreeting.BOOK_SEARCH
        AiChatActivity.ENTRY_BOOK_SCAN -> ChatEntryGreeting.BOOK_SCAN
        AiChatActivity.ENTRY_BOOKSHELF -> ChatEntryGreeting.BOOKSHELF
        null -> ChatEntryGreeting.GENERAL.takeIf { launcherGreeting }
        else -> null
    }
}
