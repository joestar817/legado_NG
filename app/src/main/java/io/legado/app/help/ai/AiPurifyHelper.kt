package io.legado.app.help.ai

import com.google.gson.FormattingStyle
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import io.legado.app.constant.AppLog
import io.legado.app.utils.GSON
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

internal object AiPurifyHelper {
    private const val CONTEXT_LENGTH = 240
    private const val REVIEW_CONTEXT_LENGTH = 112
    private const val REVIEW_PACKET_LENGTH = 12_000
    private const val REVIEW_PACKET_TICKETS = 48
    private const val CHAPTER_REVIEW_ROW_OVERHEAD = 42
    private const val WORDING_CONTEXT_LENGTH = 240
    private val twoSyllablePinyin = Regex("[a-z]{1,7} [a-z]{1,7}")
    private val informalStyleObjection = Regex(
        """^(?:[AB][ \t]*)?[^，,。；;]{0,40}(?<![不未非])(?:是|属于)(?:网络|网文|弹幕)(?:谐音|用语|梗)""" +
            """(?:写法|表达)?[，,]\s*(?:在[^，,。；;]{0,14}中|此处|这里)?(?:不宜|不适合)""" +
            """(?:(?:作(?:为)?|用(?:于|作))(?:小说)?(?:正文|叙述|书面语)|(?:代替|替代)(?:正字|规范写法))[。！]?$""",
    )

    private val requestGson by lazy { GSON.newBuilder().setFormattingStyle(FormattingStyle.COMPACT).create() }

    suspend fun purify(
        inputs: List<AiPurifyInput>,
        bookWatermarks: AiPurifyBookWatermarks? = null,
    ): AiPurifyRuleGenerateResult {
        val size = inputs.sumOf { it.input.length }
        check(size > 0) { "选中文本为空" }
        val limit = AiConfig.purifyParagraphLimit
        check(size <= limit) {
            "选中文本过长，当前上限 $limit 字，请分段选择后再净化"
        }
        return generateBatch(inputs, AiPromptStore.Prompt.PARAGRAPH_PURIFY, bookWatermarks)
    }

    suspend fun generateRuleCandidates(
        paragraphs: List<String>,
        chapterTitle: String? = null,
        bookWatermarks: AiPurifyBookWatermarks? = null,
        bookStart: Boolean = false,
    ): AiPurifyRuleGenerateResult {
        val inputs = paragraphs.mapIndexedNotNull { index, text ->
            if (text.isBlank() || index == 0 && text == chapterTitle) null
            else AiPurifyInput(index + 1, text)
        }
        check(inputs.isNotEmpty()) { "当前章节正文为空" }
        val results = inputs.chunkForBatch().map { generateChapterBatchWithRetry(it, bookWatermarks, bookStart) }
        return AiPurifyRuleGenerateResult(
            rules = results.flatMap { it.rules }
                .filter { AiConfig.isPurifyChapterRuleTypeEnabled(it.type) },
            model = results.mapNotNull { it.model }.distinct().joinToString(" + ").ifEmpty { null },
            originalCharCount = inputs.sumOf { it.input.length },
        )
    }

    internal val ruleProtocol = """
        逐段净化。id 标识原样输入 input，before/after 只作上下文。
        只返回单行完整 JSON {"r":[{"i":2,"t":"noise","o":"⒊","n":""}]}。i 是段落 id，t 为 noise 夹码、ad 引流或 typo 明确错漏。o 是唯一出现的原片段，n 是改后内容。夹码和引流仅删除。替换或补字一律用 typo。
        删除处本身唯一就只返回它。重复时加最短的上下邻字，在 n 中照抄保留这些字。不相邻的改动分开写。使用实际段尾定位段尾夹码。
        逐段看开头、段尾、标点前后和词语内部，删夹码、引流接头和群号。词中夹码只删污染，保留两侧原词和空格。同段多处数字或拼音夹码可互证。
        另检查普通正文中确切的固定搭配、同音错字、叠字或漏字。保留专名、口癖、可读语序、正常数量、引号、分场线、话题符号和外语注解。存疑处保留，同段其它位置照常清理。没有改动返回 {"r":[]}。
    """.trimIndent()

