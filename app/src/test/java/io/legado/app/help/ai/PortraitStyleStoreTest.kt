package io.legado.app.help.ai

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import io.legado.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [35])
class PortraitStyleStoreTest {
    private val app = RuntimeEnvironment.getApplication()
    private val resourceStrings = mapOf(
        R.string.ai_character_portrait_style_campus to "Campus illustration",
        R.string.ai_character_portrait_direction_campus to "Linework: Delicate outlines.\nLighting: Soft light.",
        R.string.ai_character_portrait_style_cel_animation to "Anime cel shading",
        R.string.ai_character_portrait_direction_cel_animation to "Shading: Blocks of color with crisp shadow edges.",
        R.string.ai_character_portrait_style_donghua_2d to "2D Chinese animation",
        R.string.ai_character_portrait_direction_donghua_2d to "Linework: Clear contours with varying line weight.",
        R.string.ai_character_portrait_style_donghua_3d to "3D Chinese fantasy animation",
        R.string.ai_character_portrait_direction_donghua_3d to "Character rendering: Semi-realistic 3D fantasy animation.",
        R.string.ai_character_portrait_style_urban_3d to "3D urban animation",
        R.string.ai_character_portrait_direction_urban_3d to "Character rendering: Semi-realistic 3D urban animation.",
    )
    private val context = object : ContextWrapper(app) {
        private val testResources = object : Resources(app.assets, app.resources.displayMetrics, app.resources.configuration) {
            override fun getString(id: Int): String = resourceStrings.getValue(id)
        }

        override fun getResources(): Resources = testResources
    }
    private val preferences get() = context.getSharedPreferences("portrait-generation-styles", Context.MODE_PRIVATE)

    @Before
    fun clearPreferences() {
        preferences.edit().clear().commit()
    }

    @Test
    fun seedsFiveEditableStylesAndKeepsAnIntentionallyEmptyList() {
        val seeded = PortraitStyleStore.list(context)
        assertEquals(
            listOf(
                PortraitStyle("campus", "Campus illustration", resourceStrings.getValue(R.string.ai_character_portrait_direction_campus)),
                PortraitStyle("cel_animation", "Anime cel shading", resourceStrings.getValue(R.string.ai_character_portrait_direction_cel_animation)),
                PortraitStyle("donghua_2d", "2D Chinese animation", resourceStrings.getValue(R.string.ai_character_portrait_direction_donghua_2d)),
                PortraitStyle("donghua_3d", "3D Chinese fantasy animation", resourceStrings.getValue(R.string.ai_character_portrait_direction_donghua_3d)),
                PortraitStyle("urban_3d", "3D urban animation", resourceStrings.getValue(R.string.ai_character_portrait_direction_urban_3d)),
            ),
            seeded,
        )
        assertTrue(preferences.contains("styles"))
        PortraitStyleStore.delete(context, seeded.mapTo(hashSetOf(), PortraitStyle::id))
        assertTrue(PortraitStyleStore.list(context).isEmpty())
    }

    @Test
    fun persistsCreationBulkTogglesAndEditsWithoutChangingIdentity() {
        val created = PortraitStyleStore.save(context, null, "  Ink wash ", " Rice paper \n Wet brush  ").last()
        assertEquals("Ink wash", created.name)
        assertEquals("Rice paper \n Wet brush", created.prompt)
        assertTrue(created.enabled)

        val selected = setOf("campus", created.id)
        PortraitStyleStore.setEnabled(context, selected, false)
        PortraitStyleStore.save(context, created.id, "Study", "Simplify the palette")
        val updated = PortraitStyleStore.list(context)
        assertFalse(updated.first().enabled)
        assertTrue(updated[1].enabled)
        assertEquals(PortraitStyle(created.id, "Study", "Simplify the palette", enabled = false), updated.last())

        PortraitStyleStore.setEnabled(context, selected, true)
        assertTrue(PortraitStyleStore.list(context).all(PortraitStyle::enabled))
    }

    @Test
    fun reordersMatchingIdsWithoutLosingOmittedStylesOrDuplicatingEntries() {
        val original = PortraitStyleStore.save(context, null, "Ink wash", "Ink on paper")
        val first = original.first().id
        val last = original.last().id
        val moved = PortraitStyleStore.reorder(context, listOf(last, "unknown", first, last))
        assertEquals(listOf(last, "cel_animation", "donghua_2d", "donghua_3d", "urban_3d", first), moved.map(PortraitStyle::id))
        assertEquals(moved, PortraitStyleStore.list(context))
    }

    @Test
    fun invalidEditsAndCorruptStoredDataNeverOverwriteTheSavedList() {
        val original = PortraitStyleStore.list(context)
        assertThrows(IllegalArgumentException::class.java) {
            PortraitStyleStore.save(context, original.first().id, "  ", "Description")
        }
        assertEquals(original, PortraitStyleStore.save(context, "removed-style", "Study", "Description"))

        val unreadable = "not json"
        preferences.edit().putString("styles", unreadable).commit()
        assertThrows(RuntimeException::class.java) {
            PortraitStyleStore.save(context, null, "New style", "Description")
        }
        assertEquals(unreadable, preferences.getString("styles", null))
    }

    @Test
    fun lastUsedStyleIsScopedToTheBookAndRemembersExplicitUnspecified() {
        val book = "山河稷\n姬叉"
        val other = "另一本书\n作者"
        assertNull(PortraitStyleStore.lastUsedStyleId(context, book))
        PortraitStyleStore.recordUsedStyle(context, book, "cel_animation")
        assertEquals("cel_animation", PortraitStyleStore.lastUsedStyleId(context, book))
        assertNull(PortraitStyleStore.lastUsedStyleId(context, other))

        PortraitStyleStore.recordUsedStyle(context, book, "")
        assertEquals("", PortraitStyleStore.lastUsedStyleId(context, book))
        assertNull(PortraitStyleStore.lastUsedStyleId(context, other))
    }

    @Test
    fun usesTheCurrentBookChoiceThenTheEnabledSuggestion() {
        val styles = listOf(
            PortraitStyle("ink", "古风国漫", "干净线稿。"),
            PortraitStyle("cel", "赛璐璐", "清晰色块。"),
            PortraitStyle("disabled", "停用", "", enabled = false),
        )
        assertEquals("ink", defaultPortraitStyleId(styles, "ink", "cel"))
        assertEquals("cel", defaultPortraitStyleId(styles, null, "cel"))
        assertEquals("cel", defaultPortraitStyleId(styles, "removed", "cel"))
        assertEquals("cel", defaultPortraitStyleId(styles, "disabled", "cel"))
        assertEquals("", defaultPortraitStyleId(styles, "", "cel"))
        assertEquals("", defaultPortraitStyleId(styles, null, "disabled"))
        assertEquals("", defaultPortraitStyleId(styles, null, null))
    }
}
