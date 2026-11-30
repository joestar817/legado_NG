package io.legado.app.ui.config

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp", application = InterfaceFontTestApplication::class)
class AiConfigBackNavigationTest {
    @Test
    fun directReaderSettingsFinishOnSystemBack() {
        val shortcuts = mapOf(
            AiConfigFragment.PAGE_PURIFY to R.string.ai_purify,
            AiConfigFragment.PAGE_CHARACTER_CARD to R.string.ai_character_card,
            AiConfigFragment.PAGE_SCENE_ILLUSTRATION to R.string.ai_scene_illustration,
            AiConfigFragment.PAGE_READ_ALOUD to R.string.ai_read_aloud,
        )
        for ((page, title) in shortcuts) {
            ActivityScenario.launch<ConfigActivity>(aiSettingsIntent(page, directEntry = true)).use { scenario ->
                scenario.onActivity { activity ->
                    assertEntryPage(activity, title)
                    activity.onBackPressedDispatcher.onBackPressed()
                    assertTrue("$page should close the settings activity", activity.isFinishing)
                }
            }
        }
    }

    @Test
    fun directEntryKeepsItsPageAndBackDestinationAfterRecreation() {
        val intent = aiSettingsIntent(AiConfigFragment.PAGE_SCENE_ILLUSTRATION, directEntry = true)
        ActivityScenario.launch<ConfigActivity>(intent).use { scenario ->
            scenario.onActivity { assertEntryPage(it, R.string.ai_scene_illustration) }
            scenario.recreate()
            scenario.onActivity { activity ->
                assertEntryPage(activity, R.string.ai_scene_illustration)
                activity.onHomeNavigationSelected()
                assertTrue(activity.isFinishing)
            }
        }
    }

    @Test
    fun allSettingsMenuReturnsFromItsChildBeforeFinishing() {
        ActivityScenario.launch<ConfigActivity>(aiSettingsIntent()).use { scenario ->
            scenario.onActivity { activity ->
                val fragments = activity.supportFragmentManager
                fragments.executePendingTransactions()
                assertTrue(fragments.findFragmentById(R.id.configFrameLayout) is AiConfigMenuFragment)

                activity.openAiConfigPage(AiConfigFragment.PAGE_BUILTIN)
                fragments.executePendingTransactions()
                assertTrue(fragments.findFragmentById(R.id.configFrameLayout) is AiConfigFragment)
                assertEquals(1, fragments.backStackEntryCount)

                activity.onBackPressedDispatcher.onBackPressed()
                fragments.executePendingTransactions()
                assertTrue(fragments.findFragmentById(R.id.configFrameLayout) is AiConfigMenuFragment)
                assertFalse(activity.isFinishing)

                activity.onBackPressedDispatcher.onBackPressed()
                assertTrue(activity.isFinishing)
            }
        }
    }

    private fun assertEntryPage(activity: ConfigActivity, title: Int) {
        val fragments = activity.supportFragmentManager
        fragments.executePendingTransactions()
        assertTrue(fragments.findFragmentById(R.id.configFrameLayout) is AiConfigFragment)
        assertEquals(0, fragments.backStackEntryCount)
        assertEquals(activity.getString(title), activity.title.toString())
    }

    private fun aiSettingsIntent(page: String? = null, directEntry: Boolean = false): Intent {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return Intent(context, ConfigActivity::class.java).apply {
            putExtra("configTag", ConfigTag.AI_CONFIG)
            if (page != null) putExtra(AiConfigFragment.EXTRA_INITIAL_PAGE, page)
            if (directEntry) putExtra(ConfigActivity.EXTRA_AI_CONFIG_DIRECT_ENTRY, true)
        }
    }
}
