package io.legado.app.ui.book.info

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/** 只保存定位书籍和恢复列表所需的信息，目录、简介和书架状态重新从当前数据读取。 */
@Parcelize
internal data class BookInfoVisit(
    val bookUrl: String,
    val name: String,
    val author: String,
    val origin: String,
    val originName: String,
    val type: Int,
    val wasOnShelf: Boolean = false,
    val otherWorksOffset: Int? = null,
    val expandedWorks: List<String> = emptyList(),
    val chapterChanged: Boolean = false,
) : Parcelable

/** 仅用于详情页内的「其它作品」。原入口始终由系统的 Activity 栈管理。 */
internal class BookInfoNavigation(restored: List<BookInfoVisit> = emptyList()) {
    private val visits = ArrayList(restored)

    val current: BookInfoVisit? get() = visits.lastOrNull()
    val hasPrevious: Boolean get() = visits.size > 1

    fun updateCurrent(visit: BookInfoVisit) {
        if (visits.isEmpty()) visits.add(visit) else visits[visits.lastIndex] = visit
    }

    fun open(from: BookInfoVisit, target: BookInfoVisit): Boolean {
        // 同一个列表项连点时，第二个事件仍属于旧页面。允许从 B 主动再次访问 A。
        if (current?.bookUrl != from.bookUrl || target.bookUrl.isBlank() ||
            target.bookUrl == from.bookUrl
        ) return false
        updateCurrent(from)
        // 保留第一本和最近的访问，超限时仅淘汰最早的中间页。
        if (visits.size == MAX_VISITS) visits.removeAt(1)
        visits.add(target)
        return true
    }

    fun back(): BookInfoVisit? {
        if (!hasPrevious) return null
        visits.removeAt(visits.lastIndex)
        return visits.last()
    }

    fun savedState() = ArrayList(visits)

    companion object {
        const val MAX_VISITS = 24
    }
}
