package io.legado.app.help.ai

import io.legado.app.help.ai.AiTtsStoryboardHelper.CandidateUnit
import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.AiTtsStoryboardHelper.TextRange

/** Selects source ranges for the model. Assigning speakers is left to its reply. */
internal object BasicStoryboardSource {
    data class Actor(val name: String, val aliases: List<String>)

    data class SupplementalUnit(val ranges: List<TextRange>, val kind: String, val roleHint: String)

    internal data class InlineOralAccount(val end: Int, val quotedTurns: List<IntRange>)

    private val retellsStoryOutLoud = Regex("""(?:[说說问問答]道|[讲講述叙敘]道|[说說讲講]|曰|(?<!知)道)[：:]\s*$""")

    private val oralStoryOpening = Regex(
        """(?:我|吾|予|余)(?:(?:昨(?:天|夜|晚)|方才|那(?:天|夜|晚)|刚才|剛才|昔[时時]|曾(?:经經)?))?""" +
            """(?:[梦夢](?:[见見到]|逢|遇)|[记記]得那(?:天|夜|晚)|[亲親]眼[见見]|[亲親][耳]听[见見])""",
    )

    private val spokenTurnWithinAccount = Regex(
        """(?:[说說问問答][道曰]|道|曰|[说說问問]|[对對]答|[回答应應][了道]?|叫道|喊道)[：:]\s*$""",
    )

    private val resumesOralAccount = Regex(
        """(?:^|[。；，！？,;!?」”])\s*([\p{sc=Han}]{2,10}?)(?:[说說讲講]|[说說讲講问問]道|曰)[：:]\s*""" +
            """[「“][^「」“”]{0,90}[」”]\s*[。；;]?\s*[\p{sc=Han}]{1,10}?(?:[说說答问問](?:道)?|曰)[：:]\s*""" +
            """[「“](?:願備聽|愿备听|[願愿][聽听]|[請请][講讲说說]|[願愿][聞闻]其[詳详]|洗耳恭[聽听]|[說说][來来][聽听][聽听])""" +
            """[。！!？?，,\s]*[」”]\s*[。；;]?\s*\1[：:]\s*$""",
    )

    internal fun inlineOralAccount(text: String, opening: Int): InlineOralAccount? {
        val cue = text.substring((opening - 34).coerceAtLeast(0), opening)
        val explicitlySpoken = retellsStoryOutLoud.containsMatchIn(cue)
        if (!explicitlySpoken) {
            val last = cue.trimEnd().lastOrNull()
            if (last != ':' && last != '：') return null
            if (!resumesOralAccount.containsMatchIn(text.substring((opening - 170).coerceAtLeast(0), opening))) return null
            return balancedNestedSpeech(text, opening)
        }
        balancedNestedSpeech(text, opening)?.let { return it }
        nestedSpeechWithMisplacedClosingMark(text, opening)?.let { return it }
        repeatedOpeningInRetoldSpeech(text, opening)?.let { return it }
        if (text.getOrNull(opening) != '“' || !oralStoryOpening.matchesAt(text, opening + 1)) return null
        val turns = ArrayList<IntRange>()
        var inner = -1
        for (index in opening + 1 until text.length) {
            when (text[index]) {
                '“' -> {
                    if (inner >= 0 || !spokenTurnWithinAccount.containsMatchIn(text.substring((index - 20).coerceAtLeast(opening + 1), index))) {
                        return null
                    }
                    inner = index
                }
                '”' -> {
                    if (inner < 0) return if (turns.size >= 2) InlineOralAccount(index + 1, turns) else null
                    if (index <= inner + 1) return null
                    turns += inner..index
                    inner = -1
                }
            }
        }
        return null
    }

    private fun balancedNestedSpeech(text: String, opening: Int): InlineOralAccount? {
        val (outerClose, innerOpen, innerClose) = when (text.getOrNull(opening)) {
            '「' -> Triple('」', '『', '』')
            '“' -> Triple('”', '‘', '’')
            else -> return null
        }
        val end = text.indexOf(outerClose, opening + 1)
        if (end < 0 || text.indexOf(text[opening], opening + 1) in (opening + 1) until end) return null
        val turns = arrayListOf<IntRange>()
        var start = text.indexOf(innerOpen, opening + 1)
        while (start in (opening + 1) until end) {
            val close = text.indexOf(innerClose, start + 1)
            if (close !in (start + 2) until end) return null
            val lead = text.substring(maxOf(opening + 1, start - 42), start)
            if (spokenTurnWithinAccount.containsMatchIn(lead) &&
                !citesWrittenWords.containsMatchIn(lead) &&
                text.substring(start + 1, close).any(Char::isLetterOrDigit)
            ) {
                turns += start..close
            }
            start = text.indexOf(innerOpen, close + 1)
        }
        return InlineOralAccount(end + 1, turns).takeIf { turns.isNotEmpty() }
    }

    private fun nestedSpeechWithMisplacedClosingMark(text: String, opening: Int): InlineOralAccount? {
        if (text[opening] != '「') return null
        val first = text.indexOf('『', opening + 1)
        if (first - opening !in 5..460 || text.indexOf('「', opening + 1) in opening + 1 until first) return null
        val wrongClose = text.indexOf('」', first + 1)
        if (wrongClose - first !in 2..200 || text.indexOf('』', first + 1) in first + 1 until wrongClose) return null
        val second = text.indexOf('『', wrongClose + 1)
        if (second - wrongClose !in 3..45 || text.indexOf('「', wrongClose + 1) in wrongClose + 1 until second) return null
        val secondClose = text.indexOf('』', second + 1)
        if (secondClose - second !in 2..220 || text.indexOf('」', second + 1) in second + 1 until secondClose) return null
        val outerClose = text.indexOf('」', secondClose + 1)
        if (outerClose - secondClose !in 2..220 || text.indexOf('「', secondClose + 1) in secondClose + 1 until outerClose) return null
        val firstReport = text.substring(maxOf(opening + 1, first - 38), first)
        val secondReport = text.substring(wrongClose + 1, second)
        if (!nestedSpokenReport.containsMatchIn(firstReport) || !nestedSpokenReport.containsMatchIn(secondReport) ||
            citesWrittenWords.containsMatchIn(firstReport) || citesWrittenWords.containsMatchIn(secondReport)
        ) return null
        return InlineOralAccount(outerClose + 1, listOf(first..wrongClose, second..secondClose))
    }

    private val storytellerReflectsAfterQuote = Regex(
        """\s*(?:[回追][思想憶忆]|念及[此昔]|[忆憶]及[此昔]|至今(?:仍|尚|每|[还還])|[我吾予余臣妾孤](?:[当當][时時]|至今|想[来來])|此情此景)""",
    )

    private fun repeatedOpeningInRetoldSpeech(text: String, opening: Int): InlineOralAccount? {
        val open = text[opening]
        val (close, alternateOpen, alternateClose) = when (open) {
            '「' -> Triple('」', '『', '』')
            '“' -> Triple('”', '‘', '’')
            else -> return null
        }
        val delimiters = charArrayOf(open, close, alternateOpen, alternateClose)
        val inner = text.indexOfAny(delimiters, opening + 1)
        if (inner - opening !in 8..460 || text[inner] != open) return null
        val lead = text.substring(maxOf(opening + 1, inner - 42), inner)
        if (!spokenTurnWithinAccount.containsMatchIn(lead) || citesWrittenWords.containsMatchIn(lead)) return null
        val innerEnd = text.indexOfAny(delimiters, inner + 1)
        if (innerEnd - inner !in 3..220 || text[innerEnd] == open || text[innerEnd - 1] !in "。！？!?…") return null
        val outerEnd = text.indexOfAny(delimiters, innerEnd + 1)
        val resume = innerEnd + 1
        if (outerEnd - resume !in 4..120 || text[outerEnd] != close ||
            !storytellerReflectsAfterQuote.matchesAt(text, resume)
        ) return null
        return InlineOralAccount(outerEnd + 1, listOf(inner..innerEnd))
    }

