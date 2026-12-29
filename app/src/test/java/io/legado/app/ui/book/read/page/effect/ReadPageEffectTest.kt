package io.legado.app.ui.book.read.page.effect

import io.legado.app.constant.PageAnim
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadPageEffect
import io.legado.app.help.config.manualPageModes
import io.legado.app.utils.GSON
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadPageEffectTest {
    @Test fun manualTabsDoNotRenumberExistingModes() {
        assertEquals(listOf(0, 1, 2, 5, 3, 4), manualPageModes.map { it.first })
        assertEquals(6, ReadPageEffect.entries.map { it.key }.distinct().size)
        assertEquals(ReadPageEffect.CURL, ReadPageEffect.fromKey(null))
        assertEquals(ReadPageEffect.CURL, ReadPageEffect.fromKey("unknown"))
    }

    @Test fun styleAndSpeedRoundTripWithTheEffectiveLayout() {
        val old = GSON.fromJson("""{"pageAnim":3}""", ReadBookConfig.Config::class.java)
        assertEquals(ReadPageEffect.CURL, ReadPageEffect.fromKey(old.pageEffectKey))
        assertEquals(1f, old.pageEffectSpeed, 0f)
        val shared = ReadBookConfig.Config(
            pageAnim = PageAnim.effectPageAnim,
            pageEffectKey = ReadPageEffect.FIREFLIES.key,
            pageEffectSpeed = .7f,
        )
        val independent = old.copyForBook(shared)
        val export = old.copy().apply { copyPageAnimationFrom(shared) }
        for (preset in listOf(independent, export)) {
            val obj = GSON.toJsonTree(preset).asJsonObject
            assertEquals(5, obj["pageAnim"].asInt)
            assertEquals("fireflies", obj["pageEffectKey"].asString)
            assertEquals(.7f, obj["pageEffectSpeed"].asFloat, 0f)
            val restored = GSON.fromJson(obj, ReadBookConfig.Config::class.java)
            assertEquals("fireflies", restored.pageEffectKey)
            assertEquals(.7f, restored.pageEffectSpeed, 0f)
        }
        assertEquals(3, GSON.toJsonTree(old).asJsonObject["pageAnim"].asInt)
    }

    @Test fun speedOnlyChangesPlaybackDuration() {
        assertEquals(800, effectDuration(300, .5f))
        assertEquals(400, effectDuration(300, 1f))
        assertEquals(200, effectDuration(300, 2f))
        assertEquals(400, effectDuration(300, Float.NaN))
        assertEquals(800, effectDuration(300, 0f))
        assertEquals(200, effectDuration(300, 12f))
    }

    @Test fun lineBandsUseWhitespaceAndCoverTheWholeFrame() {
        val scan = booleanArrayOf(false, true, true, false, false, false, true, true, false)
        assertArrayEquals(intArrayOf(0, 45, 90), PageInkSample.lineBounds(scan, 90))
        assertArrayEquals(intArrayOf(0, 50), PageInkSample.lineBounds(BooleanArray(20), 50))
        assertArrayEquals(intArrayOf(0, 50), PageInkSample.lineBounds(BooleanArray(20) { true }, 50))
    }
}
