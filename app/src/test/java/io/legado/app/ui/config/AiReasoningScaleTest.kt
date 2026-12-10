package io.legado.app.ui.config

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.help.ai.AiReasoningProtocol
import io.legado.app.help.ai.AiReasoningSelection
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h720dp-xxhdpi", application = InterfaceFontTestApplication::class)
class AiReasoningScaleTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun dialRanksOnlyTheCurrentModelsExplicitEfforts() {
        val levels = listOf("off", "auto", "low", "medium", "high", "budget:512")
        val selection = selection(levels, "high")
        assertEquals(1f, selection.dial().fraction)
        assertEquals(3, selection.dial().levelCount)
        assertEquals(.5f, selection.dial("medium").fraction)
        assertEquals(AiDialMode.OFF, selection.dial("off").mode)
        assertEquals(AiDialMode.AUTO, selection.dial("auto").mode)
        assertEquals(AiDialMode.ON, selection.dial("budget:512").mode)
        assertEquals(AiDialMode.UNAVAILABLE, selection.dial("unknown").mode)
        assertEquals(.4f, selection(listOf("auto", "low", "medium", "high", "xhigh", "max", "ultra"), "high").dial().fraction)
        assertEquals(1f, selection(listOf("auto", "custom"), "custom").dial().fraction)
        assertEquals(AiDialMode.UNAVAILABLE, selection(listOf("auto"), "auto").dial().mode)
    }

    @Test
    fun sliderCommitsAChoiceAndCanExplicitlySelectAFallbackAtTheSamePosition() {
        val available = mutableStateOf(listOf("off", "auto", "low", "max"))
        var preferred = "max"
        val theme = NgThemeResolver.resolve(NgLegacyThemeInput(
            primaryColor = 0xFFFFF1E8.toInt(), accentColor = 0xFF38608F.toInt(),
            backgroundColor = 0xFFFFF9F5.toInt(), bottomBackground = 0xFFFFF1E8.toInt(),
            errorColor = 0xFFB3261E.toInt(), isDark = false, isEInk = true,
        ))
        composeRule.setContent {
            val options = available.value
            NgAppTheme(snapshot = theme, updateSystemBars = false) {
                AiModelReasoningControls("Reasoning depth", createPicker = {
                    val current = preferred.takeIf(options::contains) ?: "auto"
                    AiModelReasoningPicker(selection(options, current), current != preferred) { preferred = it }
                }, onChanged = {})
            }
        }
        val slider = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        composeRule.onNodeWithText("max").assertIsDisplayed()
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        composeRule.onNodeWithText("Off").assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals("off", preferred)
            available.value = listOf("auto", "fast", "deep")
        }
        composeRule.onNodeWithText("Auto").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals("off", preferred) }
        // The semantics node includes extra horizontal padding. Tap the visible thumb.
        slider.performTouchInput { click(Offset(width * .09f, center.y)) }
        composeRule.runOnIdle { assertEquals("auto", preferred) }
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        composeRule.onNodeWithText("deep").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals("deep", preferred) }
    }

    private fun selection(options: List<String>, value: String) =
        AiReasoningSelection(options, value, supported = true, isTrial = false, protocol = AiReasoningProtocol.EFFORT)
}
