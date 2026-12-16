package io.legado.app.ui.widget

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupWindow
import androidx.annotation.DrawableRes
import androidx.appcompat.view.menu.MenuItemImpl
import androidx.appcompat.widget.ActionMenuView
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgGlassStyle
import io.legado.app.ui.design.components.compose.resolveNgFloatingGlassStyle
import io.legado.app.ui.design.theme.NgThemeSnapshot
import io.legado.app.ui.design.theme.NgThemeResolver
import io.legado.app.utils.dpToPx

private typealias OverflowPopupPresenter = (
    anchor: View,
    menu: Menu,
    itemIds: List<Int>,
    onItemClick: (MenuItem) -> Unit
) -> PopupWindow?

object NgMenuPopup {

    private const val DEFAULT_WIDTH_DP = 0

    private class NativeOverflowBinding(
        val menu: Menu,
        val includeSubMenus: Boolean,
        val prepareMenu: () -> Unit,
        val onItemClick: (MenuItem) -> Unit,
        val popupPresenter: OverflowPopupPresenter?
    ) {
        val dragListener = NgOverflowMenuTouchListener(::open)

        fun open(anchor: View): PopupWindow? {
            val ids = preparedOverflowItemIds(menu, includeSubMenus, prepareMenu)
            if (ids.isEmpty()) return null
            return if (popupPresenter != null) {
                popupPresenter.invoke(anchor, menu, ids, onItemClick)
            } else {
                show(anchor = anchor, menu = menu, itemIds = ids, onItemClick = onItemClick)
            }
        }
    }

    fun bindToolbarMenu(
        context: Context,
        toolbar: Toolbar?,
        menu: Menu,
        prepareMenu: () -> Unit = {},
        includeOverflowSubMenus: Boolean = false,
        onItemClick: (MenuItem) -> Unit
    ) {
        if (toolbar == null) return
        bindActionSubMenus(context, menu, prepareMenu, onItemClick)
        bindOverflowMenu(
            toolbar = toolbar,
            menu = menu,
            prepareMenu = prepareMenu,
            onItemClick = onItemClick,
            popupPresenter = null,
            includeSubMenus = includeOverflowSubMenus
        )
    }

    fun bindReadingToolbarMenu(
        context: Context,
        toolbar: Toolbar?,
        menu: Menu,
        themeSnapshotProvider: () -> NgThemeSnapshot,
        glassStyleProvider: (() -> NgGlassStyle)? = null,
        prepareMenu: () -> Unit = {},
        onItemClick: (MenuItem) -> Unit
    ) {
        if (toolbar == null) return
        bindActionSubMenus(context, menu, prepareMenu, onItemClick)
        bindOverflowMenu(
            toolbar = toolbar,
            menu = menu,
            prepareMenu = prepareMenu,
            onItemClick = onItemClick,
            popupPresenter = { anchor, popupMenu, itemIds, click ->
                val items = popupMenu.toPopupItems(itemIds = itemIds)
                if (items.isEmpty()) null else {
                    val themeSnapshot = themeSnapshotProvider()
                    NgReadingActionPopup(
                        context = anchor.context,
                        items = items,
                        themeSnapshot = themeSnapshot,
                        glassStyle = glassStyleProvider?.invoke()
                            ?: resolveNgFloatingGlassStyle(themeSnapshot),
                    ) { item ->
                        (item.payload as? MenuItem)?.let(click)
                    }.also { it.show(anchor) }
                }
            }
        )
    }

    fun show(
        anchor: View,
        menu: Menu,
        widthDp: Int = DEFAULT_WIDTH_DP,
        itemIds: List<Int>? = null,
        includeInvisible: Boolean = false,
        headerTitle: CharSequence? = null,
        onItemClick: (MenuItem) -> Unit
    ): NgActionPopup? {
        val items = menu.toPopupItems(
            itemIds = itemIds,
            includeInvisible = includeInvisible
        )
        if (items.isEmpty()) return null
        return NgActionPopup(
            context = anchor.context,
            items = items,
            widthDp = widthDp,
            headerTitle = headerTitle
        ) { item ->
            (item.payload as? MenuItem)?.let { menuItem ->
                val subMenu = menuItem.subMenu
                if (subMenu == null) {
                    onItemClick(menuItem)
                } else {
                    show(
                        anchor = anchor,
                        menu = subMenu,
                        widthDp = widthDp,
                        headerTitle = menuItem.title,
                        onItemClick = onItemClick
                    )
                }
            }
        }.also { it.show(anchor) }
    }

