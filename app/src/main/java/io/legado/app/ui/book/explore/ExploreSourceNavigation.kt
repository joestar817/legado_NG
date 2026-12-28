package io.legado.app.ui.book.explore

import android.content.Context
import android.os.Parcelable
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.help.source.isOpenableExploreCategory
import io.legado.app.ui.book.search.SearchGroupVisibility
import io.legado.app.ui.main.explore.buildExploreSourceFolders
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import io.legado.app.utils.stackTraceStr
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.parcelize.Parcelize
import org.json.JSONArray

private const val RECENT_SOURCE_LIMIT = 20
internal const val ALL_EXPLORE_SOURCES = "all"
internal const val RECENT_EXPLORE_SOURCES = "recent"

internal data class ExploreSourceGroup(
    val key: String,
    val label: String,
    val sources: List<BookSourcePart>,
)

// BookSourcePart 的相等性只有 URL。即使只改了名称，也要把新的分组快照交给面板。
internal class ExploreSourceOptions(
    val groups: List<ExploreSourceGroup> = emptyList(),
    val error: String? = null,
) {
    fun groupFor(savedKey: String?, currentUrl: String?): ExploreSourceGroup? {
        groups.firstOrNull { it.key == savedKey }?.let { return it }
        return groups.firstOrNull { group ->
            group.key != RECENT_EXPLORE_SOURCES && group.key != ALL_EXPLORE_SOURCES &&
                group.sources.any { it.bookSourceUrl == currentUrl }
        } ?: groups.firstOrNull { it.key == ALL_EXPLORE_SOURCES }
    }
}

internal fun buildExploreSourceOptions(
    sources: List<BookSourcePart>,
    groups: List<String>,
    recentUrls: List<String>,
    allLabel: String,
    recentLabel: String,
    ungroupedLabel: String,
): ExploreSourceOptions {
    val byUrl = sources.associateBy { it.bookSourceUrl }
    val recent = recentUrls.mapNotNull(byUrl::get)
    val folders = buildExploreSourceFolders(
        sources, SearchGroupVisibility.visibleGroups(groups), ungroupedLabel
    )
    return ExploreSourceOptions(buildList {
        if (recent.isNotEmpty()) add(ExploreSourceGroup(RECENT_EXPLORE_SOURCES, recentLabel, recent))
        add(ExploreSourceGroup(ALL_EXPLORE_SOURCES, allLabel, sources))
        folders.forEach { add(ExploreSourceGroup("group:${it.title}", it.title, it.sources)) }
    })
}

/** 仅在打开面板时订阅。书源范围、分组和排序与发现主页一致，不在切组时解析书源。 */
internal fun Context.exploreSourceOptions(): Flow<ExploreSourceOptions> =
    combine(appDb.bookSourceDao.flowExplore(), appDb.bookSourceDao.flowExploreGroups()) { sources, groups ->
        buildExploreSourceOptions(
            sources, groups, recentExploreUrls(),
            getString(R.string.all_source),
            getString(R.string.explore_recent_sources),
            getString(R.string.no_group),
        )
    }.flowOn(IO).catch { emit(ExploreSourceOptions(error = it.stackTraceStr)) }

private fun Context.recentExploreUrls(): List<String> {
    val value = getPrefString(PreferKey.exploreRecentSourceUrls) ?: return emptyList()
    val array = runCatching { JSONArray(value) }.getOrNull() ?: return emptyList()
    return List(array.length()) { array.optString(it) }.filter { it.isNotBlank() }.distinct()
}

internal fun Context.recordExploreSource(url: String) {
    val recent = recentExploreUrls()
    if (recent.firstOrNull() == url) return
    val ordered = listOf(url) + recent.filterNot { it == url }.take(RECENT_SOURCE_LIMIT - 1)
    putPrefString(PreferKey.exploreRecentSourceUrls, JSONArray(ordered).toString())
}

/** 页面被系统回收时只保存当前书源和定位信息，不保存书单和封面。 */
@Parcelize
internal data class ExploreVisit(
    val sourceUrl: String,
    val sourceName: String,
    val anchor: ExploreBookAnchor,
) : Parcelable

@Parcelize
internal data class ExploreBookAnchor(
    val kindUrl: String,
    val page: Int,
    val bookUrl: String?,
    val offset: Int,
    val layout: ExploreShowLayoutMode,
    val kindTitle: String? = null,
    val kindIndex: Int = -1,
) : Parcelable

internal fun ExploreShowUiState.visit(index: Int, offset: Int, layout: ExploreShowLayoutMode): ExploreVisit? {
    val url = source?.bookSourceUrl ?: return null
    val anchor = bookAnchor(index, offset, layout) ?: return null
    return ExploreVisit(url, sourceName, anchor)
}

internal fun ExploreShowUiState.bookAnchor(
    index: Int,
    offset: Int,
    layout: ExploreShowLayoutMode,
): ExploreBookAnchor? {
    val kindUrl = selectedKind?.url ?: return null
    // 返回原书源后，书单尚未加载完成就再次离开时，保留原页码和偏移。
    if (books.isEmpty() && restoreAnchor?.kindUrl == kindUrl) return restoreAnchor
    val bookUrl = books.getOrNull(index)?.bookUrl
    return ExploreBookAnchor(
        kindUrl, bookUrl?.let(bookPages::get) ?: firstLoadedPage, bookUrl, offset, layout,
        selectedKind.title, kinds.indexOfExploreKind(selectedKind),
    )
}

internal fun List<ExploreKind>.matchExploreKind(url: String, title: String?, index: Int = -1): ExploreKind? {
    fun ExploreKind.matches() = this.url == url && isOpenableExploreCategory()
    return getOrNull(index)?.takeIf { it.title == title && it.matches() }
        ?: firstOrNull { it.title == title && it.matches() }
        ?: firstOrNull { it.matches() }
}

internal fun List<ExploreKind>.resolveExploreKind(
    requestedUrl: String?,
    requestedName: String?,
    previous: ExploreBookAnchor?,
): ExploreKind? {
    // 外部明确传入的入口仍可直接打开。换源返回时只恢复本次解析后依旧存在的分类。
    if (!requestedUrl.isNullOrBlank()) {
        return matchExploreKind(requestedUrl, requestedName)
            ?: ExploreKind(title = requestedName.orEmpty(), url = requestedUrl)
    }
    return previous?.let { matchExploreKind(it.kindUrl, it.kindTitle, it.kindIndex) }
        ?: firstOrNull { it.isOpenableExploreCategory() }
}