    private val nestedSpokenReport = Regex("""(?:[说說]|[问問答][道曰]|道|曰)[：:]\s*$""")

    private val citesWrittenWords = Regex(
        """(?:引(?:用|文|文曰)|所[谓謂]|[书書诗詩经經]|其[词詞]|典籍|古[人语語]|信(?:上|中)|[写寫](?:着|著)|[题題铭銘]|名(?:之)?|[称稱](?:之)?)(?:[曰说說云雲]|[作为為])?[：:]\s*$""",
    )

    private const val report = "(?:回答道|接着说|追问|反问|问道|笑道|说道|答道|回道|应声道|应道|喊道|叫道|解释道|开口道|开口问|开口说|说了句|回答|发问|补充道|传音道|(?:打听|刺探|探问)(?:消息|情况|情报|口风)?|说|问|答|喊|道)"

    private const val think = "(?:心想|心说|心道|暗道|想道|心[里中](?:想|暗道|默念|补充|嘀咕))"

    private val leadCue = Regex("(?:$report|$think)[：:]\u0024")

    private val tailCue = Regex("^[^。！？；：]{0,24}(?:$report|$think)[，,。！？!?；;]?$")

    private val collectiveSilentPrayerCue = Regex("""(?:^|[。！？!?，,])(?:人[们們]|大家|[众眾]人)(?:在)?心[中里裏](?:都|各自)?(?:默[默地]?)?(?:祈[祷禱]|默[祷禱])(?:[着著])?[：:]?$""")

    internal fun collectiveSilentPrayer(prefix: String): Boolean = collectiveSilentPrayerCue.containsMatchIn(prefix.takeLast(60))

    private val firstPersonThoughtIntro = Regex(
        """(?:^|[，,；;。！？!?\s]|于是|於是|这时|這時)我(?:自己解[释釋][说說]|想|心想|心道|心[里裏裡中](?:暗自)?想)$""",
    )

    internal fun introducesFirstPersonThought(prefix: String): Boolean =
        firstPersonThoughtIntro.containsMatchIn(prefix.trimEnd())

    private val reflectiveAction = Regex(
        """(?:^|[。！？!?；;，,])\s*我[^。！？!?，,:：]{0,24}(?:[踌躊][躇蹰躕]|[迟遲]疑|[独獨]坐|坐在|沉思|出神|[闭閉]眼)[^。！？!?，,:：]{0,35}[，,](?:暗自|不禁|忽然|[转轉]念|[细細][细細])?想[，,]\s*$""",
    )

    private val recalledFirstPersonDoubt = Regex(
        """(?:^|[。！？!?])\s*我(?:又|便|不禁)?(?:想起|想到|念及|忽想)[^。！？!?,，]{1,32}[,，](?:心中|心[里裡裏])?(?:十分|甚是|大是|顿[时時]|頓時|不由得|又|好生)?(?:疑心|疑惑|[纳納]闷|納悶|[怀懷]疑|[踌躊]躇)[,，]\s*""",
    )

    private val finishesThinking = Regex("""(?<=[。！？!?])\s*(?:想[罢罷]了?|想完了?)[,，。]""")

    private val reflectiveCue = Regex("""[，,](?:暗自|不禁|忽然|[转轉]念|[细細][细細])?想[，,]\s*""")

    private val reflectiveResumption = Regex(
        """(?:[。！？!?]|[，,][—……]*)\s*(?=(?:但|而)?(?:随[后後]|接[着著]|便|才|又)?(?:我)?(?:回[过過]神|回到眼前|抬起[头頭]|[静靜][听聽]|[睁睜][开開]眼|站起(?:身|来|來)?|起身|[转轉]身|自笑))""",
    )

    private val explicitInnerVoice = Regex(
        """(?:暗想|默想|忖道|[寻尋]思|心[里裏裡中][^。！？!?；;：:]{0,16}?[觉覺]得)[：:]""",
    )

    private val silentDirectQuestion = Regex(
        """(?:^|[。！？!?，,])\s*(?:默念|默想|暗自想)\s*(?:[：:]\s*)?""" +
            """([^。！？!?；;“”「」]{3,95}[？?])(?=\s*(?:幸|恰|忽|于是|於是|抬[头頭]|回[头頭]|便))""",
    )

    private val interrogativeInSilentQuestion = Regex("""(?:怎|那得|哪得|何以|何必|岂|豈|是否|[为為]什[么麼]|是不是)""")

    private val nextPhysicalAction = Regex(
        """(?<=[。！？!?：:…])(?:隨即|随即|當下|当下|想[罷罢]|回[过過]神|[转轉]身|站起身|起身)""",
    )

    private val sustainedMentalLead = Regex(
        """(?:想道|想[着著]了|[转轉]而一想|做(?:些|点|點)?(?:[别別]的|其他)?(?:思[维維]|思考)|""" +
            """(?:[发發]生|生出|泛起)[^。！？!?，,:：]{0,14}(?:[怜憐][悯憫]|[伤傷]感|悔恨|[愧歉][疚意])的心情)[，,：:]""",
    )

    private val returnsFromMentalSpeech = Regex(
        """(?<=[。！？!?…])(?:(?:[他她])(?:想道|想到[这這][里裏裡儿兒]了?|想到了[这這][里裏裡儿兒]|于是|於是|[转轉]身|回[过過]神|[抬擡]起[头頭])|""" +
            """(?:于是|於是)[\p{sc=Han}]{2,9}(?:先生|女士|[总總]算|便|就|也|才)|""" +
            """[\p{sc=Han}]{2,9}(?:忽而(?:假[设設]|又[觉覺]得)|[将將]手[表錶]一看))""",
    )

    private const val returningSpeechReport = "(?:又|遂|便|接[着著])[说說问問答]道[：:]"

    private val briefThoughtBeforeSpeaking = Regex(
        """(?:心[中里裏裡](?:想道|暗想)|暗忖|默想)[，,]\s*""" +
            """([^。！？!?；;“”「」]{2,70}[。！？!?])(?=\s*$returningSpeechReport\s*[“「])""",
    )

    private val seesTimeBeforeThinking = Regex(
        """[他她\p{sc=Han}]{1,8}(?:[将將]手[表錶]一看|看了看(?:手[表錶]|[钟鐘][表錶]))[，,](?=(?:啊[，,])?(?:[时時][间間]|[时時]候))""",
    )

    private val startsIndirectThought = Regex("""^(?:以[为為]|想到|[觉覺]得|想起|估[计計]|知道|[发發][现現])""")

    private val hasUpcomingThought = Regex("""^(?:啊[，,])?[^。！？!?]{0,10}(?:想[着著]了|想到[这里這裏裡])[:：]""")

    private val indirectThoughtLead = Regex("""(?:^|[。！？!?])([\p{sc=Han}]{2,9}?)(?:想[来來]想去|反[复覆]思量)[，,](?:以[为為]|[觉覺]得)""")

    private val turnsIntoOwnComplaint = Regex("""(?<=[。！？!?…])[^。！？!?…\s]{1,22}?(?:真是|实在|實在)(?:可恨|荒唐|可笑|气人|氣人|不该|不該)[！!](?=(?:倘若|假若|假如|若非|要是|要不是|如果))""")