    fun Menu.toPopupItems(
        itemIds: List<Int>? = null,
        includeInvisible: Boolean = false
    ): List<NgActionPopupItem> {
        val orderedItems = if (itemIds == null) {
            (0 until size()).map { getItem(it) }
        } else {
            itemIds.mapNotNull { id -> findItem(id) }
        }
        var previousGroup = Menu.NONE
        return orderedItems
            .filter { includeInvisible || it.isVisible }
            .mapIndexed { index, item ->
                val groupChanged = index > 0 &&
                    item.groupId != previousGroup &&
                    item.groupId != Menu.NONE
                previousGroup = item.groupId
                val iconRes = item.defaultIconRes()
                NgActionPopupItem(
                    itemId = item.itemId,
                    title = item.title,
                    iconRes = iconRes,
                    iconDrawable = item.icon.takeIf { iconRes == 0 },
                    checked = item.isChecked,
                    reserveIndicatorSpace = item.isCheckable,
                    hasSubMenu = item.subMenu != null,
                    dividerBefore = groupChanged,
                    payload = item
                )
            }
    }

    private fun bindActionSubMenus(
        context: Context,
        menu: Menu,
        prepareMenu: () -> Unit,
        onItemClick: (MenuItem) -> Unit
    ) {
        for (index in 0 until menu.size()) {
            val item = menu.getItem(index)
            val subMenu = item.subMenu ?: continue
            if (!item.isVisible || !item.wantsActionButton()) continue
            item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            item.actionView = createToolbarActionView(
                context = context,
                icon = item.icon,
                iconRes = item.defaultIconRes().takeIf { it != 0 },
                contentDescription = item.title
            ) { anchor ->
                prepareMenu()
                show(
                    anchor = anchor,
                    menu = subMenu,
                    onItemClick = onItemClick
                )
            }
        }
    }