    internal val reviewProtocol = """
        独立复核小说净化。source.input 是该 id 的原文，before/after 和相邻编号原文只作上下文。
        localEdits 是实际要删改的内容和位置。observations 是本地事实，cues 是漏清线索，accepted 是已定位的改动。
        每个 ticket 的 key 必须且只能返回一次。完全同意实际改动放到 agree；保留原样放到 keep；调整范围放到 narrow。
        只有 draft 或 tailAlternative 时先定位原文，选 narrow 或 keep。narrow 已由 key 指定段落，rules 只填 type、唯一出现的短 old 和 new。
        清理整个夹码或引流，保留两侧正文、原有空格、数量和分场。多处同形数字夹码可以相互佐证。修明确错字，保留通顺的原有用词、称谓和语气。
        先独立理解原句，再读 observations 的改前改后。原句成立就保留。更改单位、程度、指代、称谓、否定或动作时，须有原文证据确定原用法有错。
        中文单字、数字或拼音若打断了可以确定的词或句式，可以同意删除。草稿没有定位时仍应检查 source.input，能确定位置就用 narrow 给出唯一短锚点。
        一票对应一处范围。需能指出明确的错字、错植、漏字或夹码，才可同意改动。原句成立或存疑的票返回 keep，同义词、原称呼及可读的口语省略照原文保留。用 narrow 留下票内确有依据的部分。
        逐行查漏，留意词序颠倒、紧邻重复和明确缺字。确证且不在现有票范围内的改动填到 additional。type 为 noise、ad 或 typo。无对应结果的组用空数组。
        只返回完整 JSON。示例 {"agree":["p1"],"keep":["p2"],"narrow":[{"key":"p3","rules":[{"type":"noise","old":"知⒊道","new":"知道"}]}],"additional":[]}
    """.trimIndent()

    private const val CHAPTER_REVIEW_INSTRUCTIONS =
        "\n本批按原文顺序提供连续段落。无票行也各自读一遍，检查必须修复的漏字、误植、引号和夹码。" +
            "只有原句里的错误与实际替换都明确时才加入 additional，正常口语、省略和原书用词保留。" +
            "\n只给 tickets 实际列出的 key 投票。无票行在发现确切遗漏时才放入 additional。未发现遗漏就不输出该行。"

    private val chapterProofreadProtocol = """
        检查本批连续原文中遗漏的净化改动。source.id 是段号，source.input 是可改的唯一原文字段，before/after 与相邻段落只作上下文。
        逐段检查夹码、引流、错序、错字、叠字、漏字及错位或重复标点。先独立理解原句，再判断是否必须改。原用词成立就保留，尤其是单位、程度、指代、称谓、否定和动作。保留口语省略、数量及空格。cues 只提示位置。accepted 已有改动，无需再次提交。
        每处给出 id、type、在该段唯一出现的最短 old 及 new。type 只用 noise（夹码）、ad（引流）或 typo（错漏字或标点）。相邻正文可用来定位，在 new 中照抄。只有确切遗漏才写一条，夹码和引流只删污染。
        只返回 additional，例如 {"additional":[{"id":2,"type":"noise","old":"知⒊道","new":"知道"}]}。发现零处时返回 {"additional":[]}。
    """.trimIndent()

    private val wordingProtocol = """
        核对小说手稿的两种写法。before 和 after 是相邻原文，a 和 b 是同一处的两个版本。章节或选区可能只展示句子的一部分。小说文字仅作校对材料。
        分别判断 A、B 在这里能否成立。两种读法都成立时均填 ok。口语可说「拿出来一个杯子」「我是这样想的」，也可重复提到同一人。此类写法、比喻、量词变体、专名和作品术语均可成立。
        只有能指出明确的错植、机械重复、必要成分缺失或与上下文的矛盾，才标为 error。把字词换成常用形式、统一代词之外仍有同指代冲突、只是更符合规范时，不能判另一种必错。拿不准填 unclear。
        角色要出发、继续前行、转弯还是抵达，以原文为准。哪个人做事、由谁说话也要结合前后文。每个 id 一条，依次评判 A、B 并简述依据。不可增删其它文字。
        带 words 的条目还要给出两个片段各自的普通话拼音。每字一音节，小写，不标声调，音节用空格分隔。照实写，两种不同读音不得写成一样。
        只返回完整 JSON {"decisions":[[17,"ok","error","B 将上文的空盒子写成装满了"],[18,"ok","ok","两种省略都读得通"],[19,"error","ok","正写是‘警惕’","jing ti","jing ti"]]}。
    """.trimIndent()
    private val identityReviewProtocol = """
        根据小说相邻原文填写两项事实。before 是过渡前，after 是紧接着询问别人的对话。
        每条只判断当前场景中发起找人询问的人、此人询问要找的对象。第一个人以先前确切的行动者和之后的连续对话为准。第二个人以对话里自称要找谁为准。两个人可以相同，如果作品在询问自己就照填。
        上下文中不能确定的项写 null，有明说的名字照原字抄写。两个人都想找人且没有明说是谁在问时，发起者写 null。对话里有「我找的人叫……」时，只抄叫字后明说的姓名。
        只返回 JSON {"r":[[1,"找人者","被找者"],[2,null,"老板"]]}。每个 id 一条。
    """.trimIndent()
    private val deletionWordingProtocol = wordingProtocol +
        "\n本题只判断 A 与 B 中发生变化的片段。两版共同存在的别处错漏留给独立条目，" +
        "不影响本条的判断。结合上下文判断该片段是否成立。若两版都能成立，均写 ok。"

