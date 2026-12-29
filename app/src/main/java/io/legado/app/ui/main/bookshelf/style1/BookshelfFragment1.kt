package io.legado.app.ui.main.bookshelf.style1

import android.os.Bundle
import android.view.View
import android.widget.Scroller
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.databinding.FragmentBookshelf1Binding
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.BookshelfFloatingDockConfig
import io.legado.app.help.config.BookshelfFloatingDockSearchPosition
import io.legado.app.help.config.BookshelfHomeMode
import io.legado.app.help.config.BookshelfTopBarStyle
import io.legado.app.help.config.MainPageSwipeStyle
import io.legado.app.ui.about.ReadRecordActivity
import io.legado.app.ui.book.group.GroupManageDialog
import io.legado.app.ui.book.info.BookInfoActivity
import io.legado.app.ui.book.manage.BookshelfManageActivity
import io.legado.app.ui.book.search.SearchActivity
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.main.MainPagePager
import io.legado.app.ui.main.MainPagePainter
import io.legado.app.ui.main.bookshelf.BaseBookshelfFragment
import io.legado.app.ui.main.bookshelf.BookshelfDockGroup
import io.legado.app.ui.main.bookshelf.style1.books.BooksFragment
import io.legado.app.ui.main.pageSwipeReleaseDuration
import io.legado.app.ui.main.pageSwipeSettleInterpolator
import io.legado.app.ui.main.shouldRegrabBookshelfSwipe
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuItem
import io.legado.app.ui.design.components.compose.NgMenuSelectionStyle
import io.legado.app.utils.dpToPx
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.ui.main.bookshelf.motion.ShelfCoverAnchor
import io.legado.app.ui.main.bookshelf.motion.openShelfBook
import io.legado.app.utils.statusBarHeight
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.collections.set

/**
 * 书架界面
 */
class BookshelfFragment1() : BaseBookshelfFragment(R.layout.fragment_bookshelf1) {

    companion object {
        private const val SORT_MENU_ID_OFFSET = 1000
        private val sortValues = intArrayOf(4, 0, 1, 2, 3, 5)
    }

    constructor(position: Int) : this() {
        val bundle = Bundle()
        bundle.putInt("position", position)
        arguments = bundle
    }

    private val binding by viewBinding(FragmentBookshelf1Binding::bind)
    private val bookGroups = mutableListOf<BookGroup>()
    private val fragmentMap = hashMapOf<Long, BooksFragment>()
    private var activeBooksFragment: BooksFragment? = null
    private class GroupSwipe(
        val direction: Int,
        val targetIndex: Int,
        val current: BooksFragment,
        val target: BooksFragment,
        val width: Int,
        var offset: Float = 0f,
        var dragStartOffset: Float = 0f,
        var releaseCommit: Boolean = false,
    ) {
        val settleOffset: Int get() = if (releaseCommit) -direction * width else 0

        fun clearEffects() {
            current.groupPage.clear()
            target.groupPage.clear()
        }
    }
    private val groupPainter by lazy { MainPagePainter() }
    private var groupSwipe: GroupSwipe? = null
    private var groupSwipeFrame: Runnable? = null
    private var pendingGroupSelection = false
    private var groupGridBooks: List<Book> = emptyList()
    private var groupGridCustomGroupMask: Long = 0L
    private var groupGridFolders by mutableStateOf<List<BookshelfGroupFolder>>(emptyList())
    private var groupGridBottomInsetPx by mutableIntStateOf(0)
    private var groupGridScrollToTopToken by mutableLongStateOf(0L)
    private var showGroupGrid by mutableStateOf(
        AppConfig.bookshelfHomeMode == BookshelfHomeMode.GROUP_GRID
    )
    private var dockGroups by mutableStateOf<List<BookshelfDockGroup>>(emptyList())
    private var selectedGroupIndex by mutableIntStateOf(0)
    private var dockTopDistancePx by mutableIntStateOf(0)
    private var dockContentTopInsetPx by mutableIntStateOf(0)
    private var dockTransparency by mutableIntStateOf(
        BookshelfFloatingDockConfig.DEFAULT_TRANSPARENCY_PERCENT
    )
    private var dockSearchPosition by mutableStateOf(
        BookshelfFloatingDockSearchPosition.LEFT
    )
    private var configuredTopBarStyle by mutableStateOf(
        AppConfig.bookshelfTopBarStyle
    )
    override val groupId: Long get() = selectedGroup?.groupId ?: 0

