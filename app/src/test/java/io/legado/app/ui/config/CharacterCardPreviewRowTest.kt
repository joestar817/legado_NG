package io.legado.app.ui.config

import io.legado.app.help.ai.selectedCharacterCardPreview
import io.legado.app.data.entities.BookCharacter
import io.legado.app.ui.book.character.prefillCharacterPortraitPrompt
import io.legado.app.ui.book.read.withExistingCharacter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CharacterCardPreviewRowTest {
    private val header = """
        | 角色名称 | 性别 | 角色定位 | 别称 | 人物介绍 | 生图提示词（通用） | 初始形象标题 | 生图提示词（首张） |
        | --- | --- | --- | --- | --- | --- | --- | --- |
    """.trimIndent()
    private val school = "| 沈言卿 | 女 | 女主 | 校花姐 | 简介 | 高马尾 | 高中清冷校花形象 | 穿校服回头 |"
    private val other = "| 杨君雪 | 女 | 女配 | 姐姐 | 简介 | 凤眼 | 日常 | 白T恤 |"
    private val outfit = "|  |  |  |  |  | 睡裙形象 | 穿睡裙 |"

    @Test
    fun selectsTheReadersCharacterAmongOtherRowsAndTables() {
        for (content in listOf(
            "$header\n$school\n$outfit\n$other",
            "$header\n$other\n$outfit\n$school",
            "$header\n$other\n\n$header\n$school",
        )) {
            val form = requireNotNull(selectedCharacterCardPreview(content, "校花姐"))
            assertEquals("沈言卿", form.name)
            assertEquals("高马尾", form.imagePrompt)
            assertNull(form.initialDescription)
        }
    }

    @Test
    fun prefersTheSelectedNameToAnotherPersonsAlias() {
        val content = "$header\n${other.replace("姐姐", "沈言卿")}\n$school"
        assertEquals("沈言卿", selectedCharacterCardPreview(content, "沈言卿")?.name)
    }

    @Test
    fun oldSelectedNameColumnDoesNotControlDraftAcceptanceOrAliases() {
        val table = """
            | 角色名称 | 别称 | 人物介绍 | 点选称呼 |
            | --- | --- | --- | --- |
            | 杨君雪 | 杨姐姐 | 陈升的干姐姐 | 暴龙仙子 |
        """.trimIndent()
        val form = requireNotNull(selectedCharacterCardPreview(table, "另一人"))
        assertEquals("杨君雪", form.name)
        assertEquals(listOf("杨姐姐"), form.aliases)

        val stored = BookCharacter(name = "杨君雪", aliasesJson = """["杨姐姐","暴龙仙子","大姑娘"]""")
        assertEquals(listOf("杨姐姐"), form.withExistingCharacter(stored, fillMissingOnly = false).aliases)
        assertEquals(listOf("杨姐姐", "暴龙仙子", "大姑娘"), form.withExistingCharacter(stored, fillMissingOnly = true).aliases)
    }

    @Test
    fun retainsAvailableFieldsAndFallsBackToAParsedDraft() {
        val content = "| 姓名 | 简介 | 立绘提示词 |\n| --- | --- | --- |\n| 沈言卿 | 简介 |"
        val form = requireNotNull(selectedCharacterCardPreview(content, "沈言卿"))
        assertEquals("简介", form.intro)
        assertNull(form.imagePrompt)
        assertEquals("杨君雪", selectedCharacterCardPreview("$header\n$other\n$outfit", "沈言卿")?.name)
        assertNull(selectedCharacterCardPreview("$header\n$outfit", "沈言卿"))
    }

    @Test
    fun tappedDescriptionCanResolveToACanonicalNameWithoutAppearingInTheReply() {
        val reply = """
            | 角色名称 | 性别 | 角色定位 | 别称 | 人物介绍 | 外貌描写 | 初始形象标题 |
            | --- | --- | --- | --- | --- | --- | --- |
            | 阿糯 | 女 | 一般配角 | 阿糯、陆糯糯、糯米团子 | 陆行舟的小徒弟。 | | |
        """.trimIndent()

        val form = requireNotNull(selectedCharacterCardPreview(reply, "小道童"))
        assertEquals("阿糯", form.name)
        assertEquals(listOf("陆糯糯", "糯米团子"), form.aliases)
        assertEquals("陆行舟的小徒弟。", form.intro)
    }

    @Test
    fun sparseDraftOnlyNeedsANameToBeEditable() {
        val form = requireNotNull(selectedCharacterCardPreview("| 姓名 |\n| --- |\n| Dr. Smith |", "医生"))
        assertEquals("Dr. Smith", form.name)
        assertNull(form.intro)
    }

    @Test
    fun firstImageUsesTheSameAppearanceWithAndWithoutTheOldSceneColumn() {
        val names = listOf("陈升", "沈言卿")
        val looks = listOf(
            "18岁男生，肤色微黑，五官帅气，短发两侧铲短、顶部打碎，身形清瘦高挑，少年气足，神色从容带点促狭",
            "十八岁少女，白皙柔美的小脸，微翘鼻尖，清亮眼眸，乌黑高马尾，身形纤细，清冷神情",
        )
        val scenes = listOf("站在教室讲台上，手里捏着一张纸", "夏天教室窗边，高马尾少女忽然回头")
        val newHeader = "| 角色名称 | 性别 | 角色定位 | 别称 | 人物介绍 | 外貌描写 | 初始形象标题 |\n" +
            "| --- | --- | --- | --- | --- | --- | --- |"
        for (i in names.indices) {
            val row = "| ${names[i]} | 未知 | 未知 | 无 | 简介 | ${looks[i]} | 学生 |"
            for (table in listOf("$newHeader\n$row", "$header\n$row ${scenes[i]} |")) {
                val form = requireNotNull(selectedCharacterCardPreview(table, names[i]))
                assertEquals("学生", form.initialTitle)
                assertNull(form.initialDescription)
                assertEquals(looks[i], prefillCharacterPortraitPrompt(null, form.initialDescription.orEmpty(), form.imagePrompt.orEmpty()))
            }
        }
    }

    @Test
    fun explicitRegenerationOfAnUnillustratedCardReplacesItsOldFirstPromptOnlyInTheDraft() {
        val form = requireNotNull(selectedCharacterCardPreview("$header\n$school", "沈言卿"))
        val old = BookCharacter(name = "沈言卿", imagePrompt = "旧外貌", initialPortraitDescription = "旧出场场面")
        val regenerated = form.withExistingCharacter(old, fillMissingOnly = false)
        assertEquals("高马尾", regenerated.imagePrompt)
        assertNull(regenerated.initialDescription)
        val fillMissing = form.withExistingCharacter(old, fillMissingOnly = true)
        assertEquals("旧外貌", fillMissing.imagePrompt)
        assertEquals("旧出场场面", fillMissing.initialDescription)
        assertEquals("旧出场场面", old.initialPortraitDescription)
    }

    @Test
    fun newStyleRecommendationReachesReviewAndSavedSuggestionsSurviveMissingRecommendations() {
        val form = requireNotNull(selectedCharacterCardPreview("$header\n$school", "沈言卿"))
        val stored = BookCharacter(name = "沈言卿", suggestedPortraitStyleId = "campus")
        assertEquals("campus", form.withExistingCharacter(stored, fillMissingOnly = true).suggestedPortraitStyleId)
        val newDraft = form.copy(suggestedPortraitStyleId = "ink")
        assertEquals("ink", newDraft.withExistingCharacter(stored, fillMissingOnly = true).suggestedPortraitStyleId)
    }
}