    private fun turnsFromReportToDirectThought(text: String, from: Int): IntRange? {
        val report = indirectThoughtLead.find(text, from) ?: return null
        val speaker = report.groupValues[1]
        val change = turnsIntoOwnComplaint.find(text, report.range.last + 1) ?: return null
        if (change.range.first - report.range.last !in 6..85) return null
        val stop = Regex("(?<=[。！？!?…])(?:有[时時]|偶[尔爾])" + Regex.escape(speaker))
            .find(text, change.range.last + 1)?.range?.first ?: return null
        val contents = text.substring(change.range.first, stop)
        if (contents.length !in 20..180 || contents.any { it in directQuoteDelimiters } ||
            interiorFirstPerson.findAll(contents).take(2).count() < 2
        ) return null
        return change.range.first until stop
    }

    internal fun framedMentalRanges(text: String, freeStart: Int): List<IntRange> = buildList {
        for (question in silentDirectQuestion.findAll(text, freeStart)) {
            val words = question.groups[1] ?: continue
            if (interrogativeInSilentQuestion.containsMatchIn(words.value)) add(words.range)
        }
        for (thought in briefThoughtBeforeSpeaking.findAll(text, freeStart)) add(thought.groups[1]!!.range)
        addAll(connectedInnerThoughts(text, freeStart))
        turnsFromReportToDirectThought(text, freeStart)?.let(::add)
        addAll(reportedJudgments(text, freeStart))
        privateFinalQuestions(text, freeStart)?.let(::add)
        addAll(unmarkedFirstPersonReflections(text, freeStart))
        val explicit = explicitInnerVoice.findAll(text, freeStart).toList()
        val leads = (sustainedMentalLead.findAll(text, freeStart).toList() + explicit).sortedBy { it.range.first }
        val clock = seesTimeBeforeThinking.find(text, freeStart)?.takeIf { time ->
            leads.any { it.range.last < time.range.first } &&
                interiorFirstPerson.containsMatchIn(text.drop(time.range.last + 1).take(35))
        }
        for (lead in listOfNotNull(clock) + leads) {
            val start = lead.range.last + 1
            val remaining = text.substring(start)
            if (startsIndirectThought.containsMatchIn(remaining) || hasUpcomingThought.containsMatchIn(remaining)) continue
            val close = returnsFromMentalSpeech.find(text, start)
            val physicalAction = if (lead in explicit) nextPhysicalAction.find(text, start) else null
            val quote = text.indexOfAny(directQuoteDelimiters.toCharArray(), start).takeIf { it >= 0 }
            val limit = minOf(close?.range?.first ?: text.length, quote ?: text.length)
            val until = minOf(limit, physicalAction?.range?.first ?: text.length)
            val returnsToScene = physicalAction?.range?.first == until
            val end = if (returnsToScene && until > start && text[until - 1] in "：:") until - 1 else until
            if (end - start !in 8..240) continue
            val body = text.substring(start, end)
            if (body.last() !in "。！？!?…" && !returnsToScene ||
                end == text.length && body.count { it in "。！？!?" } > 1 &&
                !interiorFirstPerson.containsMatchIn(body) && !interiorQuestion.containsMatchIn(body)
            ) continue
            if (none { it.first <= start && start <= it.last }) add(start until end)
        }
    }

    private val explicitPrivateReflection = Regex(
        """(?:心[里裏裡中](?:(?:默默|暗暗|暗自|独自|獨自|静静|靜靜)(?:地)?)?想|心想|暗想|默想)[：:]\s*""",
    )

    private val thoughtTransition = Regex(
        """(?<=[。！？!?])\s*(?:又(?:一)?想|[转轉]而(?:一)?想|[转轉]念(?:一)?想|再(?:一)?想|反[过過]来想)[，,：:]\s*""",
    )

    private val recalledJudgmentInThought = Regex(
        """(?<=[。！？!?])\s*(?:不[过過]|可是|但(?:是)?|只是)\s*[他她](?:方才|刚才|剛才)?""" +
            """[说說]得(?:似乎|倒|也|的[确確]|确[实實]){0,3}(?:有(?:道)?理|[对對])[：:]\s*""",
    )

    private val endsPrivateReflection = Regex(
        """(?<=[。！？!?])\s*(?:[他她](?:忽然|突然|这才|這才)?)(?:[抬擡][头頭]|[睁睜]眼|""" +
            """[站起]身|回[过過]神|[转轉]身|[开開]口|[继繼][续續]往|走到|快步走)""",
    )

    private fun connectedInnerThoughts(text: String, freeStart: Int): List<IntRange> {
        val lead = explicitPrivateReflection.find(text, freeStart) ?: return emptyList()
        val start = lead.range.last + 1
        val cut = listOfNotNull(
            text.indexOfAny(directQuoteDelimiters.toCharArray(), start).takeIf { it >= 0 },
            nextPhysicalAction.find(text, start)?.range?.first,
            returnsFromMentalSpeech.find(text, start)?.range?.first,
            endsPrivateReflection.find(text, start)?.range?.first,
        ).minOrNull() ?: text.length
        if (cut - start !in 20..400) return emptyList()
        val source = text.substring(start, cut).trimEnd()
        if (source.isEmpty() || source.last() !in "。！？!?…" || startsIndirectThought.containsMatchIn(source)) return emptyList()
        val redirects = thoughtTransition.findAll(source).toList()
        if (redirects.isEmpty()) return emptyList()
        val steps = (redirects + recalledJudgmentInThought.findAll(source)).sortedBy { it.range.first }
        val starts = listOf(0) + steps.map { it.range.last + 1 }
        val ends = steps.map { it.range.first } + source.length
        val spans = starts.zip(ends)
        if (spans.any { (a, b) -> b - a !in 5..220 }) return emptyList()
        return spans.map { (a, b) -> start + a until start + b }
    }

    private val silentJudgmentLead = Regex("""(?:暗想|默想|暗道|忖道)([：:]?)\s*""")

    private val directJudgment = Regex(
        """^(?:不料|想不到|[没沒]想到|真[没沒]想到|此人(?:大[约約概]|原[来來]|倒是|竟|准|定)|""" +
            """[这這那](?:位|人)[^。！？!?，,]{0,8}(?:倒是|竟|原[来來]|大[约約概]))""",
    )

    private val returnsToSpokenReport = Regex(
        """[，,](?:便|遂|就|[随隨]即)(?:[开開]口|[说說问問答](?:道|曰)?|道|曰)[：:]\s*(?=[“「『"])""",
    )

    private val presentMomentObligation = Regex(
        """^(?:目今|如今|眼下|此刻|[现現]在|目前)[^。！？!?：:“”「」]{0,35}""" +
            """(?:必[须須]|不可|不能不|不妨|[应應][该該]|得想(?:法|[办辦]法))""",
    )

    private val thoughtSentenceStop = Regex("""[。！？!?…]""")

    private fun reportedJudgments(text: String, freeStart: Int): List<IntRange> = buildList {
        for (lead in silentJudgmentLead.findAll(text, freeStart)) {
            val start = lead.range.last + 1
            val firstEnd = thoughtSentenceStop.find(text, start)?.range?.last?.plus(1) ?: text.length
            if (firstEnd - start !in 8..170) continue
            val firstSentence = text.substring(start, firstEnd)
            if (!directJudgment.containsMatchIn(firstSentence)) continue
            val end = if (lead.groupValues[1].isEmpty()) {
                val resumes = returnsToSpokenReport.find(firstSentence)?.range?.first
                if (resumes == null) firstEnd else start + resumes
            } else {
                if (firstSentence.any { it in directQuoteDelimiters } ||
                    !presentMomentObligation.containsMatchIn(text.drop(firstEnd).take(55))
                ) continue
                thoughtSentenceStop.find(text, firstEnd)?.range?.last?.plus(1) ?: text.length
            }
            if (end - start in 8..220 && (start until end).none { text[it] in directQuoteDelimiters }) {
                add(start until end)
            }
        }
    }

