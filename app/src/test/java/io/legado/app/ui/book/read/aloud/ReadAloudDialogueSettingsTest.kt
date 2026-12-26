package io.legado.app.ui.book.read.aloud

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadAloudDialogueSettings
import io.legado.app.help.config.ReadAloudPlayerDisplayConfig
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class ReadAloudDialogueSettingsTest {
    @Test fun onlyMultiVoiceTtsUsesDialogueAndRemembersItsOwnSettings() {
        val config = ReadAloudPlayerDisplayConfig
        AppConfig.readAloudScenarioMode = 1
        assertFalse(config.forReadAloud().autoHideControls)
        assertFalse(config.forReadAloud().simpleSubtitle)
        config.autoHideControls = true
        config.simpleSubtitle = true
        assertEquals(ReadAloudDialogueSettings(), config.forReadAloud().dialogue)
        val modified = ReadAloudDialogueSettings(false, true, 52, 23, 10)
        config.saveDialogue(modified)
        assertEquals(modified, config.forReadAloud().dialogue)
        assertNull(config.current().dialogue)
        AppConfig.readAloudScenarioMode = 0
        val single = config.forReadAloud()
        assertNull(single.dialogue)
        assertTrue(single.autoHideControls)
        assertTrue(single.simpleSubtitle)
        assertFalse(config.current().autoHideControls)
        assertFalse(config.current().simpleSubtitle)
        AppConfig.readAloudScenarioMode = 1
        assertEquals(modified, config.forReadAloud().dialogue)
        config.showPageIndicator = false
        assertEquals(listOf(ReadAloudPlayerPage.COVER), config.forReadAloud().pages)
        assertEquals(1, AppConfig.readAloudScenarioMode)
    }
}