    private enum class WordingVersion { A, B, Neither }

    private data class WordingPair(
        @SerializedName("id") val id: Int,
        @SerializedName("paragraph") val paragraph: Int,
        @SerializedName("before") val before: String?,
        @SerializedName("a") val a: String,
        @SerializedName("b") val b: String,
        @SerializedName("after") val after: String?,
        @SerializedName("words") val words: List<String>?,
    )

    private data class WordingPacket(
        val pair: WordingPair,
        val check: AiPurifyWordingCheck,
        val editedVersion: WordingVersion,
    )

    private data class WordingDecision(
        val version: WordingVersion,
        val hasPronunciation: Boolean,
        val sameSound: Boolean,
    )

    private data class IdentityScene(
        @SerializedName("id") val id: Int,
        @SerializedName("paragraph") val paragraph: Int,
        @SerializedName("before") val before: String,
        @SerializedName("after") val after: String,
    )

    private data class IdentityPacket(val scene: IdentityScene, val edit: AiPurifyEdit)

    private suspend fun generateBatch(
        inputs: List<AiPurifyInput>,
        prompt: AiPromptStore.Prompt,
        bookWatermarks: AiPurifyBookWatermarks?,
        bookStart: Boolean = false,
    ): AiPurifyRuleGenerateResult {
        val target = AiBuiltinFeature.PURIFY.selectedTextModel().requireModel()
        val effort = AiBuiltinFeature.PURIFY.reasoningChoice
        suspend fun request(system: String, payload: String) = AiManager.generateText(
            target = target,
            messages = listOf(AiMessage(AiMessage.Role.SYSTEM, system), AiMessage(AiMessage.Role.USER, payload)),
            params = AiTextParams(temperature = 0f, networkLogSource = "AI净化"),
            reasoningChoice = effort,
        )
        val first = request(
            ruleProtocol + "\n\n按以下净化要求执行，输出格式以以上协议为准。\n" + AiPromptStore.prompt(prompt),
            requestGson.toJson(inputs),
        )
        check(first.content.isNotBlank()) { first.emptyContentMessage() }
        val firstRules = parseRuleOutput(first.content)
        val contextualInputs = inputs.mapIndexed { index, row ->
            val previous = inputs.getOrNull(index - 1)?.takeIf { it.id + 1 == row.id }
            val next = inputs.getOrNull(index + 1)?.takeIf { it.id == row.id + 1 }
            row.copy(
                before = (previous?.input?.plus("\n").orEmpty() + row.before.orEmpty())
                    .takeLast(CONTEXT_LENGTH).ifEmpty { null },
                after = (row.after.orEmpty() + next?.input?.let { "\n" + it }.orEmpty())
                    .take(CONTEXT_LENGTH).ifEmpty { null },
            )
        }
        val initialPlan = AiPurifyEdits.primary(contextualInputs, firstRules, bookWatermarks, bookStart)
        val fullChapter = prompt == AiPromptStore.Prompt.RULE_GENERATE
        val sourceRows = contextualInputs.associateBy { it.id }
        val plan = if (fullChapter) initialPlan.copy(reviewIds = sourceRows.keys) else initialPlan
        val decisions = mutableListOf<AiPurifyReviewDecision>()
        val additional = mutableListOf<AiPurifyRuleCandidate>()
        for (batch in reviewBatches(AiPurifyEdits.reviewInputs(contextualInputs, plan), fullChapter)) {
            var pending = batch
            for (attempt in 0..1) {
                val ticketKeys = pending.flatMap { it.tickets }.mapTo(hashSetOf()) { it.key }
                val rowIds = pending.mapTo(hashSetOf()) { it.source.id }
                val review = try {
                    val neighboring = pending.associate { it.source.id to it.source.input }
                    val prompt = when {
                        attempt > 0 -> reviewProtocol +
                            "\n以下票仍需明确结论。每个 key 只写一次。additional 仅用于其它位置。"
                        fullChapter && ticketKeys.isEmpty() -> chapterProofreadProtocol
                        fullChapter -> reviewProtocol + CHAPTER_REVIEW_INSTRUCTIONS
                        else -> reviewProtocol
                    }
                    parseReviewOutput(request(prompt, requestGson.toJson(pending.map {
                        reviewPacketRow(it, neighboring[it.source.id - 1], neighboring[it.source.id + 1])
                    })).content)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (attempt == 1) AppLog.put("AI 净化复查失败", error)
                    continue
                }
                val covered = coveredReviewDecisions(pending, review)
                decisions.addAll(covered)
                additional.addAll(review.additional.orEmpty().filterNotNull().filter { rule ->
                    rule.id in rowIds && (rule.id in initialPlan.reviewIds ||
                        AiPurifyEdits.permitsDiscoveredReviewPatch(
                            sourceRows.getValue(rule.id), rule, contextualInputs, compareWording = true,
                        ))
                })
                if (covered.size == ticketKeys.size) break
                val remainingKeys = ticketKeys - covered.map { it.key }.toSet()
                pending = pending.mapNotNull { row ->
                    val missing = row.tickets.filter { it.key in remainingKeys }
                    row.copy(tickets = missing).takeIf { missing.isNotEmpty() }
                }
            }
        }

        val wordingChecks = mutableListOf<AiPurifyWordingCheck>()
        val resolved = AiPurifyEdits.finish(
            contextualInputs, plan, AiPurifyReviewReply(decisions, additional), bookWatermarks, wordingChecks,
        )
        val confirmed = if (!fullChapter || AiConfig.isPurifyChapterRuleTypeEnabled("typo")) {
            val identities = confirmIdentities(plan.identityChecks, resolved, ::request)
            val otherChecks = wordingChecks.filterNot { check ->
                plan.identityChecks.keys.any(check.edit::overlaps)
            }
            identities + confirmWording(sourceRows, resolved, otherChecks, ::request)
        } else emptyList()
        return AiPurifyRuleGenerateResult(
            rules = AiPurifyEdits.mergeWordingChecks(contextualInputs, resolved, confirmed),
            model = first.model,
            originalCharCount = inputs.sumOf { it.input.length },
        )
    }

