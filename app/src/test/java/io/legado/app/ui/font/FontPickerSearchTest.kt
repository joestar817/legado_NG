package io.legado.app.ui.font

import android.content.Context
import android.content.pm.ProviderInfo
import android.provider.DocumentsContract
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.help.DefaultData
import io.legado.app.help.config.NgInterfaceFontStore
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadHighlightRule
import io.legado.app.help.font.FontDirectoryCatalog
import io.legado.app.help.font.FontLibraryStore
import io.legado.app.help.font.FontTreeProvider
import io.legado.app.help.font.FontTreeRow
import io.legado.app.ui.config.ThemeInterfaceFontEditorSheet
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.utils.GSON
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.fromJsonArray
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver
import splitties.init.appCtx
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35], qualifiers = "zh-rCN-w372dp-h826dp-xxhdpi", application = InterfaceFontTestApplication::class,
    shadows = [FontPickerSearchTest.Defaults::class],
)
class FontPickerSearchTest {
    // Android asset paths use slash even when Robolectric runs on a Windows host.
    @Implements(DefaultData::class, isInAndroidSdk = false)
    class Defaults {
        @Implementation
        fun getReadConfigs(): List<ReadBookConfig.Config> = appCtx.assets.open("defaultData/readConfig.json")
            .bufferedReader().use { GSON.fromJsonArray<ReadBookConfig.Config>(it.readText()).getOrThrow() }

        @Implementation
        fun getReadHighlightRules(): List<ReadHighlightRule> = emptyList()
    }

    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val preferences = context.defaultSharedPreferences
    private val previous = listOf(PreferKey.fontFolder, NgInterfaceFontStore.DIRECTORY, "ngInterfaceFont.choice",
        "ngInterfaceFont.name", "ngInterfaceFont.file", "ngInterfaceFont.choiceSubfolder")
        .associateWith { preferences.getString(it, null) }
    private val authority = "fonts.ui.${UUID.randomUUID()}"
    private val tree = DocumentsContract.buildTreeDocumentUri(authority, "fonts")
    private val nested = DocumentsContract.buildDocumentUriUsingTree(tree, "selected").toString()
    private val provider = FontTreeProvider()
    private val search get() = compose.onNode(hasSetTextAction())

