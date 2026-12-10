package io.legado.app.ui.book.character

/** 书籍角色池入口。 */
class BookCharacterActivity : BookCharacterTtsActivity() {

    override val isCharacterPool: Boolean = true

    companion object {
        const val EXTRA_WORK_KEY = "workKey"
        const val EXTRA_BOOK_NAME = "bookName"
        const val EXTRA_BOOK_AUTHOR = "bookAuthor"
        const val EXTRA_BOOK_URL = "bookUrl"
        const val EXTRA_CHARACTER_ID = "characterId"
        const val EXTRA_CAST_ROLE_ID = "castRoleId"
    }
}
