package io.legado.app.help.ai

import io.legado.app.constant.PreferKey
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import splitties.init.appCtx

private val PARAGRAPH_PURIFY_SKILL = """
    # 段落净化

    按选区定位并修正夹码、引流、错字、叠字和明确漏字。结合只读前后文判断用词和语气，每一处返回一个独立改动。

    - 「说抱着就就是抱着」可删除重复的「就」。角色刻意停顿、结巴和有意义的叠词保留。
    - 「还好搜索＋乱字符群号＋使」只删整个引流，恢复「还好使」。存在于只读上下文的文字保留，实际改动仅覆盖 input。
    - 孤立夹码「⒋夏知明」可去掉「⒋」，真实列表编号保留。
    - 「幸福，しあわせ（shi a wa se），简直是至福！」是完整的双语表达。
    - 保留原有空格、引号、话题标记和分场线。把改动缩到必要文字，其余原样保留。
""".trimIndent()

private val RULE_GENERATE_SKILL = """
    # 章节净化

    逐段看齐上下文，找出夹码、引流、错字、叠字和明确漏字。按具体出现位置提交改动，遇到多处分别给出原文片段和替换文本。

    - 重点检查正文里的同音错字和重复字，也检查词中、引号前后以及段首段尾夹进的水印。
    - 「思貳就球V氵⒏霓翼山羣考停滞」删除「貳就球V氵⒏霓翼山羣」，保留「思考停滞」。
    - 「在他三面前」需结合上下文分辨夹码与正常数量或称呼。明确的夹码可删，语义不确定的字保留。
    - 只删明确的引流串或独立推广段。引流夹在叙事、转场或标题分隔符里时，保留其它位置和原有空格。
    - 保留正常日文注解、外语、插图、话题符号、分场线、作品资料和作者感言。保留正常数量、称呼、口癖和古白话。
""".trimIndent()

object AiPromptStore {

    enum class Prompt(
        val id: String,
        val key: String,
        val skillId: String,
        val defaultPrompt: String
    ) {
        PARAGRAPH_PURIFY(
            id = "paragraph_purify",
            key = PreferKey.aiPromptParagraphPurify,
            skillId = AiSkillRegistry.SKILL_PARAGRAPH_PURIFY,
            defaultPrompt = PARAGRAPH_PURIFY_SKILL
        ),
        RULE_GENERATE(
            id = "rule_generate",
            key = PreferKey.aiPromptRuleGenerate,
            skillId = AiSkillRegistry.SKILL_CHAPTER_PURIFY,
            defaultPrompt = RULE_GENERATE_SKILL
        )
    }

    fun prompt(type: Prompt): String {
        return AiSkillRegistry.skillPrompt(type.skillId)
            ?: appCtx.getPrefString(type.key, null)
            ?.takeIf { it.isNotBlank() }
            ?: type.defaultPrompt
    }

    fun legacyPrompt(type: Prompt): String? {
        return appCtx.getPrefString(type.key, null)
            ?.takeIf { it.isNotBlank() }
    }

    fun isCustom(type: Prompt): Boolean {
        return appCtx.getPrefString(type.key, null)?.isNotBlank() == true
    }

    fun save(type: Prompt, prompt: String) {
        val text = prompt.trim()
        if (text == type.defaultPrompt.trim()) {
            reset(type)
        } else {
            appCtx.putPrefString(type.key, text)
        }
    }

    fun reset(type: Prompt) {
        appCtx.putPrefString(type.key, "")
    }
}