    @Before fun setup() {
        provider.attachInfo(context, ProviderInfo().apply { authority = this@FontPickerSearchTest.authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
        provider.children["fonts"] = listOf(FontTreeRow("folder", "宋体", DocumentsContract.Document.MIME_TYPE_DIR),
            FontTreeRow("unreadable", "损坏.ttf")) + List(320) { FontTreeRow("font$it", "Alpha-$it.ttf") }
        provider.children["folder"] = listOf(FontTreeRow("selected", "中文示例.TTF"))
        provider.deniedFile = "unreadable"
        preferences.edit().putString(PreferKey.fontFolder, tree.toString())
            .remove(NgInterfaceFontStore.DIRECTORY).putString("ngInterfaceFont.choice", "system").commit()
    }

    @After fun restore() {
        preferences.edit().apply { previous.forEach { (key, value) -> putString(key, value) } }.commit()
        provider.source.delete()
    }

    @Test fun readerSearchKeepsSelectionAndNestedDeleteDisabled() {
        Robolectric.buildActivity(FragmentActivity::class.java).setup().use { controller ->
            val host = controller.get()
            val previousFont = ReadBookConfig.textFont
            val dialog = FontSelectDialog.forReaderBody()
            try {
                ReadBookConfig.textFont = nested
                dialog.showNow(host.supportFragmentManager, "reader-fonts")
                awaitText("Alpha-0.ttf")
                search.assertDoesNotExist()
                compose.onNodeWithContentDescription(context.getString(R.string.search)).performClick()
                search.assertIsFocused()
                search.performTextReplacement(" aLpHa-319 ")
                compose.onNodeWithText("Alpha-319.ttf").assertExists()
                search.performTextReplacement("没有这个字")
                compose.onNodeWithText(context.getString(R.string.font_search_empty)).assertExists()
                compose.onNodeWithContentDescription(context.getString(R.string.clear)).performClick()
                compose.onNodeWithText("Alpha-0.ttf").assertExists()
                search.performTextReplacement("损坏")
                awaitText(context.getString(R.string.font_preview_failed))
                compose.onNodeWithText("损坏.ttf").assertIsNotEnabled()
                search.performTextReplacement("中文")
                compose.onNodeWithText("中文示例.TTF").assertIsSelected()
                assertEquals(nested, ReadBookConfig.textFont)
                assertEquals(listOf("fonts", "folder"), provider.listed)
                compose.onNodeWithContentDescription("字体管理").performClick()
                compose.onNodeWithContentDescription("删除 中文示例.TTF").assertIsNotEnabled()
                compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
                search.assertDoesNotExist()
                compose.onNodeWithText("Alpha-0.ttf").assertExists()
                compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
                compose.onNodeWithText(context.getString(R.string.font_mode_system)).performClick()
                compose.onNodeWithText(context.getString(R.string.font_mode_custom)).performClick()
                compose.onNodeWithText("Alpha-0.ttf").assertExists()
                assertEquals(listOf("fonts", "folder"), provider.listed)
                assertEquals(0, provider.deletes)
            } finally {
                compose.runOnIdle { dialog.dismissNow() }
                ReadBookConfig.textFont = previousFont
            }
        }
    }

    @Test fun titlePickerOpensSelectableDescendantAndDistinguishesEmptyAndFailedFolders() {
        Robolectric.buildActivity(FragmentActivity::class.java).setup().use { controller ->
            val previousFont = ReadBookConfig.titleFont
            val dialog = FontSelectDialog.forReaderTitle()
            try {
                ReadBookConfig.titleFont = ""
                dialog.showNow(controller.get().supportFragmentManager, "title-fonts")
                compose.onNodeWithText(context.getString(R.string.font_mode_custom)).performClick()
                compose.onNodeWithContentDescription(context.getString(R.string.search)).performClick()
                search.performTextReplacement("中文")
                val selectable = hasText("中文示例.TTF") and isEnabled()
                compose.waitUntil(10_000) { compose.onAllNodes(selectable).fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(selectable).performClick()
                assertEquals(nested, ReadBookConfig.titleFont)
                compose.onNodeWithContentDescription(context.getString(R.string.font_search_collapse)).performClick()
                search.assertDoesNotExist()
                provider.blocked = "folder"
                FontLibraryStore.notifyChanged()
                awaitText(context.getString(R.string.font_list_partial))
                compose.onNodeWithText("Alpha-0.ttf").assertExists()
                provider.blocked = "fonts"
                FontLibraryStore.notifyChanged()
                awaitText(context.getString(R.string.font_list_failed))
                provider.blocked = null
                provider.children["fonts"] = emptyList()
                FontLibraryStore.notifyChanged()
                awaitText(context.getString(R.string.font_folder_empty))
                assertEquals(nested, ReadBookConfig.titleFont)
            } finally {
                compose.runOnIdle { dialog.dismissNow() }
                ReadBookConfig.titleFont = previousFont
            }
        }
    }

    @Test fun choiceMadeWhileScanningStaysSelectedWhenAnotherTreeListsTheSameFontDirectly() {
        val direct = DocumentsContract.buildTreeDocumentUri(authority, "direct")
        preferences.edit().putString(NgInterfaceFontStore.DIRECTORY, tree.toString())
            .putString(PreferKey.fontFolder, direct.toString()).commit()
        provider.children["fonts"] = listOf(FontTreeRow("folder", "宋体", DocumentsContract.Document.MIME_TYPE_DIR))
        provider.children["direct"] = provider.children.getValue("folder") + FontTreeRow("last", "Last.ttf")
        val resume = CountDownLatch(1)
        provider.beforeListing = { id ->
            if (id == "folder") Thread.sleep(180)
            if (id == "direct") check(resume.await(15, TimeUnit.SECONDS))
        }
        Robolectric.buildActivity(FragmentActivity::class.java).setup().use { controller ->
            val previousFont = ReadBookConfig.titleFont
            val dialog = FontSelectDialog.forReaderTitle()
            try {
                ReadBookConfig.titleFont = ""
                dialog.showNow(controller.get().supportFragmentManager, "title-fonts")
                compose.onNodeWithText(context.getString(R.string.font_mode_custom)).performClick()
                val selectable = hasText("中文示例.TTF") and isEnabled()
                compose.waitUntil(10_000) { compose.onAllNodes(selectable).fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(selectable).performClick()
                assertEquals(nested, ReadBookConfig.titleFont)
                resume.countDown()
                awaitText("Last.ttf")
                compose.onNodeWithText("中文示例.TTF").assertIsSelected()
                assertEquals(nested, ReadBookConfig.titleFont)
            } finally {
                resume.countDown()
                compose.runOnIdle { dialog.dismissNow() }
                ReadBookConfig.titleFont = previousFont
            }
        }
    }

    @Test fun drawerGrowsFromMeasuredParentToLimitAndShrinksWhenFiltered() {
        Robolectric.buildActivity(FragmentActivity::class.java).setup().use { controller ->
            val dialog = FontSelectDialog.forReaderBody(parentHeightFraction = .55f)
            val header = compose.onNodeWithContentDescription(context.getString(R.string.back))
            fun headerTop() = header.getUnclippedBoundsInRoot().top
            val rows = List(30) { FontTreeRow("row$it", "Sample-$it.ttf") }
            provider.children["fonts"] = rows.take(1)
            try {
                dialog.showNow(controller.get().supportFragmentManager, "font-size")
                compose.onNodeWithText(context.getString(R.string.font_mode_custom)).performClick()
                awaitText("Sample-0.ttf")
                val short = headerTop()
                fun resize(count: Int) {
                    provider.children["fonts"] = rows.take(count)
                    val queries = provider.listed.size
                    FontLibraryStore.notifyChanged()
                    compose.waitUntil(10_000) { provider.listed.size > queries }
                    awaitText("Sample-0.ttf")
                }
                resize(6)
                val middle = headerTop()
                resize(30)
                val tall = headerTop()
                assertTrue("short=$short middle=$middle tall=$tall", short > middle && middle > tall)
                assertEquals(826f * (.85f - .55f), (short - tall).value, 2f)
                compose.onNodeWithContentDescription(context.getString(R.string.search)).performClick()
                search.performTextReplacement("Sample-29")
                awaitText("Sample-29.ttf")
                assertTrue(headerTop() >= short - 1.dp)
            } finally {
                compose.runOnIdle { dialog.dismissNow() }
            }
        }
    }

    @Test fun interfaceFontCanBeFoundAppliedAndKeptWhileFiltering() {
        compose.setContent {
            NgAppTheme(updateSystemBars = false) { ThemeInterfaceFontEditorSheet(onDismissRequest = {}) }
        }
        compose.onNodeWithText(context.getString(R.string.font_mode_custom)).performClick()
        search.performTextReplacement("中文")
        awaitText("中文示例.TTF")
        compose.onNodeWithText("中文示例.TTF").performClick()
        compose.waitUntil(10_000) { NgInterfaceFontStore.choice(context) == nested }
        awaitText("中文示例.TTF")
        search.performTextReplacement("missing")
        awaitText(context.getString(R.string.font_search_empty))
        compose.onNodeWithContentDescription(context.getString(R.string.clear)).performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("中文示例.TTF"))
        compose.onNodeWithText("中文示例.TTF").assertIsSelected()
        assertEquals(nested, NgInterfaceFontStore.choice(context))
        preferences.edit().remove(PreferKey.fontFolder).commit()
        val saved = runBlocking { FontDirectoryCatalog.scanForPicker() }.entries.single { it.uri == nested }
        assertEquals("宋体", saved.relativeFolder)
        assertFalse(saved.canDelete)
    }

    private fun awaitText(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
}
