package io.legado.app.help.book

import org.junit.Assert.*
import org.junit.Test

class EpubOpeningDuplicateTitleTest {
    @Test fun splitTitlesAfterLeadingIllustrationMatchTheRealEpubOpening() {
        for ((number, title) in listOf(1 to "空屋", 2 to "说谎", 3 to "有技术的人")) {
            val image = "　　<img src=\"OEBPS/Images/p1.png\">\n"
            val duplicate = "　　第${number}章\n　　$title\n"
            val body = "　　正文。\n"
            val content = image + duplicate + body
            val trace = ContentPositionMap(content)
            val range = requireNotNull(EpubOpeningDuplicateTitle.find(content, "第${number}章 $title"))
            assertEquals(ContentPositionMap.Range(image.length, image.length + duplicate.length), range)
            val result = EpubOpeningDuplicateTitle.remove(content, range, trace)
            assertEquals(image + body, result)
            assertEquals(range, trace.removedTitle)
            assertEquals(result, trace.text)
            assertEquals(content.indexOf("正文"), trace.sourcePosition(result.indexOf("正文"), ContentPositionMap.Affinity.AFTER))
            assertEquals(content.indexOf("p1.png"), trace.sourcePosition(result.indexOf("p1.png"), ContentPositionMap.Affinity.AFTER))
        }
    }
    @Test fun openingMustMatchCompleteHeadingLinesRatherThanAnOccurrenceInProse() {
        val image = "<img src=\"a.png\">\n"
        assertNull(EpubOpeningDuplicateTitle.find(image + "第3章 有技术的人说了句话。", "第3章 有技术的人"))
        assertNull(EpubOpeningDuplicateTitle.find(image + "第3章\n另外的标题\n正文提到有技术的人", "第3章 有技术的人"))
        assertNull(EpubOpeningDuplicateTitle.find(image + "第3章\n<img src=\"b.png\">\n有技术的人\n正文", "第3章 有技术的人"))
        assertNull(EpubOpeningDuplicateTitle.find(image + "正文。\n第3章 有技术的人", "第3章 有技术的人"))
        assertNotNull(EpubOpeningDuplicateTitle.find("\n　　第3章\n\n　　有技术的人\n正文", "第3章 有技术的人"))
        assertNotNull(EpubOpeningDuplicateTitle.find(image + "第3章 有技术的人", "第3章 有技术的人"))
    }
}
