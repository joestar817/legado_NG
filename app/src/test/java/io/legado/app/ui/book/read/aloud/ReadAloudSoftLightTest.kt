package io.legado.app.ui.book.read.aloud

import androidx.compose.ui.graphics.luminance
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.ListeningMotionConfig
import io.legado.app.help.config.ReadAloudPlayerBackground
import io.legado.app.help.config.ReadAloudPlayerDisplayConfig
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.utils.removePref
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import splitties.init.appCtx

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class ReadAloudSoftLightTest {
    @Test
    fun defaultsToSoftLightAndRetainsCoverFillAcrossLayoutChanges() {
        val config = ReadAloudPlayerDisplayConfig
        val previous = config.simpleSubtitle
        appCtx.removePref(PreferKey.readAloudPlayerSoftLight)
        try {
            assertTrue(config.forReadAloud().softLight)
            config.softLight = false
            config.simpleSubtitle = !previous
            assertFalse(config.forReadAloud().softLight)
            config.simpleSubtitle = previous
            assertFalse(config.forReadAloud().softLight)
            config.softLight = true
            assertTrue(config.forReadAloud().softLight)
        } finally {
            config.simpleSubtitle = previous
            appCtx.removePref(PreferKey.readAloudPlayerSoftLight)
        }
    }

    @Test
    fun playbackBackgroundUsesTheExistingSettingsWithoutLosingTheEffectOrDrawer() {
        val config = ReadAloudPlayerDisplayConfig
        val original = config.forReadAloud()
        val motion = ListeningMotionConfig.current()
        try {
            for (choice in listOf(
                ReadAloudPlayerBackground.COVER_FILL,
                ReadAloudPlayerBackground.MOTION,
                ReadAloudPlayerBackground.SOFT_LIGHT,
                ReadAloudPlayerBackground.MOTION,
            )) {
                val previousSoftLight = config.softLight
                config.selectBackground(choice)
                val display = config.forReadAloud()
                val current = ListeningMotionConfig.current()
                assertEquals(choice, display.background(current.enabled))
                assertEquals(original.copy(softLight = display.softLight), display)
                assertEquals(motion.copy(enabled = choice == ReadAloudPlayerBackground.MOTION), current)
                if (current.enabled) assertEquals(previousSoftLight, display.softLight)
            }
        } finally {
            config.softLight = original.softLight
            ListeningMotionConfig.enabled = motion.enabled
        }
    }

    @Test
    fun liquidDrawerIsDefaultAndRemembersDynamicColorWithoutChangingTheBackground() {
        val config = ReadAloudPlayerDisplayConfig
        appCtx.removePref(PreferKey.readAloudPlayerLiquidDrawer)
        try {
            val original = config.forReadAloud()
            assertTrue(original.liquidDrawer)
            config.liquidDrawer = false
            assertEquals(original.copy(liquidDrawer = false), config.forReadAloud())
            config.liquidDrawer = true
            assertEquals(original, config.forReadAloud())
            assertFalse(config.current().liquidDrawer)
        } finally {
            appCtx.removePref(PreferKey.readAloudPlayerLiquidDrawer)
        }
    }

    @Test
    fun aSmallRedBadgeDoesNotTintANeutralCover() {
        val cover = IntArray(100) { if (it < 3) 0xFFED2820.toInt() else 0xFFCECECE.toInt() }
        assertEquals(SoftLightPalette.neutral, SoftLightPalette.from(cover))
        assertEquals(SoftLightPalette.neutral, SoftLightPalette.from(intArrayOf()))
        assertEquals(SoftLightPalette.neutral, SoftLightPalette.from(IntArray(100) { 0x00FF0000 }))
    }

    @Test
    fun goldOnBlackAndPaleBlueKeepTheirDifferentColors() {
        val gold = SoftLightPalette.from(IntArray(100) {
            if (it < 20) 0xFFF7C748.toInt() else 0xFF171717.toInt()
        })
        val blue = SoftLightPalette.from(IntArray(100) { 0xFFB8D8F8.toInt() })
        assertTrue(gold.primary.red > gold.primary.blue)
        assertTrue(blue.primary.blue > blue.primary.red)
        for (palette in listOf(gold, blue, SoftLightPalette.neutral)) {
            for (background in listOf(palette.body, palette.base, palette.bottom)) {
                val contrast = (ReadAloudPlayerColors.secondary.luminance() + .05f) /
                    (background.luminance() + .05f)
                assertTrue(contrast >= 4.5f)
            }
        }
    }

    @Test
    fun twoLargeColorFamiliesSurviveRearrangingTheCover() {
        val pixels = IntArray(200) { if (it < 130) 0xFFC49938.toInt() else 0xFF128E90.toInt() }
        val result = SoftLightPalette.from(pixels)
        assertTrue(result.primary.red > result.primary.blue)
        assertTrue(result.secondary.green > result.secondary.red)
        assertEquals(result, SoftLightPalette.from(pixels.reversedArray()))
    }
}
