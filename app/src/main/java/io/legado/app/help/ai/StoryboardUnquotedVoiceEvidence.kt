package io.legado.app.help.ai

import io.legado.app.help.ai.AiTtsStoryboardHelper.TextRange

/** Finds audible text left outside quotation marks, using paragraph and reporting boundaries. */
internal object StoryboardUnquotedVoiceEvidence {
    fun unquotedReportClauses(text: String, occupied: List<TextRange>): List<IntRange> {
        if (text.none { it in "说說问問答道叫喊嚷呼" }) return emptyList()
        return buildList {
            fun offer(start: Int, end: Int, minimumLength: Int = 3) {
                if (end - start !in minimumLength..148 || any { start <= it.last && it.first < end } ||
                    occupied.any { it.start < end && start < it.end } ||
                    text.getOrNull(end)?.let { it in "”’」』" } == true
                ) return
                val phrase = text.substring(start, end)
                if (phrase.any { it in openQuotes || it in "”’」』" } ||
                    newReportInsideClause.containsMatchIn(phrase)
                ) return
                add(start until end)
            }
            for (formula in directSpokenFormulas) {
                for (report in formula.findAll(text)) {
                    val words = report.groups[1]!!.range
                    offer(words.first, words.last + 1, minimumLength = 2)
                }
            }
            for (report in introducesUnquotedWords.findAll(text)) {
                val start = report.range.last + 1
                val end = sentenceEnd.find(text, start)?.range?.last?.plus(1) ?: continue
                if (text.substring(start, end).let { it.startsWith('我') && it.any { c -> c == '你' || c == '您' } }) {
                    offer(start, end)
                }
            }
            for (report in inflectedDirectQuestion.findAll(text)) {
                val start = report.groups[1]?.range ?: continue
                offer(start.first, start.last + 1)
            }
            for (report in unquotedSpeechAside.findAll(text)) {
                val cue = report.range.first
                if (occupied.any { it.start <= cue && cue < it.end }) continue
                val afterCue = text.substring(report.range.last + 1).trimStart(' ', '\t', '，', ',', '：', ':')
                if (afterCue.isEmpty() && text.trimEnd().lastOrNull() in listOf('：', ':') ||
                    afterCue.firstOrNull()?.let { it in openQuotes || it in "”’」』" } == true
                ) continue
                val previousSentence = sentenceEnd.findAll(text.take(cue)).lastOrNull()?.range?.last?.plus(1) ?: 0
                val front = text.substring(previousSentence, cue)
                if (front.any { it in "我你您" } || independentJudgment.matches(front.trim())) {
                    offer(previousSentence, cue + 1)
                }
                if (text.getOrNull(report.range.last + 1) !in listOf(',', '，', ':', '：')) continue
                val start = report.range.last + 2
                val end = sentenceEnd.find(text, start)?.range?.last?.plus(1) ?: continue
                val right = text.substring(start, end)
                if (right.firstOrNull() in listOf('我', '你', '您', '咱', '请', '請', '别', '別') ||
                    front.length in 3..40 && (rightRepeatsTopic(front, right) || right.startsWith("就是"))
                ) offer(start, end)
            }
        }
    }

    private fun rightRepeatsTopic(front: String, right: String): Boolean =
        front.length >= 4 && front.take(2) == right.take(2) && front.any { it in "我你您" }

    private val directSpokenFormulas = listOf(
        // An overt utterance followed by its literal words.
        Regex("""(?:狂呼|[惊驚]呼|高喊)((?:白日|[当當]真|活)?[见見]鬼|[着著]火(?:了)?|有鬼|抓[贼賊]|救命|冤枉)(?=[，,。！？!?])"""),
        Regex("""(?:叫|喊|嚷)(?:了)?一[声聲][：:]?(阿[呀哟喲]|哎[呀哟喲]|老[爷爺]|太太|[爷爺][爷爺]|奶奶|大[哥姐]|[救饶饒]命|住手)(?=[，,。！？!?])"""),
        Regex("""(?:便|就|遂|才|又)道(不妨|莫急|且慢|慢[着著]|放心|[别別]急|不必)[，,](?=(?:遂|[随隨]即|立刻|便|一[边邊]))"""),
        Regex("""[口嘴][裏裡里内內中](?:便|忙|[随隨]即)?(?:嚷|喊|叫)[着著][：:]?([\p{sc=Han}]{2,6}(?:[请請]|快)[^。！？!?，,“”「」]{1,16})(?=[，,。！？!?])"""),
        Regex("""(?:笑|朗[声聲]|低[声聲]|柔[声聲])[说說道]([\p{sc=Han}]{2,8}(?:辛苦|受累|[劳勞]苦)了[。！？!?])"""),
        Regex("""(?:[又亦也便就][说說道]|[说說]道)([宁寧]可[^。！？!?，,]{2,15}[，,]不(?:可|愿|願|肯)[^。！？!?，,]{2,15})(?=[，,。！？!?])"""),
        Regex("""[说說道][，,]([^。！？!?“”「」『』"]{8,85}[。！？!?])(?=[说說][着著][，,])"""),
        Regex("""[说說][^。！？!?“”「」"]{6,80}[，,](你[们們]?(?:看|瞧|[听聽])[^。！？!?，,“”「」:：]{2,25}[吗嗎么麼呢])""" +
            """(?=[，,](?:[吓嚇]|[众眾]人[纷紛]|[在]?[场場]的[众眾]人))"""),
    )

