package io.legado.app.help.ai

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSceneImagePromptTest {
    private val shot = AiIllustrationShot("相对", 2..3, "两辆轮椅相向")
    private val scene = AiIllustrationScene("山崖", 1..4, listOf(shot))
    private val chapter = SceneImageSourceChapter(4, "崖边", listOf(
        "夕阳", "拉动沈棠的轮椅", "两人正面相对", "不施粉黛",
        "<img src='data:image/png;base64,LARGE' alt='山崖'>",
    ))

    @Test
    fun keepsLockedShotAndNumbersOriginalTextAndEarlierEvidenceSeparately() {
        val previous = SceneImageSourceChapter(3, "前文", listOf("白衣银带"))
        val input = requireNotNull(
            buildSceneImagePromptInput(chapter, scene, shot, "2:3", sequenceOf(previous), 4000, String::length),
        )
        val json = JsonParser.parseString(input.json).asJsonObject
        val locked = json.getAsJsonObject("lockedShot")
        val evidence = json.getAsJsonArray("evidence")
        assertEquals("p2_3", input.shotId)
        assertEquals(2, locked.get("start").asInt)
        assertEquals(3, locked.get("end").asInt)
        assertEquals("两辆轮椅相向", locked.get("description").asString)
        assertEquals("2:3", json.get("aspectRatio").asString)
        assertEquals(listOf(1, 2, 3, 4, 5), evidence.map { it.asJsonObject.get("p").asInt })
        assertEquals("拉动沈棠的轮椅", evidence[1].asJsonObject.get("text").asString)
        assertEquals("山崖", evidence[4].asJsonObject.get("text").asString)
        assertEquals(3, json.getAsJsonArray("previousChapters")[0].asJsonObject.get("number").asInt)
        assertFalse(input.json.contains("data:image"))
    }

    @Test
    fun tightBudgetKeepsWholeShotAndSkipsFetchingPriorChapters() {
        val shotOnly = chapter.copy(paragraphs = listOf("", chapter.paragraphs[1], chapter.paragraphs[2], ""))
        val minimal = requireNotNull(
            buildSceneImagePromptInput(shotOnly, scene, shot, "2:3", emptySequence(), 4000, String::length),
        )
        val previous = sequence<SceneImageSourceChapter> { error("Earlier chapters should not be loaded") }
        val input = requireNotNull(
            buildSceneImagePromptInput(chapter, scene, shot, "2:3", previous, minimal.json.length + 4, String::length),
        )
        assertEquals(minimal.json, input.json)
        assertTrue(input.json.contains("两人正面相对"))
    }

    @Test
    fun refusesToTrimTheSelectedSourceOrReadAnInvalidShot() {
        assertNull(buildSceneImagePromptInput(chapter, scene, shot, "2:3", emptySequence(), 50, String::length))
        assertNull(
            buildSceneImagePromptInput(
                chapter, scene, shot.copy(paragraphs = 3..5), "2:3", emptySequence(), 4000, String::length,
            ),
        )
    }

    @Test
    fun acceptsThePreparedPromptOnlyForTheLockedShot() {
        val reply = """{"shotId":"p2_3","prompt":" 两人各坐一辆轮椅，正面相对。 "}"""
        assertEquals("两人各坐一辆轮椅，正面相对。", parseSceneImagePrompt("```json\n$reply\n```", "p2_3"))
        assertNull(parseSceneImagePrompt(reply, "p8_8"))
        assertNull(parseSceneImagePrompt("""{"shotId":"p2_3","prompt":"  "}""", "p2_3"))
        assertNull(parseSceneImagePrompt("""{"shotId":"p2_3","prompt":false}""", "p2_3"))
        assertNull(parseSceneImagePrompt("""{"shotId":"p2_3","prompt":""", "p2_3"))
    }
}