    private val privateReflectiveLead = Regex("""(?:私念|暗忖|心下暗想)\s*[：:]?\s*(?=我(?![的方军軍]))""")

    private val returnsToPhysicalAction = Regex(
        """[，,](?:遂|於是|于是|隨即|随即|當下|当下)(?:止|[停站坐走跑退挪抬拾放取伸]|回[头頭]|[转轉]身)(?=[\p{sc=Han}])""",
    )

    private fun unmarkedFirstPersonReflections(text: String, freeStart: Int): List<IntRange> = buildList {
        for (lead in privateReflectiveLead.findAll(text, freeStart)) {
            val start = lead.range.last + 1
            val boundary = thoughtSentenceStop.find(text, start)?.range?.last?.plus(1) ?: text.length
            val action = returnsToPhysicalAction.find(text, start)?.range?.first ?: boundary
            val end = minOf(boundary, action)
            if (end - start !in 10..160) continue
            if ((start until end).none { text[it] in directQuoteDelimiters }) add(start until end)
        }
    }

    private val finalQuestions = Regex(
        """(?<=[。！？!?])([^。！？!?；;“”「」『』"]{2,88}[？?])([^。！？!?；;“”「」『』"]{2,88}[？?])\s*$""",
    )

    private val explicitQuestionWord = Regex(
        """(?:[谁誰]|什[么麼]|是不是|[会會]不[会會]|能不能|怎|[几幾]|[为為]何|[该該]不[该該]|[愿願]不[愿願]|要不要|是否)""",
    )

    private val privateReflection = Regex(
        """(?:想(?:[着著起])?(?:[他她]的|自己的)?心事|(?:獨独自|一[个人個人])[^\p{P}]{0,16}沉思|""" +
            """[温溫][习習][着著][^。！？!?]{1,55}[话話][，,](?:[实實]在)?又?[忧憂愁喜])""",
    )

    private fun privateFinalQuestions(text: String, freeStart: Int): IntRange? {
        val questions = finalQuestions.find(text, freeStart) ?: return null
        if (questions.groupValues.drop(1).any { !explicitQuestionWord.containsMatchIn(it) }) return null
        val lead = text.substring(maxOf(freeStart, questions.range.first - 195), questions.range.first)
        if (!privateReflection.containsMatchIn(lead)) return null
        return questions.groups[1]!!.range.first..questions.groups[2]!!.range.last
    }

    internal fun sourceFirstPersonThoughts(text: String, freeStart: Int): List<IntRange> = buildList {
        for (cue in recalledFirstPersonDoubt.findAll(text, freeStart)) {
            val start = cue.range.last + 1
            val end = finishesThinking.find(text, start)?.range?.first ?: continue
            if (end - start !in 10..200) continue
            val interior = text.substring(start, end)
            if (interior.none { it in directQuoteDelimiters } && interiorFirstPerson.containsMatchIn(interior)) {
                add(start until end)
            }
        }
        for (cue in reflectiveCue.findAll(text, freeStart)) {
            val start = cue.range.last + 1
            val prefix = text.substring(maxOf(freeStart, start - 95), start)
            if (!introducesFramedThought(prefix)) continue
            val end = reflectiveResumption.find(text, start)?.range?.last?.plus(1) ?: text.length
            if (end - start in 10..200 && text.substring(start, end).none { it in directQuoteDelimiters }) {
                add(start until end)
            }
        }
    }

    private fun introducesFramedThought(prefix: String): Boolean = reflectiveAction.containsMatchIn(prefix) ||
        recalledFirstPersonDoubt.findAll(prefix).lastOrNull()?.range?.last == prefix.lastIndex && prefix.isNotEmpty()

    private val performedVerseIntro = Regex("""(?:(?:宣|[诵誦])偈[云雲曰]|(?:吟[诵誦]?|[诵誦]|唱)[道曰云雲]|歌[道曰])[：:，,]$""")

    private val countedCoupletIntro = Regex(
        """(?:高[声聲]?|低[声聲]?|[轻輕]声|[纵縱]声|[开開]口|朗[声聲])(?:吟[诵誦]?|[诵誦念]|[读讀])[^。！？!?:：“”「」]{0,20}《[^《》]{1,30}》[二两兩]句(?:[，,](?:道|曰|云|雲))?[：:]\s*$""",
    )

    private fun introducesCountedCouplet(text: String): Boolean = countedCoupletIntro.containsMatchIn(text)

    private val quotedTurnBeforeVerse = Regex(
        """[」”』]([\p{sc=Han}·]{2,10}?)(?:[答問问笑][曰道]|曰|[说說问問答喊叫](?:道)?)[：:]\s*$""",
    )

    private val reportedVerseReply = Regex(
        """^[\p{sc=Han}·]{2,10}?(?:[答問问笑][曰道]|曰|[说說问問答喊叫](?:道)?)[：:]\s*[「“『"]""",
    )

    private val lamentIntro = Regex(
        """(?:痛哭|哭[诉訴]|大哭|[泣啜](?:了)?[诉訴])(?:了)?(?:一[场場声聲回]|道|曰)?[：:]\s*$""",
    )

    private val lamentEnded = Regex(
        """^(?:哭(?:[罢罷毕畢]|了(?:[几幾数數多]日|一[会會阵陣場场]))|收住(?:了)?哭[声聲])""",
    )

    private val stanzaLine = Regex(
        """(?:[\p{sc=Han}]{3,12}[，,、]){1,3}[\p{sc=Han}]{3,12}[。！？.!?]""",
    )

    private val citedVerseSource = Regex(
        "(?:古[诗詩语語人]|先[贤賢]|俗[语語谚諺]|民[谚諺]|谚语|諺語|[诗詩]句|[经經][书書]|佛[经經]|史[书書]|[旧舊][书書])",
    )

    private fun verseSpeakerAfterQuotation(text: String): String? =
        quotedTurnBeforeVerse.find(text.takeLast(95))?.groupValues?.get(1)
            ?.takeUnless(citedVerseSource::matches)

    private fun introducesLament(text: String): Boolean = lamentIntro.containsMatchIn(text.takeLast(95))

    private fun reportedVerseBlock(paragraphs: List<ContextParagraph>, intro: Int): List<TextRange> {
        val report = paragraphs[intro].text
        val isLament = introducesLament(report)
        if (!isLament && verseSpeakerAfterQuotation(report) == null) return emptyList()
        val source = paragraphs.subList(intro + 1, paragraphs.size)
        val lines = source.takeWhile { stanzaLine.matches(it.text.trim()) }
        if (lines.size < 2 || lines.take(2).any { !performedVerseLine.matches(it.text.trim()) }) return emptyList()
        val following = source.getOrNull(lines.size)?.text?.trimStart().orEmpty()
        val closes = if (isLament) lamentEnded.containsMatchIn(following)
            else reportedVerseReply.containsMatchIn(following)
        if (!closes) return emptyList()
        return lines.map { verse ->
            TextRange(verse.paragraphIndex, verse.text.indexOfFirst { !it.isWhitespace() }, verse.text.trimEnd().length)
        }
    }

    private val verseFirstLine = Regex("""(\p{sc=Han}{4,12})[，,、]""")

