package io.legado.app.ui.config

import android.app.Application
import android.content.Intent
import android.view.View
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.help.ai.AiDefaultProviders
import io.legado.app.help.ai.AiModelGenerationTestProtocol
import io.legado.app.help.ai.AiProviderStore
import io.legado.app.help.ai.apiKeyForRequest
import io.legado.app.help.ai.generationApiPath
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h780dp", application = InterfaceFontTestApplication::class)
class AiAgnesRouteFormInteractionTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun switchingAddressesAndRenamingFromTheProviderListKeepsOneToolbar() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val provider = AiDefaultProviders.all().single { it.id == AiDefaultProviders.AGNES_ID }
        AiProviderStore.saveProviders(listOf(provider.copy(apiKey = "fixture")))
        val intent = Intent(ctx, ConfigActivity::class.java).apply {
            putExtra("configTag", ConfigTag.AI_CONFIG)
            putExtra(AiConfigFragment.EXTRA_INITIAL_PAGE, AiConfigFragment.PAGE_PROVIDERS)
            putExtra(ConfigActivity.EXTRA_AI_CONFIG_DIRECT_ENTRY, true)
        }
        val label = ctx.getString(R.string.ai_base_url)
        val field = compose.onNodeWithContentDescription(label)
        val card = compose.onNode(hasText(provider.name) and hasAnyAncestor(hasTestTag("management_item_${provider.id}")))
        val primary = "https://apihub.agnes-ai.com/v1"
        val backup = "https://apihub.agnes-ai.cn/v1"
        ActivityScenario.launch<ConfigActivity>(intent).use { scenario ->
            card.performClick()
            field.assertIsDisplayed().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            val otherLabel = compose.onNodeWithText(ctx.getString(R.string.ai_chat_completions_path))
            assertEquals(otherLabel.fetchSemanticsNode().boundsInRoot.left,
                compose.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.left, 1f)
            fun assertAddress(url: String) {
                field.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, url))
                compose.onNode(hasText(url) and hasSetTextAction()).assertDoesNotExist()
                val saved = requireNotNull(AiProviderStore.provider(provider.id))
                assertEquals(url, saved.baseUrl)
                assertEquals("fixture", saved.apiKeyForRequest())
                assertEquals("/responses", saved.generationApiPath(AiModelGenerationTestProtocol.RESPONSES))
                scenario.onActivity {
                    assertEquals(View.GONE, it.findViewById<View>(R.id.title_bar).visibility)
                    assertEquals(View.GONE, it.findViewById<View>(R.id.floating_title_bar).visibility)
                    assertEquals(View.VISIBLE, it.findViewById<View>(R.id.compose_provider_detail).visibility)
                }
            }
            val options = listOf(
                Triple(R.string.ai_api_route_international_backup, "apihub.agnes-ai.cn", backup),
                Triple(R.string.ai_api_route_international_primary, "apihub.agnes-ai.com", primary),
            )
            field.performClick()
            for ((route, host) in options) {
                val text = ctx.getString(R.string.ai_api_route_option, ctx.getString(route), host)
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                assertEquals(FontWeight.Normal, layouts.single().layoutInput.style.fontWeight)
            }
            Espresso.pressBack()
            assertAddress(primary)
            for ((route, host, url) in options) {
                field.performClick()
                compose.onNodeWithText(ctx.getString(R.string.ai_api_route_option, ctx.getString(route), host)).performClick()
                assertAddress(url)
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                card.performClick()
                assertAddress(url)
            }
            compose.onNode(hasSetTextAction() and hasText(provider.name)).performTextReplacement("Agnes test")
            assertAddress(primary)
            scenario.onActivity { assertEquals("Agnes test", it.title) }
        }
    }
}
