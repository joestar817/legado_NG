package io.legado.app.help.config

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.JsonObject
import io.legado.app.constant.PreferKey
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.utils.defaultSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class TextSelectionColorModePreferenceTest {
    @Test
    fun defaultsToWhiteOnBlackAndSurvivesReaderSettingsCaptureAndRestore() {
        val preferences = ApplicationProvider.getApplicationContext<Context>().defaultSharedPreferences
        val key = PreferKey.textSelectionFollowFloatingPalette
        val existed = preferences.contains(key)
        val original = preferences.getBoolean(key, false)
        try {
            preferences.edit().remove(key).commit()
            assertEquals(TextSelectionColorMode.BLACK_WHITE, TextSelectionActionOrder.colorMode())
            assertFalse(ReadPresetPreferences.capture().get(key).asBoolean)

            TextSelectionActionOrder.setColorMode(TextSelectionColorMode.FOLLOW_FLOATING)
            val saved = ReadPresetPreferences.capture().get(key)
            assertTrue(saved.asBoolean)
            ReadPresetPreferences.apply(JsonObject())
            assertEquals(TextSelectionColorMode.FOLLOW_FLOATING, TextSelectionActionOrder.colorMode())

            TextSelectionActionOrder.setColorMode(TextSelectionColorMode.BLACK_WHITE)
            ReadPresetPreferences.apply(JsonObject().apply { add(key, saved) })
            assertEquals(TextSelectionColorMode.FOLLOW_FLOATING, TextSelectionActionOrder.colorMode())
        } finally {
            val editor = preferences.edit()
            if (existed) editor.putBoolean(key, original) else editor.remove(key)
            editor.commit()
        }
    }
}