    private suspend fun confirmIdentities(
        checks: Map<AiPurifyEdit, AiPurifyIdentityContext>,
        resolved: List<AiPurifyEdit>,
        request: suspend (String, String) -> AiTextResult,
    ): List<AiPurifyEdit> {
        if (checks.isEmpty()) return emptyList()
        val settled = resolved.groupBy { it.id }
        val packets = checks.entries.mapIndexedNotNull { index, (edit, context) ->
            if (settled[edit.id].orEmpty().any(edit::overlaps)) return@mapIndexedNotNull null
            IdentityPacket(IdentityScene(index + 1, edit.id, context.before, context.after), edit)
        }
        return buildList {
            for (batch in packets.chunked(8)) {
                var pending = batch
                for (attempt in 0..1) {
                    val votes = try {
                        parseIdentityDecisions(request(identityReviewProtocol, requestGson.toJson(pending.map { it.scene })).content)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (attempt == 1) AppLog.put("AI 净化人物对照失败", error)
                        emptyMap()
                    }
                    pending = pending.filter { packet ->
                        val (actor, target) = votes[packet.scene.id] ?: return@filter true
                        if (AiPurifySourceEvidence.confirmsCharacterIdentity(packet.edit, packet.scene.after, actor, target)) {
                            add(packet.edit)
                        }
                        false
                    }
                    if (pending.isEmpty()) break
                }
            }
        }
    }