    override val books: List<Book>
        get() {
            val fragment = fragmentMap[groupId]
            return fragment?.getBooks() ?: emptyList()
        }

    override var onlyUpdateRead = false
    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        pendingGroupSelection = true
        initView()
        initBookGroupData()
    }

    private val selectedGroup: BookGroup?
        get() = bookGroups.getOrNull(selectedGroupIndex)

    private fun initView() {
        updateFloatingDockSettings()
        binding.bookshelfPageContainer.addOnLayoutChangeListener { container, left, top, right, bottom,
                                                                  oldLeft, oldTop, oldRight, oldBottom ->
            if ((right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) &&
                resetGroupSwipe()
            ) {
                pendingGroupSelection = true
                // The Activity handles configuration changes without recreating this view.
                // Leave fragment transactions until after the current layout traversal.
                container.post {
                    if (view != null && binding.bookshelfPageContainer === container &&
                        isResumed && !childFragmentManager.isStateSaved &&
                        pendingGroupSelection && groupSwipe == null
                    ) selectedGroup?.let(::showGroupFragment)
                }
            }
        }
        binding.bookshelfScreen.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
        binding.bookshelfScreen.setContent {
            NgAppTheme {
                BookshelfScreen(
                    dockGroups = dockGroups,
                    selectedGroupIndex = selectedGroupIndex,
                    groupGridMode = showGroupGrid,
                    configuredTopBarStyle = configuredTopBarStyle,
                    dockTopDistancePx = dockTopDistancePx,
                    dockContentTopInsetPx = dockContentTopInsetPx,
                    dockTransparency = dockTransparency,
                    dockSearchPosition = dockSearchPosition,
                    onSearchClick = {
                        SearchActivity.start(requireContext(), null)
                    },
                    onGroupClick = { index ->
                        selectGroup(index, showReselectionFeedback = true)
                    },
                    onGroupLongClick = { index ->
                        bookGroups.getOrNull(index)?.let { group ->
                            if (group.groupId != BookGroup.IdRoot) {
                                showDialogFragment(GroupManageDialog.forEdit(group))
                            }
                        }
                    },
                    onManageClick = ::openBookshelfManage,
                    onOpenSortMenu = ::sortMenuItems,
                    onSortMenuItemClick = { itemId ->
                        updateBookSort(itemId - SORT_MENU_ID_OFFSET)
                    },
                    onMenuItemClick = ::onBookshelfMenuItemClick,
                    onFloatingDockBoundsChanged = { bounds ->
                        binding.bookshelfScreen.setTag(R.id.bookshelf_floating_dock, bounds)
                    },
                )
            }
        }
        binding.bookshelfGroupGrid.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
        binding.bookshelfGroupGrid.setContent {
            NgAppTheme {
                val bottomInset = with(LocalDensity.current) {
                    groupGridBottomInsetPx.toDp()
                }
                BookshelfGroupGrid(
                    folders = groupGridFolders,
                    bottomInset = bottomInset,
                    scrollToTopToken = groupGridScrollToTopToken,
                    onOpenBook = ::openBookFromGroupGrid,
                    onOpenBookInfo = ::openBookInfoFromGroupGrid,
                )
            }
        }
        initGroupGridData()
    }

    private fun initGroupGridData() {
        (activity as? MainActivity)?.resolveFloatingBottomContentInset { inset ->
            groupGridBottomInsetPx = inset
        }
        viewLifecycleOwner.lifecycleScope.launch {
            appDb.bookDao.flowByGroup(BookGroup.IdAll)
                .catch { AppLog.put("书架分组网格加载书籍失败", it) }
                .collect { books ->
                    groupGridBooks = books
                    updateGroupGridFolders()
                }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            appDb.bookGroupDao.flowAll()
                .catch { AppLog.put("书架分组网格加载完整分组失败", it) }
                .collect { groups ->
                    groupGridCustomGroupMask = groups.customGroupMask()
                    updateGroupGridFolders()
                }
        }
        updateGroupGridVisibility()
    }

    private fun updateGroupGridFolders() {
        groupGridFolders = buildBookshelfGroupFolders(
            groups = bookGroups,
            books = groupGridBooks,
            allCustomGroupMask = groupGridCustomGroupMask,
        )
    }

    private fun openBookFromGroupGrid(book: Book, anchor: ShelfCoverAnchor) {
        openShelfBook(book, anchor)
    }

    private fun openBookInfoFromGroupGrid(book: Book) {
        startActivity<BookInfoActivity> {
            putExtra("name", book.name)
            putExtra("author", book.author)
        }
    }

    private fun updateGroupGridVisibility() {
        showGroupGrid = AppConfig.bookshelfHomeMode == BookshelfHomeMode.GROUP_GRID
        binding.bookshelfGroupGrid.isVisible = showGroupGrid
        binding.bookshelfPageContainer.isVisible = !showGroupGrid
    }

    fun back(): Boolean = false

    private fun updateFloatingDockSettings() {
        val displayMetrics = resources.displayMetrics
        dockContentTopInsetPx = requireContext().statusBarHeight
        val topGapPx = BookshelfFloatingDockConfig.resolveTopDistancePx(
            storedDistancePx = AppConfig.bookshelfFloatingDockTopDistancePx,
            screenWidthPx = displayMetrics.widthPixels,
            density = displayMetrics.density,
            statusBarHeightPx = dockContentTopInsetPx
        )
        dockTopDistancePx = BookshelfFloatingDockConfig.screenTopDistancePx(
            topGapPx = topGapPx,
            statusBarHeightPx = dockContentTopInsetPx
        )
        dockTransparency = AppConfig.bookshelfFloatingDockTransparency
        dockSearchPosition = AppConfig.bookshelfFloatingDockSearchPosition
        configuredTopBarStyle = AppConfig.bookshelfTopBarStyle
    }

    override fun onResume() {
        super.onResume()
        updateFloatingDockSettings()
        if (bookGroups.isEmpty()) return
        val visibleGroupIndex = resolveVisibleGroupIndex(selectedGroupIndex)
        if (visibleGroupIndex != selectedGroupIndex) {
            selectGroup(visibleGroupIndex, force = true)
        } else if (
            (pendingGroupSelection || !isSelectedGroupMounted())
        ) {
            selectGroup(selectedGroupIndex, force = true)
        }
    }

    override fun onPause() {
        // Fragment lifecycle dispatch may already be inside a transaction. Clean up its
        // temporary neighbor through the normal selection path after resuming instead.
        if (resetGroupSwipe()) pendingGroupSelection = true
        super.onPause()
    }

    private fun openBookshelfManage() {
        startActivity<BookshelfManageActivity> {
            putExtra("groupId", groupId)
        }
    }

    private fun sortMenuItems(): List<NgExpandableActionMenuItem> {
        val currentSort = currentBookSort()
        return sortValues.map { sort ->
            NgExpandableActionMenuItem(
                itemId = SORT_MENU_ID_OFFSET + sort,
                titleRes = sortLabelRes(sort),
                iconRes = sortIconRes(sort),
                checked = sort == currentSort,
                selectionStyle = NgMenuSelectionStyle.COMPACT_CHECK,
            )
        }
    }

    private fun updateBookSort(sort: Int) {
        selectedGroup?.let { group ->
            if (group.bookSort >= 0) {
                group.bookSort = sort
                appDb.bookGroupDao.update(group)
            } else {
                AppConfig.bookshelfSort = sort
            }
        } ?: run {
            AppConfig.bookshelfSort = sort
        }
        upSort()
    }

    private fun currentBookSort(): Int {
        return selectedGroup?.getRealBookSort() ?: AppConfig.bookshelfSort
    }

    private fun sortLabelRes(sort: Int): Int {
        return when (sort) {
            1 -> R.string.bookshelf_px_1
            2 -> R.string.bookshelf_px_2
            3 -> R.string.bookshelf_px_3
            4 -> R.string.bookshelf_px_4
            5 -> R.string.bookshelf_px_5
            else -> R.string.bookshelf_px_0
        }
    }

    private fun sortIconRes(sort: Int): Int {
        return when (sort) {
            0 -> R.drawable.ic_menu_tabler_history
            1 -> R.drawable.ic_menu_tabler_clock
            2 -> R.drawable.ic_menu_tabler_sort_ascending_letters
            3 -> R.drawable.ic_menu_tabler_grip_vertical
            5 -> R.drawable.ic_menu_tabler_user
            else -> R.drawable.ic_menu_tabler_sort_descending
        }
    }

    private fun onBookshelfMenuItemClick(itemId: Int) {
        if (itemId == R.id.menu_read_record) {
            startActivity<ReadRecordActivity>()
        } else {
            handleBookshelfMenuItem(itemId)
        }
    }

    @Synchronized
    override fun upGroup(data: List<BookGroup>) {
        if (data.isEmpty()) {
            appDb.bookGroupDao.enableGroup(BookGroup.IdAll)
        } else {
            val visibleGroups = data
            if (visibleGroups != bookGroups) {
                val selectedGroupId = selectedGroup?.groupId
                resetGroupSwipe()
                bookGroups.clear()
                bookGroups.addAll(visibleGroups)
                dockGroups = visibleGroups.map { group ->
                    BookshelfDockGroup(
                        groupId = group.groupId,
                        name = group.groupName,
                    )
                }
                updateGroupGridFolders()
                selectSavedGroup(selectedGroupId)
            }
        }
    }

    override fun upSort() {
        updateGroupFragments()
    }

    private fun selectSavedGroup(selectedGroupId: Long?) {
        if (bookGroups.isEmpty()) return
        val targetPosition = resolveUpdatedBookshelfGroupIndex(
            groups = bookGroups,
            selectedGroupId = selectedGroupId,
            savedPosition = AppConfig.saveTabPosition,
        )
        selectGroup(targetPosition, force = true)
    }

    private fun resolveVisibleGroupIndex(index: Int): Int {
        return index.coerceIn(0, bookGroups.lastIndex)
    }

    fun canSwipeGroup(direction: Int): Boolean =
        view != null && isResumed && !showGroupGrid && !childFragmentManager.isStateSaved &&
            direction in listOf(-1, 1) && selectedGroupIndex + direction in bookGroups.indices

    /** Complete the pending landing, or grab the pair for a drag directed back into it. */
    internal fun prepareGroupSwipe(direction: Int? = null): Int {
        if (!isResumed || childFragmentManager.isStateSaved) return 0
        val swipe = groupSwipe
        if (swipe != null && groupSwipeFrame != null) {
            if (shouldRegrabBookshelfSwipe(direction, swipe.direction, swipe.releaseCommit) &&
                abs(swipe.settleOffset - swipe.offset) > 2.dpToPx()
            ) {
                stopGroupSwipeAnimation()
                swipe.dragStartOffset = swipe.offset
                return swipe.direction
            }
            completeGroupSwipe(swipe)
        } else if (resetGroupSwipe() || pendingGroupSelection) {
            selectedGroup?.let(::showGroupFragment)
        }
        return 0
    }

    fun beginGroupSwipe(direction: Int): Boolean {
        if (!canSwipeGroup(direction) || groupSwipe != null) return false
        val current = activeBooksFragment?.takeIf(::isFragmentMounted) ?: return false
        val container = binding.bookshelfPageContainer
        if (container.width <= 0) return false
        val targetIndex = selectedGroupIndex + direction
        val group = bookGroups[targetIndex]
        val manager = childFragmentManager
        val tag = booksFragmentTag(group.groupId)
        val target = (manager.findFragmentByTag(tag) as? BooksFragment)
            ?: fragmentMap[group.groupId]
            ?: BooksFragment(group)
        target.updateGroup(group)
        if (target.isAdded && !target.isDetached && !isFragmentMounted(target)) {
            manager.beginTransaction().setReorderingAllowed(true).detach(target).commitNow()
        }
        // Keep the selected group and primary navigation fragment unchanged until release.
        manager.beginTransaction().setReorderingAllowed(true).apply {
            when {
                target.isDetached -> attach(target)
                !target.isAdded -> add(R.id.bookshelf_page_container, target, tag)
            }
        }.commitNow()
        fragmentMap[group.groupId] = target
        if (!isFragmentMounted(target)) return false
        target.requireView().isVisible = true
        val pager = binding.root.parent as? MainPagePager
        val style = pager?.style ?: MainPageSwipeStyle.CLASSIC
        if (style != MainPageSwipeStyle.CLASSIC && pager != null) {
            groupPainter.surfaceColor = pager.pageSurfaceColor
            current.groupPage.begin(style, direction > 0, groupPainter)
            target.groupPage.begin(style, direction > 0, groupPainter)
        }
        groupSwipe = GroupSwipe(direction, targetIndex, current, target, container.width)
        updateGroupSwipe(0f)
        return true
    }

    fun updateGroupSwipe(distance: Float) {
        val swipe = groupSwipe ?: return
        moveGroupSwipe(swipe, swipe.dragStartOffset + distance)
    }

    private fun moveGroupSwipe(swipe: GroupSwipe, distance: Float) {
        val offset = (distance * swipe.direction).coerceIn(-swipe.width.toFloat(), 0f) * swipe.direction
        swipe.offset = offset
        swipe.current.view?.translationX = offset
        swipe.target.view?.translationX = offset + swipe.direction * swipe.width
        val pageOffset = offset / swipe.width
        swipe.current.groupPage.move(pageOffset)
        swipe.target.groupPage.move(pageOffset + swipe.direction)
    }

    internal fun finishGroupSwipe(commit: Boolean? = null, velocityX: Float = 0f) {
        val swipe = groupSwipe ?: return
        stopGroupSwipeAnimation()
        // A short drag or cancellation after grabbing an animation resumes its previous destination.
        swipe.releaseCommit = commit ?: swipe.releaseCommit
        val startOffset = swipe.offset.roundToInt()
        val remaining = swipe.settleOffset - startOffset
        if (remaining == 0) {
            completeGroupSwipe(swipe)
            return
        }

        val container = binding.bookshelfPageContainer
        // Match the main ViewPager's scroll clock, which uses unscaled durations.
        val scroller = Scroller(container.context, pageSwipeSettleInterpolator)
        val duration = pageSwipeReleaseDuration(swipe.width, remaining.toFloat(), velocityX)
        scroller.startScroll(startOffset, 0, remaining, 0, duration)
        val frame = object : Runnable {
            override fun run() {
                if (groupSwipeFrame !== this) return
                scroller.computeScrollOffset()
                moveGroupSwipe(swipe, scroller.currX.toFloat())
                if (scroller.isFinished) {
                    completeGroupSwipe(swipe)
                } else {
                    container.postOnAnimation(this)
                }
            }
        }
        groupSwipeFrame = frame
        container.postOnAnimation(frame)
    }

    private fun completeGroupSwipe(swipe: GroupSwipe) {
        if (!isResumed || childFragmentManager.isStateSaved) {
            resetGroupSwipe()
            pendingGroupSelection = true
            return
        }
        if (swipe.releaseCommit && bookGroups.getOrNull(swipe.targetIndex)?.groupId == swipe.target.configuredGroupId) {
            // Keep the destination mounted at its final position through selection.
            moveGroupSwipe(swipe, swipe.settleOffset.toFloat())
            stopGroupSwipeAnimation()
            swipe.clearEffects()
            groupSwipe = null
            selectGroup(swipe.targetIndex)
        } else {
            resetGroupSwipe()
            selectedGroup?.let(::showGroupFragment)
        }
    }

    /** Reset visual state only; callers decide when it is safe to transact fragments. */
    private fun resetGroupSwipe(): Boolean {
        val swipe = groupSwipe ?: return false
        groupSwipe = null
        stopGroupSwipeAnimation()
        swipe.clearEffects()
        swipe.current.view?.translationX = 0f
        swipe.target.view?.apply {
            translationX = 0f
            isVisible = false
        }
        return true
    }

    private fun stopGroupSwipeAnimation() {
        val frame = groupSwipeFrame ?: return
        groupSwipeFrame = null
        binding.bookshelfPageContainer.removeCallbacks(frame)
    }

    private fun selectGroup(
        index: Int,
        showReselectionFeedback: Boolean = false,
        force: Boolean = false,
    ) {
        val hadSwipe = resetGroupSwipe()
        val group = bookGroups.getOrNull(index) ?: return
        val currentFragment = activeBooksFragment
        val reselected = index == selectedGroupIndex &&
            currentFragment?.configuredGroupId == group.groupId &&
            isFragmentMounted(currentFragment)
        if (reselected && !force && !hadSwipe) {
            if (showReselectionFeedback) {
                toastOnUi("${group.groupName}(${currentFragment.getBooksCount()})")
            }
            return
        }
        selectedGroupIndex = index
        AppConfig.saveTabPosition = index
        onlyUpdateRead = group.onlyUpdateRead
        if (childFragmentManager.isStateSaved) {
            pendingGroupSelection = true
            return
        }
        showGroupFragment(group)
    }

    private fun showGroupFragment(group: BookGroup) {
        val manager = childFragmentManager
        val validGroupIds = bookGroups.mapTo(hashSetOf(), BookGroup::groupId)
        manager.fragments.filterIsInstance<BooksFragment>().forEach { fragment ->
            fragmentMap[fragment.configuredGroupId] = fragment
        }
        val tag = booksFragmentTag(group.groupId)
        val target = (manager.findFragmentByTag(tag) as? BooksFragment)
            ?: fragmentMap[group.groupId]
            ?: BooksFragment(group)
        target.updateGroup(group)
        if (target.isAdded && !target.isDetached && !isFragmentMounted(target)) {
            manager.beginTransaction()
                .setReorderingAllowed(true)
                .detach(target)
                .commitNow()
        }
        val transaction = manager.beginTransaction().setReorderingAllowed(true)
        manager.fragments.filterIsInstance<BooksFragment>().forEach { fragment ->
            val fragmentGroupId = fragment.configuredGroupId
            when {
                fragmentGroupId !in validGroupIds -> {
                    transaction.remove(fragment)
                    fragmentMap.remove(fragmentGroupId)
                }

                fragment !== target && fragment.isAdded && !fragment.isDetached -> {
                    transaction.detach(fragment)
                }
            }
        }
        when {
            target.isDetached -> transaction.attach(target)

            !target.isAdded -> transaction.add(
                R.id.bookshelf_page_container,
                target,
                tag,
            )
        }
        transaction.setPrimaryNavigationFragment(target)
        transaction.commitNow()
        target.view?.apply {
            translationX = 0f
            isVisible = true
        }
        fragmentMap[group.groupId] = target
        activeBooksFragment = target
        pendingGroupSelection = false
    }

    private fun isSelectedGroupMounted(): Boolean {
        val group = selectedGroup ?: return false
        val fragment = activeBooksFragment
            ?.takeIf { it.configuredGroupId == group.groupId }
            ?: childFragmentManager.findFragmentByTag(
                booksFragmentTag(group.groupId)
            ) as? BooksFragment
            ?: fragmentMap[group.groupId]
        return isFragmentMounted(fragment)
    }

    private fun isFragmentMounted(fragment: BooksFragment?): Boolean {
        return fragment?.isAdded == true &&
            !fragment.isDetached &&
            fragment.view?.parent === binding.bookshelfPageContainer
    }

    private fun updateGroupFragments() {
        bookGroups.forEach { group ->
            val fragment = fragmentMap[group.groupId]
                ?: childFragmentManager.findFragmentByTag(
                    booksFragmentTag(group.groupId)
                ) as? BooksFragment
            fragment?.updateGroup(group)
        }
    }

    override fun gotoTop() {
        if (showGroupGrid) {
            groupGridScrollToTopToken++
        } else {
            activeBooksFragment?.gotoTop()
        }
    }

    override fun onDestroyView() {
        resetGroupSwipe()
        binding.bookshelfScreen.setTag(R.id.bookshelf_floating_dock, null)
        super.onDestroyView()
    }

    private fun booksFragmentTag(groupId: Long): String {
        return "bookshelf-group-$groupId"
    }
}
