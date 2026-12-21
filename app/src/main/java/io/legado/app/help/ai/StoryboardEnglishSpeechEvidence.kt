package io.legado.app.help.ai

import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.AiTtsStoryboardHelper.TextRange
import java.util.Locale

/** Chapter-local English names, stage dialogue and prose surrounding a quotation. */
internal object StoryboardEnglishSpeechEvidence {
    data class TitleNamePair(val title: String, val fullName: String)

    // Title decisions refer to this chapter's assignments and never become book-level identity links.
    class ChapterNames(
        val candidates: List<TitleNamePair>,
        private val declared: List<TitleNamePair>,
        private val protectedNames: Set<String>,
    ) {
        fun applyTo(
            result: CompactStoryboardProtocol.Result,
            roster: List<BasicStoryboardSource.Actor>,
            confirmed: Set<Int>,
        ): CompactStoryboardProtocol.Result {
            val pairs = declared + candidates.filterIndexed { index, _ -> index + 1 in confirmed }
            val bound = bindTitleNames(result, roster, pairs.distinctBy { titleNameKey(it.title) })
            val roles = bound.roles.toMutableMap()
            val guests = mutableMapOf<Int, Int>()
            var next = maxOf(roster.size, roles.keys.maxOrNull() ?: 0) + 1
            val assignments = bound.assignments.map { assignment ->
                val number = assignment.roleNumber
                val role = roles[number]
                val name = roster.getOrNull(number - 1)?.name ?: role?.name
                if (name == null || titleNameKey(name) in protectedNames || !personalTitle.matches(name) ||
                    role?.isGuest == true
                ) return@map assignment
                val guest = guests.getOrPut(number) {
                    val id = next++
                    roles[id] = CompactStoryboardProtocol.Role(name, role?.gender.orEmpty(), true, true)
                    id
                }
                assignment.copy(roleNumber = guest)
            }
            return CompactStoryboardProtocol.Result(roles - guests.keys, assignments)
        }
    }

    fun chapterNames(
        paragraphs: List<ContextParagraph>,
        roster: List<BasicStoryboardSource.Actor>,
        protected: Collection<String>,
    ): ChapterNames {
        val protectedNames = protected.mapTo(mutableSetOf(), ::titleNameKey)
        val declared = declaredNamePairs(paragraphs, roster).filter { titleNameKey(it.title) !in protectedNames }
        val declaredAliases = declared.mapTo(mutableSetOf()) { titleNameKey(it.title) }
        val candidates = titleNamePairs(paragraphs).filter { pair ->
            val title = titleNameKey(pair.title)
            val fullName = titleNameKey(pair.fullName)
            title !in protectedNames && title !in declaredAliases && roster.none { actor ->
                val forms = (listOf(actor.name) + actor.aliases).map(::titleNameKey)
                title in forms && fullName in forms
            }
        }
        return ChapterNames(candidates, declared, protectedNames)
    }

    fun titleNameKey(label: String): String =
        label.trim().replace(".", "").replace(nameSpaces, " ").lowercase(Locale.ROOT)

    fun titleNamePairs(paragraphs: List<ContextParagraph>): List<TitleNamePair> {
        val titles = paragraphs.asSequence().flatMap { personalTitle.findAll(it.text) }
            .distinctBy { titleNameKey(it.value) }.groupBy { it.groupValues[1] }
        return titles.asSequence().mapNotNull { (surname, forms) ->
            val title = forms.singleOrNull()?.value ?: return@mapNotNull null
            val fullName = Regex("""(?<![\p{L}])($nameWord) ${Regex.escape(surname)}(?![\p{L}])""")
            val full = paragraphs.asSequence().flatMap { fullName.findAll(it.text) }
                .filter { it.groupValues[1].lowercase(Locale.ROOT) !in nonGivenNames }
                .map { it.value }.distinct().take(2).toList().singleOrNull() ?: return@mapNotNull null
            val a = Regex.escape(title)
            val b = Regex.escape(full)
            val separator = """['’]s\s+|\s*(?:and|or|with|beside|opposite)\s+"""
            val separate = Regex("""(?:$a(?:$separator)$b|$b(?:$separator)$a)\b""")
            TitleNamePair(title, full).takeUnless { paragraphs.any { p -> separate.containsMatchIn(p.text) } }
        }.take(8).toList()
    }

