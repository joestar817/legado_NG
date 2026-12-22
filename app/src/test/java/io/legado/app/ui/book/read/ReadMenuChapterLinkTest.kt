package io.legado.app.ui.book.read

import android.content.Context
import android.content.Intent
import android.view.ContextThemeWrapper
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.constant.SourceType
import io.legado.app.data.entities.BookSource
import io.legado.app.help.config.AppConfig
import io.legado.app.model.ReadBook
import io.legado.app.ui.browser.WebViewActivity
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.utils.defaultSharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w372dp-h640dp-xxhdpi", application = InterfaceFontTestApplication::class)
class ReadMenuChapterLinkTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var title: TextView
    private lateinit var url: TextView
    private val page = "https://example.org/chapter/42?lang=zh"
    private val chapter = page + """,{"method":"POST","body":"id=42"}"""
    private val source = BookSource(bookSourceUrl = "https://example.org", bookSourceName = "测试书源")
    private var wasLocal = true
    private var previousSource: BookSource? = null
    private var previousPreference: Boolean? = null

    @Before
    fun setUp() {
        val activity = compose.activity
        wasLocal = ReadBook.isLocalBook
        previousSource = ReadBook.bookSource
        if (activity.defaultSharedPreferences.contains(PreferKey.readUrlOpenInBrowser)) {
            previousPreference = AppConfig.readUrlInBrowser
        }
        ReadBook.isLocalBook = false
        ReadBook.bookSource = source
        activity.setTheme(R.style.AppTheme_Light)
        bindMenu(activity)
    }

    private fun bindMenu(context: Context) {
        val menu = ReadMenu(context)
        title = menu.findViewById(R.id.tv_chapter_name)
        url = menu.findViewById(R.id.tv_chapter_url)
        title.text = "第42章"
        url.tag = chapter
    }

    @After
    fun restore() {
        ReadBook.isLocalBook = wasLocal
        ReadBook.bookSource = previousSource
        val editor = compose.activity.defaultSharedPreferences.edit()
        val key = PreferKey.readUrlOpenInBrowser
        previousPreference?.let { editor.putBoolean(key, it) } ?: editor.remove(key)
        editor.commit()
    }

    private fun nextIntent(): Intent? = shadowOf(compose.activity).nextStartedActivity

    private fun longPress() {
        assertTrue(title.performLongClick())
        compose.onNodeWithText(compose.activity.getString(R.string.use_browser_open)).assertIsDisplayed()
        assertNull(nextIntent())
    }

    private fun confirmExternal() {
        compose.onNodeWithText(compose.activity.getString(R.string.yes)).performClick()
        compose.waitForIdle()
    }

    @Suppress("DEPRECATION")
    private fun assertUnsupported() {
        assertNull(nextIntent())
        val message = ShadowToast.getLatestToast()?.view?.findViewById<TextView>(R.id.tv_text)?.text
        assertEquals(compose.activity.getString(R.string.read_chapter_external_unsupported), message?.toString())
    }

    private fun assertInternalClick() {
        assertTrue(title.performClick())
        val intent = requireNotNull(nextIntent())
        assertEquals(WebViewActivity::class.java.name, intent.component?.className)
        assertEquals(chapter, intent.getStringExtra("url"))
        assertEquals(title.text.toString(), intent.getCharSequenceExtra("title").toString())
        assertEquals(source.bookSourceUrl, intent.getStringExtra("sourceOrigin"))
        assertEquals(source.bookSourceName, intent.getStringExtra("sourceName"))
        assertEquals(SourceType.book, intent.getIntExtra("sourceType", -1))
        assertNull(nextIntent())
    }

    @Test
    fun shortPressIgnoresExternalPreferenceAndKeepsSourceOptions() {
        AppConfig.readUrlInBrowser = true
        assertInternalClick()
        assertTrue(AppConfig.readUrlInBrowser)
    }

    @Test
    fun confirmOpensOnlyThePressedUrlExternallyOnce() {
        AppConfig.readUrlInBrowser = false
        longPress()
        url.tag = "https://example.org/chapter/43"
        confirmExternal()
        val target = requireNotNull(nextIntent())
        assertEquals(Intent.ACTION_VIEW, target.action)
        assertTrue(target.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertEquals(page, target.dataString)
        assertNull(nextIntent())
        assertFalse(AppConfig.readUrlInBrowser)
        url.tag = chapter
        assertInternalClick()
    }

    @Test
    fun nonWebAndMalformedAddressesStayInReaderWithoutAChooser() {
        for (invalid in listOf("chapter:42", "/book/42", "https:///42", "https://bad host/42")) {
            ShadowToast.reset()
            url.tag = invalid
            longPress()
            assertNull(ShadowToast.getLatestToast())
            confirmExternal()
            assertUnsupported()
        }
    }

    @Test
    fun missingBrowserShowsMessageWithoutFallingBackOrChangingPreference() {
        AppConfig.readUrlInBrowser = true
        val application = shadowOf(compose.activity.application)
        application.checkActivities(true)
        try {
            longPress()
            confirmExternal()
            assertUnsupported()
        } finally {
            application.checkActivities(false)
        }
        assertTrue(AppConfig.readUrlInBrowser)
        assertInternalClick()
    }

    @Test
    fun systemDenialShowsTheSameMessage() {
        bindMenu(object : ContextThemeWrapper(compose.activity, R.style.AppTheme_Light) {
            override fun startActivity(intent: Intent) {
                assertEquals(Intent.ACTION_VIEW, intent.action)
                throw SecurityException("External browser blocked")
            }
        })
        longPress()
        confirmExternal()
        assertUnsupported()
    }

    @Test
    fun declineAndDismissNeverOpenOrChangeThePreference() {
        AppConfig.readUrlInBrowser = true
        ShadowToast.reset()
        url.tag = "chapter:42"
        longPress()
        compose.onNodeWithText(compose.activity.getString(R.string.no)).performClick()
        compose.waitForIdle()
        assertNull(nextIntent())
        assertTrue(AppConfig.readUrlInBrowser)
        longPress()
        ShadowDialog.getLatestDialog().cancel()
        compose.waitForIdle()
        assertNull(nextIntent())
        assertNull(ShadowToast.getLatestToast())
        assertTrue(AppConfig.readUrlInBrowser)
        url.tag = chapter
        assertInternalClick()
    }

    @Test
    fun localBookAndMissingAddressDoNotLaunchOrAsk() {
        val previous = ShadowDialog.getLatestDialog()
        ReadBook.isLocalBook = true
        title.performClick()
        assertTrue(title.performLongClick())
        ReadBook.isLocalBook = false
        url.tag = null
        title.performClick()
        assertTrue(title.performLongClick())
        assertEquals(previous, ShadowDialog.getLatestDialog())
        assertNull(nextIntent())
    }
}
