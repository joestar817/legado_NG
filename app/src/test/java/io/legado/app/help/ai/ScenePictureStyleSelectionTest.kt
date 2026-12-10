package io.legado.app.help.ai

import com.google.gson.Gson
import io.legado.app.help.book.ReaderScenePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScenePictureStyleSelectionTest {
    private val film = AiImageStyle("GUOMAN", "Film style", "Use 2D animation.")
    private val custom = AiImageStyle("custom", "Ink study", "Use ink washes.")
    private val styles = listOf(film, custom)

    @Test
    fun unsetAndClearedSelectionsUseNoStyle() {
        assertNull(ScenePictureStyleStore.resolve(styles, null))
        assertNull(ScenePictureStyleStore.resolve(styles, ""))
        assertNull(ScenePictureStyleStore.resolve(emptyList(), null))
    }

    @Test
    fun onlyAnExplicitEnabledStyleIsUsed() {
        assertEquals(film, ScenePictureStyleStore.resolve(styles, film.id))
        assertEquals(custom, ScenePictureStyleStore.resolve(styles, custom.id))
        assertNull(ScenePictureStyleStore.resolve(styles, "removed"))
        assertNull(ScenePictureStyleStore.resolve(listOf(film, custom.copy(enabled = false)), custom.id))
    }

    @Test
    fun standardFlowPrefersTheLastInsertedStyleThenTheBookSelection() {
        assertEquals(custom, ScenePictureStyleStore.resolveStandard(styles, film.id, custom.id))
        assertEquals(film, ScenePictureStyleStore.resolveStandard(styles, film.id, null))
        assertEquals(film, ScenePictureStyleStore.resolveStandard(styles, film.id, "removed"))
        assertEquals(film, ScenePictureStyleStore.resolveStandard(listOf(film, custom.copy(enabled = false)), film.id, custom.id))
        assertNull(ScenePictureStyleStore.resolveStandard(styles, null, null))
        assertNull(ScenePictureStyleStore.resolveStandard(styles, film.id, ""))
    }

    @Test
    fun savedUnspecifiedStyleIsDistinctFromAbsentHistory() {
        val gson = Gson()
        val previous = gson.fromJson("""{"style":"GUOMAN"}""", ReaderScenePreferences::class.java)
        assertNull(previous.lastStandardStyleId)
        val saved = gson.toJson(previous.copy(lastStandardStyleId = ""))
        val restored = gson.fromJson(saved, ReaderScenePreferences::class.java)
        assertEquals("", restored.lastStandardStyleId)
        assertNull(ScenePictureStyleStore.resolveStandard(styles, restored.styleId, restored.lastStandardStyleId))
    }

    @Test
    fun generationAppendsAStyleOnlyWhenSpecified() {
        val prompt = "Two characters face each other."
        assertEquals(prompt, sceneImagePromptWithStyle(prompt, ScenePictureStyleStore.resolve(styles, null)))
        assertEquals("$prompt\n\nUse ink washes.",
            sceneImagePromptWithStyle(prompt, ScenePictureStyleStore.resolve(styles, custom.id)))
    }
}