    fun declaredNamePairs(
        paragraphs: List<ContextParagraph>,
        roster: List<BasicStoryboardSource.Actor>,
    ): List<TitleNamePair> {
        val declared = paragraphs.flatMapIndexed { i, paragraph ->
            selfIntroducedName.findAll(paragraph.text).mapNotNull { match ->
                if (match.groupValues[1] == "This is") {
                    val prior = paragraphs.getOrNull(i - 1)?.text.orEmpty().trim()
                    val recent = paragraphs.subList(maxOf(0, i - 6), i)
                    if (!asksCallersName.matches(prior) || recent.none { telephoneContext.containsMatchIn(it.text) }) {
                        return@mapNotNull null
                    }
                }
                match.groupValues[2].takeIf { ' ' in it && isNamedPerson(it) && !honorific.containsMatchIn(it) }
            }.toList()
        }.distinct()
        if (declared.isEmpty()) return emptyList()
        return declared.flatMap { fullName ->
            val given = fullName.substringBefore(' ')
            val givenLiteral = Regex.escape(given)
            val fullMention = Regex("""(?<![\p{L}])$givenLiteral (?:$surnamePrefix$nameWord)(?: $nameWord)?\b""")
            val singleFullName = paragraphs.asSequence().flatMap { fullMention.findAll(it.text) }
                .map { it.value }.distinct().take(2).toList().singleOrNull()
            if (singleFullName != fullName) return@flatMap emptyList()
            val titledGiven = Regex(
                """\b(?:(?:[Tt]he )?[Hh]onou?rable|Sir|Lady|Dame|Lord)\s+$givenLiteral(?![\p{L}]| $nameWord)""",
            )
            val shortMention = Regex("""(?<![\p{L}])$givenLiteral(?![\p{L}]| $nameWord)""")
            if (paragraphs.none { shortMention.containsMatchIn(it.text) }) return@flatMap emptyList()
            val shortForms = listOf(given) + paragraphs.asSequence()
                .flatMap { titledGiven.findAll(it.text) }.map { it.value }.distinctBy(::titleNameKey).toList()
            val allForms = (shortForms + fullName).distinctBy(::titleNameKey)
            val keys = allForms.mapTo(mutableSetOf(), ::titleNameKey)
            val established = roster.filter { role ->
                (listOf(role.name) + role.aliases).any { titleNameKey(it) in keys }
            }
            if (established.size > 1) return@flatMap emptyList()
            val canonical = established.singleOrNull()?.name ?: fullName
            allForms.filter { titleNameKey(it) != titleNameKey(canonical) }
                .map { TitleNamePair(it, canonical) }
        }
    }

    private const val nameWord = """\p{Lu}[\p{L}'’\-]+"""

    private val personalTitle = Regex("""\b(?:Mr|Mrs|Miss|Ms|Dr)\.?\s+($nameWord)\b""")

    private val nameSpaces = Regex("""\s+""")

    private val nonGivenNames = setOf(
        "mr", "mrs", "miss", "ms", "dr", "the", "and", "but", "or", "yet", "so", "if", "when", "then", "now",
        "here", "there", "however", "only", "for", "from", "with", "of", "in", "by", "to", "at", "dear", "young", "old",
    )