    private val verseLastLine = Regex("""(\p{sc=Han}{4,12})[。！？.!?]""")

    private val performedVerseLine = Regex("""(\p{sc=Han}{3,15})[，,、](\p{sc=Han}{3,15})[。！？.!?；;]""")

    private val affectiveThought = Regex("""(?:心中|心里|心裏|心底)(?:仍|不禁|不由|不免|暗暗|一[阵陣]){0,2}(?:后怕|後怕|[庆慶]幸|懊悔|悔恨|一[惊驚]|暗喜)[，,]\s*(?=幸好|[还還]好|好在|糟了|不好|早知道|怎[么麼][会會])""")

    private const val directQuoteDelimiters = "“”‘’「」『』\""

    private val firstPersonInnerSpeech = Regex(
        """(?:想\s*(?=(?:怎[么麼]|[为為][什甚][么麼]|[难難]道|莫非|[岂豈]非)(?:我|俺|朕|吾|余))|(?:暗想|暗自想|心想)\s*(?=(?:若|倘(?:若|使)?|如果|要是)[^。！？!?“”「」『』]{2,45}[，,][^。！？!?“”「」『』]{0,6}(?:我(?![国國军軍方邦])|咱[们們]?|俺|吾|朕))|(?:自己想|心想|心[里裏裡中](?:暗自)?想)[，,]\s*(?=我(?:[这這][话話]|[这這](?:一句|一[问問答]|答[话話])|[还還]是|[该該]|[应應][该該]|怎[么麼]|本(?:来來|就)|何苦|真不)))""",
    )

    private val inwardSpeechIntroducer = Regex(
        """(?:(?:想[着著]有了|一想|心想|[心胸][里裏裡中](?:曾|又|正|暗自)?(?:想[着著]?|[琢捉]磨|[盘盤]算)|[规規警]戒[着著]?自己)(?![起念到去过過出来來的])(?:[，,：:]|(?=[㐀-鿿]))|(?:心[里裏裡中][^。！？”“]{0,18}?(?:疑惑|[纳納][闷悶]|疑[阵陣]|[嘀滴]咕)|(?:十分|非常|大[为為])[为為][难難])(?:了)?[。？！!?，,：:])\s*""",
    )

    private val hasInwardFrame = Regex(
        """(?:心[里裏裡中]|想着|想著|便[觉覺]得|(?<![谁誰])(?<![谁誰][能曾会會])想到|[揣猜]测|[揣猜]測|思[索绪緒]|默想|为难|為難|默不作[声聲]|[暗盤盘]算)""",
    )

    private val narrativeResumption = Regex(
        """(?<=[。！!？?；;])[ 　]*(?:(?:意念|主意|念[头頭]|[计計]策|心意)(?:想定|已定|拿定|[决決]定)|(?:因此|于是|於是|[这這]才)[,，]?(?:[他她])?(?:只|就|又|仍|便|才)?(?:借[着著]|拿|捧|打[开開]|把|[将將]|[转轉]身|抬[头頭]|回到|走|[说說])|(?:[这這][样樣]|如此|[这這][么麼])一想|(?:可是|但是|然而)在[这這那][^。！？]{2,12}之[际際]|(?:父[亲親]|母[亲親]|[爷爺][爷爺]|奶奶|[师師][父傅]|[长長]辈)在床[上边邊][^。！？]{0,9}(?:睡熟|睡[着著]|醒|[躺卧臥]下)|心(?:里|裏|裡|中)?既(?:定|安)|(?:[他她])?(?:一[边邊]|正)?(?:(?:[这這]|那)[么麼]|如此)想[着著]|想到(?:[这這][里裏裡]|此[处處])|(?:再也|仍然)(?:不敢|不愿|不願)(?:看|等|[写寫]|[读讀]|[说說]|[问問])了[,，](?:便|就|才)(?:熄|停|跑|走|收起|[关關]|[转轉]身)|[这這]么想[来來])""",
    )

    private const val alternativeLead = "(?:[如若倘]其[^。！？!?，,]{1,10}[，,]|(?:[这這][个個]?(?:[当當][儿兒]|[时時][候刻])|此[时時]|此刻)[，,](?:要[说說]|如[说說]|若是|倘若|要是))"

    private val innerAlternativeAtSentenceStart = Regex("(?<=[。！？!?])$alternativeLead")

    private val innerAlternativeFrame = Regex("""(?:[悬懸](?:揣|想)|[揣臆][度想]|心[里裏裡中](?:的意思|[^。！？!?]{0,15}(?:[为為][难難]|踌躇|躊躇|[盘盤]算|[琢捉]磨)))""")

    private val summarizedInThirdPerson = Regex("""(?<=[。！？!?])([㐀-鿿]{2,6}?)(?:一念(?:[旋转轉]|又|既|忽|迭|才|[渐漸])|念[头頭](?:一[转轉]|甫定|起而)|[转轉]念之后)""")

    private val interiorFirstPerson = Regex("""(?:我(?![国國军軍方邦])|咱(?:[们們])?|俺|朕|吾)""")

    private val interiorQuestion = Regex("""(?:[为為][什甚][么麼]|怎么|怎麼|怎[样樣]|[难難]道|哪里|哪裡|何以|何妨|[岂豈]不|莫非|[凭憑]什么)""")

    private val interiorConnective = Regex("""^(?:然而|可是|但(?:是)?|[还還]有|到底|不料|[没沒]想到)""")

    private val inwardSelfNaming = Regex(
        """(?<=[，,])(?:不料|未料|[没沒]想到|想不到)我([㐀-鿿·]{2,5}?)(?:竟(?:然)?|也(?:能|有|[会會])|居然)[^。！？!?“”]{2,34}[。！？!?]""",
    )

    private val indirectReport = Regex("""^(?:(?:原来|原來)?是(?:[他她]|[对對]方)|[他她](?:自己)?(?:[说說][过過]|曾[说說])|[听聽][说說])""")

    private val thoughtSpeakerChange = Regex("""(?:应[声聲]道|應[聲声]道|[开開]口[说說问問]|[说說问問答]道|笑道|喝道)[：:]$""")

    private val proseSentenceBreak = Regex("[。！？!?]+[……]*")

    private val aloudToSelf = Regex("""(?:自言自[语語]|自己安慰自己|自我安慰)[：:]\s*""")

    private val aloudMention = Regex("""[，,](?:[说說][时時]|[说說]到[这這][里裏裡儿兒]|[说說]完[这這][话話])[^。！？!?]{0,35}(?:[听聽][见見到]|[开開]口[说說])""")

    private val unmarkedReflectiveEnding = Regex(
        """(?:便|又|就|才|[随隨]即)(?:更|又)?想道[：:，,]?([㐀-鿿]{2,25}(?:[吗嗎呢吧呀啦罢罷])[！!？?](?:[也还還又][^。！？!?“”「」『』]{2,34}[。！？!?])?)\s*$""",
    )

    private val deliberateThought = Regex(
        """(?:[，,。！!？?]|^)\s*(?:心想|暗忖|暗自想)\s*((?:[还還倒]不如|不如|不妨|索性|干脆|乾脆)[^。！？!?“”「」『』；;]{4,65}?(?:也好|吧))(?=[。！？!?]|[，,](?:[随隨]后|[随隨]後|便|就|于是|於是|[转轉]身|接[着著])|$)""",
    )

    private val explicitlyPosedThought = Regex(
        """(?:心[下中](?:一|暗自)?想[，,]|心想[，,]|(?:正|又|仍)?在[细細]想|在[他她]想)\s*(?=(?:不如|[这這]些|[这這]等|何必|怎[么麼]|甚[么麼]|什[么麼]|[难難]道|[许許]多[^。！？!?，,]{1,16}不都))""",
    )