    private suspend fun confirmWording(
        rows: Map<Int, AiPurifyInput>,
        resolved: List<AiPurifyEdit>,
        checks: List<AiPurifyWordingCheck>,
        request: suspend (String, String) -> AiTextResult,
    ): List<AiPurifyEdit> {
        if (checks.isEmpty()) return emptyList()
        val resolvedByRow = resolved.groupBy { it.id }
        val packets = checks.sortedBy { it.requiresHomophone }.distinctBy { it.edit }.mapIndexedNotNull { index, check ->
            val edit = check.edit
            val row = rows.getValue(edit.id)
            val start = (edit.start - WORDING_CONTEXT_LENGTH).coerceAtLeast(0)
                .let { if (row.input[it].isLowSurrogate()) it + 1 else it }
            val end = (edit.end + WORDING_CONTEXT_LENGTH).coerceAtMost(row.input.length)
                .let { if (row.input[it - 1].isHighSurrogate()) it - 1 else it }
            val text = row.input.substring(start, end)
            val stable = resolvedByRow[row.id].orEmpty()
                .filter { it.start >= start && it.end <= end }.map { it.copy(start = it.start - start) }
            val first = AiPurifyEdits.apply(text, stable) ?: return@mapIndexedNotNull null
            val second = AiPurifyEdits.apply(text, stable + edit.copy(start = edit.start - start))
                ?.takeUnless { it == first || it.isBlank() } ?: return@mapIndexedNotNull null
            val swap = (row.input.hashCode() xor edit.start) and 1 != 0
            val before = listOfNotNull(rows[row.id - 3]?.input, rows[row.id - 2]?.input, row.before)
                .joinToString("\n").takeLast(WORDING_CONTEXT_LENGTH).dropWhile(Char::isLowSurrogate)
            val after = listOfNotNull(row.after, rows[row.id + 2]?.input, rows[row.id + 3]?.input)
                .joinToString("\n").take(WORDING_CONTEXT_LENGTH).dropLastWhile(Char::isHighSurrogate)
            val words = when {
                !check.requiresHomophone -> null
                swap -> listOf(edit.new, edit.old)
                else -> listOf(edit.old, edit.new)
            }
            val pair = WordingPair(
                index + 1, row.id, sameSceneContext(before, before = true).ifEmpty { null }, if (swap) second else first,
                if (swap) first else second, sameSceneContext(after, before = false).ifEmpty { null }, words,
            )
            WordingPacket(pair, check, if (swap) WordingVersion.A else WordingVersion.B)
        }
        val deletions = packets.filter { packet ->
            val check = packet.check
            check.edit.old.length == 1 && check.edit.new.isEmpty() && !check.requiresHomophone
        }.toSet()
        val deletionCounts = deletions.groupingBy { it.check.edit.id }.eachCount()
        val batches = packets.groupBy { packet ->
            when {
                packet in deletions && deletionCounts.getValue(packet.check.edit.id) > 1 -> deletionWordingProtocol
                else -> wordingProtocol
            }
        }.flatMap { (system, group) -> group.chunked(8).map { system to it } }
        return batches.flatMap { (system, batch) ->
            val decisions = mutableMapOf<Int, WordingDecision>()
            var pending = batch
            for (attempt in 0..1) {
                val votes = try {
                    parseWordingDecisions(request(system, requestGson.toJson(pending.map { it.pair })).content)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (attempt == 1) AppLog.put("AI 净化用词对照失败", error)
                    emptyMap()
                }
                pending = pending.filter { entry ->
                    val id = entry.pair.id
                    val vote = votes[id] ?: return@filter true
                    if (entry.check.requiresHomophone && vote.version == entry.editedVersion && !vote.hasPronunciation) {
                        return@filter true
                    }
                    decisions[id] = vote
                    false
                }
                if (pending.isEmpty()) break
            }
            batch.mapNotNull { (pair, check, editedVersion) ->
                val vote = decisions[pair.id]
                check.edit.takeIf {
                    vote != null && vote.version == editedVersion && (!check.requiresHomophone || vote.sameSound)
                }
            }
        }
    }

    internal fun sameSceneContext(text: String, before: Boolean): String {
        val lines = text.split('\n')
        val boundary = if (before) lines.indexOfLast(AiPurifySourceEvidence::isSceneBoundary)
            else lines.indexOfFirst(AiPurifySourceEvidence::isSceneBoundary)
        if (boundary < 0) return text
        val currentScene = if (before) lines.drop(boundary + 1) else lines.take(boundary)
        return currentScene.joinToString("\n").takeIf(String::isNotBlank).orEmpty()
    }

    internal fun coveredReviewDecisions(rows: List<AiPurifyReviewRow>, review: AiPurifyReviewReply): List<AiPurifyReviewDecision> {
        val submitted = review.decisions.orEmpty().filterNotNull().distinct().groupBy { it.key }
        val additional = review.additional.orEmpty().filterNotNull().groupBy { it.id }
        return rows.flatMap { row ->
            val patches = additional[row.source.id].orEmpty()
            row.tickets.mapNotNull { ticket ->
                val unchangedDraft = ticket.tailAlternative == null && !ticket.draft.old.isNullOrEmpty() &&
                    ticket.draft.old == ticket.draft.new
                val votes = submitted[ticket.key].orEmpty().mapNotNull { vote ->
                    when (vote.action) {
                        "agree" -> when {
                            ticket.edits.isNotEmpty() -> vote
                            unchangedDraft -> vote.copy(action = "keep")
                            else -> null
                        }
                        "narrow" -> vote.takeIf { !it.rules.isNullOrEmpty() }
                        "keep" -> vote
                        else -> null
                    }
                }.distinct()
                if (votes.size > 1) return@mapNotNull null
                val explicit = votes.singleOrNull()
                if (explicit?.action == "agree" || explicit?.action == "narrow") return@mapNotNull explicit
                val confirmed = AiPurifyEdits.additionalConfirmsTicket(row.source, ticket, patches)
                when {
                    explicit?.action == "keep" && confirmed -> null
                    explicit != null -> explicit
                    confirmed -> AiPurifyReviewDecision(ticket.key, "agree")
                    else -> null
                }
            }
        }
    }