    fun bindTitleNames(
        result: CompactStoryboardProtocol.Result,
        roster: List<BasicStoryboardSource.Actor>,
        confirmed: List<TitleNamePair>,
    ): CompactStoryboardProtocol.Result {
        if (confirmed.isEmpty()) return result
        val used = result.assignments.mapTo(mutableSetOf()) { it.roleNumber }
        val roles = result.roles.toMutableMap()
        var nextRole = maxOf(roster.size, roles.keys.maxOrNull() ?: 0) + 1
        val known = roster.mapIndexed { index, actor -> index + 1 to actor }.toMap()
        val names = known.mapValues { it.value.name } + roles.mapValues { it.value.name }
        val replacements = mutableMapOf<Int, Int>()
        for ((title, fullName) in confirmed) {
            val aliasKey = titleNameKey(title)
            val aliasNumbers = names.filter { (number, name) -> number in used && titleNameKey(name) == aliasKey }.keys
            if (aliasNumbers.isEmpty()) continue
            val canonicalKey = titleNameKey(fullName)
            val registered = known.entries.filter { (_, actor) ->
                (listOf(actor.name) + actor.aliases).any { titleNameKey(it) == canonicalKey }
            }
            if (registered.size > 1) continue
            val existing = registered.singleOrNull()?.key ?: roles.entries.firstOrNull { (_, role) ->
                !role.isGuest && titleNameKey(role.name) == canonicalKey
            }?.key
            val target = existing ?: nextRole.also { number ->
                nextRole++
                val gender = aliasNumbers.mapNotNull { roles[it]?.gender?.takeIf(String::isNotEmpty) }
                    .distinct().singleOrNull().orEmpty()
                roles[number] = CompactStoryboardProtocol.Role(fullName, gender, isTitle = false)
            }
            aliasNumbers.filter { it != target }.forEach { number -> replacements[number] = target }
        }
        if (replacements.isEmpty()) return result
        val assignments = result.assignments.map { assignment ->
            replacements[assignment.roleNumber]?.let { assignment.copy(roleNumber = it) } ?: assignment
        }
        return CompactStoryboardProtocol.Result(roles - replacements.keys, assignments)
    }

    fun isReportedContinuation(clause: String): Boolean {
        val report = clause.trim()
        return report.endsWith(',') && interleavedReportingClause.matches(report) && reportSubject(report) != null
    }

    fun missingQuoteCloseBeforeReport(text: String, contentStart: Int, nextOpening: Int): Int? {
        if (nextOpening - contentStart !in 8..500) return null
        val between = text.substring(contentStart, nextOpening).trimEnd()
        if (between.lastOrNull()?.let { it in ".—–" } != true) return null
        return quoteReportBoundary.findAll(between).firstNotNullOfOrNull { match ->
            val end = match.range.first + 1
            val report = between.substring(end).trim()
            (contentStart + end).takeIf {
                interleavedReportingClause.matches(report) && reportSubject(report) != null
            }
        }
    }

    fun resumedQuoteWithoutOpening(text: String, reportStart: Int, close: Int): Int? {
        if (text[close - 1] !in ".?!…") return null
        val separator = text.indexOf(';', reportStart)
        if (separator - reportStart !in 5..90 || separator >= close) return null
        val report = text.substring(reportStart, separator + 1).trim()
        if (!interleavedReportingClause.matches(report) || reportSubject(report) == null) return null
        var start = separator + 1
        while (start < close && text[start].isWhitespace()) start++
        return start.takeIf { resumedDirectSpeech.matchesAt(text, it) }
    }

    private fun isNamedPerson(label: String): Boolean =
        label !in pronouns && label.lowercase(Locale.ROOT) !in pronouns && properSubject.matches(label)

    fun labelledStageDialogue(paragraphs: List<ContextParagraph>): Map<Int, List<TextRange>> {
        val ordered = buildList {
            for (position in 0 until paragraphs.lastIndex) {
                val name = stageSpeakerHeading(paragraphs[position].text) ?: continue
                val row = paragraphs[position + 1]
                if (stageSpeakerHeading(row.text) == null && row.text.any(Char::isLowerCase)) {
                    add(Triple(position, name, row))
                }
            }
        }
        // Consecutive speaker labels require stage directions or explicit punctuation before
        // they establish the format. Later runs can introduce more speakers in that format.
        val runs = ordered.windowed(4).filter { run ->
            run.zipWithNext().all { (a, b) -> b.first == a.first + 2 } &&
                run.map { it.second }.distinct().size >= 2
        }
        if (runs.none { run ->
                run.any { scriptDirections.containsMatchIn(it.third.text) } ||
                    run.all { paragraphs[it.first].text.trimEnd().endsWith(':') }
            }
        ) return emptyMap()
        val confirmedNames = runs.asSequence().flatten().map { it.second }.toSet()
        return ordered.asSequence().filter { (_, name, _) -> name in confirmedNames }.mapNotNull { (_, _, row) ->
            val text = row.text
            val ranges = buildList {
                fun addSpeech(start: Int, end: Int) {
                    val speech = text.substring(start, end)
                    if (!speech.any(Char::isLetterOrDigit)) return
                    val head = start + speech.indexOfFirst { !it.isWhitespace() }
                    val tail = start + speech.trimEnd().length
                    add(TextRange(row.paragraphIndex, head, tail))
                }

                var cursor = 0
                for (direction in scriptDirections.findAll(text)) {
                    addSpeech(cursor, direction.range.first)
                    cursor = direction.range.last + 1
                }
                addSpeech(cursor, text.length)
            }
            ranges.takeIf { it.isNotEmpty() }?.let { row.paragraphIndex to it }
        }.toMap()
    }