    private val resumesAfterDirectThought = Regex(
        """^(?:[他她](?:用|必[须須]|随即|隨即|只得)|随即|隨即|遂即|于是|於是|便[与與向])""",
    )

    private val seriesOfPersonalQuestions = Regex("""^(?:什[么麼]|甚[么麼]|怎[么麼]|何必|[难難]道)""")

    private val repeatedThoughtOrder = Regex(
        """((?:快|[赶趕]快|[赶趕][紧緊]|[别別]|不要)[\p{sc=Han}]{2,8})[，,]\1[。！？!?]""",
    )

    private val precedingMentalImage = Regex("""(?:[脑腦]中[回迴]旋|[脑腦]海(?:中|里|裡)?浮[现現]|幻想)""")

    private val resumesFromMentalImage = Regex("""^(?:[…。！？!? ]*)?(?:[他她]?(?:幻想|遐想)[结結]束|[他她]?(?:幻想|遐想)(?:終了|告[终終])|[^。！？!?]{2,9}心中(?:正|又)?翻[着著])""")

    private val standaloneLaugh = Regex("哈(?:[，,、\\s。！？!?.…]*哈){1,20}[。！？!?.…]+")

    private val announcedSpeaking = Regex("""(?:[说說问問答喊叫]道|[说說问問答喊叫])[：:]$""")

    private val peopleLaughingTogether = Regex(
        """(?:[众眾]人|大[伙夥]儿?|大家|[他她][们們]|[几幾][个個]人)(?:又|也|全|都|便|一[起齐齊]|[跟随隨][着著])*[^。！？]{0,7}笑""",
    )

    private fun ContextParagraph.fullyQuotedSpeech(used: Map<Int, List<TextRange>>): Boolean {
        val range = used[paragraphIndex]?.singleOrNull() ?: return false
        val quote = text.trim()
        return quote.firstOrNull() in listOf('“', '「', '『', '"') &&
            quote.lastOrNull() in listOf('”', '」', '』', '"') &&
            text.take(range.start).isBlank() && text.drop(range.end).isBlank()
    }

    private val repeatedAnimalImitation = Regex("""^(([喵汪咩哞嗷哒噠吱咯])[…\.]{1,7}\2[…\.]{0,7})""")

    private val actuallyCalledByPeople = Regex(
        """^[，,]?(?:[\p{sc=Han}]{1,4}[叫鸣鳴][？?])?(?:不是|并非|並非)[\p{sc=Han}]{1,5}[叫鸣鳴][，,][^。！？!?，,]{1,17}的人(?:们|們)?(?:在)?叫""",
    )

    private val supplementalThought = Regex("$think(?:了(?:一|半)句)?[：:]\\s*")

    private val spokenBracket = Regex("（[^（）]{1,200}）|\\([^()]{1,200}\\)")

    private val mediumCue = Regex("(?:广播|无线电|耳麦|听筒|对讲机|扬声器|喇叭|耳机|通讯器|电话|脑海|声音|语音|电台)")

    private val vocalCue = Regex("(?:响起|传来|响了|报告|回话|口头|开口|答复|回应|听见|听到)")

    private val dashTurn = Regex("^[—–－]{2,}\\s*(?=[^—–－……。！？\\s])")

    private val dashSpeechIntroduction = Regex("""(?:说|說|[问問]|答|[喊叫]|[应應])(?:道|一[声聲])?[：:]\s*$""")

    private val dashSpeechTag = Regex(
        """^(?:[说說][着著]|一[会會][儿兒][，,])?[我他她][^。!?]{0,38}(?:[说說](?:道)?|[问問]道|答道|叫(?:了)?一[声聲]|喊(?:了)?一[声聲])(?:[。！!？?，,：:]|$)""",
    )

    private val dashEditorialCredit = Regex("""^(?:作者|[译譯]者|[编編]者|附[录錄]|摘自|小[说說]完|本文)""")

    fun conventionalDashDialogue(paragraphs: List<ContextParagraph>): Map<Int, Int> {
        val runs = paragraphs.mapIndexedNotNull { i, p ->
            val marker = dashTurn.find(p.text) ?: return@mapIndexedNotNull null
            val start = marker.range.last + 1
            val words = p.text.substring(start).trimEnd()
            if (words.none(Char::isLetterOrDigit) || words.last() !in "。！？!?….!?」”" ||
                dashEditorialCredit.containsMatchIn(words)
            ) return@mapIndexedNotNull null
            i to start
        }
        if (runs.size < 3 || runs.zipWithNext().none { (before, after) -> after.first == before.first + 1 }) {
            return emptyMap()
        }
        val anchored = runs.count { (i, _) ->
            dashSpeechIntroduction.containsMatchIn(paragraphs.getOrNull(i - 1)?.text.orEmpty().takeLast(45)) ||
                dashSpeechTag.containsMatchIn(paragraphs.getOrNull(i + 1)?.text.orEmpty().trimStart().take(60))
        }
        if (anchored < 2) return emptyMap()
        return runs.associate { (i, start) -> paragraphs[i].paragraphIndex to start }
    }

    private val directReflectionLead = Regex(
        """(?:^|[。！!？?])(?:一路上|回去的路上|[走行]在路上|[过過]了片刻|[这這]一刻)?(?:[我他她])?(?:暗自|忍不住|又|便)?想[：:，,]\s*""",
    )

    private val repeatedLaughterSpoken = Regex(
        """(哈(?:[，,、\s…]*哈){1,8}[，,…]*)(?=(?:[我他她])?(?:不禁|忽然|顿时|頓時)?一[阵陣声聲][^。?!！？]{0,14}笑[声聲])""",
    )

    private val shortReactionMadeAloud = Regex(
        """(?<=[，,])((?:哇|唉[哟唷呦]|哎[哟唷呦]|呀|啊))(?=(?:的)?一[声聲][，,](?:滑|跌|摔|[惊驚]|跳|哭|扭))""",
    )

    private val sentenceEnd = Regex("[。！？!?；;]+")

    private val roleHintByKind = mapOf(
        "thought_colon" to "thought", "spoken_bracket" to "character",
        "unmarked_dialogue" to "character", "quote" to "character",
        "reported_thought" to "thought", "unquoted_group_voice" to "character",
        "unquoted_report_clause" to "character", "framed_thought" to "thought",
    )

    private val groupPhoneticRecital = Regex(
        """(?:全[体體](?:一[起同齐齊])?|一[起同齐齊]|[齐齊][声聲])(?:[练練](?:[习習])?拼音[,，、])?""" +
            """(?:唱|念|[读讀]|拼[读讀])[：:]?\s*([\p{sc=Latin}]{1,4}(?:[、,，]\s*[\p{sc=Latin}]{1,4}){2,15})""" +
            """(?=[。.!！?？;；]|$)""",
    )

