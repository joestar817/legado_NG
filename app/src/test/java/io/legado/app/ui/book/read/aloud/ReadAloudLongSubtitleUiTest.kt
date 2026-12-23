package io.legado.app.ui.book.read.aloud

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.help.config.ReadAloudPlayerDisplaySettings
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.google.gson.Gson
import com.google.gson.JsonObject

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w372dp-h826dp-xxhdpi", application = InterfaceFontTestApplication::class)
class ReadAloudLongSubtitleUiTest {
    @get:Rule val compose = createComposeRule()
    private val snapshot = NgThemeResolver.resolve(NgLegacyThemeInput(
        primaryColor = 0xFFFFF1E8.toInt(), accentColor = 0xFF008577.toInt(),
        backgroundColor = 0xFFFFF9F5.toInt(), bottomBackground = 0xFFFFF1E8.toInt(),
        errorColor = 0xFFB3261E.toInt(), isDark = false, isEInk = false,
    ))

    private fun realParagraph(): String {
        val file = System.getProperty("subtitleFixtures")?.let { File(it,"real-current-chapter.json") }
        if (file?.isFile == true) {
            val chapter = Gson().fromJson(file.readText().removePrefix("\uFEFF"), JsonObject::class.java)
            return chapter.getAsJsonArray("paragraphs").map { it.asString.trim() }.maxBy { it.length }
        }
        return "实际段落显示测试，不能截断。".repeat(20)
    }

    @Test fun coverCardScrollsCompleteRealParagraphToEndAndBack() {
        val text = realParagraph()
        var cursor by mutableIntStateOf(0)
        var playing by mutableStateOf(false)
        lateinit var scope: CoroutineScope
        lateinit var scroll: ScrollState
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                scroll = rememberScrollState()
                scope = rememberCoroutineScope()
                Box(Modifier.size(220.dp, 100.dp)) {
                    FollowingSubtitleText(text, cursor, Color.Black,
                        TextStyle(fontSize = 17.sp, lineHeight = 25.sp, textAlign = TextAlign.Center),
                        scrollState = scroll, playing = playing)
                }
            }
        }
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(results))
        }
        assertEquals(text, results.single().layoutInput.text.text)
        assertFalse(results.single().hasVisualOverflow)
        compose.runOnIdle { assertTrue(scroll.maxValue > 0 && scroll.value == 0); cursor = text.lastIndex }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(scroll.maxValue, scroll.value); scope.launch { scroll.scrollTo(0) } }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0, scroll.value); playing = true }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(scroll.maxValue, scroll.value); cursor = 0 }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0, scroll.value) }
    }

    @Test fun textPageRetainsRealParagraphAndAdvancesInsideTheSameLazyItem() {
        val text = realParagraph()
        val paragraph = ReadAloudParagraphUi(0..text.length,text)
        var cursor by mutableIntStateOf(0)
        var playing by mutableStateOf(false)
        lateinit var scope: CoroutineScope
        lateinit var list: LazyListState
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                list = rememberLazyListState()
                scope = rememberCoroutineScope()
                Box(Modifier.size(300.dp, 290.dp)) {
                    PlayerTextScene(
                        state = ReadAloudPlayerUiState(subtitle=text, subtitleOffset=cursor, isPlaying=playing,
                            paragraphs=listOf(paragraph), currentParagraphIndex=0,
                            displaySettings = ReadAloudPlayerDisplaySettings(showCover=false,showBookName=false)),
                        artwork=null, listState=list
                    )
                }
            }
        }
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(results))
        }
        assertEquals(text, results.single().layoutInput.text.text)
        assertFalse(results.single().hasVisualOverflow)
        compose.runOnIdle { assertEquals(0,list.firstVisibleItemIndex); assertEquals(0,list.firstVisibleItemScrollOffset); cursor=text.lastIndex }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(0,list.firstVisibleItemIndex)
            assertTrue("tail must scroll inside the original paragraph",list.firstVisibleItemScrollOffset>0)
            scope.launch { list.scrollToItem(0, 0) }
        }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0,list.firstVisibleItemScrollOffset); playing=true }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(list.firstVisibleItemScrollOffset>0); cursor=0 }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0,list.firstVisibleItemScrollOffset) }
    }
}