    private fun stageSpeakerHeading(text: String): String? {
        val label = text.trim().removeSuffix(":")
        if (label.length !in 2..64 || !speakerLabelInCapitals.matches(label) ||
            theatricalSectionHeader.containsMatchIn(label)
        ) return null
        val shortened = label.replaceFirst(stageSpeakerHonorific, "")
        return shortened.lowercase(Locale.ROOT).split(' ').joinToString(" ") { it.replaceFirstChar(Char::titlecase) }
    }

    // Missing-quote repair needs only evidence of a reporting clause, never a guessed cast identity.
    private fun reportSubject(phrase: String): String? {
        val tail = phrase.trimStart().trimStart(',', '!', '?').trimStart().take(220)
        val inverted = verbBeforeSubject.find(tail)
        if (inverted != null) {
            val subject = tail.drop(inverted.range.last + 1).replaceFirst(personQualifier, "")
            if (subject.startsWith("the voice of ")) {
                val owner = subject.removePrefix("the voice of ")
                (formalDescription.find(owner) ?: properSubject.find(owner))?.let { return it.value }
            }
            return (reportedSpouse.find(subject) ?: possessiveNarratorRelative.find(subject)
                ?: formalDescription.find(subject) ?: subjectAtStart.find(subject) ?: properSubject.find(subject))?.value
        }
        val forward = spouseBeforeSpeech.find(tail) ?: possessiveNarratorRelativeBeforeSpeech.find(tail)
            ?: subjectBeforeVerb.find(tail) ?: individualGroupReporter.find(tail)
            ?: return breaksSilenceAfterSpeech.find(tail)?.groupValues?.get(1)
        if (speechWithNoFurtherWords.containsMatchIn(tail.drop(forward.range.last + 1))) return null
        return forward.groupValues[1]
    }

    fun leadingSpeechMissingOpening(text: String, start: Int): Int? {
        val close = text.indexOf('”', start)
        if (close - start !in 6..240 || text[close - 1] !in ".,!?—…" ||
            text.indexOf('“', start) in start until close
        ) return null
        val speaker = reportSubject(text.substring(close + 1)) ?: return null
        return (close + 1).takeIf { speaker !in pronouns && speaker.lowercase(Locale.ROOT) !in pronouns }
    }

    private val pronouns = setOf("he", "she", "I", "they", "it")

    private val selfIntroducedName = Regex(
        """(?:^|[“"‘])\s*(My name(?: is|['’]s)|This is)\s+($proper)(?=[,.!?”"’])""",
    )

    private val telephoneContext = Regex("""\b(?:telephone|receiver|other end of the (?:line|wire))\b""", RegexOption.IGNORE_CASE)

    private val asksCallersName = Regex("""^[“"‘]\s*Who (?:is (?:that|this|speaking|calling)|are you)\?[”"’]$""")

    private const val speechVerb =
        "(?:said|asked|replied|answered|cried|shouted|called|whispered|murmured|declared|continued|exclaimed|pursued|admitted|announced|insisted|observed|remarked|added|retorted|demanded|chanted|sang|piped|quavered|agreed|explained|groaned|grumbled|stammered|mumbled|muttered|yelled|questioned|responded|repeated|sighed|interjected|interposed|interrupted|assented|enquired|inquired|chirped|twittered|breathed|hissed|rasped|snapped|drawled|croaked|screamed|bayed)"

    private const val properWord = "\\p{Lu}[\\p{Ll}\\p{M}]+"

    private const val englishHonorific = "(?:Mr|Mrs|Ms|Dr|Miss|Lady|Sir|Captain|(?:the )?Honou?rable)"

    private const val properInitials = "(?:\\p{Lu}\\.\\s*){1,3}"

    private const val surnamePrefix = "(?:(?:St|Ste)\\.\\s+)?"