    fun supplementalUnits(
        paragraphs: List<ContextParagraph>,
        existing: List<CandidateUnit>,
    ): List<SupplementalUnit> {
        val used = existing.flatMap { it.ranges }.groupBy { it.paragraphIndex }
        return buildList {
            val added = mutableMapOf<Int, MutableList<TextRange>>()
            fun addSpans(ranges: List<TextRange>, kind: String) {
                if (ranges.any { range ->
                        fun clashes(other: TextRange) = range.start < other.end && range.end > other.start
                        used[range.paragraphIndex].orEmpty().any(::clashes) ||
                            added[range.paragraphIndex].orEmpty().any(::clashes)
                    }
                ) return
                ranges.forEach { range -> added.getOrPut(range.paragraphIndex, ::mutableListOf).add(range) }
                add(SupplementalUnit(ranges, kind, roleHintByKind.getValue(kind)))
            }
            fun addSpan(p: ContextParagraph, start: Int, end: Int, kind: String) {
                if (start < end) addSpans(listOf(TextRange(p.paragraphIndex, start, end)), kind)
            }
            paragraphs.forEachIndexed { index, p ->
                val text = p.text
                val content = text.trim()
                val startOfContent = text.indexOfFirst { !it.isWhitespace() }
                if (StoryboardUnquotedVoiceEvidence.isAnnouncedOrder(
                        paragraphs.getOrNull(index - 1)?.text.orEmpty(), content,
                        paragraphs.getOrNull(index + 1)?.text.orEmpty(),
                    )
                ) {
                    addSpan(p, startOfContent, text.trimEnd().length, "unmarked_dialogue")
                }
                if (fullWidthThought.matches(content)) {
                    val following = paragraphs.getOrNull(index + 1)?.text.orEmpty().trimStart()
                    if (parentheticalThoughtAttribution.containsMatchIn(following)) {
                        addSpan(p, startOfContent, text.trimEnd().length, "thought_colon")
                    }
                }
                if (introducesCountedCouplet(text)) {
                    val verse = paragraphs.getOrNull(index + 1)
                    val match = verse?.text?.trim()?.let(performedVerseLine::matchEntire)
                    if (verse != null && match != null && match.groupValues[1].length == match.groupValues[2].length) {
                        addSpan(verse, verse.text.indexOfFirst { !it.isWhitespace() },
                            verse.text.trimEnd().length, "unmarked_dialogue")
                    }
                }
                val reportedVerse = reportedVerseBlock(paragraphs, index)
                if (reportedVerse.isNotEmpty()) addSpans(reportedVerse, "unmarked_dialogue")
                if (performedVerseIntro.containsMatchIn(text.trimEnd())) {
                    val lines = recitedVerseLines(paragraphs, index + 1)
                    if (lines.size >= 2) lines.forEach { verse ->
                        addSpan(verse, verse.text.indexOfFirst { !it.isWhitespace() },
                            verse.text.trimEnd().length, "unmarked_dialogue")
                    }
                }
                affectiveThought.findAll(text).forEach { cue ->
                    val start = cue.range.last + 1
                    val end = sentenceEnd.find(text, start)?.range?.last?.plus(1) ?: text.length
                    if (end - start in 4..90 && text.substring(start, end).none { it in directQuoteDelimiters }) {
                        addSpan(p, start, end, "thought_colon")
                    }
                }
                firstPersonInnerSpeech.findAll(text).forEach { cue ->
                    val start = cue.range.last + 1
                    val end = sentenceEnd.find(text, start)?.range?.last?.plus(1) ?: text.length
                    if (end - start in 7..150 && text.substring(start, end).none { it in directQuoteDelimiters }) {
                        addSpan(p, start, end, "thought_colon")
                    }
                }
                aloudToSelf.findAll(text).forEach { cue ->
                    val start = cue.range.last + 1
                    val end = aloudMention.find(text, start)?.range?.first ?: return@forEach
                    if (end - start in 3..90 && text.substring(start, end).none { it in directQuoteDelimiters } &&
                        sentenceEnd.find(text, start)?.range?.first?.let { it < end } != true
                    ) {
                        addSpan(p, start, end, "unmarked_dialogue")
                    }
                }
                unmarkedReflectiveEnding.find(text)?.groups?.get(1)?.range?.let { range ->
                    addSpan(p, range.first, range.last + 1, "thought_colon")
                }
                deliberateThought.findAll(text).forEach { cue ->
                    val range = cue.groups[1]?.range ?: return@forEach
                    addSpan(p, range.first, range.last + 1, "thought_colon")
                }
                explicitlyPosedThought.findAll(text).forEach { cue ->
                    val start = cue.range.last + 1
                    var end = sentenceEnd.find(text, start)?.range?.last?.plus(1) ?: return@forEach
                    if (text[end - 1] in "！？!?") {
                        while (seriesOfPersonalQuestions.containsMatchIn(text.substring(end).trimStart())) {
                            end = sentenceEnd.find(text, end)?.range?.last?.plus(1) ?: break
                        }
                    }
                    if (end - start in 7..130 && text.substring(start, end).none { it in directQuoteDelimiters } &&
                        resumesAfterDirectThought.containsMatchIn(text.substring(end).trimStart())
                    ) addSpan(p, start, end, "reported_thought")
                }
                repeatedThoughtOrder.findAll(text).forEach { order ->
                    val start = order.range.first
                    val end = order.range.last + 1
                    if ((precedingMentalImage.containsMatchIn(text.take(start).takeLast(105)) ||
                            text.substring(end).trimStart().let { it.startsWith("他幻想") || it.startsWith("她幻想") }) &&
                        resumesFromMentalImage.containsMatchIn(text.substring(end))
                    ) addSpan(p, start, end, "reported_thought")
                }
                if (content.length <= 90 && standaloneLaugh.matches(content) &&
                    ((index >= 2 && paragraphs[index - 1].fullyQuotedSpeech(used) &&
                        paragraphs[index - 2].fullyQuotedSpeech(used) &&
                        (maxOf(0, index - 5) until index - 2).any { previous ->
                            announcedSpeaking.containsMatchIn(paragraphs[previous].text.trimEnd().takeLast(42))
                        }) ||
                        peopleLaughingTogether.containsMatchIn(paragraphs.getOrNull(index - 1)?.text.orEmpty().takeLast(100)) ||
                        peopleLaughingTogether.containsMatchIn(paragraphs.getOrNull(index + 1)?.text.orEmpty().take(85)))
                ) addSpan(p, startOfContent, text.trimEnd().length, "unquoted_group_voice")
                if (text.any { it in 'a'..'z' || it in 'A'..'Z' }) {
                    groupPhoneticRecital.findAll(text).forEach { recital ->
                        val range = checkNotNull(recital.groups[1]).range
                        addSpan(p, range.first, range.last + 1, "unquoted_group_voice")
                    }
                }
                repeatedAnimalImitation.find(content)?.let { call ->
                    if (actuallyCalledByPeople.containsMatchIn(content.substring(call.range.last + 1))) {
                        addSpan(p, startOfContent, startOfContent + call.range.last + 1, "unquoted_group_voice")
                    }
                }
                supplementalThought.findAll(text).forEach { cue ->
                    val start = cue.range.last + 1
                    val end = sentenceEnd.find(text, start)?.range?.last?.plus(1) ?: text.length
                    addSpan(p, start, end, "thought_colon")
                }
                spokenBracket.findAll(text).forEach { bracket ->
                    val adjacent = text.take(bracket.range.first).takeLast(65) +
                        text.drop(bracket.range.last + 1).take(60)
                    val surrounding = paragraphs.getOrNull(index - 1)?.text.orEmpty().takeLast(80) + adjacent
                    if (mediumCue.containsMatchIn(surrounding) && vocalCue.containsMatchIn(surrounding)) {
                        addSpan(p, bracket.range.first, bracket.range.last + 1, "spoken_bracket")
                    }
                }
                if (leadCue.containsMatchIn(paragraphs.getOrNull(index - 1)?.text.orEmpty()) ||
                    tailCue.containsMatchIn(paragraphs.getOrNull(index + 1)?.text.orEmpty())) {
                    dashTurn.find(text)?.let { addSpan(p, it.range.last + 1, text.length, "unmarked_dialogue") }
                }
                implicitThoughtRanges(text, used[p.paragraphIndex].orEmpty()).forEach {
                    addSpan(p, it.first, it.last + 1, "thought_colon")
                }
                val laughter = repeatedLaughterSpoken.find(text)?.groups?.get(1)?.range
                if (laughter != null) addSpan(p, laughter.first, laughter.last + 1, "unmarked_dialogue")
                shortReactionMadeAloud.findAll(text).forEach { report ->
                    val cry = report.groups[1]?.range ?: return@forEach
                    addSpan(p, cry.first, cry.last + 1, "unmarked_dialogue")
                }
                for (lead in directReflectionLead.findAll(text)) {
                    val start = lead.range.last + 1
                    val end = minOf(
                        laughter?.first?.takeIf { it > start } ?: text.trimEnd().length,
                        narrativeResumption.find(text, start)?.range?.first ?: text.trimEnd().length,
                    )
                    if (end - start !in 9..245 || text.substring(start, end).any { it in directQuoteDelimiters }) continue
                    val direct = text.substring(start, end)
                    val explicitlyFramed = lead.value.trimEnd().last() in "：:"
                    if (explicitlyFramed || interiorFirstPerson.findAll(direct).take(2).count() == 2 &&
                        (interiorQuestion.containsMatchIn(direct) || direct.any { it == '？' || it == '?' })
                    ) addSpan(p, start, end, "framed_thought")
                }
                val occupied = used[p.paragraphIndex].orEmpty() + added[p.paragraphIndex].orEmpty()
                StoryboardUnquotedVoiceEvidence.unquotedReportClauses(text, occupied).forEach { range ->
                    addSpan(p, range.first, range.last + 1, "unquoted_report_clause")
                }
                val silentListener = StoryboardSpeakerEvidence.silentListenerThinking(
                    paragraphs.getOrNull(index - 1)?.text.orEmpty(), content,
                )
                if (silentListener != null && paragraphs.subList(index + 1, minOf(index + 5, paragraphs.size))
                        .any { StoryboardSpeakerEvidence.explicitResponseFrom(it.text, silentListener) }
                ) {
                    addSpan(p, startOfContent, text.trimEnd().length, "thought_colon")
                }
            }
        }
    }