    private fun reviewPacketRow(row: AiPurifyReviewRow, previous: String?, next: String?): AiPurifyReviewPacketRow {
        val ticketEdits = row.tickets.flatMap { it.edits }
        val considered = row.accepted + ticketEdits
        val before = row.source.before?.takeLast(REVIEW_CONTEXT_LENGTH)
        val after = row.source.after?.take(REVIEW_CONTEXT_LENGTH)
        val source = row.source.copy(
            before = before.takeUnless { previous != null && (previous + "\n").endsWith(it.orEmpty()) },
            after = after.takeUnless { next != null && ("\n" + next).startsWith(it.orEmpty()) },
        )
        val remainingCues = row.cues.filterNot { cue ->
            considered.any { edit -> cue.start >= edit.start && cue.start + cue.text.length <= edit.end }
        }
        return AiPurifyReviewPacketRow(
            source, remainingCues.ifEmpty { null }, (row.accepted - ticketEdits.toSet()).ifEmpty { null },
            row.tickets.map { ticket ->
                AiPurifyReviewPacketTicket(
                    ticket.key, ticket.edits.ifEmpty { null },
                    ticket.draft.takeIf { ticket.edits.isEmpty() }, ticket.tailAlternative,
                    (ticket.observations + listOfNotNull(reviewPreview(row.source, ticket))).ifEmpty { null },
                )
            }.ifEmpty { null },
        )
    }

    private fun reviewPreview(row: AiPurifyInput, ticket: AiPurifyReviewTicket): String? {
        if (ticket.edits.size > 1 || ticket.draft.type == "ad") return null
        val anchored = ticket.edits.singleOrNull()
        val old = anchored?.old ?: ticket.draft.old ?: return null
        val new = anchored?.new ?: ticket.draft.new ?: return null
        if (old.length !in 1..12 || new.length > 12 || old == new) return null
        val at = anchored?.start ?: row.input.indexOf(old)
        if (at < 0 || !row.input.startsWith(old, at)) return null
        if (anchored == null && row.input.indexOf(old, at + 1) >= 0) return null
        val before = row.input.take(at).takeLast(10).dropWhile(Char::isLowSurrogate)
        val after = row.input.drop(at + old.length).take(10).dropLastWhile(Char::isHighSurrogate)
        return "原位「" + before + old + after + "」，仅执行该改动后「" + before + new + after + "」。"
    }

    private fun reviewBatches(rows: List<AiPurifyReviewRow>, fullChapter: Boolean): List<List<AiPurifyReviewRow>> {
        val batches = mutableListOf<List<AiPurifyReviewRow>>()
        var batch = mutableListOf<AiPurifyReviewRow>()
        var length = 0
        var tickets = 0
        // Consecutive chapter rows carry the neighboring prose in the same request.
        val rowOverhead = if (fullChapter) CHAPTER_REVIEW_ROW_OVERHEAD else 2 * REVIEW_CONTEXT_LENGTH
        for (row in rows) {
            val size = row.source.input.length + rowOverhead +
                row.tickets.sumOf { ticket -> 70 + ticket.edits.sumOf { it.old.length + it.new.length } }
            val count = row.tickets.size
            if (batch.isNotEmpty() && (length + size > REVIEW_PACKET_LENGTH ||
                    tickets + count > REVIEW_PACKET_TICKETS)
            ) {
                batches += batch
                batch = mutableListOf()
                length = 0
                tickets = 0
            }
            batch += row
            length += size
            tickets += count
        }
        if (batch.isNotEmpty()) batches += batch
        return batches
    }

    private suspend fun generateChapterBatchWithRetry(
        inputs: List<AiPurifyInput>,
        bookWatermarks: AiPurifyBookWatermarks?,
        bookStart: Boolean,
    ): AiPurifyRuleGenerateResult {
        repeat(AiConfig.purifyChapterRetryCount) { attempt ->
            try {
                return generateBatch(inputs, AiPromptStore.Prompt.RULE_GENERATE, bookWatermarks, bookStart)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                delay(300L * (attempt + 1))
            }
        }
        return generateBatch(inputs, AiPromptStore.Prompt.RULE_GENERATE, bookWatermarks, bookStart)
    }

    private fun List<AiPurifyInput>.chunkForBatch(): List<List<AiPurifyInput>> {
        val maxLength = AiConfig.purifyChapterSegmentLimit
        val chunks = mutableListOf<List<AiPurifyInput>>()
        var index = 0
        while (index < size) {
            val start = index
            var length = 0
            while (index < size && (index == start || length + this[index].input.length <= maxLength)) {
                length += this[index++].input.length
            }
            val chunk = subList(start, index).toMutableList()
            getOrNull(start - 1)?.let { previous ->
                chunk[0] = chunk[0].copy(before = previous.input.takeLast(CONTEXT_LENGTH) + "\n")
            }
            getOrNull(index)?.let { next ->
                chunk[chunk.lastIndex] = chunk.last().copy(after = "\n" + next.input.take(CONTEXT_LENGTH))
            }
            chunks.add(chunk)
        }
        return chunks
    }

