package io.legado.app.help.config

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class TextSelectionActionOrderPreferenceTest {
    @Test
    fun defaultOrderFillsInWithoutReplacingSavedOrder() {
        val originalOrder = TextSelectionActionOrder.load()
        val defaultOrder = listOf(
            "replace", "copy", "highlight", "read_aloud", "search", "ai_purify",
            "scene_illustration", "character_card", "dictionary", "browser", "share", "edit",
        )
        try {
            TextSelectionActionOrder.saveOrder(emptyList())
            assertEquals(defaultOrder, TextSelectionActionOrder.load().map { it.key })

            val saved = listOf(TextSelectionBuiltInAction.COPY, TextSelectionBuiltInAction.REPLACE)
            TextSelectionActionOrder.saveOrder(saved)
            assertEquals(
                listOf("copy", "replace") + defaultOrder.drop(2),
                TextSelectionActionOrder.load().map { it.key },
            )
        } finally {
            TextSelectionActionOrder.saveOrder(originalOrder)
        }
    }
}
