package io.legado.app.help.ai

import org.junit.Assert.assertEquals
import org.junit.Test

// Android 9 及更低版本不支持脚本属性的 Is 前缀，桌面 JVM 无法复现该初始化错误。
class AiPurifyRegexCompatibilityTest {
    @Test
    fun removesOnlyTheDisguisedNumberInALocalBook() {
        val header = "每日更新来自小说群\n小说群：602234884【群内少广告】\n正文"
        val book = header.reader().buffered().use { AiPurifyBookWatermarks.fromLocalText(it) }
        val row = AiPurifyInput(1, "“翏澪尔栮衤三思紦[玐斯零夢打扰了。”")
        val rows = listOf(row)
        val plan = AiPurifyEdits.primary(rows, emptyList(), checkNotNull(book))
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book)

        assertEquals("“打扰了。”", AiPurifyEdits.apply(row.input, edits))
    }

    @Test
    fun preservesHanAndLatinLettersAtTheEndOfATitle() {
        fun cleanTitle(text: String): String? {
            val edits = AiPurifySourceEvidence.collect(listOf(AiPurifyInput(1, text)))
            return AiPurifyEdits.apply(text, edits)
        }

        assertEquals("《远行》", cleanTitle("《远行》∑∥∴"))
        for (letter in listOf("汉", "𠀀", "é")) {
            val title = "《远行》∑${letter}∴"
            assertEquals(title, cleanTitle(title))
        }
    }

    @Test
    fun matchesTheAnimalFromEarlierLinesBeforeCorrectingTheSentence() {
        val row = AiPurifyInput(3, "大家看向那只兔子变得长毛的家伙。")
        val spell = AiPurifyInput(1, "把兔子变成猫吧！")
        val result = AiPurifyInput(2, "大家一齐看向变成猫的老朋友。")
        fun cleanWith(context: List<AiPurifyInput>): String? {
            val edits = AiPurifySourceEvidence.groundedWording(context + row).filter { it.id == row.id }
            return AiPurifyEdits.apply(row.input, edits)
        }

        assertEquals("大家看向那只兔子变成的长毛的家伙。", cleanWith(listOf(spell, result)))
        assertEquals(row.input, cleanWith(listOf(spell.copy(input = "把狐狸变成猫吧！"), result)))
    }
}
