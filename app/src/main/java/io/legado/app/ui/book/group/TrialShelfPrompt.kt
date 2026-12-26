package io.legado.app.ui.book.group

import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.help.book.isUserBookGroup
import io.legado.app.help.book.removeType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** 一次退出提示只处理打开它的那本试读书，切书后旧窗口不能操作新书。 */
internal class TrialShelfPrompt(
    book: Book,
    groupFlow: Flow<List<BookGroup>> = appDb.bookGroupDao.flowAll(),
    private val currentTrial: () -> Book?,
) {
    val bookName = book.name
    private val bookUrl = book.bookUrl
    val groups = groupFlow.map(::TrialShelfGroups).catch {
        AppLog.put("读取书架分组失败", it)
        emit(TrialShelfGroups(emptyList()))
    }

    fun currentBook(): Book? = currentTrial()?.takeIf { it.bookUrl == bookUrl }

    fun add(selection: Long): Book? {
        val book = currentBook() ?: return null
        // 不选分组时保留原来的入架行为，也不覆盖试读期间已有的分组。
        book.group = book.group or selection
        book.removeType(BookType.notShelf)
        book.save()
        return book
    }
}

internal class TrialShelfGroups(all: List<BookGroup>) {
    val options = all.filter { isUserBookGroup(it.groupId) }
    val mask = options.fold(0L) { bits, group -> bits or group.groupId }
    val ungroupedHidden = all.any { it.groupId == BookGroup.IdNoGroup && !it.show }
}
