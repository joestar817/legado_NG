package io.legado.app.ui.book.character

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.inspector.WindowInspector
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.view.allViews
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.data.entities.BookTtsVoiceChapter
import io.legado.app.data.entities.BookTtsVoiceEvent
import io.legado.app.data.entities.TtsReadingProfile
import io.legado.app.data.entities.VoiceRef
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.VoiceUse
import io.legado.app.ui.config.ReadAloudVoiceActions
import io.legado.app.ui.config.TtsVoiceCategory
import io.legado.app.ui.config.voiceCategory
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.time.Duration

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w340dp-h760dp-xhdpi", application = InterfaceFontTestApplication::class)
class BookVoiceRosterUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun withRosterDatabase(block: (Context, AppDatabase) -> Unit) {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val delegate = Class.forName("io.legado.app.data.AppDatabaseKt")
            .getDeclaredField("appDb\$delegate").apply { isAccessible = true }.get(null)
        val databaseValue = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        val previousDatabase = databaseValue.get(delegate)
        databaseValue.set(delegate, db)
        try {
            block(context, db)
        } finally {
            databaseValue.set(delegate, previousDatabase)
            db.close()
        }
    }

    @OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
    @Test
    fun restoreIconsClearOnlyTheSelectedBookOrGlobalVoice() = withRosterDatabase { context, db ->
        val key = db.bookCharacterDao.getOrCreateProfile("旁白测试", "作者", null).workKey
        val original = TtsReadingProfile(
            workKey = key,
            singleEngine = TtsEngineStore.NEXT_EDGE_PROXY_ID,
            singleVoice = TtsEngineStore.NEXT_EDGE_DEFAULT_VOICE_ID,
            roleEngine = TtsEngineStore.FISH_AUDIO_ID,
            narratorEngine = TtsEngineStore.FISH_AUDIO_ID,
            narratorVoice = TtsEngineStore.FISH_NARRATOR_ID,
        )
        db.ttsReadingProfileDao.save(original)
        val intent = Intent(context, BookCharacterTtsActivity::class.java).apply {
            putExtra(BookCharacterActivity.EXTRA_WORK_KEY, key)
            putExtra(BookCharacterActivity.EXTRA_BOOK_NAME, "旁白测试")
            putExtra(BookCharacterActivity.EXTRA_BOOK_AUTHOR, "作者")
        }
        ActivityScenario.launch<BookCharacterTtsActivity>(intent).use { activity ->
            waitForText("说书先生 · Fish Audio")
            compose.mainClock.autoAdvance = false
            fun restore(profileKey: String, use: VoiceUse, title: String) {
                val previous = ShadowDialog.getLatestDialog()
                val before = checkNotNull(db.ttsReadingProfileDao.profile(profileKey))
                val otherKey = if (profileKey.isEmpty()) key else ""
                val other = db.ttsReadingProfileDao.profile(otherKey)
                if (use == VoiceUse.NARRATOR && profileKey == key) {
                    compose.onNodeWithText("旁白").performClick()
                } else {
                    activity.onActivity { ReadAloudVoiceActions(it).choose(profileKey, use) }
                }
                // The bottom sheet has its own window. Drive it independently of the Activity layout.
                compose.waitUntil(10_000) {
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
                    compose.mainClock.advanceTimeBy(100)
                    val dialog = ShadowDialog.getLatestDialog() ?: return@waitUntil false
                    if (dialog === previous || !dialog.isShowing) return@waitUntil false
                    val root = dialog.window?.decorView?.allViews?.filterIsInstance<ViewRootForTest>()
                        ?.singleOrNull() ?: return@waitUntil false
                    root.measureAndLayoutForTest()
                    val nodes = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
                    val restore = nodes.singleOrNull(hasContentDescription("恢复默认")::matches) ?: return@waitUntil false
                    check(nodes.none(hasText("恢复默认")::matches))
                    listOf("刷新发音人", "定位已选发音人", "筛选发音人").forEach { label ->
                        check(nodes.any(hasContentDescription(label)::matches))
                    }
                    check(nodes.any(hasText(title)::matches))
                    assertEquals(before, db.ttsReadingProfileDao.profile(profileKey))
                    check(restore.config[SemanticsActions.OnClick].action!!.invoke())
                    true
                }
                val expected = when (use) {
                    VoiceUse.SINGLE -> before.copy(singleEngine = null, singleVoice = null)
                    VoiceUse.NARRATOR -> before.copy(narratorEngine = null, narratorVoice = null)
                }
                compose.waitUntil(10_000) { db.ttsReadingProfileDao.profile(profileKey) == expected }
                assertEquals(other, db.ttsReadingProfileDao.profile(otherKey))
                compose.mainClock.advanceTimeBy(500)
            }
            restore(key, VoiceUse.NARRATOR, "旁白")
            db.ttsReadingProfileDao.save(original.copy(workKey = ""))
            restore("", VoiceUse.SINGLE, "单人朗读")
            restore(key, VoiceUse.SINGLE, "发音人")
            restore("", VoiceUse.NARRATOR, "默认旁白")
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun rosterListsOnlyActiveStagesAndKeepsUnavailableVoicesSeparate() {
        val context = RuntimeEnvironment.getApplication()
        val voice = VoiceRef("one", "voice")
        val catalog = BookCharacterVoiceCatalog(
            loaded = true, roleEngineId = "one", names = mapOf(voice to "青 · 云"),
            engineNames = mapOf("one" to "引擎"), enabled = mapOf("one" to setOf("voice")),
        )
        val youth = BookCharacterTtsBinding.castRole("book", 1).copy(
            engineId = voice.engineId, voiceId = voice.voiceId,
            slot = "young_adult", bindingMode = BookCharacterTtsBinding.BindingMode.AUTO,
        )
        val rows = listOf(
            youth, youth.copy(slot = "child"), youth.copy(slot = "teen", pending = true),
            youth.copy(slot = "middle_aged", voiceId = "missing"), youth.copy(slot = "base"),
            youth.copy(slot = "older_adult", engineId = "other"), youth.copy(slot = "child", archived = "old"),
        )
        fun lines(staged: Boolean) = catalog.rosterVoiceLines(context, rows.roleVoiceSummaries(staged, "one", rows.map { io.legado.app.data.dao.BookCharacterDao.ActiveVoiceStage(it.targetId, it.slot) }.toSet())[1L])
        assertEquals(
            listOf("童年 · 青 · 云", "少年 · 待分配发音人", "青年 · 青 · 云", "中年 · 发音人暂不可用", "原声 · 青 · 云"),
            lines(true),
        )
        assertEquals(listOf("发音人：青 · 云 · 引擎"), lines(false))
    }

    @Test
    fun everyBuiltInFishVoiceBelongsToExactlyOneGroup() = withRosterDatabase { _, db ->
        val key = db.bookCharacterDao.getOrCreateProfile("分组测试", "作者", null).workKey
        runBlocking { BookCharacterVoiceCatalog.load(key) }
        val voices = TtsEngineStore.engines().single { it.id == TtsEngineStore.FISH_AUDIO_ID }.effectiveVoices()
        val grouped = voices.groupBy { it.voiceCategory() }
        assertEquals(638, voices.size)
        assertEquals(638, grouped.values.flatten().map { it.id }.distinct().size)
        assertEquals(
            listOf(13, 25, 8, 80, 179, 170, 58, 23, 21, 19, 26, 12, 0, 0, 4, 0),
            TtsVoiceCategory.entries.map { grouped[it].orEmpty().size },
        )
        assertEquals(TtsVoiceCategory.BOY, voices.single { it.name == "俏皮小子" }.voiceCategory())
        assertEquals(TtsVoiceCategory.GIRL, voices.single { it.name == "闪电女孩" }.voiceCategory())
        assertEquals(TtsVoiceCategory.YOUNG_FEMALE, voices.single { it.name == "清澈琴师" }.voiceCategory())
        assertEquals(TtsVoiceCategory.NARRATOR_MALE, voices.single { it.name == "书卷旁白" }.voiceCategory())
        assertEquals(TtsVoiceCategory.NARRATOR_MALE, voices.single { it.name == "说书先生" }.voiceCategory())
    }

    @OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
    @Test
    fun roleMenuKeepsStageAssignmentsUntilAnActionIsChosen() = withRosterDatabase { context, db ->
        val dao = db.bookCharacterDao
        val key = dao.getOrCreateProfile("分阶段配音测试", "作者", null).workKey
        val role = dao.upsertTtsCastRole(BookTtsCastRole(workKey = key, name = "陆行舟"))
        val catalog = runBlocking { BookCharacterVoiceCatalog.load(key) }
        val fish = catalog.names.filterKeys { it.engineId == TtsEngineStore.FISH_AUDIO_ID }
        fun stage(slot: String, name: String) = BookCharacterTtsBinding.castRole(key, role).copy(
            engineId = TtsEngineStore.FISH_AUDIO_ID,
            voiceId = fish.entries.first { it.value == name }.key.voiceId,
            bindingMode = BookCharacterTtsBinding.BindingMode.AUTO,
            slot = slot,
        )
        val youth = stage("young_adult", "深沉公子")
        val child = stage("child", "开朗男孩")
        val archived = youth.copy(slot = "base", archived = "previous")
        val original = setOf(youth, child)
        (original + archived).forEach(dao::upsertTtsBinding)
        // 自动阶段只展示当前时间线实际引用的槽。保留归档绑定，验证它不会混入列表。
        dao.insertVoiceChapter(BookTtsVoiceChapter(key, "book", 0, "first", "facts2:fixture", 1L, "{}"))
        dao.insertVoiceEvents(listOf(
            BookTtsVoiceEvent("book", 0, role, 0, 0, null, null, child.slot),
            BookTtsVoiceEvent("book", 0, role, 8, 0, null, null, youth.slot),
        ))
        val intent = Intent(context, BookCharacterTtsActivity::class.java).apply {
            putExtra(BookCharacterActivity.EXTRA_WORK_KEY, key)
            putExtra(BookCharacterActivity.EXTRA_BOOK_NAME, "分阶段配音测试")
            putExtra(BookCharacterActivity.EXTRA_BOOK_AUTHOR, "作者")
        }
        ActivityScenario.launch<BookCharacterTtsActivity>(intent).use {
            waitForText("童年 · 开朗男孩")
            val first = compose.onNodeWithText("童年 · 开朗男孩", useUnmergedTree = true).assertIsDisplayed()
            val second = compose.onNodeWithText("青年 · 深沉公子", useUnmergedTree = true).assertIsDisplayed()
            check(first.fetchSemanticsNode().boundsInRoot.top < second.fetchSemanticsNode().boundsInRoot.top)
            compose.mainClock.autoAdvance = false
            fun tick() {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25))
                compose.mainClock.advanceTimeBy(100)
            }
            fun choose(label: String, expected: Set<String>) {
                val before = dao.getTtsBindings(key).toSet()
                val previous = ShadowDialog.getLatestDialog()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(800))
                compose.onNodeWithText("陆行舟").performClick()
                compose.waitUntil(10_000) {
                    tick()
                    val sheet = ShadowDialog.getLatestDialog() ?: return@waitUntil false
                    if (sheet === previous || !sheet.isShowing) return@waitUntil false
                    val root = sheet.window!!.decorView.allViews.filterIsInstance<ViewRootForTest>()
                        .singleOrNull() ?: return@waitUntil false
                    root.measureAndLayoutForTest()
                    val nodes = root.semanticsOwner.getAllSemanticsNodes(true)
                    val grid = nodes.singleOrNull(hasContentDescription("配音操作")::matches) ?: return@waitUntil false
                    if (before == original) {
                        if (nodes.none(hasText("Fish Audio")::matches)) return@waitUntil false
                        check(nodes.any((hasText("男童") and hasText("开朗男孩"))::matches))
                        check(nodes.any((hasText("男青年") and hasText("深沉公子"))::matches))
                    }
                    check(nodes.any(hasText("陆行舟")::matches))
                    check(nodes.none(hasText("旁白代读")::matches))
                    check(grid.config[SemanticsActions.OnClick].action!!.invoke())
                    true
                }
                val sheet = ShadowDialog.getLatestDialog()
                compose.waitUntil(10_000) {
                    tick()
                    val popup = WindowInspector.getGlobalWindowViews().last()
                    if (popup === sheet.window!!.decorView) return@waitUntil false
                    val root = popup.allViews.filterIsInstance<ViewRootForTest>().singleOrNull() ?: return@waitUntil false
                    root.measureAndLayoutForTest()
                    val nodes = root.semanticsOwner.getAllSemanticsNodes(true)
                    val action = nodes.singleOrNull(hasText(label)::matches) ?: return@waitUntil false
                    check(sheet.isShowing && ShadowDialog.getLatestDialog() === sheet)
                    assertEquals(before, dao.getTtsBindings(key).toSet())
                    listOf("旁白代读", "取消旁白代读", "恢复自动配音", "配音记录", "重新匹配", "恢复原声").forEach {
                        assertEquals(it, it in expected, nodes.any(hasText(it)::matches))
                    }
                    check(action.config[SemanticsActions.OnClick].action!!.invoke())
                    true
                }
                compose.waitUntil(10_000) {
                    tick()
                    !sheet.isShowing && dao.getTtsBindings(key).toSet() != before
                }
                assertEquals(listOf(archived), dao.previousTtsBindings(key))
            }

            choose("旁白代读", setOf("旁白代读"))
            val inherited = dao.getTtsBindings(key).single { it.slot == "all" }
            assertEquals(BookCharacterTtsBinding.BindingMode.INHERIT, inherited.bindingMode)
            assertEquals(original + inherited, dao.getTtsBindings(key).toSet())
            choose("取消旁白代读", setOf("取消旁白代读"))
            assertEquals(original, dao.getTtsBindings(key).toSet())
            dao.upsertTtsBinding(youth.copy(slot = "all", bindingMode = BookCharacterTtsBinding.BindingMode.MANUAL))
            choose("恢复自动配音", setOf("恢复自动配音", "旁白代读"))
            assertEquals(original, dao.getTtsBindings(key).toSet())
            dao.upsertTtsBinding(child.copy(pending = true))
            choose("恢复原声", setOf("恢复原声", "重新匹配", "旁白代读"))
            val restored = dao.getTtsBindings(key).single { it.slot == child.slot }
            assertEquals(child, restored.copy(updatedAt = child.updatedAt))
            assertEquals(setOf(youth, restored), dao.getTtsBindings(key).toSet())
            compose.mainClock.autoAdvance = true
            waitForText("童年 · 开朗男孩")
        }
    }

    @Test
    fun rosterShowsTheNarratorWithoutRolesAndOpensThePoolPickerAndBlacklist() =
        withRosterDatabase { context, db ->
            val book = "配音测试书"
            val author = "测试作者"
            val profile = db.bookCharacterDao.getOrCreateProfile(book, author, null)
            val cardId = db.bookCharacterDao.insertCharacter(
                BookCharacter(
                    workKey = profile.workKey,
                    name = "角色池中的角色",
                    roleTag = BookCharacter.RoleTag.IMPORTANT_SUPPORT,
                ),
            )
            db.bookCharacterDao.upsertTtsCastRole(
                BookTtsCastRole(workKey = profile.workKey, name = "听书已拉黑的角色", ignored = true)
            )
            val intent = Intent(context, BookCharacterTtsActivity::class.java).apply {
                putExtra(BookCharacterActivity.EXTRA_WORK_KEY, profile.workKey)
                putExtra(BookCharacterActivity.EXTRA_BOOK_NAME, book)
                putExtra(BookCharacterActivity.EXTRA_BOOK_AUTHOR, author)
            }
            ActivityScenario.launch<BookCharacterTtsActivity>(intent).use {
                compose.onNodeWithText("角色朗读").assertIsDisplayed()
                waitForText("旁白")
                compose.onNodeWithText("旁白").assertIsDisplayed()
                listOf("本书配音", "角色配音", "朗读引擎", "男对白", "女对白").forEach { label ->
                    compose.onNodeWithText(label).assertDoesNotExist()
                }

                compose.onNodeWithContentDescription("菜单").performClick()
                compose.onNodeWithText("从角色池选人").assertIsDisplayed().performClick()
                waitForText("角色池中的角色")
                compose.onNodeWithText("角色池中的角色").performClick()
                compose.waitUntil(10_000) {
                    db.bookCharacterDao.getTtsCastRoleLinkedToCharacter(profile.workKey, cardId) != null
                }
                assertEquals(
                    "角色池中的角色",
                    db.bookCharacterDao.getTtsCastRoleLinkedToCharacter(profile.workKey, cardId)?.name
                )
                waitForText("重要配角")
                compose.onNodeWithText("重要配角").assertIsDisplayed()

                val card = checkNotNull(db.bookCharacterDao.getCharacter(cardId))
                db.bookCharacterDao.updateCharacters(card.copy(roleTag = BookCharacter.RoleTag.GENERAL_SUPPORT))
                waitForText("一般配角")
                compose.onNodeWithText("一般配角").assertIsDisplayed()

                compose.onNodeWithContentDescription("菜单").performClick()
                compose.onNodeWithText("黑名单（1）").assertIsDisplayed().performClick()
                compose.onNodeWithText("黑名单").assertIsDisplayed()
                compose.onNodeWithText("听书已拉黑的角色").assertIsDisplayed()
            }
        }

    private fun waitForText(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
}
