package io.legado.app.ui.main.explore

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w372dp-h827dp-xxhdpi", application = InterfaceFontTestApplication::class)
class ExploreGridLabelTest {
    @get:Rule val compose = createComposeRule()

    private val snapshot = NgThemeResolver.resolve(
        NgLegacyThemeInput(
            primaryColor = 0xFFFFF1E8.toInt(), accentColor = 0xFF008577.toInt(),
            backgroundColor = 0xFFFFF9F5.toInt(), bottomBackground = 0xFFFFF1E8.toInt(),
            errorColor = 0xFFB3261E.toInt(), isDark = false, isEInk = false,
        )
    )

    private fun layout(name: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(name, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    @Test
    fun folderAndFourSourceNamesFitWithoutShrinkingOrTruncating() {
        val names = listOf("起点正版", "QQ阅读正版", "七猫直连", "番茄直连")
        val sources = names.mapIndexed { i, name -> BookSourcePart("url$i", name, "NGJS") } +
            BookSourcePart("other", "其他", "已阻止弹窗")
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                ExploreGroupedSourceGrid(
                    sources = sources, groups = listOf("NGJS", "已阻止弹窗"),
                    loadingSourceUrls = emptySet(), bottomInset = 0.dp, scrollToTopToken = 0L,
                    onOpenSource = {}, onSourceAction = { _, _ -> },
                )
            }
        }
        assertEquals(1, layout("已阻止弹窗").lineCount)
        compose.onNodeWithText("NGJS").performClick()
        names.forEach { name ->
            val result = layout(name)
            assertEquals(name, 13.sp, result.layoutInput.style.fontSize)
            assertEquals(name, 1, result.lineCount)
            assertFalse(name, result.isLineEllipsized(0))
        }
    }

    @Test
    fun narrowTileAndLargeFontKeepTwoLinesForLongNames() {
        val name = "QQ阅读正版"
        val longName = "很长的书源名称".repeat(4)
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                    Column(Modifier.width(72.dp)) {
                        ExploreGridLabel(name)
                        ExploreGridLabel(longName)
                    }
                }
            }
        }
        val result = layout(name)
        assertEquals(2, result.lineCount)
        assertFalse(result.isLineEllipsized(1))
        assertTrue(name.length - result.getLineStart(1) >= 2)
        val overflow = layout(longName)
        assertEquals(2, overflow.lineCount)
        assertTrue(overflow.isLineEllipsized(1))
    }
}