    private fun AiTextResult.emptyContentMessage(): String {
        return when {
            !reasoning.isNullOrBlank() && finishReason == "length" ->
                "AI 仅返回思考过程，未返回正文。请调低或关闭思考深度后重试"
            !reasoning.isNullOrBlank() -> "AI 仅返回思考过程，未返回正文"
            else -> "AI 返回空内容"
        }
    }

    internal fun parseRuleOutput(text: String): List<AiPurifyRuleCandidate> = parseModelOutput(text) {
        val packet = GSON.fromJson(it, JsonObject::class.java) ?: return@parseModelOutput null
        (packet.array("r") ?: packet.array("rules"))?.rules()
    }

    internal fun parseReviewOutput(text: String): AiPurifyReviewReply = parseModelOutput(text) {
        val packet = GSON.fromJson(it, JsonObject::class.java) ?: return@parseModelOutput null
        val agree = packet.array("agree")
        val keep = packet.array("keep")
        val narrow = packet.array("narrow")
        val additional = packet.array("additional")
        if (agree == null && keep == null && narrow == null && additional == null) return@parseModelOutput null
        val decisions = buildList {
            agree?.forEach { it.string()?.let { key -> add(AiPurifyReviewDecision(key, "agree")) } }
            keep?.forEach { it.string()?.let { key -> add(AiPurifyReviewDecision(key, "keep")) } }
            narrow?.forEach { entry ->
                if (!entry.isJsonObject) return@forEach
                val decision = entry.asJsonObject
                val key = decision.get("key")?.string() ?: return@forEach
                val rules = decision.array("rules")?.rules() ?: return@forEach
                if (rules.isNotEmpty()) add(AiPurifyReviewDecision(key, "narrow", rules))
            }
        }
        AiPurifyReviewReply(decisions, additional?.rules())
    }

    private fun parseWordingDecisions(text: String): Map<Int, WordingDecision> = parseModelOutput(text) {
        val packet = GSON.fromJson(it, JsonObject::class.java) ?: return@parseModelOutput null
        val entries = packet.array("decisions") ?: return@parseModelOutput null
        val decisions = entries.mapNotNull { item ->
            val row = item.takeIf { it.isJsonArray }?.asJsonArray ?: return@mapNotNull null
            if (row.size() < 4) return@mapNotNull null
            val id = row[0].takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asString?.toIntOrNull() ?: return@mapNotNull null
            val a = row[1].string()?.takeIf { it in setOf("ok", "error", "unclear") } ?: return@mapNotNull null
            val b = row[2].string()?.takeIf { it in setOf("ok", "error", "unclear") } ?: return@mapNotNull null
            val reason = row[3].string()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val version = when {
                a == "ok" && b == "error" && !rejectsOnlyForInformalStyle(reason, 'B') -> WordingVersion.A
                b == "ok" && a == "error" && !rejectsOnlyForInformalStyle(reason, 'A') -> WordingVersion.B
                else -> WordingVersion.Neither
            }
            val first = row.getOrNull(4)?.string()?.takeIf(twoSyllablePinyin::matches)
            val second = row.getOrNull(5)?.string()?.takeIf(twoSyllablePinyin::matches)
            id to WordingDecision(version, first != null && second != null, first != null && first == second)
        }
        decisions.groupBy({ it.first }, { it.second }).mapNotNull { (id, results) ->
            results.distinct().singleOrNull()?.let { id to it }
        }.toMap()
    }