    private fun implicitThoughtRanges(text: String, occupied: List<TextRange>): List<IntRange> {
        val framedAlternative = innerAlternativeFrame.containsMatchIn(text)
        if (!framedAlternative && !hasInwardFrame.containsMatchIn(text) && !inwardSpeechIntroducer.containsMatchIn(text)) {
            return emptyList()
        }
        val bounds = ArrayList<Pair<Int, Int>>(occupied.size + 1)
        var cursor = 0
        for (unit in occupied.sortedBy { it.start }) {
            if (cursor < unit.start) bounds += cursor to unit.start
            cursor = maxOf(cursor, unit.end)
        }
        if (cursor < text.length) bounds += cursor to text.length
        return buildList {
            for ((from, to) in bounds) {
                val part = text.substring(from, to)
                if (part.length < 8 || part.any { it in directQuoteDelimiters }) continue
                fun propose(start: Int, requireFramedQuestion: Boolean) {
                    if (any { from + start in it }) return
                    val close = narrativeResumption.find(part, start)?.range?.first
                    val end = close ?: part.trimEnd().length
                    if (end - start !in 8..240) return
                    val body = part.substring(start, end)
                    if (body.last() !in "。！？!?…" || indirectReport.containsMatchIn(body) ||
                        thoughtSpeakerChange.containsMatchIn(body)
                    ) return
                    val hasSelf = interiorFirstPerson.containsMatchIn(body)
                    val inquiries = interiorQuestion.findAll(body)
                    if (!hasSelf && (!requireFramedQuestion || inquiries.none() ||
                            close == null && inquiries.take(2).count() < 2)
                    ) return
                    add(from + start until from + end)
                }
                if (framedAlternative) {
                    for (lead in innerAlternativeAtSentenceStart.findAll(part)) {
                        val start = lead.range.first
                        val recent = part.substring(0, start).takeLast(150)
                        if (!innerAlternativeFrame.containsMatchIn(recent)) continue
                        val firstPerson = interiorFirstPerson.find(part, lead.range.last + 1) ?: continue
                        if (firstPerson.range.first - start > 30) continue
                        val resumes = summarizedInThirdPerson.findAll(part, firstPerson.range.last + 1)
                            .firstOrNull { it.groupValues[1] in recent }
                        val end = resumes?.range?.first ?: part.trimEnd().length
                        if (end - start !in 15..220) continue
                        val body = part.substring(start, end)
                        if (body.last() !in "。！？!?" ||
                            resumes == null && interiorFirstPerson.findAll(body).take(2).count() < 2
                        ) continue
                        if (thoughtSpeakerChange.containsMatchIn(body)) continue
                        add(from + start until from + end)
                    }
                }
                for (cue in inwardSpeechIntroducer.findAll(part)) {
                    propose(cue.range.last + 1, requireFramedQuestion = true)
                }
                for (sentenceEnd in proseSentenceBreak.findAll(part)) {
                    val start = sentenceEnd.range.last + 1
                    if (start == part.length || !hasInwardFrame.containsMatchIn(part.substring(0, start).takeLast(175))) continue
                    val end = proseSentenceBreak.find(part, start)?.range?.last?.plus(1) ?: continue
                    val first = part.substring(start, end)
                    if (first.length > 85 || !interiorFirstPerson.containsMatchIn(first) ||
                        !interiorQuestion.containsMatchIn(first) &&
                        !(interiorConnective.containsMatchIn(first) && interiorFirstPerson.findAll(first).take(2).count() == 2)
                    ) continue
                    propose(start, requireFramedQuestion = false)
                }
                for (self in inwardSelfNaming.findAll(part)) {
                    val front = part.take(self.range.first).takeLast(125)
                    val name = self.groupValues[1]
                    if (!hasInwardFrame.containsMatchIn(front) || name.length < 2 ||
                        !front.contains(name.takeLast(2)) || any { from + self.range.first in it }
                    ) continue
                    add(from + self.range.first..from + self.range.last)
                }
            }
        }
    }

    private val fullWidthThought = Regex("""（[^（）]{3,200}）""")

    private val parentheticalThoughtAttribution = Regex(
        """^(?:想(?:到|及|起)这|想到這)|(?:心里|心裡|心中|内心)[^。！？]{0,20}(?:想道|思道|感慨(?:道)?|感[叹嘆](?:道)?|嘀咕(?:道)?|疑惑|暗道)(?:了)?[。！？]?$""",
    )

    private fun recitedVerseLines(paragraphs: List<ContextParagraph>, start: Int): List<ContextParagraph> {
        val first = paragraphs.getOrNull(start) ?: return emptyList()
        val meter = performedVerseLine.matchEntire(first.text.trim())
            ?.groupValues?.drop(1)?.map(String::length)
        if (meter != null) {
            return paragraphs.subList(start, minOf(start + 16, paragraphs.size)).takeWhile { p ->
                performedVerseLine.matchEntire(p.text.trim())?.groupValues?.drop(1)?.map(String::length) == meter
            }
        }
        val firstLength = verseFirstLine.matchEntire(first.text.trim())?.groupValues?.get(1)?.length
            ?: return emptyList()
        val second = paragraphs.getOrNull(start + 1) ?: return emptyList()
        val secondLength = verseLastLine.matchEntire(second.text.trim())?.groupValues?.get(1)?.length
            ?: return emptyList()
        return if (kotlin.math.abs(firstLength - secondLength) <= 2) listOf(first, second) else emptyList()
    }
}