    private fun createToolbarActionView(
        context: Context,
        icon: Drawable?,
        @DrawableRes iconRes: Int?,
        contentDescription: CharSequence?,
        onClick: (View) -> Unit
    ): View {
        return ImageButton(context).apply {
            val drawable = icon ?: iconRes?.let { ContextCompat.getDrawable(context, it) }
            setImageDrawable(drawable?.mutate())
            setColorFilter(NgThemeResolver.resolve(context).colors.onTopBar)
            this.contentDescription = contentDescription
            background = toolbarItemBackground(context)
            scaleType = ImageView.ScaleType.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick(it) }
            layoutParams = ViewGroup.LayoutParams(48.dpToPx(), 48.dpToPx())
        }
    }

    private fun MenuItem.isOverflowCandidate(includeSubMenus: Boolean): Boolean =
        itemId != R.id.menu_more &&
            !wantsActionButton() &&
            (subMenu == null || includeSubMenus) &&
            actionView == null

    internal fun preparedOverflowItemIds(
        menu: Menu,
        includeSubMenus: Boolean,
        prepareMenu: () -> Unit
    ): List<Int> {
        // 书源操作和云端进度在创建菜单后才确定可见性。
        prepareMenu()
        return buildList {
            for (index in 0 until menu.size()) {
                val item = menu.getItem(index)
                if (item.isVisible && item.isOverflowCandidate(includeSubMenus)) add(item.itemId)
            }
        }
    }

    private fun bindOverflowMenu(
        toolbar: Toolbar,
        menu: Menu,
        prepareMenu: () -> Unit,
        onItemClick: (MenuItem) -> Unit,
        popupPresenter: OverflowPopupPresenter?,
        includeSubMenus: Boolean = false
    ) {
        val hasLayoutListener = toolbar.getTag(R.id.menu_more) is NativeOverflowBinding
        // 初次绑定只检查菜单结构。候选项可能暂时全部隐藏。
        if (!hasLayoutListener) {
            val hasOverflow = (0 until menu.size()).any { menu.getItem(it).isOverflowCandidate(includeSubMenus) }
            if (!hasOverflow) return
        }
        toolbar.setTag(
            R.id.menu_more,
            NativeOverflowBinding(
                menu = menu,
                includeSubMenus = includeSubMenus,
                prepareMenu = prepareMenu,
                onItemClick = onItemClick,
                popupPresenter = popupPresenter
            )
        )
        if (!hasLayoutListener) {
            toolbar.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                (view as? Toolbar)?.bindNativeOverflowButton()
            }
        }
        toolbar.post { toolbar.bindNativeOverflowButton() }
    }

    private fun Toolbar.bindNativeOverflowButton() {
        val binding = getTag(R.id.menu_more) as? NativeOverflowBinding ?: return
        val button = findActionMenuView()?.findNativeOverflowButton() ?: return
        button.setOnClickListener { binding.open(it) }
        // AppCompat 另有拖出按钮打开原生菜单的触摸监听。布局更新时复用同一个手势状态。
        button.setOnTouchListener(binding.dragListener)
    }

    internal fun dispatchMenuKey(toolbar: Toolbar?, event: KeyEvent): Boolean {
        if (toolbar == null || event.keyCode != KeyEvent.KEYCODE_MENU) return false
        val binding = toolbar.getTag(R.id.menu_more) as? NativeOverflowBinding ?: return false
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
            val button = toolbar.findActionMenuView()?.findNativeOverflowButton()
            if (button != null && button.isShown && button.isEnabled) binding.open(button)
        }
        return true
    }

    private fun ViewGroup.findActionMenuView(): ActionMenuView? {
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child is ActionMenuView) return child
            if (child is ViewGroup) {
                child.findActionMenuView()?.let { return it }
            }
        }
        return null
    }

    private fun ActionMenuView.findNativeOverflowButton(): View? {
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            val layoutParams = child.layoutParams as? ActionMenuView.LayoutParams
            if (layoutParams?.isOverflowButton == true) {
                return child
            }
        }
        return null
    }

    private fun toolbarItemBackground(context: Context): Drawable? {
        val outValue = TypedValue()
        context.theme.resolveAttribute(android.R.attr.actionBarItemBackground, outValue, true)
        return ContextCompat.getDrawable(context, outValue.resourceId)
    }

    @Suppress("RestrictedApi")
    private fun MenuItem.wantsActionButton(): Boolean =
        (this as? MenuItemImpl)?.let { item ->
            item.requiresActionButton() || item.requestsActionButton()
        } == true

    @DrawableRes
    private fun MenuItem.defaultIconRes(): Int {
        return when (itemId) {
            R.id.menu_add,
            R.id.menu_add_book_source,
            R.id.menu_add_replace_rule -> R.drawable.ic_menu_tabler_plus
            R.id.menu_log, R.id.menu_show_web_log -> R.drawable.ic_menu_tabler_file_text
            R.id.menu_network_log -> R.drawable.ic_menu_tabler_activity
            R.id.menu_close -> R.drawable.ic_menu_tabler_x
            R.id.menu_refresh,
            R.id.menu_web_refresh,
            R.id.menu_rss_refresh,
            R.id.menu_refresh_sort,
            R.id.menu_refresh_explore,
            R.id.menu_update_toc -> R.drawable.ic_menu_tabler_refresh
            R.id.menu_import_local, R.id.menu_export_folder -> R.drawable.ic_menu_tabler_folder_open
            R.id.menu_import_onLine, R.id.menu_get_progress -> R.drawable.ic_menu_tabler_cloud_download
            R.id.menu_import_qr -> R.drawable.ic_menu_tabler_qrcode
            R.id.menu_import_default, R.id.menu_restore_temporary -> R.drawable.ic_menu_tabler_restore
            R.id.menu_help -> R.drawable.ic_menu_tabler_help
            R.id.menu_group, R.id.menu_book_group -> R.drawable.ic_menu_tabler_folder
            R.id.menu_group_manage -> R.drawable.ic_menu_tabler_settings
            R.id.menu_add_group -> R.drawable.ic_menu_tabler_folder_plus
            R.id.menu_remove_group -> R.drawable.ic_menu_tabler_folder_minus
            R.id.menu_clear_group -> R.drawable.ic_menu_tabler_folder_x
            R.id.menu_auto_group -> R.drawable.ic_menu_tabler_folder_sparkle
            R.id.menu_search_scope -> R.drawable.ic_menu_tabler_folders
            R.id.menu_group_null -> R.drawable.ic_menu_tabler_folder_off
            R.id.menu_enabled_explore_group, R.id.menu_enable_explore -> R.drawable.ic_menu_tabler_compass
            R.id.menu_disabled_explore_group, R.id.menu_disable_explore -> R.drawable.ic_menu_tabler_compass_off
            R.id.action_sort, R.id.menu_sort -> R.drawable.ic_menu_tabler_sort_descending
            R.id.menu_sort_desc,
            R.id.menu_reverse_toc,
            R.id.menu_reverse_content -> R.drawable.ic_menu_tabler_arrows_up_down
            R.id.menu_sort_manual -> R.drawable.ic_menu_tabler_grip_vertical
            R.id.menu_sort_auto -> R.drawable.ic_menu_tabler_sparkles
            R.id.menu_sort_name -> R.drawable.ic_menu_tabler_sort_ascending_letters
            R.id.menu_sort_url -> R.drawable.ic_menu_tabler_link
            R.id.menu_sort_time -> R.drawable.ic_menu_tabler_clock
            R.id.menu_sort_respondTime -> R.drawable.ic_menu_tabler_gauge
            R.id.menu_sort_enable -> R.drawable.ic_menu_tabler_toggle_right
            R.id.menu_enabled_group,
            R.id.menu_enable_selection,
            R.id.menu_can_update,
            R.id.menu_update_enable,
            R.id.menu_enable -> R.drawable.ic_menu_tabler_circle_check
            R.id.menu_show_disabled -> R.drawable.ic_menu_tabler_eye
            R.id.menu_disabled_group,
            R.id.menu_disable_selection,
            R.id.menu_disable_source,
            R.id.menu_update_disable -> R.drawable.ic_menu_tabler_ban
            R.id.menu_group_login -> R.drawable.ic_menu_tabler_lock
            R.id.menu_login -> R.drawable.ic_menu_tabler_login_2
            R.id.menu_export_selection,
            R.id.menu_export_all,
            R.id.menu_export_bookmark,
            R.id.menu_export -> R.drawable.ic_menu_tabler_file_export
            R.id.menu_share_source, R.id.menu_share_it, R.id.menu_share_str -> R.drawable.ic_menu_tabler_share
            R.id.menu_check_source -> R.drawable.ic_menu_tabler_file_check
            R.id.menu_check_selected_interval -> R.drawable.ic_select_interval
            R.id.menu_top_sel, R.id.menu_top -> R.drawable.ic_menu_tabler_arrow_bar_to_up
            R.id.menu_bottom_sel, R.id.menu_bottom -> R.drawable.ic_menu_tabler_arrow_bar_to_down
            R.id.menu_del_selection,
            R.id.menu_del,
            R.id.menu_delete,
            R.id.menu_delete_source,
            R.id.menu_delete_alert,
            R.id.menu_del_group,
            R.id.menu_del_all,
            R.id.menu_clear -> R.drawable.ic_book_info_delete
            R.id.menu_clear_cache -> R.drawable.ic_menu_tabler_eraser
            R.id.menu_edit,
            R.id.menu_edit_source,
            R.id.menu_edit_content,
            R.id.menu_fullscreen_edit -> R.drawable.ic_menu_tabler_edit
            R.id.menu_copy_video_url,
            R.id.menu_copy_book_url,
            R.id.menu_copy_toc_url,
            R.id.menu_copy_url,
            R.id.menu_copy_source,
            R.id.menu_copy_rule,
            R.id.menu_copy_all -> R.drawable.ic_menu_tabler_copy
            R.id.menu_share_qr -> R.drawable.ic_menu_tabler_share_2
            R.id.menu_catalog, R.id.menu_toc_src, R.id.menu_list_src -> R.drawable.ic_menu_tabler_list_details
            R.id.menu_split_long_chapter -> R.drawable.ic_menu_tabler_scissors
            R.id.menu_load_word_count -> R.drawable.ic_menu_tabler_text_size
            R.id.menu_use_replace, R.id.menu_effective_replaces -> R.drawable.ic_menu_tabler_replace
            R.id.menu_search_src -> R.drawable.ic_menu_tabler_file_code
            R.id.menu_book_src -> R.drawable.ic_menu_tabler_book_2
            R.id.menu_content_src -> R.drawable.ic_menu_tabler_file_text_code
            R.id.menu_source_manage -> R.drawable.ic_menu_tabler_books
            R.id.menu_debug_source -> R.drawable.ic_menu_tabler_bug
            R.id.menu_export_web_dav,
            R.id.menu_upload,
            R.id.menu_cover_progress -> R.drawable.ic_menu_tabler_cloud_upload
            R.id.menu_export_pics_file, R.id.menu_manga_color_filter -> R.drawable.ic_menu_tabler_photo
            R.id.menu_export_charset, R.id.menu_set_charset -> R.drawable.ic_menu_tabler_language
            R.id.menu_export_file_name,
            R.id.menu_export_type,
            R.id.menu_enable_custom_export -> R.drawable.ic_menu_tabler_adjustments_horizontal
            R.id.menu_export_no_chapter_name, R.id.menu_parallel_export -> R.drawable.ic_menu_tabler_align_left
            R.id.menu_add_bookmark -> R.drawable.ic_menu_tabler_bookmark_plus
            R.id.menu_bookmark -> R.drawable.ic_menu_tabler_bookmark
            R.id.menu_switch_layout -> R.drawable.ic_menu_tabler_layout_grid
            R.id.menu_read_record -> R.drawable.ic_menu_tabler_history
            R.id.menu_aloud -> R.drawable.ic_menu_tabler_volume
            R.id.menu_open_in_browser,
            R.id.menu_browser_open,
            R.id.menu_browser -> R.drawable.ic_menu_tabler_world
            R.id.menu_full_screen -> R.drawable.ic_menu_tabler_arrows_maximize
            R.id.menu_config_settings, R.id.menu_server_config -> R.drawable.ic_menu_tabler_settings_2
            R.id.menu_change_theme -> R.drawable.ic_menu_tabler_palette
            R.id.menu_format_code -> R.drawable.ic_menu_tabler_code
            R.id.menu_auto_wrap -> R.drawable.ic_menu_tabler_text_wrap
            R.id.menu_enable_review -> R.drawable.ic_menu_tabler_message_circle
            else -> titleFallbackIconRes()
        }
    }

    @DrawableRes
    private fun MenuItem.titleFallbackIconRes(): Int {
        val text = title?.toString().orEmpty()
        return when {
            text.contains("网络日志") -> R.drawable.ic_menu_tabler_activity
            text.contains("调试日志") || text.contains("日志") -> R.drawable.ic_menu_tabler_file_text
            text.contains("校验") -> R.drawable.ic_menu_tabler_file_check
            text.contains("刷新") || text.contains("更新") -> R.drawable.ic_menu_tabler_refresh
            text.contains("复制") || text.contains("拷贝") -> R.drawable.ic_menu_tabler_copy
            text.contains("删除") || text.contains("清空") -> R.drawable.ic_book_info_delete
            text.contains("编辑") -> R.drawable.ic_menu_tabler_edit
            text.contains("分享") -> R.drawable.ic_menu_tabler_share
            text.contains("导出") -> R.drawable.ic_menu_tabler_file_export
            text.contains("导入") -> R.drawable.ic_menu_tabler_file_import
            text.contains("登录") -> R.drawable.ic_menu_tabler_login_2
            text.contains("置顶") -> R.drawable.ic_menu_tabler_arrow_bar_to_up
            text.contains("置底") -> R.drawable.ic_menu_tabler_arrow_bar_to_down
            text.contains("排序") -> R.drawable.ic_menu_tabler_sort_descending
            text.contains("分组") -> R.drawable.ic_menu_tabler_folders
            text.contains("目录") -> R.drawable.ic_menu_tabler_list_details
            text.contains("书签") -> R.drawable.ic_menu_tabler_bookmark
            text.contains("替换") -> R.drawable.ic_menu_tabler_replace
            text.contains("字数") -> R.drawable.ic_menu_tabler_text_size
            text.contains("反转") -> R.drawable.ic_menu_tabler_arrows_up_down
            text.contains("缓存") -> R.drawable.ic_menu_tabler_download
            text.contains("上传") -> R.drawable.ic_menu_tabler_cloud_upload
            text.contains("浏览器") -> R.drawable.ic_menu_tabler_world
            text.contains("全屏") -> R.drawable.ic_menu_tabler_arrows_maximize
            text.contains("朗读") -> R.drawable.ic_menu_tabler_volume
            text.contains("收藏") -> R.drawable.ic_menu_tabler_star
            text.contains("启用") || text.contains("允许") -> R.drawable.ic_menu_tabler_circle_check
            text.contains("禁用") -> R.drawable.ic_menu_tabler_ban
            text.contains("关闭") -> R.drawable.ic_menu_tabler_x
            else -> 0
        }
    }
}
