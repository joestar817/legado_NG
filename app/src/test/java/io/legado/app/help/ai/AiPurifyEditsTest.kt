package io.legado.app.help.ai

import io.legado.app.help.book.ContentPositionMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiPurifyEditsTest {
    @Test
    fun matchesDisguisedPublisherNumbersToTheBookWithoutBreakingTheQuotation() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n小说群：602234884【群内少广告】\n小说群：290538713【群内少广告】\n正文",
        ))
        val quoteCode = "翏澪尔栮衤三思紦[玐斯零夢"
        val inlineCode = "^领(梦侕咎邻捂叄虾\\七壹叄"
        val authorNoteCode = "遛淋洱陾傘罒紦\$八罒玲梦"
        val quoted = AiPurifyInput(1, "“${quoteCode}打扰了。”")
        val inline = AiPurifyInput(2, "举杯示意，杯${inlineCode}里还有热茶。")
        val authorNote = AiPurifyInput(3, "${authorNoteCode}　　够呛。")
        val rows = listOf(quoted, inline, authorNote)
        val drafts = listOf(
            rule("noise", quoteCode, "").copy(id = 1),
            rule("ad", inlineCode.drop(1), "").copy(id = 2),
        )
        val plan = AiPurifyEdits.primary(rows, drafts, book)
        assertEquals(setOf(quoteCode, inlineCode, authorNoteCode), plan.labeledBookCodes.map(AiPurifyEdit::old).toSet())
        val overlong = rule("noise", "${authorNoteCode}　　够呛", "").copy(id = authorNote.id)
        val reply = AiPurifyReviewReply(additional = listOf(overlong))
        val edits = AiPurifyEdits.finish(rows, plan.copy(reviewIds = setOf(authorNote.id)), reply, book)
        assertEquals("“打扰了。”", AiPurifyEdits.apply(quoted.input, edits.filter { it.id == quoted.id }))
        assertEquals("举杯示意，杯里还有热茶。", AiPurifyEdits.apply(inline.input, edits.filter { it.id == inline.id }))
        assertEquals("　　够呛。", AiPurifyEdits.apply(authorNote.input, edits.filter { it.id == authorNote.id }))

        val other = inline.copy(input = inline.input.replace("七壹叄", "七壹玖"))
        val unmasked = inline.copy(input = inline.input.replace("领(梦", "领梦"))
        assertTrue(AiPurifyEdits.primary(listOf(other), emptyList(), book).labeledBookCodes.isEmpty())
        assertTrue(AiPurifyEdits.primary(listOf(unmasked), emptyList(), book).labeledBookCodes.none { it.old.startsWith('^') })
    }

    @Test
    fun keepsAnEstablishedWordSpellingWhenAReviewSuggestsItsSynonym() {
        val original = AiPurifyInput(1, "他们在马车里有些局束，彼此不敢开口。")
        for (synonym in listOf("拘束", "局促", "拘谨")) {
            val proposal = rule("typo", "局束", synonym)
            assertEquals(original.input, clean(original, listOf(proposal), listOf(proposal)))
        }
    }

    @Test
    fun deletesAnInlineGroupNumberWithDamagedQuotesAndKeepsAQuotedGroupName() {
        val payload = "鳍洱衫笼〘私『九企伞师『群撩"
        val original = AiPurifyInput(1, "我听到了${payload}这样的答复。")
        assertEquals("我听到了这样的答复。", clean(original, emptyList(), emptyList()))

        val ordinary = AiPurifyInput(1, "我看了『一二三四五六七八九』群聊里的留言。")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
    }

    @Test
    fun usesSyntaxAndEarlierObjectsToCorrectSmallErrors() {
        val samples = listOf(
            "她叼着烟颓废的气息也让人不敢靠近。" to "她叼着烟，颓废的气息也让人不敢靠近。",
            "事已至此，理所当然的，这是应尽的责任。" to "事已至此，理所当然，这是应尽的责任。",
            "这是理所当然的，我会继续照顾他。" to "这是理所当然的，我会继续照顾他。",
            "一蓝一白女孩并排站着。" to "一蓝一白的女孩并排站着。",
            "我们约好了，今后的每一冬天都相见。" to "我们约好了，今后的每一个冬天都相见。",
            "她还记得往后的每一冬天……" to "她还记得往后的每一个冬天……",
            "她绕过那道难跨的障碍物事。" to "她绕过那道难跨的障碍物。",
            "他在听进不来客人的抱怨。" to "他在听进不来的客人的抱怨。",
            "我一自己就像个人带着两个孩子。" to "我自己就像一个人带着两个孩子。",
            "我相请您到下一个镇帮忙问问。" to "我想请您到下一个镇帮忙问问。",
            "这个可以撑称之为热身。" to "这个可以称之为热身。",
            "门外传来一个轻挑的声音。" to "门外传来一个轻佻的声音。",
        )
        for ((original, expected) in samples) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
        val outcome = AiPurifyInput(2, "于是他把金银铜三把斧头扔进水里。")
        val earlier = AiPurifyInput(1, "“这是金斧头，这个是银斧头，最后那个是带锈的铁斧头。”")
        val plan = AiPurifyEdits.primary(listOf(earlier, outcome), emptyList())
        assertEquals("于是他把金银铁三把斧头扔进水里。", AiPurifyEdits.apply(outcome.input, plan.accepted))
        val storyAboutCopper = earlier.copy(input = earlier.input.replace('铁', '铜'))
        assertTrue(AiPurifyEdits.primary(listOf(storyAboutCopper, outcome), emptyList()).accepted.isEmpty())
    }

    @Test
    fun treatsThePunctuationBeforeABracketedMessageAsAnAuthorSeparator() {
        val first = AiPurifyInput(1, "小杨；【我今天晚点过来。】")
        val reply = AiPurifyInput(2, "小吴回复：【好。】")
        val plan = AiPurifyEdits.primary(listOf(first, reply), emptyList())
        assertEquals("小杨：【我今天晚点过来。】", AiPurifyEdits.apply(first.input, plan.accepted))
        assertTrue(AiPurifyEdits.primary(listOf(first), emptyList()).accepted.isEmpty())
    }

    @Test
    fun preservesColloquialFamilyCountsAndWordChoiceWhenConfirmedByTheModel() {
        val group = AiPurifyInput(1, "几大家吱吱呀呀地在枝丫间争辩。")
        val count = rule("typo", "几大家", "几家")
        assertEquals(group.input, clean(group, listOf(count), listOf(count)))
        val expression = AiPurifyInput(1, "他只是拿歰中恶鬼开了句玩笑。")
        val alternative = rule("typo", "歰中恶鬼", "色中恶鬼")
        assertEquals(expression.input, clean(expression, listOf(alternative), listOf(alternative)))
    }

    @Test
    fun fixesSmallGrammarErrorsWithClearLocalStructure() {
        val examples = listOf(
            "至于“快”、“慢”这修饰词他没有在意。" to "至于“快”、“慢”这些修饰词他没有在意。",
            "他们两个人是边走边聊天地。" to "他们两个人是边走边聊天的。",
            "后来，村长提议在小院东边，围绕着墙角建了一座凉亭。" to "后来，村长提议在小院东边，围绕着墙角建一座凉亭。",
            "这么晚了，他们正在紧锣密鼓的筹备起来。" to "这么晚了，他们正在紧锣密鼓地筹备起来。",
            "紧锣密鼓的筹备整整持续了三天。" to "紧锣密鼓的筹备整整持续了三天。",
            "她手上的水分被风吹去带走热量。" to "她手上的水分被风吹去，带走热量。",
        )
        for ((original, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
    }

    @Test
    fun repairsAttestedGrammarWhilePreservingAnActingCharactersWording() {
        val samples = listOf(
            "仙界出来的学生，来到人家的第一学期。" to "仙界出来的学生，来到人间的第一学期。",
            "访客们来到人家的门口。" to "访客们来到人家的门口。",
            "他说“胡闹可以糟蹋食物就不行”。" to "他说“胡闹可以，糟蹋食物就不行”。",
            "他看着零零落落各种杂物。" to "他看着零零落落的各种杂物。",
            "她看着叶子零零落落，转身进屋。" to "她看着叶子零零落落，转身进屋。",
            "已经来过一次，不过在雪天访客，也是别样的体验。" to "已经来过一次，不过在雪天做客，也是别样的体验。",
            "猫崽颇有年少时的活力活泼。" to "猫崽颇有年少时的活力。",
            "他的脸颊还带着运动后红晕。" to "他的脸颊还带着运动后的红晕。",
            "她看着老师软和笑出来的样子。" to "她看着老师软和地笑出来的样子。",
            "茶喝起来挺合适她口味的。" to "茶喝起来挺适合她口味的。",
            "这碗面挺合适。" to "这碗面挺合适。",
            "这是只有师父在的时候才会出现，有人顺手帮忙。" to "这是只有师父在的时候才会出现的，有人顺手帮忙。",
            "他猛得掀开被子下床，转身跑了。" to "他猛地掀开被子下床，转身跑了。",
            "风猛得能掀开被单。" to "风猛得能掀开被单。",
        )
        for ((original, expected) in samples) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
    }

    @Test
    fun preservesTermsDefinedAndUsedInTheSameTextAcrossBothReviewStages() {
        val source = """
            有些国家有特别的竞技项目，称作‘逐风’。
            很多人聚在一起看逐风比赛。
            第二天她讨论了逐风的规则。
        """.trimIndent()
        val evidence = checkNotNull(source.reader().buffered().use { AiPurifyBookWatermarks.fromLocalText(it) })
        assertTrue(!evidence.hasGroupNumbers)
        val row = AiPurifyInput(1, "他听说明天还要去参加逐风比赛。")
        val suggestion = rule("typo", "逐风比赛", "追风比赛")
        val rows = listOf(row)
        val plan = AiPurifyEdits.primary(rows, listOf(suggestion), evidence)
        assertTrue(plan.tickets.isEmpty())
        assertTrue(plan.accepted.isEmpty())
        val checks = mutableListOf<AiPurifyWordingCheck>()
        val result = AiPurifyEdits.finish(
            rows, plan.copy(reviewIds = setOf(row.id)), AiPurifyReviewReply(additional = listOf(suggestion)), evidence, checks,
        )
        assertTrue(result.isEmpty())
        assertTrue(checks.isEmpty())
        assertTrue(evidence.removesAttestedTerm(
            AiPurifyInput(1, "逐", before = "参赛的", after = "风队回来了。", wholeParagraph = false),
            AiPurifyEdit(1, 0, "逐", "追", "typo"),
        ))
        val repeated = AiPurifyInput(1, "逐风逐风！")
        assertTrue(evidence.removesAttestedTerm(repeated, AiPurifyEdit(1, 0, "逐", "追", "typo")))
        assertTrue(!evidence.removesAttestedTerm(
            repeated, AiPurifyEdit(1, 0, "逐风", "逐风、", "typo"),
        ))
    }

    @Test
    fun aSingleUseOrRepeatedCopyDoesNotEstablishABookTerm() {
        val sample = "一种道具称为“凝光”。\n她拿来凝光给弟子看。"
        assertEquals(null, (sample + "\n她拿来凝光给弟子看。").reader().buffered()
            .use { AiPurifyBookWatermarks.fromLocalText(it) })
        val malformed = "比赛称作‘逐风”。\n有一场逐风正在开赛。\n随后逐风赛暂停。"
        assertEquals(null, malformed.reader().buffered().use { AiPurifyBookWatermarks.fromLocalText(it) })
    }

    @Test
    fun correctsPartialPhrasesOnlyWhenTheAdjacentWordsEstablishTheirRole() {
        val cases = listOf(
            "用绳子拴住，熟练的话可以不栓，再把锅吊起来。" to "用绳子拴住，熟练的话可以不拴，再把锅吊起来。",
            "开这种止水栓，转动把手就行。" to "开这种止水栓，转动把手就行。",
            "当气候渐渐下降，她只好穿上厚外衣。" to "当气温渐渐下降，她只好穿上厚外衣。",
            "气候渐渐变暖，海冰随之融化。" to "气候渐渐变暖，海冰随之融化。",
            "结果……意外的好喝。" to "结果……意外地好喝。",
            "没想到这是一个意外的好结果。" to "没想到这是一个意外的好结果。",
            "十分难得的，她居然把话讲完了。" to "十分难得，她居然把话讲完了。",
            "十分难得的是，她居然把话讲完了。" to "十分难得的是，她居然把话讲完了。",
            "这里是我的能力下能做到上限。" to "这里是我的能力下能做到的上限。",
            "她们都很相处，去那边可以先打个招呼。" to "她们都很好相处，去那边可以先打个招呼。",
            "她们相处得很好，去那边可以先打个招呼。" to "她们相处得很好，去那边可以先打个招呼。",
            "她递过去一包点心，这份是提前准备。" to "她递过去一包点心，这份是提前准备的。",
            "她打开折扇，“唰”得挡在眼前。" to "她打开折扇，“唰”地挡在眼前。",
            "折扇发出“唰”的一下响声。" to "折扇发出“唰”的一下响声。",
        )
        for ((original, expected) in cases) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
    }

    @Test
    fun resolvesUnambiguousTyposWithoutFlatteningColloquialWordChoice() {
        val cases = listOf(
            "她有恢复了刚才严肃的神情，静静看着我。" to "她又恢复了刚才严肃的神情，静静看着我。",
            "她有恢复到正常水平吗？" to "她有恢复到正常水平吗？",
            "免得下次碰到更好的机会是提不起兴趣来。" to "免得下次碰到更好的机会时提不起兴趣来。",
            "导致错过下一次机会是意料之外的。" to "导致错过下一次机会是意料之外的。",
            "这趟出巡也也该回去了。" to "这趟出巡也该回去了。",
            "“也、也该回去了吧？”" to "“也、也该回去了吧？”",
            "那个几乎没有玩具，没有电子游戏得到世界？" to "那个几乎没有玩具，没有电子游戏的世界？",
            "那样家伙，她才不会认呢！" to "那样的家伙，她才不会认呢！",
            "有个一直待在妹妹身边家伙跑来了。" to "有个一直待在妹妹身边的家伙跑来了。",
            "她贴了过来，？纤细的手臂似乎在颤抖。" to "她贴了过来，纤细的手臂似乎在颤抖。",
            "倘若房子因为许久没搭理出了问题，又该找谁？" to "倘若房子因为许久没打理出了问题，又该找谁？",
            "我因为太久没搭理他，被他误会了。" to "我因为太久没搭理他，被他误会了。",
            "喝了杯和朋友分享了饼干，接着闲聊起来。" to "喝了杯，和朋友分享了饼干，接着闲聊起来。",
            "喝了杯和昨天一样的茶，接着闲聊起来。" to "喝了杯和昨天一样的茶，接着闲聊起来。",
            "她愿意放下一半时间去学习。" to "她愿意花一半时间去学习。",
            "他愿意放下半年前的恩怨。" to "他愿意放下半年前的恩怨。",
            "你看过他昨天带回来的杂质，那是姐姐读完随手放的。" to "你看过他昨天带回来的杂志，那是姐姐读完随手放的。",
            "她看了昨天带回来的粉末里的杂质，发现了两种晶体。" to "她看了昨天带回来的粉末里的杂质，发现了两种晶体。",
            "路上她非常细心地照看孩子。" to "路上她非常细心地照看孩子。",
            "路上也十分细心的，把被子叠好，送回屋里。" to "路上也十分细心地，把被子叠好，送回屋里。",
        )
        for ((original, expected) in cases) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
    }

    @Test
    fun deletesASignedNumericPrefixWhileKeepingTheOriginalIndent() {
        val prefix = "靈 夢坝氵 *冥 韭铃泣揪焐（八）"
        val source = AiPurifyInput(1, "  ${prefix}　他在等下一班船。")
        val draft = rule("noise", prefix + "　", "")
        assertEquals("  　他在等下一班船。", clean(source, listOf(draft), emptyList()))

        val ordinary = AiPurifyInput(1, "靈 夢：第八幕的开场（八）　山谷里的歌声。")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
    }

    @Test
    fun repairsCommonTextErrorsWithoutChangingAnOrdinaryDirectionalPhrase() {
        val cases = listOf(
            "这就有回到上一个判断了。" to "这就又回到上一个判断了。",
            "总得来说这事，免得大家都猜。" to "总得来说这事，免得大家都猜。",
            "总得来说，这条路比较安全。" to "总的来说，这条路比较安全。",
            "他废了不少心思才准备齐。" to "他费了不少心思才准备齐。",
            "你要跟许多人大打交道。" to "你要跟许多人打交道。",
            "你要跟人大打交道。" to "你要跟人大打交道。",
            "她用毛巾擦起来汗，示意比赛继续。" to "她用毛巾擦起汗，示意比赛继续。",
            "他把毛巾抬起来，拍掉上面的浮灰。" to "他把毛巾抬起来，拍掉上面的浮灰。",
            "她抬起来容器，那是一个旧木盒。" to "她抬起了容器，那是一个旧木盒。",
            "他们街上并肩走着，边走边聊。" to "他们在街上并肩走着，边走边聊。",
            "袜子只能手洗，洗完再吹干亮起来。" to "袜子只能手洗，洗完再吹干晾起来。",
        )
        for ((original, expected) in cases) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
    }

    @Test
    fun closesAShortResponseWhenTheNextParagraphReturnsToNarration() {
        val answer = AiPurifyInput(2, "“嗯嗯。")
        val settled = listOf(AiPurifyInput(1, "“你先坐下。”"), answer, AiPurifyInput(3, "轮到小周，她上台致辞。"))
        val edit = AiPurifyEdits.primary(settled, emptyList()).accepted.single()
        assertEquals("“嗯嗯。”", AiPurifyEdits.apply(answer.input, listOf(edit)))

        val continuing = settled.take(2) + AiPurifyInput(3, "我还想再等一会儿。”")
        assertTrue(AiPurifyEdits.primary(continuing, emptyList()).accepted.isEmpty())
    }

    @Test
    fun repairsParticlesAccordingToTheirRoleInTheClause() {
        val cases = listOf(
            "门边清脆的“咔”了一声。" to "门边清脆地“咔”了一声。",
            "门边响起清脆的“咔”声。" to "门边响起清脆的“咔”声。",
            "她慵懒的用手枕着脑袋。" to "她慵懒地用手枕着脑袋。",
            "慵懒的孩子用手枕着脑袋。" to "慵懒的孩子用手枕着脑袋。",
            "调整了坐姿，修长地双腿交叠。" to "调整了坐姿，修长的双腿交叠。",
            "她轻轻地双手合十。" to "她轻轻地双手合十。",
            "事情各个方面上的复杂情况已经核实。" to "事情各个方面上的复杂情况已经核实。",
            "这件事，各种意义上的复杂起来了。" to "这件事，各种意义上复杂起来了。",
            "今晚的菜品难得的丰盛，让人心情愉快。" to "今晚的菜品难得地丰盛，让人心情愉快。",
            "她感慨今晚的菜品难得的丰盛。" to "她感慨今晚的菜品难得的丰盛。",
            "请帮我捶一锤小腿。" to "请帮我捶一捶小腿。",
            "他捶一锤鼓面检查响声。" to "他捶一锤鼓面检查响声。",
        )
        for ((original, expected) in cases) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
    }

    @Test
    fun alignsASpellingDraftWithTheExistingFullStopBeforeReview() {
        val row = AiPurifyInput(1, "她看着炉边的温度额。")
        val draft = rule("typo", "炉边的温度额", "炉边的温度。")
        val rows = listOf(row)
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        val ticket = plan.tickets.single()
        val edit = ticket.edits.single()
        assertEquals("额", edit.old)
        assertEquals("她看着炉边的温度。", AiPurifyEdits.apply(row.input, listOf(edit)))
        val reply = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(ticket.key, "agree")))
        val completed = AiPurifyHelper.coveredReviewDecisions(AiPurifyEdits.reviewInputs(rows, plan), reply)
        assertEquals(listOf(ticket.key), completed.map { it.key })

        val uncertain = AiPurifyInput(1, "屋内温度高。")
        val badDraft = rule("typo", "温度高", "温度。")
        val uncertainPlan = AiPurifyEdits.primary(listOf(uncertain), listOf(badDraft))
        assertTrue(uncertainPlan.accepted.isEmpty())
        assertEquals(uncertain.input, clean(uncertain, listOf(badDraft), emptyList()))
    }

    @Test
    fun fixesOnlyTimeMarkersWithAnEstablishedSyntacticRole() {
        val cases = listOf(
            "文件在在检查后都会送回。" to "文件在检查后都会送回。",
            "在在场的客人离开之前先关了门。" to "在在场的客人离开之前先关了门。",
            "他们每晚会在这样读书交谈，直到睡着。" to "他们每晚会这样读书交谈，直到睡着。",
            "他们每晚会在这样读书的日子里相聚。" to "他们每晚会在这样读书的日子里相聚。",
            "她精神恍惚，等反映过来，又跟了过去。" to "她精神恍惚，等反应过来，又跟了过去。",
            "有了问题，要等顾客反映过来，再联系负责人。" to "有了问题，要等顾客反映过来，再联系负责人。",
            "后来在几十年不断钻研新技术，最终取得成效。" to "后来在几十年里不断钻研新技术，最终取得成效。",
            "后来在几十年不断钻研的过程中，最终取得成效。" to
                "后来在几十年不断钻研的过程中，最终取得成效。",
        )
        for ((original, expected) in cases) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
    }

    @Test
    fun retainsAnIntentionalRepeatedWordWithinAParallelPhrase() {
        val row = AiPurifyInput(1, "大家精益求精、钻研精取的精神让她笑了。")
        val draft = rule("typo", "钻研精取的精神", "钻研进取的精神")
        val plan = AiPurifyEdits.primary(listOf(row), emptyList()).copy(reviewIds = setOf(1))
        val checks = mutableListOf<AiPurifyWordingCheck>()
        val edits = AiPurifyEdits.finish(
            listOf(row), plan, AiPurifyReviewReply(additional = listOf(draft)), wordingChecks = checks,
        )
        assertTrue(edits.isEmpty())
        assertTrue(checks.isEmpty())
    }

    @Test
    fun retainsTheOtherHalfOfADemonstrativeWhenTheModelExtendsTheWatermark() {
        val watermark = "奇O把⒌肆溜捌P旗泣零d夢"
        val row = AiPurifyInput(1, "“那" + watermark + "个……我再想想。”")
        val tooWide = rule("noise", watermark + "个", "")
        assertEquals("“那个……我再想想。”", clean(row, listOf(tooWide), listOf(tooWide)))
        val normal = AiPurifyInput(1, "“那时她想的还是那个……算了罢。”")
        assertEquals(normal.input, clean(normal, emptyList(), emptyList()))
    }

    @Test
    fun joinsASeparatedSuffixOnlyWhenTheSourceNamesTheSamePerson() {
        val rows = listOf(
            AiPurifyInput(1, "名叫花音的女孩走来。"),
            AiPurifyInput(2, "淘气的花音，酱笑眯眯地说着。"),
            AiPurifyInput(3, "“花音酱，请稍等。”"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        assertEquals("淘气的花音酱笑眯眯地说着。", AiPurifyEdits.apply(rows[1].input, plan.accepted))
        assertTrue(AiPurifyEdits.primary(rows.take(2), emptyList()).accepted.isEmpty())
    }

    @Test
    fun resolvesAReactionToContactOnlyWhenTheNearbyActorIsEstablished() {
        val rows = listOf(
            AiPurifyInput(1, "两个故事里的人物隔着子阳胡闹。"),
            AiPurifyInput(2, "夹在中间总容易受到牵连。"),
            AiPurifyInput(3, "手伸衣服里还能伸错？子阳怀疑她们在演她。"),
            AiPurifyInput(4, "拳脚碰到身上，子阳都没生气，她们继续争闹，他还是放下了书。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        assertEquals("手伸衣服里还能伸错？子阳怀疑她们在演他。", AiPurifyEdits.apply(rows[2].input, plan.accepted))
        val different = rows.dropLast(1) + rows.last().copy(input = "拳脚碰到身上，见真都没生气，她们继续争闹，他还是放下了书。")
        assertTrue(AiPurifyEdits.primary(different, emptyList()).accepted.isEmpty())
    }

    @Test
    fun preservesParenthesizedMeasurementsEvenWhenReviewAgreesToDeleteTheNumber() {
        val original = AiPurifyInput(1, "离地三十尺（约9m）内禁止飞行，三十到五十尺（9–15 m）是应急路线。")
        val draft = rule("noise", "约9m", "约m")
        assertEquals(original.input, clean(original, listOf(draft), listOf(draft)))

        val temperature = AiPurifyInput(1, "室外温度（-2℃）")
        val removeTemperature = rule("noise", "-2", "")
        val range = AiPurifyInput(1, "成品宽度（2.5–3.0 cm）")
        val removeWidth = rule("noise", "2.5–3.0", "")
        assertEquals(temperature.input, clean(temperature, listOf(removeTemperature), listOf(removeTemperature)))
        assertEquals(range.input, clean(range, listOf(removeWidth), listOf(removeWidth)))
    }

    @Test
    fun recoversBothVerbCharactersWhenTheModelIncludesOneInTheCode() {
        val code = "翼倭陵珊迩陵气四爸灵〞猛〹"
        val original = AiPurifyInput(1, "现在只派" + code + "遣一队天使下界。")
        val tooWide = rule("ad", code + "遣", "")
        assertEquals("现在只派遣一队天使下界。", clean(original, listOf(tooWide), listOf(tooWide)))

        val ordinary = AiPurifyInput(1, "学派讨论了几次如何遣散闲人。")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
    }

    @Test
    fun repairsExplicitGrammarMistakesAndPreservesRelatedValidExpressions() {
        val examples = listOf(
            "她只是单纯的想要休息。" to "她只是单纯地想要休息。",
            "这只是单纯的想法。" to "这只是单纯的想法。",
            "他熟悉得不能再熟悉得路线已改道。" to "他熟悉得不能再熟悉的路线已改道。",
            "他熟悉得不能再熟悉得如何操作了。" to "他熟悉得不能再熟悉得如何操作了。",
            "她说伤势不轻，必须回老家修养！" to "她说伤势不轻，必须回老家休养！",
            "他回到家后修养心性。" to "他回到家后修养心性。",
            "难道会有被她姐姐更强的对手吗？" to "难道会有比她姐姐更强的对手吗？",
            "难道会有被实力更强的对手淘汰的选手吗？" to "难道会有被实力更强的对手淘汰的选手吗？",
        )
        for ((original, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
    }

    @Test
    fun confirmsSpellingBetweenMentionsOfTheSameCharacterInOneScene() {
        val rows = listOf(
            AiPurifyInput(1, "戚安妮娅心里叹了口气，放下信封。"),
            AiPurifyInput(2, "戚桉妮娅心中轻松下来，因为等到了回信。"),
            AiPurifyInput(3, "戚安妮娅拿着回信走出去。"),
            AiPurifyInput(4, "这下终于轮到戚安妮娅休息了。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val patched = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals(listOf(2), patched.map { it.id })
        assertEquals("戚安妮娅心中轻松下来，因为等到了回信。", AiPurifyEdits.apply(rows[1].input, patched))

        val separate = rows.toMutableList().apply { this[0] = rows[0].copy(input = "……") }
        val distinct = rows + AiPurifyInput(5, "她回头看了看戚桉妮娅。")
        for (input in listOf(separate, distinct)) {
            val untouched = AiPurifyEdits.primary(input, emptyList())
            assertTrue(AiPurifyEdits.finish(input, untouched, AiPurifyReviewReply()).isEmpty())
        }
    }

    @Test
    fun skipsAnotherTicketOnlyWhenSourceWordingExplainsTheCompleteDraft() {
        val row = AiPurifyInput(1, "这是她熟悉得不能再熟悉得路线。")
        val old = "熟悉得不能再熟悉得路线"
        val covered = rule("typo", old, "熟悉得不能再熟悉的路线")
        val extra = rule("typo", old, "熟悉得不能再熟悉的小路")
        val coveredPlan = AiPurifyEdits.primary(listOf(row), listOf(covered))
        assertTrue(coveredPlan.tickets.isEmpty())
        assertEquals("得", coveredPlan.sourceFacts.single().old)
        val extraPlan = AiPurifyEdits.primary(listOf(row), listOf(extra))
        assertTrue(extraPlan.tickets.isNotEmpty())
    }

    @Test
    fun wordingContextKeepsTheSideOfTheSceneThatContainsTheEditedParagraph() {
        val preceding = "她摆了摆手。\n……\n她回到桌前。"
        assertEquals("她回到桌前。", AiPurifyHelper.sameSceneContext(preceding, before = true))
        assertEquals("她摆了摆手。", AiPurifyHelper.sameSceneContext(preceding, before = false))
        assertEquals("", AiPurifyHelper.sameSceneContext("她独自离开。\n……\n", before = true))

        val quotedPause = "他看了看她。\n“……”\n她继续往前走。"
        assertEquals(quotedPause, AiPurifyHelper.sameSceneContext(quotedPause, before = true))
        assertEquals("她看向路口。", AiPurifyHelper.sameSceneContext("她回家了。\n　 * * *\n她看向路口。", true))
        assertEquals("他点了点头。", AiPurifyHelper.sameSceneContext("他点了点头。\n第一一章：后记\n后来她离开了。", false))
    }

    @Test
    fun repairsUnambiguousConnectivesAndQualifiersFromTheSentence() {
        val samples = listOf(
            "她忘了，或着说，刻意忽略了结果。" to "她忘了，或者说，刻意忽略了结果。",
            "她的长发砍砍到达肩膀。" to "她的长发堪堪到达肩膀。",
            "袍子的衣摆砍砍够到脚踝。" to "袍子的衣摆堪堪够到脚踝。",
            "她磕磕盼盼地解释，那封信是早上寄来的。" to "她磕磕绊绊地解释，那封信是早上寄来的。",
            "他宁愿把钱用于读书也不远住得好一点。" to "他宁愿把钱用于读书也不愿住得好一点。",
            "那两人顿时焉了了，低下头一同叹气。" to "那两人顿时焉了，低下头一同叹气。",
            "他的声音多了就几分底气。" to "他的声音多了几分底气。",
            "上次的全套仪器还没收好，正好在做一遍实验。" to "上次的全套仪器还没收好，正好再做一遍实验。",
            "他逐字写下“或着说”。" to "他逐字写下“或着说”。",
            "她把斧子捡起来，砍砍挡路的木头。" to "她把斧子捡起来，砍砍挡路的木头。",
            "他的声音多了，就知道观众来了。" to "他的声音多了，就知道观众来了。",
            "他正好在做实验，我就自己进来了。" to "他正好在做实验，我就自己进来了。",
        )
        for ((original, expected) in samples) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
    }

    @Test
    fun preservesSpokenVariantsAndACharactersInferenceBeforeAReveal() {
        val variants = listOf(
            AiPurifyInput(1, "“这些可都是心肺之言，我快笑掉下巴了。”") to rule("typo", "心肺之言", "肺腑之言"),
            AiPurifyInput(1, "“话是怎样说啦……这次就算了。”") to rule("typo", "话是怎样说啦", "话是这样说啦"),
            AiPurifyInput(1, "那就是有个儿子，区别也不大。", after = "\n直到看见来人，她才明白真相。") to
                rule("typo", "儿子", "女儿"),
            AiPurifyInput(1, "她轻轻带走手稿去到客厅。") to rule("typo", "带走手稿", "带着手稿"),
            AiPurifyInput(1, "放到他那边，不算魔女实在说不过去。") to rule("typo", "到他那边", "到她那边"),
            AiPurifyInput(1, "见她这幅样子，他有些麻瓜。") to rule("typo", "有些麻瓜", "有些麻爪"),
            AiPurifyInput(1, "见她这幅样子，他叹了口气。") to rule("typo", "幅样子", "副样子"),
            AiPurifyInput(1, "“太歰情了吧？”") to rule("typo", "歰情", "涩情"),
        )
        for ((row, draft) in variants) {
            assertEquals(row.input, clean(row, listOf(draft), listOf(draft)))
        }
    }

    @Test
    fun acceptsTheReviewedDeletionInsideAClearDurationComplement() {
        val row = AiPurifyInput(1, "这盒烟每次管不到吗，那么久，一个月都够呛。")
        val approved = rule("typo", "管不到吗，那么久", "管不到那么久")
        val plan = AiPurifyEdits.primary(listOf(row), emptyList()).copy(reviewIds = setOf(row.id))
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(additional = listOf(approved)))
        assertEquals("这盒烟每次管不到那么久，一个月都够呛。", AiPurifyEdits.apply(row.input, edits))
        val question = AiPurifyInput(1, "“这一盒真的管不到吗，那么久？”")
        assertEquals(question.input, clean(question, listOf(approved), listOf(approved)))
    }

    @Test
    fun appliesAgreedDeletionsInAnEnumerationAndAnEstablishedVerb() {
        val list = AiPurifyInput(1, "其中有有窃笑的、有跃跃欲试的。")
        val repeated = rule("typo", "其中有有窃笑的", "其中有窃笑的")
        assertEquals("其中有窃笑的、有跃跃欲试的。", clean(list, listOf(repeated), listOf(repeated)))
        val action = AiPurifyInput(1, "他得了三位能臣辅是佐，得以整顿朝廷。")
        val broken = rule("typo", "辅是佐", "辅佐")
        assertEquals("他得了三位能臣辅佐，得以整顿朝廷。", clean(action, listOf(broken), listOf(broken)))
        val ordinary = AiPurifyInput(1, "这群人手里有有用的办法。")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))

        val time = AiPurifyInput(1, "“我在出生的之后，就被评为天才。”")
        val temporal = rule("typo", "出生的之后", "出生之后")
        assertEquals("“我在出生之后，就被评为天才。”", clean(time, listOf(temporal), listOf(temporal)))
        val reaction = AiPurifyInput(1, "绳索在手腕收束，完全小林最后的反应是松开了手。")
        val extra = rule("typo", "完全小林最后的反应", "小林最后的反应")
        assertEquals("绳索在手腕收束，小林最后的反应是松开了手。", clean(reaction, listOf(extra), listOf(extra)))

        val place = AiPurifyInput(1, "到么这里，他收起杯子起身。")
        val stray = rule("noise", "到么这里", "到这里")
        assertEquals("到这里，他收起杯子起身。", clean(place, listOf(stray), listOf(stray)))
    }

    @Test
    fun confirmsTheGroupLabelAndAliasDigitsAcrossConsecutiveParagraphs() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n本书由【雨寒】整理\n外群：857663442\n外群：1007691436",
        ))
        val suffixes = listOf("提", "书", "裙", "：", "八", "⑸", "岓", "⑹", "6", "三", "４", "缌", "珥")
        val suffixRows = suffixes.mapIndexed { index, sign -> AiPurifyInput(index + 1, "他坐在门口。$sign") }
        val suffixEdits = book.confirmParagraphSuffixes(suffixRows) { _, _ -> true }
        assertEquals(suffixes, suffixEdits.sortedBy { it.id }.map { it.old })
        assertTrue(book.confirmParagraphSuffixes(suffixRows.dropLast(1)) { _, _ -> true }.isEmpty())

        val prefixes = listOf("⒈", "〇", "０", "启", "辘", "咎", "①", "柶", "叁", "熝")
        val prefixRows = prefixes.mapIndexed { index, sign -> AiPurifyInput(index + 1, "$sign“我来开门。”") }
        assertEquals(prefixes, book.confirmParagraphPrefixes(prefixRows) { _, _ -> true }.map { it.old })
    }

    @Test
    fun keepsAnExpressiveTailAfterTheEndOfAGroupLabel() {
        val code = "氿※∏４ˇ耙贰司—|伞」＋三＆\\祾五SOuSUＯ:"
        val spoken = AiPurifyInput(1, "“好吖${code}～”")
        val draft = rule("noise", "${code}～", "")
        assertEquals("“好吖～”", clean(spoken, listOf(draft), listOf(draft)))
    }

    @Test
    fun removesMarkedChapterNumbersWithoutDroppingTheirOrdinaryDigits() {
        val title = AiPurifyInput(1, "第八一把⒊澪揪溜（七）jiu 午芭峮六章：亲子套餐")
        assertEquals("第八一六章：亲子套餐", clean(title, listOf(rule("ad", title.input, "六章：亲子套餐")), emptyList()))
        val ordinary = AiPurifyInput(1, "第八一六章：亲子套餐")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
        val question = AiPurifyInput(1, "“太阳从西边出来了吗？”")
        assertEquals(question.input, clean(question, emptyList(), emptyList()))
        val marked = AiPurifyInput(1, "“太坝⒊邻⑼霖柒久鷗（八5'）0麇阳从西边出来了吗？”")
        assertEquals(question.input, clean(marked, emptyList(), emptyList()))
        val interruptedWord = AiPurifyInput(1, "“就是不凌梦把彡磷⑨溜柒⒐物拔〖〩能失礼。”")
        val draft = rule("noise", "不凌梦把彡磷⑨溜柒⒐物拔〖〩能", "不能")
        assertEquals("“就是不能失礼。”", clean(interruptedWord, listOf(draft), emptyList()))
        val bodyOnly = rule("noise", "彡磷⑨溜柒⒐物拔〖〩", "")
        assertEquals("“就是不能失礼。”", clean(interruptedWord, listOf(bodyOnly), emptyList()))
    }

    @Test
    fun removesOnlyTheExactBookNumberWhenADigitUsesBracketsOrAWaveDash() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n外群：517880761\n外群：723049734",
        ))
        val examples = listOf(
            AiPurifyInput(1, "传统（五 ）伊⑺紦疤〇器留〥1 裙聊魔女的师徒关系犹如家人。"),
            AiPurifyInput(2, "想必，那一祁⒉⒊〜另思 酒〔齐氵四靈梦定也一样。"),
        )
        val expected = listOf("传统魔女的师徒关系犹如家人。", "想必，那一定也一样。")
        val plan = AiPurifyEdits.primary(examples, emptyList(), book)
        val edits = AiPurifyEdits.finish(examples, plan, AiPurifyReviewReply(), book).groupBy { it.id }
        for ((row, output) in examples.zip(expected)) {
            assertEquals(output, AiPurifyEdits.apply(row.input, edits[row.id].orEmpty()))
        }
        val prose = AiPurifyInput(1, "（五）传统魔女的师徒关系。")
        assertTrue(book.confirmLabeledNumbers(prose).isEmpty())
    }

    @Test
    fun preservesJapaneseAndExistingSpacesWhileRemovingIndependentNoise() {
        val input = AiPurifyInput(1, "⒋幸福，しあわせ（shi a wa se），  简直是至福！")
        val articles = listOf(rule("noise", "⒋", ""), rule("noise", "しあわせ（shi a wa se）", ""))
        assertEquals("幸福，しあわせ（shi a wa se），  简直是至福！", clean(input, articles, articles))
    }

    @Test
    fun resolvesRepeatedParticleAndLeavesAmbiguousFormOfAddress() {
        val input = AiPurifyInput(1, "三贤弟说抱着就就是抱着。")
        val proposals = listOf(rule("noise", "三", ""), rule("typo", "就就是", "就是"))
        assertEquals("三贤弟说抱着就是抱着。", clean(input, proposals, proposals))
    }

    @Test
    fun reappliesOnlyNarrowedReviewAndKeepsTheNormalPartOfWord() {
        val input = AiPurifyInput(1, "她慢慢地思貳就球V氵⒏霓翼山羣考，沉吟许久。")
        val junk = "貳就球V氵⒏霓翼山羣"
        val first = listOf(rule("noise", "思$junk", ""))
        val review = listOf(rule("noise", junk, ""))
        assertEquals("她慢慢地思考，沉吟许久。", clean(input, first, review))
    }

    @Test
    fun handlesClearMissingCharacterWithoutInventingAnAction() {
        val input = AiPurifyInput(1, "她拿出钥，打开门锁。")
        val proposals = listOf(rule("typo", "钥，", "钥匙，"))
        assertEquals("她拿出钥匙，打开门锁。", clean(input, proposals, proposals))
        val corrupted = AiPurifyInput(1, "那人引拜倒在三地上。")
        val rewrite = listOf(rule("typo", "引拜倒在三地上", "引颈拜倒在地上"))
        assertEquals(corrupted.input, clean(corrupted, rewrite, rewrite))
    }

    @Test
    fun acceptsKnownPromotionInsideTitleWithoutDeletingFrameOrSpaces() {
        val junk = "小说群∑♂▲⒋"
        val input = AiPurifyInput(1, "——《山河》  —$junk———")
        val proposals = listOf(rule("ad", input.input, ""))
        assertEquals("——《山河》  ————", clean(input, proposals, emptyList()))
    }

    @Test
    fun canDeleteOnlySelectedPartAndCannotNormalizeItIntoAnotherAdvertisement() {
        val source = "qＵN:尔∑$９〕～４〇∽【肆♀＄⒊▲∠wu⒍"
        val input = AiPurifyInput(1, source, before = "这件东西还好搜索", after = "使。", wholeParagraph = false)
        val bad = listOf(rule("typo", source, "群号：一二三"))
        val good = listOf(rule("noise", source, ""))
        assertEquals(source, clean(input, bad, bad))
        assertEquals("", clean(input, bad, good))
    }

    @Test
    fun protectsMeaningfulQuantitiesAndTopicSymbolsOnBothReplies() {
        val input = AiPurifyInput(1, "他等了将近十年。 #新书#  ⒏")
        val proposals = listOf(rule("noise", "近", ""), rule("noise", "#新书#", ""), rule("noise", "⒏", ""))
        assertEquals("他等了将近十年。 #新书#  ", clean(input, proposals, proposals))
    }

    @Test
    fun preservesFramingWhenNoiseCandidateIncludesBothDashes() {
        val junk = "乙∑♀＄黑中转群："
        val input = AiPurifyInput(1, "下午时分—$junk—")
        val proposals = listOf(rule("noise", "—$junk—", ""))
        assertEquals("下午时分——", clean(input, proposals, emptyList()))
    }

    @Test
    fun considersAnomalousPrefixesInAdjacentParagraphs() {
        val input = AiPurifyInput(1, "盞少女答应下来。", before = "３她看了眼窗外。\n", after = "\nＡ他点了点头。")
        val proposals = listOf(rule("noise", "盞", ""))
        assertEquals("少女答应下来。", clean(input, proposals, proposals))
    }

    @Test
    fun doesNotChangeNameWhenBothRepliesSuggestAnotherSurname() {
        val input = AiPurifyInput(1, "他向陈桂全问道：“先生准备怎么办？”")
        val proposals = listOf(rule("typo", "陈桂全", "张桂全"))
        assertEquals(input.input, clean(input, proposals, proposals))
    }

    @Test
    fun reclassifiesAnObfuscatedFragmentLabelledAsAd() {
        val junk = "翏陵児亻';尔⑶飼坝坝罒_ 踆"
        val input = AiPurifyInput(1, "“" + junk + "你真的需要看看脑子了。”")
        val proposals = listOf(rule("ad", junk, ""))
        assertEquals("“你真的需要看看脑子了。”", clean(input, proposals, proposals))
    }

    @Test
    fun repeatedClearWatermarksAreAnchoredIndividuallyAndKeepRealQuantities() {
        val input = AiPurifyInput(1, "我想si拿去用，青⑵心4转身时4招手，买4个⒏完全够了。现在si拿吧，别急着san开。")
        val proposals = listOf(rule("noise", "si", ""), rule("noise", "4", ""))
        assertEquals("我想拿去用，青⑵心转身时招手，买4个⒏完全够了。现在拿吧，别急着san开。",
            clean(input, proposals, proposals))
    }

    @Test
    fun leavesIntentionalWordsAndOrdinaryVerbalComplements() {
        val input = AiPurifyInput(1, "她眯起来眼睛，笑道：“来吃饭饭！”")
        val proposals = listOf(rule("typo", "饭饭", "饭"), rule("typo", "眯起来眼睛", "眯起眼睛"))
        assertEquals(input.input, clean(input, proposals, proposals))
    }

    @Test
    fun preservesReadableToneAndDoesNotIntroduceNegation() {
        val input = AiPurifyInput(1, "他确实摆了摆手：“他们谁谁呀，我看见了。”")
        val proposals = listOf(
            rule("typo", "确实", "却是"),
            rule("typo", "谁谁", "是谁"),
            rule("typo", "我看见", "我没看见"),
        )
        assertEquals(input.input, clean(input, proposals, proposals))
    }

    @Test
    fun invalidRepeatedAnchorsOrConflictingOverlapsDoNotApply() {
        val repeated = AiPurifyInput(1, "她说就就是这样，他也说就就是这样。")
        val proposals = listOf(rule("typo", "就就是", "就是"))
        assertEquals(repeated.input, clean(repeated, proposals, proposals))
        val conflict = AiPurifyInput(1, "水中确实有一块坏石。")
        val edits = listOf(rule("typo", "坏石", "石头"), rule("typo", "坏石", "怪石"))
        assertEquals(conflict.input, clean(conflict, edits, edits))
    }

    @Test
    fun agreementRevalidatesActualChangesAndKeepsReadableWords() {
        val text = "⒈那人０才⒋来了，说：“你可知⒊道，强行葫芦塞嘴可比认输更遭！”"
        val input = AiPurifyInput(1, text)
        val proposals = listOf(
            rule("noise", "⒈那人０才⒋来了，说：“你可知⒊道", "那人才来了，说：“你可知"),
            rule("typo", "葫芦塞嘴", "葫芦堵嘴"),
            rule("typo", "可比认输更遭", "可比认输更糟"),
        )
        assertEquals("那人才来了，说：“你可知道，强行葫芦塞嘴可比认输更糟！”", clean(input, proposals, proposals))
    }

    @Test
    fun keepsIndependentModelVerifiedPortionsWhenReviewReturnsEmpty() {
        val input = AiPurifyInput(1, "他０推⒋开门，抬５脚⒌走了。九")
        val proposal = rule("noise", input.input, "他推开门，抬脚走了。")
        val other = rule("typo", "抬５脚", "迈脚")
        val plan = AiPurifyEdits.primary(listOf(input), listOf(proposal, other))
        val result = AiPurifyEdits.finish(listOf(input), plan, AiPurifyReviewReply())
        assertEquals("他推开门，抬脚走了。", AiPurifyEdits.apply(input.input, result))
    }

    @Test
    fun localFallbackRespectsExplicitKeepAndDoesNotExpandNarrowing() {
        val input = AiPurifyInput(1, "他０推⒋开门，抬５脚⒌走了。九")
        val proposal = rule("noise", input.input, "他推开门，抬脚走了。")
        val plan = AiPurifyEdits.primary(listOf(input), listOf(proposal))
        val keeps = plan.tickets.map { AiPurifyReviewDecision(it.key, "keep") }
        assertTrue(AiPurifyEdits.finish(listOf(input), plan, AiPurifyReviewReply(keeps)).isEmpty())
        val key = plan.tickets.single { it.edits.single().old == "⒋" }.key
        val narrow = AiPurifyReviewDecision(key, "narrow", listOf(rule("noise", "⒋", ""), rule("typo", "推", "撞")))
        val decisions = keeps.filter { it.key != key } + narrow
        val result = AiPurifyEdits.finish(listOf(input), plan, AiPurifyReviewReply(decisions))
        assertEquals("他０推开门，抬５脚⒌走了。九", AiPurifyEdits.apply(input.input, result))
    }

    @Test
    fun pointsReviewToLiteralSuffixWhenFirstRoundHasTheWrongAnchor() {
        val input = AiPurifyInput(1, "他说：“增长天王。”九", after = "０他转身看去。")
        val first = listOf(rule("noise", "仙桃。”九", "仙桃。”"))
        val narrowed = listOf(rule("noise", "天王。”九", "天王。”"))
        assertEquals("他说：“增长天王。”", clean(input, first, narrowed))
    }

    @Test
    fun keepsListLabelsAndDoesNotCleanMissesOutsideReviewedInput() {
        val rows = listOf(AiPurifyInput(1, "① 原来的章节"), AiPurifyInput(2, "她叹了口气。"))
        val plan = AiPurifyEdits.primary(rows, listOf(rule("noise", "①", "")))
        val otherRow = AiPurifyRuleCandidate(2, "noise", "她", "")
        val verdict = AiPurifyReviewReply(
            decisions = listOf(AiPurifyReviewDecision(plan.tickets.single().key, "agree")),
            additional = listOf(otherRow),
        )
        assertTrue(AiPurifyEdits.finish(rows, plan, verdict).isEmpty())
    }

    @Test
    fun twoVotesDoNotFillInAnOptionalComplement() {
        val input = AiPurifyInput(1, "她不坐在栏杆，就这么站了半天。")
        val proposals = listOf(rule("typo", "不坐在栏杆，", "不坐在栏杆上，"))
        assertEquals(input.input, clean(input, proposals, proposals))
    }

    @Test
    fun preservesBothHalvesOfAnEllipsisSplitByWatermark() {
        val input = AiPurifyInput(1, "这件事…裠（『<七）弍⒊〕ling泗疚霓删泗…咳，请保密。")
        val proposals = listOf(rule("noise", input.input, "这件事…咳，请保密。"))
        assertEquals("这件事……咳，请保密。", clean(input, proposals, proposals))
    }

    @Test
    fun removesRecognizableWatermarkWithinFramedHeadingButKeepsItsFrame() {
        val cleanHeading = "——《百草园》  ——"
        val input = AiPurifyInput(1, "——《百草园》  嗖{°嗦∧%:9∞∈4＋⊥8、'2＂№4…33／×05——")
        assertEquals(cleanHeading, clean(input, emptyList(), emptyList()))
        val original = AiPurifyInput(1, "——《百草园》  正文开始——")
        assertEquals(original.input, clean(original, emptyList(), emptyList()))
    }

    @Test
    fun correctsAConditionalClauseWithoutRephrasingAPlaceName() {
        val conditional = AiPurifyInput(1, "若是复刻与继承，那边是轻而易举。")
        val draft = listOf(rule("typo", "那边是轻而易举", "那便是轻而易举"))
        assertEquals("若是复刻与继承，那便是轻而易举。", clean(conditional, draft, draft))
        val place = AiPurifyInput(1, "如果右转，那边是轻而易举就能走到的一段。")
        assertEquals(place.input, clean(place, draft, draft))
    }

    @Test
    fun verifiedSpeechAttributionAndDuplicatedLocativeAreRecoverable() {
        val input = AiPurifyInput(1, "他站在在了屋门前，低声到：“等一下。”")
        val proposals = listOf(rule("typo", "站在在了屋门", "站在了屋门"), rule("typo", "低声到", "低声道"))
        assertEquals("他站在了屋门前，低声道：“等一下。”", clean(input, proposals, proposals))
        val normal = AiPurifyInput(1, "他存在在别人的记忆里。")
        val repetition = listOf(rule("typo", "存在在别人的", "存在别人的"))
        assertEquals(normal.input, clean(normal, repetition, repetition))
    }

    @Test
    fun reviewedMixedWatermarkKeepsAnOriginalIndent() {
        val input = AiPurifyInput(1, "裙⑸翼弃玐捌零企锍依　　我正准备离开。")
        val rule = rule("noise", "裙⑸翼弃玐捌零企锍依　　", "　　")
        assertEquals("　　我正准备离开。", clean(input, listOf(rule), listOf(rule)))
    }

    @Test
    fun keepsAPronounWhenConfirmedNoiseHasFalselyIncludedIt() {
        val payload = "鹨玲洱二叄IV⑧爸飼群"
        val input = AiPurifyInput(1, "她知道他${payload}该离开了。")
        val wide = listOf(rule("noise", "他$payload", ""))
        assertEquals("她知道他该离开了。", clean(input, wide, wide))
    }

    @Test
    fun preservesEqualAdjacentCharactersThatBelongToDifferentWords() {
        val phrases = listOf("以结婚为目的的话" to "的", "我觉得得先了解" to "得", "荒地地表变得湿润" to "地")
        for ((source, particle) in phrases) {
            val input = AiPurifyInput(1, source)
            val proposal = rule("typo", particle.repeat(2), particle)
            assertEquals(source, clean(input, listOf(proposal), listOf(proposal)))
        }
        val input = AiPurifyInput(1, "她慢慢地地走开，背后的的响声越来越远。")
        val proposals = listOf(rule("typo", "地地", "地"), rule("typo", "的的", "的"))
        assertEquals("她慢慢地走开，背后的响声越来越远。", clean(input, proposals, proposals))
    }

    @Test
    fun mislabeledNoiseStillRequiresIndependentEvidenceOfATypo() {
        val input = AiPurifyInput(1, "她冷声到：“把嘴塞住。”")
        val proposals = listOf(rule("noise", "冷声到", "冷声道"), rule("noise", "塞住", "堵住"))
        assertEquals("她冷声道：“把嘴塞住。”", clean(input, proposals, proposals))
    }

    @Test
    fun aClearSourceClueMissedByTheFirstModelStillNeedsAReviewDecision() {
        val row = AiPurifyInput(1, "某系地方还是不同，大家先看清楚。")
        val plan = AiPurifyEdits.primary(listOf(row), emptyList())
        val cue = plan.tickets.single()
        assertTrue(cue.sourceProof)
        assertTrue(AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply()).isEmpty())
        val agrees = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(cue.key, "agree")))
        val edits = AiPurifyEdits.finish(listOf(row), plan, agrees)
        assertEquals("某些地方还是不同，大家先看清楚。", AiPurifyEdits.apply(row.input, edits))
    }

    @Test
    fun confirmedPromotionCannotEraseTheChineseTextBeforeItsMarker() {
        val code = "中轉ｑｕn:er㈨°∵⑷∠～０㈣⑶｜56、：㈣"
        val row = AiPurifyInput(1, "暴${code}雨之中，他们撑伞往前走。")
        val rule = rule("noise", "暴${code}雨之中", "雨之中")
        assertEquals("暴雨之中，他们撑伞往前走。", clean(row, listOf(rule), listOf(rule)))
    }

    @Test
    fun encodedPromotionCannotRemoveANegationFromTheOriginalDialogue() {
        val watermark = "蒐索：诒鈴≤℃隣！∵棲♀‖熘究、￣依＃⊥牭参粶"
        val row = AiPurifyInput(1, "李先生说：“有话请讲，勿${watermark}要行礼。”")
        val draft = rule("ad", "勿$watermark", "")
        assertEquals("李先生说：“有话请讲，勿要行礼。”", clean(row, listOf(draft), emptyList()))
    }

    @Test
    fun restoresTheStartOfAnIndependentlyRecognizableGroupMarker() {
        val code = "qUN：er疚④淋＜⊙⑷３>○wu≡⑹４"
        val row = AiPurifyInput(1, "她仲${code}有所不解。")
        assertEquals("她有所不解。", clean(row, listOf(rule("noise", code, "")), emptyList()))
    }

    @Test
    fun aCompoundMarkerDoesNotConsumeItsNeighboringDemonstrative() {
        val code = "㈡℃㈨㈣〇㈣▲‖㈢≤￠㈤￣㈥〕…㈣刺!蝟［4摺◆代购∫…："
        val row = AiPurifyInput(1, "“想想看，这${code}事能不能办？”")
        assertEquals("“想想看，这事能不能办？”", clean(row, listOf(rule("ad", "这$code", "")), emptyList()))
    }

    @Test
    fun longNumberRunWithoutAPromotionMarkerDoesNotMatchTheCompoundCode() {
        val row = AiPurifyInput(1, "先看这组标记${"⒊".repeat(36)}作为示例。")
        assertEquals(row.input, clean(row, emptyList(), emptyList()))
    }

    @Test
    fun trailingGroupKeepsTheRealSentenceAndDropsTheWholeCode() {
        val row = AiPurifyInput(1, "她想起师父说过的事。児陵 （ 八）鷗9冥咎|叄陸j iuQUN")
        assertEquals("她想起师父说过的事。", clean(row, emptyList(), emptyList()))
    }

    @Test
    fun removesAPunctuatedReleaseMarkerFromInsideAnOriginalWord() {
        val row = AiPurifyInput(1, "什么时候该走？".replace("时候", "时灵}'梦],首!#发候"))
        assertEquals("什么时候该走？", clean(row, emptyList(), emptyList()))
    }

    @Test
    fun removesAHiddenChatInvitationWithoutTouchingTheAdjacentSpace() {
        val row = AiPurifyInput(1, "她记下了 群撩yi二球 傘贰O 旗俬紦。")
        assertEquals("她记下了 。", clean(row, emptyList(), emptyList()))
    }

    @Test
    fun numericCodeAfterAClosedQuoteCanContainPinyinAndPunctuation() {
        val code = "3/伍-∵６!◇si？…"
        val row = AiPurifyInput(1, "他低声㈡问：９“这一⒋次的0事可以４细说吗？”$code")
        val cleaned = clean(row, emptyList(), emptyList())
        assertTrue(cleaned.endsWith("细说吗？”"))
        assertTrue(code !in cleaned)
    }

    @Test
    fun reviewedCorrectionCanChangeBothCopiesOfAReduplicatedVerb() {
        val row = AiPurifyInput(1, "她坚定地咬了咬头。")
        val draft = rule("typo", "咬了咬头", "摇了摇头")
        val rows = listOf(row)
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        val ticket = plan.tickets.single()
        val review = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(ticket.key, "narrow", listOf(draft))))
        assertEquals("她坚定地摇了摇头。", AiPurifyEdits.apply(row.input, AiPurifyEdits.finish(rows, plan, review)))
        val reversal = rule("typo", "咬了咬头", "点了点头")
        val wrong = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(ticket.key, "narrow", listOf(reversal))))
        assertEquals(row.input, AiPurifyEdits.apply(row.input, AiPurifyEdits.finish(rows, plan, wrong)))
    }

    @Test
    fun invalidFirstEntryDoesNotDiscardAValidEdit() {
        val reply = AiPurifyHelper.parseRuleOutput("""{"r":[false,{"i":2,"t":"noise","o":"⑶","n":""}]}""")
        assertEquals(listOf(AiPurifyRuleCandidate(2, "noise", "⑶", "")), reply)
    }

    @Test
    fun invalidReviewEntriesDoNotDiscardOtherVotesOrAdditionalEdits() {
        val reply = AiPurifyHelper.parseReviewOutput("""
            {"agree":["p1",["p2"]],"keep":["p4"],"narrow":[{"key":["p2"],"rules":[]},
            {"key":"p3","rules":[false,{"type":"noise","old":"③","new":""}]}],
            "additional":[1,{"id":7,"type":"typo","old":"幅","new":"副"}]}
        """.trimIndent())
        assertEquals(listOf("p1", "p4", "p3"), reply.decisions.orEmpty().map { it?.key })
        assertEquals("③", reply.decisions.orEmpty().last()?.rules?.single()?.old)
        assertEquals(listOf(AiPurifyRuleCandidate(7, "typo", "幅", "副")), reply.additional)
    }

    @Test
    fun keepsEncodedLookingNamesAndIntentionalDialogueNotation() {
        val inputs = listOf("牌匾上写着《F天县》", "“哎呀！”x3", "她走进了妙♂妙♂屋。")
        val mistaken = listOf(rule("noise", "F", ""), rule("noise", "x3", ""), rule("noise", "♂", ""))
        inputs.zip(mistaken).forEach { (input, draft) ->
            assertEquals(input, clean(AiPurifyInput(1, input), listOf(draft), listOf(draft)))
        }
    }

    @Test
    fun reviewTicketUsesItsOwnParagraphEvenWhenTheModelEchoesTheTicketNumber() {
        val first = AiPurifyInput(42, "某系地方还是不同，大家先想清楚。")
        val second = AiPurifyInput(43, "某系地方还是不同，她摇摇头。")
        val rows = listOf(first, second)
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val reply = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(
            plan.tickets.first().key, "narrow", listOf(AiPurifyRuleCandidate(43, "typo", "系", "些"))
        )))
        val edits = AiPurifyEdits.finish(rows, plan, reply)
        assertEquals(listOf(42), edits.map { it.id })
        assertEquals("某些地方还是不同，大家先想清楚。", AiPurifyEdits.apply(first.input, edits))
    }

    @Test
    fun sourceEvidenceKeepsListNumbersProtectedFromRunDetection() {
        val rows = (1..9).map { i -> AiPurifyInput(i, "${('①'.code + i - 1).toChar()}入场登记。") }
        val proven = AiPurifySourceEvidence.collect(rows)
        assertTrue(proven.isEmpty())
    }

    @Test
    fun findsAContinuousMixedGroupNumberAfterSentenceEndings() {
        val rows = listOf("她挥了挥手。八", "他放下茶杯。3", "山路渐渐看不真切。lin", "“再会。”务")
            .mapIndexed { index, text -> AiPurifyInput(index + 1, text) }
        assertEquals(listOf("八", "3", "lin", "务"), AiPurifySourceEvidence.collect(rows).map { it.old })
    }

    @Test
    fun keepsAnEstablishedRepetitionWhenReviewSuggestsDeletingIt() {
        val row = AiPurifyInput(1, "“叫天天不应，叫地地不灵。”")
        val draft = rule("typo", "地地不灵", "地不灵")
        assertEquals(row.input, clean(row, listOf(draft), listOf(draft)))
    }

    @Test
    fun keepsACompleteReduplicatedWordWhenReviewSuggestsRemovingOneCharacter() {
        val row = AiPurifyInput(1, "路人里随随便便蹦出一个魔女。")
        assertEquals(row.input, clean(row, emptyList(), listOf(rule("typo", "便便", "便"))))
    }

    @Test
    fun codeAtTheStartDoesNotRemoveTheVersionAtTheEndOfATitle() {
        val rows = listOf("捌他向客人摆手。", "伍第123章 计划1.0", "柒终于到了。", "陆说话间他跳了起来。",
            "陆接着大家也都起身。", "叁第一眼就看到来人。", "肆好一会儿才安静。", "肆他们再次出发。", "贰再后来就到了。")
            .mapIndexed { i, text -> AiPurifyInput(i + 1, text) }
        val row = rows[1]
        val first = listOf(AiPurifyRuleCandidate(row.id, "noise", "1.0", ".0"))
        val plan = AiPurifyEdits.primary(rows, first)
        val votes = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(votes)).filter { it.id == row.id }
        assertEquals("第123章 计划1.0", AiPurifyEdits.apply(row.input, edits))
    }

    @Test
    fun twoWaysOfRemovingOneDuplicatedQuoteDoNotRemoveBoth() {
        val row = AiPurifyInput(1, "她说道：““现在可以走了。”")
        val first = rule("typo", "““现在", "“现在")
        assertEquals("她说道：“现在可以走了。”", clean(row, listOf(first), listOf(first)))
    }

    @Test
    fun aSourceConfirmedCodeBridgeKeepsBothOriginalWordCharacters() {
        val row = AiPurifyInput(1, "她想，或〘囷捂一〣]⑺~爸VLIII淋棋)锍仪许机会还在。")
        assertEquals("她想，或许机会还在。", clean(row, emptyList(), emptyList()))
    }

    @Test
    fun anOptionalNarrativeComplementRemainsUnchangedAfterTwoVotes() {
        val row = AiPurifyInput(1, "芙兰开始叙述那段往事。")
        val draft = rule("typo", "叙述那段往事", "叙述起那段往事")
        assertEquals(row.input, clean(row, listOf(draft), listOf(draft)))
    }

    @Test
    fun localizesAnUntypedPromotionWithAWidthChangeInTheModelAnchor() {
        val junk = "肿转Ｑｕｎ:②＂揂死婈牭糤∪÷⒌…●塶＋俬"
        val row = AiPurifyInput(1, "她终于见${junk}到了朋友。")
        val draft = AiPurifyRuleCandidate(1, null, "见${junk.replace('ｕ', 'u')}到", "见到")
        assertEquals("她终于见到了朋友。", clean(row, listOf(draft), emptyList()))
    }

    @Test
    fun aCodeInsideAnApparentWordBridgeCannotEraseAnOrdinaryClause() {
        val junk = "⑧∵≌瞴∠”⑺○⑹６】♂⒊≤/4×四＾、2提取群◆.："
        val row = AiPurifyInput(1, "她不准备摸鱼了${junk}，便是出去的时候。")
        val draft = rule("noise", junk, "")
        assertEquals("她不准备摸鱼了，便是出去的时候。", clean(row, listOf(draft), listOf(draft)))
    }

    @Test
    fun exactRepeatedWordCanConfirmTheFirstDraftWithoutAnotherTicket() {
        val input = AiPurifyInput(1, "他试着连旗龄把⑤BIV瘤芭A祁祁领梦接，连接……")
        val rule = rule("noise", "连旗龄把⑤BIV瘤芭A祁祁领梦接", "连接")
        val plan = AiPurifyEdits.primary(listOf(input), listOf(rule))
        assertTrue(plan.tickets.isEmpty())
        val edits = AiPurifyEdits.finish(listOf(input), plan, AiPurifyReviewReply())
        assertEquals("他试着连接，连接……", AiPurifyEdits.apply(input.input, edits))
    }

    @Test
    fun storesTheSecondIdenticalOccurrenceWithOriginalSpacingAndProvenance() {
        val body = "  同句。  \n\n　同句。\n"
        val patch = AiPurifyChapterPatch("chapter", 1, AiPurifyChapterPatch.digest(listOf("同句。", "同句。")),
            listOf(AiPurifyEdit(2, 0, "同", "异", "typo")))
        val positions = ContentPositionMap(body)
        assertEquals("  同句。  \n\n　异句。\n", patch.apply(body, positions))
        assertEquals(1, positions.steps.single().edits.size)
        assertEquals(body.indexOf('同', body.indexOf('同') + 1), positions.steps.single().edits.single().start)
        assertEquals("前文。\n$body", patch.apply("前文。\n$body", null))
        assertTrue(AiPurifyEdits.primary(listOf(AiPurifyInput(1, "就就是。")), emptyList()).reviewIds.contains(1))
    }

    @Test
    fun keepsNumericRangesAndOrdinaryListLabels() {
        val range = AiPurifyInput(1, "将她的魔力视作100，测得高级91-120，中级61-90，普通级6-60，极限大概是5。")
        val list = AiPurifyInput(2, "序号1、2、3为第一组，请到门口登记。")
        val rows = listOf(range, list)
        val approvals = listOf(rule("noise", "6-60", "-60"), rule("noise", "是5。", "是。"),
            AiPurifyRuleCandidate(2, "noise", "1、2、3", "、2、"))
        val plan = AiPurifyEdits.primary(rows, approvals)
        val decisions = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        val output = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(decisions))
        assertTrue(output.isEmpty())
    }

    @Test
    fun exactReviewedTypoDoesNotNeedASecondLocalVocabularyMatch() {
        val input = AiPurifyInput(1, "这局游戏需要十分种左右。")
        val first = rule("typo", "十分种", "十分钟")
        val plan = AiPurifyEdits.primary(listOf(input), listOf(first))
        assertEquals("种", plan.tickets.single().edits.single().old)
        val review = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(plan.tickets.single().key, "agree")))
        assertEquals("这局游戏需要十分钟左右。", AiPurifyEdits.apply(input.input,
            AiPurifyEdits.finish(listOf(input), plan, review)))
    }

    @Test
    fun reviewsScatteredDigitsTogetherAndRespectsIndividualKeeps() {
        val input = AiPurifyInput(1, "她把书八还给了五老板，七又招手六说六了句三再见，转四身跑四向了二大门。")
        val first = rule("noise", input.input, "她把书还给了老板，又招手说了句再见，转身跑向了大门。")
        val rows = listOf(input)
        val plan = AiPurifyEdits.primary(rows, listOf(first))
        val tickets = plan.tickets.filter { it.edits.isNotEmpty() }
        assertTrue(tickets.size >= 7)
        val approve = tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        val keep = approve.map { decision ->
            if (decision.key == tickets.first().key) decision.copy(action = "keep") else decision
        }
        assertEquals(first.new, AiPurifyEdits.apply(input.input,
            AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(approve))))
        assertEquals("她把书八还给了老板，又招手说了句再见，转身跑向了大门。", AiPurifyEdits.apply(input.input,
            AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(keep))))
    }

    @Test
    fun keepsARepeatedPlaceNameAndAnAuthorEventNotice() {
        val group = "群号:123456789"
        val rows = listOf(
            AiPurifyInput(1, "城门的牌匾上写着《F槐县》。"),
            AiPurifyInput(2, "他去找人问了F槐县的来历。"),
            AiPurifyInput(3, "月票抽奖结果已经公布。"),
            AiPurifyInput(4, group),
            AiPurifyInput(5, "请凭月票记录进群领取。"),
        )
        val first = listOf(AiPurifyRuleCandidate(2, "noise", "F槐县", "槐县"),
            AiPurifyRuleCandidate(4, "ad", group, ""))
        val plan = AiPurifyEdits.primary(rows, first)
        val review = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        assertTrue(AiPurifyEdits.finish(rows, plan, review).isEmpty())
    }

    @Test
    fun preservesTheWholePayloadWhenTheFirstPassAlsoCopiesANeighboringCharacter() {
        val payload = "爾ling岜鷗玲镹衫⑥玖裙聊"
        val input = AiPurifyInput(1, "他熟${payload}悉的工作开始了。")
        val first = rule("noise", "熟${payload}悉", "熟悉的")
        val plan = AiPurifyEdits.primary(listOf(input), listOf(first))
        val verdict = AiPurifyReviewDecision(plan.tickets.single().key, "narrow", listOf(first))
        assertEquals("他熟悉的工作开始了。", AiPurifyEdits.apply(input.input,
            AiPurifyEdits.finish(listOf(input), plan, AiPurifyReviewReply(listOf(verdict)))))
    }

    @Test
    fun acceptsSeparatedCorrectionsInsideOneReviewedReplacement() {
        val row = AiPurifyInput(1, "“小师姐，山老孙那水帘洞已经打扫得一干二气净。”")
        val draft = rule("typo", "山老孙那水帘洞已经打扫得一干二气净", "俺老孙那水帘洞已经打扫得一干二净")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(draft))
        val vote = AiPurifyReviewDecision(plan.tickets.single().key, "narrow", listOf(draft))
        assertEquals("“小师姐，俺老孙那水帘洞已经打扫得一干二净。”",
            AiPurifyEdits.apply(row.input, AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(listOf(vote)))))
    }

    @Test
    fun protectsANameUsedWithDifferentSurroundingWords() {
        val row = AiPurifyInput(1, "你先告诉我，那法亥如今的修行如何？")
        val rows = listOf(row, AiPurifyInput(2, "我先去见见那法亥再说。"))
        val draft = rule("typo", "那法亥如今", "那法海如今")
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        val votes = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        assertTrue(AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(votes)).isEmpty())
    }

    @Test
    fun retainsTheEllipsisAroundACorroboratedWatermark() {
        val row = AiPurifyInput(1, "……俉", before = "他笑了一声。”㈧\n")
        assertEquals("……", clean(row, emptyList(), emptyList()))
        val ordinary = row.copy(input = "……唉")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
    }

    @Test
    fun removesCodedPayloadBetweenDashesWithItsOuterSpacesIntact() {
        val row = AiPurifyInput(1, "— 8″ˇ伍７;△⒍６≮“⑶◎☆泤≌－死洱與≥￠韓｜＄: —")
        assertEquals("—  —", clean(row, emptyList(), emptyList()))
        val divider = row.copy(input = "—— 第①部分 伍先生的来信 ——")
        assertEquals(divider.input, clean(divider, emptyList(), emptyList()))
    }

    @Test
    fun equalsSignsWithinAnEncodedPromotionAreRemovedWithThePayload() {
        val junk = "嗖嗦♂∪：依０※〕令妻榴○…玖】｀易==寺'san≈》⒍"
        val row = AiPurifyInput(1, "“诶，${junk}忘不了！忘不了！”")
        val first = rule("noise", row.input, "“诶，忘不了！忘不了！”")
        val review = rule("noise", junk, "")
        assertEquals(first.new, clean(row, listOf(first), listOf(review)))
        val ordinary = row.copy(input = "他念道：x==2，然后放下了纸。")
        val wrong = rule("noise", "x==2", "")
        assertEquals(ordinary.input, clean(ordinary, listOf(wrong), listOf(wrong)))
    }

    @Test
    fun codeAtAGroupChatMarkerIncludesSplitPinyinAndKeepsOuterSpacing() {
        val junk = "裙聊坝散澪究li n g气究吾捌"
        val row = AiPurifyInput(1, "先对照这个$junk，  再给答复。")
        val first = rule("ad", junk, "")
        val narrowed = listOf(rule("noise", "裙聊坝散澪究li", ""), rule("noise", "g气究吾捌", ""))
        assertEquals("先对照这个，  再给答复。", clean(row, listOf(first), narrowed))
    }

    @Test
    fun refusesToShortenAnEstablishedNicknameAfterBothVotes() {
        val row = AiPurifyInput(1, "小青心歪头：“？”")
        val rows = listOf(row, AiPurifyInput(2, "小青心伸手拿走书。"),
            AiPurifyInput(3, "众人都来找小青心。"), AiPurifyInput(4, "小青心自然也在。"))
        val draft = rule("typo", "小青心", "小青")
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        assertTrue(plan.tickets.single().observations.any { "小青心" in it })
        val vote = AiPurifyReviewDecision(plan.tickets.single().key, "agree")
        assertTrue(AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(listOf(vote))).isEmpty())
    }

    @Test
    fun keepsTheLexicalSuffixWhenTheDraftCopiesTheFollowingCharacter() {
        val junk = "jiu〕∩㈣跁〖２￡⒋★≯糁]③≥℃〇⑤中转qｕｎ:"
        val row = AiPurifyInput(1, "那人忽然消失在了房${junk}间里。")
        val draft = rule("noise", "房${junk}间", "房间里")
        assertEquals("那人忽然消失在了房间里。", clean(row, listOf(draft), emptyList()))
    }

    @Test
    fun usesTheExactReviewedDigitsWhenTheFirstDraftOmittedAnUnchangedPhrase() {
        val row = AiPurifyInput(1, "说到这１里，敖闰〇起身七拱手道：“liu听闻……”")
        val first = rule("noise", row.input.replace("起身", ""), "说到这里，敖闰拱手道：“听闻……”")
        val rows = listOf(row)
        val plan = AiPurifyEdits.primary(rows, listOf(first))
        val narrow = AiPurifyReviewDecision(plan.tickets.single().key, "narrow",
            listOf("１", "〇", "七", "liu").map { rule("noise", it, "") })
        assertEquals("说到这里，敖闰起身拱手道：“听闻……”",
            AiPurifyEdits.apply(row.input, AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(listOf(narrow)))))
    }

    @Test
    fun repairsUnambiguousTemporalAndBodyModifiers() {
        val row = AiPurifyInput(1, "天气冷得时候，她像某种拖着肥大后半身虫子，伏在洞口不动。")
        assertEquals("天气冷的时候，她像某种拖着肥大后半身的虫子，伏在洞口不动。",
            clean(row, emptyList(), emptyList()))
    }

    @Test
    fun repairsDialogueOpeningWithoutChangingItsTailOrAContinuingQuotation() {
        val missing = AiPurifyInput(1, "他转身反问:你怎么知道的？”")
        val inverted = AiPurifyInput(2, "他笑道:”你先喝一口茶。”艾")
        assertEquals("他转身反问:“你怎么知道的？”", clean(missing, emptyList(), emptyList()))
        assertEquals("他笑道:“你先喝一口茶。”艾", clean(inverted, emptyList(), emptyList()))
        val continuing = missing.copy(before = "他说：“这话还没有讲完。\n")
        assertEquals(continuing.input, clean(continuing, emptyList(), emptyList()))
    }

    @Test
    fun appliesReviewedCommaDeletionBetweenTheVerbAndItsAddressee() {
        val row = AiPurifyInput(1, "守门人会告诉，你这里能不能进。")
        val change = rule("typo", "告诉，你这里", "告诉你这里")
        assertEquals(row.input, clean(row, listOf(change), emptyList()))
        assertEquals("守门人会告诉你这里能不能进。", clean(row, listOf(change), listOf(change)))
    }

    @Test
    fun recognizesContinuousFormalDigitsAcrossHomophoneVariants() {
        val markers = listOf("jiu", "驷", "捌", "誀", "肆", "彡", "弎", "〇", "旿")
        val prose = listOf("桥上有人。", "他笑了。", "他们走到路口。", "雨停了。", "河边站着一人。",
            "谁在那里？", "姑娘走近。", "天空放晴。", "只过了一招。")
        val rows = markers.zip(prose).mapIndexed { index, (marker, text) -> AiPurifyInput(index + 1, marker + text) }
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals(prose, rows.map { row -> AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }) })
    }

    @Test
    fun preservesAColorAndAnEstablishedIdiomaticPredicate() {
        val row = AiPurifyInput(1, "她那双黑角很显眼。可以说是是非分明。")
        val rewrite = rule("typo", "黑角", "龙角")
        assertEquals(row.input, clean(row, listOf(rewrite), listOf(rewrite)))
        val genuineDuplicate = row.copy(input = "可以说是是个不错的开始。")
        assertEquals("可以说是个不错的开始。", clean(genuineDuplicate, emptyList(), emptyList()))
    }

    @Test
    fun connectsExactAdditionalApprovalsAndRetriesAnExplicitContradiction() {
        val row = AiPurifyInput(1, "有人看着湖面，有人看着数。")
        val draft = rule("typo", "看着数", "看着树")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(draft))
        val rows = AiPurifyEdits.reviewInputs(listOf(row), plan)
        val key = plan.tickets.single().key
        val additional = listOf(rule("typo", "数。", "树。"))
        assertEquals(listOf(AiPurifyReviewDecision(key, "agree")),
            AiPurifyHelper.coveredReviewDecisions(rows, AiPurifyReviewReply(additional = additional)))
        val keep = AiPurifyReviewDecision(key, "keep")
        assertTrue(AiPurifyHelper.coveredReviewDecisions(rows, AiPurifyReviewReply(listOf(keep), additional)).isEmpty())
        val different = listOf(rule("typo", "看着数", "看着书"))
        assertEquals(listOf(keep),
            AiPurifyHelper.coveredReviewDecisions(rows, AiPurifyReviewReply(listOf(keep), different)))
        assertTrue(AiPurifyHelper.coveredReviewDecisions(rows, AiPurifyReviewReply(
            additional = additional + different,
        )).isEmpty())
    }

    @Test
    fun recoversBoundaryQuestionWordsAndKeepsLegitimateDividerNumbers() {
        val junk = "蒐？_索:⒉〕九∨驷裬肆∶』毶∽∞物陆（驷"
        val question = AiPurifyInput(1, "“施主自在${junk}否？”")
        val oversized = rule("ad", junk + "否", "？")
        assertEquals("“施主自在否？”", clean(question, listOf(oversized), listOf(oversized)))
        val divider = AiPurifyInput(1, "——————⒐——肆—————⒏———二———④————⑶[⑶]′０#）⑤~?")
        val expected = divider.input.filter { it == '—' }
        assertEquals(expected, clean(divider, emptyList(), emptyList()))
        val decorative = divider.copy(input = "——①——②——③——④——⑤——")
        assertEquals(decorative.input, clean(decorative, emptyList(), emptyList()))
    }

    @Test
    fun removesACompletePinyinFooterAndKeepsTheSpokenQuote() {
        val row = AiPurifyInput(1, "黄昏之九下，炊４烟袅袅，城⑻里几2乎无人，十④室九空，了⑶无人⑴烟。lin∑≮⑸”∵")
        assertEquals("黄昏之下，炊烟袅袅，城里几乎无人，十室九空，了无人烟。",
            clean(row, emptyList(), emptyList()))
        val line = row.copy(input = "“${row.input.removeSuffix("∵")}")
        assertTrue(clean(line, emptyList(), emptyList()).endsWith('”'))
    }

    @Test
    fun repairsTheClearMistakeAndKeepsTheSurroundingWording() {
        val row = AiPurifyInput(1, "刚才才看到那一大家子。他顿时放生大笑：‘假意的意义够在于……’")
        val changes = listOf(rule("typo", "才才", "才"), rule("noise", "一大家子", "一家子"),
            rule("typo", "假意的意义够在于", "假的意义就在于"))
        assertEquals("刚才才看到那一大家子。他顿时放声大笑：‘假意的意义就在于……’",
            clean(row, changes, changes))
    }

    @Test
    fun restoresTheMissingLinkInANarrativePhrase() {
        val row = AiPurifyInput(1, "她找回了进门之前思路，继续说明。加班？能给不可能，绝对不可能！")
        assertEquals("她找回了进门之前的思路，继续说明。加班？不可能，绝对不可能！",
            clean(row, emptyList(), emptyList()))
        val ordinary = row.copy(input = "谁能给不可能实现的事担保？")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
    }

    @Test
    fun sceneMarkersSurviveRemovalOfCodedPayloads() {
        val suffix = AiPurifyInput(1, "……玖--⒋∈＠⒏♂★2缌散⑶●]鲮⑸肿ZHUaｎqｕｎ:")
        val framed = AiPurifyInput(1, "…囷亦邻一霓斯呜九⑷久玐…")
        val oversized = rule("noise", framed.input.drop(1), "")
        assertEquals("……", clean(suffix, emptyList(), emptyList()))
        assertEquals("……", clean(framed, listOf(oversized), listOf(oversized)))
        val normal = framed.copy(input = "……九人齐聚，讨论如何分组……")
        assertEquals(normal.input, clean(normal, emptyList(), emptyList()))
    }

    @Test
    fun anchorsAReviewedPromotionEvenWhenTheDraftMisquotedAWordOutsideIt() {
        val code = "⑧‰§伍☆”⒎→/６㈥°傘＂°泤′＆si…耳小…说日）更裙:"
        val row = AiPurifyInput(1, "院子虽小，却也${code}正经得很。")
        val first = rule("noise", "却也无${code}正经得很", "却也无正经得很")
        val approved = rule("noise", "也${code}正", "也正")
        assertEquals("院子虽小，却也正经得很。", clean(row, listOf(first), listOf(approved)))
    }

    @Test
    fun aDifferentClothingUnitChangesTheMeaning() {
        val row = AiPurifyInput(1, "她从店里买了几身人间的衣服。")
        val rewrite = rule("typo", "几身", "几件")
        assertEquals(row.input, clean(row, listOf(rewrite), listOf(rewrite)))
    }

    @Test
    fun sendsOneTicketWhenDifferentQuotesPointToTheSameEdit() {
        val row = AiPurifyInput(1, "守门人会告诉，你这里能不能进。")
        val first = listOf(rule("typo", "告诉，你这里", "告诉你这里"), rule("typo", "诉，你这", "诉你这"))
        val plan = AiPurifyEdits.primary(listOf(row), first)
        assertEquals("，", plan.tickets.single().edits.single().old)
    }

    @Test
    fun confirmedNoiseCannotRemoveOriginalPunctuationOrSpaces() {
        val row = AiPurifyInput(1, "茶物楼里艺,乌烟一片八,一群群淋男女吵吵闹溜闹,柜台前,l一个又一个人。")
        val cleanText = "茶楼里,乌烟一片,一群群男女吵吵闹闹,柜台前,一个又一个人。"
        val proposed = rule("typo", row.input, cleanText.replace("茶楼里,", "茶楼里"))
        assertEquals(cleanText, clean(row, listOf(proposed), listOf(proposed)))
        val first = AiPurifyInput(1, "器\\霖⒏捂似t瘤扒VII祁L群聊　并非没有钱。")
        assertEquals("　并非没有钱。", clean(first, emptyList(), emptyList()))
    }

    @Test
    fun acceptsAReviewedStrayLatinLetterInAnOtherwiseChineseCountingPhrase() {
        val row = AiPurifyInput(1, "柜台前,l一个又一个人正向老板抱怨。")
        val change = rule("typo", "l一个又一个", "一个又一个")
        assertEquals("柜台前,一个又一个人正向老板抱怨。", clean(row, listOf(change), listOf(change)))

        val label = row.copy(input = "示意图标着 l，m，柜台前,l一个又一个人正向老板抱怨。")
        assertEquals(label.input, clean(label, listOf(change), listOf(change)))
    }

    @Test
    fun appliesAnAnchoredReviewedCodeBeforeAConjunction() {
        val row = AiPurifyInput(1, "零只不过，他叹了口气。")
        val change = rule("noise", "零只不过", "只不过")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(change))
        val narrow = AiPurifyReviewDecision(plan.tickets.single().key, "narrow", listOf(change))
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(listOf(narrow)))
        assertEquals("只不过，他叹了口气。", AiPurifyEdits.apply(row.input, edits))
    }

    @Test
    fun aFullPinyinNumberTrailIsIndependentOfTheDraft() {
        val markers = listOf("er", "jiu", "si", "lin", "si", "san", "wu", "liu", "si")
        val prose = listOf("他说。", "他走了。", "继续吧。", "他们抬头。", "没人回答。",
            "小桥上有两个人。", "他仍然等待。", "姑娘走来了。", "“你来得正好。”")
        val rows = markers.zip(prose).mapIndexed { i, (code, text) -> AiPurifyInput(i + 1, code + text) }
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val byRow = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).groupBy { it.id }
        assertEquals(prose, rows.map { AiPurifyEdits.apply(it.input, byRow[it.id].orEmpty()) })
        assertEquals(rows[0].input, clean(rows[0], emptyList(), emptyList()))
    }

    @Test
    fun aReviewedModalParticleIsDifferentFromAValidPossessiveParticle() {
        val row = AiPurifyInput(1, "你还的挂个眼科号。")
        val modal = rule("typo", "的挂", "得挂")
        assertEquals("你还得挂个眼科号。", clean(row, listOf(modal), listOf(modal)))
        val possessive = row.copy(input = "你的眼睛没问题。")
        val bad = rule("typo", "你的", "你得")
        assertEquals(possessive.input, clean(possessive, listOf(bad), listOf(bad)))
    }

    @Test
    fun appliesReviewedDeletionsThatRepairTheGrammarOfTheSentence() {
        val examples = listOf(
            Triple("他转身问道道:“何时出发？”", "问道道:", "问道:"),
            Triple("但如果这这个人的话，她会答应。", "这这个", "这个"),
            Triple("他说前些年年我去过此处。", "前些年年我", "前些年我"),
            Triple("那座桥留在在她的记忆里。", "留在在", "留在"),
            Triple("“你是是真的不急？”", "是是真的", "是真的"),
            Triple("如果以=一个普通人的眼光来看待，这件事并不小。", "=一", "一"),
        )
        for ((sentence, old, new) in examples) {
            val row = AiPurifyInput(1, sentence)
            val change = rule("typo", old, new)
            assertEquals(sentence.replace(old, new), clean(row, listOf(change), listOf(change)))
        }
        val annual = AiPurifyInput(1, "他想年年回来。")
        val repeat = rule("typo", "年年回来", "年回来")
        assertEquals(annual.input, clean(annual, listOf(repeat), listOf(repeat)))
        val formula = AiPurifyInput(1, "他把甲=一组，乙=二组写在纸上。")
        val equals = rule("typo", "=一", "一")
        assertEquals(formula.input, clean(formula, listOf(equals), listOf(equals)))
    }

    @Test
    fun separatesCodedGroupsFromDialogueAndKeepsOrdinaryWordsTogether() {
        val code = "九】》4}跁·＿迩＊』澌♀◆３糤０⑤嗖:↑嗦「＆:"
        val row = AiPurifyInput(1, "“怪不得二哥叫${code}他白蛇，这般却是难为姐姐了。”")
        val proposed = rule("ad", "${code}他", "他")
        assertEquals("“怪不得二哥叫他白蛇，这般却是难为姐姐了。”", clean(row, listOf(proposed), emptyList()))

        val inDialogue = AiPurifyInput(1, "“来陪老师睡一会儿逡武亦  祁把拔! 零旗⑹依#〺)〕嘛……”")
        assertEquals("“来陪老师睡一会儿嘛……”", clean(inDialogue, emptyList(), emptyList()))
        val trailer = AiPurifyInput(1, "“已经结束啦！”异迩灵衫侕零琦咝岜群撩")
        assertEquals("“已经结束啦！”", clean(trailer, emptyList(), emptyList()))
        val prose = AiPurifyInput(1, "“已经结束啦！”几个朋友约好明天再群聊")
        assertEquals(prose.input, clean(prose, emptyList(), emptyList()))
    }

    @Test
    fun keepsTheQuantityAdverbAndMovesOnlyTheMisplacedAspectParticle() {
        val row = AiPurifyInput(1, "此时街上的摊位也了没多少。")
        val partial = rule("typo", "也了没多少", "也没了多少")
        assertEquals("此时街上的摊位也没多少了。", clean(row, listOf(partial), listOf(partial)))
    }

    @Test
    fun restoresANameSplitByAnAdvertWithoutRemovingEitherLetter() {
        val code = "日更羣：8乌７≡(⒍々璐℃∨叁≯∵⑷4耳"
        val row = AiPurifyInput(2, "“白蛇，青${code}心，这天河的风景可好？”")
        val rows = listOf(AiPurifyInput(1, "他们见到了青心。"), row, AiPurifyInput(3, "青心答道：“还行。”"))
        val draft = AiPurifyRuleCandidate(row.id, "ad", "青${code}心", "")
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        val votes = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        assertEquals("“白蛇，青心，这天河的风景可好？”", AiPurifyEdits.apply(row.input,
            AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(votes)).filter { it.id == row.id }))
    }

    @Test
    fun keepsTheIdiomAndPlayfulDialogueAfterAReviewedSpellingChange() {
        val quote = AiPurifyInput(1, "“好赤！”她瞪着发亮的眼睛说。")
        val replacement = rule("typo", "好赤", "好吃")
        assertEquals(quote.input, clean(quote, listOf(replacement), listOf(replacement)))
        val idiom = AiPurifyInput(1, "他抬头看着面黄肌瘦的孩子。")
        val broken = rule("typo", "面黄", "饿黄")
        assertEquals(idiom.input, clean(idiom, listOf(broken), listOf(broken)))
    }

    @Test
    fun keepsTheWholePredicateWhenCorrectingItsGrammar() {
        val row = AiPurifyInput(1, "每次提醒都在无时无刻消耗着人的精力。这对这种人的来说太难了。")
        assertEquals("每次提醒都无时无刻不在消耗着人的精力。这对这种人来说太难了。",
            clean(row, emptyList(), emptyList()))
    }

    @Test
    fun reviewedTailsCanShareEvidenceFromThreeConsecutiveQuotes() {
        val rows = listOf(
            AiPurifyInput(1, "“回来就好。”易"),
            AiPurifyInput(2, "“这句话超靠谱！”隣"),
            AiPurifyInput(3, "“～”啉"),
        )
        val drafts = rows.map { row -> AiPurifyRuleCandidate(row.id, "noise", row.input, row.input.dropLast(1)) }
        val plan = AiPurifyEdits.primary(rows, drafts)
        val decisions = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(decisions))
        assertEquals(listOf("“回来就好。”", "“这句话超靠谱！”", "“～”"),
            rows.map { row -> AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }) })
        val justOne = rows.first()
        assertEquals(justOne.input, clean(justOne, listOf(drafts.first()), listOf(drafts.first())))
    }

    @Test
    fun removesDistributorStampsWithoutUsingTheDraftsOuterBoundary() {
        val cases = listOf(
            "“咚咚—靈梦旗磷紦鷗逝瘤巴琦弃—”" to "“咚咚——”",
            "年轻灵梦⒉就陵务掺⑧⑺衣傘人第一次租房子。" to "年轻人第一次租房子。",
            "艾灵\$梦 首!发姆妮西亚停住了。" to "艾姆妮西亚停住了。",
            "希笛也灵\$梦,|首|-发递了过去。" to "希笛也递了过去。",
            "老师看到凌\"梦器 球 虾#屋斯liu坝鳍棋前停了下来。" to "老师看到前停了下来。",
            "她带着嫌靈夢坝叁令揪零泣九鷗ba&j /}弃的神情。" to "她带着嫌弃的神情。",
            "灵梦 首发了一封提醒信。" to "灵梦 首发了一封提醒信。",
        )
        for ((source, expected) in cases) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun confirmedCorrectionCanKeepTheOriginalNumber() {
        val row = AiPurifyInput(1, "“那灵官的肩上坐了一０个只柒有一陆尺高的小９人，和唐三四藏一起踏上西行之路。”")
        val first = listOf(rule("noise", "一陆尺", "一尺"), rule("noise", "唐三四藏", "唐三藏"))
        val plan = AiPurifyEdits.primary(listOf(row), first)
        val decisions = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        val additional = listOf(rule("noise", "一陆尺", "陆尺"), rule("noise", "唐三四藏", "唐四藏"))
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(decisions, additional))
        val result = checkNotNull(AiPurifyEdits.apply(row.input, edits))
        assertEquals(true, "一尺高" in result && "唐三藏" in result)
    }

    @Test
    fun reviewedTypoLabelStillAllowsAnObviousWatermarkRemoval() {
        val row = AiPurifyInput(1, "只听珠帘震动声如琮b。")
        val neighbor = AiPurifyInput(2, "他①抬起⑤头。")
        val proposal = rule("typo", "如琮b", "如琮")
        val plan = AiPurifyEdits.primary(listOf(row, neighbor), listOf(proposal))
        val decisions = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        val edits = AiPurifyEdits.finish(listOf(row, neighbor), plan, AiPurifyReviewReply(decisions))
        assertEquals("只听珠帘震动声如琮。", AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }))

        val vitamin = AiPurifyInput(1, "他仔细看了瓶子，写的是维生素b。")
        val deleteLetter = rule("typo", "维生素b", "维生素")
        assertEquals(vitamin.input, clean(vitamin, listOf(deleteLetter), listOf(deleteLetter)))
    }

    @Test
    fun protectsNotationAndOriginalVoiceFromReviewedDeletion() {
        val cases = listOf(
            Triple("赤足踢着4k蓝光的海浪。", "4k", ""),
            Triple("1030：日向的消息", "1030：", ""),
            Triple("老人一边咳咳咳咳一边翻箱。", "咳咳咳咳", "咳咳"),
            Triple("不过是以色娱人嘛。", "娱", "欲"),
            Triple("又有金鱼乐道：“前面还有人呢。”", "乐", "笑"),
        )
        for ((sentence, old, new) in cases) {
            val edit = rule(if (new.isEmpty()) "noise" else "typo", old, new)
            assertEquals(sentence, clean(AiPurifyInput(1, sentence), listOf(edit), listOf(edit)))
        }
    }

    @Test
    fun aWatermarkInsideAnEllipsisCannotConsumeThePunctuation() {
        val row = AiPurifyInput(1, "他叹了口气：“还是这样…９…”")
        val edit = rule("noise", "９…", "")
        assertEquals("他叹了口气：“还是这样……”", clean(row, listOf(edit), listOf(edit)))
    }

    @Test
    fun reviewedEditsCanUseThePunctuationAndVerbFormAsIndependentEvidence() {
        val rows = listOf(
            Triple("“你快过来！”：", "：", ""),
            Triple("事情已经做完了。：", "：", ""),
            Triple("她说道：“你再慢一点吗？乤”", "乤", ""),
            Triple("他正要抬手介绍了一番，却见两人先开口。", "介绍了", "介绍"),
        )
        for ((text, before, after) in rows) {
            val candidate = rule(if (before == "乤") "noise" else "typo", before, after)
            assertEquals(text.replace(before, after), clean(AiPurifyInput(1, text), listOf(candidate), listOf(candidate)))
        }
        val intro = AiPurifyInput(1, "他介绍了一番，宾客们随后入场。")
        val removeCompletedAction = rule("typo", "介绍了", "介绍")
        assertEquals(intro.input, clean(intro, listOf(removeCompletedAction), listOf(removeCompletedAction)))
        val shrug = AiPurifyInput(1, "夏知明怂了怂肩表示不置可否。")
        val draft = rule("typo", "怂了怂肩", "耸了耸肩")
        val localized = rule("typo", "怂了怂", "耸了耸")
        assertEquals("夏知明耸了耸肩表示不置可否。", clean(shrug, listOf(draft), listOf(localized)))
    }

    @Test
    fun attributionAndNeighboringWatermarksCanDisambiguateAnOpeningInterjection() {
        val rows = listOf(
            AiPurifyInput(1, "咦法亥:“贫僧是法亥。”"),
            AiPurifyInput(2, "⑺“我先到了。”"),
            AiPurifyInput(3, "⒊“我也到了。”"),
            AiPurifyInput(4, "⑥“请进。”"),
        )
        val candidates = rows.map { row -> AiPurifyRuleCandidate(row.id, "noise", row.input.take(1), "") }
        val plan = AiPurifyEdits.primary(rows, candidates)
        val decisions = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(decisions)).filter { it.id == 1 }
        assertEquals("法亥:“贫僧是法亥。”", AiPurifyEdits.apply(rows.first().input, edits))
        val genuine = AiPurifyInput(1, "咦，法亥：“贫僧是法亥。”")
        assertEquals(genuine.input, clean(genuine, listOf(candidates.first()), listOf(candidates.first())))
    }

    @Test
    fun aConflictingReviewCanUseRepeatedNamesAndParallelGrammar() {
        val row = AiPurifyInput(1, "夏知明和豹芭威风一个师问的干脆,一个答的痛快,两人饮酒。")
        val rows = listOf(row, AiPurifyInput(2, "豹威风拿起酒杯。"), AiPurifyInput(3, "豹威风点了点头。"),
            AiPurifyInput(4, "夏知明又问了豹威风一句。"))
        val corrections = listOf(rule("noise", "豹芭威风", "豹威风"), rule("noise", "一个师问", "一个问"))
        val plan = AiPurifyEdits.primary(rows, corrections)
        val keep = plan.tickets.map { AiPurifyReviewDecision(it.key, "keep") }
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(keep, corrections)).filter { it.id == 1 }
        assertEquals("夏知明和豹威风一个问的干脆,一个答的痛快,两人饮酒。", AiPurifyEdits.apply(row.input, edits))
    }

    @Test
    fun spellingReviewPreservesARepeatedNameFollowingAnExplicitLabel() {
        val row = AiPurifyInput(1, "他认出那是天界特产背言香的气味。")
        val rows = listOf(row, AiPurifyInput(2, "另一人也说这气味像背言香。"))
        val change = rule("typo", "背言香", "青言香")
        val plan = AiPurifyEdits.primary(rows, listOf(change))
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(plan.tickets.map {
            AiPurifyReviewDecision(it.key, "agree")
        }))
        assertEquals(row.input, AiPurifyEdits.apply(row.input, edits.filter { it.id == 1 }))
    }

    @Test
    fun preservesAnInterruptedDividerAndAspectParticle() {
        val row = AiPurifyInput(1, "再推门时就见—㈣—")
        val broad = rule("noise", "—㈣—", "")
        assertEquals("再推门时就见——", clean(row, listOf(broad), listOf(broad)))
        val code = "淋韭〇qi韭污吧Qun〩"
        val aspect = AiPurifyInput(1, "他本来也准备推到明天来${code}着。")
        val broadAd = rule("noise", "${code}着", "")
        val narrowAd = rule("noise", code, "")
        assertEquals("他本来也准备推到明天来着。", clean(aspect, listOf(broadAd), listOf(narrowAd)))
        val roman = AiPurifyInput(1, "他本来也准备推到明天来罢III、 ${code}着。")
        assertEquals("他本来也准备推到明天来着。", clean(roman, emptyList(), emptyList()))
    }

    @Test
    fun keepsDividerEdgesAndTheNumberBeforeAClassifier() {
        val divider = AiPurifyInput(1, "—8″ˇ伍７;△⒍６≮“⑶◎☆泤≌－死洱與≥￠韓｜＄:—")
        assertEquals("——", clean(divider, listOf(rule("noise", divider.input, "—")), emptyList()))

        val code = "四中×》转＊ˇＱＵn：贰｀９∥☆四邻泀三５△榴∮÷四"
        val sentence = AiPurifyInput(1, "他看着眼前${code}张熟悉的脸，终于认出了朋友。")
        assertEquals(
            "他看着眼前四张熟悉的脸，终于认出了朋友。",
            clean(sentence, listOf(rule("ad", code, "")), emptyList()),
        )
    }

    @Test
    fun keepsPunctuationBetweenRepeatedSpeechAndHeartsInsideWords() {
        val code = "中轉⊥'QUＮ：yi另0７liu【揪⑴寺san六"
        val speech = AiPurifyInput(1, "虎先锋摇头:“不去了${code}！不去了！这里太危险。”")
        val suggested = rule("ad", "$code！", "")
        assertEquals(
            "虎先锋摇头:“不去了！不去了！这里太危险。”",
            clean(speech, listOf(suggested), listOf(rule("noise", code.dropLast(4), ""))),
        )
        val decoration = AiPurifyInput(1, "“一起玩会很快❤乐的哦。”")
        val remove = rule("noise", "❤", "")
        assertEquals(decoration.input, clean(decoration, listOf(remove), listOf(remove)))
    }

    @Test
    fun narrowsRepeatedTextWithinItsOriginalTicket() {
        val input = AiPurifyInput(1, "她想先跟妈妈说一声：我们跟跟姐妹似的。")
        val full = rule("typo", "跟跟姐妹似的", "跟姐妹似的")
        val short = rule("typo", "跟", "")
        assertEquals("她想先跟妈妈说一声：我们跟姐妹似的。", clean(input, listOf(full), listOf(short)))
        val unrelated = AiPurifyInput(1, "他跟哥哥说：“下次跟妈妈一起看。”")
        assertEquals(unrelated.input, clean(unrelated, listOf(short), listOf(short)))
    }

    @Test
    fun allowsCheckedTailsWhenTheSameWatermarkMixesLettersAndHan() {
        val rows = listOf(
            AiPurifyInput(1, "她笑道：“去看看你们的家。”诒"),
            AiPurifyInput(2, "“呵呵，娘子，咱们走！”lin"),
            AiPurifyInput(3, "“相公，你轻点扯我……”隣"),
        )
        val suffixes = listOf("诒", "lin", "隣")
        val drafts = rows.zip(suffixes).map { (row, suffix) -> AiPurifyRuleCandidate(row.id, "noise", suffix, "") }
        val plan = AiPurifyEdits.primary(rows, drafts)
        val decisions = plan.tickets.map { AiPurifyReviewDecision(it.key, "narrow", listOf(it.draft)) }
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(decisions))
        for ((row, suffix) in rows.zip(suffixes)) {
            assertEquals(row.input.removeSuffix(suffix), AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }))
        }
    }

    @Test
    fun allowsTheReviewedWarningWhenTheNarratorRestrainsSomeone() {
        val warning = AiPurifyInput(1, "夏知明当即拉住他，说道：“此事尚且还能挽回，需要冲动。”")
        val change = rule("typo", "需要冲动", "无需冲动")
        val narrowed = change.copy(old = "需要", new = "无需")
        assertEquals(warning.input.replace("需要", "无需"), clean(warning, listOf(change), listOf(narrowed)))
        val actual = AiPurifyInput(1, "他说：“大胆尝试需要冲动，也需要冷静。”")
        assertEquals(actual.input, clean(actual, listOf(change), listOf(change)))
    }

    @Test
    fun doesNotLeaveHalfOfAReviewedRepeatedAction() {
        val row = AiPurifyInput(1, "她听到挽留，还是坚定地咬了咬头。")
        val half = rule("typo", "咬了咬头", "咬了摇头")
        assertEquals("她听到挽留，还是坚定地摇了摇头。", clean(row, listOf(half), listOf(rule("typo", "咬", "摇"))))
    }

    @Test
    fun cleansCompleteCodeWhenWordsOnBothSidesAgreeWithTheOriginal() {
        val code = "流溜亻尔鸸衤三四紦（八） 事qun"
        val row = AiPurifyInput(1, "她准备再次沉${code}眠。")
        val initial = rule("noise", "沉${code}眠", "沉眠")
        val changedVerb = initial.copy(new = "沉睡")
        assertEquals("她准备再次沉眠。", clean(row, listOf(initial), listOf(changedVerb)))
        val distributor = AiPurifyInput(1, "古代魔物的夹心酱、玲梦伊鸸〇③迩笼企师扒美杜莎和米诺斯都有各自的能力。")
        assertEquals("古代魔物的夹心酱、美杜莎和米诺斯都有各自的能力。", clean(distributor, emptyList(), emptyList()))
    }

    @Test
    fun appliesAConfirmedDuplicateAspectWhenItWasLabeledAsNoise() {
        val row = AiPurifyInput(1, "青心握着着小小的青萍剑切削一个竹碗。")
        val draft = rule("noise", "握着着", "握着")
        assertEquals("青心握着小小的青萍剑切削一个竹碗。", clean(row, listOf(draft), listOf(draft)))
    }

    @Test
    fun appliesAReviewedPredicateAtTheBoundaryOfTheOriginalChange() {
        val animal = AiPurifyInput(1, "灌木丛中便远处一只白鹿，摔倒在他们身前。")
        val replacement = rule("typo", "便远处一只白鹿", "便蹿出一只白鹿")
        val insertion = rule("typo", "便远处", "便见远处")
        assertEquals(
            "灌木丛中便见远处一只白鹿，摔倒在他们身前。",
            clean(animal, listOf(replacement), listOf(insertion)),
        )
        val choice = AiPurifyInput(1, "没有时间恐惧了，现在需要的去面对。")
        val deletion = rule("typo", "需要的去", "需要去")
        val copula = rule("typo", "需要的去", "需要的是去")
        assertEquals(
            "没有时间恐惧了，现在需要的是去面对。",
            clean(choice, listOf(deletion), listOf(copula)),
        )
    }

    @Test
    fun aShortNumeralRunNeedsNumberAliasesInsteadOfASequenceOfListLabels() {
        val coded = listOf("六书接上回。", "6话说童子出来了。", "③童子乖乖点头。", "④“嘿嘿！”", "4童子转身进宫。", "２星君正愁着。")
        val numbered = listOf("①写下计划。", "②准备食材。", "3切好食材。", "四检查门窗。")
        for ((source, expected) in listOf(coded to coded.map { it.drop(1) }, numbered to numbered)) {
            val rows = source.mapIndexed { index, text -> AiPurifyInput(index + 1, text) }
            val plan = AiPurifyEdits.primary(rows, emptyList())
            val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
            assertEquals(expected, rows.map { row -> AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }) })
        }
    }

    @Test
    fun repairsTheCleaningIdiomOnlyInItsLiteralContext() {
        val damaged = AiPurifyInput(1, "水帘洞已经打扫得一干二气净，快进去歇着。")
        val quoted = AiPurifyInput(1, "他解释，这套心法也叫一干二气净。")
        assertEquals("水帘洞已经打扫得一干二净，快进去歇着。", clean(damaged, emptyList(), emptyList()))
        assertEquals(quoted.input, clean(quoted, emptyList(), emptyList()))
    }

    @Test
    fun preservesTheOriginalQuantityWhenTheDraftRemovesBothNumerals() {
        val damaged = AiPurifyInput(1, "和尚穿一贰身锦绣袈裟，径自走出寺门。")
        val overshoot = rule("noise", "一贰身", "身")
        assertEquals("和尚穿一身锦绣袈裟，径自走出寺门。", clean(damaged, listOf(overshoot), listOf(overshoot)))
        val quantity = AiPurifyInput(1, "账簿写着换贰身衣服和两顶帽子。")
        assertEquals(quantity.input, clean(quantity, emptyList(), emptyList()))
    }

    @Test
    fun acceptsReviewedUnusualSuffixesBetweenConfirmedWatermarks() {
        val paragraphs = listOf(
            "“那不是我的意思。”朳", "“先喝了这杯再说。”物", "这件事稍有难度。倛", "要收回心意，还是过两日再看。珋",
            "“怎么没有消息？”６", "“这又是怎么回事！”⒊", "“可怜他这会儿还不知道。”咝",
            "“你其实说的是另一件事。”泀", "相视一笑，谁也没有说话。誀",
        )
        val inputs = paragraphs.mapIndexed { index, text -> AiPurifyInput(index + 1, text) }
        val rules = listOf(
            AiPurifyRuleCandidate(3, "noise", "。倛", "。"),
            AiPurifyRuleCandidate(4, "noise", "。珋", "。"),
        )
        val plan = AiPurifyEdits.primary(inputs, rules)
        val accepted = AiPurifyEdits.finish(inputs, plan, AiPurifyReviewReply(plan.tickets.map {
            AiPurifyReviewDecision(it.key, if (it.rowId == 3) "keep" else "agree")
        }))
        assertEquals(paragraphs[2], AiPurifyEdits.apply(paragraphs[2], accepted.filter { it.id == 3 }))
        assertEquals(paragraphs[3].dropLast(1), AiPurifyEdits.apply(paragraphs[3], accepted.filter { it.id == 4 }))
        val isolated = AiPurifyInput(1, paragraphs[3])
        val draft = rules.last().copy(id = 1)
        assertEquals(isolated.input, clean(isolated, listOf(draft), listOf(draft)))
    }

    @Test
    fun correctsTheSentenceInitialAdverbWithoutChangingAName() {
        val adverb = AiPurifyInput(1, "蓦得，她又想起小时候的事。")
        val name = AiPurifyInput(1, "故人给新生儿取名蓦得，字子孺。")
        assertEquals("蓦地，她又想起小时候的事。", clean(adverb, emptyList(), emptyList()))
        assertEquals(name.input, clean(name, emptyList(), emptyList()))
    }

    @Test
    fun recognizesMixedNumbersAcrossConsecutiveParagraphsWithoutDeletingTheDivider() {
        val text = listOf(
            "既然决定现在要走。", "是以，大家等候。", "不消片刻大家已经准备好衣物。", "正值夏末时节。",
            "见此情景，她松了口气。", "女孩怀里抱着小猫。", "……", "————————", "翌日辰时——",
        )
        val code = listOf("2", "㈨", "私", "lin", "㈣", "毶", "5", "⑥", "4")
        val inputs = text.zip(code) { row, prefix -> prefix + row }
            .mapIndexed { index, row -> AiPurifyInput(index + 1, row) }
        val plan = AiPurifyEdits.primary(inputs, emptyList())
        val edits = AiPurifyEdits.finish(inputs, plan, AiPurifyReviewReply())
        assertEquals(text, inputs.map { AiPurifyEdits.apply(it.input, edits.filter { edit -> edit.id == it.id }) })

        val ordinary = AiPurifyInput(1, "私下里，他还是认为四个孩子都很有潜力。")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
    }

    @Test
    fun keepsTheDigitThatTheSentenceIsTurningUpsideDown() {
        val prose = AiPurifyInput(1, "他看了一眼，说少改一个数，9倒过来，正好变成6。")
        val wrongDeletion = rule("noise", "9倒过来", "倒过来")
        assertEquals(prose.input, clean(prose, listOf(wrongDeletion), listOf(wrongDeletion)))
        val noise = AiPurifyInput(1, "他说只要把盒子９倒过来，很快就有答案。")
        val confirmedDeletion = rule("noise", "盒子９倒", "盒子倒")
        assertEquals("他说只要把盒子倒过来，很快就有答案。", clean(noise, listOf(confirmedDeletion), listOf(confirmedDeletion)))
    }

    @Test
    fun keepsWordsOnEitherSideOfAConfirmedPromotion() {
        val code = "群聊⑤:艺弃⒏捌磷琦（六）〔疑"
        val cases = listOf(
            Triple("我倒 ${code}是没事。", "${code}是", "我倒 是没事。"),
            Triple("他不喜${code}欢说闲话。", "${code}欢", "他不喜欢说闲话。"),
            Triple("“夹心h${code}酱？你在做什么？”", "${code}酱", "“夹心酱？你在做什么？”"),
            Triple("“夹心h${code}酱？你在做什么？”", "夹心h$code", "“夹心酱？你在做什么？”"),
        )
        for ((source, tooMuch, expected) in cases) {
            val row = AiPurifyInput(1, source)
            val edit = AiPurifyEdit(row.id, source.indexOf(tooMuch), tooMuch, "", "noise")
            val plan = AiPurifyPlan(emptyList(), emptySet(), emptyList(), emptyList(), listOf(edit))
            val result = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply())
            assertEquals(expected, AiPurifyEdits.apply(source, result))
        }
    }

    @Test
    fun joinsIndividuallyConfirmedPartsOfASpacedWatermark() {
        val parts = listOf("麇", "（六）淋", "亻尔児散咝", "疤玐事")
        val span = parts.joinToString(" ")
        val row = AiPurifyInput(1, "她走过来哀怨地${span}说。", before = "“好久没见了。”")
        val drafts = listOf(rule("noise", span, ""))
        val plan = AiPurifyEdits.primary(listOf(row), drafts)
        assertEquals(parts, plan.tickets.map { it.edits.single().old })
        val approved = plan.tickets.map { ticket ->
            AiPurifyReviewDecision(ticket.key, "narrow", listOf(rule("noise", ticket.edits.single().old, "")))
        }
        val result = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(approved))
        assertEquals("她走过来哀怨地说。", AiPurifyEdits.apply(row.input, result))

        val vetoed = approved.dropLast(1) + AiPurifyReviewDecision(approved.last().key, "keep")
        val retained = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(vetoed))
        assertTrue(checkNotNull(AiPurifyEdits.apply(row.input, retained)).contains(parts.last()))
    }

    @Test
    fun spellingRepairsUseGrammaticalContext() {
        val examples = listOf(
            "要是被发现，就要回去紧闭的。" to "要是被发现，就要回去禁闭的。",
            "他只觉眼前暗，随后便失去了意识。" to "他只觉眼前一暗，随后便失去了意识。",
            "她又换了一会儿，这才适应了身体。" to "她又缓了一会儿，这才适应了身体。",
            "他看看她这幅样子，笑出了声。" to "他看看她这幅样子，笑出了声。",
            "屋里有一具用铁链锁住的铁馆。" to "屋里有一具用铁链锁住的铁棺。",
            "被发现晚归后，他要回去紧闭门窗。" to "被发现晚归后，他要回去紧闭门窗。",
            "她换了一会儿衣服，才终于出门。" to "她换了一会儿衣服，才终于出门。",
            "她这幅画的样子很特别。" to "她这幅画的样子很特别。",
            "镇上的铁馆今天关闭。" to "镇上的铁馆今天关闭。",
            "他们招徕了一批许多富豪，村里没有那么多客房。" to "他们招徕了许多富豪，村里没有那么多客房。",
            "他们招徕了一批来自外地的富豪。" to "他们招徕了一批来自外地的富豪。",
            "他召集了一队许多年前来过这里的士兵。" to "他召集了一队许多年前来过这里的士兵。",
            "她直到这时才回过来神，赶忙道歉。" to "她直到这时才回过神，赶忙道歉。",
            "她一如既往在拜访着早餐。" to "她一如既往在摆放着早餐。",
            "他终于在买到了工具书，晚上可以认真学了。" to "他终于买到了工具书，晚上可以认真学了。",
            "成功在买到了车票的旅人中找到那个人。" to "成功在买到了车票的旅人中找到那个人。",
            "她正在拜访住在城外的朋友。" to "她正在拜访住在城外的朋友。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun reviewsFormalDigitWatermarksInsideQuotes() {
        val code = "意児陵珊貳球霓司八君羊"
        val damaged = AiPurifyInput(1, "“我不是真的在说咖啡厅……$code”")
        val ordinary = AiPurifyInput(1, "“你还记得那位九曲山的守山君羊吗……”")
        val proposal = rule("ad", code, "")
        assertEquals(damaged.input, clean(damaged, listOf(proposal), emptyList()))
        assertEquals("“我不是真的在说咖啡厅……”", clean(damaged, listOf(proposal), listOf(proposal)))
        val ordinaryWords = rule("noise", "那位九曲山的守山君羊", "")
        assertEquals(ordinary.input, clean(ordinary, listOf(ordinaryWords), listOf(ordinaryWords)))
    }

    @Test
    fun considersLaterWordBoundariesAndKeepsAnEstablishedTitle() {
        val code = "崎零虾⑤事刘捌VII奇逡"
        val damaged = AiPurifyInput(1, "她也没来过这地方，有很多没${code}有学过的事情。")
        val ordinary = AiPurifyInput(1, "她也没看懂第五组编号 VII，有些事要回去再问。")
        assertEquals("她也没来过这地方，有很多没有学过的事情。", clean(damaged, emptyList(), emptyList()))
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))

        val title = AiPurifyInput(1, "不消多久，有人曹官魏征奉命前来。")
        val proposed = rule("noise", "有人曹官", "有曹官")
        assertEquals("不消多久，有人曹官魏征奉命前来。", clean(title, listOf(proposed), listOf(proposed)))
    }

    @Test
    fun preservesTheCommaBetweenTheSurroundingClauses() {
        val code = "流淋（二[）貳鏾（四）玐(紦罒灵猛〽"
        val row = AiPurifyInput(1, "“哦，还有这个$code，给你。”")
        val wide = rule("noise", "$code，", "")
        assertEquals("“哦，还有这个，给你。”", clean(row, listOf(wide), listOf(wide)))
    }

    @Test
    fun appliesTheCoherentPredicateAsOneEdit() {
        val row = AiPurifyInput(1, "她还没到要跟抢小猫剩下的吃的程度。")
        val wrong = rule("typo", "要跟抢小猫", "要跟小猫")
        assertEquals("她还没到要抢小猫剩下的吃的程度。", clean(row, listOf(wrong), listOf(wrong)))

        val walked = AiPurifyInput(1, "他们走了几步，稍微聊了会天。")
        assertEquals(walked.input, clean(walked, emptyList(), emptyList()))
    }

    @Test
    fun recognizesMixedNumeralsWithoutRemovingThePositiveScoreOrIndent() {
        val score = AiPurifyInput(1, "如果满分5分，我可以给3.5分。")
        val wrong = rule("noise", "满分5分", "满分分")
        assertEquals(score.input, clean(score, listOf(wrong), listOf(wrong)))

        val heading = AiPurifyInput(1, "遛ling鸸迩III  事爸 （八）si踆　“快点开始吧！”")
        assertEquals("　“快点开始吧！”", clean(heading, emptyList(), emptyList()))

        val dense = AiPurifyInput(1, "孩子躺进一被窝里，看着0埋首在〇怀安心休柒憩的白蛇6，少女伸九手摸了摸⒈他的脑⑷袋，san这才缓㈥缓闭目睡下。")
        val corrected = clean(dense, emptyList(), emptyList())
        assertTrue(corrected.startsWith("孩子躺进被窝里，"))
        val amount = AiPurifyInput(1, "孩子躺进一床温暖的被窝里，手里还攥着一颗糖。")
        assertEquals(amount.input, clean(amount, emptyList(), emptyList()))
    }

    @Test
    fun usesCorroborationToKeepTheSpeakerAndRemoveThePrefix() {
        val dialogue = AiPurifyInput(1, "间或有灯“我来帮你”的言论。")
        val spokenBy = listOf(AiPurifyInput(2, "他害怕被灯锁喉。"), AiPurifyInput(3, "别让灯再骚扰了。"))
        val deletion = rule("typo", "有灯“", "有“")
        val inputs = listOf(dialogue) + spokenBy
        val plan = AiPurifyEdits.primary(inputs, listOf(deletion))
        val decisions = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        val result = AiPurifyEdits.finish(inputs, plan, AiPurifyReviewReply(decisions))
        assertEquals(dialogue.input, AiPurifyEdits.apply(dialogue.input, result.filter { it.id == 1 }))

        val prefix = AiPurifyInput(1, "君羊①另Y亦柒俬邬韭私韭岜青禾表示可以理解。")
        val witnesses = listOf(AiPurifyInput(2, "青禾起身离开。"), AiPurifyInput(3, "人们等青禾回来。"))
        val chapter = listOf(prefix) + witnesses
        val sourcePlan = AiPurifyEdits.primary(chapter, emptyList())
        val cleaned = AiPurifyEdits.finish(chapter, sourcePlan, AiPurifyReviewReply())
        assertEquals("青禾表示可以理解。", AiPurifyEdits.apply(prefix.input, cleaned.filter { it.id == 1 }))

        val code = ",VIII散邻〦疚磷起@ 韭⑤岜〡〞"
        val stamped = AiPurifyInput(1, "会被当成小$code" + "灵梦学生。")
        val readers = listOf(AiPurifyInput(2, "这两个小学生来自附近。"), AiPurifyInput(3, "这里也有小学生。"))
        val contaminated = listOf(stamped) + readers
        val draft = rule("noise", "小$code" + "灵梦", "小灵梦")
        val withStamp = AiPurifyEdits.primary(contaminated, listOf(draft))
        val withoutStamp = AiPurifyEdits.finish(contaminated, withStamp, AiPurifyReviewReply())
        assertEquals("会被当成小学生。", AiPurifyEdits.apply(stamped.input, withoutStamp.filter { it.id == 1 }))
    }

    @Test
    fun cleansASeparatorInsideAnEnumeratedAction() {
        val row = AiPurifyInput(1, "那些人或端、挑、或抬、着各⒊种物品走来。")
        val draft = rule("typo", "或抬、着各", "抬着各")
        val reviewed = rule("typo", "或抬、着各", "或抬着各")
        val result = clean(row, listOf(draft), listOf(reviewed))
        assertTrue(result.contains("或端、挑、或抬着各"))
        val genuine = AiPurifyInput(1, "他在报告里只写了拿、着火、喊人几件事。")
        assertEquals(genuine.input, clean(genuine, emptyList(), emptyList()))
    }

    @Test
    fun removesTheSpacedCodeWhileKeepingTheOuterSpace() {
        val code = "〔裙衣迩令傘⒉邻霓〹 逝 〻把"
        val row = AiPurifyInput(1, "“我倒 $code" + "是没那么累。”")
        val draft = rule("noise", code, "")
        assertEquals("“我倒 是没那么累。”", clean(row, listOf(draft), emptyList()))
    }

    @Test
    fun keepsANicknameEvenWhenBothPassesSuggestAPlaceName() {
        val row = AiPurifyInput(1, "一行人向着大兵小雨家出发。")
        val draft = rule("typo", "大兵小雨家", "大阪小雨家")
        assertEquals(row.input, clean(row, listOf(draft), listOf(draft)))
    }

    @Test
    fun removesTheCodeInsideTheChapterNumberAndKeepsBothSides() {
        val code = "妻栮散?冥』\$私〷/玖⑺⑶④君羊"
        val row = AiPurifyInput(1, "第七百三十$code" + "一章：前三十天的我")
        val wide = rule("ad", row.input, "第一章：前三十天的我")
        assertEquals("第七百三十一章：前三十天的我", clean(row, listOf(wide), listOf(wide)))

        val regular = AiPurifyInput(1, "第七百三十一章：前三十天的我")
        assertEquals(regular.input, clean(regular, emptyList(), emptyList()))
    }

    @Test
    fun keepsNegationAndNumbersThatCarryMeaning() {
        val cases = listOf(
            Triple("那么沿用这个名字就不好了。", "就不好了", "就好了"),
            Triple("十八禁？372的她都觉得不适合看。", "372的她", "的她"),
            Triple("H的人竟是她自己？", "H的人", "的人"),
        )
        for ((source, old, new) in cases) {
            val candidate = rule("typo", old, new)
            assertEquals(source, clean(AiPurifyInput(1, source), listOf(candidate), listOf(candidate)))
        }
    }

    @Test
    fun keepsBothEqualLengthLinesOfAnIntroducedVerse() {
        val inputs = listOf(
            AiPurifyInput(1, "只听见旁人吟咏起来——"),
            AiPurifyInput(2, "鹤发戴须眉，明眸点沧颜"),
            AiPurifyInput(3, "戴冠披八卦，有道全真人。"),
        )
        val rules = listOf(
            AiPurifyRuleCandidate(2, "typo", "戴须眉", "须眉"),
            AiPurifyRuleCandidate(3, "typo", "全真人", "全真"),
        )
        val plan = AiPurifyEdits.primary(inputs, rules)
        val reply = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        assertTrue(AiPurifyEdits.finish(inputs, plan, reply).isEmpty())
    }

    @Test
    fun removesTheFullyNumberedSuffixOutsideAClosedQuote() {
        val row = AiPurifyInput(1, "李先生叹１了口气:０“多０年未见７，上仙还是６这般通透…９…”１』▲４▲≮３(｝６⌒{")
        assertEquals("李先生叹了口气:“多年未见，上仙还是这般通透……”", clean(row, emptyList(), emptyList()))
    }

    @Test
    fun confirmsAnOrderedBookWatermarkOnlyWhenItsSourcePositionsAreUnique() {
        val watermarks = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n小说群：８１２３４５６７９【群内少广告】\n吧 一 二 三 四 五 六 七 九\n正文",
        ))
        val input = AiPurifyInput(1, "台上⑧的①人②向③前④看⑤了⑥许久，正七要招手，又九被叫住。")
        fun anchors(row: AiPurifyInput) = "⑧①②③④⑤⑥".map { c ->
            AiPurifyEdit(row.id, row.input.indexOf(c), c.toString(), "", "noise")
        }
        val approved = anchors(input)
        val additional = watermarks.recoverScatteredNumbers(input, approved) { true }
        assertEquals(listOf("七", "九"), additional.map { it.old })
        assertEquals("台上的人向前看了许久，正要招手，又被叫住。", AiPurifyEdits.apply(input.input, approved + additional))
        assertTrue(watermarks.recoverScatteredNumbers(input.copy(wholeParagraph = false), approved) { true }.isEmpty())

        val ambiguous = input.copy(input = input.input.replace("又", "又七"))
        assertTrue(watermarks.recoverScatteredNumbers(ambiguous, anchors(ambiguous)) { true }.isEmpty())
        val quantity = input.copy(input = input.input.replace("正七要招手", "七人要招手"))
        assertTrue(watermarks.recoverScatteredNumbers(quantity, anchors(quantity)) { true }.isEmpty())
        val plain = input.copy(input = "台八上的人向一前看二了许三久，正四要招手，只五好停六下，又七被叫住。九那人也来了。")
        val plainAnchors = "八一二三四".map { c ->
            AiPurifyEdit(plain.id, plain.input.indexOf(c), c.toString(), "", "noise")
        }
        assertEquals(listOf("五", "六", "七", "九"), watermarks.recoverScatteredNumbers(plain, plainAnchors) { true }.map { it.old })
        assertTrue(watermarks.recoverScatteredNumbers(plain, plainAnchors.dropLast(1)) { true }.isEmpty())
        val rows = listOf(AiPurifyInput(3, "吧 一 二 三 四 五 六 七 九"), AiPurifyInput(20, "吧 一 二 三 四 五 六 七 九"))
        assertEquals(listOf(3), watermarks.headerEdits(rows).map { it.id })
        assertEquals(null, AiPurifyBookWatermarks.fromBookStart("角色说自己有一个群号：812345679"))
    }

    @Test
    fun retainsAnIntroducedQuotationColonAndRestoresRepeatedWords() {
        val tail = "１:④ˇ∏3≠］㈥″"
        val row = AiPurifyInput(1, "跟在他身后，她悄声问了一句$tail", after = "\n“你去哪里？”")
        val deletion = rule("noise", tail, "")
        assertEquals("跟在他身后，她悄声问了一句:", clean(row, listOf(deletion), listOf(deletion)))

        val crowd = AiPurifyInput(1, "一群群淋男女围在桌边吵吵闹溜闹。")
        val rewrite = rule("noise", "边吵吵闹", "边吵闹")
        assertEquals("一群群男女围在桌边吵吵闹闹。", clean(crowd, listOf(rewrite), listOf(rewrite)))
    }

    @Test
    fun keepsWordsWhenTheModelDeletesAcrossAStampedCode() {
        val leadingStamp = "凌梦栮另ba污⊙究掺liu」玖"
        val trailingStamp = "引弍.零厁,爾O器罒巴靈夢,"
        val proposal = AiPurifyInput(1, "她提${leadingStamp}议说。")
        val reminder = AiPurifyInput(1, "帮忙留${trailingStamp}意下那两个小姑娘。")
        val removeWord = rule("noise", "提${leadingStamp}议", "")
        val removeSuffix = rule("noise", "${trailingStamp}意", "")
        assertEquals("她提议说。", clean(proposal, listOf(removeWord), listOf(removeWord)))
        assertEquals("帮忙留意下那两个小姑娘。", clean(reminder, listOf(removeSuffix), listOf(removeSuffix)))
        val mentioned = AiPurifyInput(1, "朋友提起了灵梦写的作品，她同意留下。")
        assertEquals(mentioned.input, clean(mentioned, emptyList(), emptyList()))
    }

    @Test
    fun repairsUnambiguousTyposWithoutRemovingTheirContext() {
        val corrections = listOf(
            "她红着脸师妹额头落下一吻。" to "她红着脸在师妹额头落下一吻。",
            "你真要把盘子摔倒他们脸上去？" to "你真要把盘子摔到他们脸上去？",
            "她轻声横着故乡的民谣。" to "她轻声哼着故乡的民谣。",
            "它一直漂浮的很低。" to "它一直漂浮得很低。",
            "他从屋外进来，一下摔倒在地。" to "他从屋外进来，一下摔倒在地。",
        )
        for ((original, expected) in corrections) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
    }

    @Test
    fun appliesAConfirmedIsolatedUnderscoreInTheSameRunAsNumeralNoise() {
        val row = AiPurifyInput(1, "在青榴心有些_莫另名尔的目光中尔,夏知明和豹芭威风一个师问的干脆,一个答的痛快,边聊边说,很快便是酒过三巡。陑")
        val candidates = listOf(
            rule("typo", "青榴心有些_莫另名尔的目光中尔", "青心有些莫名的目光中"),
            rule("typo", "豹芭威风", "豹威风"),
            rule("noise", "。陑", "。"),
        )
        assertEquals("在青心有些莫名的目光中,夏知明和豹威风一个师问的干脆,一个答的痛快,边聊边说,很快便是酒过三巡。陑",
            clean(row, candidates, candidates))
        val marked = AiPurifyInput(1, "这里有些_莫名_的标记，仍要保留。")
        val formatting = rule("typo", "有些_莫名_", "有些莫名")
        assertEquals(marked.input, clean(marked, listOf(formatting), listOf(formatting)))
    }

    @Test
    fun keepsEstablishedMeaningEvenIfReviewAgreesWithARewrite() {
        val proposals = listOf(
            Triple("忽然听到“咔擦咔嚓”的声音。", "咔擦咔嚓", "咔嚓咔嚓"),
            Triple("她手里是鸡汁味薯片。", "鸡汁味薯片", "鸡汁薯片"),
            Triple("这份食物虽然他给的不多，却很合口味。", "他给的", "它给的"),
            Triple("女仆们重新布满，所有门口都有了人。", "重新布满", "重新布置"),
            Triple("“她在说狐言狗语。”", "狐言狗语", "胡言狗语"),
            Triple("三张符此次都见效。", "此次", "每次"),
            Triple("她的手别在后面，偷偷收起纸条。", "手别在", "手背在"),
            Triple("一缕月光透窗撒下，屋子亮了起来。", "撒下", "洒下"),
            Triple("叶片落了下来，他却自然恍然未觉。", "却自然", "却浑然"),
            Triple("在抵在后颈的刀刃下，他没敢转头。", "在抵在后颈的刀刃下", "抵在后颈的刀刃下"),
            Triple("手镯上金光一片，光点落了下来。", "金光一片", "金光一闪"),
            Triple("大家都喜欢小皇叔，但不能明说，支持文学创作。", "小皇叔", "小黄书"),
            Triple("连小妖们也依然如此。", "依然如此", "亦然如此"),
            Triple("收起来纸笔，她看向阳台。", "收起来纸笔", "收起了纸笔"),
            Triple("他们趁守卫赶来前重启了程式。", "程式", "程序"),
            Triple("在托管所，与孩子们要有灵活的脑筋，敷衍孩子的问题可不行。", "与孩子们", "但孩子们"),
        )
        for ((original, old, replacement) in proposals) {
            val candidate = rule("typo", old, replacement)
            assertEquals(original, clean(AiPurifyInput(1, original), listOf(candidate), listOf(candidate)))
        }
    }

    @Test
    fun keepsDialogueVoiceWhileAllowingConfirmedParticleAndRepeatedWordFixes() {
        val inappropriate = rule("typo", "这不对啊吧", "这不对吧")
        assertEquals("“这，这不对吧？”",
            clean(AiPurifyInput(1, "“这，这不对啊吧？”"), listOf(inappropriate), listOf(inappropriate)))
        val single = AiPurifyInput(1, "“这不对啊？”")
        val differentVoice = rule("typo", "不对啊", "不对吧")
        assertEquals(single.input, clean(single, listOf(differentVoice), listOf(differentVoice)))

        val rows = listOf(
            AiPurifyInput(1, "“我想要要成为新会月的一员。”"),
            AiPurifyInput(2, "新月会正在招募人手。"),
            AiPurifyInput(3, "他带着新月会的邀请来到这里。"),
            AiPurifyInput(4, "新月会欢迎每位新成员。"),
        )
        val proposal = rule("typo", "想要要成为新会月", "想要成为新月会")
        val plan = AiPurifyEdits.primary(rows, listOf(proposal))
        val agree = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        val edits = AiPurifyEdits.finish(rows, plan, agree).filter { it.id == 1 }
        assertEquals("“我想要成为新月会的一员。”", AiPurifyEdits.apply(rows.first().input, edits))
        val different = rows + AiPurifyInput(5, "她从新会月过来找自己的同伴。")
        val unchecked = AiPurifyEdits.primary(different, emptyList())
        assertTrue(unchecked.accepted.none { it.id == 1 && it.old == "新会月" })
    }

    @Test
    fun verifiesAWholeProposedGroupNumberAgainstTheBookOpening() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n小说群：857663442【群内少广告】\n正文",
        ))
        val source = "这个八时候，夏五知明七却道：“六冥君放心，六我定不会让冥三君为难，此四事待我去四灵山赴完盂二兰盆会。”"
        val expected = "这个时候，夏知明却道：“冥君放心，我定不会让冥君为难，此事待我去灵山赴完盂兰盆会。”"
        val row = AiPurifyInput(1, source)
        val inputs = listOf(row, AiPurifyInput(2, "这个时候，夏知明向前走去。"))
        for (type in listOf("noise", null)) {
            val draft = AiPurifyRuleCandidate(1, type, source, expected)
            val plan = AiPurifyEdits.primary(inputs, listOf(draft), book)
            val result = AiPurifyEdits.finish(inputs, plan, AiPurifyReviewReply(), book).filter { it.id == row.id }
            assertEquals(expected, AiPurifyEdits.apply(source, result))
        }
        val sameDigitsInQuantities = AiPurifyInput(1, "她八岁，养五只猫，七次遇见六只鸟、六头牛、三只兔、四匹马、四只狗和二只鸡。")
        var offset = 0
        val quantity = "八五七六六三四四二".map { char ->
            val start = sameDigitsInQuantities.input.indexOf(char, offset)
            offset = start + 1
            AiPurifyEdit(1, start, char.toString(), "", "noise")
        }
        assertTrue(book.confirmProposedNumber(sameDigitsInQuantities, quantity) { true }.isEmpty())
    }

    @Test
    fun restoresTheSpeechGestureInsideAConfirmedDenseNumericRun() {
        val row = AiPurifyInput(1, "见他２这样⑼，夏4知明想〇了想却是没四问那些弟子还３俗去干嘛了，㈤只是六拱手四赞道:“真是教徒有方。”")
        val result = clean(row, emptyList(), emptyList())
        assertTrue(result.contains("只是拱手赞道"))
        val ordinary = AiPurifyInput(1, "只是六人拱手赞道：“真是教徒有方。”")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
    }

    @Test
    fun restoresGrammarFromTheSameSceneWithoutRewritingTheNameList() {
        val rows = listOf(
            AiPurifyInput(1, "谁能把兔子变成猫吧？"),
            AiPurifyInput(2, "大家一齐看向变成猫的老朋友。"),
            AiPurifyInput(3, "大家看向那只兔子变得长毛的家伙。"),
            AiPurifyInput(4, "“偶像可不能把苦脸露出粉丝呢。”"),
            AiPurifyInput(5, "复刻了上次伽艾露-希笛-百合铃的位置分配。"),
        )
        val name = AiPurifyRuleCandidate(5, "typo", "伽艾露", "珈艾露")
        val plan = AiPurifyEdits.primary(rows, listOf(name))
        val review = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        val result = AiPurifyEdits.finish(rows, plan, review).groupBy { it.id }
        assertEquals("大家看向那只兔子变成的长毛的家伙。", AiPurifyEdits.apply(rows[2].input, result[3].orEmpty()))
        assertEquals("“偶像可不能把苦脸露出给粉丝呢。”", AiPurifyEdits.apply(rows[3].input, result[4].orEmpty()))
        assertEquals(rows[4].input, AiPurifyEdits.apply(rows[4].input, result[5].orEmpty()))
        val changesCharacteristic = AiPurifyInput(1, "那只兔子变得长毛的家伙需要多梳理。")
        assertEquals(changesCharacteristic.input, clean(changesCharacteristic, emptyList(), emptyList()))
    }

    @Test
    fun retainsNumbersInsidePercentagesAndRatios() {
        val row = AiPurifyInput(1, "酒精度5%vol，原料按1∶2∶3的比例配制。")
        val drafts = listOf(rule("noise", "5%vol", "%vol"), rule("noise", "1∶2∶3", "∶∶3"))
        assertEquals(row.input, clean(row, drafts, drafts))
        val selection = AiPurifyInput(1, "5", before = "酒精度", after = "%vol。", wholeParagraph = false)
        val delete = rule("noise", "5", "")
        assertEquals("5", clean(selection, listOf(delete), listOf(delete)))
    }

    @Test
    fun matchesTheDeclaredNumberAcrossConsecutiveParagraphs() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n小说群：857663442【群内少广告】\n正文",
        ))
        val prefixes = listOf("芭", "芜", "⑦", "漉", "⑥", "san", "㈣", "㈣", "而")
        val rows = prefixes.mapIndexed { index, prefix -> AiPurifyInput(index + 1, "${prefix}“听说了吗？”") }
        val plan = AiPurifyEdits.primary(rows, emptyList(), book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book).groupBy { it.id }
        assertEquals(List(9) { "“听说了吗？”" }, rows.map { AiPurifyEdits.apply(it.input, edits[it.id].orEmpty()) })
        assertTrue(book.confirmParagraphPrefixes(rows.filter { it.id != 4 }) { _, _ -> true }.isEmpty())
        assertTrue(book.confirmParagraphPrefixes(rows) { row, _ -> row.id != 4 }.isEmpty())
    }

    @Test
    fun recognizesDeclaredNumbersWithDifferentSpellingAndKeepsTheSurroundingProse() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n外群1007691436  （發文件群）\n正文",
        ))
        val transfer = "中转∨∶羣｀：易林lin∨;七｀∑辘“揂∧○疑∪＠四=杉♀〔六"
        val search = "嗖嗦♂∪：依０※〕令妻榴○…玖】｀易==寺'san≈》⒍"
        val rows = listOf(
            AiPurifyInput(1, "“还没和你通过" + transfer + "名号呢。”"),
            AiPurifyInput(2, "“当然，" + search + "忘不了！”"),
            AiPurifyInput(3, "记要中写明中转群：1007691436。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList(), book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book).groupBy { it.id }
        val outputs = rows.map { AiPurifyEdits.apply(it.input, edits[it.id].orEmpty()) }
        assertEquals(listOf("“还没和你通过名号呢。”", "“当然，忘不了！”", rows.last().input), outputs)
        assertTrue(book.confirmLabeledNumbers(rows.first().copy(input = rows.first().input.replace("〔六", "〔五"))).isEmpty())
        assertTrue(book.confirmLabeledNumbers(rows.first().copy(wholeParagraph = false)).isEmpty())
    }

    @Test
    fun recognizesAnExactPrefixSeriesMadeMostlyOfHomophones() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n外群1007691436  （發文件群）\n正文",
        ))
        val tokens = listOf("洢", "琳", "林", "启", "璐", "舅", "诒", "寺", "③", "榴")
        val rows = tokens.mapIndexed { index, prefix -> AiPurifyInput(index + 1, prefix + "“快进来。”") }
        assertEquals(tokens, book.confirmParagraphPrefixes(rows) { _, _ -> true }.map { it.old })
        val unmarked = rows.map { it.copy(input = it.input.replace("③", "杉")) }
        assertTrue(book.confirmParagraphPrefixes(unmarked) { _, _ -> true }.isEmpty())
    }

    @Test
    fun preservesTheNameSplitByAnObfuscatedGroupPromotion() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n小说群：857663442【群内少广告】\n正文",
        ))
        val payload = "日更羣：8乌７≡(⒍々璐℃∨叁≯∵⑷4耳"
        val row = AiPurifyInput(1, "“请留步，青${payload}心，这里可好？”")
        val longDeletion = rule("ad", payload + "心，", "，")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(longDeletion), book)
        assertEquals(payload, book.confirmLabeledNumbers(row).single().old)
        assertEquals(payload, plan.labeledBookCodes.single().old)
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), book)
        assertEquals("“请留步，青心，这里可好？”", AiPurifyEdits.apply(row.input, edits))

        val differentNumber = row.copy(input = row.input.replace('璐', '吴'))
        assertTrue(book.confirmLabeledNumbers(differentNumber).isEmpty())
    }

    @Test
    fun removesASingleCompleteMarkedInlineNumberWithoutAProposal() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n外群948243305  （發文件群）\n正文",
        ))
        val row = AiPurifyInput(1, "他⑼们在街⑷上看见⑻一名伙㈡计，有四些不好意思③了，到了城三外０后，㈤再问。")
        val plan = AiPurifyEdits.primary(listOf(row), emptyList(), book)
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), book)
        assertEquals("他们在街上看见一名伙计，有些不好意思了，到了城外后，再问。", AiPurifyEdits.apply(row.input, edits))

        val ambiguous = row.copy(input = row.input.replace("看见⑻", "看⑻见⑻"))
        assertTrue(book.confirmScatteredNumber(ambiguous) { true }.isEmpty())
        val unmarked = row.copy(input = "他九们在街四上看见八一名伙二计，有四些不好意思三了，到了城三外〇后，五再问。")
        assertTrue(book.confirmScatteredNumber(unmarked) { true }.isEmpty())
        assertTrue(book.confirmScatteredNumber(row.copy(wholeParagraph = false)) { true }.isEmpty())
    }

    @Test
    fun exactGroupNumberBoundariesWinOverAWiderModelDeletion() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n来自羽寒小说群857663442 【群内少广告】\n外群1007691436  （發文件群）\n正文",
        ))
        val code = "找~●書(∏羣-∥：跁『『逜±＜崎［★⒍↑※陸〓」３〃《牭√∏4￣>二"
        val row = AiPurifyInput(1, "说着，那正英道人便${code}领着直至茶室。")
        val candidates = listOf(rule("ad", code + "领着", "找二领着"), rule("ad", code + "领着", ""))
        val plan = AiPurifyEdits.primary(listOf(row), candidates, book)
        assertEquals(code, plan.labeledBookCodes.single().old)
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), book)
        assertEquals("说着，那正英道人便领着直至茶室。", AiPurifyEdits.apply(row.input, edits))

        assertTrue(book.confirmLabeledNumbers(row.copy(input = row.input.replace('二', '一'))).isEmpty())
        assertTrue(book.confirmLabeledNumbers(row.copy(input = "对方说找书群：857663442可以查到记录。")).isEmpty())
        val postfix = AiPurifyInput(1, "“蛇！”易》＆坽々∝棂☆祁¤【流疚≥°懿⑷傘蕗ｓOUＳUＯ：")
        val postfixPlan = AiPurifyEdits.primary(listOf(postfix), emptyList(), book)
        assertEquals("“蛇！”", AiPurifyEdits.apply(postfix.input,
            AiPurifyEdits.finish(listOf(postfix), postfixPlan, AiPurifyReviewReply(), book)))
    }

    @Test
    fun exactDistributionHeaderDoesNotRemoveSimilarProse() {
        val declaration = "来自羽寒小说群857663442 【群内少广告】"
        val fileGroup = "外群1007691436  （發文件群）"
        val prose = "他拿着外群1007691436  （發文件群）的记录。"
        val rows = listOf(AiPurifyInput(2, declaration), AiPurifyInput(4, fileGroup), AiPurifyInput(7, prose))
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart("每日更新来自小说群\n$declaration\n$fileGroup\n$prose"))
        val plan = AiPurifyEdits.primary(rows, emptyList(), book, bookStart = true)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book).groupBy { it.id }
        assertEquals(listOf("", "", prose), rows.map { AiPurifyEdits.apply(it.input, edits[it.id].orEmpty()) })
        assertTrue(AiPurifyEdits.primary(rows, emptyList(), book).sourceFacts.none { it.type == "ad" })
    }

    @Test
    fun exactNumbersPreserveWordsOnBothSidesOfDistributorCodes() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n外群：120320748\n外群：602234884\n正文",
        ))
        val examples = listOf(
            "有些事Qun医児笼⑶爾冷奇俬 紦情想请您帮忙。" to "有些事情想请您帮忙。",
            "醒醒d群聊鹨〇陾弍山似扒扒师esuno，你的早饭就要放凉了。" to "醒醒desuno，你的早饭就要放凉了。",
            "“还有这个流淋（二[）貳鏾（四）玐(紦罒灵猛〽，给你。”" to "“还有这个，给你。”",
        )
        val rows = examples.mapIndexed { index, pair -> AiPurifyInput(index + 1, pair.first) }
        val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList(), book), AiPurifyReviewReply(), book)
            .groupBy { it.id }
        assertEquals(examples.map { it.second }, rows.map { AiPurifyEdits.apply(it.input, edits[it.id].orEmpty()) })
    }

    @Test
    fun aShortGroupLabelRequiresTheCompleteObfuscatedNumberFromTheBook() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n外群：290538713\n正文",
        ))
        val code = "羣 迩久〇焐掺罢霓印彡"
        val row = AiPurifyInput(1, "露诺${code}瓦十分意外。")
        val plan = AiPurifyEdits.primary(listOf(row), emptyList(), book)
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), book)
        assertEquals(code, plan.labeledBookCodes.single().old)
        assertEquals("露诺瓦十分意外。", AiPurifyEdits.apply(row.input, edits))
        assertTrue(book.confirmLabeledNumbers(row.copy(input = "露诺${code.replace('霓', '伍')}瓦十分意外。")).isEmpty())
        assertTrue(book.confirmLabeledNumbers(row.copy(input = "他们发了群 290538713 的入群资料。")).isEmpty())
    }

    @Test
    fun findsAGroupFingerprintWithRomanDigitsAndPreservesIndentationAfterTheLabel() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n外群：290538713\n外群：689580405\n正文",
        ))
        val examples = listOf(
            "她用寻常的宭② ⑼磷%伍III玐泣-  吆珊语气问。" to "她用寻常的语气问。",
            "轳扒疚⑸八冥思另武羣　　……" to "　　……",
            "她用寻常的宭② ⑼磷%伍III玐泣-  吆斯语气问。" to "她用寻常的宭② ⑼磷%伍III玐泣-  吆斯语气问。",
            "她在羣里发了正式通知。" to "她在羣里发了正式通知。",
        )
        val rows = examples.mapIndexed { index, pair -> AiPurifyInput(index + 1, pair.first) }
        val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList(), book), AiPurifyReviewReply(), book)
            .groupBy { it.id }
        assertEquals(examples.map { it.second }, rows.map { AiPurifyEdits.apply(it.input, edits[it.id].orEmpty()) })
    }

    @Test
    fun exactMarkedNumbersPreserveBothWordsAroundAGroupCode() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n外群：290538713\n外群：120320748\n正文",
        ))
        val prefixCode = "\u0060QUN⒉久淋〮V厁把崎印:珊"
        val suffixCode = "(p.翼鸸灵氵贰林弃丝巴裙_聊"
        val rows = listOf(
            AiPurifyInput(1, "调查员一看都得惊呼高${prefixCode}端局。"),
            AiPurifyInput(2, "希笛${suffixCode}相信并不会出太多问题。"),
        )
        val broad = rule("ad", "高${prefixCode}端局", "")
        val plan = AiPurifyEdits.primary(rows, listOf(broad), book)
        assertEquals(listOf(prefixCode, suffixCode), plan.labeledBookCodes.map { it.old })
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book).groupBy { it.id }
        assertEquals("调查员一看都得惊呼高端局。", AiPurifyEdits.apply(rows[0].input, edits[1].orEmpty()))
        assertEquals("希笛相信并不会出太多问题。", AiPurifyEdits.apply(rows[1].input, edits[2].orEmpty()))
        assertTrue(book.confirmLabeledNumbers(rows[0].copy(input = rows[0].input.replace('珊', '旗'))).isEmpty())
        assertEquals(prefixCode.drop(1), book.confirmLabeledNumbers(
            rows[0].copy(input = "高${prefixCode}\u0060端局。"),
        ).single().old)
    }

    @Test
    fun removingAnIsolatedGroupSignatureKeepsSilentDialogue() {
        val input = AiPurifyInput(1, "“（七）令拔7五丝琉爸-旗⑺/帬……”")
        val broad = rule("ad", input.input, "")
        assertEquals("“……”", clean(input, listOf(broad), listOf(broad)))
        val prose = AiPurifyInput(1, "“（七）三月五日在⑺号群……”")
        assertEquals(prose.input, clean(prose, emptyList(), emptyList()))
    }

    @Test
    fun preservesTheExceptClauseWhenBothModelPassesIncludeItInTheWatermark() {
        val code = "朳⑤@期÷珋＜〉６〉￠叁思四∶陑月＾？妃(群∥＄："
        val row = AiPurifyInput(1, "“除${code}了我，还有谁胆子这么大？”")
        val broad = rule("ad", code + "了我", "")
        assertEquals("“除了我，还有谁胆子这么大？”", clean(row, listOf(broad), listOf(broad)))
        val prose = AiPurifyInput(1, "“除了我，还有三人提起群∥＄：了你交的报名费。”")
        assertEquals(prose.input, clean(prose, emptyList(), emptyList()))
    }

    @Test
    fun removesMarkedReleaseSignatureAndKeepsTheEntireSurroundingDialogue() {
        val cases = listOf(
            "“你握着我的灵-梦(\\首.发手做什么？”" to "“你握着我的手做什么？”",
            "“请等一下！”灵(!梦!首^发" to "“请等一下！”",
            "《灵梦》首发时很受欢迎。" to "《灵梦》首发时很受欢迎。",
            "她叫灵梦（首发版的插图上也写着自己的名字）。" to "她叫灵梦（首发版的插图上也写着自己的名字）。",
        )
        for ((original, expected) in cases) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
    }

    @Test
    fun mendsOnlyCorroboratedWordingAndPreservesWordsWithValidUses() {
        val cases = listOf(
            "“菩萨，你也燕国地图也太短了。”" to "“菩萨，你这燕国地图也太短了。”",
            "如果推迟动手，结果可能甚至更遭。" to "如果推迟动手，结果可能甚至更糟。",
            "那次意外给他留下心里阴影。" to "那次意外给他留下心理阴影。",
            "微光令让他感到安定，可以听到到周围的声响。" to "微光令他感到安定，可以听到周围的声响。",
            "进度条已经拉满％。" to "进度条已经拉满。",
            "她有些雀雀欲试，但只能磕磕盼盼地走向前台。" to "她有些跃跃欲试，但只能磕磕绊绊地走向前台。",
            "巨龙不也被逼的在山谷里绝迹了吗。" to "巨龙不也被逼得在山谷里绝迹了吗。",
            "等她的脑子转过来圈，魔法已经生效了。" to "等她的脑子转过来，魔法已经生效了。",
            "你也知道，这份地图也太短了。" to "你也知道，这份地图也太短了。",
            "他想过心里的阴影会更深，甚至更遭人嫌。" to "他想过心里的阴影会更深，甚至更遭人嫌。",
            "她听到到周围查探的脚步声。音量拉满100％。" to "她听到到周围查探的脚步声。音量拉满100％。",
            "她有望追评见习队员的进度，明年就能跟上。" to "她有望追平见习队员的进度，明年就能跟上。",
            "响亮地敲门声打断了谈话。她抽出来一本书来。" to "响亮的敲门声打断了谈话。她抽出一本书来。",
            "这段经验并不适合与你，只能作为参考。" to "这段经验并不适合你，只能作为参考。",
            "落地既化清烟。桌上留着用一份早饭。" to "落地即化清烟。桌上留着一份早饭。",
            "木屑落地既化青烟，也会软化墙面。" to "木屑落地既化青烟，也会软化墙面。",
            "还留着用一份早餐的钱。" to "还留着用一份早餐的钱。",
            "她磕磕盼盼地回答。在除此之外，还有第三条。" to "她磕磕绊绊地回答。除此之外，还有第三条。",
            "他找了个张干净的床位。就像露过商场一样。" to "他找了个干净的床位。就像路过商场一样。",
            "他找了个张先生的床位。" to "他找了个张先生的床位。",
            "她小得时候就遇上了这桩事，后来来到那件储藏室，仔细找了一番。" to
                "她小的时候就遇上了这桩事，后来来到那间储藏室，仔细找了一番。",
            "拿的是那件储藏室的展品。右边标注「，。」" to "拿的是那件储藏室的展品。右边标注「，。」",
            "“我动不了，。”" to "“我动不了。”",
            "她不敢朝门口哪里看，撒的慌都快被看穿了。" to "她不敢朝门口那里看，撒的谎都快被看穿了。",
            "“大家都是会变得，但是我没想到这么快。”" to "“大家都是会变的，但是我没想到这么快。”",
            "“啪”得溅到身上，晃得她站不稳。" to "“啪”地溅到身上，晃得她站不稳。",
            "从二十年多年前起，他已经等了两年多。" to "从二十多年前起，他已经等了两年多。",
            "又过了几年才见面，那已是二十多年前的事了。" to "又过了几年才见面，那已是二十多年前的事了。",
            "老人脸上有几处老陵人斑。" to "老人脸上有几处老人斑。",
            "他俯下身饶在女孩脖颈上。" to "他俯下身绕在女孩脖颈上。",
            "这事看似不同寻常，但同时因隐藏着这样的商机啊。" to "这事看似不同寻常，但同时隐藏着这样的商机啊。",
            "以往让她感到寂寞的夜晚，进来突然安静了。" to "以往让她感到寂寞的夜晚，近来突然安静了。",
            "他被晒的没精神。孩子贴上后却没有送开，反而蹭了蹭。" to
                "他被晒得没精神。孩子贴上后却没有松开，反而蹭了蹭。",
            "广场旁有一座同体透明的建筑。" to "广场旁有一座通体透明的建筑。",
            "前者只敲一下，后者根本不巧。" to "前者只敲一下，后者根本不敲。",
        )
        for ((original, expected) in cases) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
        val input = AiPurifyInput(1, cases.first().first)
        val draft = rule("typo", "燕国地图也太短了", "这燕国地图也太短了")
        val narrowed = rule("typo", "你也燕", "你这燕")
        assertEquals(cases.first().second, clean(input, listOf(draft), listOf(narrowed)))
    }

    @Test
    fun keepsValidWordingWhenBothPassesSuggestChangingItsStyle() {
        val input = AiPurifyInput(1, "保卫局餐厅里，他叹口气说还不如橘子里健康，坐在床首摆出一副精英的派式。")
        val substitutions = listOf(rule("typo", "橘子里健康", "橘子健康"), rule("typo", "床首", "床头"), rule("typo", "派式", "派势"))
        assertEquals(input.input, clean(input, substitutions, substitutions))
    }

    @Test
    fun preservesReadableOriginalWordingEvenWhenBothPassesSuggestARewrite() {
        val cases = listOf(
            Triple("他有些麻瓜的挠了挠头。", "麻瓜", "发麻"),
            Triple("她抬手正放在玻璃瓶上。", "正放在", "平放在"),
            Triple("他们从分开后火热度上升的状态恢复了。", "火热度", "热度"),
            Triple("傍晚天空中彩霞漫天，照印在山林之中。", "照印", "照映"),
            Triple("我在阿马逊上买的东西刚到。", "阿马逊", "亚马逊"),
            Triple("她有添加百合铃，百合铃答应帮忙。", "添加百合铃", "天使百合铃"),
            Triple("回家调整家具位置，意外得费时间。", "意外得费时间", "意外地费时间"),
        )
        for ((text, old, new) in cases) {
            val suggestion = rule("typo", old, new)
            assertEquals(text, clean(AiPurifyInput(1, text), listOf(suggestion), listOf(suggestion)))
        }
        val text = "他说需要沾人灵魂就馒头吃下去才醒。"
        val draft = rule("typo", "沾人灵魂就馒头", "蘸人灵魂蘸馒头")
        val result = clean(AiPurifyInput(1, text), listOf(draft), listOf(draft))
        assertTrue(result in setOf(text, "他说需要蘸人灵魂就馒头吃下去才醒。"))
    }

    @Test
    fun removesIntrusionsFromAnEnumerationAndRestrictionWithoutChangingEitherMeaning() {
        val corrupted = "他说：“一个两六个，抢徒弟都三只敢偷偷摸摸。”"
        val ordinary = "他说：“一个两三个，抢徒弟都只敢偷偷摸摸。”"
        assertEquals("他说：“一个两个，抢徒弟都只敢偷偷摸摸。”",
            clean(AiPurifyInput(1, corrupted), emptyList(), emptyList()))
        assertEquals(ordinary, clean(AiPurifyInput(1, ordinary), emptyList(), emptyList()))
    }

    @Test
    fun resolvesTheSubjectBeforeALeaningActionWithoutChangingAnAdverb() {
        val rows = listOf(
            AiPurifyInput(1, "索菲点点头，跟着她们上楼。"),
            AiPurifyInput(2, "灯在楼上问索菲酱要不要帮忙。"),
            AiPurifyInput(3, "索菲地倚着灯的肩膀。"),
            AiPurifyInput(4, "她很自然地倚着灯的肩膀。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).groupBy { it.id }
        assertEquals(listOf(rows[0].input, rows[1].input, "索菲倚着灯的肩膀。", rows[3].input),
            rows.map { AiPurifyEdits.apply(it.input, edits[it.id].orEmpty()) })
    }

    @Test
    fun restoresANameOnlyWhenTheAdjacentNarrationIdentifiesTheRoomOwner() {
        val rows = listOf(
            AiPurifyInput(1, "镜头回到夏知君明的房间里。"),
            AiPurifyInput(2, "青心正打算从他房里离开，夏知明没有挽留。"),
            AiPurifyInput(3, "夏知明把窗户打开。"),
            AiPurifyInput(4, "夏知明听见有人敲门。"),
        )
        fun firstResult(inputs: List<AiPurifyInput>): String? {
            val plan = AiPurifyEdits.primary(inputs, emptyList())
            val edits = AiPurifyEdits.finish(inputs, plan, AiPurifyReviewReply())
            return AiPurifyEdits.apply(inputs.first().input, edits.filter { it.id == 1 })
        }
        assertEquals("镜头回到夏知明的房间里。", firstResult(rows))
        assertEquals(rows.first().input, firstResult(rows + AiPurifyInput(5, "夏知君明另有事要办。")))
        val unrelated = rows.map { if (it.id == 2) it.copy(input = "青心望着夏知明走远了。") else it }
        assertEquals(rows.first().input, firstResult(unrelated))
    }

    @Test
    fun repairsProvenWordShapesAndKeepsValidTemporalPhrases() {
        val rows = listOf(
            AiPurifyInput(1, "门外响了两声，她当既探头：“谁啊？”"),
            AiPurifyInput(2, "为了这样的不重蹈这样的覆辙，他们改了计划。"),
            AiPurifyInput(3, "他却躲在休息时偷偷吃零食。"),
            AiPurifyInput(4, "这是营地临时腾出来的休息室。"),
            AiPurifyInput(5, "大家只在休息时偷偷吃零食。"),
            AiPurifyInput(6, "他当既不想走也不想留下的人是异类。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).groupBy { it.id }
        assertEquals(listOf(
            "门外响了两声，她当即探头：“谁啊？”", "为了不重蹈这样的覆辙，他们改了计划。",
            "他却躲在休息室偷偷吃零食。", rows[3].input, rows[4].input, rows[5].input,
        ), rows.map { AiPurifyEdits.apply(it.input, edits[it.id].orEmpty()) })
    }

    @Test
    fun removesAUniqueScatteredBookNumberWhileRetainingOrdinaryCounts() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n小说群：857663442【群内少广告】\n正文",
        ))
        val row = AiPurifyInput(1, "黑风山与观八音禅院五的故事有了一七个新六的开六始，孙悟三空与唐三四藏也再次踏四上了二西行路。")
        val plan = AiPurifyEdits.primary(listOf(row), emptyList(), book)
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), book)
        assertEquals("黑风山与观音禅院的故事有了一个新的开始，孙悟空与唐三藏也再次踏上了西行路。",
            AiPurifyEdits.apply(row.input, edits))

        val ambiguous = row.copy(input = row.input.replace("山与观", "山八与观"))
        assertTrue(book.confirmPlainScatteredNumber(ambiguous) { true }.isEmpty())
        val ordinaryCounts = row.copy(input = "有八个人和五只船，七条路、六位客人、六根木棍、三朵花、四把钥匙、四个月和二斤果子。")
        assertTrue(book.confirmPlainScatteredNumber(ordinaryCounts) { true }.isEmpty())
        assertTrue(book.confirmPlainScatteredNumber(row.copy(wholeParagraph = false)) { true }.isEmpty())
        assertTrue(book.confirmPlainScatteredNumber(row.copy(input = row.input.replace("踏四", "踏五"))) { true }.isEmpty())
    }

    @Test
    fun removesTheEntireEncodedBookNumberOnEitherSideOfTheDistributorStamp() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n小说群：120320748\n小说群：830907958\n正文",
        ))
        val examples = listOf(
            "希笛想起来一些引（二）玲衫鸸⊙起罒吧玲梦事情。" to "希笛想起来一些事情。",
            "“大概没事，只是被气到了。”灵梦八III球揪零齐鸠邬VIII" to "“大概没事，只是被气到了。”",
            "灵梦120320748是登记号。" to "灵梦120320748是登记号。",
        )
        for ((text, expected) in examples) {
            val row = AiPurifyInput(1, text)
            val rows = listOf(row)
            val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList(), book), AiPurifyReviewReply(), book)
            assertEquals(expected, AiPurifyEdits.apply(text, edits))
        }
        val ambiguous = AiPurifyInput(1, "引（二）玲衫鸸⊙起罒吧玲梦八III球揪零齐鸠邬VIII")
        assertTrue(book.confirmStampedNumbers(ambiguous, Regex("玲梦")).isEmpty())
    }

    @Test
    fun confirmsBookNumbersWithUntypedRepliesAndKeepsTheirSurroundings() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n小说群：602234884\n小说群：120320748\n小说群：208509369\n正文",
        ))
        val prefix = "群撩轳 淋 迩倭 傘咝⒏紦丝"
        val suffix = "亦栮龄珊<&弍另qi师拔磷梦"
        val inline = "侕龄疤五ling揪叄榴蹴靈夢"
        val rows = listOf(
            AiPurifyInput(1, prefix + "　　都穿泳衣了。"),
            AiPurifyInput(2, "“原来是论坛啊。”" + suffix),
            AiPurifyInput(3, "“倒是你，" + inline + "和小邪神相处一定很辛苦吧？”"),
        )
        val rules = listOf(
            AiPurifyRuleCandidate(1, null, prefix + "　　", ""),
            AiPurifyRuleCandidate(2, null, suffix, ""),
        )
        val plan = AiPurifyEdits.primary(rows, rules, book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book).groupBy { it.id }
        assertEquals(setOf(prefix, suffix, inline), plan.labeledBookCodes.map { it.old }.toSet())
        assertEquals(listOf("　　都穿泳衣了。", "“原来是论坛啊。”", "“倒是你，和小邪神相处一定很辛苦吧？”"),
            rows.map { AiPurifyEdits.apply(it.input, edits[it.id].orEmpty()) })
        val wrong = rows[1].copy(input = rows[1].input.replace("栮", "叁"))
        assertTrue(book.confirmStampedNumbers(wrong, Regex("磷梦")).isEmpty())
    }

    @Test
    fun exactBookNumberConsumesTheWholeMaskedTransferGroupLabel() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n小说群：1007691436【群内少广告】\n正文",
        ))
        val watermark = "中轉⊥'QUＮ：yi另0７liu【揪⑴寺san六"
        val row = AiPurifyInput(1, "他摇头：“不去了" + watermark + "！不去了！”")
        val plan = AiPurifyEdits.primary(listOf(row), emptyList(), book)
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), book)
        assertEquals(listOf(watermark), plan.labeledBookCodes.map { it.old })
        assertEquals("他摇头：“不去了！不去了！”", AiPurifyEdits.apply(row.input, edits))
        val normal = "我们在中转群集合，等下一班车。"
        assertTrue(book.confirmLabeledNumbers(AiPurifyInput(1, normal)).isEmpty())
    }

    @Test
    fun groupAndDistributorMarkersAreProvenByTheCompleteNumber() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n小说群：208509369\n小说群：602234884\n正文",
        ))
        val marked = "箘⑵林（八）物令（九）叁⒍镹"
        val distributor = "翏另侕栮傘肆把捌-⑷玲*梦"
        val rows = listOf(
            AiPurifyInput(1, "她躲进了箱子，" + marked + "不知道什么时候会出来。"),
            AiPurifyInput(2, "水渗进" + distributor + "名为榻榻米的寝具中。"),
            AiPurifyInput(3, "她说：“箘，是一种植物。”"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList(), book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book).groupBy { it.id }
        assertEquals(setOf(marked, distributor), plan.labeledBookCodes.map { it.old }.toSet())
        assertEquals(listOf("她躲进了箱子，不知道什么时候会出来。", "水渗进名为榻榻米的寝具中。", rows[2].input),
            rows.map { AiPurifyEdits.apply(it.input, edits[it.id].orEmpty()) })
    }

    @Test
    fun removesOnlyAnAttestedSpacedDistributorStampAndItsNumber() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n小说群：290538713\n正文",
        ))
        val stamp = "玲 梦尔jiu零\"舞伞吧（)七）艺〃|伞"
        val rows = listOf(
            AiPurifyInput(1, "　　不，不只是那么简单啊" + stamp + "。"),
            AiPurifyInput(2, "玲 梦正要去和朋友们喝茶。"),
            AiPurifyInput(3, "玲 梦\"尔jiu零\"舞伞吧（)七）艺〃|伞。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList(), book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book).groupBy { it.id }
        assertEquals(listOf(stamp), plan.labeledBookCodes.map { it.old })
        assertEquals(listOf("　　不，不只是那么简单啊。", rows[1].input, rows[2].input),
            rows.map { AiPurifyEdits.apply(it.input, edits[it.id].orEmpty()) })
    }

    @Test
    fun repairsUnambiguousClauseErrorsAndKeepsDialogueStutter() {
        val cases = listOf(
            "“哟西，感觉了良好，出门了。”" to "“哟西，感觉良好，出门了。”",
            "“我我才不会坐视不理！。”" to "“我我才不会坐视不理！”",
            "她从长短不齐地头发来判断。" to "她从长短不齐的头发来判断。",
            "鞠起一把扑在脸上，把脸埋进水池里。" to "掬起一把扑在脸上，把脸埋进水池里。",
            "她重复了那句‘好！’。" to "她重复了那句‘好！’。",
            "“我我说过，你能听见吗？！”" to "“我我说过，你能听见吗？！”",
            "她感觉了很久才分辨出方向。" to "她感觉了很久才分辨出方向。",
        )
        for ((source, expected) in cases) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun preservesModalWordsAndExistingDescriptionsInReviewedEdits() {
        val examples = listOf(
            "和她交流时，与孩子们要有灵活的脑筋。" to rule("typo", "要有灵活", "有灵活"),
            "鱼肉逐渐松软，表壳又脆了几分。" to rule("typo", "表壳", "外壳"),
            "记录了许多设想，许多未能付诸实践。" to rule("typo", "许多未能", "许多都未能"),
            "鞋子稍小，其他陪衬的大小都很合适。" to rule("typo", "陪衬的大小", "搭配的大小"),
        )
        for ((source, proposal) in examples) {
            assertEquals(source, clean(AiPurifyInput(1, source), listOf(proposal), listOf(proposal)))
        }
    }

    @Test
    fun corroboratesCorruptedConcessionAndLocationFromIndependentContext() {
        val before = "她往常总要爬到城堡最高处的瞭望台。"
        val repeatedPlace = AiPurifyInput(1, "这次柯蕾娅也是在哪里，揪着藤蔓抽打这边的雪人。", before = before)
        assertEquals("这次柯蕾娅也是在那里，揪着藤蔓抽打这边的雪人。", clean(repeatedPlace, emptyList(), emptyList()))
        assertEquals(repeatedPlace.input, clean(repeatedPlace.copy(before = null), emptyList(), emptyList()))
        val rows = listOf(
            AiPurifyInput(1, "林铃并没有提起这件事。"),
            AiPurifyInput(2, "但林铃爱是愿意帮忙的。"),
            AiPurifyInput(3, "林铃实际上也在考虑这件事。"),
        )
        val edited = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList()), AiPurifyReviewReply())
        assertEquals("但林铃还是愿意帮忙的。", AiPurifyEdits.apply(rows[1].input, edited.filter { it.id == 2 }))
        val otherName = rows + AiPurifyInput(4, "林铃爱是林铃的姐姐。")
        val guarded = AiPurifyEdits.finish(otherName, AiPurifyEdits.primary(otherName, emptyList()), AiPurifyReviewReply())
        assertTrue(guarded.none { it.id == 2 })
    }

    @Test
    fun requestsAndAppliesReviewForAnAnchoredTypoWithAnOmittedType() {
        val row = AiPurifyInput(1, "她开学又被拉去体侧，浑身酸痛。")
        val inputs = listOf(row)
        val draft = AiPurifyHelper.parseRuleOutput("""{"r":[{"i":1,"o":"体侧","n":"体测"}]}""")
        val plan = AiPurifyEdits.primary(inputs, draft)
        val ticket = plan.tickets.single()
        assertEquals(AiPurifyEdit(1, row.input.indexOf("侧"), "侧", "测", "typo"), ticket.edits.single())
        assertTrue(plan.accepted.isEmpty())
        assertTrue(AiPurifyEdits.finish(inputs, plan, AiPurifyReviewReply()).isEmpty())
        val stay = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(ticket.key, "keep")))
        assertTrue(AiPurifyEdits.finish(inputs, plan, stay).isEmpty())
        val agree = AiPurifyReviewDecision(ticket.key, "agree")
        val approved = AiPurifyHelper.coveredReviewDecisions(
            AiPurifyEdits.reviewInputs(inputs, plan), AiPurifyReviewReply(listOf(agree)),
        )
        assertEquals(listOf(agree), approved)
        assertEquals("她开学又被拉去体测，浑身酸痛。", AiPurifyEdits.apply(
            row.input, AiPurifyEdits.finish(inputs, plan, AiPurifyReviewReply(approved)),
        ))
        val ambiguous = listOf(row.copy(input = "体侧有些酸痛，另一边的体侧有擦伤。"))
        val unresolved = AiPurifyEdits.primary(ambiguous, draft)
        assertTrue(unresolved.tickets.single().edits.isEmpty())
        assertTrue(AiPurifyHelper.coveredReviewDecisions(
            AiPurifyEdits.reviewInputs(ambiguous, unresolved), AiPurifyReviewReply(listOf(agree)),
        ).isEmpty())
    }

    @Test
    fun independentlyChecksAReplacementWhenReviewCorrectsAMisquotedAnchor() {
        val row = AiPurifyInput(1, "她拆得很小心，但也不比如此小心，包装相当妥帖。")
        val draft = rule("typo", "他也不比如此小心", "他也不必如此小心")
        val reviewed = rule("typo", "也不比如此小心", "也不必如此小心")
        assertEquals("她拆得很小心，但也不必如此小心，包装相当妥帖。", clean(row, listOf(draft), listOf(reviewed)))
        val genuineComparison = row.copy(input = "她再小心些，也不比这个收拾了许多次的学生小心。")
        assertEquals(genuineComparison.input, clean(genuineComparison, listOf(draft), listOf(reviewed)))
    }

    @Test
    fun retainsAFictionalStoreNameInAnUntypedDraftAndItsLaterApproval() {
        val row = AiPurifyInput(1, "“我在阿玛逊上网购了血包，今天就能送来。”")
        val draft = AiPurifyRuleCandidate(1, null, "阿玛逊", "亚马逊")
        val narrowed = rule("typo", "阿玛逊", "亚马逊")
        assertEquals(row.input, clean(row, listOf(draft), listOf(narrowed)))
    }

    @Test
    fun findsSupportForChapterReviewCorrectionsWithoutChangingAnEstablishedObject() {
        val row = AiPurifyInput(1, "想着他调转拐杖，慢慢往那片区域落下。")
        val other = AiPurifyInput(2, "芙兰召出扫帚，自顾自飞走。")
        assertTrue(!AiPurifyEdits.permitsDiscoveredReviewPatch(row, rule("typo", "拐杖", "扫帚"), listOf(row, other)))
        val interrupted = AiPurifyInput(1, "妖魔挥起宝杖，喝道：“修走！留下吃食！”")
        val spelling = rule("typo", "修走", "休走")
        assertTrue(AiPurifyEdits.permitsDiscoveredReviewPatch(interrupted, spelling, listOf(interrupted)))
        assertEquals("妖魔挥起宝杖，喝道：“休走！留下吃食！”", clean(interrupted, emptyList(), emptyList()))
    }

    @Test
    fun keepsUncertainWordingAvailableForComparisonEvenIfTheLocalCheckWouldDeclineIt() {
        val rows = listOf(
            AiPurifyInput(1, "她侧着贴在那双嘴唇上。"),
            AiPurifyInput(2, "小镇的路灯十分洗漱，四周都很昏暗。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList()).copy(reviewIds = setOf(1, 2))
        val reviews = AiPurifyReviewReply(additional = listOf(
            AiPurifyRuleCandidate(1, "typo", "侧着贴在", "侧脸贴在"),
            AiPurifyRuleCandidate(2, "typo", "洗漱", "稀疏"),
        ))
        val checks = mutableListOf<AiPurifyWordingCheck>()
        val proven = AiPurifyEdits.finish(rows, plan, reviews, wordingChecks = checks)
        assertTrue(proven.isEmpty())
        assertEquals(listOf("脸", "稀疏"), checks.map { it.edit.new })
        assertEquals(listOf(false, true), checks.map { it.requiresHomophone })
        val accepted = AiPurifyEdits.mergeWordingChecks(rows, proven, listOf(checks.last().edit))
        assertEquals("小镇的路灯十分稀疏，四周都很昏暗。", AiPurifyEdits.apply(rows.last().input, accepted))
    }

    @Test
    fun resolvesContextualTyposWithoutAskingTheModelToRepeatTheEvidence() {
        val rows = listOf(
            AiPurifyInput(1, "“之前我们的说的什么？”"),
            AiPurifyInput(2, "玛尔并不像她的学生，不，或者说她的学生不想她，爱开玩笑。"),
            AiPurifyInput(3, "她不想像那个同学学习。"),
            AiPurifyInput(4, "“那要不要向姐姐学习下？”"),
            AiPurifyInput(5, "他书房放得第一版《星海》，已经被翻破了。"),
            AiPurifyInput(6, "她想像那个同学学习游泳那样，每天早起两小时。"),
            AiPurifyInput(7, "“都说不了不准擅自离开。”"),
            AiPurifyInput(8, "“已经说了不准擅自离开。”"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals(listOf(
            "“之前我们说的什么？”",
            "玛尔并不像她的学生，不，或者说她的学生不像她，爱开玩笑。",
            "她不想向那个同学学习。",
            rows[3].input,
            "他书房放的第一版《星海》，已经被翻破了。",
            rows[5].input,
            "“都说了不准擅自离开。”",
            rows[7].input,
        ), rows.map { AiPurifyEdits.apply(it.input, edits.filter { edit -> edit.id == it.id }) })
    }

    @Test
    fun preservesTheFullNameWhenRepeatedProseConfirmsTheBoundariesOfAnEmbeddedCode() {
        val code = "祁亻尔（三,）(林泗久*霓厁丝M踆"
        val rows = listOf(
            AiPurifyInput(1, "爱蜜莉雅喝完了茶。"),
            AiPurifyInput(2, "她把书交给了爱蜜莉雅。"),
            AiPurifyInput(3, "门外来人是魔女爱${code}蜜莉雅。"),
        )
        val draft = AiPurifyRuleCandidate(3, "noise", "爱${code}蜜莉雅", "爱蜜莉雅")
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        val ticket = plan.tickets.singleOrNull { it.rowId == 3 }
        val review = AiPurifyReviewReply(decisions = listOfNotNull(ticket?.let {
            AiPurifyReviewDecision(it.key, "keep")
        }))
        val edits = AiPurifyEdits.finish(rows, plan, review)
        assertEquals("门外来人是魔女爱蜜莉雅。", AiPurifyEdits.apply(rows.last().input, edits))
    }

    @Test
    fun preservesAComparisonChainAndReduplicatedAdjectivesAroundPromotions() {
        val comparison = AiPurifyInput(1, "事实说明6>18>33，这个结果和预期相反。")
        val falseDeletion = rule("noise", "6", "")
        assertEquals(comparison.input, clean(comparison, listOf(falseDeletion), listOf(falseDeletion)))
        val precision = AiPurifyInput(1, "制作了能精确到1的检测装置，随后开始测试。")
        val proposedNumber = rule("noise", "1", "")
        assertEquals(precision.input, clean(precision, listOf(proposedNumber), listOf(proposedNumber)))
        val score = AiPurifyInput(1, "是100分吗？不，被遮住的边角写不下两个零，也就是说，10分？")
        val falseScore = listOf(rule("noise", "100分", "10分"), rule("noise", "两个零", "两个"))
        assertEquals(score.input, clean(score, falseScore, falseScore))

        val code = "峮伊爾铃*〬彡爾陵奇俬V〱II「*|I"
        val prose = AiPurifyInput(1, "他感到小小${code}的幸福在胸口升起。")
        val draft = rule("ad", "小$code", "")
        assertEquals("他感到小小的幸福在胸口升起。", clean(prose, listOf(draft), emptyList()))
    }

    @Test
    fun clearsAGroupMarkerSplitByADecorativeQuote() {
        val code = "仪ling1VIIIV洽IX（四）（九）拔QU『N"
        val input = AiPurifyInput(1, "幸叔${code}已经离开。")
        val suggestion = rule("noise", "幸叔${code}已经", "幸叔已经")
        assertEquals("幸叔已经离开。", clean(input, listOf(suggestion), listOf(suggestion)))
    }

    @Test
    fun clearsVerifiedParagraphPrefixesWithoutConsumingIndentation() {
        val dialog = "　“价格已经定下来了。”"
        val narrative = "　　试过几次，终于找到合适的办法。"
        val transition = "　不过她仍然照计划继续。"
        val prose = "他看着正在哭泣的人，只觉得头大。"
        val rows = listOf(
            AiPurifyInput(1, "麇硫巴⒐邬虾球罒陵呜$dialog"),
            AiPurifyInput(2, "1亻尔另⑶弍』零器罒（八）靈梦$narrative"),
            AiPurifyInput(3, "m灵盟qi冷b〯awu私K轳芭鳍祁$transition"),
            AiPurifyInput(4, "他看着正在哭泣的人，（二）铃ba（五）零咎`傘琉久君羊只觉得头大。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals(listOf(dialog, narrative, transition, prose), rows.map { row ->
            AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id })
        })
    }

    @Test
    fun decodesAdditionalAliasesOnlyInsideTheCompleteBookNumber() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：294043564\n正文",
        ))
        val marks = listOf("⑵", "⑨", "４", "邻", "四", "㈢", "舞", "浏", "④")
        val rows = marks.mapIndexed { index, mark -> AiPurifyInput(index + 1, mark + "“就在这里。”") }
        val edits = book.confirmParagraphPrefixes(rows) { _, _ -> true }
        assertEquals(marks, edits.map { it.old })
        assertTrue(book.confirmParagraphPrefixes(rows.dropLast(1)) { _, _ -> true }.isEmpty())
        val suffixes = listOf("貳", "⑼", "⒋", "０", "缌", "参", "旿", "柳", "⑷")
        val paragraphs = suffixes.mapIndexed { index, mark -> AiPurifyInput(index + 1, "“就在这里。”$mark") }
        assertEquals(suffixes, book.confirmParagraphSuffixes(paragraphs) { _, _ -> true }.map { it.old })
    }

    @Test
    fun completesSignedPromotionsThatTheDraftTrimsAtEitherEdge() {
        val left = "领〰梦异⑵〠邻〱删⑵陵霓 私⒏"
        val right = "eer〙⑼令V衫玐⑺　疑伞灵猛"
        val first = AiPurifyInput(1, "那个披着长袍${left}的人走进门。")
        val second = AiPurifyInput(1, "果然是姚老师${right}啊。")
        val study = AiPurifyInput(1, "还是回头自己研裠屋yi漆（八）VIII玲妻琉伊究吧。")
        assertEquals("那个披着长袍的人走进门。", clean(first,
            listOf(rule("noise", "${left}的人", "领的人")), emptyList()))
        assertEquals("果然是姚老师啊。", clean(second,
            listOf(rule("noise", "姚老师${right}啊", "姚老师猛啊")), emptyList()))
        assertEquals("还是回头自己研究吧。", clean(study,
            listOf(rule("ad", "裠屋yi漆（八）VIII玲妻琉伊究", "")), emptyList()))
    }

    @Test
    fun clearsCodesInAChapterHeadingAndBesideASectionDivider() {
        val rows = listOf(
            AiPurifyInput(1, "第一六零章：牵手手〄麇栮龄吧⑸磷⒐」厁瘤玖牵手牵手"),
            AiPurifyInput(2, "仨……"),
            AiPurifyInput(3, "㈢——————————"),
            AiPurifyInput(4, "琳与此同时，温泉边。"),
            AiPurifyInput(5, "呜他转头看向山门。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        val result = rows.map { row -> AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }) }
        assertEquals("第一六零章：牵手手牵手牵手", result.first())
        assertEquals("与此同时，温泉边。", result[3])
    }

    @Test
    fun preservesTheAuthorsRedactionAndTheModalityOfAnExistingStatement() {
        val name = AiPurifyInput(1, "这里打码，是艾■小姐。")
        val redaction = rule("noise", "■", "")
        assertEquals(name.input, clean(name, listOf(redaction), listOf(redaction)))
        val action = AiPurifyInput(1, "稍微努力就获得幸福的人，也能享受努力的过程。")
        val addedModal = rule("typo", "就获得", "就能获得")
        assertEquals(action.input, clean(action, emptyList(), listOf(addedModal)))
        val material = AiPurifyInput(1, "小妹，你说这鲛人纱比天衣好在哪里？", before = "“此布名鲛绡。”")
        val formalName = rule("typo", "鲛人纱", "鲛绡纱")
        assertEquals(material.input, clean(material, listOf(formalName), listOf(formalName)))
    }

    @Test
    fun repairsAnInvertedOpeningBeforeAnAttributedReply() {
        val prior = "“你这纸伞如何挡得住狂风暴雨。”"
        val row = AiPurifyInput(1, "”挡得住的。”小青心摇了摇头，转过柜台拉开店门。", before = prior)
        assertEquals("“挡得住的。”小青心摇了摇头，转过柜台拉开店门。", clean(row, emptyList(), emptyList()))
        val afterUnclosedSpeech = row.copy(before = "“我告诉你一件事。")
        assertEquals(afterUnclosedSpeech.input, clean(afterUnclosedSpeech, emptyList(), emptyList()))
    }

    @Test
    fun keepsTheQuotationClosingAfterRemovingTheCodeInsideTheDialogue() {
        val prefix = "“至于如何成名——"
        val code = "ＳOｕｓＵo:异←林鈴∴”⑺珋⊙jiu℃壹“⒋三★〔蕗"
        val row = AiPurifyInput(1, prefix + code + '”')
        val proposal = rule("noise", code + '”', "")
        assertEquals(prefix + '”', clean(row, listOf(proposal), listOf(proposal)))
    }

    @Test
    fun usesSeparateOccurrencesToRestoreTheObserverNameInACorruptedPhrase() {
        val row = AiPurifyInput(3, "在青榴心有些_莫另名尔的目光中尔，夏知明和豹芭威风站了起来。")
        val surrounding = listOf(AiPurifyInput(1, "青心给豹威风斟了酒。"), AiPurifyInput(2, "青心看看身旁的豹威风。"),
            row, AiPurifyInput(4, "豹威风与夏知明一同看向青心。"))
        val draft = listOf(AiPurifyRuleCandidate(3, "noise", "豹芭威风", "豹威风"))
        val edits = AiPurifyEdits.finish(surrounding, AiPurifyEdits.primary(surrounding, draft), AiPurifyReviewReply())
        assertEquals("在青心有些莫名的目光中，夏知明和豹威风站了起来。", AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }))
        val separateName = surrounding + AiPurifyInput(5, "她问起青榴心和青心的近况。")
        val protected = AiPurifyEdits.finish(separateName, AiPurifyEdits.primary(separateName, draft), AiPurifyReviewReply())
        assertEquals("在青榴心有些莫名的目光中，夏知明和豹威风站了起来。", AiPurifyEdits.apply(row.input, protected.filter { it.id == row.id }))
    }

    @Test
    fun acceptsLocallyProvenAdditionalReplacementsAndKeepsMeaningfulNegation() {
        val cases = listOf(
            Triple("他不能让她一个人，也跟这样一块去了。", rule("typo", "这样", "着"), "他不能让她一个人，也跟着一块去了。"),
            Triple("颜色不花哨两眼，却很耐看。", rule("typo", "不花哨两眼", "不花哨亮眼"), "颜色不花哨亮眼，却很耐看。"),
            Triple("没有那么多不布料的阻隔。", rule("typo", "不", ""), "没有那么多布料的阻隔。"),
            Triple("她不喜欢布料的阻隔。", rule("typo", "不", ""), "她不喜欢布料的阻隔。"),
        )
        for ((source, proposed, expected) in cases) {
            val rows = listOf(AiPurifyInput(1, source))
            val plan = AiPurifyEdits.primary(rows, emptyList()).copy(reviewIds = setOf(1))
            val reply = AiPurifyReviewReply(additional = listOf(proposed))
            assertEquals(expected, AiPurifyEdits.apply(source, AiPurifyEdits.finish(rows, plan, reply)))
        }
    }

    @Test
    fun joinsAnObfuscatedSearchLabelToItsCodeWithoutRemovingAPlainSearchInstruction() {
        val code = "⒉←＄九〃%司晽寺⒊⑤\$〖六[ˉ4"
        val row = AiPurifyInput(1, "更不会特意搞${code}搜索*>:定风丹这种东西。")
        val rule = rule("noise", code, "")
        assertEquals("更不会特意搞定风丹这种东西。", clean(row, listOf(rule), listOf(rule)))
        val original = "请搜索：定风丹的介绍。"
        assertEquals(original, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
    }

    @Test
    fun confirmsAMaskedGroupPayloadWithNumericCharactersOnly() {
        val group = "衣灵仪琦斯〩吾九丝鸠疤裙聊"
        val row = AiPurifyInput(1, "——她这么和弟子说的$group。")
        val draft = rule("noise", group, "")
        assertEquals("——她这么和弟子说的。", clean(row, listOf(draft), listOf(draft)))
        val ordinary = AiPurifyInput(1, "她提到大家讨论进度的群聊。")
        val conversation = rule("noise", "大家讨论进度的群聊", "")
        assertEquals(ordinary.input, clean(ordinary, listOf(conversation), listOf(conversation)))
    }

    @Test
    fun recoversSeparatorsWithinAConfirmedNumberAtTheEndOfAParagraph() {
        val edition = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n小说群：857663442\n小说群：1007691436\n正文",
        ))
        val rows = listOf(
            Triple("夏知⒏明笑了５一下:“㈦那我和6刚刚的6他有什么叁区别？”si±~④。⒉＠♂",
                listOf("⒏", "５", "㈦", "6", "6", "叁", "si", "④", "⒉＠♂"),
                "夏知明笑了一下:“那我和刚刚的他有什么区别？”"),
            Triple("殿中yi，菩萨零一眼认出０了金蝉子⒎，见他这副样6子便满意点⒐头，㈠∞#si“○san\"．⑥′\$",
                listOf("yi", "零", "０", "⒎", "6", "⒐", "㈠∞#si", "○san\"．⑥′\$"),
                "殿中，菩萨一眼认出了金蝉子，见他这副样子便满意点头，"),
        )
        for ((raw, fragments, expected) in rows) {
            val row = AiPurifyInput(1, raw)
            var cursor = 0
            val accepted = fragments.map { fragment ->
                val start = raw.indexOf(fragment, cursor)
                check(start >= 0)
                cursor = start + fragment.length
                AiPurifyEdit(1, start, fragment, "", "noise")
            }
            val extra = edition.recoverScatteredNumbers(row, accepted) { true }
            assertEquals(expected, AiPurifyEdits.apply(raw, accepted + extra))
            val attachment = "${raw}后面接着正文。"
            assertTrue(edition.recoverScatteredNumbers(row.copy(input = attachment), accepted) { true }.isEmpty())
        }
    }

    @Test
    fun separatesEstablishedQuantitiesFromAttestedInterleavedDigits() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n小说群：948243305\n正文",
        ))
        val row = AiPurifyInput(1, "“俺九老孙全记着，⑷等俺出八来，定要er杀他４个天翻3地覆⑶！！！”０÷五∠♀")
        val count = AiPurifyInput(2, "他们需要击倒４个守卫，闹个天翻地覆。")
        val years = AiPurifyInput(3, "这将⑸近十年的求仙路仍要继续。")
        val rule = AiPurifyRuleCandidate(3, "noise", "将⑸近十年的求仙路", "将近年的求仙路")
        val dirty = "俺九老孙全记着，⑷等俺出八来，定要er杀他４个天翻3地覆⑶！！！”０÷五∠♀"
        val corrected = "俺老孙全记着，等俺出来，定要杀他个天翻地覆！！！"
        val inputs = listOf(row, count, years)
        val plan = AiPurifyEdits.primary(inputs, listOf(rule, AiPurifyRuleCandidate(1, "noise", dirty, corrected)), book)
        val reviewed = listOf("九", "⑷", "八", "er", "４", "3", "⑶", "０÷五∠♀").map {
            AiPurifyRuleCandidate(1, "noise", it, "")
        }
        val tickets = AiPurifyReviewReply(plan.tickets.map {
            if (it.rowId == 1) AiPurifyReviewDecision(it.key, "narrow", reviewed)
            else AiPurifyReviewDecision(it.key, "agree")
        })
        val edits = AiPurifyEdits.finish(inputs, plan, tickets, book).groupBy { it.id }
        assertEquals("“俺老孙全记着，等俺出来，定要杀他个天翻地覆！！！”", AiPurifyEdits.apply(row.input, edits[1].orEmpty()))
        assertEquals(count.input, AiPurifyEdits.apply(count.input, edits[2].orEmpty()))
        assertTrue(edits[3].orEmpty().none { '十' in it.old })
    }

    @Test
    fun recognizesAnAttestedGroupCodeAfterAnOpeningQuoteAndKeepsTheOuterQuote() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n小说群：208509369\n正文",
        ))
        val code = "峮②令扒无〇酒鏾熘（九）"
        val quote = AiPurifyInput(1, "“${code}师兄！”")
        val plan = AiPurifyEdits.primary(listOf(quote), emptyList(), book)
        assertEquals(listOf(code), plan.labeledBookCodes.map { it.old })
        val applied = AiPurifyEdits.finish(listOf(quote), plan, AiPurifyReviewReply(), book)
        assertEquals("“师兄！”", AiPurifyEdits.apply(quote.input, applied))
        val legitimate = quote.copy(input = "“这是分组第②、第三组对照数据（九）。”")
        assertTrue(book.confirmLabeledNumbers(legitimate).isEmpty())
    }

    @Test
    fun matchesAnOnlineRosterSpellingOnlyWithBothAnAliasDeclarationAndASeparateAddress() {
        val roster = AiPurifyInput(1, "线上不认识的人有翡翠、黑兔、Summmer。")
        val declaration = AiPurifyInput(2, "论坛里叫夏天（Summer）的回复了。")
        val address = AiPurifyInput(3, "是Summer桑邀请的哦。")
        val twoPeople = roster.copy(input = "线上不认识的人有Summmer、Summer。")
        val deliberate = AiPurifyInput(4, "Summmer是另一位朋友的名字。")
        for ((rows, expected) in listOf(
            listOf(roster, declaration, address) to "线上不认识的人有翡翠、黑兔、Summer。",
            listOf(roster, declaration) to roster.input,
            listOf(roster, declaration, address, deliberate) to roster.input,
            listOf(twoPeople, declaration, address) to twoPeople.input,
        )) {
            val plan = AiPurifyEdits.primary(rows, emptyList())
            val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
            assertEquals(expected, AiPurifyEdits.apply(rows.first().input, edits.filter { it.id == 1 }))
        }
    }

    @Test
    fun repairsTheGesturedRefusalWithEvidenceOnBothSides() {
        val rows = listOf(
            AiPurifyInput(1, "他用眼神示意先去沏茶。"),
            AiPurifyInput(2, "但她坚定地咬了咬头。"),
            AiPurifyInput(3, "可别了，要走你自己走。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val result = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals("但她坚定地摇了摇头。", AiPurifyEdits.apply(rows[1].input, result.filter { it.id == 2 }))
        assertEquals(rows[1].input, clean(rows[1], emptyList(), emptyList()))
    }

    @Test
    fun keepsPairedDialogueBracketsWithinAnEstablishedWatermarkRun() {
        val rows = listOf(
            "⑵他还在想。", "九他抬头望着。", "④“你想去吗？”", "〇菩萨叹息一声。",
            "㈣孙悟空垂首。", "散〖悟空，且去吧。〗", "5猴子答应了。", "粶他接着问。", "娰他终于笑了。",
        ).mapIndexed { index, text -> AiPurifyInput(index + 1, text) }
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals("〖悟空，且去吧。〗", AiPurifyEdits.apply(rows[5].input, edits.filter { it.id == 6 }))
        val heading = AiPurifyInput(1, "一〖先看这里。〗")
        assertEquals(heading.input, clean(heading, emptyList(), emptyList()))
    }

    @Test
    fun removesOrnamentsAtTheEndOfAnAlignedNumberWithoutDeletingAnOrdinaryDivider() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n小说群：1007691436【群内少广告】\n正文",
        ))
        val row = AiPurifyInput(1, "街①上小０贩各〇种叫７卖声，许⑹多年⒐后来１还是４一样。三—㈥≠◆")
        val divider = AiPurifyInput(2, "她转身，留下一句——")
        val rows = listOf(row, divider)
        val plan = AiPurifyEdits.primary(rows, emptyList(), book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book).groupBy { it.id }
        assertEquals("街上小贩各种叫卖声，许多年后来还是一样。", AiPurifyEdits.apply(row.input, edits[1].orEmpty()))
        assertEquals(divider.input, AiPurifyEdits.apply(divider.input, edits[2].orEmpty()))
    }

    @Test
    fun learnsARepeatedNumericWatermarkOnlyFromSeparatedRunsWithForeignFormatting() {
        val header = "每日更新来自小说群\n小说群：857663442【群内少广告】\n"
        val sample = "就⑷扒2四散潵零悟"
        val spellings = listOf(sample, "948243305", "㈨四⒏佴4叁⒊〇㈤")
        val background = "这是原作的一段正文。\n".repeat(28)
        fun edition(forms: List<String>): AiPurifyBookWatermarks = checkNotNull(
            (header + forms.joinToString(background) { form ->
                form.asIterable().joinToString("") { char -> "他接着讲了一句。" + char + "\n" }
            }).reader().buffered().use { AiPurifyBookWatermarks.fromLocalText(it) },
        )
        val rows = sample.mapIndexed { index, suffix -> AiPurifyInput(index + 1, "“接着说。”" + suffix) }
        val book = edition(spellings)
        assertEquals(sample.length, book.confirmParagraphSuffixes(rows) { _, _ -> true }.size)
        assertTrue(edition(spellings.take(2)).confirmParagraphSuffixes(rows) { _, _ -> true }.isEmpty())
        assertTrue(edition(List(3) { sample }).confirmParagraphSuffixes(rows) { _, _ -> true }.isEmpty())
        val selection = rows.map { it.copy(wholeParagraph = false) }
        assertTrue(book.confirmParagraphSuffixes(selection) { _, _ -> true }.isEmpty())
        val plan = AiPurifyEdits.primary(rows, emptyList(), book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book).groupBy { it.id }
        assertEquals(List(sample.length) { "“接着说。”" }, rows.map { AiPurifyEdits.apply(it.input, edits[it.id].orEmpty()) })

        val inline = AiPurifyInput(1, "女孩九肩头，夏四知明八见这家二伙完全四一副沉浸在三贪欲里三的模样，倒是〇懒得等他回答五。")
        val alreadyRemoved = "九八二〇五".map { digit ->
            AiPurifyEdit(1, inline.input.indexOf(digit), digit.toString(), "", "noise")
        }
        val recovered = book.recoverScatteredNumbers(inline, alreadyRemoved) { true }
        assertEquals(listOf("四", "四", "三", "三"), recovered.map { it.old })

        val labeled = AiPurifyInput(1, "忽然有敌军嗖~⌒嗦：玖〈⌒柶哵◆≡贰⌒④潵③０乌来犯。")
        val labeledPlan = AiPurifyEdits.primary(listOf(labeled), emptyList(), book)
        val labeledEdits = AiPurifyEdits.finish(listOf(labeled), labeledPlan, AiPurifyReviewReply(), book)
        assertEquals("忽然有敌军来犯。", AiPurifyEdits.apply(labeled.input, labeledEdits))
        assertTrue(book.confirmLabeledNumbers(labeled.copy(input = labeled.input.replace('柶', '五'))).isEmpty())
    }

    @Test
    fun preservesTheReadersTextAroundReviewedNoise() {
        val face = "*´∀`)´∀`)*´∀`)(u‿u✿)。"
        val thanks = AiPurifyInput(1, "谢谢各位书友$face")
        val deleteFace = rule("noise", face.dropLast(1), "")
        assertEquals(thanks.input, clean(thanks, listOf(deleteFace), listOf(deleteFace)))

        val tail = "１:④ˇ∏3≠］㈥″"
        val speech = AiPurifyInput(1, "他悄声问了一句$tail", after = "“你去过吗？”")
        val deleteTail = rule("noise", tail, "")
        assertEquals("他悄声问了一句:", clean(speech, listOf(deleteTail), listOf(deleteTail)))

        val rows = listOf(
            AiPurifyInput(1, "他听到了耳边的响动，又听到耳边苍月的柔声安慰。"),
            AiPurifyInput(2, "苍月抬起了头。"),
            AiPurifyInput(3, "他走到苍月身边。"),
            AiPurifyInput(4, "“苍月姐姐，回吧。”"),
            AiPurifyInput(5, "最后，四就位长老王热情挽留，她还是起身告辞。"),
        )
        val proposals = listOf(rule("noise", "苍月", "月"), AiPurifyRuleCandidate(5, "noise", "四就位", "就位"))
        val plan = AiPurifyEdits.primary(rows, proposals)
        val reply = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        val edits = AiPurifyEdits.finish(rows, plan, reply).groupBy { it.id }
        assertEquals(rows.first().input, AiPurifyEdits.apply(rows.first().input, edits[1].orEmpty()))
        assertEquals("最后，四位长老王热情挽留，她还是起身告辞。", AiPurifyEdits.apply(rows.last().input, edits[5].orEmpty()))
    }

    @Test
    fun acceptsAReviewedReplacementBesideAnInsertionWhenTheSameNameIsCorroborated() {
        val original = "山河大涯闻言大惊，连忙转头望去。"
        val rows = listOf(
            AiPurifyInput(1, "山河大王却是没发觉。"),
            AiPurifyInput(2, "说罢，山河大王转身欲走。"),
            AiPurifyInput(3, original),
            AiPurifyInput(4, "山河大王哪里敢再说半句。"),
        )
        val insertion = AiPurifyRuleCandidate(3, "typo", "山河大", "山河大王")
        val narrowed = AiPurifyRuleCandidate(3, "typo", "大涯闻言", "大王闻言")
        val plan = AiPurifyEdits.primary(rows, listOf(insertion))
        val draft = plan.tickets.single { it.rowId == 3 && !it.sourceProof }
        val evidence = plan.tickets.single { it.rowId == 3 && it.sourceProof }
        val expected = "山河大王闻言大惊，连忙转头望去。"
        val reviews = listOf(
            listOf(AiPurifyReviewDecision(draft.key, "narrow", listOf(narrowed))),
            listOf(AiPurifyReviewDecision(draft.key, "agree"), AiPurifyReviewDecision(evidence.key, "agree")),
        )
        for (decisions in reviews) {
            val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(decisions)).filter { it.id == 3 }
            assertEquals(expected, AiPurifyEdits.apply(original, edits))
        }
        val withoutReferences = rows.filter { it.id == 3 }
        val fallback = AiPurifyEdits.primary(withoutReferences, listOf(insertion))
        val fallbackTicket = fallback.tickets.single()
        val reply = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(fallbackTicket.key, "narrow", listOf(narrowed))))
        assertEquals(original, AiPurifyEdits.apply(original, AiPurifyEdits.finish(withoutReferences, fallback, reply)))
    }

    @Test
    fun acceptsAReviewedReplacementBeforeAnInsertionWithIndependentNameEvidence() {
        val original = "山河涯王闻言大惊，连忙转头望去。"
        val rows = listOf(
            AiPurifyInput(1, "山河大王却是没发觉。"),
            AiPurifyInput(2, "说罢，山河大王转身欲走。"),
            AiPurifyInput(3, original),
            AiPurifyInput(4, "山河大王哪里敢再说半句。"),
        )
        val insertion = AiPurifyRuleCandidate(3, "typo", "王闻言", "大王闻言")
        val narrowed = AiPurifyRuleCandidate(3, "typo", "河涯", "河大")
        val plan = AiPurifyEdits.primary(rows, listOf(insertion))
        val draft = plan.tickets.single { it.rowId == 3 && !it.sourceProof }
        val proof = plan.tickets.single { it.rowId == 3 && it.sourceProof }
        val decision = AiPurifyReviewDecision(draft.key, "narrow", listOf(narrowed))
        val approved = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(listOf(decision)))
        assertEquals("山河大王闻言大惊，连忙转头望去。", AiPurifyEdits.apply(original, approved.filter { it.id == 3 }))

        val kept = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(listOf(decision, AiPurifyReviewDecision(proof.key, "keep"))))
        assertEquals(original, AiPurifyEdits.apply(original, kept.filter { it.id == 3 }))
    }

    @Test
    fun acceptsSourceVerifiedDeletionWhenReviewCorrectsAMisquotedDraft() {
        val row = AiPurifyInput(1, "女孩抬眼没看到他，只好看在堂中找了个位置坐下。")
        val draft = AiPurifyRuleCandidate(1, null, "只好看在堂中找到了", "只好在堂中找了个")
        val reviewed = rule("typo", "只好看在堂中找了个", "只好在堂中找了个")
        assertEquals("女孩抬眼没看到他，只好在堂中找了个位置坐下。", clean(row, listOf(draft), listOf(reviewed)))

        val reading = AiPurifyInput(1, "女孩抬眼，只好看着门口等他。")
        val misquoted = AiPurifyRuleCandidate(1, null, "只好看着门口等她", "只好着门口等她")
        val changeMeaning = rule("typo", "只好看着门口", "只好着门口")
        assertEquals(reading.input, clean(reading, listOf(misquoted), listOf(changeMeaning)))

        val refusal = AiPurifyInput(1, "她想了一会，还是坚定地咬了咬头。")
        val wrongQuote = AiPurifyRuleCandidate(1, null, "坚决地咬了咬头", "坚决地摇了摇头")
        val correction = rule("typo", "咬了咬头", "摇了摇头")
        assertEquals("她想了一会，还是坚定地摇了摇头。", clean(refusal, listOf(wrongQuote), listOf(correction)))
    }

    @Test
    fun acceptsSmallReviewedCorrectionsWithAnIntactConditionalOrCount() {
        val reply = AiPurifyInput(1, "他出声道：“小若是无地方可去，明日再来。”")
        val prefix = rule("noise", "小若是无地方可去", "若是无地方可去")
        assertEquals("他出声道：“若是无地方可去，明日再来。”", clean(reply, listOf(prefix), listOf(prefix)))

        val rows = listOf(
            AiPurifyInput(1, "他进门就见，l一个又一个人往街上走去。"),
            AiPurifyInput(2, "一⑶群人围着柜台，另有人在往里挤⑹。"),
        )
        val declaration = rule("typo", "，l一个又一个", "，一个又一个")
        val plan = AiPurifyEdits.primary(rows, listOf(declaration))
        val agreement = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        val edits = AiPurifyEdits.finish(rows, plan, agreement).filter { it.id == 1 }
        assertEquals("他进门就见，一个又一个人往街上走去。", AiPurifyEdits.apply(rows.first().input, edits))
    }

    @Test
    fun keepsAddressAndProtectsTheEdgesOfAConfirmedDistributorCode() {
        val address = AiPurifyInput(1, "我还是建议您试试，她想必也能体会你的苦心。")
        val formal = rule("typo", "你的苦心", "您的苦心")
        assertEquals(address.input, clean(address, listOf(formal), listOf(formal)))

        val noise = AiPurifyInput(1, "他看见了最重疑爾霖h⑶v②林qi司VIII灵梦要的那份单据。")
        assertEquals("他看见了最重要的那份单据。", clean(noise, emptyList(), emptyList()))
        val name = AiPurifyInput(1, "灵梦就是这场会谈最重要的客人。")
        assertEquals(name.input, clean(name, emptyList(), emptyList()))

        val negative = AiPurifyInput(1, "但是……不】靈夢七〩玲⒏无四鹨 紦漆棋行。")
        val broad = rule("noise", "不】靈夢七〩玲⒏无四鹨", "")
        assertEquals("但是……不行。", clean(negative, listOf(broad), listOf(broad)))

        val sideEffects = AiPurifyInput(1, "这些副作用几乎可以来忽略不计。")
        val redundant = rule("typo", "可以来忽略不计", "可以忽略不计")
        assertEquals("这些副作用几乎可以忽略不计。", clean(sideEffects, listOf(redundant), listOf(redundant)))
        val location = AiPurifyInput(1, "她心理擦了把汗，故作从容。")
        assertEquals("她心里擦了把汗，故作从容。", clean(location, emptyList(), emptyList()))
    }

    @Test
    fun acceptsReviewedHomophoneGroupCodeBeforeAnIntactReply() {
        val row = AiPurifyInput(1, "“裠瘤玐揪捂吧另事溜五胡说！才没有呢。”")
        val candidate = rule("noise", "裠瘤玐揪捂吧另事溜五", "")
        assertEquals("“胡说！才没有呢。”", clean(row, listOf(candidate), listOf(candidate)))
        assertEquals(row.input, clean(row, emptyList(), emptyList()))

        val shouted = AiPurifyInput(1, "她没忍住叫出来声来。")
        assertEquals("她没忍住叫出声来。", clean(shouted, emptyList(), emptyList()))
    }

    @Test
    fun preservesARequestedObjectThatTheTwoPreviousLinesName() {
        val rows = listOf(
            AiPurifyInput(1, "“刚见面就要茶是不是太失礼了？”"),
            AiPurifyInput(2, "“茶一定很好喝吧？”"),
            AiPurifyInput(3, "她没有问他要都，当时还有好些事没办。"),
        )
        val deletion = AiPurifyRuleCandidate(3, "typo", "没有问他要都", "没有问他要")
        val plan = AiPurifyEdits.primary(rows, listOf(deletion))
        val reply = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        val edits = AiPurifyEdits.finish(rows, plan, reply).filter { it.id == 3 }
        assertEquals("她没有问他要茶，当时还有好些事没办。", AiPurifyEdits.apply(rows.last().input, edits))
    }

    @Test
    fun cleansRecognizableDistributorSignaturesAtTheEdgesOfProse() {
        val prefix = AiPurifyInput(1, "呜（一）（?七）捌覇淋棋溜'仪QUN　　她终于走到了门前。")
        assertEquals("　　她终于走到了门前。", clean(prefix, emptyList(), emptyList()))

        val code = "⑤1祁芭baling崎六易(@LING 梦"
        val row = AiPurifyInput(1, "杏芽${code}扬了扬眉毛。")
        val first = rule("noise", "杏芽${code}扬了扬眉毛", "杏芽扬了扬眉毛")
        val damagedReview = rule("noise", code, "杏芽")
        assertEquals("杏芽扬了扬眉毛。", clean(row, listOf(first), listOf(damagedReview)))
    }

    @Test
    fun removesRepeatedTimeAndMotionParticlesOnlyWhenTheyRepeatTheSameRole() {
        val examples = listOf(
            "三十分钟后后释放积累的法力。" to "三十分钟后释放积累的法力。",
            "她还有了一一起旅行的人。" to "她还有了一起旅行的人。",
            "三十分钟后后续安排可以继续。" to "三十分钟后后续安排可以继续。",
            "她用奇怪的强调念叨着。" to "她用奇怪的腔调念叨着。",
            "雪花被风吹起，借着萦绕在屋檐边。" to "雪花被风吹起，接着萦绕在屋檐边。",
            "他用一幅好嗓子把观众逗笑了。" to "他用一副好嗓子把观众逗笑了。",
        )
        for ((text, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, text), emptyList(), emptyList()))
        }
    }

    @Test
    fun correctsHomophonesOnlyWhenTheirGrammaticalRoleIsClear() {
        val examples = listOf(
            "倏得，伊蕾娜愣住了。" to "倏地，伊蕾娜愣住了。",
            "这话让露过的伊莲恩沉默下来，又无言走开了。" to "这话让路过的伊莲恩沉默下来，又无言走开了。",
            "她得不到处灵魂外有价值的东西。" to "她得不到除灵魂外有价值的东西。",
            "他买不到处方药，问了好几家药店。" to "他买不到处方药，问了好几家药店。",
            "“倏得，你来了。”" to "“倏得，你来了。”",
            "她听说他在节目里露过脸。" to "她听说他在节目里露过脸。",
            "零件几乎可以堆满这件屋子里，有需要就取用。" to "零件几乎可以堆满这间屋子里，有需要就取用。",
            "一定有那里不对，应该再查一下。" to "一定有哪里不对，应该再查一下。",
            "街区行人稀少，冷情得要死。" to "街区行人稀少，冷清得要死。",
            "这个人冷情得要死。" to "这个人冷情得要死。",
            "本来她穿该穿出青涩感的西装，居然给顺利驾驭了。" to "本来她该穿出青涩感的西装，居然给顺利驾驭了。",
            "“不，怎么也说也太……”" to "“不，怎么说也太……”",
            "水魔法几乎淹了整个教室，倒是都是淋漓的黑水。" to "水魔法几乎淹了整个教室，到处都是淋漓的黑水。",
            "房门就‘嘭’得被推开了。" to "房门就‘嘭’地被推开了。",
            "一律开出学生籍。" to "一律开除学生籍。",
            "芙兰没有丝毫的犹豫和后悔的，把她最后的痕迹清理出去。" to "芙兰没有丝毫的犹豫和后悔，把她最后的痕迹清理出去。",
            "简直即使那时候的好孩子伊蕾娜啊。" to "简直就是那时候的好孩子伊蕾娜啊。",
            "伊莲恩头上头上是一顶浣熊帽。" to "伊莲恩头上是一顶浣熊帽。",
            "手上头上都是水。" to "手上头上都是水。",
            "棺材盖“嘭”得一声掀了起来。" to "棺材盖“嘭”的一声掀了起来。",
            "她说到这里，心跳的很厉害。" to "她说到这里，心跳得很厉害。",
            "她听不见老师凑到师妹耳边的说的那句话。" to "她听不见老师凑到师妹耳边说的那句话。",
            "她在师父的耳渲目染下也学会了。" to "她在师父的耳濡目染下也学会了。",
        )
        for ((text, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, text), emptyList(), emptyList()))
        }
    }

    @Test
    fun keepsTheAuthorsWordWhenReviewOnlyOffersASynonym() {
        val examples = listOf(
            "数百年未见，免不了生分，不过两句寒暄后就熟络了。" to rule("typo", "免不了生分", "免不了生疏"),
            "她回过神来，直到他低头下去。" to rule("typo", "他低头下去", "他低下头去"),
            "护身有青萍剑，修行阴人有清心琉璃盏。" to rule("typo", "修行阴人", "修行人"),
            "她将戒尺放在他的面前。" to rule("typo", "放在", "放到"),
            "她幻想过受到那里的通知书。" to rule("typo", "受到", "收到"),
            "你听说过侠客立的故事吗？" to rule("typo", "侠客立", "侠客行"),
            "她想起那位白毛巨汝大小姐。" to rule("typo", "巨汝大小姐", "巨乳大小姐"),
            "她吚吚呜呜叫着，在沙发上滚来滚去。" to rule("typo", "吚吚呜呜", "咿咿呜呜"),
            "他一时不知该如何是好。" to rule("noise", "该", ""),
            "所以说这边的事没人了解。" to rule("typo", "所以说", "所以"),
            "那是孤垂海外的海岛。" to rule("typo", "孤垂海外", "孤悬海外"),
        )
        for ((text, change) in examples) {
            assertEquals(text, clean(AiPurifyInput(1, text), listOf(change), listOf(change)))
        }
    }

    @Test
    fun tellsLettingGoFromGivingWhenThePreviousActionIdentifiesTheHand() {
        val row = AiPurifyInput(1, "希笛心软地送来了手。",
            before = "她想要将希笛的手压到一边去，却怎么也不能如愿。")
        assertEquals("希笛心软地松开了手。", clean(row, emptyList(), emptyList()))
        val isolated = row.copy(before = null)
        assertEquals(isolated.input, clean(isolated, emptyList(), emptyList()))
    }

    @Test
    fun keepsAnIntentionalHomophoneThatContinuesThePreviousParagraphsJoke() {
        val row = AiPurifyInput(
            1,
            "艾维莉亚大概的确是似了，现在被窝里的或许是羞耻心燃尽的残骸。",
            before = "在掀开被子前，介于似和没似的叠加态。",
        )
        val change = rule("typo", "是似了", "是死了")
        assertEquals(row.input, clean(row, listOf(change), listOf(change)))
    }

    @Test
    fun keepsTheSameReviewedTypoCorrectionWhenTheModelChangesItsLabel() {
        val row = AiPurifyInput(1, "为了这样的不再遭遇这样的误会，他们换了个说法。")
        val draft = rule("typo", "为了这样的不再遭遇这样的误会", "为了不再遭遇这样的误会")
        val rows = listOf(row)
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        val ticket = plan.tickets.single { it.draft == draft }
        val decision = AiPurifyReviewDecision(ticket.key, "narrow", listOf(draft.copy(type = "noise")))
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(listOf(decision)))
        assertEquals("为了不再遭遇这样的误会，他们换了个说法。", AiPurifyEdits.apply(row.input, edits))

        val moved = rule("noise", "不再遭遇这样的误会", "不再遭遇误会")
        val outside = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(listOf(decision.copy(rules = listOf(moved)))))
        assertEquals(row.input, AiPurifyEdits.apply(row.input, outside))
    }

    @Test
    fun acceptsReviewedRepairsWhenTheSourceClauseEstablishesTheMissingWordOrParticle() {
        val cases = listOf(
            "除了极少数体质和口味特殊的让你，在摄入时能感觉到区别。" to rule("typo", "让你", "人"),
            "她仿佛回到那间用碎木头拼凑起来、小屋，里面很暗。" to rule("typo", "拼凑起来、小屋", "拼凑起来的小屋"),
            "她拿出了师兄赠送地基础魔法套装，顺手把书放在桌边。" to rule("typo", "赠送地基础", "赠送的基础"),
        )
        for ((text, change) in cases) {
            val expected = text.replace(change.old!!, change.new!!)
            assertEquals(expected, clean(AiPurifyInput(1, text), listOf(change), listOf(change)))
        }
    }

    @Test
    fun retainsRecognizedSpellingAndRemovesOnlyTheMaskedDistributorStamp() {
        val row = AiPurifyInput(1, "前端长著红花。")
        val change = rule("typo", "长著", "长着")
        assertEquals(row.input, clean(row, listOf(change), listOf(change)))

        val watermarked = AiPurifyInput(1, "以药灵[梦|^首 发物熏染后，无论过多久都不会干枯。")
        val partial = rule("noise", "[梦|^首", "")
        assertEquals("以药物熏染后，无论过多久都不会干枯。", clean(watermarked, listOf(partial), listOf(partial)))

        val release = AiPurifyInput(1, "作灵!梦%首+发为纪念，希笛找了个盒子把它收起来。")
        val broad = rule("noise", "作灵!梦%首+发", "")
        assertEquals("作为纪念，希笛找了个盒子把它收起来。", clean(release, listOf(broad), listOf(broad)))

        val ordinary = AiPurifyInput(1, "灵梦是这个人偶的名字，今天首发。")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
    }

    @Test
    fun fixesParticlesWhenTheActionOrOwnerMakesTheirRoleClear() {
        val rows = listOf(
            AiPurifyInput(1, "小珀跑过来。"),
            AiPurifyInput(2, "小珀猛得后仰。"),
            AiPurifyInput(3, "姐姐揉着小珀地头发。"),
            AiPurifyInput(4, "她握着大地的手。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val result = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).groupBy { it.id }
        assertEquals("小珀猛地后仰。", AiPurifyEdits.apply(rows[1].input, result[2].orEmpty()))
        assertEquals("姐姐揉着小珀的头发。", AiPurifyEdits.apply(rows[2].input, result[3].orEmpty()))
        assertEquals(rows[3].input, AiPurifyEdits.apply(rows[3].input, result[4].orEmpty()))
    }

    @Test
    fun keepsOneLocationEndingWhenSourceAndReviewerChooseDifferentOnes() {
        val row = AiPurifyInput(1, "她坐回原位，等小猫躲进怀中里，这才又拿起纸笔。")
        val draft = rule("typo", "怀中里", "怀中")
        val applied = clean(row, listOf(draft), listOf(draft))
        assertTrue(applied in setOf("她坐回原位，等小猫躲进怀里，这才又拿起纸笔。", "她坐回原位，等小猫躲进怀中，这才又拿起纸笔。"))
    }

    @Test
    fun protectsSelfCorrectionsAndFindsAnArrowInTheSameChaptersCode() {
        val row = AiPurifyInput(1, "各自找地方做，咳，坐。")
        val typo = rule("typo", "地方做", "地方坐")
        assertEquals(row.input, clean(row, listOf(typo), listOf(typo)))
        val text = AiPurifyInput(1, "我会让你好↑看！！")
        assertEquals(text.input, clean(text, emptyList(), emptyList()))
        val code = AiPurifyInput(2, "…玖｛∵肆∑∮捌贰=肆叁《∶叁(↑零￣『伍腫ZｈUAＮqｕｎ:…")
        val inputs = listOf(text, code)
        val plan = AiPurifyEdits.primary(inputs, emptyList())
        val byRow = AiPurifyEdits.finish(inputs, plan, AiPurifyReviewReply()).groupBy { it.id }
        assertEquals("我会让你好看！！", AiPurifyEdits.apply(text.input, byRow[1].orEmpty()))
    }

    @Test
    fun keepsReviewedGrammarChangesThatHaveEvidenceOutsideTheReplacement() {
        val comparison = AiPurifyInput(1, "他早就学会了提防，像本能以牙膏刻在了骨子里。")
        val replaceComparison = rule("typo", "像本能以牙膏", "像本能一样")
        assertEquals(comparison.input, clean(comparison, listOf(replaceComparison), emptyList()))
        assertEquals(
            "他早就学会了提防，像本能一样刻在了骨子里。",
            clean(comparison, listOf(replaceComparison), listOf(replaceComparison)),
        )
        val condition = AiPurifyInput(1, "只有有一处被攻破，顷刻便会崩塌。")
        val replaceCondition = rule("typo", "只有有一处", "只要有一处")
        assertEquals(
            "只要有一处被攻破，顷刻便会崩塌。",
            clean(condition, listOf(replaceCondition), listOf(replaceCondition)),
        )
        val necessity = condition.copy(input = "只有有一处被攻破，壁垒才会崩塌。")
        assertEquals(necessity.input, clean(necessity, listOf(replaceCondition), listOf(replaceCondition)))
    }

    @Test
    fun usesSourceGrammarForAnAdditionalDeletionWithTheWrongType() {
        val row = AiPurifyInput(1, "她听见气身后突然轰闹似起来，急忙回头。")
        val first = rule("typo", "听见气身后", "听见身后")
        val additional = rule("noise", "似", "")
        assertEquals("她听见身后突然轰闹起来，急忙回头。", clean(row, listOf(first), listOf(first, additional)))
        val comparison = row.copy(input = "她听见气身后轰闹似雷，急忙回头。")
        val inputs = listOf(comparison)
        val plan = AiPurifyEdits.primary(inputs, listOf(first))
        val reply = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }, listOf(additional))
        assertEquals("她听见身后轰闹似雷，急忙回头。", AiPurifyEdits.apply(
            comparison.input, AiPurifyEdits.finish(inputs, plan, reply),
        ))
    }

    @Test
    fun includesObfuscatedDistributorLabelsWithoutRemovingNeighboringWordsOrSpacing() {
        val group = "ˇ〕ｚＨＵaｎqUn：鳩￣□死◎⑧℃∶栮㈣仨钐琳5"
        val first = rule("noise", group, "")
        val transfer = AiPurifyInput(1, "她那肿" + group + "叫一个高兴。")
        assertEquals("她那叫一个高兴。", clean(transfer, listOf(first), listOf(first)))
        val distributed = AiPurifyInput(1, "看到孩子  灵 G猛 妻鸸鏾lin3g四究琦散似漂亮的衣服，她笑了。")
        val partial = rule("noise", "灵 G猛 妻鸸鏾lin3g四究琦散似", "灵似")
        assertEquals("看到孩子  漂亮的衣服，她笑了。", clean(distributed, listOf(partial), listOf(partial)))
        val normal = distributed.copy(input = "她看见灵 G猛 师傅带着几个伙伴来了。")
        assertEquals(normal.input, clean(normal, emptyList(), emptyList()))
    }

    @Test
    fun protectsMeaningfulEmphasisAndValidFormsOfAddress() {
        val variants = listOf(
            "她还真没看过这样一出戏。" to rule("typo", "真", ""),
            "她当然不能理解这件事。" to rule("typo", "不能理解", "能理解"),
            "我要用深渊厨艺让舔舐堕落。" to rule("typo", "舔舐堕落", "舌头堕落"),
            "只觉那《定海神针》的名字很熟悉。" to rule("noise", "《定海神针》", "定海神针"),
            "他惦记着又惦记着这件事。" to rule("typo", "又", ""),
            "师傅招手让他们过来。" to rule("typo", "师傅", "师父"),
            "“对吖，大王！”" to rule("typo", "吖", "呀"),
            "和他们想像中的情况不一样。" to rule("typo", "想像", "想象"),
            "老龙王一大家子不容易。" to rule("noise", "家", ""),
            "她心理阴暗地揣测。" to rule("typo", "心理", "心里"),
        )
        for ((source, proposal) in variants) {
            assertEquals(source, clean(AiPurifyInput(1, source), listOf(proposal), listOf(proposal)))
        }
    }

    @Test
    fun completesAReviewedFooterAfterOriginalSentencePunctuation() {
        val footer = "yi】±肆∽３±⑥"
        val input = AiPurifyInput(1, "他说完了。" + footer + "?")
        val first = rule("noise", footer, "")
        val review = rule("noise", footer + "?", "")
        assertEquals("他说完了。", clean(input, listOf(first), listOf(review)))
    }

    @Test
    fun removesNumericChatStampsAtBothEndsOfTheCode() {
        val beforeNumber = AiPurifyInput(1, "“我讨〟群聊〹柳零〡二侕珊斯爸巴思厌你！”")
        assertEquals("“我讨厌你！”", clean(beforeNumber, emptyList(), emptyList()))
        val afterNumber = AiPurifyInput(1, "“还有弟子鸸 就铃武三（八）祁易傘 &裙聊——”")
        assertEquals("“还有弟子——”", clean(afterNumber, emptyList(), emptyList()))
        val topic = AiPurifyInput(1, "“你在群聊里说，师父和弟子——”")
        assertEquals(topic.input, clean(topic, emptyList(), emptyList()))
    }

    @Test
    fun acceptsReviewedRepeatAndUnattachedAspectParticle() {
        val cases = listOf(
            Triple("她稍微能能够理解一些。", "她稍微能够理解一些。", rule("typo", "能能够", "能够")),
            Triple("她稍稍微有些迟疑。", "她稍微有些迟疑。", rule("typo", "稍稍微", "稍微")),
            Triple("他忽然这么说说，“我明白。”", "他忽然这么说，“我明白。”", rule("typo", "这么说说", "这么说")),
            Triple("他列出那些了例子。", "他列出那些例子。", rule("typo", "那些了例子", "那些例子")),
        )
        for ((source, expected, proposal) in cases) {
            assertEquals(expected, clean(AiPurifyInput(1, source), listOf(proposal), listOf(proposal)))
        }
        val intentional = AiPurifyInput(1, "“不如这么说说，你看可好？”")
        assertEquals(intentional.input, clean(intentional, emptyList(), emptyList()))
    }

    @Test
    fun reviewsANameWithNearbySourceQuotesBeforeChangingIt() {
        val rows = listOf(
            AiPurifyInput(1, "“这件事就要麻烦艾琳诺阿姨了。”"),
            AiPurifyInput(2, "艾琳诺接过包，正在察看里面的东西。"),
            AiPurifyInput(3, "艾琳娜快速将金币收拢，放回袋子里。"),
            AiPurifyInput(4, "“可以拜托艾琳诺阿姨您帮我们保管这一部分吗？”"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val ticket = plan.tickets.single { it.rowId == 3 }
        assertTrue(ticket.observations.any { "接过包" in it && "艾琳诺阿姨" in it })
        assertEquals(emptyList<AiPurifyEdit>(), AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()))
        val approved = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(ticket.key, "agree")))
        val edits = AiPurifyEdits.finish(rows, plan, approved)
        assertEquals("艾琳诺快速将金币收拢，放回袋子里。", AiPurifyEdits.apply(rows[2].input, edits))
        val twoPeople = rows + AiPurifyInput(5, "艾琳娜和艾琳诺都签好了协议。")
        assertTrue(AiPurifySourceEvidence.characterSpellingChecks(twoPeople).isEmpty())
    }

    @Test
    fun asksTheReviewerWhetherTwoDeparturesReferToTheSamePlace() {
        val rows = listOf(
            AiPurifyInput(1, "保卫局提前开了门。"),
            AiPurifyInput(2, "她们在保卫局等了片刻。"),
            AiPurifyInput(3, "一行人走出保卫局，希笛回头望了一眼。"),
            AiPurifyInput(4, "她想起一桩旧事。"),
            AiPurifyInput(5, "出了安全局，桃乐丝被冷风一吹。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val ticket = plan.tickets.single { it.rowId == 5 }
        assertTrue(ticket.observations.any { "走出保卫局" in it && "仍在延续" in it })
        val reply = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(ticket.key, "agree")))
        val edits = AiPurifyEdits.finish(rows, plan, reply)
        assertEquals("出了保卫局，桃乐丝被冷风一吹。", AiPurifyEdits.apply(rows.last().input, edits))
        val declined = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(ticket.key, "keep")))
        assertEquals(emptyList<AiPurifyEdit>(), AiPurifyEdits.finish(rows, plan, declined))
    }

    @Test
    fun keepsTheEstablishedNameWhenAReplyAddsANickname() {
        val rows = listOf(
            AiPurifyInput(1, "青心把杯子放回了桌上。"),
            AiPurifyInput(2, "夏知明已经跟青心说清楚了。"),
            AiPurifyInput(3, "青心抬头望了过来。"),
            AiPurifyInput(4, "此时青心便带着小狐狸走出了洞府。"),
        )
        val draft = AiPurifyRuleCandidate(4, "typo", "青心便", "小青心便")
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        val report = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        assertTrue(AiPurifyEdits.finish(rows, plan, report).none { it.id == 4 })
    }

    @Test
    fun preservesProvenRestorationsWhenReviewKeepsAnExplicitlyCodedRow() {
        val rows = listOf(
            AiPurifyInput(1, "豹威风推开门来。"),
            AiPurifyInput(2, "豹威风也已经认识了他们。"),
            AiPurifyInput(3, "他们向豹威风招了招手。"),
            AiPurifyInput(4, "于是豹芭威风一个师问的干脆,一个答的痛快。⑧"),
        )
        val rules = listOf(
            AiPurifyRuleCandidate(4, "typo", "豹芭威风", "豹威风"),
            AiPurifyRuleCandidate(4, "typo", "一个师问", "一个问"),
        )
        val initial = AiPurifyEdits.primary(rows, rules)
        val provenTail = AiPurifyEdit(4, rows.last().input.lastIndex, "⑧", "", "noise")
        val plan = initial.copy(sourceFacts = initial.sourceFacts + provenTail)
        val keep = AiPurifyReviewReply(initial.tickets.map { AiPurifyReviewDecision(it.key, "keep") })
        val edits = AiPurifyEdits.finish(rows, plan, keep)
        assertEquals("于是豹威风一个问的干脆,一个答的痛快。", AiPurifyEdits.apply(rows.last().input, edits))
    }

    @Test
    fun protectsAnIdiomaticPhraseAnOnomatopoeiaCaptionAndAFormerTitle() {
        val examples = listOf(
            "哐当！——店门轻合声。" to rule("typo", "合声", "合"),
            "这个法子手眼交接口耳相传。" to rule("typo", "接口耳", "接耳"),
            "她提起那名叫绯红的东西。" to rule("typo", "那名叫", "那个叫"),
            "前灰之魔女优雅地笑了笑。" to rule("typo", "前灰之魔女", "灰之魔女"),
        )
        for ((text, suggestion) in examples) {
            assertEquals(text, clean(AiPurifyInput(1, text), listOf(suggestion), listOf(suggestion)))
        }
        val startled = AiPurifyInput(1, "见到他这幅受惊的模样，猴子赶紧退开。")
        assertEquals("见到他这副受惊的模样，猴子赶紧退开。", clean(startled, emptyList(), emptyList()))
    }

    @Test
    fun keepsBalancedPoetryAndRepairsOnlyAProvenForeignTailInVerse() {
        val rows = listOf(
            AiPurifyInput(1, "只见他吟道——"),
            AiPurifyInput(2, "鹤发戴须眉，明眸点沧颜"),
            AiPurifyInput(3, "戴冠披八卦，有道全真人。"),
            AiPurifyInput(4, "另一位走上前，只见他——8"),
            AiPurifyInput(5, "头悬珠玉冕旒，满面尽是悲容舞"),
            AiPurifyInput(6, "身披锦衣龙袍，脊梁却是趋躬。柒"),
        )
        val rewrite = AiPurifyRuleCandidate(2, "typo", "沧颜", "苍颜")
        val plan = AiPurifyEdits.primary(rows, listOf(rewrite))
        val decisions = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(decisions)).groupBy { it.id }
        assertEquals(rows[1].input, AiPurifyEdits.apply(rows[1].input, edits[2].orEmpty()))
        assertEquals("头悬珠玉冕旒，满面尽是悲容", AiPurifyEdits.apply(rows[4].input, edits[5].orEmpty()))
    }

    @Test
    fun confirmsAClosedQuoteTailFromTheFollowingParagraph() {
        val rows = listOf(
            AiPurifyInput(1, "“那我听来干嘛！”："),
            AiPurifyInput(2, "小青心听到这里转过身。"),
            AiPurifyInput(3, "小青心:“噗嗤～”㈧"),
            AiPurifyInput(4, "……俉"),
            AiPurifyInput(5, "谈及此处她说道："),
            AiPurifyInput(6, "“还要再等一个星期。”"),
            AiPurifyInput(7, "公告的题头是“他回来了！”："),
            AiPurifyInput(8, "请街坊邻居前来参加。"),
        )
        val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList()), AiPurifyReviewReply())
            .groupBy { it.id }
        assertEquals("“那我听来干嘛！”", AiPurifyEdits.apply(rows[0].input, edits[1].orEmpty()))
        assertEquals("小青心:“噗嗤～”", AiPurifyEdits.apply(rows[2].input, edits[3].orEmpty()))
        assertEquals(rows[4].input, AiPurifyEdits.apply(rows[4].input, edits[5].orEmpty()))
        assertEquals(rows[6].input, AiPurifyEdits.apply(rows[6].input, edits[7].orEmpty()))
    }

    @Test
    fun recoversTheLeadingDigitAfterTheProvenNumberSplitsAroundAnOrdinaryQuantity() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n外群：857663442\n资源来自于网络\n正文",
        ))
        val text = "太上老八君轻抿一口茶五水，七接着才笑六道：“一个两六个，抢徒弟都三只敢偷偷四摸摸，何不让四那人将二人送过来？”"
        val row = AiPurifyInput(1, text)
        val figures = Regex("[五七六三四]").findAll(text).map { match ->
            AiPurifyEdit(1, match.range.first, match.value, "", "noise")
        }.toList()
        val recovered = book.recoverScatteredNumbers(row, figures) { true }
        assertEquals(listOf("八"), recovered.map { it.old })
        assertTrue(AiPurifyEdits.apply(text, figures + recovered)!!.contains("二人"))
        assertTrue(book.recoverScatteredNumbers(row, figures.dropLast(1)) { true }.isEmpty())
    }

    @Test
    fun confirmsMissingGrammarOnlyWhenTheElsewhereInTheSceneSupportsIt() {
        val examples = listOf(
            "她在告示前读字。" to "她在告示前读字。",
            "青心找到了告示。" to "青心找到了告示。",
            "还没青心开口招呼，女孩就听见门响。" to "还没等青心开口招呼，女孩就听见门响。",
            "青心转身。" to "青心转身。",
            "青心看向门口。" to "青心看向门口。",
            "还没等青心开口招呼，女孩就退了两步。" to "还没等青心开口招呼，女孩就退了两步。",
            "只需在我这里些黄金，我每日按数还你一成。" to "只需在我这里存些黄金，我每日按数还你一成。",
            "街坊跟着他存了不少钱财。" to "街坊跟着他存了不少钱财。",
            "问你，这家伙来到人家以后说了什么？" to "问你，这家伙来到人家以后说了什么？",
        )
        val rows = examples.mapIndexed { index, pair -> AiPurifyInput(index + 1, pair.first) }
        val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList()), AiPurifyReviewReply())
            .groupBy { it.id }
        assertEquals(examples.map { it.second }, rows.map { AiPurifyEdits.apply(it.input, edits[it.id].orEmpty()) })
    }

    @Test
    fun confirmsTheWholeWatermarkWhenTheModelOnlyRecognizesTheEndOfIt() {
        val row = AiPurifyInput(1, "【还是差了一筹。】易另疑齐FsiB捂韭似玖⒏靈梦  ")
        val draft = rule("noise", "似玖⒏靈梦", "")
        assertEquals("【还是差了一筹。】  ", clean(row, listOf(draft), listOf(draft)))
        val credit = AiPurifyInput(1, "【还是差了一筹。】场景插图由靈梦绘制。")
        assertEquals(credit.input, clean(credit, emptyList(), emptyList()))

        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n外群：689580405\n正文",
        ))
        val sentence = AiPurifyInput(1, "“不会只有她一个liu爸久  呜捌澪咝灵午领 梦人这样想吧？”")
        val plan = AiPurifyEdits.primary(listOf(sentence), emptyList(), book)
        val edits = AiPurifyEdits.finish(listOf(sentence), plan, AiPurifyReviewReply(), book)
        assertEquals("“不会只有她一个人这样想吧？”", AiPurifyEdits.apply(sentence.input, edits))
    }

    @Test
    fun retainsNormalQuantifiersIndefiniteReferencesAndVoices() {
        val examples = listOf(
            "她看到一坨黑色的物体。" to rule("typo", "一坨", "一团"),
            "他打算借用哪家面包房的烤炉。" to rule("typo", "哪家", "那家"),
            "美奈精神一震，又振作起来了。" to rule("typo", "一震", "一振"),
            "士兵已经到来，重新布满了弄堂。" to rule("typo", "重新布满", "重新铺满"),
            "先把那母猪臭覆盖掉。" to rule("typo", "母猪臭", "母猪臭味"),
            "看着她这幅意随心动的模样。" to rule("typo", "这幅", "这副"),
        )
        for ((text, suggestion) in examples) {
            assertEquals(text, clean(AiPurifyInput(1, text), listOf(suggestion), listOf(suggestion)))
        }
    }

    @Test
    fun acceptsACorrectedNarrativePrefixAnchorBetweenOtherNumberStamps() {
        val possible = AiPurifyInput(1, "九想到这里，孙悟空紧了紧护在怀中的酒葫芦。")
        val row = possible.copy(before = "⑵若是他自己没能抓住……", after = "④“也罢……”")
        val first = rule("noise", "九这", "这")
        val second = rule("noise", "九想到这里", "想到这里")
        assertEquals("想到这里，孙悟空紧了紧护在怀中的酒葫芦。", clean(row, listOf(first), listOf(second)))
        assertEquals(possible.input, clean(possible, listOf(first), listOf(second)))
    }

    @Test
    fun completesTheArrowAtTheEndOfAProvenScatteredWatermark() {
        val input = AiPurifyInput(1, "水⒏里县⑸令鱼⑦船立⒋刻靠岸。2↓")
        val marks = Regex("[⒏⑸⑦⒋2]").findAll(input.input).map { mark ->
            AiPurifyEdit(1, mark.range.first, mark.value, "", "noise")
        }.toList()
        val plan = AiPurifyEdits.primary(listOf(input), emptyList()).copy(accepted = marks, sourceFacts = marks)
        assertEquals("水里县令鱼船立刻靠岸。", AiPurifyEdits.apply(input.input,
            AiPurifyEdits.finish(listOf(input), plan, AiPurifyReviewReply())))
        val sign = AiPurifyInput(1, "往下看第2↓")
        assertEquals(sign.input, clean(sign, emptyList(), emptyList()))
    }

    @Test
    fun fixesOnlyAnUnambiguousDescriptiveRepeatAndOpaqueGroupNumber() {
        val cases = listOf(
            "那个女孩黑发女孩脸上露出了笑容。" to "那个黑发女孩脸上露出了笑容。",
            "那个女孩和黑发女孩脸上都露出了笑容。" to "那个女孩和黑发女孩脸上都露出了笑容。",
            "来得是朋友还好，来不熟的人就麻烦了。" to "来的是朋友还好，来不熟的人就麻烦了。",
        )
        for ((source, expected) in cases) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n外群：708546877\n正文",
        ))
        val rows = listOf(
            AiPurifyInput(1, "“我妈妈是我老师祁零⑧鷗si刘紦弃⑦帬的老师。”"),
            AiPurifyInput(2, "“我妈妈是我老师祁零的老师。”"),
        )
        val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList(), book), AiPurifyReviewReply(), book)
            .groupBy { it.id }
        assertEquals("“我妈妈是我老师的老师。”", AiPurifyEdits.apply(rows[0].input, edits[1].orEmpty()))
        assertEquals(rows[1].input, AiPurifyEdits.apply(rows[1].input, edits[2].orEmpty()))
    }

    @Test
    fun keepsTheRightHandWordWhenTheModelRepeatsPunctuationOutsideTheAnchor() {
        val code = "弍 （九）〫〛令⑸散岜泣仪 衫靈梦"
        val row = AiPurifyInput(1, "那些门要开在什么地${code}方。")
        val draft = rule("ad", "地${code}方", "地方。")
        assertEquals("那些门要开在什么地方。", clean(row, listOf(draft), emptyList()))
        val broad = rule("noise", "${code}方", "")
        assertEquals("那些门要开在什么地方。", clean(row, listOf(broad), listOf(broad)))
    }

    @Test
    fun keepsSourceSpacingWhileRepairingStrayPunctuationAndParticles() {
        val examples = listOf(
            "她说这算不上熬夜的，。" to "她说这算不上熬夜的。",
            "他就用清理魔法 。帮忙，处理起来也很快。" to "他就用清理魔法 帮忙，处理起来也很快。",
            "我没什么特别想要你们的做的，本来打算让大家休息。" to "我没什么特别想要你们做的，本来打算让大家休息。",
            "他把逗号和句号写成「，。」" to "他把逗号和句号写成「，。」",
            "她感觉一阵清爽的气息的拂过鼻尖，停下脚步。" to "她感觉一阵清爽的气息拂过鼻尖，停下脚步。",
            "她现在如此清楚得认识到了。" to "她现在如此清楚地认识到了。",
            "她的魔力口连魔女的基本线都没到。" to "她的魔力连魔女的基本线都没到。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun preservesTheNameACharacterCorrectsInTheNextPartOfTheStory() {
        val rows = listOf(
            AiPurifyInput(1, "“生日快乐，伊莉娜小姐！”"),
            AiPurifyInput(2, "男子从纸条上念出这一句。"),
            AiPurifyInput(3, "——我的名字是伊蕾娜啊！"),
        )
        val first = rule("typo", "伊莉娜小姐", "伊蕾娜小姐")
        val plan = AiPurifyEdits.primary(rows, listOf(first))
        val decisions = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(decisions))
        assertEquals(rows[0].input, AiPurifyEdits.apply(rows[0].input, edits.filter { it.id == 1 }))
    }

    @Test
    fun keepsTheClauseBetweenConfirmedScatteredDigitsWhenTheFirstReplyDropsIt() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：294043564\n正文",
        ))
        val old = "对面er，李有九才听到这声㈣询问，虽有不0解，不过⒋还是３老老伍实实⑹的开肆口道"
        val row = AiPurifyInput(1, "$old:“具体原因我也不知。”")
        val rows = listOf(row)
        val first = rule("noise", old, "对面，李有才听到这声询问，虽有不")
        val plan = AiPurifyEdits.primary(rows, listOf(first), book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book)
        assertEquals("对面，李有才听到这声询问，虽有不解，不过还是老老实实的开口道:“具体原因我也不知。”",
            AiPurifyEdits.apply(row.input, edits))
    }

    @Test
    fun removesACompleteTaggedBookNumberAndKeepsBothSidesOfTheWord() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n外群：708546877\n正文",
        ))
        val mark = "8裠琦零罢〪⑸逝〹liu巴霓妻"
        val row = AiPurifyInput(1, "女孩${mark}子太多了。")
        val rows = listOf(row)
        val first = rule("ad", row.input.dropLast(1), "妻子太多了")
        val plan = AiPurifyEdits.primary(rows, listOf(first), book)
        val decisions = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(decisions), book)
        assertEquals("女孩子太多了。", AiPurifyEdits.apply(row.input, edits))
        assertTrue(book.confirmLabeledNumbers(row.copy(input = row.input.replace("罢", "九"))).isEmpty())
    }

    @Test
    fun decodesAdjacentRomanNumeralsOnlyWhenTheyCompleteTheBookNumber() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n外群：120320748\n正文",
        ))
        val expected = "第八五零章：时间存储"
        val text = "群聊疑陾磷叄陾另VIIIVVIII$expected"
        val row = AiPurifyInput(1, text)
        assertEquals(expected, AiPurifyEdits.apply(text, book.confirmLabeledNumbers(row)))
        val original = "群聊第 VIII 区的名字是 IVVIII。"
        assertTrue(book.confirmLabeledNumbers(row.copy(input = original)).isEmpty())
        val before = "疑陾磷叄陾另VIIIVVIII羣  $expected"
        assertEquals("  $expected", AiPurifyEdits.apply(before, book.confirmLabeledNumbers(row.copy(input = before))))
    }

    @Test
    fun usesTheBookNumberToFindACompleteSearchLabelWithoutAnyProposal() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：1007691436\n正文",
        ))
        val samples = listOf(
            "搜ˇ索〈♀:㈠〇0☆⑺]■瘤㈨¤≮怡＄∩肆‘』钐·榴然而——" to "然而——",
            "只依〉∩掕￠鲮＇★7镏∴ˇ⑨〈｀1·娰‘♀san㈥仲￡∮ｑUｎ：见船已经靠岸。" to "只见船已经靠岸。",
            "“至于如何成名——ＳOｕｓＵo:异←林鈴∴”⑺珋⊙jiu℃壹“⒋三★〔蕗”" to "“至于如何成名——”",
        )
        for ((text, expected) in samples) {
            val row = AiPurifyInput(1, text)
            val plan = AiPurifyEdits.primary(listOf(row), emptyList(), book)
            assertEquals(expected, AiPurifyEdits.apply(text, AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), book)))
        }
    }

    @Test
    fun keepsAnExistingExpressionAndUsesEvidenceForAWholeWordCorrection() {
        val readable = AiPurifyInput(1, "他原地一个跟头直接遁走。")
        val rewrite = rule("typo", "跟头", "筋斗")
        assertEquals(readable.input, clean(readable, listOf(rewrite), listOf(rewrite)))

        val certain = AiPurifyInput(1, "他通过练习远程连线的人打听消息。")
        val correction = rule("typo", "练习", "联系")
        assertEquals("他通过联系远程连线的人打听消息。", clean(certain, listOf(correction), listOf(correction)))

        val quantity = AiPurifyInput(1, "门口挂着一副红灯笼。")
        val optional = rule("typo", "一副红灯笼", "一对红灯笼")
        assertEquals(quantity.input, clean(quantity, listOf(optional), listOf(optional)))

        val belief = AiPurifyInput(1, "他说的是那位国王蔡礼佛。")
        val changesWhen = rule("typo", "蔡礼佛", "才礼佛")
        assertEquals(belief.input, clean(belief, listOf(changesWhen), listOf(changesWhen)))
    }

    @Test
    fun correctsPronounBackedAndClearlyMisspelledPhrases() {
        val cases = listOf(
            "不过他也算是独一挡的了。" to "不过他也算是独一档的了。",
            "在森林里生火的基本不会是独行的旅行，他们清楚危险。" to "在森林里生火的基本不会是独行的旅行者，他们清楚危险。",
            "这次不会是独行的旅行，他们都很开心。" to "这次不会是独行的旅行，他们都很开心。",
            "正当他将要按耐不住心中焦躁时，她已经回来了。" to "正当他将要按捺不住心中焦躁时，她已经回来了。",
            "他凝眉思衬，暗道：“似乎有些不对劲。”" to "他凝眉思忖，暗道：“似乎有些不对劲。”",
            "「可以让妈妈看有一下吗？」" to "「可以让妈妈看一下吗？」",
            "他少有地在办工时间点了根烟。" to "他少有地在办公时间点了根烟。",
            "希笛和妮诺都不觉得难受，反而性质高昂。" to "希笛和妮诺都不觉得难受，反而兴致高昂。",
            "没有喧闹、没有喝、也没有繁杂的人间。" to "没有喧闹、没有吆喝、也没有繁杂的人间。",
            "话音刚出，就看见伸长的人们顿时齐齐倒吸一口凉气。" to "话音刚出，就看见伸长脖子的人们顿时齐齐倒吸一口凉气。",
            "围观者连说话的声音都没有喝酒的人那么响。" to "围观者连说话的声音都没有喝酒的人那么响。",
        )
        for ((source, expected) in cases) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun includesTheLocationEvidenceWhenTheModelAlreadySuggestedTheSameCorrection() {
        val rows = listOf(
            AiPurifyInput(1, "保卫局的成员在门口等候。"),
            AiPurifyInput(2, "她们已经在保卫局交代了事情的经过。"),
            AiPurifyInput(3, "她们一起走出保卫局，抬头望了望。"),
            AiPurifyInput(4, "出了安全局，她被冷风吹得打了个哆嗦。"),
        )
        val first = AiPurifyRuleCandidate(4, "typo", "出了安全局", "出了保卫局")
        val plan = AiPurifyEdits.primary(rows, listOf(first))
        val ticket = plan.tickets.single { it.rowId == 4 }
        assertTrue(ticket.sourceProof)
        assertTrue(ticket.observations.any { "走出保卫局" in it })
        val review = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(ticket.key, "agree")))
        val edits = AiPurifyEdits.finish(rows, plan, review).filter { it.id == 4 }
        assertEquals("出了保卫局，她被冷风吹得打了个哆嗦。", AiPurifyEdits.apply(rows.last().input, edits))
    }

    @Test
    fun confirmsAnInlineGroupNumberFromTwoDifferentSpellingsInTheSameBook() {
        val header = "本书由【灵梦】整理\n每日更新来自小说群\n外群：708546877\n"
        val first = "到时候有见面的机会，气⒉叄铃 咝IX弃陕〉似裙希望不会失礼。"
        val other = "不喜欢的话漆 II san^ ⊙咝镹霓衫四麇就要当面说明。"
        val separator = "正文中的普通人物说话。\n".repeat(30)
        val book = checkNotNull((header + first + "\n" + separator + other).reader().buffered().use {
            AiPurifyBookWatermarks.fromLocalText(it)
        })
        val rows = listOf(AiPurifyInput(1, first), AiPurifyInput(2, other))
        val plan = AiPurifyEdits.primary(rows, emptyList(), book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book)
        assertEquals("到时候有见面的机会，希望不会失礼。", AiPurifyEdits.apply(first, edits.filter { it.id == 1 }))
        assertEquals("不喜欢的话就要当面说明。", AiPurifyEdits.apply(other, edits.filter { it.id == 2 }))

        val onlyOne = checkNotNull((header + first + "\n" + separator + first).reader().buffered().use {
            AiPurifyBookWatermarks.fromLocalText(it)
        })
        assertTrue(onlyOne.confirmLabeledNumbers(rows.first()).isEmpty())
    }

    @Test
    fun matchesMarkedBookNumbersWithInternalPunctuationAndKeepsNearbyProse() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n外群：689580405\n外群：120320748\n外群：517880761",
        ))
        val rows = listOf(
            AiPurifyInput(1, "  她委婉锍⑻久。巫〒ba球事霖焐裙地提醒。"),
            AiPurifyInput(2, "披着长袍领〰梦异⑵〠邻〱删⑵陵霓 私⒏的客人走出来。"),
            AiPurifyInput(3, "冰块出现在空气屋尹琦疤（八）磷*起⑹#引 踆中。"),
        )
        val expectations = listOf("  她委婉地提醒。", "披着长袍的客人走出来。", "冰块出现在空气中。")
        val plan = AiPurifyEdits.primary(rows, emptyList(), book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book).groupBy { it.id }
        for ((row, expected) in rows.zip(expectations)) {
            assertEquals(expected, AiPurifyEdits.apply(row.input, edits[row.id].orEmpty()))
        }
        val labeled = rows.first()
        assertTrue(book.confirmLabeledNumbers(labeled.copy(input = labeled.input.replace("焐", "九"))).isEmpty())
        assertTrue(book.confirmLabeledNumbers(labeled.copy(input = labeled.input.replace("久。巫", "久。巫。"))).isEmpty())
        assertTrue(book.confirmLabeledNumbers(labeled.copy(wholeParagraph = false)).isEmpty())
    }

    @Test
    fun addsMissingTextOnlyOnceWhenTheAnchorsAreOnOppositeSidesOfTheInsertion() {
        val row = AiPurifyInput(1, "没有喧闹、没有喝、也没有繁杂的人间。")
        val first = rule("typo", "没有喝", "没有吆喝")
        val reviewed = rule("typo", "没有喝、", "没有吆喝、")
        assertEquals("没有喧闹、没有吆喝、也没有繁杂的人间。", clean(row, listOf(first), listOf(reviewed)))
    }

    @Test
    fun preservesTheValuesInAComparisonAndTheCountsInAnInventory() {
        val comparison = AiPurifyInput(1, "普通人是0，极端是20，魔法师的平均大概在9，魔女约13-15。")
        val falseMarks = listOf(rule("noise", "是0，", "是，"), rule("noise", "在9，", "在，"))
        assertEquals(comparison.input, clean(comparison, falseMarks, falseMarks))
        val inventory = AiPurifyInput(1, "杀死了人类1只、魔界小鹿1头、作食材的鱼几条。")
        val animalCount = rule("noise", "小鹿1头", "小鹿头")
        assertEquals(inventory.input, clean(inventory, listOf(animalCount), listOf(animalCount)))
    }

    @Test
    fun keepsACorrectLocalLanguageMatchWithoutPromotingAnUnprovenRewrite() {
        val samples = listOf(
            "药效有发作的事件，说不定你到明天才能感觉到变化。" to "药效有发作的时间，说不定你到明天才能感觉到变化。",
            "这次一定要趁机到尾了解一遍。" to "这次一定要趁机从头到尾了解一遍。",
            "冰块得碾碎，不然距离的冲撞就有可能出问题。" to "冰块得碾碎，不然剧烈的冲撞就有可能出问题。",
            "他急坏了立刻抱紧了小狗。" to "他急坏了立刻抱紧了小狗。",
        )
        for ((source, expected) in samples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }

        val rows = listOf(
            AiPurifyInput(1, "玛莉正坐在露雪菈身边。"),
            AiPurifyInput(2, "一说要离开，露雪菈了立刻抱紧了希笛。"),
            AiPurifyInput(3, "露雪菈咬着他的角。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).filter { it.id == 2 }
        assertEquals("一说要离开，露雪菈立刻抱紧了希笛。", AiPurifyEdits.apply(rows[1].input, edits))
    }

    @Test
    fun keepsAFunctionWordAlreadyPresentOutsideTheProposedAnchor() {
        val row = AiPurifyInput(1, "最后，我的目的是城堡，我也有第二个选择。")
        val duplicates = listOf(rule("typo", "的", "的是"), rule("typo", "也", "也有"))
        assertEquals(row.input, clean(row, duplicates, duplicates))
    }

    @Test
    fun preservesDeliberatelyRepeatedQuotationsAndSpokenParticles() {
        val joke = AiPurifyInput(1, "俗话说家有一老如有一老，哦，这话在见老师时已经说过了，现在还要再说一遍。")
        val normalization = rule("typo", "如有一老", "如有一宝")
        assertEquals(joke.input, clean(joke, emptyList(), listOf(normalization)))
        val speech = AiPurifyInput(1, "“超速的说，”他说，“别模仿。”")
        assertEquals(speech.input, clean(speech, emptyList(), listOf(rule("typo", "超速的说", "超速的"))))
    }

    @Test
    fun keepsARecipientNameThatIsCorroboratedThroughoutTheScene() {
        val rows = listOf(
            AiPurifyInput(1, "青心跑来石桌旁。"),
            AiPurifyInput(2, "夏知明剥开一颗荔枝，塞进青心㈡嘴里。"),
            AiPurifyInput(3, "青心从椅子上跳了起来。"),
            AiPurifyInput(4, "青心笑着去倒茶。"),
        )
        val code = AiPurifyRuleCandidate(2, "noise", "㈡", "")
        val name = AiPurifyRuleCandidate(2, "noise", "青心", "心")
        val plan = AiPurifyEdits.primary(rows, listOf(code, name))
        val decisions = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(decisions, listOf(code, name))).filter { it.id == 2 }
        assertEquals("夏知明剥开一颗荔枝，塞进青心嘴里。", AiPurifyEdits.apply(rows[1].input, edits))
        val singleMention = clean(
            rows[1].copy(id = 1), listOf(rule("noise", "青心", "心")), listOf(rule("noise", "青心", "心")),
        )
        assertTrue("青心" in singleMention)
    }

    @Test
    fun removesTheWholeMarkedGroupCodeAndPreservesNearbyProse() {
        val row = AiPurifyInput(1, "“您的疑溜（一）漆[死⒌镹si#久⑻Qun技术可以推广！”")
        val draft = rule("noise", "您的疑溜（一）漆[死⒌镹si#久⑻Qun技术", "您的技术")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(draft))
        val votes = plan.tickets.map { AiPurifyReviewDecision(it.key, "keep") }
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(votes))
        assertEquals("“您的技术可以推广！”", AiPurifyEdits.apply(row.input, edits))
        val literal = AiPurifyInput(1, "她提到您的第二款 Qun 技术。")
        assertEquals(literal.input, clean(literal, emptyList(), emptyList()))
    }

    @Test
    fun usesAnExistingKickOrQuotedReplyToRestoreOnlyTheMissingAction() {
        val alternatives = listOf(
            AiPurifyInput(1, "他收起铁棒，一脚将他菩萨脚边，便回身道谢。") to
                "他收起铁棒，一脚将他踢到菩萨脚边，便回身道谢。",
            AiPurifyInput(1, "他收起铁棒，一脚将他踢到菩萨脚边，便回身道谢。") to
                "他收起铁棒，一脚将他踢到菩萨脚边，便回身道谢。",
            AiPurifyInput(1, "她放下茶杯，对着孩子，她张开。", after = "“别怕。”") to
                "她放下茶杯，对着孩子，她张开嘴。",
            AiPurifyInput(1, "她放下茶杯，对着孩子，她张开。", after = "她松开了手里的信。") to
                "她放下茶杯，对着孩子，她张开。",
        )
        for ((row, expected) in alternatives) assertEquals(expected, clean(row, emptyList(), emptyList()))
    }

    @Test
    fun removesAMarkedTailAfterACompleteSpokenIntroduction() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自雨寒小说群\n来自羽寒小说群857663442 【群内少广告】\n" +
                "外群1007691436 （發文件群）\n每日更新小说欢迎加入QQ群(看群简介备注入群)",
        ))
        val row = AiPurifyInput(
            1, "孙悟空⑻疑惑伍扭头，却发现qi小青心已⑹经满㈥脸通红，③手中提着青萍4剑羞怒道４:二|}",
            after = "“孙悟空！你今天有本事别跑！！”",
        )
        val expected = "孙悟空疑惑扭头，却发现小青心已经满脸通红，手中提着青萍剑羞怒道:"
        val draft = rule("noise", row.input, expected)
        val plan = AiPurifyEdits.primary(listOf(row), listOf(draft), book)
        val reply = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "keep") })
        val result = AiPurifyEdits.finish(listOf(row), plan, reply, book)
        assertEquals(expected, AiPurifyEdits.apply(row.input, result))
        val literal = AiPurifyInput(1, "他说道:|}", after = "“这是我写的符号。”")
        assertEquals(literal.input, clean(literal, emptyList(), emptyList()))
    }

    @Test
    fun completesScatteredCodeAroundSpeechAndACompoundVerb() {
        val row = AiPurifyInput(1, "太上老八君轻抿一口茶五水，七接着才笑六道:“人都只敢偷偷四摸摸，何不让四那菩提自己来？”")
        val first = listOf(
            rule("noise", "老八君", "老君"), rule("noise", "茶五水", "茶水"), rule("noise", "，七接着", "，接着"),
        )
        val expected = "太上老君轻抿一口茶水，接着才笑道:“人都只敢偷偷摸摸，何不让那菩提自己来？”"
        assertEquals(expected, clean(row, first, first))
        val literal = AiPurifyInput(1, "他说，那四人偷偷摸摸去问三道题。")
        assertEquals(literal.input, clean(literal, emptyList(), emptyList()))
    }

    @Test
    fun usesARecurringFourCharacterNameAndPreservesAnEstablishedVariant() {
        val rows = listOf(
            AiPurifyInput(1, "伊莲洛娅打开箱子。"),
            AiPurifyInput(2, "窗边的伊莲洛娅听到了响声。"),
            AiPurifyInput(3, "阿尔走过去向伊莲洛娅问好。"),
            AiPurifyInput(4, "伊连洛娅终于想起了箱子里的钥匙。"),
        )
        fun output(chapter: List<AiPurifyInput>): String? {
            val first = AiPurifyRuleCandidate(4, "typo", "伊连洛娅", "伊莲洛娅")
            val plan = AiPurifyEdits.primary(chapter, listOf(first))
            val reply = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "keep") })
            val edits = AiPurifyEdits.finish(chapter, plan, reply).filter { it.id == 4 }
            return AiPurifyEdits.apply(chapter[3].input, edits)
        }
        assertEquals("伊莲洛娅终于想起了箱子里的钥匙。", output(rows))
        assertEquals(rows[3].input, output(rows + AiPurifyInput(5, "另一位客人伊连洛娅扶住了窗台。")))
    }

    @Test
    fun keepsTheOriginalLocationParticleAtTheEndOfAnInlineWatermark() {
        val code = "ＳＯｕｓUｏ:啾㈣〕杷②俬㈢】‘三獜‘武"
        val row = AiPurifyInput(1, "院门${code}外，几个学生向院子里看去。")
        val edit = rule("noise", code + "外", "")
        assertEquals("院门外，几个学生向院子里看去。", clean(row, listOf(edit), listOf(edit)))
    }

    @Test
    fun preservesACompleteActionAndAnAffirmationOfARepeatedChoice() {
        val action = AiPurifyInput(1, "她拉了窗帘，回到自己的座位。")
        val reduplication = rule("typo", "拉了窗帘", "拉了拉窗帘")
        assertEquals(action.input, clean(action, listOf(reduplication), listOf(reduplication)))
        val question = AiPurifyInput(1, "“这次又是那一款？”", after = "\n“对，和上次的一样。”")
        val normalization = rule("typo", "是那一款", "是哪一款")
        assertEquals(question.input, clean(question, listOf(normalization), listOf(normalization)))
    }

    @Test
    fun repairsAWordOnlyWhenTheSurroundingClauseDeterminesItsRole() {
        val cases = listOf(
            "她坐了起来，接着窗外的月光，隐约看清了信封上的字。" to "她坐了起来，借着窗外的月光，隐约看清了信封上的字。",
            "她前脚跟刚离开，客人后脚就跟了上来。" to "她前脚刚离开，客人后脚就跟了上来。",
            "“庄重”这两个词放在老师身上，很合适。" to "“庄重”这两个字放在老师身上，很合适。",
            "他摊开笔记继续念昨天念五的部分。" to "他摊开笔记继续念昨天念的部分。",
            "这张纸上写着两个词：“小学”“语文”。" to "这张纸上写着两个词：“小学”“语文”。",
            "她打开第二册，接着读昨天的部分。" to "她打开第二册，接着读昨天的部分。",
        )
        for ((source, expected) in cases) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun usesTheSameSceneAndTheSameTouchParticipantsToResolveAPronoun() {
        val row = AiPurifyInput(1, "兰娅咳嗽一声，刚想开口，就感觉到老师拍了拍他的肩膀。")
        val corroboration = AiPurifyInput(2, "兰娅感到老师轻轻戳了戳她的腰，差点笑出来。")
        fun output(other: AiPurifyInput) = listOf(row, other).let { inputs ->
            val plan = AiPurifyEdits.primary(inputs, emptyList())
            val edits = AiPurifyEdits.finish(inputs, plan, AiPurifyReviewReply()).filter { it.id == row.id }
            AiPurifyEdits.apply(row.input, edits)
        }
        assertEquals("兰娅咳嗽一声，刚想开口，就感觉到老师拍了拍她的肩膀。", output(corroboration))
        assertEquals(row.input, output(corroboration.copy(input = "另一个同学感到老师轻轻戳了戳她的腰。")))
    }

    @Test
    fun correctsARepeatedDepartureOnlyWhenTheGroupHasNotChangedLocations() {
        val initial = listOf(
            AiPurifyInput(1, "他们早早到了联络局。"),
            AiPurifyInput(2, "联络局的大厅有许多旅客。"),
            AiPurifyInput(3, "她在联络局做了登记。"),
            AiPurifyInput(4, "办妥之后，一行人走出联络局，抬头看了看云。"),
        )
        val row = AiPurifyInput(6, "出了接待局，冷风吹得她打了个哆嗦。")
        fun output(paragraph: String) = (initial + AiPurifyInput(5, paragraph) + row).let { inputs ->
            val plan = AiPurifyEdits.primary(inputs, emptyList())
            val reply = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "keep") })
            AiPurifyEdits.apply(row.input, AiPurifyEdits.finish(inputs, plan, reply).filter { it.id == row.id })
        }
        assertEquals("出了联络局，冷风吹得她打了个哆嗦。", output("事情比预想的顺利，她很庆幸。"))
        assertEquals(row.input, output("她跟着众人进入街角的另一座楼。"))
    }

    @Test
    fun usesTheMealAlreadyInProgressWhenSomeoneReturnsMidway() {
        val row = AiPurifyInput(
            1, "兰娅在中途回来了，看到两人的喂食晚饭，又退了出去。",
            before = "他平时两分钟能吃完的早餐，用了足足五分钟。",
        )
        assertEquals(row.input.replace("晚饭", "早餐"), clean(row, emptyList(), emptyList()))
        val otherMeal = row.copy(input = "到了晚上，兰娅回来看到两人的喂食晚饭，又退了出去。")
        assertEquals(otherMeal.input, clean(otherMeal, emptyList(), emptyList()))
    }

    @Test
    fun appliesAReviewedDuplicateModalAndKeepsSpokenHesitation() {
        val row = AiPurifyInput(1, "“早上答应要要一起去图书馆的。”")
        val suggestion = rule("typo", "答应要要一起", "答应要一起")
        assertEquals("“早上答应要一起去图书馆的。”", clean(row, listOf(suggestion), listOf(suggestion)))
        val pause = row.copy(input = "“我说要、要一起去图书馆。”")
        val flattened = rule("typo", "说要、要一起", "说要一起")
        assertEquals(pause.input, clean(pause, listOf(flattened), listOf(flattened)))
    }

    @Test
    fun keepsTheOpeningWordsOfAQuotedInstructionBesideAGroupCode() {
        val code = "玲梦Q弍令紦洽O（九）彡⒍韭Z"
        val row = AiPurifyInput(1, "【好好${code}说话，上车前发消息。】")
        val wide = rule("noise", "好好" + code, "")
        assertEquals("【好好说话，上车前发消息。】", clean(row, listOf(wide), listOf(wide)))
    }

    @Test
    fun keepsPeopleCountsPossessionAndEstablishedSpeechAfterReview() {
        val examples = listOf(
            "他们目送那群孩子上了车。" to rule("typo", "那群孩子", "那孩子"),
            "他望向她三年没见的师父。" to rule("typo", "她三年", "他三年"),
            "旅人询问，“明天能找到船吗？”" to rule("typo", "旅人询问", "旅人询问说"),
            "小孩追问：“我们什么时候回去？”" to rule("typo", "小孩追问", "小孩追问道"),
            "她握紧拳头，脸上一副“不能再忍啊”的表情。" to rule("typo", "不能再忍啊", "不能再忍了"),
            "他说过，如果再被抓就得进橘子。" to rule("typo", "进橘子", "进局子"),
            "这些回忆，从来都是她一年所得的总合。" to rule("typo", "总合", "总和"),
            "就听他气得个七窍生烟，扭头大骂起来。" to rule("typo", "气得个", "气得"),
        )
        for ((original, rewrite) in examples) {
            assertEquals(original, clean(AiPurifyInput(1, original), listOf(rewrite), listOf(rewrite)))
        }
    }

    @Test
    fun clearsConsistentCodeInsideTwoAdjacentClauses() {
        val row = AiPurifyInput(1, "远远就听见气身后那些孩子吵闹似起来，连枝上的小鸟都飞走了。")
        val onlyOne = rule("typo", "吵闹似起来", "吵闹起来")
        assertEquals(
            "远远就听见身后那些孩子吵闹起来，连枝上的小鸟都飞走了。",
            clean(row, listOf(onlyOne), listOf(onlyOne)),
        )
        assertEquals(
            "他没看见她，只好在亭中找了个位子坐下。",
            clean(AiPurifyInput(1, "他没看见她，只好看在亭中找了个位子坐下。"), emptyList(), emptyList()),
        )
        val reason = AiPurifyInput(1, "他没看见她，只好看在老朋友的份上再多等一会儿。")
        assertEquals(reason.input, clean(reason, emptyList(), emptyList()))
    }

    @Test
    fun cleansIndependentlyMarkedCodeWithoutLosingTheSentenceEdges() {
        val examples = listOf(
            "凌梦貳霖覇⒌磷 酒 伞锍IX可是她还是没有答应。" to "可是她还是没有答应。",
            "回去的奺㈣（。蚆佴×‘似》〉糁③潾～《逜腫轉；□：时候气温降得很低。" to "回去的时候气温降得很低。",
            "不用这么（一）亻尔玲三L弍零器⑷爸群聊客气，事情碰巧而已。" to "不用这么客气，事情碰巧而已。",
        )
        for ((raw, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, raw), emptyList(), emptyList()))
        }
        val code = "綺\"!六六。⒊＿㈣◆ˇsi∥⒉覺流△∫ＱUｎ:"
        val draft = rule("ad", code, "")
        val request = AiPurifyInput(1, "“还请８5${code}道友照看两天。”")
        assertEquals("“还请道友照看两天。”", clean(request, listOf(draft), listOf(draft)))
        val numbered = AiPurifyInput(1, "“还请８5${code}位道友照看两天。”")
        assertEquals("“还请８5位道友照看两天。”", clean(numbered, listOf(draft), listOf(draft)))
    }

    @Test
    fun keepsPairedBracketsAndRemovesAnUnpairedCodePrefix() {
        val code = "麇\$一（二）澪散弍淋企私八"
        val draft = rule("noise", code, "")
        val standalone = AiPurifyInput(1, "“啊，我的〖${code}面包！”")
        assertEquals("“啊，我的面包！”", clean(standalone, listOf(draft), listOf(draft)))
        val paired = AiPurifyInput(1, "“啊，我的〖${code}面包〗！”")
        assertEquals("“啊，我的〖面包〗！”", clean(paired, listOf(draft), listOf(draft)))
    }

    @Test
    fun usesSeveralIndependentInterruptedWordsInTheSameSentence() {
        val row = AiPurifyInput(1, "忽地只尔见那门林面一阵猛烈晃动，接着裂开一寺道缝隙。")
        assertEquals("忽地只见那门面一阵猛烈晃动，接着裂开一道缝隙。", clean(row, emptyList(), emptyList()))
        val quantity = AiPurifyInput(1, "终于看见那墙面裂开一道缝隙，里面藏着一扇门。")
        assertEquals(quantity.input, clean(quantity, emptyList(), emptyList()))
    }

    @Test
    fun restoresBothEdgesOfAKnownNameInADenselyWatermarkedSentence() {
        val damaged = AiPurifyInput(2, "前方正是＾⒌山口，唐六三藏六领着⒋徒儿往前走。")
        val context = listOf(
            AiPurifyInput(1, "唐三藏正与徒儿一道赶路。"),
            damaged,
            AiPurifyInput(3, "路过山口时，唐三藏叫住了几个村民。"),
            AiPurifyInput(4, "唐三藏向他们打听渡口的消息。"),
        )
        val found = AiPurifySourceEvidence.groundedWording(context).filter {
            it.id == damaged.id && it.old == "六" && it.new.isEmpty()
        }
        assertEquals(listOf(damaged.input.indexOf("六"), damaged.input.lastIndexOf("六")), found.map { it.start })
    }

    @Test
    fun keepsGenitivePhrasesAndAcceptsAReviewedExtraParticle() {
        val row = AiPurifyInput(1, "她的脸微微泛红，因为贫血的显得格外明显。")
        val deletion = rule("typo", "贫血的显得", "贫血显得")
        assertEquals("她的脸微微泛红，因为贫血显得格外明显。", clean(row, listOf(deletion), listOf(deletion)))

        val genitive = AiPurifyInput(1, "因为贫血的缘故，她的脸色不太好。")
        val badDeletion = rule("typo", "贫血的缘故", "贫血缘故")
        assertEquals(genitive.input, clean(genitive, listOf(badDeletion), listOf(badDeletion)))
    }

    @Test
    fun acceptsReviewedDuplicatedConnectorsWithinTheSameClause() {
        val examples = listOf(
            Triple("“啊！哪里的来的刺客！”", "哪里的来的刺客", "哪里来的刺客"),
            Triple("这会儿应该是在在家里等姐姐回来。", "在在家里", "在家里"),
        )
        for ((original, old, replacement) in examples) {
            val draft = rule("typo", old, replacement)
            assertEquals(original.replace(old, replacement), clean(AiPurifyInput(1, original), listOf(draft), listOf(draft)))
        }
        val stammer = AiPurifyInput(1, "她应该在、在家里。")
        assertEquals(stammer.input, clean(stammer, emptyList(), emptyList()))
    }

    @Test
    fun keepsNaturalTemporalPhrasesAndPreservesPreciseWording() {
        val examples = listOf(
            "周身的障眼法随着他的动作瞬间破碎，身形一闪，变回了原来的模样。" to
                rule("typo", "他的动作", "她的动作"),
            "弟子生来已有叫青云的姓名。" to rule("typo", "生来已有", "生来就有"),
            "她放下来手，望着远处。" to rule("typo", "放下来手", "放下了手"),
            "那孩子双脸通红，低下了头。" to rule("typo", "双脸通红", "双颊通红"),
            "就要那块铁定子，你舍不舍得？" to rule("typo", "那块铁定子", "那块定子"),
            "“这个交给你，”主指着远处的天使，“小心拿好。”" to rule("typo", "主指着", "指着"),
            "嬷嬷膝下两个好孩子：小玉珠和徐夫人，亲上加亲嘛。" to rule("typo", "小玉珠", "玉珠"),
            "她双手交叉摆在眼前，想挡住阳光。" to rule("typo", "摆在眼前", "摆在胸前"),
            "他转身问起了来龙去脉。" to rule("typo", "问起了", "问起他"),
            "“我也可以去看看嘛？”" to rule("typo", "看看嘛", "看看吗"),
            "师兄端着茶陪她坐在窗边。" to rule("typo", "师兄端着", "师哥端着"),
            "那小孩死也不肯从门里出来。" to rule("typo", "死也不肯", "死活不肯"),
            "女孩便得寸进尺，央求再多看一会儿。" to rule("typo", "便得寸进尺", "变得寸进尺"),
            "他们两天前从木制小镇回来。" to rule("typo", "木制小镇", "木质小镇"),
            "PS：我出门后猫跑出来，线又咬了。" to rule("typo", "线又咬了", "线又被咬了"),
            "她在骑扫帚到了一楼后，去敲门了。" to rule("typo", "在骑扫帚", "骑扫帚"),
            "这事就不说了，问题在于他根本没来过。" to rule("typo", "就不说了", "就不错了"),
            "她向他投去鄙弃的眼神。" to rule("typo", "鄙弃", "鄙夷"),
            "这意味着能出来就不是碰巧。" to rule("typo", "意味着能出来", "意味着出来"),
            "她转身躲避，容那孩子飞过，在身子经过的刹那又伸出右手。" to
                rule("typo", "容那孩子飞过", "让那孩子飞过"),
            "他说这类机会大把得有。" to rule("typo", "大把得有", "大把都有"),
            "和队友*2三排，很快就匹配上了。" to rule("noise", "队友*2", "队友"),
            "斯巴拉西！不愧是把大家腐乳了的前辈！" to rule("typo", "腐乳了", "俘乳了"),
            "能把握的距离只在剑能触及的地方。" to rule("typo", "能把握", "她能把握"),
        )
        for ((original, rewrite) in examples) {
            assertEquals(original, clean(AiPurifyInput(1, original), listOf(rewrite), listOf(rewrite)))
        }
    }

    @Test
    fun dropsASeparatedGroupIdentifierWithoutConsumingDialogueIndent() {
        val label = "YI磷伊⑦罒务久私鸠八QUN"
        val row = AiPurifyInput(1, "　" + label + "　“你回来啦。”")
        val draft = rule("noise", label + "　", "")
        assertEquals("　　“你回来啦。”", clean(row, listOf(draft), emptyList()))
        val ordinary = AiPurifyInput(1, "Team-QUN　“准备好了。”")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
    }

    @Test
    fun leavesBothEllipsesWhenRemovingAnInterleavedGroupAdvertisement() {
        val row = AiPurifyInput(1, "…⒉ 零把污 另〯 就衤三熘玖〲群聊…")
        assertEquals("……", clean(row, listOf(rule("ad", row.input, "")), emptyList()))
        val divider = AiPurifyInput(1, "……")
        assertEquals(divider.input, clean(divider, emptyList(), emptyList()))
    }

    @Test
    fun narrowsWatermarksThatSplitAWordAndPreservesTheOutlyingSpace() {
        val lostCode = "伍⑴旗捌爸4`零奇瘤一裠"
        val lost = AiPurifyInput(1, "遇到走" + lostCode + "丢的人，请及时联系家属。")
        val tooWide = rule("ad", "走" + lostCode + "丢的", "的")
        assertEquals("遇到走丢的人，请及时联系家属。", clean(lost, listOf(tooWide), emptyList()))

        val timingCode = "峮印貳\$零<san 亻尔令霓s i爸"
        val afternoon = AiPurifyInput(1, "等到原定时间，直到下 " + timingCode + "午小李放学，才见到了他。")
        assertEquals("等到原定时间，直到下 午小李放学，才见到了他。", clean(afternoon, emptyList(), emptyList()))
    }

    @Test
    fun retainsTheDayCounterAndFinishesAnIndependentlyMarkedTodayPhrase() {
        val raw = "那猪刚鬣在㈡洞中踱步9半天，疑⒋惑自０语:“怪！⒋怪！怪！③莫不是老猪今五日干太多活6饿昏肆了眼，怎见得山里来了个女菩萨。”"
        val restored = "那猪刚鬣在洞中踱步半天，疑惑自语:“怪！怪！怪！莫不是老猪今日干太多活饿昏了眼，怎见得山里来了个女菩萨。”"
        assertEquals(restored, clean(AiPurifyInput(1, raw), listOf(rule("noise", raw, restored)), emptyList()))
        val counter = AiPurifyInput(1, "他今五日未归，这是横渡之后的正常时间。")
        assertEquals(counter.input, clean(counter, emptyList(), emptyList()))
    }

    @Test
    fun dropsAFramedDistributorCodeWithoutChangingItsNeighboringText() {
        val code = "靈梦瘤笼弍貳⒊俬爸罢事"
        val embedded = AiPurifyInput(1, "她抓紧${code}魔杖，说不出一句话。")
        val partial = rule("noise", code.dropLast(1), "")
        assertEquals("她抓紧魔杖，说不出一句话。", clean(embedded, listOf(partial), emptyList()))
        val leading = AiPurifyInput(1, "峮瘤坝韭物紦林师铃⑸　我还没说完呢。")
        assertEquals("　我还没说完呢。", clean(leading, emptyList(), emptyList()))
        val ordinary = AiPurifyInput(1, "林老师的节目⑸　我们还没看完呢。")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
    }

    @Test
    fun removesNumberedWatermarkBoundariesWithIndependentContext() {
        val numberedFooter = "（二）⑼龄wu衫捌起引山qun"
        val partial = rule("noise", numberedFooter, "（二）")
        val complete = AiPurifyInput(1, "梦里也会有阴影。$numberedFooter")
        assertEquals("梦里也会有阴影。", clean(complete, listOf(partial), emptyList()))
        val leading = AiPurifyInput(
            1, "九想到这里，他暗暗松了一口气。", before = "⑵若是没能抓住这一回……", after = "④“也罢。”",
        )
        assertEquals("想到这里，他暗暗松了一口气。", clean(leading, emptyList(), emptyList()))
        val numberInProse = AiPurifyInput(1, "想到这里，他暗暗松了一口气。")
        assertEquals(numberInProse.input, clean(numberInProse, emptyList(), emptyList()))
    }

    @Test
    fun retainsTheExplicitlyIntroducedNameOfACharacter() {
        val action = AiPurifyInput(1, "冷风吹过，网端起手边的酒杯。")
        val rows = listOf(action, AiPurifyInput(2, "这是恶魔·网的习惯。"))
        val rewrite = rule("typo", "网端起", "她端起")
        val plan = AiPurifyEdits.primary(rows, listOf(rewrite))
        val decisions = plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") }
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(decisions))
        assertEquals(action.input, AiPurifyEdits.apply(action.input, edits.filter { it.id == 1 }))
    }

    @Test
    fun repairsUnambiguousPunctuationAndKeepsPairedDialogue() {
        val row = AiPurifyInput(1, "小狗趴了下来，呜呜嗷嗷。”", before = "“别担心。”", after = "“它怎么了？”")
        assertEquals("小狗趴了下来，呜呜嗷嗷。", clean(row, emptyList(), emptyList()))
        val paired = row.copy(input = "小狗趴了下来，“呜呜嗷嗷。”")
        assertEquals(paired.input, clean(paired, emptyList(), emptyList()))
        assertEquals("他们都睡了。", clean(AiPurifyInput(1, "他们都睡了。。"), emptyList(), emptyList()))
    }

    @Test
    fun onlyCompletesClearProseFromTheOriginalClause() {
        val examples = listOf(
            "她对未来充满期待，不会可以思考，期待着新的生活。" to
                "她对未来充满期待，不会刻意思考，期待着新的生活。",
            "她写完后晒干了也给晒进了信封。" to "她写完后晒干了也给塞进了信封。",
            "“请帮忙分掉啦，终于点的太多了。”" to "“请帮忙分掉啦，点得太多了。”",
            "背后看的清楚，墙上还挂了一幅画。" to "背后看得清楚，墙上还挂了一幅画。",
            "某个清晨，小王在清晨因为闹钟的铃声醒来。" to "某个清晨，小王因为闹钟的铃声醒来。",
            "她用了揉了揉眼睛，赶走了困意。" to "她揉了揉眼睛，赶走了困意。",
            "这办法对他来稍微有些困难了。" to "这办法对他来说稍微有些困难了。",
            "不像那次，将鬼故事时老师差点笑出声。" to "不像那次，讲鬼故事时老师差点笑出声。",
            "心里默念着没办法，就小王从屋子里拿了一把伞。" to "心里默念着没办法，小王就从屋子里拿了一把伞。",
            "他说要回去学拿法语字典了，因为看不懂这封信。" to "他说要回去拿法语字典了，因为看不懂这封信。",
            "能够精灵、巫师等混在一起的，都不是普通人。" to "能够和精灵、巫师等混在一起的，都不是普通人。",
            "她抬起头，撇了一眼门外，随即低头写信。" to "她抬起头，瞥了一眼门外，随即低头写信。",
            "她表现得和如猫见了猫薄荷的，飞奔过来。" to "她表现得如猫见了猫薄荷的，飞奔过来。",
            "她转身开灯，这个动作小林出现在她眼角余光的范围内。" to "她转身开灯，这个动作让小林出现在她眼角余光的范围内。",
            "女孩完全矜持和羞涩的意思，主动凑过来，全没有猫咪的矜持。" to
                "女孩完全没有矜持和羞涩的意思，主动凑过来，全没有猫咪的矜持。",
            "只见院前那颗书落下的叶子随风飘走。" to "只见院前那棵树落下的叶子随风飘走。",
            "我过去问有感觉哪里不舒服，他没有反应。" to "我过去问感觉哪里不舒服，他没有反应。",
            "我过去问有没有感觉哪里不舒服，他没有反应。" to "我过去问有没有感觉哪里不舒服，他没有反应。",
            "跑步属于剧烈运动，相当于剧烈运了四个多小时，累是正常的。" to
                "跑步属于剧烈运动，相当于剧烈运动了四个多小时，累是正常的。",
            "相到这里，小周忽然叹了口气。" to "想到这里，小周忽然叹了口气。",
        )
        for ((original, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, original), emptyList(), emptyList()))
        }
    }

    @Test
    fun restoresARepeatedRankWhenNearbyRowsCorroborateTheTitle() {
        val row = AiPurifyInput(3, "黄风大风闻言转过身来。")
        val rows = listOf(
            AiPurifyInput(1, "黄风大王从门口进来。"),
            AiPurifyInput(2, "她压低声音对黄风大王说了几句。"),
            row,
            AiPurifyInput(4, "黄风大王叫人将茶杯端了出去。"),
        )
        val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList()), AiPurifyReviewReply())
        assertEquals("黄风大王闻言转过身来。", AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }))
        assertEquals(row.input, clean(row, emptyList(), emptyList()))
    }

    @Test
    fun readsOnlyKnownEditTypeAliasesInReviewReplies() {
        val reply = AiPurifyHelper.parseReviewOutput(
            """
            {"narrow":[{"key":"p1","rules":[{"type":"错字","old":"将鬼故事","new":"讲鬼故事"}]}],
             "additional":[{"id":2,"type":"punct","old":"厨房、","new":"厨房。"},
                           {"id":3,"type":"其它","old":"线","new":"电线"}]}
            """.trimIndent(),
        )
        assertEquals("typo", reply.decisions.orEmpty().single()?.rules.orEmpty().single()?.type)
        assertEquals(listOf("typo", "其它"), reply.additional.orEmpty().map { it?.type })
        assertEquals("noise", AiPurifyHelper.parseRuleOutput("""{"r":[{"i":1,"t":"n","o":"⑥","n":""}]}""").single().type)
    }

    @Test
    fun usesMarkedAdjacentRowsToCleanDialogueAndVerseBoundaries() {
        val rows = listOf(
            AiPurifyInput(1, "叁女孩拍了拍手。"),
            AiPurifyInput(2, "０“真的么？”"),
            AiPurifyInput(3, "五“我可没说谎。”"),
            AiPurifyInput(4, "他一抬头，就只见他——8"),
            AiPurifyInput(5, "头悬珠玉冕旒，满面尽是悲容舞"),
            AiPurifyInput(6, "身披锦衣龙袍，脊梁却是趋躬。柒"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals("“我可没说谎。”", AiPurifyEdits.apply(rows[2].input, edits.filter { it.id == 3 }))
        assertEquals("他一抬头，就只见他——", AiPurifyEdits.apply(rows[3].input, edits.filter { it.id == 4 }))
        assertEquals(rows[4].input, clean(rows[4], emptyList(), emptyList()))
    }

    @Test
    fun usesArrivalAndReleaseCluesOnlyWhenNearbyActionsConfirmThem() {
        val arrival = AiPurifyInput(3, "他其实也知道取经人早晚回来，是以一直都在准备。")
        val release = AiPurifyInput(6, "她一把将小林推来，端起茶杯走到旁边的桌前。")
        val context = listOf(
            AiPurifyInput(1, "你等的取经人已经到了。"),
            AiPurifyInput(2, "实在没想到，他们会来的这般快。"),
            arrival,
            AiPurifyInput(4, "她走到小林面前，抓着他的衣领。"),
            AiPurifyInput(5, "师父抬手阻止，让两人都坐下来。"),
            release,
            AiPurifyInput(7, "他看向一旁的小林，请他坐下。"),
        )
        assertEquals(
            listOf(arrival.id to "会", release.id to "开"),
            AiPurifySourceEvidence.groundedWording(context).map { it.id to it.new },
        )
        assertEquals(emptyList<AiPurifyEdit>(), AiPurifySourceEvidence.groundedWording(listOf(arrival, release)))
    }

    @Test
    fun doesNotApplyTheSameCharacterFromAdjacentSourceAndReviewCorrections() {
        val input = AiPurifyInput(1, "听到他番话，夏暖暖点了点头，随后说了声好好。")
        val review = listOf(rule("typo", "听到他番话", "听到这番话"))
        assertEquals("听到他这番话，夏暖暖点了点头，随后说了声好好。", clean(input, emptyList(), review))
    }

    @Test
    fun extendsConfirmedCodeOnlyWhenNearbyOriginalTextSupportsThePlaceName() {
        val code = """∈∥娸辘六〉∷⑶娰"'泀♀＂洱Yｕe费群〕×："""
        val input = AiPurifyInput(3, "三捌悟${code}星洞外，看着面前早已打开的山门，她叹了口气。")
        fun finish(context: AiPurifyInput, detected: String = code): String? {
            val proposal = rule("noise", detected, "").copy(id = input.id)
            val rows = listOf(context, input)
            val plan = AiPurifyEdits.primary(rows, listOf(proposal))
            val reply = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
            return AiPurifyEdits.apply(input.input, AiPurifyEdits.finish(rows, plan, reply).filter { it.id == input.id })
        }
        val context = AiPurifyInput(1, "回三星洞的路并不近。")
        val expected = "三星洞外，看着面前早已打开的山门，她叹了口气。"
        assertEquals(expected, finish(context))
        assertEquals(expected, finish(context, code.drop(2)))
        assertEquals("三捌悟星洞外，看着面前早已打开的山门，她叹了口气。", finish(AiPurifyInput(1, "回云雾山的路并不近。")))
    }

    @Test
    fun keepsOriginalUnitDegreeTitleAndActionWhenTheyMakeSense() {
        for ((source, old, replacement) in listOf(
            Triple("步行速度得到结果是八十迈。", "八十迈", "八十码"),
            Triple("我的资料也很少，所以说都不了解。", "都不了解", "都不太了解"),
            Triple("他不愤道：“凭什么？”", "不愤", "不忿"),
            Triple("蹲伏在鞋子上面的兔子跳了下来。", "蹲伏", "蹲"),
            Triple("“是的，师匠，另外什么是语法？”", "师匠", "师父"),
            Triple("这样影响会很恶劣吗？", "恶劣吗", "恶劣嘛"),
        )) {
            val input = AiPurifyInput(1, source)
            val draft = listOf(rule("typo", old, replacement))
            assertEquals(source, clean(input, emptyList(), draft))
            assertEquals(source, clean(input, draft, draft))
        }
    }

    @Test
    fun narrowsTheParticleGuardToLegitimateWordBoundaries() {
        val repeated = AiPurifyInput(1, "那段往事，如今也了了结了。")
        val distinct = AiPurifyInput(1, "我找到了了结旧事的办法。")
        val proposals = listOf(rule("typo", "了了结", "了结"))
        assertEquals("那段往事，如今也了结了。", clean(repeated, proposals, proposals))
        assertEquals(distinct.input, clean(distinct, proposals, proposals))
    }

    @Test
    fun confirmsAnExtraAdverbParticleThroughNearbyMentionsOfTheSubject() {
        val first = AiPurifyInput(1, "好奇的春水萝伸出了手。")
        val second = AiPurifyInput(2, "后来，春水萝挑了几张图。")
        val input = AiPurifyInput(3, "春水萝地围绕着人偶转了两圈。")
        val adverb = AiPurifyInput(4, "她欢快地围绕着人偶转了两圈。")
        val rows = listOf(first, second, input, adverb)
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals(listOf(AiPurifyEdit(3, 3, "地", "", "typo")), edits)
    }

    @Test
    fun keepsTheOriginalDeterminerWhenTheAcceptedCodeHadHiddenItFromReview() {
        val code = "肿ˇ〕ｚＨＵaｎqUn：鳩￣□死◎⑧℃∶栮㈣仨钐琳5"
        val input = AiPurifyInput(1, "他这会儿那" + code + "叫一个得意。")
        val proposals = listOf(rule("noise", code, ""), rule("typo", "叫一个得意", "那叫一个得意"))
        assertEquals("他这会儿那叫一个得意。", clean(input, proposals, proposals))
    }

    @Test
    fun locatesEncodedSearchTextBetweenTheDoorAndItsDirection() {
        val input = AiPurifyInput(1, "洞门ＳＯｕｓUｏ:啾㈣〕杷②俬㈢】‘三獜‘武外，众妖齐齐愣神。")
        assertEquals("洞门外，众妖齐齐愣神。", clean(input, emptyList(), emptyList()))
    }

    @Test
    fun preservesTheConditionWhileRestoringAnAddressConfirmedByTheNextReply() {
        val text = "店小二端菜上桌，出声道：“小若是无地方可去，明天可以去南城门。”"
        val input = AiPurifyInput(1, text)
        val next = AiPurifyInput(2, "店小二笑着解释道：“小姐有所不知。”")
        val rows = listOf(input, next)
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val additional = listOf(rule("typo", "小若", "小姐"))
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(additional = additional))
        assertEquals(text.replace("小若", "小姐若"), AiPurifyEdits.apply(input.input, edits))
    }

    @Test
    fun restoresTheWholeWordWhenAnOverbroadReplyIncludesItsLastCharacter() {
        val code = "中*〉轉≤-羣≠≯：哎臼思，〇４仨¤☆鵡♂☆柳思"
        val input = AiPurifyInput(1, "这个时候，有徒儿开" + code + "口问道：")
        val additional = listOf(rule("noise", code + "口", ""))
        assertEquals("这个时候，有徒儿开口问道：", clean(input, emptyList(), additional))
    }

    @Test
    fun restoresAQuestionWordSplitByASignedCodeWithOneEnclosedDigit() {
        val input = AiPurifyInput(1, "她又多了些念头，有一为什凌梦伊II磷叄亻尔玲⑦私坝么不能有二呢？")
        assertEquals("她又多了些念头，有一为什么不能有二呢？", clean(input, emptyList(), emptyList()))
    }

    @Test
    fun preservesAnExplicitZeroThatTheNarratorUsesAsAnEarlierReading() {
        val input = AiPurifyInput(1, "十分钟前还是0的数字，计算后是两位数，一秒一次就是580-590。")
        val removal = listOf(rule("noise", "还是0的数字", "还是的数字"))
        assertEquals(input.input, clean(input, emptyList(), emptyList()))
        assertEquals(input.input, clean(input, removal, removal))
    }

    @Test
    fun retainsTheSpokenNameWhenTheNarrationConfirmsTheFullName() {
        val dialogue = AiPurifyInput(1, "她轻声答道：“知明，喜欢。”")
        val rows = listOf(dialogue, AiPurifyInput(2, "夏知明笑了起来。"), AiPurifyInput(3, "门外有人唤夏知明。"))
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val review = AiPurifyReviewReply(additional = listOf(rule("typo", "知明", "知道")))
        assertEquals(dialogue.input, AiPurifyEdits.apply(dialogue.input, AiPurifyEdits.finish(rows, plan, review)))
    }

    @Test
    fun removesTheSignedNumberFromAnInterruptedPredicateAfterReviewKeepsIt() {
        val code = "(LIN〱G 梦鳍〝②〣衤三令斯⑨⑺珊司"
        val input = AiPurifyInput(1, "这座城堡属" + code + "于危楼，几年后就该塌了。")
        val initial = listOf(rule("noise", "属" + code + "于危楼", "属于危楼"))
        val rows = listOf(input)
        val plan = AiPurifyEdits.primary(rows, initial)
        val review = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "keep") })
        assertEquals("这座城堡属于危楼，几年后就该塌了。", AiPurifyEdits.apply(input.input, AiPurifyEdits.finish(rows, plan, review)))
    }

    @Test
    fun completesDistributedSearchLabelAndPreservesSentencePunctuation() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：294043564\n正文",
        ))
        val sentences = listOf("“莫急。”", "“师父！”", "只留下最后一句话——", "“切莫声张。”", "“徒儿不敢忘！”",
            "他说完就走了。", "他喊道:", "“尽管去！”", "另一位回应道：", "“好。”", "“明天见～”",
            "大家很快散去。", "屋外无人。", "门后，他笑着摇头～")
        val suffixes = listOf("搜", "索", "q", "群", "：", "贰", "⒐", "⑷", "〇", "④", "彡", "5", "liu", "寺")
        val rows = sentences.zip(suffixes).mapIndexed { index, (text, suffix) -> AiPurifyInput(index + 1, text + suffix) }
        val plan = AiPurifyEdits.primary(rows, emptyList(), book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book)
        assertEquals(sentences, rows.map { row -> AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }) })
        assertTrue(book.confirmParagraphSuffixes(rows.dropLast(1)) { _, _ -> true }.isEmpty())
        val missingLabelRow = book.confirmParagraphSuffixes(rows.filterNot { it.id == 3 }) { _, _ -> true }
        assertEquals(suffixes.drop(5), missingLabelRow.map { it.old })
        val bookWithDifferentNumber = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：857663442\n正文",
        ))
        assertEquals(suffixes.toSet(), bookWithDifferentNumber.confirmParagraphSuffixes(rows) { _, _ -> true }
            .map { it.old }.toSet())
        assertTrue(bookWithDifferentNumber.confirmParagraphSuffixes(rows.dropLast(1)) { _, _ -> true }.isEmpty())
        assertTrue(bookWithDifferentNumber.confirmParagraphSuffixes(rows.drop(5)) { _, _ -> true }.isEmpty())
    }

    @Test
    fun completesStampedNumberWithJoinedRomanAndSplitHanDigits() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n外群：120320748\n正文",
        ))
        val code = "〘吆亻尔球厁IIling⑺师》芭靈梦"
        val row = AiPurifyInput(1, "他就是天${code}界之主。")
        val plan = AiPurifyEdits.primary(listOf(row), emptyList(), book)
        val verified = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), book)
        assertEquals("他就是天界之主。", AiPurifyEdits.apply(row.input, verified))
        val wrongNumber = row.copy(input = row.input.replace("⑺", "⑹"))
        assertTrue(book.confirmStampedNumbers(wrongNumber, Regex("靈梦")).isEmpty())
    }

    @Test
    fun preservesBothProseEdgesAroundACompleteMaskedTransferCode() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：1007691436\n正文",
        ))
        val code = "肿∧。ＺHＵａNQＵｎ:一←⌒〇〇±七六″〈九一》四三六"
        val row = AiPurifyInput(1, "县令顿时一喜$code，连忙起身。")
        val overbroad = rule("noise", "喜$code，连忙", "")
        val rows = listOf(row)
        val plan = AiPurifyEdits.primary(rows, listOf(overbroad), book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(additional = listOf(overbroad)), book)
        assertEquals("县令顿时一喜，连忙起身。", AiPurifyEdits.apply(row.input, edits))
    }

    @Test
    fun keepsQuestionMarkAfterBookCodeWithAnOpeningSkirtLabel() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n外群：208509369\n正文",
        ))
        val row = AiPurifyInput(1, "为什么会有愤怒呢帬（二 ）笼扒呜零⑼ （三）^陆揪？")
        val plan = AiPurifyEdits.primary(listOf(row), emptyList(), book)
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), book)
        assertEquals("为什么会有愤怒呢？", AiPurifyEdits.apply(row.input, edits))
    }

    @Test
    fun preservesClassifiersAndPrepositionsBesideVerifiedCodes() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【灵梦】整理\n每日更新来自小说群\n外群：517880761\n正文",
        ))
        val code = "QUN⒌意柒〝岜⒏淋起镏印"
        val a = AiPurifyInput(1, "分歧的两${code}点双方各占一个。")
        val b = AiPurifyInput(2, "而在这个八时候，车开了过来。")
        val rules = listOf(rule("noise", "${code}点", ""), AiPurifyRuleCandidate(2, "noise", "在", ""))
        val rows = listOf(a, b)
        val plan = AiPurifyEdits.primary(rows, rules, book)
        val review = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        val edits = AiPurifyEdits.finish(rows, plan, review, book)
        assertEquals("分歧的两点双方各占一个。", AiPurifyEdits.apply(a.input, edits.filter { it.id == 1 }))
        assertTrue(edits.none { it.id == 2 && it.old == "在" })
    }

    @Test
    fun keepsDividerInACompleteBookNumberSplitAcrossParagraphBeginnings() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：1007691436\n正文",
        ))
        val tokens = listOf("⑴", "跉", "〇", "奇", "⑥", "９", "1", "咝", "san", "柳")
        val source = listOf("朝阳之下——", "“你好。”", "“嗯？”", "“求道难吗？”", "“师父说过。”", "“……”", "天空中。",
            "————————", "灵台方寸山。", "静室之中。")
        val rows = source.zip(tokens).mapIndexed { index, (text, token) -> AiPurifyInput(index + 1, token + text) }
        val plan = AiPurifyEdits.primary(rows, emptyList(), book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book)
        assertEquals(source, rows.map { row -> AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }) })
        assertTrue(book.confirmParagraphPrefixes(rows.dropLast(1)) { _, _ -> true }.isEmpty())
    }

    @Test
    fun preservesColloquialLoopholesAndPessimisticWordplay() {
        val source = AiPurifyInput(1, "这次实属钻了漏子，大家还这么懒散，未来可寄。")
        val synonyms = listOf(rule("typo", "钻了漏子", "钻了空子"), rule("typo", "未来可寄", "未来可期"))
        assertEquals(source.input, clean(source, synonyms, synonyms))
        val alternative = source.copy(input = "他不知是原本如此，还是事情变了，见她这幅模样才松了口气。")
        val changes = listOf(rule("typo", "不知是", "不只是"), rule("typo", "这幅", "这副"))
        assertEquals(alternative.input, clean(alternative, changes, changes))
        val joking = source.copy(input = "抱起魔女打了几下鼙鼓，大家笑了。")
        val literal = listOf(rule("typo", "鼙鼓", "屁股"))
        assertEquals(joking.input, clean(joking, literal, literal))
        val poem = source.copy(input = "世尊金象貌臻臻，天子玉容威烈烈。")
        val modernized = listOf(rule("typo", "金象", "金像"))
        assertEquals(poem.input, clean(poem, modernized, modernized))
        val uncertain = source.copy(input = "她不只是原本这样，还是因为吊着久了变成这样的。")
        assertEquals("她不知是原本这样，还是因为吊着久了变成这样的。", clean(uncertain, emptyList(), emptyList()))
        val additive = source.copy(input = "来的不只是原本约好的她，还是另一位朋友。")
        assertEquals(additive.input, clean(additive, emptyList(), emptyList()))
    }

    @Test
    fun appliesReviewedGrammarRepairsOnlyWithinTheConfirmedSpan() {
        val examples = listOf(
            Triple("她只是睡梦中随口说的的，醒来就忘了。", "说的的", "说的"),
            Triple("他回了家，=不久后，便又出门了。", "，=不久后", "，不久后"),
            Triple("我只能能慢慢适应，一切总会好起来。", "只能能", "只能"),
            Triple("因为做得事情太多了，反而累坏了自己。", "做得事情", "做的事情"),
            Triple("和她擅长地家常领域不同，专业做法更繁琐。", "擅长地家常领域", "擅长的家常领域"),
            Triple("只有要一两次这样的时候，她就会让步。", "只有要", "只要有"),
            Triple("他喝斥一声，待看热闹的人群之后，快步上前。", "人群之后", "人群散去之后"),
            Triple("他摇了摇扇一子笑道：“大家好。”", "扇一子", "扇子"),
        )
        for ((text, original, replacement) in examples) {
            val correction = listOf(rule("typo", original, replacement))
            assertEquals(text.replace(original, replacement), clean(AiPurifyInput(1, text), correction, correction))
        }
        val equation = AiPurifyInput(1, "得到 A=2，不久后，再验证 B=2。")
        val wrong = listOf(rule("typo", "A=2", "A2"))
        assertEquals(equation.input, clean(equation, wrong, wrong))
    }

    @Test
    fun repairsOnlyExplicitlyInterruptedDialogueBoundaries() {
        val question = AiPurifyInput(1, "“这些鸟兽已经散吧了零夏知明看着眼前的经书顿时发问。")
        assertEquals("“这些鸟兽已经散了吧？”夏知明看着眼前的经书顿时发问。", clean(question, emptyList(), emptyList()))
        val clear = question.copy(input = "“这些鸟兽已经散了吧？”夏知明看着眼前的经书顿时发问。")
        assertEquals(clear.input, clean(clear, emptyList(), emptyList()))
        val dot = question.copy(input = "他笑道:“.各位可曾听说？”")
        assertEquals("他笑道:“各位可曾听说？”", clean(dot, emptyList(), emptyList()))
        val spoken = question.copy(input = "她开⒎口问道:“有事吗？”")
        val overbroad = listOf(rule("noise", "开⒎口问道", "开口道"))
        assertEquals("她开口问道:“有事吗？”", clean(spoken, overbroad, overbroad))
    }

    @Test
    fun clearsACompleteMarkedPrefixNumberAcrossNarrationAndVerse() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：857663442\n正文",
        ))
        val tokens = listOf("八", "务", "⑺", "⑥", "陆", "伞", "⒋", "私", "⒉")
        val prose = listOf("时光流转。", "某个夏日清晨。", "头戴星冠。", "足履云鞋。", "粉面含笑。",
            "颜若娇花。", "貌比洛神。", "总结:相貌非凡。", "看到来人，二人吃了一惊。")
        val rows = prose.zip(tokens).mapIndexed { index, (text, token) -> AiPurifyInput(index + 1, token + text) }
        assertEquals(tokens, book.confirmParagraphPrefixes(rows) { _, _ -> true }.map { it.old })
        assertTrue(book.confirmParagraphPrefixes(rows.dropLast(1)) { _, _ -> true }.isEmpty())
    }

    @Test
    fun recognizesAnEncodedExchangeLabelOnlyWithTheCompleteBookNumber() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：857663442\n正文",
        ))
        val code = "焦榴’「ｑuN：八‰〓⒌！√⒎}⑹？♂辘san肆→：㈣、.⒉"
        val row = AiPurifyInput(1, "她忙是${code}跑步上前。")
        val plan = AiPurifyEdits.primary(listOf(row), emptyList(), book)
        val confirmed = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), book)
        assertEquals("她忙是跑步上前。", AiPurifyEdits.apply(row.input, confirmed))
        assertTrue(book.confirmLabeledNumbers(row.copy(input = row.input.replace("⒌", "⒏"))).isEmpty())
    }

    @Test
    fun keepsAnAnchoredNoOpAsAReviewHintWithoutApplyingIt() {
        val row = AiPurifyInput(1, "她只能一个人在哪里空想。")
        val hint = rule("typo", "在哪里空想", "在哪里空想")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(hint))
        val ticket = plan.tickets.single()
        assertTrue(ticket.edits.isEmpty())
        assertTrue(ticket.observations.any { "没给出改动" in it })
        assertTrue(AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply()).isEmpty())
        val reviewRows = AiPurifyEdits.reviewInputs(listOf(row), plan)
        val agreement = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(ticket.key, "agree")))
        assertEquals(
            listOf(AiPurifyReviewDecision(ticket.key, "keep")),
            AiPurifyHelper.coveredReviewDecisions(reviewRows, agreement),
        )
        val correction = AiPurifyReviewDecision(ticket.key, "narrow", listOf(rule("typo", "在哪里空想", "在那里空想")))
        assertEquals(listOf(correction), AiPurifyHelper.coveredReviewDecisions(reviewRows, AiPurifyReviewReply(listOf(correction))))
        val repeated = row.copy(input = "她在哪里空想，就在哪里空想。")
        assertTrue(AiPurifyEdits.primary(listOf(repeated), listOf(hint)).tickets.isEmpty())
    }

    @Test
    fun asksReviewToCheckTheActorWithoutChangingTheQuotedName() {
        val rows = listOf(
            AiPurifyInput(1, "到了湖边，苏晴不禁停了脚步。"),
            AiPurifyInput(2, "她想到了朋友。"),
            AiPurifyInput(3, "这么一想，方舟做好了路人答她“方舟是谁”的准备。"),
            AiPurifyInput(4, "“我找的人叫方舟，你认识她吗？”"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val ticket = plan.tickets.single { it.rowId == 3 }
        assertTrue(ticket.observations.any { "苏晴不禁" in it && "我找的人叫方舟" in it })
        val context = plan.identityChecks.getValue(ticket.edits.single())
        assertTrue("苏晴不禁" in context.before && "我找的人叫方舟" in context.after)
        assertTrue(AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).isEmpty())
        val verdict = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(ticket.key, "agree")))
        val confirmed = AiPurifyEdits.finish(rows, plan, verdict)
        assertEquals("这么一想，苏晴做好了路人答她“方舟是谁”的准备。", AiPurifyEdits.apply(rows[2].input, confirmed))
        val split = rows.map { if (it.id == 2) it.copy(input = "……") else it }
        assertTrue(AiPurifySourceEvidence.characterIdentityChecks(split).isEmpty())
    }

    @Test
    fun validatesBothExtractedIdentitiesAgainstSource() {
        val edit = AiPurifyEdit(3, 5, "方舟", "苏晴", "typo")
        val after = "“您找方舟院长吗？”\n“我找的人叫方舟，你认识她吗？”"
        val votes = AiPurifyHelper.parseIdentityDecisions(
            """{"r":[[1,"苏晴","方舟"],[2,null,"方舟"],[3,"苏晴","方舟院长"],[4,"苏晴","方舟"],[4,"方舟","方舟"],[5,42,"方舟"]]}""",
        )
        assertEquals(setOf(1, 2, 3), votes.keys)
        val confirmed = votes.filterValues { (actor, target) ->
            AiPurifySourceEvidence.confirmsCharacterIdentity(edit, after, actor, target)
        }
        assertEquals(setOf(1, 3), confirmed.keys)
        assertTrue(!AiPurifySourceEvidence.confirmsCharacterIdentity(edit, after, "苏晴", "方舟长老"))
        assertTrue(!AiPurifySourceEvidence.confirmsCharacterIdentity(edit, after, "苏晴", "院长"))
    }

    @Test
    fun learnsAScatteredPrefixNumberOnlyFromDifferentSourceSpellings() {
        val header = "本书由【雨寒】整理\n每日更新来自小说群\n外群：857663442\n"
        val first = "宝剑蒙尘sＯＵsUo:9☆＊482、43∈《3｜05。"
        val second = "一路9⒋≌—㈧◎%㈡√㈣}〉33∏§岭⑤SｏUＳuO：朝着天河冲了出去。"
        val gap = "正文。\n".repeat(22)
        val tokens = listOf("鸠", "si", "跁", "樲", "澌", "叁", "⑶", "0", "五")
        val prose = listOf("虚窗静室。", "修竹梅花。", "桥边见一石碣。", "而在这个时候。", "声音回荡。",
            "喔～", "无数的猴子。", "“噗嗤～”", "……")
        val rows = prose.zip(tokens).mapIndexed { index, (text, token) -> AiPurifyInput(index + 1, token + text) }
        fun load(tail: String) = checkNotNull((header + first + "\n" + gap + tail).reader().buffered().use {
            AiPurifyBookWatermarks.fromLocalText(it)
        })
        val confirmed = load(second)
        val plan = AiPurifyEdits.primary(rows, emptyList(), confirmed)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), confirmed)
        assertEquals(prose, rows.map { row -> AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }) })
        assertEquals("宝剑蒙尘。", AiPurifyEdits.apply(first, confirmed.confirmLabeledNumbers(AiPurifyInput(1, first))))
        assertTrue(confirmed.confirmParagraphPrefixes(rows.dropLast(1)) { _, _ -> true }.isEmpty())
        assertTrue(load(first.lowercase()).confirmParagraphPrefixes(rows) { _, _ -> true }.isEmpty())
        assertTrue(load(second.replace("岭", "伍")).confirmParagraphPrefixes(rows) { _, _ -> true }.isEmpty())
        val ordinary = "sousuo:948243305。"
        assertTrue(confirmed.confirmLabeledNumbers(AiPurifyInput(1, ordinary)).isEmpty())
    }

    @Test
    fun keepsTheAttestedHorsePhraseAndRemovesAdjacentNoise() {
        val row = AiPurifyInput(1, "只见天马们皆是泯耳攒蹄⒊凑了过来。")
        val change = rule("typo", "泯", "抿")
        val noise = rule("noise", "蹄⒊凑", "蹄凑")
        assertEquals("只见天马们皆是泯耳攒蹄凑了过来。", clean(row, listOf(change, noise), listOf(change, noise)))
    }

    @Test
    fun keepsOrdinaryCountsUnlessTheDialogueHasAnExactWatermarkFingerprint() {
        val edition = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：294043564\n正文",
        ))
        val raw = "城门②之外，夏知９明靠在女孩４肩头，等〇青心找了4块青石坐⑶下后方才开口伍问了一句⑥:４＿「"
        val row = AiPurifyInput(1, raw, after = "“青心，为什么来这里？”")
        fun cleaned(input: AiPurifyInput): String {
            val plan = AiPurifyEdits.primary(listOf(input), emptyList(), edition)
            return checkNotNull(AiPurifyEdits.apply(input.input, AiPurifyEdits.finish(listOf(input), plan, AiPurifyReviewReply(), edition)))
        }
        assertEquals("城门之外，夏知明靠在女孩肩头，等青心找了块青石坐下后方才开口问了一句:「", cleaned(row))
        assertTrue("4块" in cleaned(row.copy(after = "接着便走了。")))
        assertTrue("5块" in cleaned(row.copy(input = raw.replace("4块", "5块"))))
        assertTrue("4块" in cleaned(row.copy(input = raw.replace("找了4块青石坐⑶下", "数了4块青石坐⑶下"))))
    }

    @Test
    fun recoversAnObscuredDigitBeforeAnExpressionFromTheFullFingerprint() {
        val edition = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：948243305\n正文",
        ))
        val raw = "她歪㈨了歪4脑袋八一脸不解er，伸出手㈣指向僧san人的胸口，⑶他朝０那方㈤向看去。"
        val row = AiPurifyInput(1, raw)
        val edits = edition.confirmScatteredNumber(row) { true }
        assertEquals("她歪了歪脑袋一脸不解，伸出手指向僧人的胸口，他朝那方向看去。", AiPurifyEdits.apply(raw, edits))
        assertTrue(edition.confirmScatteredNumber(row.copy(input = raw.replace("㈤", "㈥"))) { true }.isEmpty())
    }

    @Test
    fun usesThePreviouslyStatedCountWithoutRewritingItsQuantity() {
        val line = "他一一细零数着挨劈的次数，等数久到第务一百零八道时突然回过味来——"
        val rows = listOf(AiPurifyInput(1, "第五道、第六道、第七道……第一百零八道！"), AiPurifyInput(2, line))
        val checks = AiPurifySourceEvidence.collect(rows).filter { it.id == 2 }
        assertEquals("他一一细数着挨劈的次数，等数到第一百零八道时突然回过味来——", AiPurifyEdits.apply(line, checks))
        val uncorroborated = AiPurifySourceEvidence.collect(listOf(rows[1]))
        assertTrue(uncorroborated.none { it.old in setOf("零", "久", "务") })
    }

    @Test
    fun recoversThePrefixGroupNameFollowingTheConfirmedCode() {
        val edition = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：857663442\n正文",
        ))
        val code = listOf("魃", "伍", "期", "榴", "⑹", "3", "４", "肆", "⒉", "昭", "樹", "裙", "：")
        val rows = code.mapIndexed { i, token ->
            AiPurifyInput(i + 1, token + if (i % 2 == 0) "“你去看看。”" else "然而并未看见。")
        }
        assertEquals(code, edition.confirmParagraphPrefixes(rows) { _, _ -> true }.map { it.old })
        assertTrue(edition.confirmParagraphPrefixes(rows.drop(1)) { _, _ -> true }.isEmpty())
        assertTrue(edition.confirmParagraphPrefixes(rows.dropLast(1)) { _, _ -> true }.none { it.old == "昭" })
    }

    @Test
    fun checksForumPunctuationAgainstTheSameAuthorsEarlierPosts() {
        val rows = listOf(
            AiPurifyInput(1, "暮光：【看完了。】"),
            AiPurifyInput(2, "新成员；【好久不见。】"),
            AiPurifyInput(3, "暮光；【正是。】"),
        )
        val edits = AiPurifySourceEvidence.collect(rows)
        assertEquals(listOf(AiPurifyEdit(3, 2, "；", "：", "typo")), edits)
    }

    @Test
    fun confirmsSuffixesOnHeadingsAndBookTitlesAndRetainsTheirPunctuation() {
        val edition = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：857663442\n正文",
        ))
        val tokens = listOf("跁", "⒌", "企", "溜", "璐", "㈢", "④", "四", "尔", "曉", "朔", "Ｑ", "ｕ", "n", ":")
        val prose = listOf("————", "天庭——", "只见纸上写着——", "《卷一》", "《卷二》", "《卷三》", "《卷四》",
            "“此事如何？”", "他没有回答。", "“可来一见。”", "叙述结束。", "写毕。", "“念！”", "他说完了。", "“？”")
        val rows = prose.zip(tokens).mapIndexed { index, (text, token) -> AiPurifyInput(index + 1, text + token) }
        val edits = edition.confirmParagraphSuffixes(rows) { _, _ -> true }
        assertEquals(prose, rows.map { row -> AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }) })
        val mismatched = rows.map { if (it.id == 9) it.copy(input = "他没有回答。五") else it }
        assertTrue(edition.confirmParagraphSuffixes(mismatched) { _, _ -> true }.isEmpty())
    }

    @Test
    fun verifiesAChapterOpeningSuffixAgainstTheNeighboringSourceLines() {
        val raw = "众人已经应邀来赴会，这确实是一场盛大的聚会。思"
        val next = "那些四海来客已经接踵而至。"
        val book = listOf(
            "本书由【雨寒】整理", "每日更新来自小说群", "外群：294043564",
            "一位道人答道。㈡", "何处听说的？⒐", "那人问道。俬", "“拜见陛下！”lin",
            "次第上前问候。肆", "还未曾见过。③", "……污", "第五十九章 妖邪在哪里？６", raw, next,
        ).joinToString("\n")
        fun read(text: String) = checkNotNull(text.reader().buffered().use(AiPurifyBookWatermarks.Companion::fromLocalText))
        val row = AiPurifyInput(1, raw, after = next)
        val edit = read(book).confirmParagraphSuffixes(listOf(row)) { _, _ -> true }.single()
        assertEquals("思", edit.old)
        assertTrue(read(book).confirmParagraphSuffixes(listOf(row.copy(after = "这一次并无其他来客。"))) { _, _ -> true }.isEmpty())
        assertTrue(read(book.replace("……污", "……四")).confirmParagraphSuffixes(listOf(row)) { _, _ -> true }.isEmpty())
        val learned = book.replace("外群：294043564", "外群：857663442") +
            "\n此地②㈨④零④叁⑤⑥④麇。\n" + "其余正文。\n".repeat(22) + "别处２⑨肆０④③５⑥④麇。"
        assertEquals(edit, read(learned).confirmParagraphSuffixes(listOf(row)) { _, _ -> true }.single())
    }

    @Test
    fun removesCompleteObfuscatedReleaseStampWithOriginalSpaceIntact() {
        val stamp = "灵'#梦.}首" + '$' + "{发"
        val row = AiPurifyInput(1, "觉得这样对峙一下很${stamp}帅。  早苗也笑了。")
        assertEquals("觉得这样对峙一下很帅。  早苗也笑了。", clean(row, emptyList(), emptyList()))
        val prose = row.copy(input = "她说想读灵梦首发的那篇小说。")
        assertEquals(prose.input, clean(prose, emptyList(), emptyList()))
    }

    @Test
    fun preservesEstablishedAndFigurativeWordingWhenReviewSuggestsPolishing() {
        for ((raw, old, new) in listOf(
            Triple("这就像对面黄肌瘦的人说整天大鱼大肉不健康一样。", "对", "对那"),
            Triple("他将茶碗往桌上一嗑，怒骂道：“岂有此理！”", "嗑", "磕"),
            Triple("举止间春光隐约，好不挠人。", "挠", "撩"),
            Triple("在低糖面对成人的分类里，两者则相对均衡。", "对", "向"),
            Triple("希笛慢悠悠茗着咖啡。", "茗", "抿"),
            Triple("滴入水盆就微不可查，多认识认识世界没有坏处。", "查", "察"),
            Triple("我的师兄是猫咪会首席来着。", "咪", "咪委员"),
            Triple("随手倒出那些金羽看了一眼，皆是吉光闪耀、金芒夺目。", "吉", "金"),
            Triple("「最后的总合是，76人。」", "合", "和"),
            Triple("沙耶美奈就觉得这些女仆怪怪的。", "耶", "耶和"),
        )) {
            val edit = rule("typo", old, new)
            assertEquals(raw, clean(AiPurifyInput(1, raw), listOf(edit), listOf(edit)))
        }
    }

    @Test
    fun removesTheEncodedNumberAtTheRightEdgeOfAnApprovedGroupAd() {
        val stamp = "玥‖“費羣↓：八〖\\物qi路熝3４\\!牭◎」"
        val raw = "“对他人的行为${stamp}贰指手画脚很过分。”"
        val edit = rule("noise", stamp, "")
        assertEquals("“对他人的行为指手画脚很过分。”", clean(AiPurifyInput(1, raw), listOf(edit), listOf(edit)))
    }

    @Test
    fun finishesTheKnownNumberWhenTheFirstDigitSplitsTheSpokenLocation() {
        val edition = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：1007691436\n正文",
        ))
        val raw = "说到这１里，敖闰〇擦了擦０眼角，起身七拱手拜道:“liu听闻两位9仙友曾得陛①下御赐的五4十颗明珠，③不知可否⒍出让一颗。”"
        val row = AiPurifyInput(1, raw)
        val plan = AiPurifyEdits.primary(listOf(row), emptyList(), edition)
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), edition)
        assertEquals("说到这里，敖闰擦了擦眼角，起身拱手拜道:“听闻两位仙友曾得陛下御赐的五十颗明珠，不知可否出让一颗。”",
            AiPurifyEdits.apply(raw, edits))
    }

    @Test
    fun recognizesTheCompleteKnownGroupNumberWrittenAsJoinedPinyin() {
        val edition = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：857663442\n正文",
        ))
        val body = "玥〗※費羣〉：ba+☆wu】≈qiliu↓≈liu\u0060№san∈si±×sier"
        val row = AiPurifyInput(1, " ${body}　在一人一蛇对面。")
        val confirmed = edition.confirmLabeledNumbers(row)
        assertEquals(" 　在一人一蛇对面。", AiPurifyEdits.apply(row.input, confirmed))
        assertTrue(edition.confirmLabeledNumbers(row.copy(input = row.input.replace("sier", "wuer"))).isEmpty())
    }

    @Test
    fun removesAKnownMixedGroupNumberBeforeDialogueWithoutChangingItsIndent() {
        val edition = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：857663442\n正文",
        ))
        val payload = "月費群№：⑧￠【wu★７%∑6㈥｜③：◎四肆。;耳"
        val dialogue = "　“嘿嘿～”"
        val row = AiPurifyInput(1, payload + dialogue)
        val plan = AiPurifyEdits.primary(listOf(row), emptyList(), edition)
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), edition)
        assertEquals(dialogue, AiPurifyEdits.apply(row.input, edits))
        assertTrue(edition.confirmLabeledNumbers(row.copy(input = payload.replace("耳", "午") + dialogue)).isEmpty())
        assertTrue(edition.confirmLabeledNumbers(row.copy(input = payload + "边响起了脚步声。")).isEmpty())
    }

    @Test
    fun removesTheKnownReportNumberAcrossTailAndAuthorNote() {
        val edition = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：948243305\n正文",
        ))
        val stamped = listOf("“上仙莫急！”倃", "还跟在后面。４", "她问了一句。㈧", "“好话说多了！”er",
            "“为什么？”si", "“留一线。”㈢", "“你心思真多。”㈢", "“拿捏分寸～”０", "（求下月票？）⒌")
        val rows = stamped.mapIndexed { index, line -> AiPurifyInput(index + 1, line) }
        assertEquals(listOf("倃", "４", "㈧", "er", "si", "㈢", "㈢", "０", "⒌"),
            edition.confirmParagraphSuffixes(rows) { _, _ -> true }.map { it.old })
    }

    @Test
    fun keepsOpeningParagraphSeparatorsWhenRecoveringTheGroupLabel() {
        val edition = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：948243305\n正文",
        ))
        val original = listOf("众人看到了金光。", "随即纵身跳了过去。", "于是开口问道:", "“当真舍得。”", "“哈哈哈！”")
        val labels = listOf("轉", "q", "U", "N", ":")
        val rows = original.zip(labels).mapIndexed { i, (prose, label) -> AiPurifyInput(i + 1, prose + label) }
        val edits = edition.confirmParagraphSuffixes(rows) { _, _ -> true }
        assertEquals(original, rows.map { row -> AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }) })
        assertTrue(edition.confirmParagraphSuffixes(rows.dropLast(1)) { _, _ -> true }.isEmpty())
    }

    @Test
    fun splitsExperimentalMaterialAtTheVerifiedGroupCode() {
        val raw = "“我的建议是找一些雌性的实验材箘9亻尔霖捌焐淋d诌伞陸=鸠料。”"
        assertEquals("“我的建议是找一些雌性的实验材料。”", clean(AiPurifyInput(1, raw), emptyList(), emptyList()))
    }

    @Test
    fun preservesTheMonkeyNicknameAndTheFollowingTrait() {
        val row = AiPurifyInput(1, "灵吉菩萨点头:“那泼猴猴性顽劣，我正待去看顾一二。”")
        val change = rule("noise", "泼猴猴性", "泼猴性")
        assertEquals(row.input, clean(row, listOf(change), listOf(change)))
    }

    @Test
    fun clearsTheExtraColonCreatedWhenRemovingAGroupAdvertisement() {
        val code = "⒏〃＂⑸７镏‖-璐③泗．∑⒋⑵小×說日更￥↓裙"
        val row = AiPurifyInput(1, "他便连忙拱手谢赐:${code}:“谢大仙厚礼。”")
        val change = rule("ad", code, "")
        assertEquals("他便连忙拱手谢赐:“谢大仙厚礼。”", clean(row, listOf(change), emptyList()))
    }

    @Test
    fun verifiesATrailingNumberTogetherWithEncodedDigitsInTheProse() {
        val edition = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：294043564\n正文",
        ))
        val raw = "看到这贰一幕，夏知玖明与青肆心对视一眼，〇顿时笑了出肆来。三—5∨！6』⒋ˇ＊"
        val row = AiPurifyInput(1, raw)
        val plan = AiPurifyEdits.primary(listOf(row), emptyList(), edition)
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), edition)
        assertEquals("看到这一幕，夏知明与青心对视一眼，顿时笑了出来。", AiPurifyEdits.apply(raw, edits))
    }

    @Test
    fun restoresTheBrokenIdiomFromTheSourceRelativeToTheGroupCode() {
        val row = AiPurifyInput(1, "实在铭心」君羊liu扒#j〆i[u五ba龄似零物〶刻骨，令人惊叹。")
        assertEquals("实在铭心刻骨，令人惊叹。", clean(row, emptyList(), emptyList()))
        val pose = AiPurifyInput(1, "大家对这样的亲裠气弍氵⊙思⒐祁氵似密姿势，却没有多少意外的样子。")
        assertEquals("大家对这样的亲密姿势，却没有多少意外的样子。", clean(pose, emptyList(), emptyList()))
    }

    @Test
    fun removesTheNumberAtTheStartOfTheTimeClauseWatermark() {
        val original = "只是几个月前（七）er衤三冷咝揪气厁〃IV踆的事情，回忆起来十分怀念。"
        val row = AiPurifyInput(1, original)
        val part = rule("noise", "er衤三冷咝揪气厁〃IV踆", "")
        assertEquals("只是几个月前的事情，回忆起来十分怀念。", clean(row, listOf(part), listOf(part)))
    }

    @Test
    fun learnsThePrefixNumberAcrossTheBracketedLineAndRareNumerals() {
        val book = "本书由【雨寒】整理\n每日更新来自小说群\n外群：857663442\n正文" +
            "\n此地②㈨④零④叁⑤⑥④麇。\n" + "其余正文。\n".repeat(22) + "别处２⑨肆０④③５⑥④麇。"
        val edition = checkNotNull(book.reader().buffered().use { AiPurifyBookWatermarks.fromLocalText(it) })
        val tokens = listOf("⑵", "九", "④", "〇", "㈣", "散", "5", "粶", "娰")
        val rows = tokens.mapIndexed { i, token ->
            AiPurifyInput(i + 1, token + if (i == 5) "〖且去吧。〗" else "说罢，他走了出去。")
        }
        assertEquals(tokens, edition.confirmParagraphPrefixes(rows) { _, _ -> true }.map { it.old })
    }

    @Test
    fun fixesTheDeflatedReactionWhenTheNextSentenceStatesWhy() {
        val row = AiPurifyInput(1, "她顿时阉了，她还想着享受一下当师傅的感觉。没想到这徒弟会的太多，一点成就感都没有。")
        assertEquals(row.input.replace("阉了", "蔫了"), clean(row, emptyList(), emptyList()))
        val prose = AiPurifyInput(1, "那人阉了公鸡，接着便去忙别的。")
        assertEquals(prose.input, clean(prose, emptyList(), emptyList()))
    }

    @Test
    fun preservesTheSpokenCountdownAndSpaceBesideADistributorCode() {
        val code = "⑴⒉ling珊栮笼企飼>  捌零夢"
        val row = AiPurifyInput(1, "“三、 ${code}二、一，茄子！”")
        val narrow = rule("noise", code, "")
        val expected = row.input.replace(code, "")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(narrow))
        assertEquals(listOf(AiPurifyEdit(row.id, 4, code, "", "noise")), plan.sourceFacts)
        assertEquals(expected, clean(row, listOf(narrow), emptyList()))
        val control = row.copy(input = expected)
        assertEquals(expected, clean(control, emptyList(), emptyList()))
    }

    @Test
    fun fixesUnambiguousSentenceBreaksAndHomophonesWithoutChangingValidUsage() {
        val examples = listOf(
            "手里还举着一把花哨的短杖属于希笛这样的古典派看一眼就皱眉的程度。" to
                "手里还举着一把花哨的短杖，属于希笛这样的古典派看一眼就皱眉的程度。",
            "这样畏缩的表现这很正常人。" to "这样畏缩的表现很正常。",
            "“看来那位暂时来不了了，我们就开始吧。“" to "“看来那位暂时来不了了，我们就开始吧。”",
            "主体是木头的建筑，渗着些微潮湿腐烂的霉味，显然已经有了些念头，但还能接受。" to
                "主体是木头的建筑，渗着些微潮湿腐烂的霉味，显然已经有了些年头，但还能接受。",
            "听了她这么说，他显然已经有了些念头，但还没有打定主意。" to
                "听了她这么说，他显然已经有了些念头，但还没有打定主意。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun preservesTheSeatingDescriptionAndUsesTheOriginalParallelRelationship() {
        val seated = AiPurifyInput(1, "她回头看过去，两人有坐在预定的位置。")
        val addsRepetition = rule("typo", "有坐在", "又坐在")
        assertEquals(seated.input, clean(seated, listOf(addsRepetition), listOf(addsRepetition)))
        val traits = AiPurifyInput(1, "她略有些笨拙，但力气很大切不怕烧伤，也平稳地放下热茶。")
        val addsContrast = rule("typo", "切不怕烧伤", "却不怕烧伤")
        assertEquals(traits.input.replace("切", "且"), clean(traits, listOf(addsContrast), listOf(addsContrast)))
    }

    @Test
    fun preservesAnAdverbWhenAddingAConjunctionWouldChangeItsMeaning() {
        val row = AiPurifyInput(1, "她也尽惯着孩子，居然真的出门迎接了。")
        val addsConjunction = rule("typo", "尽惯着", "尽管惯着")
        assertEquals(row.input, clean(row, listOf(addsConjunction), listOf(addsConjunction)))
    }

    @Test
    fun fixesClearContextTyposWhenTheModelOmitsThem() {
        val examples = listOf(
            "该说尤其女必有其母吗？" to "该说有其女必有其母吗？",
            "早饭时间，所有人举在了一块，屋里热热闹闹。" to "早饭时间，所有人聚在了一块，屋里热热闹闹。",
            "虽然生源的问题一直困扰着那边，周边国家有材质的都快给搜罗进学校了。" to
                "虽然生源的问题一直困扰着那边，周边国家有资质的都快给搜罗进学校了。",
            "后面还跟这个佩可拉，不夸张的说，他们这些人能把食材都吃完。" to
                "后面还跟着个佩可拉，不夸张的说，他们这些人能把食材都吃完。",
            "其他人举着木牌站在了一块，他还跟这个人说了几句话。" to
                "其他人举着木牌站在了一块，他还跟这个人说了几句话。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun deletesOnlyTheEncodedGroupThatInterruptsTheAdditionalClause() {
        val code = "\"无!意\u0060霓玐⒏溜齐轳衣裙"
        val row = AiPurifyInput(1, "同时${code}还有一种奇怪的爽感。")
        val draft = rule("noise", "同时${code}还有一种", "同时还有一种")
        assertEquals("同时还有一种奇怪的爽感。", clean(row, listOf(draft), listOf(draft)))
        assertEquals("同时还有一种奇怪的爽感。", clean(row, emptyList(), emptyList()))
        val prose = AiPurifyInput(1, "同时\"蓝色衣裙还有一种温柔的风格。")
        assertEquals(prose.input, clean(prose, emptyList(), emptyList()))
    }

    @Test
    fun preservesTheShopVisitorsPronounWhenTheNextLineAddressesHim() {
        val row = AiPurifyInput(
            1, "百合铃推荐过这家店，两人一起来过，老板认识他。",
            after = "“来了啊，希笛小哥。”",
        )
        val misidentified = rule("typo", "老板认识他", "老板认识她")
        assertEquals(row.input, clean(row, listOf(misidentified), listOf(misidentified)))
    }

    @Test
    fun fixesClearContextualTyposFromTheFourChapterBlindRun() {
        val examples = listOf(
            "这里请冰块里躺一会儿，等睡一觉就好了。" to "这里请到冰块里躺一会儿，等睡一觉就好了。",
            "希笛表情沉重的合上书，望着窗外开始发呆。" to "希笛表情沉重地合上书，望着窗外开始发呆。",
            "“最后，是一些我也觉得天才的主义，比如这个。”" to "“最后，是一些我也觉得天才的主意，比如这个。”",
            "那层魔药像是摔倒地上的煮鸡蛋一样，遍布裂纹。" to "那层魔药像是摔到地上的煮鸡蛋一样，遍布裂纹。",
            "她一口咬住自己的尾巴，穿来的微微痛感让她稍微冷静。" to "她一口咬住自己的尾巴，传来的微微痛感让她稍微冷静。",
            "他摔倒在地上，表情沉重的孩子走过来。" to "他摔倒在地上，表情沉重的孩子走过来。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun deletesTheKnownStampFromTheTitleWithoutChangingTheChapterNumber() {
        val edition = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由【雨寒】整理\n每日更新来自小说群\n外群：120320748\n正文",
        ))
        val code = "异洱另彡鸸⊙起⑷扒灵梦"
        val row = AiPurifyInput(1, "第九陆四章：${code}距离感的问题")
        val overbroad = rule("noise", row.input, "第九六四章：距离感的问题")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(overbroad), edition)
        val applied = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), edition)
        assertEquals("第九陆四章：距离感的问题", AiPurifyEdits.apply(row.input, applied))
        assertEquals(row.input, clean(row, emptyList(), emptyList()))
    }

    @Test
    fun preservesTheEstablishedActionForMagicallyMakingPhotographs() {
        val row = AiPurifyInput(1, "想了想，他又念写了几张城堡和周围的照片。")
        val changesTerm = rule("typo", "念写", "念想")
        assertEquals(row.input, clean(row, listOf(changesTerm), listOf(changesTerm)))
    }

    @Test
    fun finishesTheDistanceSentenceOnlyWhenTheNextParagraphStartsANewAction() {
        val raw = "城堡边界到浮岛边界的距离大约有一百尺（约30m）、"
        val narrative = AiPurifyInput(1, raw, after = "希笛拿着俯瞰图，犹豫着要不要挖出一条小河。")
        assertEquals(raw.dropLast(1) + "。", clean(narrative, emptyList(), emptyList()))
        val list = narrative.copy(after = "花园边界到城墙边界的距离大约有五十尺（约15m）、")
        assertEquals(raw, clean(list, emptyList(), emptyList()))
    }

    @Test
    fun fixesMechanicalTyposWhileKeepingTheOriginalStatement() {
        val examples = listOf(
            "她一向惯着挂着微笑的面容，也有些冷了。" to "她一向挂着微笑的面容，也有些冷了。",
            "斗篷颇有厚重保暖，挡住了冬天的寒气。" to "斗篷颇为厚重保暖，挡住了冬天的寒气。",
            "施加一个让被束缚者还有操作能力，但操作空间被限制的舒服。" to
                "施加一个让被束缚者还有操作能力，但操作空间被限制的束缚。",
            "希笛有些惭愧的想要抽回手，“我都快忘记了。”" to "希笛有些惭愧地想要抽回手，“我都快忘记了。”",
            "或许会给几个孩子留下了深刻的心理阴影。" to "或许会给几个孩子留下深刻的心理阴影。",
            "目的达成的太轻松了，亏她准备了那么久。" to "目的达成得太轻松了，亏她准备了那么久。",
            "总得来说表现还不错。" to "总的来说表现还不错。",
            "这大概是又是科幻风了。" to "这大概又是科幻风了。",
            "她想把自己觉得好喝得到饮料推荐给朋友。" to "她想把自己觉得好喝的饮料推荐给朋友。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun preservesTheSentenceEndingWhenTheApprovedStampHasASpacedNumberTail() {
        val stamp = "〵靈〷夢泣倭⒊笼"
        val payload = "$stamp 私蹴〸气山咝"
        val row = AiPurifyInput(1, "大概是没那个条件${payload}的。")
        val proposed = rule("noise", "${payload}的", "的")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(proposed))
        val decisions = plan.tickets.map { ticket ->
            AiPurifyReviewDecision(ticket.key, if (ticket.edits.any { it.old == stamp }) "agree" else "keep")
        }
        val result = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(decisions))
        assertEquals("大概是没那个条件的。", AiPurifyEdits.apply(row.input, result))
    }

    @Test
    fun removesSearchCodeFromThePoliteInstructionEvenWhenTheModelCallsItATypo() {
        val code = "蒐索：诒鈴≤℃隣！∵棲♀‖熘究、￣依＃⊥牭参粶"
        val row = AiPurifyInput(1, "李世民:“法师有话请讲，勿${code}要行礼。”")
        val proposal = rule("typo", "勿${code}要", "勿要")
        assertEquals(row.input.replace(code, ""), clean(row, listOf(proposal), listOf(proposal)))
    }

    @Test
    fun extendsTheVerifiedNumberToItsTransferLabelWhileKeepingTheDialoguePunctuation() {
        val number = "⒈／０lin琪《<6^氿⑴４∧·③」6"
        val label = "腫ｚＨUａNｑＵｎ:"
        val row = AiPurifyInput(1, "他叫道:“这龙王糊弄俺老孙${number}${label}！”")
        val confirmedNumber = rule("noise", number, "")
        assertEquals("他叫道:“这龙王糊弄俺老孙！”", clean(row, listOf(confirmedNumber), listOf(confirmedNumber)))
        val spoken = row.copy(input = "他叫道:“打开腫ｚＨUａNｑＵｎ:！”")
        assertEquals(spoken.input, clean(spoken, emptyList(), emptyList()))
    }

    @Test
    fun keepsThePrepositionBeforeOnlineShoppingWhenTheModelTreatsItAsNoise() {
        val row = AiPurifyInput(1, "“我是在阿玛逊上网购，现代网络真方便。”")
        val proposed = rule("noise", "阿玛逊上网购", "阿玛逊网购")
        assertEquals(row.input, clean(row, listOf(proposed), listOf(proposed)))
    }

    @Test
    fun fixesClearTyposFromTheRelationBetweenBothPartsOfTheSentence() {
        val examples = listOf(
            "及时以现在这个姿态下界，神的身体也不会沾染污秽，即使有落尘，也会被圣光隔绝。" to
                "即使以现在这个姿态下界，神的身体也不会沾染污秽，即使有落尘，也会被圣光隔绝。",
            "嗅着糖果图案的黑袍与莉薇露的风格不太搭，但是很暖和。" to
                "绣着糖果图案的黑袍与莉薇露的风格不太搭，但是很暖和。",
            "“以为对你粗浅的了解，现在睡下去，你晚上就不用睡了。”" to
                "“以对你粗浅的了解，现在睡下去，你晚上就不用睡了。”",
            "视野正在慢慢得清晰起来。" to "视野正在慢慢地清晰起来。",
            "她及时换好衣服，走到门边。猫咪嗅着糖果图案的外套。" to
                "她及时换好衣服，走到门边。猫咪嗅着糖果图案的外套。",
            "“以为对你粗浅的了解，已经够用了，没想到是这样。”" to
                "“以为对你粗浅的了解，已经够用了，没想到是这样。”",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
        val row = AiPurifyInput(1, "视野正在慢慢得清晰起来。")
        val draft = rule("typo", "慢慢得清晰起来", "慢慢清晰起来")
        assertEquals("视野正在慢慢地清晰起来。", clean(row, listOf(draft), listOf(draft)))
    }

    @Test
    fun correctsDistinctGrammarErrorsWithoutChangingValidNearbyUses() {
        val examples = listOf(
            "闲言细语片飘散：" to "闲言细语飘散：",
            "她是将一头古龙变大活人的魔女。" to "她是将一头古龙变成大活人的魔女。",
            "奶酪做成了蓝纹奶酪披萨，意外得受小邪神的喜欢。" to
                "奶酪做成了蓝纹奶酪披萨，意外地受小邪神的喜欢。",
            "“关于礼物上有什么建议吗？”" to "“关于礼物有什么建议吗？”",
            "我跟索菲去过她家玩过，她有个弟弟。" to "我跟索菲去她家玩过，她有个弟弟。",
            "闲言细语一片片飘散。" to "闲言细语一片片飘散。",
            "魔女把一头古龙变大了。" to "魔女把一头古龙变大了。",
            "要获得这份资格，我意外得受到他们的认可。" to "要获得这份资格，我意外得受到他们的认可。",
            "“礼物上有什么字吗？”" to "“礼物上有什么字吗？”",
            "我去过她家，也去过亲戚家玩过。" to "我去过她家，也去亲戚家玩过。",
            "我去过她家，也到亲戚家玩过。" to "我去过她家，也到亲戚家玩过。",
            "耳畔“嗡”得厉害。" to "耳畔“嗡”得厉害。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
        val row = AiPurifyInput(1, "让她整个人“嗡”得一下，脸颊红了。")
        val first = rule("typo", "嗡”得一下", "嗡”地一下")
        val reviewed = rule("typo", "“嗡”得一下", "“嗡”地一下")
        assertEquals("让她整个人“嗡”地一下，脸颊红了。", clean(row, listOf(first), listOf(reviewed)))
    }

    @Test
    fun usesAnIntactBookTitleToLeaveItsLastCharacterOutsideTheWatermark() {
        val book = """
            本书由灵梦整理
            更多全网小说尽在灵梦小说群
            【灵梦免费外群1号】——517880761
            漂亮而粗重的花体字写着，《新月的克拉丽丝》。
        """.trimIndent()
        val edition = checkNotNull(book.reader().buffered().use { AiPurifyBookWatermarks.fromLocalText(it) })
        val row = AiPurifyInput(1, "书名，《新月的克拉丽 裙聊伊 霖依⒎丝伍玖⑷久把丝》。")
        val overbroad = rule("ad", "裙聊伊 霖依⒎丝伍玖⑷久把丝", "")
        val rows = listOf(row)
        val plan = AiPurifyEdits.primary(rows, listOf(overbroad), edition)
        val reply = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        val edits = AiPurifyEdits.finish(rows, plan, reply, edition)
        assertEquals("书名，《新月的克拉丽丝》。", AiPurifyEdits.apply(row.input, edits))
        val differentTitle = AiPurifyInput(2, "《晓月的克拉丽 裙聊伊 霖依⒎丝伍玖⑷久把丝》。")
        assertTrue(edition.confirmLabeledNumbers(differentTitle).isEmpty())
        val literal = AiPurifyInput(3, "《新月的克拉丽群聊见闻丝》。")
        assertTrue(edition.confirmLabeledNumbers(literal).isEmpty())
    }

    @Test
    fun keepsNumbersInsideNamesWhenTheyHaveNoWatermarkEvidence() {
        val source = "聊天群里就梗图满天飞，比如《给他爱5》、《恶魔五月哭》、《波兰蠢驴2077》。"
        val proposed = listOf(rule("noise", "给他爱5", "给他爱"), rule("noise", "波兰蠢驴2077", "波兰蠢驴"))
        assertEquals(source, clean(AiPurifyInput(1, source), proposed, proposed))
    }

    @Test
    fun fixesParticlesAndRepeatedPredicatesWithinTheirPhrase() {
        val examples = listOf(
            "在本地的圈子里也算有能说上话，前段时间去观察过。" to "在本地的圈子里也算能说上话，前段时间去观察过。",
            "伊蕾娜“喔”得惊叹了声，蹲了下来。" to "伊蕾娜“喔”地惊叹了声，蹲了下来。",
            "要是聊得内容还戳到了好球区，那就不得不品鉴了。" to "要是聊的内容还戳到了好球区，那就不得不品鉴了。",
            "她难以抑制的去想，答案会是什么样的？" to "她难以抑制地去想，答案会是什么样的？",
            "只有到了属于他们的场合到来，才能正式开始。" to "只有属于他们的场合到来，才能正式开始。",
            "圈子里也算有能说上话的人了。" to "圈子里也算有能说上话的人了。",
            "他们聊得很开心，内容也挺有意思。" to "他们聊得很开心，内容也挺有意思。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
        val rows = listOf(AiPurifyInput(1, "她不能一下子接受膝枕。"), AiPurifyInput(2, "他们膝枕脸都反过来了。"))
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals("他们膝枕都反过来了。", AiPurifyEdits.apply(rows[1].input, edits.filter { it.id == 2 }))
    }

    @Test
    fun keepsColloquialPunchlinesAndEstablishedRanks() {
        val examples = listOf(
            "“我就先走了，找小珈有点逝……”" to rule("typo", "逝", "事"),
            "到魔道士常用的道具。" to rule("typo", "魔道士", "魔导士"),
            "垃圾堆，蟑螂窝，饭不做来地不拖，一坐就是半天多，一催就说你喂我，噪声多又多，想想拳头就硬了我。" to
                rule("typo", "硬了我", "硬了"),
        )
        for ((source, draft) in examples) {
            assertEquals(source, clean(AiPurifyInput(1, source), listOf(draft), listOf(draft)))
        }
    }

    @Test
    fun removesDecoratedPublisherSuffixAndLeadingSignBesideKnownGroupNumber() {
        val chapterTitle = "第四三九章：晚安"
        val heading = AiPurifyInput(1, chapterTitle + "灵|^梦\"*首!发")
        assertEquals(chapterTitle, clean(heading, emptyList(), emptyList()))
        val header = "本书由灵梦整理\n更多全网小说尽在灵梦小说群\n【灵梦免费外群6号】——830907958"
        val edition = checkNotNull(AiPurifyBookWatermarks.fromBookStart(header))
        val row = AiPurifyInput(1, "正处于一种@ 把 傘霖揪零起鸠⑸吧[LING 梦怀疑人生的状态。")
        val rows = listOf(row)
        val plan = AiPurifyEdits.primary(rows, emptyList(), edition)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), edition)
        assertEquals("正处于一种怀疑人生的状态。", AiPurifyEdits.apply(row.input, edits))
    }

    @Test
    fun usesTheIntroductionAndRepeatedSourceNameToCheckAnAdjacentSelfIntroduction() {
        val rows = listOf(
            AiPurifyInput(1, "“久疏问候，校长爷爷，我是珈艾露。”"),
            AiPurifyInput(2, "第六零一章：天界的处理方式"),
            AiPurifyInput(3, "伽艾露，中生代末期出生的天使。"),
            AiPurifyInput(4, "伽艾露向学校提交了委托证明。"),
            AiPurifyInput(14, "得知妹妹受到伤害后，伽艾露怒不可遏。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals("“久疏问候，校长爷爷，我是伽艾露。”", AiPurifyEdits.apply(rows[0].input, edits.filter { it.id == 1 }))
    }

    @Test
    fun removesMismatchedWatermarkBracketsWithoutDroppingTheSurroundingWords() {
        val row = AiPurifyInput(1, "大型犬一年的狗粮钱都快〔七貳衤三笼」思揪齐 Y衫似磷梦够买一条了。")
        val unanchored = rule("noise", "都〔七貳衤三笼」思揪齐 Y衫似磷梦够买", "都快够买")
        assertEquals("大型犬一年的狗粮钱都快够买一条了。", clean(row, listOf(unanchored), emptyList()))
    }

    @Test
    fun clearsNewSpellingsOfExistingGroupNumbers() {
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "本书由灵梦整理\n更多全网小说尽在灵梦小说群\n【灵梦免费外群2号】——208509369\n【灵梦中转群1号】——689580405",
        ))
        val examples = listOf(
            "希笛认真地回答群II令ba污球⑨叁轳氿，“如果只是我的话。”" to
                "希笛认真地回答，“如果只是我的话。”",
            "背后不时被十花柳扒〰 揪吾〉岜铃死灵舞LING 梦蹭到，厨房确实是有些小了。" to
                "背后不时被十花蹭到，厨房确实是有些小了。",
        )
        for ((source, expected) in examples) {
            val rows = listOf(AiPurifyInput(1, source))
            val plan = AiPurifyEdits.primary(rows, emptyList(), book)
            assertEquals(expected, AiPurifyEdits.apply(source, AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), book)))
        }
    }

    @Test
    fun keepsBothParticlesWhenTheFirstFormsTheObjectAndTheSecondModifiesTheSubject() {
        val source = "疑似和小孩子抢吃的的冥后大人探出头。"
        val deletion = rule("typo", "的的", "的")
        assertEquals(source, clean(AiPurifyInput(1, source), emptyList(), listOf(deletion)))
        val modifier = AiPurifyInput(1, "我感觉以后的生活很更有趣一些，大家就在这里分别吧。")
        val degree = rule("typo", "很更有", "更有")
        assertEquals("我感觉以后的生活更有趣一些，大家就在这里分别吧。", clean(modifier, emptyList(), listOf(degree)))
    }

    @Test
    fun keepsTheOriginalReferentAndEmotionalMeaningDuringWordingReview() {
        val examples = listOf(
            "以他的头发长度，有时候也会扯到，扫帚小姐及腰的长发要是不整理好，扯到了可是很疼的。" to
                rule("typo", "以他的头发长度", "以她的头发长度"),
            "大脑播放这段希望的景象就能让她立刻清醒。" to rule("typo", "希望", "绝望"),
            "那段绝望的景象至今会让他惊醒。" to rule("typo", "绝望", "希望"),
        )
        for ((source, draft) in examples) {
            assertEquals(source, clean(AiPurifyInput(1, source), listOf(draft), listOf(draft)))
        }
    }

    @Test
    fun followsExplicitGrammarAndVocabularyEvenWhenNoModelProposesTheEdit() {
        val examples = listOf(
            "他被扶着回来了睡觉了。" to "他被扶着回来睡觉了。",
            "你们兴致高昂的一路讨论电影。" to "你们兴致高昂地一路讨论电影。",
            "只能遗憾的为两人施加清洁魔法。" to "只能遗憾地为两人施加清洁魔法。",
            "身后传来窸窸窣窣的生意，她拱开被子。" to "身后传来窸窸窣窣的声音，她拱开被子。",
            "尾巴轻轻拍着着镜面，丝毫没有用力。" to "尾巴轻轻拍着镜面，丝毫没有用力。",
            "19:00-19:30：看文学作品，了解新闻咨询。" to "19:00-19:30：看文学作品，了解新闻资讯。",
            "一开始怕这个，渐渐的就习惯了。" to "一开始怕这个，渐渐地就习惯了。",
            "他拍着着急的孩子安慰她。" to "他拍着着急的孩子安慰她。",
            "看文学作品，了解新闻咨询公司的工作方式。" to "看文学作品，了解新闻咨询公司的工作方式。",
            "她看着桌上兴致高昂的人。" to "她看着桌上兴致高昂的人。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun keepsTheParticipantLinkedByTheDoorwayAndTheNextAction() {
        val rows = listOf(
            AiPurifyInput(1, "一直听着门口窸窸窣窣，希笛拉开门准备看情况，“你们——”"),
            AiPurifyInput(2, "娇软的女孩躯体淹没了她。"),
            AiPurifyInput(3, "……"),
            AiPurifyInput(4, "房间里多摆开了两套被褥。"),
            AiPurifyInput(5, "希笛左边一套右边一套。"),
            AiPurifyInput(6, "皮诺毫不犹豫地占了他一只手，薇奈一瞪脚，占了另一边。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals("娇软的女孩躯体淹没了他。", AiPurifyEdits.apply(rows[1].input, edits.filter { it.id == 2 }))
        assertEquals(rows[1].input, clean(rows[1], emptyList(), emptyList()))
    }

    @Test
    fun correctsBringingSomeoneWhenTheParagraphExplicitlyRepeatsTheActivity() {
        val row = AiPurifyInput(1, "最后带上了小珀，因为小孩子能活跃气氛，一个人去亲戚家尴尬，戴上小孩就好了。")
        assertEquals(row.input.replace("戴上", "带上"), clean(row, emptyList(), emptyList()))
        val literal = AiPurifyInput(1, "一个人去亲戚家尴尬，戴上小孩的帽子就好了。")
        assertEquals(literal.input, clean(literal, emptyList(), emptyList()))
    }

    @Test
    fun derivesTheParticleFromTheNounAndPredicate() {
        val examples = listOf(
            "她轻轻的笑了一声。" to "她轻轻地笑了一声。",
            "他却有些犹豫的望向门边。" to "他却有些犹豫地望向门边。",
            "队伍很顺利的轮到了他们。" to "队伍很顺利地轮到了他们。",
            "她伸出手才发现泉水意外得冰凉。" to "她伸出手才发现泉水意外地冰凉。",
            "窗边有一只眉清目秀得猫咪，正打着盹。" to "窗边有一只眉清目秀的猫咪，正打着盹。",
            "“等得就是你。”" to "“等的就是你。”",
            "她露出一副跃跃欲试样子。" to "她露出一副跃跃欲试的样子。",
            "她笑得很温柔。" to "她笑得很温柔。",
            "她很顺利的通关记录就在眼前。" to "她很顺利的通关记录就在眼前。",
            "她感觉手心冻得冰凉。" to "她感觉手心冻得冰凉。",
            "她意外得到了一个杯子。" to "她意外得到了一个杯子。",
            "他笑着等的就是这个机会。" to "他笑着等的就是这个机会。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun fixesOnlyWhenTheSurroundingWordsEstablishTheOriginalMeaning() {
        val examples = listOf(
            "在第二任专题会议上，他讲了两件事。" to "在第二次专题会议上，他讲了两件事。",
            "那幅又生气又憋着笑的模样真是少见。" to "那副又生气又憋着笑的模样真是少见。",
            "随着心智的发育和正常，幼儿会逐渐认识周围的事物。" to "随着心智的发育和成长，幼儿会逐渐认识周围的事物。",
            "看着她枯萎了的花朵一样，真是让人心疼。" to "看着她像枯萎了的花朵一样，真是让人心疼。",
            "她做梦里世界也是这副模样。" to "她梦里的世界也是这副模样。",
            "他抱出约定好的暗号：“黄灯亮了。”" to "他报出约定好的暗号：“黄灯亮了。”",
            "看得出是大概率是忘了带伞。" to "看得出大概率是忘了带伞。",
            "总得来说，这场会议很顺利。" to "总的来说，这场会议很顺利。",
            "她撇了一眼教室里。" to "她瞥了一眼教室里。",
            "刚洗完澡女孩子微微出汗的气味很轻。" to "刚洗完澡的女孩子微微出汗的气味很轻。",
            "泥渣随废水拍下来，流入池中。" to "泥渣随废水排下来，流入池中。",
            "她伸手，双手拖住木盒的底座。" to "她伸手，双手托住木盒的底座。",
            "在第一任会长主持的会议上，他讲了两件事。" to "在第一任会长主持的会议上，他讲了两件事。",
            "画廊展出那幅又柔和又略显阴郁的油画。" to "画廊展出那幅又柔和又略显阴郁的油画。",
            "看着她栽的那几朵枯萎了的花，真是让人心疼。" to "看着她栽的那几朵枯萎了的花，真是让人心疼。",
            "他抱过孩子，然后说出了暗号。" to "他抱过孩子，然后说出了暗号。",
            "他总得来讲一句话吧。" to "他总得来讲一句话吧。",
            "她用拖把把泥水拍下来，随后打扫屋子。" to "她用拖把把泥水拍下来，随后打扫屋子。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun keepsTheDirectionalComplementWhenReviewSuggestsAnAspectParticle() {
        val row = AiPurifyInput(1, "惰天使在沙发上缩成小小的一团，打起来呵欠。")
        val draft = rule("typo", "打起来呵欠", "打起了呵欠")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(draft))
        assertTrue(plan.tickets.isNotEmpty())
        val reply = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        val wordingChecks = mutableListOf<AiPurifyWordingCheck>()
        val result = AiPurifyEdits.finish(listOf(row), plan, reply, wordingChecks = wordingChecks)
        assertEquals(row.input, AiPurifyEdits.apply(row.input, result))
        assertTrue(wordingChecks.isEmpty())
    }

    @Test
    fun requiresSourceEvidenceBeforeSwappingACharactersPronoun() {
        val rows = listOf(
            AiPurifyInput(1, "虽然拿着房卡，希笛还是决定先敲下门。"),
            AiPurifyInput(2, "门里没有反应。"),
            AiPurifyInput(3, "于是他叹了口气，推门进去。"),
            AiPurifyInput(4, "莉薇露还坐在椅子上。"),
        )
        val draft = AiPurifyRuleCandidate(3, "typo", "他叹了口气", "她叹了口气")
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        val ticket = plan.tickets.single { it.rowId == 3 }
        val reply = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(ticket.key, "agree")))
        val wordingChecks = mutableListOf<AiPurifyWordingCheck>()
        val result = AiPurifyEdits.finish(rows, plan, reply, wordingChecks = wordingChecks)
        assertTrue(result.none { it.id == 3 })
        assertTrue(wordingChecks.none { it.edit.id == 3 })
    }

    @Test
    fun preservesAnAuthorsCharacterWordingAndSoundImitation() {
        val examples = listOf(
            "牛奶猫站在石阶上。" to rule("typo", "牛奶猫", "奶牛猫"),
            "“私密马赛！”" to rule("typo", "私密马赛", "斯密马赛"),
        )
        for ((source, draft) in examples) {
            val row = AiPurifyInput(1, source)
            val plan = AiPurifyEdits.primary(listOf(row), listOf(draft))
            val reply = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
            val wordingChecks = mutableListOf<AiPurifyWordingCheck>()
            val edits = AiPurifyEdits.finish(listOf(row), plan, reply, wordingChecks = wordingChecks)
            assertTrue(wordingChecks.isEmpty())
            assertEquals(source, AiPurifyEdits.apply(source, edits))
        }
    }

    @Test
    fun doesNotReopenAnUnlocatedDeletionThatIsAnEntireIllustrationTag() {
        val tag = """<img src="https://example.test/page.jpg" alt="插图">"""
        val row = AiPurifyInput(1, tag)
        val draft = rule("noise", tag, "")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(draft))
        assertTrue(plan.tickets.isEmpty())
        assertEquals(tag, clean(row, listOf(draft), listOf(draft)))
    }

    @Test
    fun repairsARepeatedTeacherTitleOnlyWithThePrecedingScene() {
        val context = AiPurifyInput(1, "芙兰老师惹出了乱子。")
        val body = AiPurifyInput(2, "犯了众怒的老是被大家联手按住，还是有人替她解围。")
        val rows = listOf(context, body)
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals(body.input.replace("老是", "老师"), AiPurifyEdits.apply(body.input, edits.filter { it.id == 2 }))
        assertEquals(body.input, clean(body, emptyList(), emptyList()))
    }

    @Test
    fun preservesAnObjectAfterTheDirectionalComplementInEveryPass() {
        val row = AiPurifyInput(1, "他端起来杯子，还没尝出茶味。")
        val draft = rule("typo", "端起来杯子", "端起杯子")
        assertEquals(row.input, clean(row, emptyList(), emptyList()))
        val plan = AiPurifyEdits.primary(listOf(row), listOf(draft))
        val reply = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        val wordingChecks = mutableListOf<AiPurifyWordingCheck>()
        val edits = AiPurifyEdits.finish(listOf(row), plan, reply, wordingChecks = wordingChecks)
        assertEquals(row.input, AiPurifyEdits.apply(row.input, edits))
        assertTrue(wordingChecks.isEmpty())
    }

    @Test
    fun recognizesTheClauseRoleBeforeCorrectingAnAmbiguousSpelling() {
        val examples = listOf(
            "她诚恳的低头跪坐下来。" to "她诚恳地低头跪坐下来。",
            "付款时刷得是小林的信用卡，我们再核对一下。" to "付款时刷的是小林的信用卡，我们再核对一下。",
            "于此同时，她刚到楼下。" to "与此同时，她刚到楼下。",
            "她想把花种到院子里，我在摆放她家的时候，就看到了没有开花的苗。" to
                "她想把花种到院子里，我在拜访她家的时候，就看到了没有开花的苗。",
            "他用诚恳的语气向老师道歉。" to "他用诚恳的语气向老师道歉。",
            "她刷得很用力，颜料都溅出来了。" to "她刷得很用力，颜料都溅出来了。",
            "她在摆放她家的家具的时候，看见了楼下的邻居。" to "她在摆放她家的家具的时候，看见了楼下的邻居。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun repairsThePossessiveOnlyWhenTheStoryNamesTheClothingRecipient() {
        val ownership = AiPurifyInput(1, "少年穿着母亲买给他九岁妹妹的公主裙。")
        val dispute = AiPurifyInput(3, "小女儿向母亲哭诉哥哥抢了他的裙子，母亲这才去看。")
        val rows = listOf(ownership, AiPurifyInput(2, "母亲正在后院。"), dispute)
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals(dispute.input.replace("他的裙子", "她的裙子"), AiPurifyEdits.apply(dispute.input, edits))

        val separateScene = rows.map { row -> if (row.id == 2) row.copy(input = "……") else row }
        val separatePlan = AiPurifyEdits.primary(separateScene, emptyList())
        val untouched = AiPurifyEdits.finish(separateScene, separatePlan, AiPurifyReviewReply())
        assertTrue(untouched.none { it.id == dispute.id })
    }

    @Test
    fun usesAdjacentParagraphsToRestoreAnAnswerBoundaryAndAMakeupDemonstration() {
        val rows = listOf(
            AiPurifyInput(1, "不会有影响吧？"),
            AiPurifyInput(2, "老师会占星术，有没有算一卦就是，今天还能去问。"),
            AiPurifyInput(3, "……"),
            AiPurifyInput(4, "她们照不出来人影。"),
            AiPurifyInput(5, "店员想拿化妆镜给客人掩饰下手法，被同伴劝住了。"),
            AiPurifyInput(6, "回头看见店员还在笑着招待空气。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).associateBy { it.id }
        assertEquals("有没有，", edits[2]?.new)
        assertEquals("演示", edits[5]?.new)
        for (index in listOf(2, 5)) {
            val row = rows[index - 1]
            assertEquals(row.input, clean(row, emptyList(), emptyList()))
        }
    }

    @Test
    fun recoversOnlyTheLocalFunctionWordsRequiredByTheSentence() {
        val examples = listOf(
            "他交代了诸如不要在路上争吵地事。" to "他交代了诸如不要在路上争吵的事。",
            "带来的结果有有利有弊，两边都要考虑。" to "带来的结果有利有弊，两边都要考虑。",
            "销量出现断崖般得下滑。" to "销量出现断崖般地下滑。",
            "这次，连他没有办法了。" to "这次，连他也没有办法了。",
            "墙壁上，漏出巨大的缺口。" to "墙壁上，露出巨大的缺口。",
            "最自信的人也不能敢说一定没事，何况我们。" to "最自信的人也不敢说一定没事，何况我们。",
            "带来的结果有，有利有弊。" to "带来的结果有，有利有弊。",
            "从门框里漏出一线光来。" to "从门框里漏出一线光来。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun keepsTheAuthorComparisonWhenRepairingTheAdjacentIngredients() {
        val rows = listOf(
            AiPurifyInput(1, "姐姐的咖啡很苦，只尝了一口。"),
            AiPurifyInput(2, "剩下的由美奈笑纳了，加了些汤喝炼乳，味道还算可以，苦味和抹茶仿佛。"),
        )
        val replacement = AiPurifyRuleCandidate(2, "typo", "苦味和抹茶仿佛", "苦味和抹茶相仿")
        val plan = AiPurifyEdits.primary(rows, listOf(replacement))
        val votes = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        val checks = mutableListOf<AiPurifyWordingCheck>()
        val edits = AiPurifyEdits.finish(rows, plan, votes, wordingChecks = checks)
        assertEquals(
            rows[1].input.replace("汤喝", "糖和"),
            AiPurifyEdits.apply(rows[1].input, edits.filter { it.id == 2 }),
        )
        assertTrue(checks.isEmpty())
    }

    @Test
    fun confirmsTheEntireKnownNumberEvenWhenTheLabelAndNumberAreDecorated() {
        val header = "本书由【灵梦】整理\n每日更新来自小说群\n外群：602234884\n外群：120320748\n正文"
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(header))
        val first = "轳冷⒉_二衤三 ⑷ 拔爸（四）qu^n"
        val second = "翼陾〇叄⑵冷旗思⑧羣"
        val row = AiPurifyInput(1, "她看着${first}周围，又面对${second}着迟到的学生。")
        assertEquals(setOf(first, second), book.confirmLabeledNumbers(row).map { it.old }.toSet())
        val wrongNumber = row.copy(input = "她面对${second.replace('旗', '气').replace('陾', '叄')}着学生。")
        assertTrue(book.confirmLabeledNumbers(wrongNumber).isEmpty())
    }

    @Test
    fun mapsNewlyProvedGrammarBackToTheOriginalOffsetAfterTwoCodeRemovals() {
        val header = "本书由【灵梦】整理\n每日更新来自小说群\n外群：602234884\n外群：120320748\n正文"
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(header))
        val prefix = "轳冷⒉_二衤三 ⑷ 拔爸（四）qu^n"
        val infix = "翼陾〇叄⑵冷旗思⑧羣"
        val row = AiPurifyInput(1, "看着${prefix}周围，口味居然意外得复${infix}杂。")
        val plan = AiPurifyEdits.primary(listOf(row), emptyList(), book)
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), book)
        assertEquals("看着周围，口味居然意外地复杂。", AiPurifyEdits.apply(row.input, edits))
        assertEquals(row.input.indexOf("得"), edits.single { it.new == "地" }.start)
    }

    @Test
    fun restoresTheTimeLinkOnlyInAnInstructionToOneAddressee() {
        val row = AiPurifyInput(1, "“我不想你被别人盯着看，出门的披上外套就好。”")
        val expected = row.input.replace("出门的", "出门的时候")
        val draft = rule("typo", "出门的披上外套", "出门的时候披上外套")
        assertEquals(expected, clean(row, listOf(draft), listOf(draft)))
        assertEquals(expected, clean(row, emptyList(), emptyList()))

        val group = row.copy(input = "“出门的披上外套，留下的点起炉子。”")
        assertEquals(group.input, clean(group, emptyList(), emptyList()))
    }

    @Test
    fun preservesCompletedActionsAndOriginalSpeechWhenReviewAgreesWithTheReplacement() {
        val examples = listOf(
            Triple("“这次顺便补充下了，回头再添一件。”", "补充下了", "补充下吧"),
            Triple("“回头再给你补一件吧。”", "补一件吧", "补一件了"),
            Triple("她常年就制服，换件便装反而不自在。", "常年就制服", "常年就穿制服"),
            Triple("小佑是露娜一起读书的朋友，别给认错了。", "是露娜一起", "是和露娜一起"),
        )
        for ((text, old, new) in examples) {
            val row = AiPurifyInput(1, text)
            val draft = rule("typo", old, new)
            val plan = AiPurifyEdits.primary(listOf(row), listOf(draft))
            assertTrue(plan.tickets.isNotEmpty())
            val review = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
            val checks = mutableListOf<AiPurifyWordingCheck>()
            val edits = AiPurifyEdits.finish(listOf(row), plan, review, wordingChecks = checks)
            assertEquals(text, AiPurifyEdits.apply(text, edits))
            assertTrue(checks.isEmpty())
        }
    }

    @Test
    fun leavesAMaskedNameWithoutAnotherReviewTicket() {
        val row = AiPurifyInput(1, "她觉得这里和X格沃兹之类的校园有点像。")
        val draft = rule("typo", "X格沃兹", "霍格沃兹")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(draft))
        assertTrue(plan.tickets.isEmpty())
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply())
        assertEquals(row.input, AiPurifyEdits.apply(row.input, edits))
    }

    @Test
    fun usesNeighboringResponsesToResolveAPersonOrACompletedSentence() {
        val rows = listOf(
            AiPurifyInput(1, "他表示自己确实学过手艺，"),
            AiPurifyInput(2, "“那恰好，我们带你去一趟公会。”"),
            AiPurifyInput(3, "“好的，那就麻烦两位了。”"),
            AiPurifyInput(4, "也许已经有人看过旧日记。"),
            AiPurifyInput(5, "若真发生了，在这里都有知道她的秘密的话……"),
            AiPurifyInput(6, "她拿不准有多少人看过。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).groupBy { it.id }
        assertEquals("他表示自己确实学过手艺。", AiPurifyEdits.apply(rows[0].input, edits[1].orEmpty()))
        assertEquals("若真发生了，在这里都有人知道她的秘密的话……", AiPurifyEdits.apply(rows[4].input, edits[5].orEmpty()))
        assertEquals(rows[0].input, clean(rows[0], emptyList(), emptyList()))
        assertEquals(rows[4].input, clean(rows[4], emptyList(), emptyList()))
    }

    @Test
    fun correctsModifiersAndSpellingWithoutChangingLegitimateUses() {
        val examples = listOf(
            "她说不定会意外得很冷静呢。" to "她说不定会意外地很冷静呢。",
            "眸中闪烁着柔和地光芒，旋即重新暗了下去。" to "眸中闪烁着柔和的光芒，旋即重新暗了下去。",
            "这身并不正式，也不至于显得轻挑。" to "这身并不正式，也不至于显得轻佻。",
            "心理叹了口气，他终于把茶喝完了。" to "心里叹了口气，他终于把茶喝完了。",
            "她意外得很，一下忘记该说什么。" to "她意外得很，一下忘记该说什么。",
            "指尖轻挑了一下，那片薄纱飘了起来。" to "指尖轻挑了一下，那片薄纱飘了起来。",
            "她的眼睛羞涩地望向门口。" to "她的眼睛羞涩地望向门口。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun sendsATwoCharacterInsertionToWordingReviewWhenItHasATicket() {
        val row = AiPurifyInput(1, "请在登记的带上身份证。")
        val inputs = listOf(row)
        val candidate = rule("typo", "登记的带上", "登记的时候带上")
        val plan = AiPurifyEdits.primary(inputs, listOf(candidate))
        val reply = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(plan.tickets.single().key, "agree")))
        val checks = mutableListOf<AiPurifyWordingCheck>()
        val local = AiPurifyEdits.finish(inputs, plan, reply, wordingChecks = checks)
        assertEquals(row.input, AiPurifyEdits.apply(row.input, local))
        val check = checks.single()
        assertEquals("的时候", check.edit.new)
        assertFalse(check.requiresHomophone)
        val approved = AiPurifyEdits.mergeWordingChecks(inputs, local, listOf(check.edit))
        assertEquals("请在登记的时候带上身份证。", AiPurifyEdits.apply(row.input, approved))
    }

    @Test
    fun keepsTheQuoteWhenACompleteKnownGroupNumberFollowsIt() {
        val header = "本书由【灵梦】整理\n每日更新来自小说群\n中转群：689580405\n正文"
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(header))
        val code = "陸爸镹巫虾笼是⊙@无帬"
        val row = AiPurifyInput(1, "“${code}这类情况我来处理。”")
        assertEquals(code, book.confirmLabeledNumbers(row).single().old)
        val plan = AiPurifyEdits.primary(listOf(row), emptyList(), book)
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(), book)
        assertEquals("“这类情况我来处理。”", AiPurifyEdits.apply(row.input, edits))
        assertTrue(book.confirmLabeledNumbers(row.copy(input = row.input.replace('虾', '棋'))).isEmpty())
    }

    @Test
    fun keepsTheLowerBoundOfAnAgeWhenChapterReviewMistakesTheSignForNoise() {
        val row = AiPurifyInput(1, "一个14岁，一个5000岁＋……她们看上去却差不多大。")
        val proposal = rule("noise", "＋", "")
        assertEquals(row.input, clean(row, listOf(proposal), listOf(proposal)))
        assertEquals(row.input, clean(row, emptyList(), listOf(proposal)))
    }

    @Test
    fun separatesPeopleOnlyWhenTheirNamesAreUsedIndependentlyInTheScene() {
        val inputs = listOf(
            AiPurifyInput(1, "小安起身，示意大伙坐下。"),
            AiPurifyInput(2, "系着围裙的阿苑走过来。"),
            AiPurifyInput(3, "小安阿苑和小佑都笑了出来。"),
        )
        val plan = AiPurifyEdits.primary(inputs, emptyList())
        val edits = AiPurifyEdits.finish(inputs, plan, AiPurifyReviewReply())
        assertEquals("小安、阿苑和小佑都笑了出来。", AiPurifyEdits.apply(inputs[2].input, edits))
        assertEquals(inputs[2].input, clean(inputs[2], emptyList(), emptyList()))
    }

    @Test
    fun removesTheWholeVerifiedPublisherNumberWhenTheProposalStopsEarly() {
        val header = "本书由【灵梦】整理\n每日更新来自小说群\n外群：120320748\n正文"
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(header))
        val code = "玲梦异（二）O山e〡r灵qi肆把"
        val row = AiPurifyInput(1, "客人不${code}动声色，等着门外的回答。")
        val proposal = rule("ad", code, "把")
        val inputs = listOf(row)
        val plan = AiPurifyEdits.primary(inputs, listOf(proposal), book)
        val result = AiPurifyEdits.finish(inputs, plan, AiPurifyReviewReply(), book)
        assertEquals("客人不动声色，等着门外的回答。", AiPurifyEdits.apply(row.input, result))
        assertEquals(code, result.single().old)

        val differentNumber = row.copy(input = row.input.replace('把', '九'))
        assertTrue(book.confirmStampedNumbers(differentNumber, Regex("玲梦")).isEmpty())
    }

    @Test
    fun resolvesACompleteGroupInsertionOnlyWithRepeatedIntactPlaceNames() {
        val header = "本书由【灵梦】整理\n每日更新来自小说群\n外群：120320748\n"
        val name = "白榆石桥魔法学院"
        val mentions = listOf("今日${name}放假。", "众人坐车抵达${name}。", "我把行李寄到${name}的门房。")
        val withNames = checkNotNull((header + mentions.joinToString("\n")).reader().buffered().use {
            AiPurifyBookWatermarks.fromLocalText(it)
        })
        val duplicates = checkNotNull((header + List(3) { mentions.first() }.joinToString("\n")).reader().buffered().use {
            AiPurifyBookWatermarks.fromLocalText(it)
        })
        val code = "QUNyi玲盈起（四）洽 鸠寺玖巴"
        val row = AiPurifyInput(1, "她到白榆石桥魔${code}法学院报到。")
        val patch = withNames.confirmLabeledNumbers(row).single()
        assertEquals(code, patch.old)
        assertEquals("她到${name}报到。", AiPurifyEdits.apply(row.input, listOf(patch)))
        assertTrue(duplicates.confirmLabeledNumbers(row).isEmpty())
        assertTrue(withNames.confirmLabeledNumbers(row.copy(input = row.input.replace("鸠寺", "学生"))).isEmpty())
        assertTrue(withNames.confirmLabeledNumbers(row.copy(input = row.input.replace("白榆石桥", "茫川渡口"))).isEmpty())
    }

    @Test
    fun restoresRepeatedSceneSeparatorsAndAPreviouslyDescribedDesign() {
        val rows = listOf(
            AiPurifyInput(1, "他关了门。"),
            AiPurifyInput(2, "……，"),
            AiPurifyInput(3, "这个结构很复杂。"),
            AiPurifyInput(4, "“这个阵法解构，可以手动搭建吧？”"),
            AiPurifyInput(5, "……"),
            AiPurifyInput(6, "她随后去了城外。"),
            AiPurifyInput(7, "……"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).groupBy { it.id }
        assertEquals(setOf(2, 4), edits.keys)
        assertEquals("……", AiPurifyEdits.apply(rows[1].input, edits.getValue(2)))
        assertEquals("“这个阵法结构，可以手动搭建吧？”", AiPurifyEdits.apply(rows[3].input, edits.getValue(4)))
        assertEquals(rows[1].input, clean(rows[1], emptyList(), emptyList()))
        assertEquals(rows[3].input, clean(rows[3], emptyList(), emptyList()))
    }

    @Test
    fun retainsUnquotedInventedMagicWhenTheBookUsesItsNameInDifferentScenes() {
        val book = checkNotNull(
            "小希研发出了念写的魔法。\n她使用念写魔法描下窗外的景色。\n老师用念写魔法记录了这次实验。"
                .reader().buffered().use { AiPurifyBookWatermarks.fromLocalText(it) },
        )
        val row = AiPurifyInput(1, "“记得念写出来给老师看看哦。”")
        assertTrue(book.removesAttestedTerm(row, AiPurifyEdit(1, row.input.indexOf('念'), "念", "", "noise")))
        val inputs = listOf(row)
        val wronglySimplified = rule("typo", "念写", "写")
        val plan = AiPurifyEdits.primary(inputs, listOf(wronglySimplified), book)
        assertTrue(plan.tickets.isEmpty())
        val review = AiPurifyReviewReply(additional = listOf(wronglySimplified))
        val edits = AiPurifyEdits.finish(inputs, plan, review, book)
        assertEquals(row.input, AiPurifyEdits.apply(row.input, edits))
    }

    @Test
    fun removesTheWholeGroupSpanBetweenTheNegativeParticleAndVerb() {
        val code = "逡起⒉衤三笼U⑷九⒎山 私"
        val row = AiPurifyInput(1, "她今天不在，还${code}没办法问。")
        val shorter = AiPurifyRuleCandidate(1, null, code, "逡起私")
        assertEquals("她今天不在，还没办法问。", clean(row, listOf(shorter), emptyList()))
        val prose = row.copy(input = "她今天不在，还逡巡片刻之后没办法进去。")
        assertEquals(prose.input, clean(prose, emptyList(), emptyList()))
    }

    @Test
    fun preservesMingAsAVerbInATeaSceneEvenWhenTheChapterReviewAgrees() {
        val row = AiPurifyInput(1, "主人端起茶盏慢慢茗着。")
        val proposal = rule("typo", "茗着", "抿着")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(proposal))
        val review = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        val wording = mutableListOf<AiPurifyWordingCheck>()
        val result = AiPurifyEdits.finish(listOf(row), plan, review, wordingChecks = wording)
        assertEquals(row.input, AiPurifyEdits.apply(row.input, result))
        assertTrue(wording.isEmpty())
    }

    @Test
    fun removesTheSignedCodeWithoutDuplicatingTheQuestionVerbOrDroppingItsAspect() {
        val code = "灵猛D仪磷>尹（七）泗巫⑨事』鸠捌(("
        val row = AiPurifyInput(1, "饭后她找机会问${code}了阿姨关于明天的事情。")
        val proposal = rule("ad", code + "了", "问了")
        assertEquals("饭后她找机会问了阿姨关于明天的事情。", clean(row, listOf(proposal), emptyList()))
        val prose = row.copy(input = "饭后她找机会问清楚了阿姨关于明天的安排。")
        assertEquals(prose.input, clean(prose, emptyList(), emptyList()))
    }

    @Test
    fun usesTheActualVerbAndComplementToResolveMistypedParticles() {
        val examples = listOf(
            "语气冰冷的在心里念着这句话。" to "语气冰冷地在心里念着这句话。",
            "他低声的叹了一口气，没再说什么。" to "他低声地叹了一口气，没再说什么。",
            "老师回来得早，学生回的比预计得晚。" to "老师回来得早，学生回得比预计得晚。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
        val valid = AiPurifyInput(1, "回的比留下的多。她听到了无声的叹息。")
        val attempt = rule("typo", "无声的叹息", "无声地叹息")
        assertEquals(valid.input, clean(valid, listOf(attempt), listOf(attempt)))
    }

    @Test
    fun repairsClearClauseMistypesWithoutChangingAReadableExpression() {
        val examples = listOf(
            "不必磨合，一开始就是最舒服的状态开始。" to "不必磨合，一开始就是最舒服的状态。",
            "没什么难的，只是想咽下那颗药一样简单。" to "没什么难的，只是像咽下那颗药一样简单。",
            "常言道好刚用在刀刃上，这些材料要省着用。" to "常言道好钢用在刀刃上，这些材料要省着用。",
            "这是成年后拥有的东西，独立、自有、责任和选择。" to "这是成年后拥有的东西，独立、自由、责任和选择。",
            "带上伪善的“好邻居”面具，她继续打听大家的秘密。" to "戴上伪善的“好邻居”面具，她继续打听大家的秘密。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
        val valid = AiPurifyInput(1, "我们只是想忍住哀伤。记得带上备用面具，别忘了工具。")
        assertEquals(valid.input, clean(valid, emptyList(), emptyList()))
    }

    @Test
    fun repairsAnInterruptedMannerClauseWhenTheNextParagraphNamesTheSameExpression() {
        val malformed = AiPurifyInput(1, "她带着谦逊有礼地微微躬身，向众人致谢。")
        val description = AiPurifyInput(2, "谦逊有礼的样子让人放下戒心。")
        val rows = listOf(malformed, description)
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val result = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals("她谦逊有礼地微微躬身，向众人致谢。", AiPurifyEdits.apply(malformed.input, result))
        assertEquals(malformed.input, clean(malformed, emptyList(), emptyList()))
        val valid = malformed.copy(input = "她带着谦逊有礼的神情微微躬身，向众人致谢。")
        assertEquals(valid.input, clean(valid, emptyList(), emptyList()))
    }

    @Test
    fun describesTheFullMarkedGroupPrefixBeforeTheContrastForReview() {
        val prefix = "群④吴淋柒伍 斯陆IV&XX⑨ ⑧"
        val row = AiPurifyInput(1, "　$prefix 但是他已经走远了。")
        val inputs = listOf(row)
        for (first in listOf(emptyList(), listOf(rule("noise", prefix, "")))) {
            val plan = AiPurifyEdits.primary(inputs, first)
            val ticket = plan.tickets.single { it.edits.singleOrNull()?.old == prefix }
            assertTrue(ticket.observations.any { "大写符号" in it && "转折词" in it })
            val checked = AiPurifyReviewReply(listOf(AiPurifyReviewDecision(ticket.key, "agree")))
            val edits = AiPurifyEdits.finish(inputs, plan, checked)
            assertEquals("　 但是他已经走远了。", AiPurifyEdits.apply(row.input, edits))
        }
        val normal = row.copy(input = "群④里的林师傅谈到 IV&XX，但是他已经走远了。")
        assertEquals(normal.input, clean(normal, emptyList(), emptyList()))
    }

    @Test
    fun sendsAnAnchoredMislabeledChineseReplacementForIndependentWordingReview() {
        val row = AiPurifyInput(1, "远方的轮廓一点点摸糊起来，灯光渐暗。")
        val rows = listOf(row)
        val proposal = rule("noise", "摸糊起来", "模糊起来")
        val plan = AiPurifyEdits.primary(rows, emptyList()).copy(reviewIds = setOf(1))
        val checks = mutableListOf<AiPurifyWordingCheck>()
        val result = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(additional = listOf(proposal)), wordingChecks = checks)
        assertTrue(result.isEmpty())
        assertTrue(checks.single().requiresHomophone)
        val approved = AiPurifyEdits.mergeWordingChecks(rows, result, listOf(checks.single().edit))
        assertEquals("远方的轮廓一点点模糊起来，灯光渐暗。", AiPurifyEdits.apply(row.input, approved))
    }

    @Test
    fun completesTheRelationOnlyWhenTheHeadNounOrNextClauseIsPresent() {
        val examples = listOf(
            "这块地的灵力不逊于中等面积林地的灵力。" to "这块地的灵力不逊于中等面积的林地的灵力。",
            "最后小南的建议下选购了一盒茶叶。" to "最后在小南的建议下选购了一盒茶叶。",
            "细小的线条都呈现出，正面的图案要能看清。" to "细小的线条都呈现出来，正面的图案要能看清。",
            "那就是小南老师办得那几次聚会上，当晚大家互通消息。" to
                "那就是小南老师办的那几次聚会上，当晚大家互通消息。",
            "由于没有胸前只别着鲜花，没有戴校徽的她被拦了下来。" to
                "由于胸前只别着鲜花，没有戴校徽的她被拦了下来。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
        val valid = AiPurifyInput(1, "没有戴校徽的人留在门口。匆忙搞得这次茶会上差点没了茶。")
        assertEquals(valid.input, clean(valid, emptyList(), emptyList()))
    }

    @Test
    fun resolvesSimilarWordsFromTheSameScenesPhysicalEvidence() {
        val rows = listOf(
            AiPurifyInput(1, "手上的活很费神。"),
            AiPurifyInput(2, "他揉了揉眼睛，在不影响次日经历的前提下还能做一件。"),
            AiPurifyInput(3, "束带勒进皮肤，留下红印。"),
            AiPurifyInput(4, "他画出了束带和轻微下限的痕迹。"),
            AiPurifyInput(5, "……"),
            AiPurifyInput(6, "标注里写着束带有轻微下限的轮廓。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).groupBy { it.id }
        assertEquals(setOf(2, 4), edits.keys)
        assertEquals("他揉了揉眼睛，在不影响次日精力的前提下还能做一件。", AiPurifyEdits.apply(rows[1].input, edits.getValue(2)))
        assertEquals("他画出了束带和轻微下陷的痕迹。", AiPurifyEdits.apply(rows[3].input, edits.getValue(4)))
    }

    @Test
    fun keepsACompleteRateExpressionWhenTheProposalCutsIntoIt() {
        val group = "〜⑥覇 （九）吾爸零寺冷屋】帬"
        val row = AiPurifyInput(1, "检测通过，命${group}中率伯分之伯。")
        val tooBroad = rule("ad", row.input, "检测通过。")
        assertEquals("检测通过，命中率百分之百。", clean(row, listOf(tooBroad), listOf(tooBroad)))
        val literal = AiPurifyInput(1, "他说命中率是百分之百。")
        assertEquals(literal.input, clean(literal, emptyList(), emptyList()))
    }

    @Test
    fun removesInternalSpacesWithTheCompleteGroupWhileKeepingTheDescription() {
        val group = "帬崎霖 疤舞思⒍芭 企鳍"
        val row = AiPurifyInput(1, "她抬起冻得雪白的${group}细腻手腕，向大家挥手。")
        val first = rule("noise", "${group}细腻手腕", "细腻手腕")
        val review = listOf("帬崎霖", "疤舞思⒍芭", "企鳍").map { rule("noise", it, "") }
        assertEquals("她抬起冻得雪白的细腻手腕，向大家挥手。", clean(row, listOf(first), review))
        val literal = AiPurifyInput(1, "原文写了一个带组号的群聊，群里的人手腕雪白。")
        assertEquals(literal.input, clean(literal, emptyList(), emptyList()))
    }

    @Test
    fun fixesARepeatedActionAndRecognizesTheExplicitObjectOfARelativeClause() {
        val inputs = listOf(
            "他们继续说笑，兴高采烈地聊着旧事。" to "他们继续说笑，兴高采烈地聊着旧事。",
            "大家坐了下来，继续乐呵呵地继续聊天。" to "大家坐了下来，乐呵呵地继续聊天。",
            "她推着挂在救生圈上小桃的哥哥，向池边走去。" to "她推着挂在救生圈上的小桃的哥哥，向池边走去。",
            "她回神，才意思到自己忘了带包了。" to "她回神，才意识到自己忘了带包了。",
            "厨房的侍者端着托盘露过，小桃要了一杯茶。" to "厨房的侍者端着托盘路过，小桃要了一杯茶。",
        )
        for ((source, expected) in inputs) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun offersGrammaticalRepairsWithEvidenceAndAppliesOnlyConfirmedTickets() {
        val examples = listOf(
            "车夫心满意足得接过酒杯，才让开大门。" to "车夫心满意足地接过酒杯，才让开大门。",
            "他在熄灯前偷偷溜了门后，等候钟声。" to "他在熄灯前偷偷溜到门后，等候钟声。",
            "讲师换了个玩笑用来活泼气氛。" to "讲师换了个玩笑用来活跃气氛。",
            "药方注明，触发后用集中灵力即可解除标记。" to "药方注明，触发后集中灵力即可解除标记。",
            "城门关上了，她冲了进房间。" to "城门关上了，她冲进了房间。",
        )
        val rows = examples.mapIndexed { index, (text) -> AiPurifyInput(index + 1, text) }
        val plan = AiPurifyEdits.primary(rows, emptyList())
        assertEquals(rows.map { it.id }, plan.tickets.map { it.rowId })
        assertTrue(plan.tickets.all { it.sourceProof && it.observations.any { reason -> "核对" in reason } })
        assertTrue(AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).isEmpty())

        val decisions = plan.tickets.map { ticket ->
            AiPurifyReviewDecision(ticket.key, if (ticket.rowId == 3) "keep" else "agree")
        }
        val accepted = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(decisions)).groupBy { it.id }
        assertEquals(examples.mapIndexed { index, (original, corrected) -> if (index == 2) original else corrected },
            rows.map { AiPurifyEdits.apply(it.input, accepted[it.id].orEmpty()) })
    }

    @Test
    fun leavesNounModifiersAndAlreadyCompleteDirectionsOutOfGrammaticalReview() {
        val rows = listOf(
            AiPurifyInput(1, "他放下心来，露出心满意足的笑容。"),
            AiPurifyInput(2, "她走出了门，随后又悄悄走到角落。"),
            AiPurifyInput(3, "现场是十分活泼的气氛。"),
            AiPurifyInput(4, "调动魔力即可解除效果。"),
        )
        assertTrue(AiPurifyEdits.primary(rows, emptyList()).tickets.isEmpty())
    }

    @Test
    fun retainsTheSchoolAsTheSubjectEvenWhenTheReviewerAgreesToChangeIt() {
        val row = AiPurifyInput(1, "比惨的话，当时的维多利加一门不会输的。")
        val draft = rule("typo", "一门", "一定")
        assertEquals(row.input, clean(row, listOf(draft), listOf(draft)))
        val ordinaryTypo = AiPurifyInput(1, "他说他一门要来帮你。")
        val plan = AiPurifyEdits.primary(listOf(ordinaryTypo), listOf(draft))
        assertEquals(1, plan.tickets.size)
    }

    @Test
    fun deletesAnEntireDisguisedGroupInsideTodayEvenWhenTheDraftMissesItsFirstDigit() {
        val group = "起灵玐（五）（〇四）〫〬（六）⑻}⒎七峮"
        val row = AiPurifyInput(1, "有什么东西能够记录今${group}天，她一定会留下来。")
        val draft = rule("ad", group.drop(1), "")
        assertEquals("有什么东西能够记录今天，她一定会留下来。", clean(row, listOf(draft), listOf(draft)))
        val normal = AiPurifyInput(1, "她从今起七天都会把日记带在身边。")
        assertEquals(normal.input, clean(normal, emptyList(), emptyList()))
    }

    @Test
    fun distinguishesAPersonsTemperamentFromTheActionOfLiveningUpTheRoom() {
        val row = AiPurifyInput(1, "老师很欣赏她的活泼，觉得这孩子可以用来活泼气氛。")
        assertEquals("老师很欣赏她的活泼，觉得这孩子可以用来活跃气氛。", clean(row, emptyList(), emptyList()))
        val normal = AiPurifyInput(1, "老师很欣赏她的活泼，想着用来营造一种活泼的气氛。")
        assertEquals(normal.input, clean(normal, emptyList(), emptyList()))
    }

    @Test
    fun asksTheReviewerToCheckTheAddresseeAndMentorAgainstTheirRolesInTheSource() {
        val rows = listOf(
            AiPurifyInput(1, "小南站在原地看着小桃的身影消失在门外。"),
            AiPurifyInput(2, "小李问小南和小桃相处得怎么样。"),
            AiPurifyInput(3, "小南脚步轻快地打开门去喊人了。"),
            AiPurifyInput(4, "“小南小姐！小叶小姐！晚饭开始了哦。”"),
            AiPurifyInput(5, "比试的时候，维多利加一门都是一起出席的。"),
            AiPurifyInput(6, "关于收徒的事，芙兰跟维多利加申请过。"),
            AiPurifyInput(7, "一次，维多利加突然这样说。"),
            AiPurifyInput(8, "这是他的师妹，维多利亚妈妈的弟子，是女儿般的存在。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val roleTickets = plan.tickets.filter { it.rowId in setOf(4, 8) && it.sourceProof }
        assertEquals(listOf("小桃", "加"), roleTickets.map { it.edits.single().new })
        val accepted = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(
            roleTickets.map { AiPurifyReviewDecision(it.key, "agree") },
        )).groupBy { it.id }
        assertEquals("“小桃小姐！小叶小姐！晚饭开始了哦。”", AiPurifyEdits.apply(rows[3].input, accepted[4].orEmpty()))
        assertEquals("这是他的师妹，维多利加妈妈的弟子，是女儿般的存在。", AiPurifyEdits.apply(rows[7].input, accepted[8].orEmpty()))
        val distinctPeople = rows.filterNot { it.id == 2 } + AiPurifyInput(9, "维多利亚也在山脚下收过一名弟子。")
        assertTrue(AiPurifySourceEvidence.characterRoleChecks(distinctPeople).isEmpty())
    }

    @Test
    fun extendsAPartialGroupDeletionOnlyWhenTheSameActorsNameIsEstablished() {
        val code = "奇贰散澪〩思究〲VII>》III泗宭"
        val rows = listOf(
            AiPurifyInput(1, "芙${code}兰嘟起脸来。"),
            AiPurifyInput(2, "芙兰放下了茶杯。"),
            AiPurifyInput(3, "芙兰看向门外。"),
            AiPurifyInput(4, "芙兰后退了一步。"),
        )
        val draft = rule("noise", code.drop(1), "")
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).filter { it.id == 1 }
        assertEquals("芙兰嘟起脸来。", AiPurifyEdits.apply(rows[0].input, edits))
        val distinctName = rows + AiPurifyInput(5, "芙奇兰坐在门边。")
        val alternate = AiPurifyEdits.primary(distinctName, listOf(draft))
        assertTrue(alternate.sourceFacts.none { it.id == 1 && it.old == code })
    }

    @Test
    fun connectsTheTimePhraseAndRechecksTheDegreeParticleAfterRemovingGroupCodes() {
        val timeCode = "依陵⑴⑦寺V就咝久爸qun"
        val time = AiPurifyInput(1, "但是到${timeCode}现在为止，我一直在学习。")
        val timeDraft = rule("noise", "到${timeCode}现在为止", "到依陵现在为止")
        assertEquals("但是到现在为止，我一直在学习。", clean(time, listOf(timeDraft), listOf(timeDraft)))
        val degreeCode = "玲梦器亻尔I II笼si玖⑦（三）逝〰"
        val degree = AiPurifyInput(1, "衣着华丽的几人就要夸张${degreeCode}地多了，都戴着帽子。")
        val degreeDraft = rule("noise", "夸张${degreeCode}地多了", "夸张地多了")
        assertEquals("衣着华丽的几人就要夸张得多了，都戴着帽子。", clean(degree, listOf(degreeDraft), listOf(degreeDraft)))
    }

    @Test
    fun keepsThePronounBoundToTheCharacterWhoseLookWasAnswered() {
        val row = AiPurifyInput(1, "他看向小女孩，带着询问的眼神，女孩也理解了她的意思，微不可查的比着口型。")
        val review = rule("typo", "她的意思", "他的意思")
        assertEquals("他看向小女孩，带着询问的眼神，女孩也理解了他的意思，微不可查地比着口型。",
            clean(row, emptyList(), listOf(review)))
        val severalPeople = AiPurifyInput(1, "他看向小女孩，带着询问的眼神，但护士先开了口，女孩也理解了她的意思。")
        assertEquals(severalPeople.input, clean(severalPeople, emptyList(), emptyList()))
    }

    @Test
    fun usesTheObjectAndClauseStructureToConfirmSmallSpellingRepairs() {
        val rows = listOf(
            "上次的提议考虑的怎么样？" to "上次的提议考虑得怎么样？",
            "每一扇门旁都挂着一副画，这种堆砌的感觉让人眼花缭乱。" to
                "每一扇门旁都挂着一幅画，这种堆砌的感觉让人眼花缭乱。",
            "护士拉起出床铺两侧的绑带。" to "护士拉起床铺两侧的绑带。",
            "好消息；还没下雨；坏消息：大家都没有雨伞。" to "好消息：还没下雨；坏消息：大家都没有雨伞。",
            "她伸手，失意着后颈的位置。" to "她伸手，示意着后颈的位置。",
            "他平静的应了下来。" to "他平静地应了下来。",
            "你考虑的怎么样？她平静的神态始终没变。" to "你考虑的怎么样？她平静的神态始终没变。",
            "这是通过握手表示有好的礼仪，伸手是表示放下武器并心怀友好。" to
                "这是通过握手表示友好的礼仪，伸手是表示放下武器并心怀友好。",
        )
        for ((input, output) in rows) {
            assertEquals(output, clean(AiPurifyInput(1, input), emptyList(), emptyList()))
        }
    }

    @Test
    fun appliesAConfirmedRedundantAspectDeletionOnlyWhenTheGroupTravelsTogether() {
        val row = AiPurifyInput(1, "拿到配方，她带着了两位老师，来到门口。")
        val accepted = rule("typo", "带着了两位", "带着两位")
        assertEquals("拿到配方，她带着两位老师，来到门口。", clean(row, listOf(accepted), listOf(accepted)))
        val separateAction = AiPurifyInput(1, "她带着了不得的武器，来到门口。")
        assertEquals(separateAction.input, clean(separateAction, emptyList(), emptyList()))
    }

    @Test
    fun removesTheObfuscatedPublisherStampFromTheEndOfTheQuoteWithoutRemovingPunctuation() {
        val row = AiPurifyInput(1, "“不，我不会有事啦灵*,梦-^首&发。”")
        val first = rule("ad", "啦灵*,梦-^首&发", "啦")
        assertEquals("“不，我不会有事啦。”", clean(row, listOf(first), listOf(first)))
        val unrelated = AiPurifyInput(1, "“这是谁发的公告？”她猜是灵梦首发。")
        assertEquals(unrelated.input, clean(unrelated, emptyList(), emptyList()))
    }

    @Test
    fun removesAnAspectParticleBeforeAnAlreadyRepeatedActionForTheEstablishedSubject() {
        val rows = listOf(
            AiPurifyInput(1, "伊蕾娜了笑了笑，表情很平静。"),
            AiPurifyInput(2, "伊蕾娜听见了门外的脚步声。"),
            AiPurifyInput(3, "伊蕾娜看向门外。"),
            AiPurifyInput(4, "她听了笑了笑。"),
            AiPurifyInput(5, "伊蕾娜了"),
        )
        val rules = listOf(rule("typo", "伊蕾娜了笑了笑", "伊蕾娜笑了笑"))
        val plan = AiPurifyEdits.primary(rows, rules)
        val output = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).groupBy { it.id }
        assertEquals(setOf(1), output.keys)
        assertEquals("伊蕾娜笑了笑，表情很平静。", AiPurifyEdits.apply(rows[0].input, output.getValue(1)))
    }

    @Test
    fun fixesTheFutureActionWithoutReplacingItsDayWithARepeatedOccurrence() {
        val row = AiPurifyInput(1, "“那我明天都在把命用光喔？”")
        val semanticDrift = rule("typo", "明天", "每天")
        assertEquals("“那我明天都要把命用光喔？”", clean(row, listOf(semanticDrift), listOf(semanticDrift)))
        val continuousAction = AiPurifyInput(1, "“我明天都在把玩这些工具。”")
        assertEquals(continuousAction.input, clean(continuousAction, emptyList(), emptyList()))
    }

    @Test
    fun retainsTheUnusualPunInTheSpokenNickname() {
        val row = AiPurifyInput(1, "“切，你这恶魔，歰欲恶魔。”")
        val draft = rule("typo", "歰欲恶魔", "色欲恶魔")
        assertEquals(row.input, clean(row, listOf(draft), listOf(draft)))
    }

    @Test
    fun sendsAnExplicitMentoringRelationAndPriorPronounToReview() {
        val rows = listOf(
            AiPurifyInput(1, "小南最早是用扫帚的，从那天起，他有时也使用魔毯。"),
            AiPurifyInput(2, "到了路口，小南抬眼看着她的师妹。"),
            AiPurifyInput(3, "“感觉怎么样？”"),
            AiPurifyInput(4, "小桃有点走神，过了一会儿才反应过来是跟她说话。"),
            AiPurifyInput(5, "“谢谢你，师兄。”"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val ticket = plan.tickets.single { it.rowId == 2 && it.sourceProof }
        assertTrue(ticket.observations.any { "第 1 段" in it && "师兄" in it })
        assertTrue(AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).isEmpty())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(listOf(AiPurifyReviewDecision(ticket.key, "agree"))))
        assertEquals("到了路口，小南抬眼看着他的师妹。", AiPurifyEdits.apply(rows[1].input, edits))
        val otherScene = rows.dropLast(1) + AiPurifyInput(5, "“谢谢你，师姐。”")
        assertTrue(AiPurifySourceEvidence.characterRoleChecks(otherScene).isEmpty())
    }

    @Test
    fun distinguishesAConclusionAndAMovementFromOrdinarySpokenUses() {
        val rows = listOf(
            "有些麻烦，总得来说还是利大于弊。" to "有些麻烦，总的来说还是利大于弊。",
            "我们总得来说这件事。" to "我们总得来说这件事。",
            "她愉快地扑倒被子上打滚。" to "她愉快地扑到被子上打滚。",
            "她扑倒那个歹徒。" to "她扑倒那个歹徒。",
            "旅人手指颤抖的，把刚发现的东西，分享给了同伴。" to "旅人手指颤抖，把刚发现的东西，分享给了同伴。",
        )
        for ((input, output) in rows) {
            assertEquals(output, clean(AiPurifyInput(1, input), emptyList(), emptyList()))
        }
    }

    @Test
    fun preservesTheRestrictingParticleWhenTheProposedDeletionExtendsBeyondThePublisherCode() {
        val code = "玲梦流:冷}迩~二氵丝捌⑧师"
        val row = AiPurifyInput(1, "“只${code}建议两个人相处的时候说哦。”")
        val broad = rule("ad", "只$code", "")
        assertEquals("“只建议两个人相处的时候说哦。”", clean(row, listOf(broad), listOf(broad)))
        val ordinary = AiPurifyInput(1, "“只建议玲梦流派中的成员这样做。”")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
    }

    @Test
    fun repairsAnIdiomAndItsObjectWithoutLosingNeighboringParticles() {
        val row = AiPurifyInput(1, "不拘小格的恶魔，便也将至抛在脑后，期待着早饭。")
        val broad = rule("typo", "便也将至抛在脑后", "便将之抛在脑后")
        assertTrue(AiPurifyEdits.primary(listOf(row), listOf(broad)).tickets.isEmpty())
        assertEquals("不拘小节的恶魔，便也将之抛在脑后，期待着早饭。", clean(row, listOf(broad), listOf(broad)))
        val additionalClaim = rule("typo", "便也将至抛在脑后", "便也将之留在心里")
        assertTrue(AiPurifyEdits.primary(listOf(row), listOf(additionalClaim)).tickets.isNotEmpty())
        val otherUse = AiPurifyInput(1, "节日将至，工坊的风格不拘一格。")
        assertEquals(otherUse.input, clean(otherUse, emptyList(), emptyList()))
    }

    @Test
    fun usesTheNextReplyAndTwoPeopleInThePriorActionToGroundSmallCorrections() {
        val rows = listOf(
            AiPurifyInput(1, "“来帮忙了，今天要做什么。”"),
            AiPurifyInput(2, "“那还是帮我处理下食材。”"),
            AiPurifyInput(3, "两人的手抓在盘子上。"),
            AiPurifyInput(4, "然后不抓盘子，握在了一起。"),
            AiPurifyInput(5, "“……”"),
            AiPurifyInput(6, "“……”"),
            AiPurifyInput(7, "令人俱沉默着，大概有三四秒的样子，小南才抽回手来。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()).groupBy { it.id }
        assertEquals(setOf(1, 7), edits.keys)
        assertEquals("“来帮忙了，今天要做什么？”", AiPurifyEdits.apply(rows[0].input, edits.getValue(1)))
        assertEquals("两人俱沉默着，大概有三四秒的样子，小南才抽回手来。", AiPurifyEdits.apply(rows[6].input, edits.getValue(7)))
        val differentReplies = rows.map { row ->
            if (row.id == 2 || row.id == 6) row.copy(input = "他放下了杯子。") else row
        }
        assertTrue(AiPurifyEdits.primary(differentReplies, emptyList()).sourceFacts.isEmpty())
    }

    @Test
    fun restoresTheMissingSpeechVerbWithoutChangingTheLimitOnWhatCanBeSaid() {
        val row = AiPurifyInput(1, "她以前也是这样想的，但现在嘛，只能大家在不同的时期有不同的想法。")
        val changesMeaning = rule("typo", "只能大家", "只是大家")
        assertEquals("她以前也是这样想的，但现在嘛，只能说大家在不同的时期有不同的想法。",
            clean(row, listOf(changesMeaning), listOf(changesMeaning)))
        val ordinaryAbility = AiPurifyInput(1, "她以前也是这样想的，但现在嘛，只能留在这里陪着孩子。")
        assertEquals(ordinaryAbility.input, clean(ordinaryAbility, emptyList(), emptyList()))
    }

    @Test
    fun fixesThePredicateAndDegreeParticleWithAnExplicitObjectAndAction() {
        val pairs = listOf(
            "忧郁着那两人的前程，她叹了口气。" to "忧虑着那两人的前程，她叹了口气。",
            "身体反应的快了，不过尾巴还不听指挥。" to "身体反应得快了，不过尾巴还不听指挥。",
            "她仍保持着了训练开始时的状态，站了两个小时。" to "她仍保持着训练开始时的状态，站了两个小时。",
            "他是记住附近大半条街巷的日本痛，对和风的认识很深。" to
                "他是记住附近大半条街巷的日本通，对和风的认识很深。",
            "她有些忧郁，身体反应的信号也变了。" to "她有些忧郁，身体反应的信号也变了。",
        )
        for ((input, expected) in pairs) {
            assertEquals(expected, clean(AiPurifyInput(1, input), emptyList(), emptyList()))
        }
    }

    @Test
    fun repairsThePunctuationAndClassifierOnlyWhenOtherParagraphsConfirmTheirUse() {
        val rows = listOf(
            AiPurifyInput(1, "这种状态持续不了多久。"),
            AiPurifyInput(2, "眼下这幅状态，他还不敢出门。"),
            AiPurifyInput(3, "“你怎么把伞带过来了？要换给我吗。”"),
            AiPurifyInput(4, "“不是，是帮别人转交的。”"),
            AiPurifyInput(5, "在无关紧要的事情上，大家是有任性的权力的，"),
            AiPurifyInput(6, "客厅里那些睡着的孩子陆续醒了过来。"),
        )
        val repaired = AiPurifySourceEvidence.groundedWording(rows).groupBy { it.id }
        assertEquals(setOf(2, 3, 5), repaired.keys)
        assertEquals("眼下这种状态，他还不敢出门。", AiPurifyEdits.apply(rows[1].input, repaired.getValue(2)))
        assertEquals("“你怎么把伞带过来了？要换给我吗？”", AiPurifyEdits.apply(rows[2].input, repaired.getValue(3)))
        assertEquals("在无关紧要的事情上，大家是有任性的权力的。", AiPurifyEdits.apply(rows[4].input, repaired.getValue(5)))
        assertTrue(AiPurifySourceEvidence.groundedWording(rows.filter { it.id in setOf(2, 3, 5) }).isEmpty())
    }

    @Test
    fun removesTheRepeatedArrivalComplementEvenWhenTheProposalUsesTheWholePhrase() {
        val row = AiPurifyInput(1, "这时候小桃及时赶到到，喘着气坐了下来。")
        val broad = rule("typo", "及时赶到到", "及时赶到")
        val review = rule("typo", "赶到到", "赶到")
        assertEquals("这时候小桃及时赶到，喘着气坐了下来。", clean(row, listOf(broad), listOf(review)))
        val destination = AiPurifyInput(1, "小桃及时赶到到处都是围栏的场地。")
        assertEquals(destination.input, clean(destination, emptyList(), emptyList()))
    }

    @Test
    fun usesThePriorWarningToRestoreItsProhibition() {
        val rows = listOf(
            AiPurifyInput(1, "“不要这么指着人，很没有礼貌。”"),
            AiPurifyInput(2, "她收回了手。"),
            AiPurifyInput(3, "“下次我不在你就没这么好运了，至少在姐姐面前被乱指东西了。”"),
        )
        val edit = AiPurifySourceEvidence.groundedWording(rows).single()
        assertEquals("“下次我不在你就没这么好运了，至少在姐姐面前别乱指东西了。”",
            AiPurifyEdits.apply(rows.last().input, listOf(edit)))
        assertTrue(AiPurifySourceEvidence.groundedWording(rows.drop(1)).isEmpty())
    }

    @Test
    fun usesPhysicalRecoveryAndCompletePhrasesToResolveSpellingAndWordOrder() {
        val examples = listOf(
            "对方也少见的陷入了震惊。" to "对方也少见地陷入了震惊。",
            "她前阵子有营养不良的情况，修养半个月后又有精神了。" to "她前阵子有营养不良的情况，休养半个月后又有精神了。",
            "“——到底为止了！”" to "“——到此为止了！”",
            "人在错觉之中，恩赐予以短暂的理性。" to "人在错觉之中，赐予短暂的理性。",
            "偶尔我会找到朋友，也时有会将消息传递回去。" to "偶尔我会找到朋友，也有时会将消息传递回去。",
            "她一点点的将身上的布料扒拉下来。" to "她一点点地将身上的布料扒拉下来。",
            "他学了修建头发的手艺。" to "他学了修剪头发的手艺。",
            "这是一门修身养性的手艺。" to "这是一门修身养性的手艺。",
        )
        for ((input, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, input), emptyList(), emptyList()))
        }
    }

    @Test
    fun distinguishesAStylePreferenceFromASourceSupportedReasonToChangeWording() {
        val style = "A 的‘杀了人’符合上下文猜测；B 的‘鲨了人’是网络谐音写法，在此叙述中不宜作正文"
        assertTrue(AiPurifyHelper.rejectsOnlyForInformalStyle(style, 'B'))
        assertTrue(AiPurifyHelper.rejectsOnlyForInformalStyle(
            "A 的“杀了人”正常；B 的“鲨了人”是网络谐音写法，此处不宜替代正字", 'B',
        ))
        assertFalse(AiPurifyHelper.rejectsOnlyForInformalStyle(style, 'A'))
        assertFalse(AiPurifyHelper.rejectsOnlyForInformalStyle("$style；B 还把前文提到的妹妹写成了姐姐", 'B'))
        assertFalse(AiPurifyHelper.rejectsOnlyForInformalStyle("A 的称呼沿用前文；B 用的是另一个人的名字", 'B'))
    }

    @Test
    fun preservesSlangEvenWhenBothModelsProposeAStandardCharacter() {
        val row = AiPurifyInput(1, "这一定是……路过鲨了人带回来处理尸体！")
        val edit = rule("typo", "路过鲨了人", "路过杀了人")
        assertEquals(row.input, clean(row, listOf(edit), listOf(edit)))
    }

    @Test
    fun completesTheQuestionWordConfirmedByThePrecedingSpeech() {
        val rows = listOf(
            AiPurifyInput(1, "不管是什么时候，都可以过来。"),
            AiPurifyInput(2, "可以跟我说，想说话的时候也行，什时候都好。"),
        )
        val repairs = AiPurifySourceEvidence.groundedWording(rows)
        assertEquals("可以跟我说，想说话的时候也行，什么时候都好。", AiPurifyEdits.apply(rows.last().input, repairs))
        assertTrue(AiPurifySourceEvidence.groundedWording(rows.takeLast(1)).isEmpty())
    }

    @Test
    fun correctsTheAdverbAndNominalizingParticleFromTheirFollowingClause() {
        val examples = listOf(
            "小林理所当然的认为，大家都会去。" to "小林理所当然地认为，大家都会去。",
            "你知道她在那里过得是什么样的生活？" to "你知道她在那里过的是什么样的生活？",
            "他的看法理所当然，他过得也挺好。" to "他的看法理所当然，他过得也挺好。",
            "这是她理所当然的想法。" to "这是她理所当然的想法。",
        )
        for ((input, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, input), emptyList(), emptyList()))
        }
    }

    @Test
    fun usesAnInvitationReplyAndAnExplicitQuestionAndAnswerToPlacePunctuation() {
        val rows = listOf(
            AiPurifyInput(1, "“衣服借你了，想不想跟我跑一圈。”"),
            AiPurifyInput(2, "“好啊，那你走前面。”"),
            AiPurifyInput(3, "听见这话，她又紧张起来，"),
            AiPurifyInput(4, "她是在担心迟到吗？"),
            AiPurifyInput(5, "当然！"),
            AiPurifyInput(6, "“到时候我会问他想不想跟我跑一圈。”"),
        )
        val edits = AiPurifySourceEvidence.groundedWording(rows).groupBy { it.id }
        assertEquals(setOf(1, 3), edits.keys)
        assertEquals("“衣服借你了，想不想跟我跑一圈？”", AiPurifyEdits.apply(rows[0].input, edits.getValue(1)))
        assertEquals("听见这话，她又紧张起来。", AiPurifyEdits.apply(rows[2].input, edits.getValue(3)))
        assertTrue(AiPurifySourceEvidence.groundedWording(rows.filterNot { it.id in setOf(2, 5) }).isEmpty())
    }

    @Test
    fun restoresModifierParticlesWhenTheRoleAndComparisonHaveContext() {
        val rows = listOf(
            AiPurifyInput(1, "小精灵赶到了村口。"),
            AiPurifyInput(2, "他们跟小精灵约好明天见面。"),
            AiPurifyInput(3, "拎着不肯回家小精灵的衣领，姐姐有点头疼。"),
            AiPurifyInput(4, "她抓住它的尾巴，让它爬了几步，再拉回来，仿佛摁着老鼠猫，开心地笑了。"),
        )
        val edits = AiPurifySourceEvidence.groundedWording(rows).groupBy { it.id }
        assertEquals(setOf(3, 4), edits.keys)
        assertEquals("拎着不肯回家的小精灵的衣领，姐姐有点头疼。", AiPurifyEdits.apply(rows[2].input, edits.getValue(3)))
        assertEquals("她抓住它的尾巴，让它爬了几步，再拉回来，仿佛摁着老鼠的猫，开心地笑了。",
            AiPurifyEdits.apply(rows[3].input, edits.getValue(4)))
        val namedAnimal = AiPurifyInput(5, "老鼠猫是当地人养的宠物。")
        assertTrue(AiPurifySourceEvidence.groundedWording(rows.takeLast(2) + namedAnimal).isEmpty())
    }

    @Test
    fun completesASleeveActionOnlyWithTheRecognizedPersonAndExplicitMealPreparation() {
        val rows = listOf(
            AiPurifyInput(1, "站在门外的是穿着长袍的小梅，肩上落了雨。"),
            AiPurifyInput(2, "“我来做早餐，你要留下吗？”"),
            AiPurifyInput(3, "“嗯。”"),
            AiPurifyInput(4, "小梅衣袖。"),
            AiPurifyInput(5, "“让我来帮忙。”"),
        )
        val edits = AiPurifySourceEvidence.groundedWording(rows)
        assertEquals("小梅挽起衣袖。", AiPurifyEdits.apply(rows[3].input, edits))
        assertTrue(AiPurifySourceEvidence.groundedWording(rows.drop(1)).isEmpty())
        assertTrue(AiPurifySourceEvidence.groundedWording(rows.filterNot { it.id == 2 }).isEmpty())
    }

    @Test
    fun countsIdenticalInsertionsOnEitherSideOfTheSameBoundaryAsOneCorrection() {
        val rows = listOf(
            AiPurifyInput(1, "站在门外的是穿着长袍的小梅，肩上落了雨。"),
            AiPurifyInput(2, "“我来做早餐，你要留下吗？”"),
            AiPurifyInput(3, "“嗯。”"),
            AiPurifyInput(4, "小梅衣袖。"),
            AiPurifyInput(5, "“让我来帮忙。”"),
        )
        val draft = AiPurifyRuleCandidate(4, "typo", "小梅衣袖。", "小梅挽起衣袖。")
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        assertTrue(plan.tickets.none { it.rowId == 4 })
        val checks = mutableListOf<AiPurifyWordingCheck>()
        val edits = AiPurifyEdits.finish(
            rows, plan.copy(reviewIds = setOf(4)), AiPurifyReviewReply(additional = listOf(draft)), wordingChecks = checks,
        )
        assertEquals("小梅挽起衣袖。", AiPurifyEdits.apply(rows[3].input, edits))
        assertTrue(checks.isEmpty())
    }

    @Test
    fun retainsTheDegreeWordInDialogueWhenAReviewPrefersAnotherSpelling() {
        val row = AiPurifyInput(1, "“这法子……满管用的，回头我也试试。”")
        val change = rule("typo", "满管用的", "蛮管用的")
        assertEquals(row.input, clean(row, listOf(change), listOf(change)))
        val plan = AiPurifyEdits.primary(listOf(row), emptyList())
        val checks = mutableListOf<AiPurifyWordingCheck>()
        assertTrue(AiPurifyEdits.finish(
            listOf(row), plan, AiPurifyReviewReply(additional = listOf(change)), wordingChecks = checks,
        ).isEmpty())
        assertTrue(checks.isEmpty())
    }

    @Test
    fun recoversAVerifiedRepeatedVerbWithoutDroppingTheSameVerbInASeparateClause() {
        val lines = listOf(
            "为了避免遇到遇见难缠的游客，他绕开了小路。" to "为了避免遇见难缠的游客，他绕开了小路。",
            "她憧憬电影里憧憬的主角，想要跟她一样勇敢。" to "她憧憬电影里的主角，想要跟她一样勇敢。",
            "他要避免遇见遇到危险的人就不管的情况。" to "他要避免遇见遇到危险的人就不管的情况。",
        )
        for ((text, expected) in lines) {
            assertEquals(expected, clean(AiPurifyInput(1, text), emptyList(), emptyList()))
        }
    }

    @Test
    fun restoresAConnectedClauseAndCorrectsItsVerbsAndParticles() {
        val lines = listOf(
            "在老师的注视下。不得不假装很兴趣，很快就翻了一页。" to "在老师的注视下，不得不假装很感兴趣，很快就翻了一页。",
            "小胡恋恋不舍的松手，老张赶紧用水擦了擦。" to "小胡恋恋不舍地松手，老张赶紧用水擦了擦。",
            "他小心的分开发丝，发梢唰得一下亮了起来，大家都看见了。" to "他小心地分开发丝，发梢唰得一下亮了起来，大家都看见了。",
            "她掀开盖子，嗖得一下窜到廊下，头也不回。" to "她掀开盖子，嗖的一下窜到廊下，头也不回。",
            "她不喜欢这种话，在众人的注视下。随后她直接走开了。" to "她不喜欢这种话，在众人的注视下。随后她直接走开了。",
        )
        for ((text, expected) in lines) {
            assertEquals(expected, clean(AiPurifyInput(1, text), emptyList(), emptyList()))
        }
    }

    @Test
    fun removesTheWholePublisherStampBetweenWordsAndBeforeADialogueIndent() {
        val internalCode = """灵(\梦-[首#%发"""
        val prose = AiPurifyInput(1, "油灯的${internalCode}光影在墙上摇曳。")
        val shortDraft = rule("ad", """(\梦-[首#%""", "")
        assertEquals("油灯的光影在墙上摇曳。", clean(prose, listOf(shortDraft), listOf(shortDraft)))
        val heading = AiPurifyInput(1, "凌梦贰疚磷屋（三）⒏泣疑珊8　“什么时候到？”")
        val draft = rule("noise", heading.input.substringBefore('“'), "")
        assertEquals("　“什么时候到？”", clean(heading, listOf(draft), emptyList()))
        val book = checkNotNull(AiPurifyBookWatermarks.fromBookStart(
            "每日更新来自小说群\n小说群：２９０５３８７１３【群内少广告】\n正文",
        ))
        val stamped = book.confirmStampedNumbers(heading, Regex("凌梦")).single()
        assertEquals("凌梦贰疚磷屋（三）⒏泣疑珊", stamped.old)
        val rows = listOf(heading)
        val plan = AiPurifyEdits.primary(rows, listOf(draft), book)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), bookWatermarks = book)
        assertEquals("　“什么时候到？”", AiPurifyEdits.apply(heading.input, edits))
        val storyName = AiPurifyInput(1, "凌梦带来了八个馒头　“快一点。”")
        assertEquals(storyName.input, clean(storyName, emptyList(), emptyList()))
    }

    @Test
    fun removesATaggedGroupNumberWhenTheModelEchoesTheFollowingIntactText() {
        val code = "踆起笼八洽】思  g〣⒍罢O泣⒎"
        val row = AiPurifyInput(1, "她像${code}刚回过神来一样。")
        val draft = rule("noise", code, "回过神来一样。")
        assertEquals("她像刚回过神来一样。", clean(row, listOf(draft), emptyList()))
        val description = AiPurifyInput(1, "他说的话像坐在树林里的读书人那样古怪。")
        val harmlessPhrase = rule("noise", "坐在树林里的读书人", "那样古怪。")
        assertEquals(description.input, clean(description, listOf(harmlessPhrase), emptyList()))
    }

    @Test
    fun completesTheRemovalOfALabeledNumberAndAnInterruptedTitle() {
        val digits = "硫玐jiu五覇邻肆溜污"
        val located = AiPurifyInput(1, "原来是qun${digits}从书店取来的。")
        val partial = rule("ad", digits, "")
        assertEquals("原来是从书店取来的。", clean(located, listOf(partial), listOf(partial)))
        val name = AiPurifyInput(1, "这是qunBookStore在码头拿来的货物。")
        assertEquals(name.input, clean(name, emptyList(), emptyList()))
        val signature = "灵'梦 首,发"
        val title = AiPurifyInput(1, "“请问老${signature}师，什么时候出门？”")
        val edit = rule("ad", signature, "")
        assertEquals("“请问老师，什么时候出门？”", clean(title, listOf(edit), listOf(edit)))
    }

    @Test
    fun repairsIncompleteTimeClausesAndUsesTheRolesStatedInTheSentence() {
        val examples = listOf(
            "他本来在跟朋友商量了未来的计划，准备出去走走。" to "他本来跟朋友商量了未来的计划，准备出去走走。",
            "她被告之，你还没有通过考试。" to "她被告知，你还没有通过考试。",
            "自被告之代理人签收后计时。" to "自被告之代理人签收后计时。",
            "“在学生的时候这么忙，将来该怎么办呢？”" to "“在还是学生的时候这么忙，将来该怎么办呢？”",
            "那是某对海边的姐妹寄来的，显然不是他们自己种的。" to "那是某对海边的姐妹寄来的，显然不是她们自己种的。",
            "那是某对姐弟寄来的，显然不是他们自己种的。" to "那是某对姐弟寄来的，显然不是他们自己种的。",
            "那时她的造型意外的正式，大家都愣了下。" to "那时她的造型意外地正式，大家都愣了下。",
            "那天有次，在她兴冲冲帮助同伴找到一张地图，姐姐说想一起过去。" to "那天有次，她兴冲冲帮助同伴找到一张地图，姐姐说想一起过去。",
            "那天有次，在她兴冲冲帮助同伴找到一张地图后，姐姐说想一起过去。" to "那天有次，在她兴冲冲帮助同伴找到一张地图后，姐姐说想一起过去。",
        )
        for ((text, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, text), emptyList(), emptyList()))
        }
    }

    @Test
    fun usesAnEstablishedNameAndAnExplicitAnswerToRepairNarrativeAndSpeech() {
        val rows = listOf(
            AiPurifyInput(1, "小梅刚停了下来。"),
            AiPurifyInput(2, "他让小梅稍等。"),
            AiPurifyInput(3, "想了想，心地善良的呀小梅老师还是决定留下。"),
            AiPurifyInput(4, "“嗯。”青年说，“小梅为什么忽然提起这件事。”"),
            AiPurifyInput(5, "“因为我想给你看看。”"),
        )
        val edits = AiPurifySourceEvidence.groundedWording(rows).groupBy { it.id }
        assertEquals(setOf(3, 4), edits.keys)
        assertEquals("想了想，心地善良的小梅老师还是决定留下。", AiPurifyEdits.apply(rows[2].input, edits.getValue(3)))
        assertEquals("“嗯。”青年说，“小梅为什么忽然提起这件事？”", AiPurifyEdits.apply(rows[3].input, edits.getValue(4)))
        val nickname = AiPurifyInput(6, "他们也把她叫作呀小梅。")
        assertTrue(AiPurifySourceEvidence.groundedWording(rows.dropLast(1) + nickname).isEmpty())
    }

    @Test
    fun keepsThePartsOfAnEstablishedNameTogetherWhenTheGroupCodeContainsSpaces() {
        val code = "1 栮?零氵陾球;祁 私疤逡"
        val rows = listOf(
            AiPurifyInput(1, "小${code}梅将擦净的盘子递过去。"),
            AiPurifyInput(2, "小梅说还剩最后一个。"),
            AiPurifyInput(3, "小梅回头看了眼。"),
            AiPurifyInput(4, "小梅拎着空篮子回来了。"),
        )
        val draft = rule("noise", "小${code}梅", "小梅")
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        assertEquals("小梅将擦净的盘子递过去。", AiPurifyEdits.apply(
            rows[0].input, AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply()),
        ))
        assertTrue(AiPurifyEdits.primary(rows.take(2), listOf(draft)).sourceFacts.none { it.old == code })
    }

    @Test
    fun repairsTheClearlyIdentifiedDoorAndIncompatibleSentenceFormsWithoutAnotherVote() {
        val examples = listOf(
            "她敲了两下会议室的们，就走进去了， 门没锁。" to "她敲了两下会议室的门，就走进去了， 门没锁。",
            "听说人人都连跑了三天，耐力都怎么强吗？" to "听说人人都连跑了三天，耐力都这么强吗？",
            "谁也无法否则这就是最合适的方法。" to "谁也无法否认这就是最合适的方法。",
            "谁也无法否则这是一件值得庆祝的事。" to "谁也无法否认这是一件值得庆祝的事。",
            "他们的耐力怎么会这么强？" to "他们的耐力怎么会这么强？",
            "谁也不能先离开，否则这是要挨批评的。" to "谁也不能先离开，否则这是要挨批评的。",
        )
        for ((text, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, text), emptyList(), emptyList()))
        }
    }

    @Test
    fun usesExplicitMovementLocationsAndDegreeComplements() {
        val examples = listOf(
            "预留出两个房间的空荡来作为放器材的地方，其他地方照旧。" to "预留出两个房间的空间来作为放器材的地方，其他地方照旧。",
            "那人一转身，摔倒了刚挖了一半的坑里，很是狼狈。" to "那人一转身，摔倒在刚挖了一半的坑里，很是狼狈。",
            "她往常一直打理很整齐的发型乱糟糟的，已经看不出原样了。" to "她往常一直打理得很整齐的发型乱糟糟的，已经看不出原样了。",
            "接着是新摘的菜叶，简单的在锅里翻了翻，就端了出来。" to "接着是新摘的菜叶，简单地在锅里翻了翻，就端了出来。",
            "这里实在安静的吓人。" to "这里实在安静得吓人。",
            "理所当然的，她在争吵声中清醒过来。" to "理所当然，她在争吵声中清醒过来。",
            "她跌倒了，刚挖好的坑里传来一声猫叫。" to "她跌倒了，刚挖好的坑里传来一声猫叫。",
            "她在安静的书房里读可怕的故事。" to "她在安静的书房里读可怕的故事。",
        )
        for ((text, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, text), emptyList(), emptyList()))
        }
    }

    @Test
    fun repairsTheDuplicateNegationAndAnUnnecessaryEventNounWithAnExplicitAgent() {
        val intended = listOf(
            "集训的那几天相当于什么事情没不能做，周末也很忙。" to "集训的那几天相当于什么事情都不能做，周末也很忙。",
            "最讨厌的事情就是打着老店的名号，结果卖一堆半生不熟糕点的摊主，她绕开了那家店。" to
                "最讨厌的就是打着老店的名号，结果卖一堆半生不熟糕点的摊主，她绕开了那家店。",
            "她没不能做的事，只是最近没什么想做的。" to "她没不能做的事，只是最近没什么想做的。",
        )
        for ((text, expected) in intended) {
            assertEquals(expected, clean(AiPurifyInput(1, text), emptyList(), emptyList()))
        }
    }

    @Test
    fun usesTheDepictedRealmAndTheEstablishedPersonForSmallRepairs() {
        val rows = listOf(
            AiPurifyInput(1, "他们在聊魔界和人间的事情。"),
            AiPurifyInput(2, "白榆刚来人间的时候还没学会写这里的字。"),
            AiPurifyInput(3, "白榆认真看完，签上自己的名字。"),
            AiPurifyInput(4, "放下纸笔，白榆满意的点了点头，这次的方案已经十分妥当。"),
            AiPurifyInput(5, "“来到人家的第一个假期就要补习吗？”"),
            AiPurifyInput(6, "白榆满意的点了点头，跟着朋友走了出去。"),
        )
        val edits = AiPurifySourceEvidence.groundedWording(rows).groupBy { it.id }
        assertEquals(setOf(4, 5), edits.keys)
        assertEquals("放下纸笔，白榆满意地点了点头，这次的方案已经十分妥当。", AiPurifyEdits.apply(rows[3].input, edits.getValue(4)))
        assertEquals("“来到人间的第一个假期就要补习吗？”", AiPurifyEdits.apply(rows[4].input, edits.getValue(5)))
        assertTrue(AiPurifySourceEvidence.groundedWording(rows.drop(1)).none { it.id == 5 })
    }

    @Test
    fun retainsAConfirmedDiscussionTopicWithoutSendingAnotherWordingRequest() {
        val rows = listOf(
            AiPurifyInput(1, "“这样吧，那就继续温泉的讨论吧。”"),
            AiPurifyInput(2, "几个人商量了一下，都打算去温泉。"),
            AiPurifyInput(3, "又等了一天，关于温泉的计划才正式定下来。"),
        )
        val draft = rule("typo", "继续温泉的讨论", "继续刚才的讨论")
        val plan = AiPurifyEdits.primary(rows, emptyList()).copy(reviewIds = setOf(1))
        val checks = mutableListOf<AiPurifyWordingCheck>()
        assertTrue(AiPurifyEdits.finish(
            rows, plan, AiPurifyReviewReply(additional = listOf(draft)), wordingChecks = checks,
        ).isEmpty())
        assertTrue(checks.isEmpty())
    }

    @Test
    fun repairsMisplacedConnectivesAndPredicatesWhileKeepingOrdinaryUsage() {
        val examples = listOf(
            "这种因为算不算自卖自夸，他不能分辨。" to "这种算不算自卖自夸，他不能分辨。",
            "这种因为害怕而产生的想法很正常。" to "这种因为害怕而产生的想法很正常。",
            "这种因为算不算连词，他还在想。" to "这种因为算不算连词，他还在想。",
            "她还没有进去紧急状态。" to "她还没有进入紧急状态。",
            "他没进去，里面还在戒备。" to "他没进去，里面还在戒备。",
            "在她的视角带去哥哥的形象，这样就好懂多了。" to "在她的视角代入哥哥的形象，这样就好懂多了。",
            "他给妹妹带去自己的照片。" to "他给妹妹带去自己的照片。",
            "有的水果长不齐，并非所有水果都会长成标志的模样，不符合采购标准的仍然可以吃。" to
                "有的水果长不齐，并非所有水果都会长成标致的模样，不符合采购标准的仍然可以吃。",
            "他把饼干拼成商店标志的模样。" to "他把饼干拼成商店标志的模样。",
            "及时被训练过，她也只能跑到第二个路口。" to "即使被训练过，她也只能跑到第二个路口。",
            "他得及时接受训练，今后才能帮忙。" to "他得及时接受训练，今后才能帮忙。",
            "没人能浇灭这份无法催折的热情。" to "没人能浇灭这份无法摧折的热情。",
            "今晚睡眠很浅，待在这儿容易噩梦，就先起来了。" to "今晚睡眠很浅，待在这儿容易做噩梦，就先起来了。",
            "他得不到答复，得到的回复也只能得到“稍后”的回答。" to "他得不到答复，得到的回复也只能是“稍后”的回答。",
            "她的抱怨带着着警告和劝阻的意味。" to "她的抱怨带着警告和劝阻的意味。",
            "她带着着火的布包跑出去。" to "她带着着火的布包跑出去。",
            "她把碗全部菜的三分之一给了同伴。" to "她把碗里的全部菜的三分之一给了同伴。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun keepsTheSentenceFinalEmphasisOutOfBothEditStages() {
        val row = AiPurifyInput(1, "他在的时候，她会很忙的。")
        for (new in listOf("会很忙", "很忙的")) {
            val removal = rule("typo", "会很忙的", new)
            val plan = AiPurifyEdits.primary(listOf(row), listOf(removal))
            assertTrue(plan.tickets.isEmpty())
            val wholeChapter = plan.copy(reviewIds = setOf(row.id))
            val checks = mutableListOf<AiPurifyWordingCheck>()
            assertTrue(AiPurifyEdits.finish(
                listOf(row), wholeChapter, AiPurifyReviewReply(additional = listOf(removal)), wordingChecks = checks,
            ).isEmpty())
            assertTrue(checks.isEmpty())
        }
    }

    @Test
    fun keepsAnIdentityModifierWhenRemovingItWouldChangeTheGroup() {
        val row = AiPurifyInput(1, "她在会场认识了几位女同学生。")
        val broadening = rule("typo", "女同学生", "女学生")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(broadening))
        assertTrue(plan.tickets.isEmpty())
        val check = plan.copy(reviewIds = setOf(row.id))
        val pending = mutableListOf<AiPurifyWordingCheck>()
        assertTrue(AiPurifyEdits.finish(
            listOf(row), check, AiPurifyReviewReply(additional = listOf(broadening)), wordingChecks = pending,
        ).isEmpty())
        assertTrue(pending.isEmpty())
    }

    @Test
    fun removesACompleteGroupNumberBetweenSpeechAndItsContinuation() {
        val pauseCode = "羣（二）笼三  liu斯务蹴qi诌+ 罢"
        val whisperCode = "起! 霖覇邬似⑵ ⑹旗VI)>I 逡"
        val examples = listOf(
            "“今晚就算了吧${pauseCode}……”" to "“今晚就算了吧……”",
            "她垂着头， 小声${whisperCode}嘀咕了两句。" to "她垂着头， 小声嘀咕了两句。",
            "“其他人的工作先算了吧（第二组）……”" to "“其他人的工作先算了吧（第二组）……”",
            "她小声起哄，之后对两个人嘀咕了几句。" to "她小声起哄，之后对两个人嘀咕了几句。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun recognizesAGroupNumberWithALatinZeroAndKeepsTheVerbAfterIt() {
        val code = "Qun吆侕邻叁贰O起思爸"
        val row = AiPurifyInput(1, "他说：“下周去你家${code}喝杯茶。”")
        assertEquals("他说：“下周去你家喝杯茶。”", clean(row, emptyList(), emptyList()))
        val repeatedVerb = row.copy(input = "答应了“下周去你家${code}补补课”的事。")
        assertEquals("答应了“下周去你家补补课”的事。", clean(repeatedVerb, emptyList(), emptyList()))
        val deliberateName = row.copy(input = "他说：“下周去你家Qun俱乐部喝杯茶。”")
        assertEquals(deliberateName.input, clean(deliberateName, emptyList(), emptyList()))
    }

    @Test
    fun keepsAnExpressiveAdverbWithoutAnotherWordingRequest() {
        val row = AiPurifyInput(1, "这事情忒麻烦了。")
        val change = rule("typo", "忒麻烦", "特麻烦")
        val plan = AiPurifyEdits.primary(listOf(row), emptyList()).copy(reviewIds = setOf(row.id))
        val pending = mutableListOf<AiPurifyWordingCheck>()
        assertTrue(AiPurifyEdits.finish(
            listOf(row), plan, AiPurifyReviewReply(additional = listOf(change)), wordingChecks = pending,
        ).isEmpty())
        assertTrue(pending.isEmpty())
    }

    @Test
    fun doesNotRecheckAProposalThatCopiesTheWordBesideAVerifiedGroupNumber() {
        val code = "羣（二）笼三  liu斯务蹴qi诌+ 罢"
        val row = AiPurifyInput(1, "“今晚就算了吧${code}……”")
        val copyOfNeighbor = rule("ad", code, "吧")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(copyOfNeighbor))
        assertTrue(plan.tickets.isEmpty())
        assertEquals("“今晚就算了吧……”", AiPurifyEdits.apply(
            row.input, AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply()),
        ))
    }

    @Test
    fun repairsIncompatibleTemporalLinksAndKeepsValidPossessivesAndAdverbials() {
        val examples = listOf(
            "之前的吃饭的时候她也在场。" to "之前吃饭的时候她也在场。",
            "以前的训练，到了训练的时候还得继续。" to "以前的训练，到了训练的时候还得继续。",
            "他还年轻，突然的要承担一家人的生活了。" to "他还年轻，突然要承担一家人的生活了。",
            "突然的变化让他拿不准，还要等消息。" to "突然的变化让他拿不准，还要等消息。",
            "床单很洁净散发出清香的气味。" to "床单很洁净，散发出清香的气味。",
            "两人该听她的话，以至于兄弟两个都有着怕她。" to "两人该听她的话，以至于兄弟两个都有些怕她。",
            "他们都有着怕她失望的顾虑。" to "他们都有着怕她失望的顾虑。",
            "这孩子意外得冷静，已经开始观察现场。" to "这孩子意外地冷静，已经开始观察现场。",
            "她避开了意外得来的钥匙。" to "她避开了意外得来的钥匙。",
            "我担心的不止是你做的哪些事情。" to "我担心的不止是你做的那些事情。",
            "请告诉我你做过哪些事情。" to "请告诉我你做过哪些事情。",
            "先继续往下读，重要是要弄懂这一段，看清意思才不会猜错。" to
                "先继续往下读，重要的是要弄懂这一段，看清意思才不会猜错。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun requiresTheSameExplicitPairOnBothSidesOfANameCorrection() {
        val rows = listOf(
            AiPurifyInput(1, "乔安带着这两个学生开始工作。"),
            AiPurifyInput(2, "林央和傅北都是助手。"),
            AiPurifyInput(3, "其他人渐渐散开，林央和罗云只是安静地跟在乔安旁边。"),
            AiPurifyInput(4, "乔安一边查看情况，一边和两个学生闲聊。"),
            AiPurifyInput(5, "林央和傅北不用像其他人一样等着。"),
            AiPurifyInput(6, "傅北低声说了几句。"),
            AiPurifyInput(7, "林央则摇了摇头。"),
        )
        val actual = AiPurifySourceEvidence.groundedWording(rows).filter { it.id == 3 }
        assertEquals(
            "其他人渐渐散开，林央和傅北只是安静地跟在乔安旁边。", AiPurifyEdits.apply(rows[2].input, actual),
        )
        for (replacement in listOf("……", "罗云也过来帮忙。")) {
            val uncertain = rows.toMutableList().apply { add(3, AiPurifyInput(4, replacement)) }
                .mapIndexed { index, row -> row.copy(id = index + 1) }
            assertTrue(AiPurifySourceEvidence.groundedWording(uncertain).none { it.id == 3 })
        }
    }

    @Test
    fun usesVisibleAgeUnlessTheNearbyTextEstablishesSchoolGrade() {
        val sighting = "迎面又是一个差不多年级的女孩，戴着一顶红帽子。"
        val row = AiPurifyInput(2, sighting)
        val subject = AiPurifyInput(1, "他清楚自己拿乖巧听话的孩子没办法。")
        val changed = AiPurifySourceEvidence.groundedWording(listOf(subject, row))
        assertEquals("迎面又是一个差不多年纪的女孩，戴着一顶红帽子。", AiPurifyEdits.apply(sighting, changed))
        assertTrue(AiPurifySourceEvidence.groundedWording(
            listOf(subject.copy(input = "刚才过来的是同校五年级的学生。"), row),
        ).isEmpty())
    }

    @Test
    fun usesTheListStructureAndTheActualPlaceAtTheSameSourcePosition() {
        val examples = listOf(
            "来这边一是见朋友，而是看望长辈。" to "来这边一是见朋友，二是看望长辈。",
            "来这边不是逛街，而是看望长辈。" to "来这边不是逛街，而是看望长辈。",
            "这时，广场远中央一块水晶出现了影子。" to "这时，广场中央一块水晶出现了影子。",
            "离广场远，中央那块水晶看不清。" to "离广场远，中央那块水晶看不清。",
            "站在大厅远中央有一张长桌。" to "站在大厅中央有一张长桌。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
        val row = AiPurifyInput(1, examples.first().first)
        val correct = rule("typo", "一是见朋友，而是看望", "一是见朋友，二是看望")
        assertTrue(AiPurifyEdits.permitsDiscoveredReviewPatch(row, correct, listOf(row), compareWording = true))
    }

    @Test
    fun repairsClearClauseErrorsWithoutChangingTheNarrativePunctuation() {
        val examples = listOf(
            "在父母关心的照料下，身体很快好转。" to "在父母悉心的照料下，身体很快好转。",
            "家里人都关心他的近况，也一直照料着他。" to "家里人都关心他的近况，也一直照料着他。",
            "想起了什么，但具体下去，脑袋里却空空如也。" to "想起了什么，但具体想下去，脑袋里却空空如也。",
            "不记消耗地使用魔法，终于把船推了出去。" to "不计消耗地使用魔法，终于把船推了出去。",
            "她不记消耗这笔账，只在乎有没有完成目标。" to "她不记消耗这笔账，只在乎有没有完成目标。",
            "听见动静，她成功的，没有触发警铃。" to "听见动静，她成功地，没有触发警铃。",
            "他是成功的，没有意外。" to "他是成功的，没有意外。",
            "说不定她意外得聪明？" to "说不定她意外地聪明？",
            "何必弄得这么个严密，外面也没有人。" to "何必弄得这么严密，外面也没有人。",
            "没必要采取这么个严密的办法。" to "没必要采取这么个严密的办法。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun removesTheEntireMixedGroupAfterAnInterjectionAndKeepsTheStop() {
        val code = "迩 X\u0060（九S）」笼巫叄?虾崎亿山箘"
        val row = AiPurifyInput(1, "她说，你在这儿呀${code}。")
        val expected = "她说，你在这儿呀。"
        assertEquals(expected, clean(row, emptyList(), emptyList()))
        val first = rule("ad", "在这儿呀${code}。", "在这儿呀。")
        assertEquals(expected, clean(row, listOf(first), emptyList()))
        val ordinary = row.copy(input = "她说，你在这儿呀！（第九组）")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
    }

    @Test
    fun correctsBlendedExpressionsAndKeepsTheOriginalSoundEffect() {
        val examples = listOf(
            "同行半年才缩近了彼此的距离。" to "同行半年才缩短了彼此的距离。",
            "两个人渐渐拉近了距离。" to "两个人渐渐拉近了距离。",
            "她“哇”得哭了出来，半天没缓过劲。" to "她“哇”地哭了出来，半天没缓过劲。",
            "看她哭得伤心，便递了张纸。" to "看她哭得伤心，便递了张纸。",
            "她抽噎着鼻子。" to "她抽噎着。",
            "她抽噎着，吸了吸鼻子。" to "她抽噎着，吸了吸鼻子。",
            "总之如此以后，这件事就这样安排了。" to "总之从此以后，这件事就这样安排了。",
            "总而言之，此后大家都要按时回来。" to "总而言之，此后大家都要按时回来。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun restoresTheMissingLinkWithoutRewritingTheRestOfTheClause() {
        val examples = listOf(
            "高烧刚退，开始病人常有的昏沉表现，因为太累，不想起床。" to
                "高烧刚退，开始出现病人常有的昏沉表现，因为太累，不想起床。",
            "她开始整理病人常有的症状。" to "她开始整理病人常有的症状。",
            "那是在知觉被抑制的状态，目前来看，这个状态下的她不清醒。" to
                "那是在知觉被抑制的状态，目前来看，这个状态下的她不清醒。",
            "只是在知觉被抑制的状态下，她还要慢慢恢复。" to "只是在知觉被抑制的状态下，她还要慢慢恢复。",
            "她沉默下来，在感官被抑制的状态，目前来看，这个状态下的她很难察觉声音。" to
                "她沉默下来，在感官被抑制的状态下，目前来看，这个状态下的她很难察觉声音。",
            "她在熬了两宿，雕刻木质模型时手有点晃。" to "她在熬了两宿后，雕刻木质模型时手有点晃。",
            "她在熬了两宿后继续打磨模型。" to "她在熬了两宿后继续打磨模型。",
            "她没能体验到冻僵指尖程度痛苦的感觉。" to "她没能体验到冻僵指尖程度的痛苦的感觉。",
        )
        for ((source, expected) in examples) {
            assertEquals(expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun keepsAnObfuscatedReleaseMarkTogetherAcrossSpacesAndSymbols() {
        val code = "灵!]梦^[首 '发"
        val text = "在那边休息${code}起来不太方便。"
        val row = AiPurifyInput(1, text)
        val expected = "在那边休息起来不太方便。"
        val modelDeletion = rule("noise", "休息${code}起来", "休息起来")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(modelDeletion))
        assertTrue(plan.tickets.isEmpty())
        assertEquals(expected, clean(row, listOf(modelDeletion), emptyList()))
        assertEquals(expected, clean(row, emptyList(), emptyList()))

        for (normal in listOf("他整理了灵梦首发的计划。", "封面印着灵 梦 首 发四个字。")) {
            assertEquals(normal, clean(row.copy(input = normal), emptyList(), emptyList()))
        }
    }

    @Test
    fun validatesEveryTokenInARomanGroupNumberEvenWhenReviewLeavesItAlone() {
        val code = "裠依令I 旗 司舞究IV镹@巴"
        val row = AiPurifyInput(1, "她也${code}不是那个意思。")
        assertEquals("她也不是那个意思。", clean(row, emptyList(), emptyList()))
        val proposed = rule("noise", code, "")
        val elsewhere = row.copy(input = "她等人都走了才${code}带着书回来。")
        val plan = AiPurifyEdits.primary(listOf(elsewhere), listOf(proposed))
        assertTrue(plan.tickets.isEmpty())
        assertEquals("她等人都走了才带着书回来。", clean(elsewhere, listOf(proposed), emptyList()))
        val ordinary = row.copy(input = "她也裠依令I 旗 老人决定IV镹@巴不是那个意思。")
        assertEquals(ordinary.input, clean(ordinary, emptyList(), emptyList()))
    }

    @Test
    fun keepsTheFallDescribedByBeingUnableToSitOrStand() {
        val row = AiPurifyInput(1, "她实在没法坐直，扑倒了母亲怀里。")
        val directionOnly = rule("typo", "扑倒了母亲怀里", "扑到了母亲怀里")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(directionOnly))
        assertTrue(plan.tickets.isEmpty())
        val checks = mutableListOf<AiPurifyWordingCheck>()
        val edits = AiPurifyEdits.finish(
            listOf(row), plan.copy(reviewIds = setOf(row.id)),
            AiPurifyReviewReply(additional = listOf(directionOnly)), wordingChecks = checks,
        )
        assertTrue(edits.isEmpty())
        assertTrue(checks.isEmpty())
        val willingHug = row.copy(input = "她见母亲回来，马上扑到了母亲怀里。")
        assertEquals(willingHug.input, clean(willingHug, emptyList(), emptyList()))
    }

    @Test
    fun validatesUntypedGroupDeletionsAndPreservesTheAdjacentSentence() {
        val food = "饭吃饱了，先歇会儿。"
        val row = AiPurifyInput(1, "裙⑵揪冷呜⑶紦棋依厁$food")
        val untyped = AiPurifyRuleCandidate(row.id, null, row.input, food)
        val plan = AiPurifyEdits.primary(listOf(row), listOf(untyped))
        assertTrue(plan.tickets.isEmpty())
        assertEquals(food, clean(row, listOf(untyped), emptyList()))
        assertEquals(food, clean(row, emptyList(), emptyList()))
        assertEquals(food, clean(row, listOf(rule("noise", row.input, "")), emptyList()))

        val prefix = "裙聊吧san灵久龄（七）韭吾（八）"
        val time = row.copy(input = "离约好的时间不远，临近${prefix}傍晚了。")
        val removeTimeCode = AiPurifyRuleCandidate(time.id, null, prefix, "")
        assertEquals("离约好的时间不远，临近傍晚了。", clean(time, listOf(removeTimeCode), emptyList()))
        val normal = row.copy(input = "第九组的裙子⑴号已经改好了，饭吃饱了再拿。")
        assertEquals(normal.input, clean(normal, emptyList(), emptyList()))
    }

    @Test
    fun preservesAChapterNumberWhenAGroupCodeStartsTheHeading() {
        val row = AiPurifyInput(1, "第麇留铃貳〇迩伞泗捌扒似二零五章：熟悉的表现")
        val expected = "第二零五章：熟悉的表现"
        val wideDeletion = rule("noise", "第麇留铃貳〇迩伞泗捌扒似二零五章：", "第")
        val deletesChapterNumber = rule("noise", "似二零五章", "章")
        assertEquals(expected, clean(row, emptyList(), emptyList()))
        assertEquals(expected, clean(row, listOf(wideDeletion, deletesChapterNumber), listOf(wideDeletion)))
        for (heading in listOf(expected, "第八章：囷中的粮食", "第麇鹿从草原归来章：围猎")) {
            assertEquals(heading, clean(row.copy(input = heading), emptyList(), emptyList()))
        }
    }

    @Test
    fun distinguishesTheEndOfAJudgmentFromAModalBeforeAnAction() {
        val source = "核实身份是必须得，毕竟这里的档案每天都在更新。"
        val patch = rule("typo", "必须得", "必须的")
        val row = AiPurifyInput(1, source)
        val expected = source.replace("必须得", "必须的")
        assertEquals(expected, clean(row, emptyList(), emptyList()))
        assertEquals(expected, clean(row, listOf(patch), listOf(patch)))
        for (ordinary in listOf("这次你必须得在场。", "有证件也还是必须得，毕竟规矩不能破。", "他提到「是必须得先去」。")) {
            assertEquals(ordinary, clean(row.copy(input = ordinary), emptyList(), emptyList()))
        }
    }

    @Test
    fun correctsARepeatedActionOnlyWhenTheNearbyWordsIdentifyIt() {
        val rows = listOf(
            AiPurifyInput(1, "她在雪坡上造了一道滑梯。"),
            AiPurifyInput(2, "小孩从雪坡上划出去好远，拍了拍裙摆。"),
            AiPurifyInput(3, "“滑下去的感觉真有趣！”"),
        )
        val target = rows[1]
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals("小孩从雪坡上滑出去好远，拍了拍裙摆。", AiPurifyEdits.apply(target.input, edits.filter { it.id == target.id }))
        assertEquals(target.input, clean(target, emptyList(), emptyList()))
        val boat = "小孩从岸边划出去好远，好在风浪不大。"
        assertEquals(boat, clean(target.copy(input = boat), emptyList(), emptyList()))
    }

    @Test
    fun usesTheClauseToRepairSpellingAndParticlesWithoutRewritingTheScene() {
        val examples = listOf(
            "她饶有兴趣眯起眼睛，看着他。" to "她饶有兴趣地眯起眼睛，看着他。",
            "她饶有兴趣，眯起眼睛。" to "她饶有兴趣，眯起眼睛。",
            "他们之所以坚持使用这个词，是为了押韵。" to "他们之所以坚持使用这个词，是为了押韵。",
            "之所以坚决的采用了“旅伴”这个词，是因为合适。" to "之所以坚决地采用了“旅伴”这个词，是因为合适。",
            "说不清是拼装得牢，还是单纯的被铁架撑着。" to "说不清是拼装得牢，还是单纯地被铁架撑着。",
            "单纯的被老狐狸带进了屋，精明的转身就跑。" to "单纯的被老狐狸带进了屋，精明的转身就跑。",
            "虽然他已八十岁，但在身旁两位九十岁打底的长辈旁边，仍算小辈。" to
                "虽然他已八十岁，但在两位九十岁打底的长辈旁边，仍算小辈。",
            "在身旁两位长辈面前，他不敢大声说话。" to "在身旁两位长辈面前，他不敢大声说话。",
            "如果有漂泊多年的旅客，在回来见到故居时，会感慨吧。" to
                "如果有漂泊多年的旅客，在回来见到故居时，会感慨吧。",
            "倘若有漂泊多年的旅客，在回来发现故居被拆，遇到那种事我也会难过。" to
                "倘若有漂泊多年的旅客，回来发现故居被拆，遇到那种事我也会难过。",
            "他还没出场，收尾前会漏个面的。" to "他还没出场，收尾前会露个面的。",
            "点心师说这体验不能漏个面包。" to "点心师说这体验不能漏个面包。",
            "衣服能用法术恢复吧，不过回复前会多收一些钱。" to "衣服能用法术恢复吧，不过恢复前会多收一些钱。",
            "收到邀请，回复前会先和同伴商量。" to "收到邀请，回复前会先和同伴商量。",
            "他在镜子里看见荣光焕发的妻子。" to "他在镜子里看见容光焕发的妻子。",
            "这段历史让当年的荣光重新焕发。" to "这段历史让当年的荣光重新焕发。",
        )
        for ((source, expected) in examples) {
            assertEquals(source, expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun removesTheStraySemicolonInAChapterHeading() {
        val row = AiPurifyInput(1, "第三三八章;：各自前行")
        val typed = rule("typo", "第三三八章;：", "第三三八章：")
        val untyped = typed.copy(type = null)
        val plan = AiPurifyEdits.primary(listOf(row), listOf(untyped))
        assertTrue(plan.tickets.isEmpty())
        assertEquals("第三三八章：各自前行", clean(row, listOf(untyped), listOf(typed)))
        for (ordinary in listOf("第三三八章：各自前行", "第三三八章：选项 A;：选项 B", "第一行;：格式化时保留示例")) {
            assertEquals(ordinary, clean(row.copy(input = ordinary), emptyList(), emptyList()))
        }
    }

    @Test
    fun keepsTheOriginalSpaceAndSceneBreakAfterALabeledGroupNumber() {
        val code = "群聊壹铃依弃丝 呜韭斯鸠罢"
        val divider = "　……"
        val row = AiPurifyInput(1, code + divider)
        assertEquals(divider, clean(row, emptyList(), emptyList()))
        val broad = rule("noise", row.input, "……")
        assertEquals(divider, clean(row, listOf(broad), emptyList()))
        for (ordinary in listOf("群聊总是越聊越开心的　……", "群聊一二三四五六七八九　……", "群聊铃壹铃至关重要了　……", divider)) {
            assertEquals(ordinary, clean(row.copy(input = ordinary), emptyList(), emptyList()))
        }
    }

    @Test
    fun distinguishesParticlesByTheirAdverbialAttributiveAndComplementRoles() {
        val cases = listOf(
            Triple("她的眼睛微微的瞪大，倒吸了一口气。", "微微的瞪大", "微微地瞪大"),
            Triple("船夫毫不留情的拖出了渔网。", "留情的拖出", "留情地拖出"),
            Triple("因此客气的用了“或许”的前缀。", "客气的用了", "客气地用了"),
            Triple("和预想中的差的有点多啊。", "差的有点多", "差得有点多"),
            Triple("他看见一只没有耳朵地蓝色狸猫，愣了半天。", "耳朵地蓝色", "耳朵的蓝色"),
            Triple("女士地反应也很快，立即后退。", "女士地反应", "女士的反应"),
        )
        for ((source, typo, correction) in cases) {
            val row = AiPurifyInput(1, source)
            val expected = source.replace(typo, correction)
            assertEquals(source, expected, clean(row, emptyList(), emptyList()))
            val first = rule("typo", typo, correction)
            val plan = AiPurifyEdits.primary(listOf(row), listOf(first))
            assertTrue(source, plan.tickets.isEmpty())
            assertEquals(source, expected, clean(row, listOf(first), emptyList()))
        }
        for (ordinary in listOf("他拿起一盏微微的灯。", "她微微地瞪大了眼睛。", "差的那部分重新算。", "女士在原地反应了半晌。")) {
            assertEquals(ordinary, clean(AiPurifyInput(1, ordinary), emptyList(), emptyList()))
        }
    }

    @Test
    fun restoresRequiredLinksUsingTheSharedSubjectAndParallelNouns() {
        val cases = listOf(
            "会有两种后果，一个是对方感到羞愧，直接离开；另一个对方恼羞成怒，开始争辩。" to
                "会有两种后果，一个是对方感到羞愧，直接离开；另一个是对方恼羞成怒，开始争辩。",
            "第一只恶魔觉得羞愧，一转身；另一个恶魔恼羞成怒，开始追人。" to
                "第一只恶魔觉得羞愧，一转身；另一个恶魔恼羞成怒，开始追人。",
            "两个世界的人有相似之处，另一个世界人来到这边，会先适应环境。" to
                "两个世界的人有相似之处，另一个世界的人来到这边，会先适应环境。",
            "没到孩子的妈妈这份，至少也是小姨了。" to "没到孩子的妈妈这份上，至少也是小姨了。",
            "出于对哥哥的尊重，和未曾谋面的几位朋友的尊重，她们需要时间。" to
                "出于对哥哥的尊重，和对未曾谋面的几位朋友的尊重，她们需要时间。",
            "出于对她的尊重，和未曾谋面的朋友交流时一直很谨慎。" to
                "出于对她的尊重，和未曾谋面的朋友交流时一直很谨慎。",
            "她的身体逐渐削弱，已经下不了床。" to "她的身体逐渐衰弱，已经下不了床。",
            "需要削弱残余力量，身体才能迅速恢复。" to "需要削弱残余力量，身体才能迅速恢复。",
            "他硬下来心肠，拒绝对方。" to "他硬下心肠，拒绝对方。",
            "昨晚没有下午，吹了一夜的风，石板总算干了。" to "昨晚没有下雨，吹了一夜的风，石板总算干了。",
        )
        for ((source, expected) in cases) {
            assertEquals(source, expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun usesActionsAndObjectsToIdentifyHomophoneRepairs() {
        val cases = listOf(
            "表情由慵懒过度到锐利，让女孩吓了一跳。" to "表情由慵懒过渡到锐利，让女孩吓了一跳。",
            "从兴奋过度到神经衰弱，前后只用了几个月。" to "从兴奋过度到神经衰弱，前后只用了几个月。",
            "兔子双腿用力抬起，挣开绳子，揣向女孩手腕，这一下蹬实了。" to
                "兔子双腿用力抬起，挣开绳子，踹向女孩手腕，这一下蹬实了。",
            "她伸手把纸揣进了衣袋。" to "她伸手把纸揣进了衣袋。",
            "她张嘴露出这幅牙齿，咧开嘴笑了。" to "她张嘴露出这副牙齿，咧开嘴笑了。",
            "她碰到这幅牙齿的草图，顺手挂好。" to "她碰到这幅牙齿的草图，顺手挂好。",
            "为了吐出书籍的风格，她先读了一遍。" to "为了突出书籍的风格，她先读了一遍。",
            "为了吐出鱼刺，她含住了勺子。" to "为了吐出鱼刺，她含住了勺子。",
            "她又短丯暂接管了这部分工作。" to "她又短暂接管了这部分工作。",
            "目录写着「短丨暂别」，她保留了原题。" to "目录写着「短丨暂别」，她保留了原题。",
            "她为了把孩子喂养的白白胖胖，换了一份食谱。" to "她为了把孩子喂养得白白胖胖，换了一份食谱。",
            "被她喂养的兔子白白胖胖。" to "被她喂养的兔子白白胖胖。",
            "这仨意外得活跃。" to "这仨意外地活跃。",
            "她意外地得到了通知。" to "她意外地得到了通知。",
        )
        for ((source, expected) in cases) {
            assertEquals(source, expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun usesTheImmediateAnswerToRestoreAQuestionMark() {
        val question = AiPurifyInput(1, "“其他队员不用管吗。”")
        val reply = AiPurifyInput(2, "“大家各自处理，有空再集合。”")
        val rows = listOf(question, reply)
        val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList()), AiPurifyReviewReply())
        assertEquals("“其他队员不用管吗？”", AiPurifyEdits.apply(question.input, edits.filter { it.id == question.id }))
        assertEquals(question.input, clean(question, emptyList(), emptyList()))
    }

    @Test
    fun restoresClauseLinksWithoutChangingMeasurementsOrTransport() {
        val cases = listOf(
            "她提着一个两掌长宽“方盒子”，走过来。" to "她提着一个两掌长宽的“方盒子”，走过来。",
            "箱子两掌长宽，正好放在桌上。" to "箱子两掌长宽，正好放在桌上。",
            "担心迷路，万无一失起见，他又看了一遍地图。" to "担心迷路，为万无一失起见，他又看了一遍地图。",
            "他对自己外其他人抱有疑虑。" to "他对自己以外其他人抱有疑虑。",
            "他对窗外其他人点了点头。" to "他对窗外其他人点了点头。",
            "有着连前辈都垂涎不已财富的商人来了。" to "有着连前辈都垂涎不已的财富的商人来了。",
            "那份财富连前辈都垂涎不已。" to "那份财富连前辈都垂涎不已。",
            "翅膀和尾巴生长出，同时赋予她新的能力。" to "翅膀和尾巴生长出来，同时赋予她新的能力。",
            "小兽生长出翅膀和尾巴，已经学会飞翔。" to "小兽生长出翅膀和尾巴，已经学会飞翔。",
            "编辑小姐留下来，因为她的负责作者青山经常在那里。" to "编辑小姐留下来，因为她负责的作者青山经常在那里。",
            "作者发表前确认邮件，因为她的负责作者青山正在审查。" to "作者发表前确认邮件，因为她的负责作者青山正在审查。",
            "坐飞机在一个平和的地方下车后，再乘坐观光火车。" to "坐飞机在一个平和的地方下机后，再乘坐观光火车。",
            "坐飞机在机场换乘大巴到地方下车后，再乘坐旅游列车。" to
                "坐飞机在机场换乘大巴到地方下车后，再乘坐旅游列车。",
        )
        for ((source, expected) in cases) {
            assertEquals(source, expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun keepsTheJoinedWordWhenAReviewedNoiseEditTouchesAStampedNumber() {
        val code = "陾疚O 污鏾八（七）亦彡凌梦"
        val row = AiPurifyInput(1, "废${code}物东西，你还不如死了。")
        val wide = rule("noise", "废${code}物东西", "废梦东西")
        val expected = "废物东西，你还不如死了。"
        assertEquals(expected, clean(row, emptyList(), emptyList()))
        val plan = AiPurifyEdits.primary(listOf(row), listOf(wide)).copy(reviewIds = setOf(row.id))
        assertTrue(plan.tickets.isEmpty())
        val extra = rule("noise", "物", "")
        val reviewed = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(additional = listOf(extra)))
        assertEquals(expected, AiPurifyEdits.apply(row.input, reviewed))
        val ordinary = "书上记着「陾疚O 污鏾八（七）说明」和凌梦的原名。"
        assertEquals(ordinary, clean(row.copy(input = ordinary), emptyList(), emptyList()))
    }

    @Test
    fun removesOnlyOneOccurrenceOfARepeatedStateBeforeTheQuotedDescription() {
        val row = AiPurifyInput(1, "泊瑟芬情绪的情绪“起伏”非常明显，当时真的很意外。")
        val alternate = rule("typo", "泊瑟芬情绪的情绪“起伏”", "泊瑟芬情绪的“起伏”")
        val expected = "泊瑟芬的情绪“起伏”非常明显，当时真的很意外。"
        assertEquals(expected, clean(row, emptyList(), emptyList()))
        val plan = AiPurifyEdits.primary(listOf(row), listOf(alternate)).copy(reviewIds = setOf(row.id))
        assertTrue(plan.tickets.isEmpty())
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(additional = listOf(alternate)))
        assertEquals(expected, AiPurifyEdits.apply(row.input, edits))
        val ordinary = "她的情绪的“起伏”非常明显，但声音没有变。"
        assertEquals(ordinary, clean(row.copy(input = ordinary), emptyList(), emptyList()))
    }

    @Test
    fun removesTheCompletePublisherStampAfterVerifiedRomanAndMarkedDigits() {
        val code = "捂+亿企巴VII+I笼泣⑹ 易  靈梦"
        val row = AiPurifyInput(1, "他只${code}觉得头晕。")
        val partial = rule("ad", "只${code}觉得", "只梦觉得")
        assertEquals("他只觉得头晕。", clean(row, emptyList(), emptyList()))
        assertEquals("他只觉得头晕。", clean(row, listOf(partial), listOf(partial)))
        val invalidCode = row.input.replace("VII", "IIX")
        assertEquals(invalidCode, clean(row.copy(input = invalidCode), emptyList(), emptyList()))
        val unsupportedUnit = row.input.replace("亿", "万")
        assertEquals(unsupportedUnit, clean(row.copy(input = unsupportedUnit), emptyList(), emptyList()))
    }

    @Test
    fun distinguishesGivingClothesAndAnOpportunityFromAnUnconfirmedStoryChange() {
        val rows = listOf(
            AiPurifyInput(1, "她给妹妹这样的衣服了，自己还有一套。"),
            AiPurifyInput(2, "“姐姐特意卖给我的、要用在今天的东西！”"),
            AiPurifyInput(3, "她抬手，点了点小妹的额头。"),
            AiPurifyInput(4, "小妹就机抓住姐姐的手，拉着她往前走。"),
            AiPurifyInput(5, "姐姐之前就卖给妹妹一套衣服，两人已经付钱。"),
            AiPurifyInput(6, "“姐姐特意卖给我的、要用在今天的东西！”"),
        )
        val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList()), AiPurifyReviewReply())
        val output = rows.map { row -> AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }) }
        assertEquals("“姐姐特意给我的、要用在今天的东西！”", output[1])
        assertEquals("小妹趁机抓住姐姐的手，拉着她往前走。", output[3])
        assertEquals(rows[5].input, output[5])
        assertEquals(rows[1].input, clean(rows[1], emptyList(), emptyList()))
    }

    @Test
    fun usesTheNextSpeakerToRestoreDialogueAndAnInvitationToAnswer() {
        val rows = listOf(
            AiPurifyInput(1, "“别说怪话，”"),
            AiPurifyInput(2, "“哼哼，我去换衣服了。”"),
            AiPurifyInput(3, "“大家，让我们先停下小文同学的回答好吗？”"),
            AiPurifyInput(4, "“等于四。”"),
        )
        val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList()), AiPurifyReviewReply())
        val output = rows.map { row -> AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }) }
        assertEquals("“别说怪话。”", output[0])
        assertEquals("“大家，让我们先听一下小文同学的回答好吗？”", output[2])
        for (plain in listOf(rows[0], rows[2])) {
            assertEquals(plain.input, clean(plain, emptyList(), emptyList()))
        }
    }

    @Test
    fun repairsOmittedLinksAndMiswrittenVerbsInTheImmediateClause() {
        val snippets = listOf(
            "如果一切顺利，那么稍微姐妹两人的相处，就会是一处人偶剧了。" to
                "如果一切顺利，那么姐妹两人的相处，就会是一出人偶剧了。",
            "如果她们稍微相处久一些，就会互相信任。" to "如果她们稍微相处久一些，就会互相信任。",
            "瞬间的，她的表情变了。" to "瞬间，她的表情变了。",
            "瞬间的风声让他心里发紧。" to "瞬间的风声让他心里发紧。",
            "混在孩子会时不时被老师点名，回答问题。" to "混在孩子里会时不时被老师点名，回答问题。",
            "她还有一丝留恋抽手，才发现东西舍不得丢。" to "她还有一丝留恋，抽手，才发现东西舍不得丢。",
            "作为赔罪，对方午饭请了附近很贵的一家餐厅。" to
                "作为赔罪，对方午饭请客，选了附近很贵的一家餐厅。",
            "作为赔罪，他请了一家餐厅准备上门宴席。" to "作为赔罪，他请了一家餐厅准备上门宴席。",
            "她一直沉默，他才试着将对方代入话题。" to "她一直沉默，他才试着将对方带入话题。",
            "她一直沉默，把自己代入了故事角色。" to "她一直沉默，把自己代入了故事角色。",
        )
        for ((source, expected) in snippets) {
            assertEquals(source, expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun restoresAnIllustrationHostUsingTwoDistinctPathsAndTheFullBookGroupNumber() {
        val header = "本书由测试团队整理\n群内少广告\n小说群：208509369\n"
        val image1 = """<img src="https://d1.bookimages.test/1.jpg" alt='图一'>"""
        val image2 = """<img src="https://d1.bookimages.test/2.jpg" alt='图二'>"""
        val malformedHost = "book囷er龄坝吾O鸠san遛就images"
        val cleanTag = """　　<img src="https://d1.bookimages.test/3.jpg" alt='第三幅'>"""
        val input = cleanTag.replace("bookimages", malformedHost)
        val guess = rule("noise", malformedHost, "bookerimages")
        fun repair(tag: String, examples: String, whole: Boolean = true): String? {
            val proof = checkNotNull((header + examples).reader().buffered().use {
                AiPurifyBookWatermarks.fromLocalText(it)
            })
            val rows = listOf(AiPurifyInput(1, tag, wholeParagraph = whole))
            val plan = AiPurifyEdits.primary(rows, listOf(guess), proof)
            return AiPurifyEdits.apply(tag, AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), proof))
        }
        assertEquals(cleanTag, repair(input, "$image1\n$image2"))
        assertEquals(input, repair(input, "$image1\n$image1"))
        assertEquals(input, repair(input, "$image1\n$image2", whole = false))
        val wrongGroup = input.replace("遛", "芜")
        assertEquals(wrongGroup, repair(wrongGroup, "$image1\n$image2"))
    }

    @Test
    fun restoresAHeadingWordAttestedInTheBodyAroundTheVerifiedGroupCode() {
        val code = "群撩器!er珊?/〇泗疚器伞司"
        val damaged = "转动魔" + code + "方"
        val heading = "第九章：$damaged"
        val rows = listOf(AiPurifyInput(1, heading), AiPurifyInput(2, "空间像魔方一样可以转动。"))
        val model = rule("noise", damaged, "转动魔器")
        val plan = AiPurifyEdits.primary(rows, listOf(model))
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals("第九章：转动魔方", AiPurifyEdits.apply(heading, edits.filter { it.id == 1 }))
        assertEquals(heading, clean(rows.first(), listOf(model), listOf(model)))
        val otherHeading = "第九章：学习群聊七二三零四九七三四的记录"
        assertEquals(otherHeading, clean(AiPurifyInput(1, otherHeading), emptyList(), emptyList()))
    }

    @Test
    fun keepsForceAsACompleteObjectOfAControlVerb() {
        val row = AiPurifyInput(1, "用力时他还是有些控制不住力，但比小时候好多了。")
        val wording = rule("typo", "控制不住力，", "控制不住力气，")
        assertEquals(row.input, clean(row, listOf(wording), listOf(wording)))
        assertEquals(row.input, clean(row, emptyList(), listOf(wording)))
    }

    @Test
    fun usesTheAnswerToDistinguishAQuestionAboutActionsFromAPlace() {
        val question = "“你觉得应该先从那里开始呢？”"
        fun applyWith(answer: String): String? {
            val rows = listOf(AiPurifyInput(1, question), AiPurifyInput(2, answer))
            val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList()), AiPurifyReviewReply())
            return AiPurifyEdits.apply(question, edits.filter { it.id == 1 })
        }
        assertEquals("“你觉得应该先从哪里开始呢？”", applyWith("“应该是牵手和拥抱吧。”"))
        assertEquals(question, applyWith("“你刚指的就是入口。”"))
    }

    @Test
    fun usesTheAbsentCompanionToCorrectARecollectionOfPreviousMeals() {
        val memory = "很久没有独自做过早餐了，意外和师妹总有一个先到的。"
        val rows = listOf(AiPurifyInput(1, "做饭的时候那位姑娘居然没有过来。"), AiPurifyInput(2, memory))
        val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList()), AiPurifyReviewReply())
        assertEquals(memory.replace("意外", "以往"), AiPurifyEdits.apply(memory, edits.filter { it.id == 2 }))
        assertEquals(memory, clean(rows.last(), emptyList(), emptyList()))
    }

    @Test
    fun verifiesTheMissingLocationAndImmediateGrammaticalRole() {
        val samples = listOf(
            "她没办法心安理得的每周两天课摸鱼了。" to "她没办法心安理得地每周两天课摸鱼了。",
            "她伏下甚至，贴在他的耳边轻轻说了一句话。" to "她伏下身子，贴在他的耳边轻轻说了一句话。",
            "她伏下，甚至可以靠着桌面。" to "她伏下，甚至可以靠着桌面。",
            "玻璃窗前上能看见霜花。" to "玻璃窗上能看见霜花。",
            "站在落地窗前可以看见霜花。" to "站在落地窗前可以看见霜花。",
            "缩在被子的感觉太好。" to "缩在被子里的感觉太好。",
            "缩在被子的另一头比较暖。" to "缩在被子的另一头比较暖。",
            "不过对于友人多年的了解，她隐约有了猜测。" to "不过凭着对友人多年的了解，她隐约有了猜测。",
            "她又腼腆的笑起来：“谢谢。”" to "她又腼腆地笑起来：“谢谢。”",
            "这里不允许露天居住，天亮之后他也会被刚走吧。" to "这里不允许露天居住，天亮之后他也会被赶走吧。",
            "在这时候，她决口不提昨天的事情。" to "在这时候，她绝口不提昨天的事情。",
            "她在现场指挥得热乎朝天，旁人也来帮忙。" to "她在现场指挥得热火朝天，旁人也来帮忙。",
        )
        for ((source, expected) in samples) {
            assertEquals(source, expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun removesGroupLinkPunctuationWhenTheUnbrokenWordIsAttested() {
        val code = "{er就澪污氵爸气依⒊QUN;["
        val row = AiPurifyInput(1, "“这里还有沙" + code + "发吗？”")
        val proof = checkNotNull(AiPurifyBookWatermarks.fromBookStart("本书由测试团队整理\n群内少广告\n小说群：290538713"))
        val rows = listOf(row, AiPurifyInput(2, "她看向沙发。"), AiPurifyInput(3, "回头有人坐在沙发上。"))
        val plan = AiPurifyEdits.primary(rows, emptyList(), proof)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), proof)
        assertEquals("“这里还有沙发吗？”", AiPurifyEdits.apply(row.input, edits.filter { it.id == 1 }))
        assertEquals(rows[1].input, AiPurifyEdits.apply(rows[1].input, edits.filter { it.id == 2 }))
    }

    @Test
    fun distinguishesEmbeddedPunctuationFromAnEquationAndASingleWatermarkFromAWord() {
        val input = AiPurifyInput(1, "【请允许我和委托=一起说明……】")
        val suggestion = rule("typo", "委托=一起", "委托一起")
        assertEquals("【请允许我和委托一起说明……】", clean(input, listOf(suggestion), listOf(suggestion)))
        val marks = listOf(
            "【合宿＝训练＝变强。】" to "【合宿＝训练＝变强。】",
            "“哇，乣好多碟片！”" to "“哇，好多碟片！”",
            "她写下一个「乣」字。" to "她写下一个「乣」字。",
        )
        for ((source, expected) in marks) {
            assertEquals(source, expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun retainsOneHedgeWhenTheOtherEquivalentDeletionIsReviewed() {
        val row = AiPurifyInput(1, "似乎，在过去的一段时间里，人们似乎以此为美。")
        val model = rule("typo", "人们似乎以此", "人们以此")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(model)).copy(reviewIds = setOf(row.id))
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(additional = listOf(model)))
        assertEquals("在过去的一段时间里，人们似乎以此为美。", AiPurifyEdits.apply(row.input, edits))
        val deliberate = "似乎……似乎它们都还在原处。"
        assertEquals(deliberate, clean(row.copy(input = deliberate), emptyList(), emptyList()))
    }

    @Test
    fun addsOnlyThePeriodCorrectionsWithExplicitResponses() {
        val rows = listOf(
            AiPurifyInput(1, "“我点一份布丁……你们两个呢。”"),
            AiPurifyInput(2, "“我要咖啡。”"),
            AiPurifyInput(3, "“那我要冰淇淋。”"),
            AiPurifyInput(4, "“怎么办，老师。”"),
            AiPurifyInput(5, "“先忍着，一会儿就好了。”"),
        )
        val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList()), AiPurifyReviewReply())
        val outputs = rows.map { row -> AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }) }
        assertEquals("“我点一份布丁……你们两个呢？”", outputs[0])
        assertEquals("“怎么办，老师？”", outputs[3])
        assertEquals(rows[0].input, clean(rows[0], emptyList(), emptyList()))
        assertEquals(rows[3].input, clean(rows[3], emptyList(), emptyList()))
    }

    @Test
    fun keepsAnUnderstandableColloquialBlendWhenTheModelNormalizesIt() {
        val row = AiPurifyInput(1, "她露出乞厌人憎的表情。")
        val model = rule("typo", "乞厌人憎", "乞人憎")
        assertEquals(row.input, clean(row, listOf(model), listOf(model)))
        assertEquals(row.input, clean(row, emptyList(), listOf(model)))
    }

    @Test
    fun distinguishesTheSubjectAndPhysicalContactFromUnattestedEdits() {
        val rows = listOf(
            AiPurifyInput(1, "阿春在房间里拖着绳子。"),
            AiPurifyInput(2, "看见阿春，老师往旁边走了一步。"),
            AiPurifyInput(3, "最后气呼呼地阿春干脆把椅子搬到了门口。"),
            AiPurifyInput(4, "她晃着绳子，用力撞了过去。"),
            AiPurifyInput(5, "这会儿她头盯着那里晃来晃去，超级痒。"),
        )
        val edits = AiPurifyEdits.finish(rows, AiPurifyEdits.primary(rows, emptyList()), AiPurifyReviewReply())
        val outputs = rows.map { row -> AiPurifyEdits.apply(row.input, edits.filter { it.id == row.id }) }
        assertEquals("最后气呼呼的阿春干脆把椅子搬到了门口。", outputs[2])
        assertEquals("这会儿她头顶着那里晃来晃去，超级痒。", outputs[4])
        assertEquals(rows[2].input, clean(rows[2], emptyList(), emptyList()))
        assertEquals(rows[4].input, clean(rows[4], emptyList(), emptyList()))
    }

    @Test
    fun checksOnlyTheRequiredLocalCollocationsAndGrammaticalLinks() {
        val snippets = listOf(
            "她在门口开合了几下有些古旧的黑色打伞，抖落雨水。" to
                "她在门口开合了几下有些古旧的黑色伞，抖落雨水。",
            "对情侣来说都有勉强，别再加了。" to "对情侣来说都有些勉强，别再加了。",
            "和协会的善后部门任职的同僚一样，他们都觉得累。" to "和在协会的善后部门任职的同僚一样，他们都觉得累。",
            "这样有助于加深睡眠质量。" to "这样有助于提高睡眠质量。",
            "这样可以加深睡眠。" to "这样可以加深睡眠。",
            "相当熟练换气的节奏了。" to "相当熟悉换气的节奏了。",
            "已经熟练掌握换气的节奏。" to "已经熟练掌握换气的节奏。",
            "此时有平时不能有过的美感。" to "此时有平时不能有的美感。",
        )
        for ((source, expected) in snippets) {
            assertEquals(source, expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun doesNotShortenAConfirmedStampWhenTheCompleteDraftRestoresTheOriginalWord() {
        val code = ">灵猛迩就邻五⒊⑻-泣印 陕"
        val row = AiPurifyInput(1, "之" + code + "后赖床的孩子也过来了。")
        val rows = listOf(row, AiPurifyInput(2, "收拾之后大家出门。"), AiPurifyInput(3, "之后又下雨了。"))
        val proof = checkNotNull(AiPurifyBookWatermarks.fromBookStart("本书由测试团队整理\n群内少广告\n小说群：290538713"))
        val draft = rule("noise", "之" + code + "后赖床", "之后赖床")
        val plan = AiPurifyEdits.primary(rows, listOf(draft), proof)
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(), proof)
        assertEquals("之后赖床的孩子也过来了。", AiPurifyEdits.apply(row.input, edits.filter { it.id == 1 }))
        val comparison = "发现甲>乙之后，他把比较结果记了下来。"
        assertEquals(comparison, clean(AiPurifyInput(1, comparison), emptyList(), emptyList()))
    }

    @Test
    fun checksAStatedDestinationAgainstTheFollowingAnswer() {
        val source = "“听说附近有个崇拜旅人的国家，要去哪里吗？”"
        val draft = rule("typo", "去哪里吗", "去那里吗")
        val rows = listOf(AiPurifyInput(1, source), AiPurifyInput(2, "“不去！”她摆了摆手。"))
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        val keep = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "keep") })
        val result = AiPurifyEdits.finish(rows, plan, keep)
        assertEquals(source.replace("哪里", "那里"), AiPurifyEdits.apply(source, result.filter { it.id == 1 }))
        assertEquals(source, clean(rows.first(), emptyList(), emptyList()))
    }

    @Test
    fun retainsOneDefinitionWhenBothEquivalentDeletionsAreSuggested() {
        val row = AiPurifyInput(1, "这一声的意思是“怎么回来了”的意思，带着些微嫌弃的意思。")
        val draft = rule("typo", "回来了”的意思，", "回来了”，")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(draft)).copy(reviewIds = setOf(1))
        val edits = AiPurifyEdits.finish(listOf(row), plan, AiPurifyReviewReply(additional = listOf(draft)))
        assertEquals("这一声是“怎么回来了”的意思，带着些微嫌弃的意思。", AiPurifyEdits.apply(row.input, edits))
    }

    @Test
    fun derivesTheMissingPredicatesFromHeatAndMealPortions() {
        val room = "夜晚室内室温，导致出汗，睡得不舒服。"
        val amount = "直到被妹妹抱怨哥哥太多了，才有所收敛。"
        val rows = listOf(
            AiPurifyInput(1, "一整夜潮湿火热。"),
            AiPurifyInput(2, "……"),
            AiPurifyInput(3, room),
            AiPurifyInput(4, "他做饭的习惯是尽量让人撑饱。"),
            AiPurifyInput(5, amount),
        )
        val draft = AiPurifyRuleCandidate(3, "typo", "室内室温", "室内温度")
        val plan = AiPurifyEdits.primary(rows, listOf(draft))
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply(additional = listOf(draft)))
        assertEquals("夜晚室温较高，导致出汗，睡得不舒服。", AiPurifyEdits.apply(room, edits.filter { it.id == 3 }))
        assertEquals("直到被妹妹抱怨哥哥做得太多了，才有所收敛。", AiPurifyEdits.apply(amount, edits.filter { it.id == 5 }))
        assertEquals(room, clean(rows[2], emptyList(), emptyList()))
        assertEquals(amount, clean(rows[4], emptyList(), emptyList()))
    }

    @Test
    fun repairsTheCollocationsWithTheMeaningAndActionsIntact() {
        val snippets = listOf(
            "记下那些煞有其事的见闻，多数都是编造的。" to "记下那些煞有介事的见闻，多数都是编造的。",
            "那件事确有其事，大家都见过。" to "那件事确有其事，大家都见过。",
            "还有康妮老师佩儿老师和那些同僚。" to "还有康妮老师、佩儿老师和那些同僚。",
            "她说这幅姿势我可是摆了很久的。" to "她说这副姿势我可是摆了很久的。",
            "这幅姿势图的笔画简单，很适合照着练习。" to "这幅姿势图的笔画简单，很适合照着练习。",
            "他为求名医治难言之隐疾病的国王写了封信。" to "他为求名医治难言之疾的国王写了封信。",
            "在镜子前垫了垫脚，想象自己长高了。" to "在镜子前踮了踮脚，想象自己长高了。",
            "他给摇晃的桌子垫了垫脚。" to "他给摇晃的桌子垫了垫脚。",
            "在她端碗清理的时候下，他叫住了同伴。" to "在她端碗清理的时候，他叫住了同伴。",
        )
        for ((source, expected) in snippets) {
            assertEquals(source, expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun keepsTheDirectionalComplementAndAnEditionAlreadyDescribedCorrectly() {
        val options = listOf(
            "她看清客人的脸后，发出来惊叹。" to rule("typo", "发出来惊叹", "发出了惊叹"),
            "她从包里拿出来两个盒子。" to rule("typo", "拿出来两个盒子", "拿出了两个盒子"),
            "她拿来的是十五周年特定纪念版。" to rule("typo", "特定纪念版", "特别纪念版"),
        )
        for ((source, candidate) in options) {
            val row = AiPurifyInput(1, source)
            assertEquals(source, clean(row, listOf(candidate), listOf(candidate)))
            assertEquals(source, clean(row, emptyList(), listOf(candidate)))
        }
    }

    @Test
    fun keepsShortIdentifiersWithTwoUsesAsANameInTheBook() {
        val row = AiPurifyInput(1, "TN3该出发了。")
        val removal = rule("noise", row.input, "该出发了。")
        val reference = "TN3回来后先把灯关了。\n她是TN3里最安静的成员。"
        val book = checkNotNull(reference.reader().buffered().use { AiPurifyBookWatermarks.fromLocalText(it) })
        val plan = AiPurifyEdits.primary(listOf(row), listOf(removal), book)
        assertTrue(plan.tickets.none { it.edits.any { edit -> edit.old == "TN3" } })
        val suffixOnly = AiPurifyEdit(row.id, 2, "3", "", "noise")
        assertTrue(book.removesAttestedTerm(row, suffixOnly))
        assertFalse(book.removesAttestedTerm(row.copy(input = "TN30该出发了。"), suffixOnly))
        val repeatedLine = "TN3回来后先把灯关了。\nTN3回来后各自上楼。"
        assertEquals(null, repeatedLine.reader().buffered().use { AiPurifyBookWatermarks.fromLocalText(it) })
    }

    @Test
    fun confirmsTheWholeGroupTailWithASplitDigitSyllable() {
        val payload = "IV零」II洱陕零师ji u霓氵罒麇"
        val damaged = AiPurifyInput(1, "“不一定吧”吧" + payload + "。　")
        assertEquals("“不一定吧”吧。　", clean(damaged, emptyList(), emptyList()))
        val normal = damaged.copy(input = "「不一定吧" + payload + "。")
        assertEquals(normal.input, clean(normal, emptyList(), emptyList()))
    }

    @Test
    fun fixesRepeatedCharactersOnlyInEstablishedGrammaticalFrames() {
        val cases = listOf(
            "衣服洗完之后也能能保持柔软。" to "衣服洗完之后也能保持柔软。",
            "“无论吃吃过多少次，我都很喜欢。”" to "“无论吃过多少次，我都很喜欢。”",
            "外面又在下雨，总得来说都不方便。" to "外面又在下雨，总的来说都不方便。",
            "深一口气，她沉到水里继续憋气。" to "深吸一口气，她沉到水里继续憋气。",
            "“尝尝看，多吃吃就知道了。”" to "“尝尝看，多吃吃就知道了。”",
            "“他总得来说服大家吧？”" to "“他总得来说服大家吧？”",
            "一口气挖了一口井，还没到一米深。" to "一口气挖了一口井，还没到一米深。",
        )
        for ((source, expected) in cases) {
            assertEquals(source, expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun connectsASurprisedReactionToThePrecedingQuestionWithoutInventingAReply() {
        val line = AiPurifyInput(2, "她先惊讶地这个，随后才问：“你看见了谁？”")
        val candidate = rule("typo", "惊讶地这个", "惊讶地应了这个").copy(id = line.id)
        val inputs = listOf(AiPurifyInput(1, "“你居然也在这里？”"), line)
        val plan = AiPurifyEdits.primary(inputs, listOf(candidate))
        val review = AiPurifyReviewReply(plan.tickets.map { AiPurifyReviewDecision(it.key, "agree") })
        val edits = AiPurifyEdits.finish(inputs, plan, review)
        assertEquals("她先惊讶于这个，随后才问：“你看见了谁？”", AiPurifyEdits.apply(line.input, edits))
        assertEquals(line.input, clean(line, emptyList(), emptyList()))
    }

    @Test
    fun retainsAnAuthoredPunWhenTheBookAlsoExplainsItsUse() {
        val phrase = "好朋友，一本子。"
        val context = "朋友归朋友，可还没好到一本子的程度。"
        val book = checkNotNull("$context\n$phrase".reader().buffered().use { AiPurifyBookWatermarks.fromLocalText(it) })
        val row = AiPurifyInput(1, "她是我一本子的朋友。")
        val draft = rule("typo", "一本子", "一辈子")
        val plan = AiPurifyEdits.primary(listOf(row), listOf(draft), book)
        assertTrue(plan.tickets.none { ticket -> ticket.edits.any { edit -> edit.old == "本" } })
        val attemptedAddition = AiPurifyReviewReply(additional = listOf(draft))
        val edits = AiPurifyEdits.finish(listOf(row), plan.copy(reviewIds = setOf(row.id)), attemptedAddition, book)
        assertEquals(row.input, AiPurifyEdits.apply(row.input, edits))
        assertEquals(null, "$phrase\n$phrase".reader().buffered().use { AiPurifyBookWatermarks.fromLocalText(it) })
    }

    @Test
    fun usesGrammarToKeepTheUnitAndClassifierWithTheNounTheyDescribe() {
        val lines = listOf(
            "自十二岁以来的，她的判断一直很准。" to "自十二岁以来，她的判断一直很准。",
            "物种的时代早已结束了，很多在数亿、几亿前灭绝。" to "物种的时代早已结束了，很多在数亿、几亿年前灭绝。",
            "画师最后留一副水彩画传世。" to "画师最后留一幅水彩画传世。",
            "他现在这幅紧张的模样，旁人都看得出来。" to "他现在这副紧张的模样，旁人都看得出来。",
            "她乐不可支的围观，过了许久才想起正事。" to "她乐不可支地围观，过了许久才想起正事。",
            "最后经过十分热烈地协商，双方达成约定。" to "最后经过十分热烈的协商，双方达成约定。",
            "拥有和队长接近实力的战士在，她终于安心了。" to "拥有和队长接近的实力的战士在，她终于安心了。",
            "这是自十二岁以来的，她的判断一直很准。" to "这是自十二岁以来的，她的判断一直很准。",
            "这些乐不可支的围观者站在路边。" to "这些乐不可支的围观者站在路边。",
            "这幅画的构图让人喜欢。" to "这幅画的构图让人喜欢。",
            "她刚才想起来师妹来过，可惜人已经走了。" to "她刚才想起来师妹来过，可惜人已经走了。",
        )
        for ((source, expected) in lines) {
            assertEquals(source, expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun usesAdjacentAnswersToResolveNameQuestionsAndActivityComparisons() {
        val question = AiPurifyInput(1, "“初次见面，您怎么称呼。”")
        val activityAnswer = AiPurifyInput(4, "“嗯……有兴致相近的，每学期都会组织参观。”")
        val inputs = listOf(
            question,
            AiPurifyInput(2, "“叫我采风就好。”"),
            AiPurifyInput(3, "“学校有类似的活动吗？”"),
            activityAnswer,
        )
        val plan = AiPurifyEdits.primary(inputs, emptyList())
        val edits = AiPurifyEdits.finish(inputs, plan, AiPurifyReviewReply())
        assertEquals("“初次见面，您怎么称呼？”", AiPurifyEdits.apply(question.input, edits.filter { it.id == 1 }))
        assertEquals("“嗯……有性质相近的，每学期都会组织参观。”",
            AiPurifyEdits.apply(activityAnswer.input, edits.filter { it.id == 4 }))
        assertEquals(question.input, clean(question, emptyList(), emptyList()))
        assertEquals(activityAnswer.input, clean(activityAnswer, emptyList(), emptyList()))
    }

    @Test
    fun separatesTwoNamesInAnExampleWhenTheSceneIntroducesThemIndividually() {
        val example = AiPurifyInput(3, "——哦，还有纳迪瑞亚这样的特例。")
        val intro = AiPurifyInput(1, "“这是瑞亚桑的朋友，从城外专程赶来，名字是纳迪。”")
        fun cleanScene(other: String): String? {
            val rows = listOf(intro, AiPurifyInput(2, other), example)
            val plan = AiPurifyEdits.primary(rows, emptyList())
            val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
            return AiPurifyEdits.apply(example.input, edits.filter { it.id == example.id })
        }
        assertEquals("——哦，还有纳迪、瑞亚这样的特例。", cleanScene("她朝大家挥了挥手。"))
        assertEquals(example.input, cleanScene("还有一位客人名叫纳迪瑞亚。"))
        assertEquals(example.input, cleanScene("……"))
    }

    @Test
    fun repairsGrammarAndHomophonesWithEvidenceFromTheSameSentence() {
        val lines = listOf(
            "尘埃无声的飘浮着，落在椅子上。" to "尘埃无声地飘浮着，落在椅子上。",
            "就算是这幅小孩的身体，他还是能走动。" to "就算是这副小孩的身体，他还是能走动。",
            "他的伤处也在修养和治疗的帮助下逐渐恢复。" to "他的伤处也在休养和治疗的帮助下逐渐恢复。",
            "第一次来那幢夷为平地房屋旁边时，她很震惊。" to "第一次来那幢夷为平地的房屋旁边时，她很震惊。",
            "中午是时间比较晚，她说晚上一定要来。" to "中午的时间比较晚，她说晚上一定要来。",
            "“等等，”她眼角纸条，试图劝说朋友。" to "“等等，”她眼角直跳，试图劝说朋友。",
            "她扯掉眼角纸条，试图劝说朋友。" to "她扯掉眼角纸条，试图劝说朋友。",
            "他在修养方面颇为用心。" to "他在修养方面颇为用心。",
            "最后换成这幅画的小孩身体，他在上面添了几笔。" to "最后换成这幅画的小孩身体，他在上面添了几笔。",
        )
        for ((source, expected) in lines) {
            assertEquals(source, expected, clean(AiPurifyInput(1, source), emptyList(), emptyList()))
        }
    }

    @Test
    fun checksNearbySentencesBeforeAddingLocationAndRestoringTheVisualClassifier() {
        val warming = AiPurifyInput(1, "他在结界搓着手，冻僵的指尖暖和起来。")
        val visual = AiPurifyInput(5, "最终的成品是一副明亮的拼贴画。")
        val spell = AiPurifyInput(6, "她被召唤出来后才知道，解除召唤的话，必须要归还的咒语。")
        val rows = listOf(
            warming,
            AiPurifyInput(2, "她发现他还很冷。"),
            AiPurifyInput(3, "她让结界内的温度升高。"),
            AiPurifyInput(4, "两人一起构图，用旧杂志创作。"),
            visual,
            spell,
            AiPurifyInput(7, "或者找到施法的人。"),
        )
        val plan = AiPurifyEdits.primary(rows, emptyList())
        val edits = AiPurifyEdits.finish(rows, plan, AiPurifyReviewReply())
        assertEquals("他在结界内搓着手，冻僵的指尖暖和起来。",
            AiPurifyEdits.apply(warming.input, edits.filter { it.id == warming.id }))
        assertEquals("最终的成品是一幅明亮的拼贴画。",
            AiPurifyEdits.apply(visual.input, edits.filter { it.id == visual.id }))
        assertEquals("她被召唤出来后才知道，解除召唤的话，必须要有归还的咒语。",
            AiPurifyEdits.apply(spell.input, edits.filter { it.id == spell.id }))
        assertEquals(warming.input, clean(warming, emptyList(), emptyList()))
        assertEquals(visual.input, clean(visual, emptyList(), emptyList()))
        assertEquals(spell.input, clean(spell, emptyList(), emptyList()))
    }

    private fun clean(input: AiPurifyInput, first: List<AiPurifyRuleCandidate>, review: List<AiPurifyRuleCandidate>): String {
        val inputs = listOf(input)
        val plan = AiPurifyEdits.primary(inputs, first)
        val decisions = plan.tickets.map { ticket ->
            if (ticket.draft in review) AiPurifyReviewDecision(ticket.key, "agree")
            else if (review.isEmpty()) null
            else AiPurifyReviewDecision(ticket.key, "narrow", review)
        }
        val reply = AiPurifyReviewReply(decisions, review - first.toSet())
        return checkNotNull(AiPurifyEdits.apply(input.input, AiPurifyEdits.finish(inputs, plan, reply)))
    }

    private fun rule(type: String, old: String, new: String) = AiPurifyRuleCandidate(1, type, old, new)
}