    private const val proper = "(?:$englishHonorific\\.?\\s+)?(?:$properInitials)?$surnamePrefix$properWord" +
        "(?:[ '’-]$surnamePrefix$properWord){0,2}"

    private const val descriptor = "(?:the|a|an|his|her|their)(?: [a-z][a-z'’\\-]*){1,9}"

    private const val formalWord = "$properWord(?:[-‐‑]$properWord)*(?:['’]s)?"

    private const val formalTitle = "$formalWord(?: (?:of (?:the )?|and |the )?$formalWord){0,4}"

    private const val formalSubject = "((?i:the|a|an)(?: [a-z-]+){0,2}) ($formalTitle)\\b(?!['’‐‑-])"

    private val formalDescription = Regex("^$formalSubject")

    private val speechWithNoFurtherWords = Regex(
        """^\s+(?:nothing(?: more)?|no more|not another word)(?=\s*[,.;!?]|$)""",
    )

    private val interleavedReportingClause = Regex(
        """^(?:,?\s*)?(?:(?:I|he|she|they|my companion|$proper|$descriptor|$formalSubject)\s+$speechVerb|""" +
            """$speechVerb\s+(?:I|he|she|they|my companion|$proper|$descriptor|$formalSubject))""" +
            """[^.!?;]{0,80}[,;.]?$""",
    )

    private val quoteReportBoundary = Regex("""[,!?]\s+(?=\p{L})""")

    private val resumedDirectSpeech = Regex(
        """(?:(?:but|and|so|then)\s+)?(?:I|we|you|my|our|your)\b""", RegexOption.IGNORE_CASE,
    )

    private val personQualifier = Regex("""^(?:old|young|dear)\s+""")

    private val speakerLabelInCapitals = Regex("""[A-Z][A-Z'’.-]*(?: [A-Z][A-Z'’.-]*){0,5}""")

    private val theatricalSectionHeader = Regex("""^(?:ACT|SCENE|CHAPTER|BOOK|PART|INTERLUDE|CURTAIN|END|THE END)\b""")

    private val stageSpeakerHonorific = Regex("""^(?:THE )?(?:HONOU?RABLE|REVEREND) """)

    private val scriptDirections = Regex(
        """\((?:(?:He|She|They|$proper) (?:bowed|rang|rose|retired|entered|left|drew|walked|turned|sat|stood|went|took|proceeded|smiled|paused)|""" +
            """Turning|Rising|Looking|Entering|Exiting|Laughing|Aside|Silence|Pause)\b[^()]*\)|""" +
            """\[(?:[A-Za-z-]+ ){0,3}(?:laughter|applause|clapping|titter|silence|pause|coughs|groans)[.!]?\]""",
    )

    private val honorific = Regex("""^$englishHonorific\.?\s+""")

    private const val narratorRelative = "(?i:my|our) (?:friend|neighbor|neighbour|host|cousin|brother|sister|uncle|aunt)" +
        "['’]s (?:wife|husband|sister|brother|father|mother|daughter|son)"

    private val possessiveNarratorRelative = Regex("""^$narratorRelative\b""")

    private val possessiveNarratorRelativeBeforeSpeech = Regex("""^($narratorRelative) ($speechVerb)\b""")

    private val reportedSpouse = Regex("""^($proper)['’]s (husband|wife)\b""")

    private val spouseBeforeSpeech = Regex("""^((?:$proper)['’]s (?:husband|wife)) ($speechVerb|began(?=[.!;,]|$))\b""")

    private val breaksSilenceAfterSpeech = Regex("""^($descriptor|$proper|he|she)(?: at last| finally| then)? broke (?:the|a) silence(?=[,.!?;—]|$)""")

    private val properSubject = Regex("^$proper")

    private val subjectAtStart = Regex("^(?:$descriptor|my companion\\b|he\\b|she\\b|I\\b|they\\b|it\\b|everybody\\b|everyone\\b)")

    private val verbBeforeSubject = Regex("^($speechVerb)\\s+")

    private val subjectBeforeVerb = Regex(
        "^($descriptor|my companion|$proper|he|she|I|they|it)(?:\\s+had)?\\s+($speechVerb)\\b",
    )

    private val individualGroupReporter = Regex("""^(one of (?:the|those) (?:[a-z-]+ ){0,8}[a-z-]+)\s+($speechVerb)\b""")
}