    private val introducesUnquotedWords = Regex(
        """(?:^|[。！？!?，,；;])\s*[我他她](?:又|接[着著]|笑[着著]|低[声聲]|高[声聲])?[说說答](?:道)?[，,：:]?(?=我)""",
    )

    private val inflectedDirectQuestion = Regex(
        """[问問](?:道|了句)?[，,：:]?([\p{sc=Han}]{2,12}(?:了不|了[嗎吗麼么]|得[了着著][不嗎吗])(?:[，,！？!?。]))""",
    )

    private val unquotedSpeechAside = Regex(
        """[，,](?:(?:[一兩两](?:位|名|个|個)|那[位个個])[\p{sc=Han}]{1,6}|(?:[我他她]|[\p{sc=Han}]{2,5}?))""" +
            """(?:(?:[仰抬低][头頭]|[笑哭][着著]|[低高輕轻][声聲]|[点點][头頭]|回[头頭]|又|接[着著]){0,3})""" +
            """[说說问問答](?:道)?(?=[，,：:。！？!?]|$)""",
    )

    private val independentJudgment = Regex("""[\p{sc=Han}]{1,12}(?:总[要得该]|總[要得該]|当然|當然|何必)[\p{sc=Han}]{1,14}""")

    private val newReportInsideClause = Regex("""(?:听[见見说說]|聽[見说說]|[转轉]告|[说說](?:到|起|明)|以[为為]|[认認][为為])""")

    private const val rulerTitle = "(?:天子|[国國]王|[国國]主|皇[帝上]|太后|[圣聖]上|君王|女王|[摄攝]政王)"

    private val publiclyAnnouncesOrder = Regex(
        """^($rulerTitle)[^：:。！？!?]{0,25}(?:[颁頒告宣][布讀读]?|[传傳][下宣讀读]?)(?:[圣聖御]旨|命令|[军軍]令)(?:[说說]道|道|曰)[：:]$""",
    )

    private val decreeHeardByAudience = Regex(
        """^(?:[圣聖御]旨|旨意|命令|[军軍]令)(?:一[宣布下出]|[传傳][毕畢完下]|已[毕畢宣]|[宣布][毕畢完]|宣布[后後])[，,。！？!?]""",
    )

    private val rulerFirstPerson = Regex("""(?:^|[。，！？!?,])\s*(?:朕|寡人|孤(?:家|王)?|本王)(?=[\p{sc=Han}])""")

    private val speechEndPunctuation = setOf('。','！','？','.','!','?')

    fun isAnnouncedOrder(previous: String, utterance: String, following: String): Boolean {
        if (utterance.length !in 15..700 || utterance.last() !in speechEndPunctuation ||
            utterance.any { it in openQuotes } || !rulerFirstPerson.containsMatchIn(utterance) ||
            !decreeHeardByAudience.containsMatchIn(following.trimStart().take(75))
        ) return false
        val report = previous.trimEnd().substringAfterLast('。').trimStart()
        return publiclyAnnouncesOrder.matches(report)
    }

    fun translationStartsAfter(text: String, start: Int, end: Int): Int? {
        val aside = translatorAside.find(text, start) ?: return null
        if (aside.range.first >= end) return null
        val original = text.substring(start, aside.range.first).trimEnd(' ', '　', ',', '，')
        if (!isForeignPhrase(original)) return null
        return start + original.length
    }

    private enum class Script { LATIN, CYRILLIC, GREEK, ARABIC, HANGUL, KANA, DEVANAGARI }

    private fun isForeignPhrase(text: String): Boolean {
        var letters = 0
        var dominant: Script? = null
        for (ch in text) {
            if (!ch.isLetter()) continue
            val script = when (ch) {
                in 'A'..'z', in '\u00c0'..'\u024f', in '\u1e00'..'\u1eff' -> Script.LATIN
                in '\u0400'..'\u052f' -> Script.CYRILLIC
                in '\u0370'..'\u03ff', in '\u1f00'..'\u1fff' -> Script.GREEK
                in '\u0600'..'\u06ff' -> Script.ARABIC
                in '\u1100'..'\u11ff', in '\uac00'..'\ud7af' -> Script.HANGUL
                in '\u3040'..'\u30ff' -> Script.KANA
                in '\u0900'..'\u097f' -> Script.DEVANAGARI
                else -> return false
            }
            if (dominant != null && dominant != script) return false
            dominant = script
            letters++
        }
        return letters >= 2
    }

    private val sentenceEnd = Regex("[。！？!?]")

    private const val openQuotes = "“‘「『\""

    private val translatorAside = Regex("""[（(](?:意[为為]|意思是|[译譯][为為作文]|中文是|也就是[说說])""")
}
