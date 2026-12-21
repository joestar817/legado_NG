package io.legado.app.help.ai

import io.legado.app.help.ai.AiTtsStoryboardHelper.CandidateUnit
import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.AiTtsStoryboardHelper.TextRange
import io.legado.app.help.ai.BasicStoryboardProtocol.Voice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BasicStoryboardProtocolTest {
    private fun assertNumberedSource(rows: List<ContextParagraph>, units: List<CandidateUnit>, size: Int = units.size) {
        assertEquals(size, units.size)
        val body = BasicStoryboardProtocol.chapterSource(rows, units).body
        assertEquals((1..size).toList(), Regex("⟦([0-9]+)⟧").findAll(body).map { it.groupValues[1].toInt() }.toList())
        assertEquals(rows.joinToString("\n") { it.text }, body.replace(Regex("⟦/?[0-9]+⟧|【无引号候选】"), ""))
    }

    @Test
    fun systemAnnouncementsAndSilentDisplaysAreNumberedWithoutAssigningTheSpeaker() {
        val rows = listOf(
            "【叮！宿主，任务已完成。】",
            "面板上显示【当前任务：回家】。",
            "系统：请确认。",
            "小恶在脑海里说：“别忘了【任务】。”",
            "“这怎么可能？”她心想。",
        ).mapIndexed(::ContextParagraph)
        for (compact in listOf(true, false)) {
            val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = compact)
            assertNumberedSource(rows, units, 5)
            assertEquals(
                listOf("【叮！宿主，任务已完成。】", "【当前任务：回家】", "请确认。", "“别忘了【任务】。”", "“这怎么可能？”"),
                units.map { it.textPreview }
            )
        }
        val reply = BasicStoryboardProtocol.parse(
            """{"a":[[1,"系统"],[2,"旁白"],[3,"系统"],[4,"小恶"],[5,"心声：阿青"]],"p":[]}""", 5
        )
        val plan = CompactStoryboardAttribution(emptyList())
        val result = plan.resolve(reply)
        assertEquals(listOf(1, -1, 1, 2, 3), result.assignments.map { it.roleNumber })
        assertEquals(listOf(false, false, false, false, true), result.assignments.map { it.isThought })
        assertEquals(listOf("系统", "小恶", "阿青"), result.roles.values.map { it.name })
        assertFalse(result.roles.values.any { it.isGuest })
        assertTrue(plan.resolveProfiles(reply, result).isEmpty())
    }

    @Test
    fun aPreviouslyCastSystemKeepsItsIdentityAcrossChapters() {
        val plan = CompactStoryboardAttribution(
            listOf(BasicStoryboardSource.Actor("系统", emptyList()), BasicStoryboardSource.Actor("小恶", emptyList()))
        )
        val reply = BasicStoryboardProtocol.parse("""{"a":[[1,"小恶"],[2,"系统"],[3,"旁白"]]}""", 3)
        val result = plan.resolve(reply)
        assertTrue(result.roles.isEmpty())
        assertEquals(listOf(2, 1, -1), result.assignments.map { it.roleNumber })
    }

    @Test
    fun passesTheLetterAndSpokenReplyWithoutAssignedVoices() {
        val rows = listOf(
            ContextParagraph(0, "蕭太守遣箋詣陳公：「明日須早行。」陳公展閱其箋，對門生道：「你先備馬。」"),
        )
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        assertNumberedSource(rows, units, 2)
    }

    @Test
    fun keepsInlineSourcesAndTheirCitedDialogueInTheModelInput() {
        val text = "周霖問：「還要多久？」〈江南舊錄曰：「彭生答曰：『三日。』」〉彭生道：「明晨便到。」"
        val rows = listOf(ContextParagraph(0, text))
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        val note = text.indexOf('〈')..text.indexOf('〉')
        assertTrue(units.any { it.ranges.first().start in note })
        assertNumberedSource(rows, units)
    }


    @Test
    fun preservesBothSignaturesForTheModel() {
        val preceding = "老翁與我告別，自此不復出門，及晚年遂歿。"
        val moral = "曰：「以是知富貴難久，人情不足恃也。亦足為後人戒。哀哉！」"
        for (signature in listOf("樵", "老翁")) {
            val paragraphs = listOf(preceding, signature + moral).mapIndexed(::ContextParagraph)
            val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
            assertNumberedSource(paragraphs, units, 1)
        }
    }


    @Test
    fun keepsAttributionsWhenAnUnrequestedEnglishNameDecisionIsReturned() {
        val response = """{"a":[[1,"Robin"],[2,"Mrs. Robin"]],"n":[[1,1]]}"""
        val reply = BasicStoryboardProtocol.parse(response, unitCount = 2, english = true)

        assertEquals(listOf(Voice("Robin"), Voice("Mrs. Robin")), reply.voices)
        assertTrue(reply.confirmedNamePairs.isEmpty())
    }


    @Test
    fun keepsTheExistingVoiceForADistinctiveNameDeclaredOnTheTelephone() {
        val paragraphs = listOf(
            "The telephone rang in the hall, and someone picked up the receiver.",
            "“Who is this?”",
            "“This is Francis Middlebrook. I need a word with you.”",
            "“Of course,” said the Honorable Francis.",
        ).mapIndexed(::ContextParagraph)
        val roster = listOf(BasicStoryboardSource.Actor("Francis", emptyList()))
        val roles = mapOf(
            2 to CompactStoryboardProtocol.Role("Francis Middlebrook", "m", false),
            3 to CompactStoryboardProtocol.Role("the Honorable Francis", "m", false),
        )
        val original = CompactStoryboardProtocol.Result(roles, listOf(
            CompactStoryboardProtocol.Assignment(1, 2, false, "quiet", ""),
            CompactStoryboardProtocol.Assignment(2, 3, false, "", ""),
        ))
        val links = StoryboardEnglishSpeechEvidence.declaredNamePairs(paragraphs, roster)
        val binding = StoryboardEnglishSpeechEvidence.bindTitleNames(original, roster, links)

        assertEquals(setOf("Francis Middlebrook", "the Honorable Francis"), links.map { it.title }.toSet())
        assertTrue(links.all { it.fullName == "Francis" })
        assertEquals(listOf(1, 1), binding.assignments.map { it.roleNumber })
        assertEquals("quiet", binding.assignments.first().style)
    }

    @Test
    fun requiresACallerAndUniqueGivenNameForLocalNameLinks() {
        val paragraphs = listOf(
            "They were having a long conversation in the entrance hall.",
            "“Who is that?”",
            "“This is Helen Middlebrook,” said Ava.",
            "“Come in, Helen.”",
        ).mapIndexed(::ContextParagraph)
        val sharedGivenName = listOf(
            "“My name is Helen Middlebrook.”",
            "The visitors greeted Helen and found that Helen Ashford was waiting at the gate.",
        ).mapIndexed(::ContextParagraph)
        val declared = listOf(
            "“My name is Helen Middlebrook.”",
            "The visitors greeted Helen as they passed in the hall.",
        ).mapIndexed(::ContextParagraph)

        assertTrue(StoryboardEnglishSpeechEvidence.declaredNamePairs(paragraphs, emptyList()).isEmpty())
        assertTrue(StoryboardEnglishSpeechEvidence.declaredNamePairs(sharedGivenName, emptyList()).isEmpty())
        assertEquals(
            listOf(StoryboardEnglishSpeechEvidence.TitleNamePair("Helen", "Helen Middlebrook")),
            StoryboardEnglishSpeechEvidence.declaredNamePairs(declared, emptyList()),
        )
    }

    @Test
    fun keepsAnIndependentlyReportedTurnOutOfThePreviousOpenQuotation() {
        val rows = listOf(
            "\"If it is not too late, I wonder how much everything costs here?...",
            "\"I say,\" said Ben, \"the bill, please.\"",
        )
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows.mapIndexed(::ContextParagraph), basic = true)
        val actual = units.map { unit ->
            val range = unit.ranges.single()
            rows[range.paragraphIndex].substring(range.start, range.end)
        }

        assertEquals(listOf(rows[0], "\"I say,\"", "\"the bill, please.\""), actual)
    }


    @Test
    fun preservesAttributionWhenTheOptionalNamePairsComeAfterAnEarlyObjectClose() {
        val reply = BasicStoryboardProtocol.parse(
            """{"a":[[1,"Meg"]],"e":[[1,"whispered",""]]}
                ,"n":[[1,0],[2,1]]}""".trimIndent(),
            unitCount = 1,
            includeExpressions = true,
            english = true,
            englishNamePairCount = 1,
        )

        assertEquals(listOf(Voice("Meg")), reply.voices)
        assertEquals("whispered", reply.expressions.getValue(1).style)
        assertTrue(reply.confirmedNamePairs.isEmpty())
    }


    @Test
    fun keepsAnEmbeddedStraightQuotedTitleInTheSameUtterance() {
        val rows = listOf(
            "\"Have you ever read a book called \"Lantern Light\"? It was my favourite.\"",
            "\"I called\" Ben said, \"but nobody was there.\"",
        )
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows.mapIndexed(::ContextParagraph), basic = true)
        val text = units.map { unit -> unit.ranges.joinToString("\n") { r -> rows[r.paragraphIndex].substring(r.start, r.end) } }

        assertEquals(listOf(rows[0], "\"I called\"", "\"but nobody was there.\""), text)
    }

    @Test
    fun keepsASpeechThatReopensItsQuotationInTheNextParagraph() {
        val rows = listOf(
            "\"I can tell you what happened when the train came in,\" said Anna. \"I had gone to see my brother off at the station, but his train was late.",
            "\"And now we have to wait again at every stop that we come to.\"",
            "\"Oh, do you mind it?\" asked Tess.",
        )
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows.mapIndexed(::ContextParagraph), basic = true)

        assertEquals(3, units.size)
        assertEquals(listOf(TextRange(0, rows[0].indexOf("\"I had"), rows[0].length), TextRange(1, 0, rows[1].length)), units[1].ranges)
        assertEquals(2, units.last().ranges.single().paragraphIndex)
    }


    @Test
    fun selectsEnglishFromProseRatherThanNamesOrLatinCharactersAlone() {
        fun isEnglish(text: String) = BasicStoryboardProtocol.isEnglishSource(listOf(ContextParagraph(0, text)))

        assertTrue(isEnglish("The visitors said that they would wait here with the others until the hall was empty."))
        assertFalse(isEnglish("Albert George Harold Nicholas Pamela Richard Stephen Thomas Wellington Edward"))
        assertFalse(isEnglish("Les visiteurs leur dirent de rester près de la porte jusqu'à la fin de la réunion."))
        assertFalse(isEnglish("“The Old Inn”是旅馆名字。“The Long Road”是书名。她推开门，跟屋里的人打了个招呼。"))
    }

    @Test
    fun englishMarkersKeepOriginalRangesAndEscapeMarkersFromSourceText() {
        val text = "Someone wrote [D8] on the wall. “Go now,” Ted said."
        val paragraphs = listOf(ContextParagraph(0, text))
        val start = text.indexOf('“')
        val end = text.indexOf('”') + 1
        val unit = CandidateUnit(ranges = listOf(TextRange(0, start, end)), roleHint = "character")

        val chapter = BasicStoryboardProtocol.chapterSource(paragraphs, listOf(unit), english = true)

        assertEquals("Someone wrote (D8) on the wall. [D1]“Go now,”[/D1] Ted said.", chapter.body)
        assertEquals(text, paragraphs.single().text)
        assertEquals(TextRange(0, start, end), unit.ranges.single())
        assertEquals(
            "Book: Test book\nChapter: A chapter\nExpression fields: emotion\nKnown cast: []\n" +
                "Marked passages: 1\nEnd of previous chapter\n(D2) was written there.\nChapter text\n${chapter.body}",
            BasicStoryboardProtocol.userPrompt(
                "Test book", "A chapter", "emotion", "[]", 1, "[D2] was written there.", chapter, english = true,
            ),
        )
    }

    @Test
    fun preservesThePrecedingActorInAWindowedEnglishChapter() {
        val preceding = "It was a windy day. " + "The windows rattled. ".repeat(220) +
            "Ada was sitting beside Nora when the latter stood up to leave. The crowd began to clear a path."
        val speech = "“Wait for me!” she called to Ada."
        val paragraphs = listOf(preceding, speech).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        val chapter = BasicStoryboardProtocol.chapterSource(paragraphs, units, english = true)

        assertTrue(chapter.windowed)
        assertTrue(chapter.body.contains("Ada was sitting beside Nora when the latter stood up to leave."))
        assertTrue(chapter.body.contains("[D1]“Wait for me!”[/D1] she called to Ada."))
    }

    @Test
    fun acceptsEnglishAttributionAndExpressionWithoutReinterpretingSpeakerNames() {
        val result = BasicStoryboardProtocol.parse(
            """{"a":[[1,"I"],[2,"NARRATION"],[3,"UNKNOWN"],[4,"THOUGHT:Mrs. Martin"],[5,"GUEST:the clerk"],[6,"THOUGHT:UNKNOWN"]],"e":[[1,"quietly","fear"]]}""",
            unitCount = 6,
            includeExpressions = true,
            english = true,
        )

        assertEquals(listOf(
            Voice("I"), Voice(BasicStoryboardProtocol.NARRATOR), Voice(BasicStoryboardProtocol.DEFAULT_SPEAKER),
            Voice("Mrs. Martin", thought = true), Voice("the clerk", guest = true),
            Voice(BasicStoryboardProtocol.DEFAULT_SPEAKER, thought = true),
        ), result.voices)
        assertEquals(BasicStoryboardProtocol.Expression("quietly", "fear"), result.expressions[1])
        assertEquals(Voice("UNKNOWN"), BasicStoryboardProtocol.parse("""{"a":[[1,"UNKNOWN"]]}""", 1).voices.single())
        assertTrue(runCatching {
            BasicStoryboardProtocol.parse("""{"a":[[1,"I"],[1,"UNKNOWN"]]}""", 2, english = true)
        }.isFailure)
    }

    @Test
    fun validatesNumberedTitleDecisionsAlongsideAttributionAndExpressions() {
        fun decode(decisions: String) = BasicStoryboardProtocol.parse(
            """{"a":[[1,"Miss Reed"]],"e":[[1,"quietly","fear"]],"n":$decisions}""",
            unitCount = 1,
            includeExpressions = true,
            english = true,
            englishNamePairCount = 2,
        )

        val valid = decode("[[1,1],[2,0]]")
        assertEquals(setOf(1), valid.confirmedNamePairs)
        for (malformed in listOf("[[1,1]]", "[[1,1],[1,0]]", "[[1,1],[3,0]]", "[[1,1],[2,2]]")) {
            val reply = decode(malformed)
            assertTrue(reply.confirmedNamePairs.isEmpty())
            assertEquals(valid.voices, reply.voices)
            assertEquals(valid.expressions, reply.expressions)
        }
    }

    @Test
    fun acceptsEnglishControlWordsRegardlessOfCaseWithoutLowercasingNames() {
        val response = """{"a":[[1,"Narration"],[2,"unknown"],[3,"Thought:Laure Reed"],[4,"Guest:the Doctor"],[5,"narration"]]}"""
        val heard = BasicStoryboardProtocol.parse(response, unitCount = 4, english = true).voices

        assertEquals(listOf(Voice("旁白"), Voice("默认对白"), Voice("Laure Reed", thought = true),
            Voice("the Doctor", guest = true)), heard)
        assertEquals(Voice("Narration"), BasicStoryboardProtocol.parse("""{"a":[[1,"Narration"]]}""", 1).voices.single())
    }

    @Test
    fun proposesOneTitlePairOnlyWhereNeitherSourceNameIdentifiesAnotherPerson() {
        val paragraphs = listOf(
            "Miss Reed stepped out into the rain. Clara Reed had been waiting by the gate.",
            "Mr. Scott and Alan Scott heard them talking. Mrs. Holt and Mr. Holt also lived there.",
            "Martin Holt joined them. Dr. Price sat across the hall from Thomas Price and Peter Price.",
        ).mapIndexed(::ContextParagraph)

        assertEquals(
            listOf(StoryboardEnglishSpeechEvidence.TitleNamePair("Miss Reed", "Clara Reed")),
            StoryboardEnglishSpeechEvidence.titleNamePairs(paragraphs),
        )
    }

    @Test
    fun bindsAConfirmedTitleToTheFullNameAndKeepsExpressionsOnTheirOriginalPassages() {
        val roster = listOf(BasicStoryboardSource.Actor("Clara Reed", emptyList()))
        val roles = mapOf(2 to CompactStoryboardProtocol.Role("Miss Reed", "f", true))
        val lines = listOf(
            CompactStoryboardProtocol.Assignment(1, 2, false, "whispering", "fear"),
            CompactStoryboardProtocol.Assignment(2, 1, true, "", "joy"),
        )
        val result = CompactStoryboardProtocol.Result(roles, lines)
        val name = StoryboardEnglishSpeechEvidence.TitleNamePair("Miss Reed", "Clara Reed")

        assertEquals(result, StoryboardEnglishSpeechEvidence.bindTitleNames(result, roster, emptyList()))
        val bound = StoryboardEnglishSpeechEvidence.bindTitleNames(result, roster, listOf(name))
        assertEquals(lines.map { it.copy(roleNumber = 1) }, bound.assignments)
        assertTrue(bound.roles.isEmpty())
    }


    @Test
    fun keepsQuotedLabelsAndPrintedNoticesForTheModel() {
        val paragraphs = listOf(
            "The writer used the “usual labels” to divide up the material.",
            "The card read: “Keep the hall quiet.”",
            "“We can read it together,” Lydia said.",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertNumberedSource(paragraphs, units, 3)
    }

    @Test
    fun pairedEnglishWordsAfterChineseSpeechCuesKeepTheirOriginalRanges() {
        val rows = listOf(
            "林舟说：‘Don’t move.’随后往后退了一步。",
            "小李说：‘cause and effect’。",
            "她念道： ‘round and round’。",
            "小李答道：“明白。”",
        ).mapIndexed(::ContextParagraph)
        assertFalse(BasicStoryboardProtocol.isEnglishSource(rows))
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        val expected = listOf("‘Don’t move.’", "‘cause and effect’", "‘round and round’", "“明白。”")
        assertEquals(expected, units.map { it.textPreview })
        assertEquals(expected, units.map { unit ->
            val span = unit.ranges.single()
            rows[span.paragraphIndex].text.substring(span.start, span.end)
        })
    }

    @Test
    fun keepsBilingualPrintedNoticesAndSpokenTurnsDistinct() {
        val rows = listOf(
            "小林指了指展台旁用英文写着的告示，the sign read: “No entry.”",
            "他转身对妹妹说：“别进去。”",
            "教室里，孩子们正在排练一出英文短剧，几位家长在一旁观看。",
            "AMY:", "Wait a moment.", "BEN:", "Do I know you?",
            "AMY:", "Not yet.", "BEN:", "Then come in.",
        ).mapIndexed(::ContextParagraph)
        assertFalse(BasicStoryboardProtocol.isEnglishSource(rows))
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        assertNumberedSource(rows, units, 6)
        assertEquals(
            listOf("“别进去。”", "Wait a moment.", "Do I know you?", "Not yet.", "Then come in."),
            units.drop(1).map { it.textPreview },
        )
    }

    @Test
    fun missingEnglishOpenerRequiresAReportedSpeaker() {
        val rows = listOf("Keep it safe!” said Grace.", "Keep it safe!” she said.").mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        assertEquals(listOf("Keep it safe!”"), units.map { it.textPreview })
    }

    @Test
    fun keepsContractionsAndPossessivesInsideEnglishSingleQuotedSpeech() {
        val paragraphs = listOf(
            "‘Yes, ‘m. I work at Evans’ Hardware,’ said Alice. ‘That’s our shop.’",
            "‘Ask James’ She put down the key to Evans’ Hardware and left.",
            "‘I lent ’em the tools,’ Caleb said.",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        val text = units.map { unit ->
            val range = unit.ranges.single()
            paragraphs[range.paragraphIndex].text.substring(range.start, range.end)
        }

        assertEquals(listOf("‘Yes, ‘m. I work at Evans’ Hardware,’", "‘That’s our shop.’", "‘Ask James’", "‘I lent ’em the tools,’"), text)
    }

    @Test
    fun preservesTheQuotedParaphraseAndFollowingDialogue() {
        val paragraphs = listOf(
            "He raised his eyebrows as if to say, “Do you believe me?” She looked back, clearly indicating “Of course.”",
            "“I do believe you,” she said eventually.",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertNumberedSource(paragraphs, units, 3)
    }


    @Test
    fun ignoresUnrequestedExpressionsWithoutDroppingValidAttribution() {
        for (field in listOf("[]", """[[1,"温柔","sad"]]""")) {
            val reply = BasicStoryboardProtocol.parse("""{"a":[[1,"阿青"]],"e":$field}""", 1)
            assertEquals(listOf(Voice("阿青")), reply.voices)
            assertTrue(reply.expressions.isEmpty())
        }
    }

    @Test
    fun acceptsAnOptionalExpressionObjectAfterTheCompleteAttributionObject() {
        val reply = BasicStoryboardProtocol.parse(
            """{"a":[[1,"小林"],[2,"旁白"]]}
                |{"e":[[1,"温柔","happy"]]}""".trimMargin(),
            unitCount = 2,
            includeExpressions = true,
        )
        assertEquals(listOf(Voice("小林"), Voice(BasicStoryboardProtocol.NARRATOR)), reply.voices)
        assertEquals("温柔", reply.expressions.getValue(1).style)
    }

    @Test
    fun rejectsAnotherAttributionObjectAfterTheFirstObject() {
        val conflicting = runCatching {
            BasicStoryboardProtocol.parse(
                """{"a":[[1,"小林"]]} {"a":[[1,"其他人"]]}""",
                unitCount = 1,
                includeExpressions = true,
            )
        }
        assertTrue(conflicting.isFailure)
    }


    @Test
    fun passesWrittenOrdersAndDialogueToTheModel() {
        val paragraphs = listOf(
            "使者呈牘。公書其後曰：「不必再求。」又當面告曰：「請回去罷。」",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertNumberedSource(paragraphs, units, 2)
    }

    @Test
    fun parsesAlternateThoughtLabelsWithoutDiscardingAnExpressiveReply() {
        val json = """{"a":[[1,"乔宁"],[2,"心事：林航"],[3,"內心:许新"]],"e":[[1,"认真",""]] }"""
        val reply = BasicStoryboardProtocol.parse(json, 3, includeExpressions = true)

        assertEquals(
            listOf(Voice("乔宁"), Voice("林航", thought = true), Voice("许新", thought = true)),
            reply.voices,
        )
        assertEquals("认真", reply.expressions.getValue(1).style)
    }


    @Test
    fun keepsAllSentencesOfAnUnquotedReplyWithASurvivingClosingMark() {
        val paragraphs = listOf(
            ContextParagraph(0, "青禾說道：這是第一件事。第二件事是把門關好。你可記住了？」石頭答道：「記住了。」"),
        )
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(listOf("這是第一件事。第二件事是把門關好。你可記住了？」", "「記住了。」"), units.map { it.textPreview })
    }


    @Test
    fun keepsEnglishSpeechBoundariesAroundLeadingAndIntrawordElisions() {
        val rows = listOf(
            "She was ‘mazingly tired; later Mira said ‘We should leave.’",
            "‘It was your ‘mazingly loud bell,’ said Nora.",
            "‘’Pologies, sir,’ said Nora.",
            "‘Hold your place,’ said Nora, ‘while she checks.’",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        assertEquals(
            listOf("‘We should leave.’", "‘It was your ‘mazingly loud bell,’", "‘’Pologies, sir,’",
                "‘Hold your place,’", "‘while she checks.’"),
            units.map { it.ranges.single().let { range -> rows[range.paragraphIndex].text.substring(range.start, range.end) } },
        )
    }


    @Test
    fun preservesThoughtAndNextSpeechWhenNarrationResumesAfterAnUnclosedThought() {
        val text = "“我不认识他。”她心想，“这次不能贸然进去！于是她把钥匙塞回包里，转身回到了门外。“我是来借书的。”她对管理员说。"
        val units = AiTtsStoryboardHelper.buildCandidateUnits(listOf(ContextParagraph(0, text)), basic = true)
        assertEquals(
            listOf("“我不认识他。”", "“这次不能贸然进去！", "“我是来借书的。”"),
            units.map { unit -> unit.ranges.single().let { text.substring(it.start, it.end) } },
        )
        assertEquals("thought", units[1].roleHint)

        val balanced = text.replace("进去！于是", "进去！”于是")
        val intact = AiTtsStoryboardHelper.buildCandidateUnits(listOf(ContextParagraph(0, balanced)), basic = true)
        assertEquals("“这次不能贸然进去！”", intact[1].ranges.single().let { balanced.substring(it.start, it.end) })
    }


    @Test
    fun keepsCompleteAttributionWithOneFinalUnrequestedNarrator() {
        val valid = """{"a":[[2,"林"],[1,"叶"],[3,"旁白"]],"e":[[2,"急切",""]]}"""
        val reply = BasicStoryboardProtocol.parse(valid, 2, includeExpressions = true)
        assertEquals(listOf("叶", "林"), reply.voices.map { it.speaker })
        assertEquals("急切", reply.expressions.getValue(2).style)
        for (invalid in listOf(
            """{"a":[[1,"叶"],[3,"旁白"]]}""",
            """{"a":[[1,"叶"],[2,"林"],[3,"另一人"]]}""",
            """{"a":[[1,"叶"],[2,"林"],[3,"旁白"],[4,"旁白"]]}""",
            """{"a":[[3,"旁白"],[2,"林"],[1,"叶"]]}""",
        )) {
            assertTrue(runCatching { BasicStoryboardProtocol.parse(invalid, 2) }.isFailure)
        }
    }


    @Test
    fun keepsCorrespondenceAndImaginedWordsInTheInput() {
        val rows = listOf(
            "叔父来信说：“路上平安。”",
            "大家想起以前的日子，仿佛已经看见叔父走过门口，朝院子里大喊：",
            "“我已经回来了！”",
            "我本想喊他：阿伯。",
            "但我见屋里空无一人，便走开了。",
        ).mapIndexed(::ContextParagraph)
        assertNumberedSource(rows, AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true), 3)
    }

    @Test
    fun writtenQuoteContinuesAcrossARepeatedOpeningUntilItsClose() {
        val rows = listOf(
            "周遥提起笔来。",
            "“一别经年，”他接着写下去，“一直盼着见面。",
            "“我今天才回到镇里。到家时已经很晚了。”",
            "周遥把信交给明远，朗读道：“其实大家都在等你。”",
        ).mapIndexed(::ContextParagraph)
        assertNumberedSource(rows, AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true), 4)
    }


    @Test
    fun oralAccountCanResumeWithOnlyTheEstablishedSpeakersName() {
        val story = "客既坐，沈翁曰：「有一事可述。」" +
            "客曰：「請講。」沈翁：「路見商人。商人曰：『要去何處？』" +
            "其詞曰：『明日驕陽。』僕曰：『往東邊。』說畢遂別。」"
        val source = listOf(story).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(source, basic = true)
        assertEquals(listOf("inline_oral_account", "inline_oral_dialogue", "inline_oral_dialogue"),
            units.takeLast(3).map { it.kind })
        assertEquals(listOf("『要去何處？』", "『往東邊。』"), units.takeLast(2).map { it.textPreview })
        val unmatched = listOf(story.replace("沈翁：「路見", "陳翁：「路見")).mapIndexed(::ContextParagraph)
        assertTrue(AiTtsStoryboardHelper.buildCandidateUnits(unmatched, basic = true).none { it.kind == "inline_oral_dialogue" })
    }


    @Test
    fun preservesTheWrittenAndReadAloudReplies() {
        val rows = listOf(
            "令尹上疏曰：「河水尚未退去。」詔曰：「可暫緩耕作。」",
            "翌日，郡吏站在堂上，朗讀詔曰：「按例行之。」",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        assertNumberedSource(rows, units, 3)
    }


    @Test
    fun keepsDocumentsSpeechAndSignedCommentsSeparate() {
        val rows = listOf(
            "吏至京師，上疏曰：「民困於征斂。」",
            "帝親手展卷，朗讀奏疏曰：「願罷是役。」",
            "前淮南司馬李明評曰：「其事有本。」",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        assertNumberedSource(rows, units, 3)
    }


    @Test
    fun connectedThoughtsIncludeTheContinuationAndStopAtAnAction() {
        val text = "林岚坐着，心里暗暗想：赶不上也没什么，明天再送过去。只不过要当面道歉了。又想，索性现在往学校去。不过她说得的确有理：等到天亮，车站才会开门。她抬头看了看表。"
        val rows = listOf(ContextParagraph(0, text))
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        assertEquals(listOf("赶不上也没什么，明天再送过去。只不过要当面道歉了。", "索性现在往学校去。", "等到天亮，车站才会开门。"),
            units.map { unit -> unit.ranges.single().let { text.substring(it.start, it.end) } })
        assertTrue(units.all { it.roleHint == "thought" })
    }


    @Test
    fun anAuthorsWrittenColophonIsStillNarrationAfterAncientDialogue() {
        val rows = listOf("周翁曰：「何求？」曰：「请指教。」周翁曰：「且坐。」",
            "松江吴某敘而歎曰：世事如棋，人当珍重。").mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        assertTrue(units.none { u -> u.ranges.any { it.paragraphIndex == 1 } })
    }


    @Test
    fun classicalDirectSpeechOutsideQuotationMarksKeepsItsOwnSourceRange() {
        val text = "柳生曰：「天下有此事。」季生曰：「是。」柳生曰：「願往。」" +
            "舟人曰：潮水將至，未可出門。若不回舟，吾等必困。柳生知其故，笑而不答。" +
            "書曰：舊時有碑。季生曰：今可還家。"
        val rows = listOf(ContextParagraph(0, text))
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        val spoken = units.filter { it.kind == "unquoted_report_clause" }.map {
            val r = it.ranges.single()
            text.substring(r.start, r.end)
        }
        assertEquals(listOf("潮水將至，未可出門。若不回舟，吾等必困。", "今可還家。"), spoken)
    }


    @Test
    fun givesClassicalSpeechAndCitationsTheSameNumbering() {
        val rows = listOf("两人相逢。魏老曰：「今日何往？」周生答曰：「去河边看一看。」魏老曰：「我亦同行。」",
            "书曰：「某地有山。」主人遂称他为「客卿」，众皆不语。",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows,basic=true)
        assertNumberedSource(rows, units, 5)
    }


    @Test
    fun separatesAnExplicitReplyMisplacedWithinTheSameQuotationMarks() {
        val text = "客人道：“听见了，可能请您通融些。白老板说，如何能通融，你的东西太多，我也不能再让。”正说话间，门开了。"
        val units = AiTtsStoryboardHelper.buildCandidateUnits(listOf(ContextParagraph(0,text)), basic = true)
        assertEquals(listOf("“听见了，可能请您通融些。","如何能通融，你的东西太多，我也不能再让。”"), units.map { it.textPreview })
        val aside = text.replace("正说话间","数年前她回忆道")
        assertEquals(1, AiTtsStoryboardHelper.buildCandidateUnits(listOf(ContextParagraph(0,aside)), basic = true).size)
    }


    @Test
    fun quotationsInTheConfirmedChapterHeadingStayWithNarration() {
        val title = "第二十章 “得意”"
        val rows = listOf(title, "　　“我就来！”").mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true, chapterTitle = title)
        assertEquals(1, units.size)
        assertEquals(TextRange(1, 2, rows[1].text.length), units.single().ranges.single())
        assertEquals(2, AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true, chapterTitle = "另一章").size)
    }


    @Test
    fun cutsADirectQuestionImmediatelyBeforeItsEffectOnTheListeners() {
        val text = "她哭着说刚才在山里看到一团黑影，你们看我这条腿不是还在发抖吗，吓得一屋子人都没敢开口。"
        val units = AiTtsStoryboardHelper.buildCandidateUnits(listOf(ContextParagraph(0,text)), basic = true)
        val r = units.single().ranges.single()
        assertEquals("你们看我这条腿不是还在发抖吗", text.substring(r.start,r.end))
    }


    @Test
    fun aConciliatoryReplyDoesNotGetTreatedAsThinking() {
        val rows = listOf(
            "金掌柜十分生气，常常骂他。伙计只是笑嘻嘻地赔小心道：“我下次会仔细。”",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows,basic=true)
        assertEquals("character", units.single().roleHint)
    }

    @Test
    fun givesExplicitUnquotedCallsAndPoliteSpeechTheirOriginalRanges() {
        val rows = listOf(
            "孩子叫了一声奶奶，然后跑进院子。",
            "小秋大叫一声阿呀，向门口跑去。",
            "母亲见了他，笑说大哥辛苦了。",
            "小秋叫了一声，又没说话。",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows,basic=true)
        assertEquals(
            listOf("奶奶", "阿呀", "大哥辛苦了。"),
            units.map { unit -> unit.ranges.single().let { range ->
                rows[range.paragraphIndex].text.substring(range.start,range.end)
            } },
        )
    }


    @Test
    fun pairedQuestionsBecomeThoughtOnlyAfterAnExplicitPrivateReflection() {
        val rows = listOf(
            "柳伯想着心事。他望向窗外，一直没有开口。交给谁？究竟该不该交？",
            "这件事还有另一个难处。交给谁？究竟该不该交？",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows,basic=true)
        val range = units.single().ranges.single()
        assertEquals("thought",units.single().roleHint)
        assertEquals("交给谁？究竟该不该交？",rows[range.paragraphIndex].text.substring(range.start,range.end))
    }


    @Test
    fun keepsQuotedMannerAndSpokenVerseSeparate() {
        val rows = listOf(
            "她拿着稿纸“漫不经心”地只管往下读，随后大声朗读：“我有一个梦。”",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows,basic=true)
        assertNumberedSource(rows, units, 2)
    }

    @Test
    fun respectsBoundariesOfUnquotedJudgmentAndItsDirectContinuation() {
        val rows = listOf(
            "王兰看了看，暗想此人大约便是来取伞的客人，果然很守时。小陈这时走了进来。",
            "林秋听完，暗想不料此事还有如此缘故，便道：“原来如此。”",
            "林秋暗道：这位先生倒是位识货的人，也是阴差阳错才遇见。眼下既已碰上，必须好好向他请教。",
            "她暗想起从前在河边走过的场面，便道：“我以前也来过。”",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows,basic=true)
        val thoughts = units.filter { it.roleHint == "thought" }.map { unit ->
            val range = unit.ranges.single()
            rows[range.paragraphIndex].text.substring(range.start,range.end)
        }
        assertEquals(
            listOf("此人大约便是来取伞的客人，果然很守时。","不料此事还有如此缘故",
                "这位先生倒是位识货的人，也是阴差阳错才遇见。眼下既已碰上，必须好好向他请教。"),
            thoughts,
        )
    }


    @Test
    fun preservesDashTurnsWithoutInferringNamedParticipants() {
        val rows = listOf(
            "歌声停了，屋里还有两个人。", "——无论如何，苏琳，你相信我吗？",
            "——不。", "她摇摇头说。", "——那我先走。", "他说。", "——晓生！", "她叫了一声，望着他。",
            "——他快要走了，你知道吗？",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        assertTrue(units.any { it.kind == "dash_dialogue" })
        assertNumberedSource(rows, units)
    }


    @Test
    fun preservesOtherAssignmentsWhenTheModelPrefixesNarrationAsAThought() {
        val json = """{"a":[[1,"安宁"],[2,"心聲:旁白"],[3,"方媛"]]}"""
        val reply = BasicStoryboardProtocol.parse(json, 3)
        assertEquals(
            listOf(Voice("安宁"), Voice("默认对白", thought = true), Voice("方媛")),
            reply.voices,
        )
    }

    @Test
    fun supportsFirstPersonThoughtFollowingACommaAndAThirdPersonReport() {
        val text = "一路上他想，她今天真会回来吗？我的信已经寄出了，她会认出是我寄的吗？"
        val units = AiTtsStoryboardHelper.buildCandidateUnits(listOf(ContextParagraph(0, text)), basic = true)
        assertEquals(listOf(text.substring(6)), units.map { it.textPreview })
        assertEquals(listOf("thought"), units.map { it.roleHint })
    }


    @Test
    fun dashDialogueConventionRetainsQuotesInsideSpokenTurns() {
        val text = listOf(
            "街上只剩两个人。", "——你要去‘书馆’吗？", "——自然。", "她轻声说。",
            "——那我一起去。", "他说。", "——……！", "两人都不作声。", "——編者按。",
        )
        val paragraphs = text.mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(listOf("你要去‘书馆’吗？", "自然。", "那我一起去。"), units.map { it.textPreview })
        assertTrue(units.all { it.kind == "dash_dialogue" && it.ranges.single().start == 2 })
    }

    @Test
    fun numberedThoughtStaysSeparateFromTheAudibleLaughThatFollows() {
        val text = "一路上想：别离，哪会这么容易？哈，哈，……不禁一阵干涩的笑声从喉间滚出。"
        val units = AiTtsStoryboardHelper.buildCandidateUnits(listOf(ContextParagraph(0, text)), basic = true)
        assertEquals(listOf("别离，哪会这么容易？", "哈，哈，……"), units.map { it.textPreview })
        assertEquals(listOf("thought", "character"), units.map { it.roleHint })
    }


    @Test
    fun separatesUnquotedSpeechAroundItsReport() {
        val text = "他又说我这次是特意来找你的。药方你先收下，他摇头低声说，我下次再来取。"
        val row = ContextParagraph(0, text)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(listOf(row), basic = true)
        val reports = units.filter { it.kind == "unquoted_report_clause" }.map { unit ->
            val span = unit.ranges.single()
            text.substring(span.start, span.end)
        }
        assertEquals(listOf("我这次是特意来找你的。", "药方你先收下，", "我下次再来取。"), reports)
    }

    @Test
    fun explicitInnerVoiceEndsBeforeTheNextAction() {
        val text = "阿禾心中忽然一动，觉得：那位客人来得恰是时候：随即推开大门，说道：“你来了？”"
        val paragraphs = listOf(ContextParagraph(0, text))
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        val thoughts = units.filter { it.roleHint == "thought" }
            .map { unit -> unit.ranges.joinToString { range -> text.substring(range.start, range.end) } }
        assertEquals(listOf("那位客人来得恰是时候"), thoughts)
        assertEquals("character", units.last().roleHint)
    }


    @Test
    fun paragraphStartingWithAClosingQuoteCanStillContainACompleteTurn() {
        val paragraphs = listOf(
            "　”用左边的门。”①",
            "’请停一下。’",
            "」跟我来。」",
            "』雨停了。』",
            "”开场旁白提到一段“另有其事”的记录。",
        ).mapIndexed { index, line -> ContextParagraph(index, line) }

        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)

        assertEquals(
            listOf("”用左边的门。”", "’请停一下。’", "」跟我来。」", "』雨停了。』", "“另有其事”"),
            units.map { it.textPreview },
        )
        assertEquals(TextRange(0, 1, paragraphs[0].text.lastIndex), units.first().ranges.single())
    }

    @Test
    fun aQuoteKeepsItsSpeakerAcrossParagraphsUntilTheMatchingClosingMark() {
        val paragraphs = listOf(
            "“第一件事是收好行李。",
            "第二件事是带上雨伞。",
            "都记住了吗？”阿宁问。柳青答：“都记住了。”",
        ).mapIndexed { index, line -> ContextParagraph(index, line) }

        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)

        assertEquals(2, units.size)
        assertEquals("“第一件事是收好行李。\n第二件事是带上雨伞。\n都记住了吗？”", units[0].textPreview)
        assertEquals(listOf(0, 1, 2), units[0].ranges.map { it.paragraphIndex })
        assertEquals("“都记住了。”", units[1].textPreview)
        val body = BasicStoryboardProtocol.chapterSource(paragraphs, units).body
        assertTrue(body.contains("都记住了吗？”⟦/1⟧阿宁问。柳青答：⟦2⟧"))
    }

    @Test
    fun anUnclosedQuoteDoesNotConsumeANewTurnOrASceneSeparator() {
        val paragraphs = listOf(
            "“你听见了吗？",
            "“我过去看看。”",
            "“等等我！",
            "……",
            "进门时雨停了。”",
        ).mapIndexed { index, line -> ContextParagraph(index, line) }

        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)

        assertEquals(listOf("“你听见了吗？", "“我过去看看。”", "“等等我！"), units.map { it.textPreview })
        assertTrue(units.all { it.ranges.size == 1 })
    }

    @Test
    fun preservesRepeatedChatAndSpokenReports() {
        val rows = listOf(
            "李明在群里发了一条消息：“天黑再回来。”",
            "阿宁回复道：“明白了。”",
            "小雨：“还有谁？”",
            "李明对着门外说：“天黑再回来。”",
            "阿宁：“我听见了。”",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        assertNumberedSource(rows, units, 5)
    }

    @Test
    fun multiParagraphSpeechKeepsTheNextReplySeparate() {
        val rows = listOf(
            "乔宁叹然道：“我知道这件事。那时候这里还很安静。",
            "当年我还只是个孩子，那地方也没多少人家。",
            "后来雨停了。”乔宁说到这里，许明笑道：“原来如此。”",
        ).mapIndexed(::ContextParagraph)
        val turns = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        assertEquals(2, turns.size)
        assertEquals(listOf(0, 1, 2), turns.first().ranges.map { it.paragraphIndex })
        assertEquals("“原来如此。”", turns[1].textPreview)
    }

    @Test
    fun keepsWrittenRepliesAndRepeatedQuotationsSeparate() {
        val paragraphs = listOf(
            "小林点开论坛，下面已经有不少网友在回帖。",
            "“这是真的吗？”",
            "“不妨试一试。”",
            "小林放下手机，转身对朋友说：",
            "“你看过那个帖子吗？”",
            "正如老师所言“欲速则不达”，急也没有用。",
            "那个被称为“先生”的人一直没有出声。",
            "手机响了，小林看了眼备注的“维修队”，马上挂断。",
            "小林念出了备注：“就是那位李师傅。”",
        ).mapIndexed { index, text -> ContextParagraph(index, text) }
        val units = paragraphs.mapNotNull { (index, text) ->
            val start = text.indexOf('“')
            if (start < 0) null else CandidateUnit(
                kind = "quote", roleHint = "character",
                ranges = listOf(TextRange(index, start, text.indexOf('”', start + 1) + 1)),
            )
        }
        assertNumberedSource(paragraphs, units, 7)
    }


    @Test
    fun thoughtExcerptsKeepOriginalVoiceNumbersAndPlayInTextOrder() {
        val text = "钟响了。怎么还没来？她站起身：“走吧。”天都亮了！"
        val rows = listOf(ContextParagraph(0, text))
        val line = CandidateUnit(unitId = "spoken", ranges = listOf(TextRange(0, text.indexOf('“'), text.indexOf('”') + 1)))
        val source = BasicStoryboardProtocol.chapterSource(rows, listOf(line), numberParagraphs = true)
        val parsed = BasicStoryboardProtocol.parse(
            """{"t":[["阿青","天都亮了！"],["小云","怎么还没来？"]],"a":[[1,"阿青"]],
                "e":[[1,"轻声","sad"]],"p":[["小云","f","u","她"]],"s":[[1,"钟楼下。"]]}""",
            1, includeExpressions = true, sceneParagraphCount = 1, source = source,
        )
        val units = listOf(line) + parsed.thoughtUnits
        val actors = CompactStoryboardAttribution(listOf(BasicStoryboardSource.Actor("阿青", emptyList())))
        val resolved = actors.resolve(parsed)
        assertEquals(listOf(1, 1, 2), resolved.assignments.map { it.roleNumber })
        assertEquals(listOf(false, true, true), resolved.assignments.map { it.isThought })
        assertEquals(listOf("轻声", "", ""), resolved.assignments.map { it.style })
        assertEquals("f", actors.resolveProfiles(parsed, resolved).getValue(2).gender)
        assertEquals(3, units.map { it.unitId }.distinct().size)
        val ordered = AiTtsStoryboardHelper.unitRangesForParagraph(0, units)
        assertEquals(listOf("怎么还没来？", "“走吧。”", "天都亮了！"), ordered.map { (_, r) -> text.substring(r.start, r.end) })
        val layout = CompactStoryboardScenes(rows, units, emptyList(), false)
        val scene = layout.ranges(parsed.scenes, resolved.assignments).single()
        assertEquals(listOf("钟楼下。", "这是角色的心声。", "钟响了。"), layout.context(units[2], scene, "小云", true))
    }

    @Test
    fun takesOnlyUniqueLiteralUnoccupiedThoughtsWithoutGuessingFromContent() {
        val rows = listOf("别走。别走。“到站了。”", "下雨了。", "下雨了。", "他走了。哪有这么巧？").mapIndexed(::ContextParagraph)
        val units = listOf(CandidateUnit(ranges = listOf(TextRange(0, 6, rows.first().text.length))))
        val source = BasicStoryboardProtocol.chapterSource(rows, units)
        val parsed = BasicStoryboardProtocol.parse(
            """{"t":[["甲","别走。"],["甲","下雨了。"],["甲","到站了。"],["甲","哪有这么巧!"],
                ["甲","上章原话"],["甲",4],["旁白","他走了。"],["心声：甲","他走了。"],["甲",""],
                ["甲","哪有这么巧？"],["乙","这么巧"],["乙","哪有这么巧？"],["乙","他走了。"]],"a":[[1,"系统"]]}""",
            1, source = source,
        )
        assertEquals(listOf(Voice("系统"), Voice("甲", true), Voice("乙", true)), parsed.voices)
        assertEquals(listOf("哪有这么巧？", "他走了。"), parsed.thoughtUnits.map { it.textPreview })
    }

    @Test
    fun cannotAttachThoughtsToHiddenPartsOfLongChapters() {
        val rows = listOf("“开门。”", "甲".repeat(2100) + "藏在中间。" + "乙".repeat(2100) + "还看得见。", "门开了。", "整段省略。")
            .mapIndexed(::ContextParagraph)
        val units = listOf(CandidateUnit(ranges = listOf(TextRange(0, 0, 5))))
        val source = BasicStoryboardProtocol.chapterSource(rows, units, numberParagraphs = true)
        assertTrue(source.windowed)
        val parsed = BasicStoryboardProtocol.parse(
            """{"a":[[1,"小七"]],"t":[["小七","藏在中间。"],["小七","整段省略。"],["小七","还看得见。"]]}""",
            1, source = source,
        )
        assertEquals("还看得见。", parsed.thoughtUnits.single().textPreview)
    }

    @Test
    fun damagedThoughtsNeverRepairOrReplaceNumberedDialogue() {
        val rows = listOf(ContextParagraph(0, "好奇怪。“你好。”"))
        val source = BasicStoryboardProtocol.chapterSource(rows, listOf(CandidateUnit(ranges = listOf(TextRange(0, 4, 9)))))
        for (json in listOf(
            """{"t":false,"a":[[1,"林夏"]]}""",
            """{"t":[["林夏","好奇怪。"]],"t":[],"a":[[1,"林夏"]]}""",
            """{"t":[["林夏","好奇怪。"坏字],"a":[[1,"林夏"]]}""",
            """{"a":[[1,"林夏"]],"t":[["林夏","好奇怪。"坏字]}""",
        )) {
            val result = BasicStoryboardProtocol.parse(json, 1, source = source)
            assertEquals(listOf(Voice("林夏")), result.voices)
            assertTrue(result.thoughtUnits.isEmpty())
        }
        for (json in listOf(
            """{"t":[["甲","好奇怪。"]],"a":[]}""",
            """{"t":[["甲","好奇怪。"坏字],"a":[[1,"甲"],[1,"乙"]]}""",
        )) {
            assertTrue(runCatching { BasicStoryboardProtocol.parse(json, 1, source = source) }.isFailure)
        }
    }

    @Test
    fun replyRequiresExactlyOneVoicePerId() {
        val json = """{"a":[[2,"心声：阿宁"],[1,"临时：守门人"],[3,"旁白"]]}"""
        val result = BasicStoryboardProtocol.parse("```json\n$json\n```", 3)

        assertEquals(listOf(Voice("守门人", guest = true), Voice("阿宁", thought = true), Voice("旁白")), result.voices)
        listOf(
            """{"a":[[1,"旁白"],[1,"默认对白"]]}""",
            """{"a":[[1,2],[2,1]]}""",
            """{"a":[[1,"旁白"],[2.5,"阿宁"]]}""",
            """{"a":[[1,"旁白"]]}""",
            """{"a":[["1","旁白"],[2,"默认对白"]]}""",
            """{"a":[[1,"旁白"],[2,"默认对白","多余"]]}""",
            """{"a":[[1,"旁白"],[2,"默认对白"]],"a":[]}""",
        ).forEach { assertTrue(runCatching { BasicStoryboardProtocol.parse(it, 2) }.isFailure) }
    }

    @Test
    fun unsupportedExpressionRowsDoNotChangeAttribution() {
        val json = """{"a":[[1,"林舟"],[2,"旁白"]],"e":[[1,"克制","angry","多余",0.4]]}"""
        val basic = BasicStoryboardProtocol.parse(json, 2, includeExpressions = true)
        assertEquals(listOf("林舟", "旁白"), basic.voices.map { it.speaker })
        assertTrue(basic.expressions.isEmpty())
    }

    @Test
    fun expressionsAreOptionalAndCannotChangeVoiceCoverage() {
        val json = """
            {
              "e":[[2,"严肃",null],[9,"误绑","happy"],[1,"温柔",""],[1,"","sad"],["3","抢错","angry"],[3,null,"SAD"]],
              "a":[[3,"临时：守卫"],[1,"旁白"],[2,"阿宁"]]
            }
        """.trimIndent()
        val reply = BasicStoryboardProtocol.parse(json, 3, includeExpressions = true)

        assertEquals(listOf(Voice("旁白"), Voice("阿宁"), Voice("守卫", guest = true)), reply.voices)
        assertEquals(
            mapOf(2 to BasicStoryboardProtocol.Expression("严肃", ""), 3 to BasicStoryboardProtocol.Expression("", "sad")),
            reply.expressions,
        )
        val withoutExpressions = BasicStoryboardProtocol.parse("""{"a":[[1,"阿宁"]]}""", 1, includeExpressions = true)
        assertTrue(withoutExpressions.expressions.isEmpty())
        val disabled = BasicStoryboardProtocol.parse(json, 3)
        assertEquals(reply.voices, disabled.voices)
        assertTrue(disabled.expressions.isEmpty())
        assertTrue(runCatching {
            BasicStoryboardProtocol.parse("""{"a":[[1,"阿宁"]],"e":[[2,"温柔",""]]}""", 2, includeExpressions = true)
        }.isFailure)
    }

    @Test
    fun malformedExpressionKeepsValidatedVoices() {
        val invalidExpression = """"e":[[1,"温柔" "sad"]]}"""
        val json = """{"a":[[1,"阿宁"]],$invalidExpression"""

        val reply = BasicStoryboardProtocol.parse(json, 1, includeExpressions = true)
        assertEquals(listOf(Voice("阿宁")), reply.voices)
        assertTrue(reply.expressions.isEmpty())

        val missingVoice = """{"a":[[1,"阿宁"]],$invalidExpression"""
        assertTrue(runCatching {
            BasicStoryboardProtocol.parse(missingVoice, 2, includeExpressions = true)
        }.isFailure)
    }

    @Test
    fun surplusExpressionBracketKeepsCompleteVoices() {
        val json = """{"a":[[1,"阿宁"],[2,"旁白"]],"e":[[1,"严肃",""],"",""]]}"""
        val reply = BasicStoryboardProtocol.parse(json, 2, includeExpressions = true)

        assertEquals(listOf(Voice("阿宁"), Voice("旁白")), reply.voices)
        assertTrue(reply.expressions.isEmpty())
        val disabled = BasicStoryboardProtocol.parse(json, 2)
        assertEquals(reply.voices, disabled.voices)
        assertTrue(disabled.expressions.isEmpty())
        assertTrue(runCatching {
            BasicStoryboardProtocol.parse(json, 3, includeExpressions = true)
        }.isFailure)
        assertTrue(runCatching {
            val duplicate = """{"a":[[1,"阿宁"]],"e":[],"a":[]}"""
            BasicStoryboardProtocol.parse(duplicate, 1, includeExpressions = true)
        }.isFailure)
        assertTrue(runCatching {
            val extra = """{"a":[[1,"阿宁"]],"e":[],"extra":42}"""
            BasicStoryboardProtocol.parse(extra, 1, includeExpressions = true)
        }.isFailure)
        assertTrue(runCatching {
            val surplusAfterVoices = """{"e":[],"a":[[1,"阿宁"]]]}"""
            BasicStoryboardProtocol.parse(surplusAfterVoices, 1, includeExpressions = true)
        }.isFailure)
    }


    @Test
    fun retainsPastSpeechAsNumberedText() {
        val paragraphs = listOf(
            "他们反复想起店主说的“来不及了”的四个字，谁也没有作声。",
            "店主推门出来，说道：“来得及。”",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertNumberedSource(paragraphs, units, 2)
    }

    @Test
    fun preservesKnocksAndTheNextTurn() {
        val paragraphs = listOf(
            "外面有人突然连拍了几下门。",
            "“咚，咚咚，咚！”",
            "院子里没人答话。",
            "窗外的女人喊道：“喂！”",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertNumberedSource(paragraphs, units, 2)
    }


    @Test
    fun keepsQuotedMannerSeparateFromDialogue() {
        val paragraphs = listOf(
            "唐凝格外“热情”地回应了，转身就走。",
            "唐凝说：“我很满意。”",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertNumberedSource(paragraphs, units, 2)
    }


    @Test
    fun supplementalUnquotedThoughtRequiresDirectSelfReference() {
        val paragraphs = listOf(
            "可是何琴想为什么我还这样害怕，明明事情都过去了。她靠着墙坐下。",
            "他想我应该已经到家了，转身离开了。",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(listOf("为什么我还这样害怕，明明事情都过去了。"), units.map { it.textPreview })
        assertEquals(listOf("thought"), units.map { it.roleHint })
    }

    @Test
    fun spokenSelfConsolationEndsBeforeTheSpeechAttribution() {
        val paragraphs = listOf(
            "老许只得自己安慰自己：这回总算能回家了，说时盼妻子也听见这话。",
            "她自己安慰自己：再睡一会，梦里就能忘记一切。",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(listOf("这回总算能回家了"), units.map { it.textPreview })
        assertEquals(listOf("character"), units.map { it.roleHint })
    }

    @Test
    fun explicitlyFramedThoughtKeepsItsWholeRangeAndSkipsItsInnerColon() {
        val paragraphs = listOf(
            "片刻后，我独坐在窗前，想，这下就难说了：那扇门也许还有人看着。我回过神来，又端起水杯。",
            "我站起来，想着是不是该回去了，把椅子收好。",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(listOf("这下就难说了：那扇门也许还有人看着。"), units.map { it.textPreview })
        assertEquals(listOf("thought"), units.map { it.roleHint })
    }


    @Test
    fun brokenQuoteCloseStopsAtAnExplicitReturnToNarrative() {
        val rows = listOf(
            "李芳道：“不过是一场小雨。口虽如此说，她却皱了皱眉。郑名看着窗外，低低念道：“寒风吹过小亭来。”",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        assertEquals(listOf("“不过是一场小雨。", "“寒风吹过小亭来。”"), units.map { it.textPreview })
    }

    @Test
    fun inlineAndAcrossParagraphQuotationsPreserveTheirOriginalRanges() {
        val rows = listOf(
            "何青道：“听到“白鹭”二字，就记下。”随后又念道：“",
            "秋雨下江南。",
            "另有‘几杵钟声’一句，合在一起听。”王九答道：“好。”",
            "孙钰把他一把拉开道：你放下就是了！”",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        assertEquals(listOf("“听到“白鹭”二字，就记下。”", "“\n秋雨下江南。\n另有‘几杵钟声’一句，合在一起听。”",
            "“好。”", "你放下就是了！”"), units.map { it.textPreview })
    }


    @Test
    fun sourceMarksCannotCollideWithLiteralMarks() {
        val paragraphs = listOf(ContextParagraph(0, "墙上的符号⟦2⟧旁写着：“闲人免进”"))
        val start = paragraphs.single().text.indexOf('“')
        val unit = CandidateUnit(ranges = listOf(TextRange(0, start, paragraphs.single().text.length)), roleHint = "narrator")

        val source = BasicStoryboardProtocol.chapterSource(paragraphs, listOf(unit))

        assertFalse(source.windowed)
        assertEquals("墙上的符号〔2〕旁写着：⟦1⟧“闲人免进”⟦/1⟧", source.body)
        assertTrue(paragraphs.single().text.contains("⟦2⟧"))
    }


    @Test
    fun onlyPerformedVerseAndDirectInnerSpeechGetUnquotedRanges() {
        val paragraphs = listOf(
            "提灯的人吟道：",
            "　落叶随风去，行客踏霜来。",
            "月影沉清水，烟云掩旧台。",
            "吟罢，他把纸收入袖中。",
            "扇面上写着：",
            "雁落平湖静，灯摇小径深。",
            "秋凉吹不散，谁解此时心。",
            "看见门梁塌了，阿宁心中暗暗后怕，幸好没从正门走。旁边还有一扇窗。",
        ).mapIndexed(::ContextParagraph)

        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)

        assertEquals(
            listOf("落叶随风去，行客踏霜来。", "月影沉清水，烟云掩旧台。", "幸好没从正门走。"),
            units.map { it.textPreview },
        )
        assertEquals(listOf(1, 2, 7), units.map { it.ranges.single().paragraphIndex })
        assertEquals(listOf("character", "character", "thought"), units.map { it.roleHint })
    }


    @Test
    fun speechWithAnEditorialAsideKeepsBothSpokenRanges() {
        val note = "（這是碼頭上常見的工具，通常掛在牆邊）"
        val paragraph = "老人說：我們把船拖上岸時會用那把長鉤$note，搬完東西記得還回來。"
        val paragraphs = listOf(ContextParagraph(0, paragraph))
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        val slices = AiTtsStoryboardHelper.unitRangesForParagraph(0, units)

        assertEquals(2, slices.size)
        assertEquals(slices[0].first.unitId, slices[1].first.unitId)
        assertEquals(note, paragraph.substring(slices[0].second.end, slices[1].second.start))
        assertEquals(paragraph.length, slices[1].second.end)
    }


    @Test
    fun anUnclosedRecitalOwnsTheNestedQuotationBeforeTheNextTurn() {
        val paragraphs = listOf(
            "顾妍打开书说：“我来念给你听：",
            "秦师曰：‘先在纸上写好姓名。’那弟子答：‘我进门前已经写好了。’",
            "“今天讲到这里。”",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)

        assertEquals(listOf(listOf(0, 1), listOf(2)), units.map { unit -> unit.ranges.map { it.paragraphIndex } })
    }

    @Test
    fun inlineQuoteStaysInsideItsTurnWithoutConsumingTheNextSpeaker() {
        val first = "“今天是“长街灯会”，大家早些收工。”"
        val second = "「你说的是『明天』吗？」"
        val third = "“对，明天。”"
        val line = "${first}江宁问：${second}苏叶答：$third"
        val units = AiTtsStoryboardHelper.buildCandidateUnits(listOf(ContextParagraph(0, line)), basic = true)

        assertEquals(listOf(first, second, third), units.map { it.textPreview })
        assertEquals(first, units.first().ranges.single().let { line.substring(it.start, it.end) })
    }


    @Test
    fun redundantGuestPrefixOnAnAnonymousVoiceDoesNotInvalidateOtherAssignments() {
        val json = """{"a":[[1,"林今"],[2,"临时：女声"],[3,"临时：默认对白"],[4,"心声：临时：男声"],[5,"临时：侍者"]]}"""
        val voices = BasicStoryboardProtocol.parse(json, 5).voices

        assertEquals(listOf(Voice("林今"), Voice("女声"), Voice("默认对白"), Voice("男声", thought = true),
            Voice("侍者", guest = true)), voices)
        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            BasicStoryboardProtocol.parse("""{"a":[[1,"临时：旁白"]]}""", 1)
        }
    }


    @Test
    fun previousChapterTailHasBoundedSizeAndPreservesOrder() {
        val paragraphs = (1..9).map { "原文$it" }
        assertEquals(paragraphs.takeLast(7), BasicStoryboardProtocol.previousTail(paragraphs).lines())
        assertEquals("", BasicStoryboardProtocol.previousTail(listOf("甲".repeat(501))))
    }


    @Test
    fun missingClosingQuoteKeepsTheTwoExplicitReportersSeparate() {
        val text = "周远道：“谁到了？何玲道：“是我，刚到门口。”"
        val segments = AiTtsStoryboardHelper.buildCandidateUnits(listOf(ContextParagraph(0, text)), basic = true)
        assertEquals(listOf("“谁到了？", "“是我，刚到门口。”"), segments.map { it.textPreview })
    }

    @Test
    fun keepsMentalWordsAndSensationsInSourceOrder() {
        val paragraphs = listOf(
            "但不管什么说法，“合家”两个字都在他们心中萦绕。",
            "此时有一种“光阴流逝”的感受。",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertNumberedSource(paragraphs, units, 2)
    }


    @Test
    fun directUnquotedThoughtIncludesItsContinuationAndStopsAtTheNextAction() {
        val paragraphs = listOf(
            "林静心里疑惑，这个人怎么知道我家住在哪里？我还没见过他呢。于是，她拿起外套走出门去。",
            "林静想着有了，明早我先去人多的地方，再坐车去车站。主意想定了，便去翻地图。",
            "林静又心里想着幸而他们没有问我来意。因此，只将东西从桌边移开。",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(listOf(
            "这个人怎么知道我家住在哪里？我还没见过他呢。",
            "明早我先去人多的地方，再坐车去车站。",
            "幸而他们没有问我来意。",
        ), units.map { it.textPreview })
        assertEquals(List(3) { "thought" }, units.map { it.roleHint })
    }

    @Test
    fun unquotedThirdPersonReportsAboutWhatSomeoneThinksStayInNarration() {
        val paragraphs = listOf(
            "他心里想着明天还需要去城里送一封信。",
            "大家觉得今天太累，于是回了房间。",
            "他又心想天气很冷，秦先生应该愿意休息一会。",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertTrue(units.isEmpty())
    }

    @Test
    fun aThoughtDoesNotReadTheNarratedActionThatFollowsIt() {
        val paragraphs = listOf(
            "他心想，我明天得把路找清楚。他一边这么想着，一边去找人指路。",
            "她心想糟了，明早怎么起来呢？再也不敢读了，便关了灯。",
            "她心想他很为难。为什么又让我当面问他呢？想到这里，她便放下了这件事。",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(listOf(
            "我明天得把路找清楚。",
            "糟了，明早怎么起来呢？",
            "他很为难。为什么又让我当面问他呢？",
        ), units.map { it.textPreview })
    }


    @Test
    fun keepsBothNamesOfAnObjectInContext() {
        val text = "阿英从匣里取出一物，名曰：“四海瓶”，又名“聚水坛”，在窗口迎风一展。"
        val ps = listOf(ContextParagraph(0,text))
        val units = AiTtsStoryboardHelper.buildCandidateUnits(ps, basic = true)
        assertNumberedSource(ps, units, 2)
    }


    @Test
    fun fullWidthEnvelopeSeparatorsLeaveSpeakerTextIntact() {
        val json = """｛"a"：［［1，"临时：甲，乙"］］，"e"：［］｝"""
        val parsed = BasicStoryboardProtocol.parse(json, unitCount = 1, includeExpressions = true)
        assertEquals(listOf(Voice("甲，乙", guest = true)), parsed.voices)
    }
    @Test
    fun aClosingMarkCanOpenAudibleSpeechAfterAnExplicitReport() {
        val body = "几个人看了看他，便问”这里还有空位吗？”老张答道：“没有了。”"
        val paragraph = ContextParagraph(0, body)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(listOf(paragraph), basic = true)
        val ranges = units.map { it.ranges.single() }
        assertEquals(listOf("”这里还有空位吗？”", "“没有了。”"), ranges.map { body.substring(it.start, it.end) })

        val mention = ContextParagraph(0, "那篇文章里只提过”旧书”两个字，从没人读出声。")
        assertTrue(AiTtsStoryboardHelper.buildCandidateUnits(listOf(mention), basic = true).isEmpty())
    }


    @Test
    fun keepsThoughtTransitionsWithoutSupplyingTheAnswer() {
        val rows = listOf(
            "许林想了想：“我得先看看。”许林想了想，说：“你稍等。”",
            "许林心中盘算道：“这样不妥。”想了许久，又想起说：“先把钥匙找到。”",
            "许林“呼”的一声吹灭了灯芯，随后说道：“走吧。”",
        )
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows.mapIndexed(::ContextParagraph), true)
        assertNumberedSource(rows.mapIndexed(::ContextParagraph), units, 6)
    }

    @Test
    fun restoresReopenedMultiParagraphSpeechWithQuotedWords() {
        val paragraphs = listOf(
            "溫先生開始講往事。",
            "『那時我是個新來的，看見『行商』就以為是外地人。",
            "『後來我讀了那張回執，才知道自己想錯了。』",
            "『如今客人已經走了。』",
            "『看來他還沒有回來。』",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(listOf(2, 1, 1), units.map { it.ranges.size })
        assertEquals(listOf(1, 2), units.first().ranges.map { it.paragraphIndex })
    }


    @Test
    fun keepsTheWholeFirstPersonThoughtUntilAnExplicitReturnToNarration() {
        val thought = "母亲向来只跟我说实话，哪有这等事！不如我再上楼问问。"
        val line = "我想起姐姐刚才的话，心中十分疑惑，" + thought + "想罢了，转身走了出去。"
        val units = AiTtsStoryboardHelper.buildCandidateUnits(listOf(ContextParagraph(0, line)), basic = true)
        assertEquals(thought, units.single().textPreview)
        assertEquals("thought", units.single().roleHint)
    }


    @Test
    fun keepsInnerLabelsInsideTheSameSpokenRangeAfterQuoteStyleConversion() {
        val first = "“先让他去“资料室”吧，再看看“登记簿”里面怎么写的。”"
        val second = "““等候”跟“拒绝”怎么会一样呢？”"
        val third = "“我这就去。”"
        val paragraphs = listOf("林岚说：" + first, "王成问：" + second + "林岚答：" + third).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(listOf(first, second, third), units.map { it.textPreview })
    }

    @Test
    fun doesNotSwallowTheNextSpeakerWhenAnOuterQuotationIsMissingItsClose() {
        val line = "林岚说道：“外面还有人呢。王成又问道：“你看清楚了吗？”"
        val units = AiTtsStoryboardHelper.buildCandidateUnits(listOf(ContextParagraph(0, line)), basic = true)
        assertEquals(listOf("“外面还有人呢。", "“你看清楚了吗？”"), units.map { it.textPreview })
    }


    @Test
    fun traditionalVoiceMarkersPreserveAllAssignmentsAndNames() {
        val json = """{"a":[[1,"臨時：羅阿姨"],[2,"心聲:臨時：阿鳳"],[3,"默認對白"],[4,"男聲"],[5,"女聲"],[6,"旁白"]]}"""
        assertEquals(
            listOf(Voice("羅阿姨", guest = true), Voice("阿鳳", thought = true, guest = true),
                Voice("默认对白"), Voice("男声"), Voice("女声"), Voice("旁白")),
            BasicStoryboardProtocol.parse(json, 6).voices,
        )
        val unknownPrefix = """{"a":[[1,"角色：羅阿姨"]]}"""
        assertTrue(runCatching { BasicStoryboardProtocol.parse(unknownPrefix, 1) }.isFailure)
    }


    @Test
    fun stopsAnOpenThoughtAtTheFollowingExplicitThoughtReport() {
        val text = "“果真是我看错了吗？……在回家的路上，他默默地想，手里攥着车票。"
        val units = AiTtsStoryboardHelper.buildCandidateUnits(
            listOf(AiTtsStoryboardHelper.ContextParagraph(0, text)), basic = true,
        )
        assertEquals("“果真是我看错了吗？……", units.single().textPreview)
        assertEquals("thought", units.single().roleHint)
    }


    @Test
    fun preservesWrittenVerseFollowingACitation() {
        val paragraphs = listOf(
            "宋临问道：「这句话怎么讲？」古诗曰：",
            "山头岂有三更月，人在途中盼早归。",
            "莫把旁人当过客，也须留个避风处。",
            "宋临曰：「明白了。」",
        ).mapIndexed { index, text -> AiTtsStoryboardHelper.ContextParagraph(index, text) }
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(listOf(0, 3), units.map { it.ranges.single().paragraphIndex })
    }


    @Test
    fun keepsAllSungLinesAndAnEllipsisOnlyClosingLine() {
        val paragraphs = listOf(
            "小莲轻轻地哼着：",
            "“燕子回来了。",
            "屋檐下有个旧窝。",
            "…… ”",
            "她停下来喝了一口水。",
        ).mapIndexed { index, text -> AiTtsStoryboardHelper.ContextParagraph(index, text) }
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(1, units.size)
        assertEquals(listOf(1, 2, 3), units.single().ranges.map { it.paragraphIndex })
        val ordinary = paragraphs.toMutableList()
        ordinary[0] = AiTtsStoryboardHelper.ContextParagraph(0, "这本书印得有些糊。")
        assertEquals(listOf(1), AiTtsStoryboardHelper.buildCandidateUnits(ordinary, basic = true).single().ranges.map { it.paragraphIndex })
    }


    @Test
    fun keepsAnEmbeddedTermAndTheWordsAfterItWithTheirSpeaker() {
        val paragraphs = listOf(
            "先生说道：「这就是所谓「以柔克刚」之意。弟子闻言，又问道：「我们怎么用？」",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(
            listOf("「这就是所谓「以柔克刚」之意。", "「我们怎么用？」"),
            units.map { it.textPreview },
        )
    }


    @Test
    fun keepsEditorialAsidesOutOfTheActorsVoice() {
        val paragraphs = listOf(
            "许兰说道：「我去东台〈（东台，俗作「北臺」，非「西臺」。）〉一趟。」",
            "她收好药〈（「藥」一作「草」。）〉，又添了灯油。",
            "季遥说道：「别急（低声），马上回来。」",
        ).mapIndexed(::ContextParagraph)

        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(listOf("「我去东台\n一趟。」", "「别急（低声），马上回来。」"), units.map { it.textPreview })
        val note = paragraphs.first().text
        assertEquals(
            listOf(note.indexOf('「') to note.indexOf('〈'), note.indexOf('〉') + 1 to note.length),
            units.first().ranges.map { it.start to it.end },
        )
    }


    @Test
    fun preservesAnOuterQuoteSupportedByItsCloseOrPriorIntroduction() {
        val row = "「乔氏听见有人叩门，立刻出去察看。前堂收着四张椅子，丫鬟刚把灯点好。徐元道：「人到了。」乔氏答道：「我去看。」"
        val alternatives = listOf(listOf(row + "」"), listOf("徐叔缓缓说道：", row))
        for (rows in alternatives) {
            val paragraphs = rows.mapIndexed(::ContextParagraph)
            val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
            assertTrue(units.any { it.ranges.first().let { range -> range.paragraphIndex == rows.lastIndex && range.start == 0 } })
        }
    }


    @Test
    fun readsAsciiSingleDelimitedSpeechWithoutTouchingApostrophesOrOffsets() {
        val lines = listOf(
            "Alice and David waited with the other girls' coach by the bridge.",
            "'Are the girls' tickets in your bag?' asked Alice. 'Don't forget mine.'",
            "'I heard him shout \"Wait until I've counted!\",' said David, 'but then he left.'",
            "The girls' coach heard Mr. 'Iggins on the road but couldn't see him.",
            "'Now I've got 'em right where I want 'em,' said Alice.",
            "'Twas the strangest thing we'd ever seen,' David said quietly.",
            "Alice cried, 'come over here!' when she found the bags.",
        )
        val expected = listOf(
            1 to "'Are the girls' tickets in your bag?'", 1 to "'Don't forget mine.'",
            2 to "'I heard him shout \"Wait until I've counted!\",'", 2 to "'but then he left.'",
            4 to "'Now I've got 'em right where I want 'em,'",
            5 to "'Twas the strangest thing we'd ever seen,'", 6 to "'come over here!'",
        )
        val units = AiTtsStoryboardHelper.buildCandidateUnits(lines.mapIndexed(::ContextParagraph), basic = true)
        assertEquals(expected, units.map { unit -> with(unit.ranges.single()) {
            assertEquals(unit.textPreview, lines[paragraphIndex].substring(start, end))
            paragraphIndex to unit.textPreview
        } })
    }


    @Test
    fun asciiDialectApostropheStaysInsideItsDialogueRange() {
        val paragraphs = listOf(
            "Ellis took the long path across the field, through the open gate and down past the hedge where the children had been waiting.",
            "'Yus, I'm comin',' Ellis replied. 'Wait by the gate.'",
            "Nobody else was in sight, and he took another look toward the house before stepping back into the rain.",
            "They said that the others would have been waiting there, and they had heard the door on the other side of the house.",
        ).mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(paragraphs, basic = true)
        assertEquals(listOf("'Yus, I'm comin','", "'Wait by the gate.'"), units.map { it.textPreview })
    }


}