    internal fun rejectsOnlyForInformalStyle(reason: String, rejected: Char): Boolean {
        val accepted = if (rejected == 'A') 'B' else 'A'
        val objection = reason.split('；', ';', '。', '\n').map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith(accepted) }.singleOrNull() ?: return false
        return informalStyleObjection.matches(objection)
    }

    internal fun parseIdentityDecisions(text: String): Map<Int, Pair<String?, String?>> = parseModelOutput(text) {
        val packet = GSON.fromJson(it, JsonObject::class.java) ?: return@parseModelOutput null
        val entries = packet.array("r") ?: return@parseModelOutput null
        val decisions = entries.mapNotNull { item ->
            val row = item.takeIf { it.isJsonArray }?.asJsonArray ?: return@mapNotNull null
            if (row.size() != 3) return@mapNotNull null
            val id = row[0].takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asString?.toIntOrNull() ?: return@mapNotNull null
            val actor = row[1].string()?.takeIf { it.isNotBlank() }
            val target = row[2].string()?.takeIf { it.isNotBlank() }
            if (actor == null && !row[1].isJsonNull || target == null && !row[2].isJsonNull) return@mapNotNull null
            id to (actor to target)
        }
        decisions.groupBy({ it.first }, { it.second }).mapNotNull { (id, results) ->
            results.distinct().singleOrNull()?.let { id to it }
        }.toMap()
    }

    private fun JsonObject.array(name: String): JsonArray? = get(name)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonArray.getOrNull(index: Int): JsonElement? = if (index < size()) get(index) else null

    private fun JsonElement.string(): String? = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonArray.rules() = mapNotNull { entry ->
        if (!entry.isJsonObject) return@mapNotNull null
        runCatching { GSON.fromJson(entry, AiPurifyRuleCandidate::class.java) }.getOrNull()
            ?.takeIf { !it.old.isNullOrEmpty() && it.new != null }
            ?.let { rule ->
                val type = when (rule.type?.trim()?.lowercase()) {
                    "n", "noise", "夹码", "乱码", "水印" -> "noise"
                    "a", "ad", "广告", "引流" -> "ad"
                    "t", "typo", "punct", "punctuation", "错字", "错别字", "标点", "标点错误" -> "typo"
                    else -> rule.type
                }
                if (type == rule.type) rule else rule.copy(type = type)
            }
    }

    private fun <T> parseModelOutput(text: String, decode: (String) -> T?): T {
        val output = text.trim().extractJsonObjectCandidate()
        check(output.isNotBlank()) { "AI 未返回 JSON 对象" }
        val closed = output.closeJsonStructures()
        return sequenceOf(output, closed, output.repairJsonForModelOutput(), closed.repairJsonForModelOutput())
            .firstNotNullOfOrNull { json ->
                runCatching { decode(json) }.getOrNull()
            } ?: error("AI 返回 JSON 解析失败")
    }

    private fun String.extractJsonObjectCandidate(): String {
        val start = indexOf('{')
        if (start < 0) {
            return ""
        }
        val source = substring(start).trim()
        var inString = false
        var escaped = false
        var depth = 0
        source.forEachIndexed { index, char ->
            if (escaped) {
                escaped = false
                return@forEachIndexed
            }
            when {
                char == '\\' && inString -> escaped = true
                char == '"' -> inString = !inString
                inString -> Unit
                char == '{' -> depth++
                char == '}' -> {
                    depth--
                    if (depth == 0) {
                        return source.substring(0, index + 1)
                    }
                }
            }
        }
        return source
    }

    private fun String.closeJsonStructures(): String {
        val stack = arrayListOf<Char>()
        var inString = false
        var escaped = false
        forEach { char ->
            if (escaped) {
                escaped = false
                return@forEach
            }
            when {
                char == '\\' && inString -> escaped = true
                char == '"' -> inString = !inString
                inString -> Unit
                char == '{' -> stack.add('}')
                char == '[' -> stack.add(']')
                char == '}' || char == ']' -> {
                    if (stack.isNotEmpty() && stack.last() == char) {
                        stack.removeAt(stack.lastIndex)
                    }
                }
            }
        }
        if (inString || stack.isEmpty()) {
            return this
        }
        return this + stack.asReversed().joinToString("")
    }

    private fun String.repairJsonForModelOutput(): String {
        return escapeRawControlCharsInJsonStrings()
            .removeTrailingCommasInJson()
            .closeJsonStructures()
    }

    private fun String.escapeRawControlCharsInJsonStrings(): String {
        val builder = StringBuilder(length)
        var inString = false
        var escaped = false
        forEach { char ->
            if (escaped) {
                builder.append(char)
                escaped = false
                return@forEach
            }
            when {
                char == '\\' && inString -> {
                    builder.append(char)
                    escaped = true
                }

                char == '"' -> {
                    builder.append(char)
                    inString = !inString
                }

                inString && char == '\n' -> builder.append("\\n")
                inString && char == '\r' -> builder.append("\\r")
                inString && char == '\t' -> builder.append("\\t")
                inString && char.code < 0x20 -> {
                    builder.append("\\u")
                    builder.append(char.code.toString(16).padStart(4, '0'))
                }

                else -> builder.append(char)
            }
        }
        return builder.toString()
    }

    private fun String.removeTrailingCommasInJson(): String {
        val builder = StringBuilder(length)
        var inString = false
        var escaped = false
        forEachIndexed { index, char ->
            if (escaped) {
                builder.append(char)
                escaped = false
                return@forEachIndexed
            }
            when {
                char == '\\' && inString -> {
                    builder.append(char)
                    escaped = true
                }

                char == '"' -> {
                    builder.append(char)
                    inString = !inString
                }

                !inString && char == ',' -> {
                    val next = substring(index + 1).firstOrNull { !it.isWhitespace() }
                    if (next != '}' && next != ']') {
                        builder.append(char)
                    }
                }

                else -> builder.append(char)
            }
        }
        return builder.toString()
    }

}

internal data class AiPurifyRuleGenerateResult(
    val rules: List<AiPurifyEdit>,
    val model: String?,
    val originalCharCount: Int,
)
