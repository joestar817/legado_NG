package io.legado.app.help.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSceneStoryboardTest {
    @Test
    fun wholeChapterInputKeepsStableParagraphNumbers() {
        val input = sceneStoryboardInput(
            "凶案",
            List(64) { index ->
                when (index) {
                    6 -> "审问开始"
                    27 -> "盛元瑶拍桌"
                    46 -> "审问结束"
                    63 -> "最后一段"
                    else -> "正文"
                }
            },
        )
        assertTrue(input.lineSequence().any { it == "P28 | 盛元瑶拍桌" })
        assertTrue(input.lineSequence().any { it == "P64 | 最后一段" })
        assertEquals(64, input.lineSequence().count { it.startsWith("P") })
    }

    @Test
    fun retainsDistinctShotsWithinOneContinuousInterrogation() {
        val reply = """
            {"scenes":[
                {"title":"门外","start":48,"end":64,"shots":[
                    {"title":"出门","start":54,"end":56,"prompt":"院门外景"}]},
                {"title":"镇魔司审讯","start":7,"end":47,"shots":[
                    {"title":"拍桌","start":28,"end":28,"prompt":"盛元瑶拍桌，陆行舟在桌对面"},
                    {"title":"打量","start":10,"end":12,"prompt":"二人隔桌对视"}]}
            ]}
        """.trimIndent()
        val scenes = requireNotNull(parseSceneStoryboard("```json\n$reply\n```", 64))
        assertEquals(listOf(7..47, 48..64), scenes.map { it.paragraphs })
        assertEquals(listOf(10..12, 28..28), scenes.first().shots.map { it.paragraphs })
        assertEquals("盛元瑶拍桌，陆行舟在桌对面", scenes.first().shots.last().prompt)
    }

    @Test
    fun rejectsShotThatWouldReadOutsideItsScene() {
        val reply = """{"scenes":[{"title":"审讯","start":7,"end":47,"shots":[
            {"title":"拍桌","start":28,"end":48,"prompt":"隔桌质问"}]}]}"""
        assertNull(parseSceneStoryboard(reply, 64))
        assertNull(parseSceneStoryboard(reply.replace("\"end\":48", "\"end\":999"), 64))
        assertNull(parseSceneStoryboard(reply.replace("\"start\":28", "\"start\":-1"), 64))
    }

    @Test
    fun rejectsOverlappingScenesAndIncompleteReplies() {
        val reply = """{"scenes":[{"title":"室内","start":1,"end":9,"shots":[]},
            {"title":"室外","start":9,"end":10,"shots":[]}]}"""
        assertNull(parseSceneStoryboard(reply, 10))
        assertNull(parseSceneStoryboard("""{"scenes":[{"title":"室内","start":1""", 10))
        assertNull(parseSceneStoryboard("""{"scenes":[{"title":"室内","start":1,"end":10}]}""", 10))
    }

    @Test
    fun emptyScenesAreValidButDoNotOfferGeneration() {
        assertEquals(emptyList<AiIllustrationScene>(), parseSceneStoryboard("""{"scenes":[]}""", 64))
        val noShots = """{"scenes":[{"title":"回忆","start":1,"end":64,"shots":[]}]}"""
        assertEquals(emptyList<AiIllustrationScene>(), parseSceneStoryboard(noShots, 64))
    }

    @Test
    fun removesEmbeddedImagePayloadWithoutRenumberingTheText() {
        val input = sceneStoryboardInput(
            "本章",
            listOf("<img src='data:image/png;base64,LARGE' alt='镇魔司'>", "下一段"),
        )
        assertEquals("本章\nP1 | 镇魔司\nP2 | 下一段\n", input)
    }

    @Test
    fun separatesScenesThenDropsRedundantCandidates() {
        val chapter = SceneImageSourceChapter(1, "凶案", listOf("问姓名", "打量", "拍桌", "丹房里", "藏丹"))
        val replies = ArrayDeque(listOf(boundaries, interrogation, room, review))
        val calls = arrayListOf<SceneStoryboardStage>()
        val storyboard = runBlocking {
            requireNotNull(buildSceneStoryboard(chapter) { stage, input ->
                calls += stage
                if (calls.size == 3) {
                    assertTrue(input.contains("丹房里"))
                    assertTrue(!input.contains("拍桌"))
                }
                replies.removeFirst()
            })
        }
        assertEquals(
            listOf(SceneStoryboardStage.BOUNDARIES, SceneStoryboardStage.SHOTS,
                SceneStoryboardStage.SHOTS, SceneStoryboardStage.REVIEW),
            calls,
        )
        assertEquals(listOf(1..3, 4..5), storyboard.map { it.paragraphs })
        assertEquals(listOf("拍桌", "藏丹"), storyboard.flatMap { it.shots }.map { it.title })
        assertEquals(storyboard, parseSceneStoryboard(encodeSceneStoryboard(storyboard), chapter.paragraphs.size))
    }

    @Test
    fun rejectsUnprovedBoundaryAndExcessOrCrossSceneShots() {
        val invalidReplies = listOf(
            listOf(boundaries.replace("丹房里", "小院里")),
            listOf(boundaries, interrogation.replace("\"start\":3,\"end\":3", "\"start\":4,\"end\":4")),
            listOf(boundaries, interrogation.replace(
                "{\"title\":\"拍桌\"",
                "{\"title\":\"问话\",\"start\":1,\"end\":1,\"prompt\":\"询问\"}," +
                    "{\"title\":\"侧脸\",\"start\":1,\"end\":2,\"prompt\":\"打量\"},{\"title\":\"拍桌\"",
            )),
        )
        val chapter = SceneImageSourceChapter(1, "凶案", listOf("问姓名", "打量", "拍桌", "丹房里", "藏丹"))
        for (steps in invalidReplies) {
            val replies = ArrayDeque(steps)
            assertNull(runBlocking { buildSceneStoryboard(chapter) { _, _ -> replies.removeFirst() } })
            assertTrue(replies.isEmpty())
        }
    }

    @Test
    fun rejectsInventedOrRepeatedReviewIds() {
        val chapter = SceneImageSourceChapter(1, "凶案", listOf("问姓名", "打量", "拍桌", "丹房里", "藏丹"))
        val invalidReviews = listOf(
            review.replace("scene_1_shot_2", "scene_2_shot_1"),
            review.replace("scene_1_shot_2", "scene_1_shot_1"),
        )
        invalidReviews.forEach { invalidReview ->
            val replies = ArrayDeque(listOf(boundaries, interrogation, room, invalidReview))
            assertNull(runBlocking { buildSceneStoryboard(chapter) { _, _ -> replies.removeFirst() } })
        }
    }

    @Test
    fun rejectsReviewThatKeepsTwoCandidatesItIdentifiesAsOneEvent() {
        val chapter = SceneImageSourceChapter(1, "凶案", listOf("问姓名", "打量", "拍桌", "丹房里", "藏丹"))
        val contradictoryReview = """{"groups":[{"sceneId":"scene_1",
            "comparisons":[{"candidateIds":["scene_1_shot_1","scene_1_shot_2"],
              "sameObjectInteraction":true,"reactionOnly":false,"sameEvent":false,"reason":"围绕同一件道具"}],
            "keep":["scene_1_shot_1","scene_1_shot_2"],"drop":[]},
            {"sceneId":"scene_2","comparisons":[],"keep":["scene_2_shot_1"],"drop":[]}]}"""
        val replies = ArrayDeque(listOf(boundaries, interrogation, room, contradictoryReview))
        assertNull(runBlocking { buildSceneStoryboard(chapter) { _, _ -> replies.removeFirst() } })
    }

    private val boundaries = """{"scenes":[{"title":"审讯","start":1,"kind":"chapter_start","evidence":""},
        {"title":"丹房","start":4,"kind":"location_change","evidence":"丹房里"}]}"""
    private val interrogation = """{"sceneId":"scene_1","shots":[
        {"title":"打量","start":2,"end":2,"prompt":"隔桌打量"},
        {"title":"拍桌","start":3,"end":3,"prompt":"单掌拍桌"}]}"""
    private val room = """{"sceneId":"scene_2","shots":[{"title":"藏丹","start":5,"end":5,"prompt":"手中藏丹"}]}"""
    private val review = """{"groups":[
        {"sceneId":"scene_1","comparisons":[
          {"candidateIds":["scene_1_shot_1","scene_1_shot_2"],"sameObjectInteraction":false,
           "reactionOnly":false,"sameEvent":false,"reason":"打量与拍桌是不同动作"}],
          "keep":["scene_1_shot_2"],"drop":[{"candidateId":"scene_1_shot_1","reason":"打量只是铺垫"}]},
        {"sceneId":"scene_2","comparisons":[],"keep":["scene_2_shot_1"],"drop":[]}]}"""
}
