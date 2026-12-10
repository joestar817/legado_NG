package io.legado.app.help.config

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString

internal enum class ReadBottomTool(
    val key: String,
    @StringRes val titleRes: Int,
    @DrawableRes val iconRes: Int,
) {
    CATALOG("catalog", R.string.chapter_list, R.drawable.ic_manga_menu_catalog),
    READ_ALOUD("read_aloud", R.string.read_aloud, R.drawable.ic_read_menu_aloud),
    INTERFACE("interface", R.string.interface_setting, R.drawable.ic_read_menu_interface),
    MORE("more", R.string.more, R.drawable.ic_manga_menu_settings),
    PAGE_TURNING("page_turning", R.string.read_settings_tab_page, R.drawable.ic_read_menu_page_turning),
    CONTENT("content", R.string.content, R.drawable.ic_read_menu_content),
    FLOATING("floating", R.string.read_menu_floating, R.drawable.ic_read_menu_floating),
    CHARACTERS("characters", R.string.read_bottom_characters, R.drawable.ic_read_menu_characters),
    SCROLL("scroll", R.string.read_menu_scroll, R.drawable.ic_auto_page),
    AI("ai", R.string.read_bottom_ai, R.drawable.ic_read_aloud_mode_settings),
}

internal object ReadBottomToolbarSettings {
    private const val AI_ENABLED = "readBottomToolbarAiEnabled"
    private const val TOOLS_PER_ROW = 4
    const val capacity = 8
    val configurableTools = ReadBottomTool.entries.filterNot { it == ReadBottomTool.MORE }
    private val defaultHiddenTools = ReadBottomTool.entries.drop(TOOLS_PER_ROW).toSet()

    fun hiddenTools(context: Context): Set<ReadBottomTool> {
        val saved = context.getPrefString(PreferKey.readBottomToolbarHidden) ?: return defaultHiddenTools
        val keys = saved.split(',')
        val hidden = configurableTools.filter { it.key in keys }.toSet()
        return withDefaultSlot(if (context.getPrefBoolean(AI_ENABLED, false)) hidden else hidden + ReadBottomTool.AI)
    }

    fun saveHiddenTools(context: Context, tools: Set<ReadBottomTool>) {
        val keys = configurableTools.filter { it in tools }.joinToString(",") { it.key }
        context.defaultSharedPreferences.edit()
            .putString(PreferKey.readBottomToolbarHidden, keys)
            .putBoolean(AI_ENABLED, ReadBottomTool.AI !in tools)
            .apply()
    }

    fun order(context: Context): List<ReadBottomTool> {
        val saved = context.getPrefString(PreferKey.readBottomToolbarOrder).orEmpty().split(',')
            .mapNotNull { key -> ReadBottomTool.entries.find { it.key == key } }
        return (saved + ReadBottomTool.entries).distinct()
    }

    fun saveOrder(context: Context, tools: List<ReadBottomTool>) {
        context.putPrefString(PreferKey.readBottomToolbarOrder, tools.joinToString(",") { it.key })
    }

    fun visibleRows(
        hidden: Set<ReadBottomTool> = defaultHiddenTools,
        order: List<ReadBottomTool> = ReadBottomTool.entries,
    ): List<List<ReadBottomTool>> {
        val effectiveHidden = withDefaultSlot(hidden)
        val visible = order.filter { it == ReadBottomTool.MORE || it !in effectiveHidden }
        val withinCapacity = if (visible.size > capacity) {
            val overflow = visible.filterNot { it == ReadBottomTool.MORE }.drop(capacity - 1).toSet()
            visible.filterNot(overflow::contains)
        } else visible
        return withinCapacity.chunked(TOOLS_PER_ROW)
    }

    fun needsReplacement(hidden: Set<ReadBottomTool>, tool: ReadBottomTool): Boolean =
        ReadBottomTool.entries.count { it !in updateVisibility(hidden, tool, true) } > capacity

    fun replace(
        hidden: Set<ReadBottomTool>,
        order: List<ReadBottomTool>,
        removed: ReadBottomTool,
        added: ReadBottomTool,
    ): Pair<Set<ReadBottomTool>, List<ReadBottomTool>> {
        val replacedOrder = buildList {
            order.forEach { tool ->
                if (tool == removed) add(added)
                if (tool != added) add(tool)
            }
        }
        return updateVisibility(hidden + removed, added, true) to replacedOrder
    }

    fun updateVisibility(
        hidden: Set<ReadBottomTool>,
        tool: ReadBottomTool,
        visible: Boolean,
    ): Set<ReadBottomTool> {
        if (!visible) return withDefaultSlot(hidden) + tool
        val updated = hidden - tool
        return when (tool) {
            ReadBottomTool.CHARACTERS -> updated + ReadBottomTool.SCROLL
            ReadBottomTool.SCROLL -> updated + ReadBottomTool.CHARACTERS
            else -> withDefaultSlot(updated)
        }
    }

    fun shortcuts(hidden: Set<ReadBottomTool>): List<ReadBottomTool> {
        val effectiveHidden = withDefaultSlot(hidden)
        return configurableTools.filter { it in effectiveHidden }
    }

    private fun withDefaultSlot(hidden: Set<ReadBottomTool>): Set<ReadBottomTool> =
        if (ReadBottomTool.CHARACTERS in hidden || ReadBottomTool.SCROLL in hidden) hidden
        else hidden + ReadBottomTool.SCROLL
}
