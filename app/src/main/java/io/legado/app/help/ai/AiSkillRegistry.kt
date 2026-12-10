package io.legado.app.help.ai

import com.google.gson.JsonParser
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiSkill
import io.legado.app.help.ai.runtime.AgentHookBinding
import io.legado.app.help.ai.runtime.AgentHookRegistry
import io.legado.app.help.ai.runtime.AgentSkillRuntimeDeclaration
import io.legado.app.web.mcp.McpInternalToolCatalog
import splitties.init.appCtx
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

enum class AiSkillScope {
    APP,
    AGENT
}

data class AiSkillDefinition(
    val id: String,
    val name: String,
    val summary: String,
    val scope: AiSkillScope,
    val prompt: String,
    val suggestions: List<String> = emptyList(),
    val editablePrompt: AiPromptStore.Prompt? = null,
    val builtIn: Boolean = false,
    val enabled: Boolean = true,
    val userModified: Boolean = false,
    val content: String = prompt,
    val runtime: AgentSkillRuntimeDeclaration = AgentSkillRuntimeDeclaration(),
    val presentation: AiSkillPresentation = AiSkillPresentation(),
    val revision: String = "",
    val contentHash: String = ""
) {
    val mcpCapabilities: List<String>
        get() = runtime.mcpCapabilities

    val runtimeHooks: List<AgentHookBinding>
        get() = runtime.runtimeHooks
}

data class AiSkillPresentation(
    val conversationGroup: String? = null,
    val conversationTitle: String? = null,
    val subjectFromConversation: Boolean = false
)

class AiSkillExistsException(
    val skillId: String,
    skillName: String
) : IllegalArgumentException("Skill 已存在：$skillName")

object AiSkillRegistry {

    const val SKILL_PARAGRAPH_PURIFY = "paragraph_purify"
    const val SKILL_CHAPTER_PURIFY = "chapter_purify"
    const val SKILL_BOOKSHELF_MANAGEMENT = "bookshelf_management"
    const val SKILL_CHARACTER_CARD_GENERATE = "character_card_generate"
    const val SKILL_READER_CHARACTER_CARD = "reader_character_card"
    const val SKILL_SCENE_STORYBOARD = "scene_storyboard"
    const val SKILL_SCENE_IMAGE_PROMPT = "scene_image_prompt"
    const val SKILL_BOOK_SCAN = "book_scan"
    const val SKILL_BOOK_SCAN_FACTS = "book_scan_facts"
    const val SKILL_BOOK_SCAN_REPORT = "book_scan_report"
    const val SKILL_BOOK_SEARCH = "book_search"
    private const val MAX_SKILL_FILE_LENGTH = 512 * 1024
    private const val BUILT_IN_SKILL_ASSET_DIR = "skills"
    private val SYSTEM_WORKFLOW_IDS = listOf(
        SKILL_READER_CHARACTER_CARD,
        SKILL_SCENE_STORYBOARD,
        SKILL_SCENE_IMAGE_PROMPT,
        SKILL_BOOK_SCAN,
        SKILL_BOOK_SCAN_FACTS,
        SKILL_BOOK_SCAN_REPORT,
        SKILL_BOOK_SEARCH,
    )
    private val MANAGEMENT_SYSTEM_WORKFLOW_IDS = listOf(SKILL_BOOK_SCAN, SKILL_BOOK_SEARCH, SKILL_READER_CHARACTER_CARD)
    private val builtInSkillDefaults by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        loadBuiltInSkills()
    }

    fun all(): List<AiSkillDefinition> {
        ensureBuiltInSkills()
        return appDb.aiSkillDao.all
            .filterNot { it.id in SYSTEM_WORKFLOW_IDS }
            .map { it.toDefinition() }
    }

    fun agentSkills(): List<AiSkillDefinition> {
        return all().filter { it.scope == AiSkillScope.AGENT }
    }

    fun managementSkills(): List<AiSkillDefinition> {
        return (all() + MANAGEMENT_SYSTEM_WORKFLOW_IDS.mapNotNull(::systemWorkflow))
            .distinctBy(AiSkillDefinition::id)
    }

    fun skillFilePaths(skillId: String): List<String> {
        val normalizedId = normalizeId(skillId)
        AiSkillPackageRegistry.systemPackage(normalizedId)?.let { skillPackage ->
            return skillPackage.resourcePaths.sortedWith(
                compareBy<String>({ it != "SKILL.md" }, { it })
            )
        }
        return if (get(normalizedId) != null) listOf("SKILL.md") else emptyList()
    }

    fun readSkillFile(skillId: String, relativePath: String): String {
        val normalizedId = normalizeId(skillId)
        AiSkillPackageRegistry.systemPackage(normalizedId)?.let { skillPackage ->
            return AiSkillPackageRegistry.readRawText(
                skillId = normalizedId,
                relativePath = relativePath,
                expectedContentHash = skillPackage.contentHash
            ).content
        }
        require(relativePath == "SKILL.md") { "单文件 Skill 只包含 SKILL.md" }
        return requireNotNull(get(normalizedId)) { "Skill 不存在：$normalizedId" }.content
    }

    fun skillFileSize(skillId: String, relativePath: String): Int {
        return readSkillFile(skillId, relativePath).toByteArray(Charsets.UTF_8).size
    }

    fun get(id: String): AiSkillDefinition? {
        return all().firstOrNull { it.id == id }
    }

    /**
     * 从只读 APK 资源加载 System Workflow，不经过可编辑 Skill 数据库。
     * 返回的定义只用于 System Mode 的运行时快照，不能由 Skill 管理 UI 修改。
     */
    fun systemWorkflow(id: String): AiSkillDefinition? {
        val normalizedId = normalizeId(id)
        if (normalizedId !in SYSTEM_WORKFLOW_IDS) return null
        AiSkillPackageRegistry.systemPackage(normalizedId)?.let { skillPackage ->
            return runCatching {
                parseBuiltInSkillContent(skillPackage.entryContent, 0)
                    .toDefinition(contentHashOverride = skillPackage.contentHash)
            }.getOrNull()
        }
        return builtInSkills()
            .firstOrNull { it.id == normalizedId }
            ?.toDefinition()
    }

    fun saveSkillContent(skillId: String?, content: String): AiSkill {
        ensureBuiltInSkills()
        require(skillId !in SYSTEM_WORKFLOW_IDS) { "System Workflow 不允许在 Skill 管理中编辑" }
        val current = skillId?.let { appDb.aiSkillDao.get(it) }
        require(current != null) { "Skill 不存在" }
        require(!current.builtIn) { "内置 Skill 只读，不允许编辑" }
        val parsed = parseSkillContent(content)
        require(parsed.id == current.id) { "已绑定功能的 Skill 不能修改 id" }
        validateUniqueSkill(parsed, current.id)
        val now = System.currentTimeMillis()
        val skill = parsed.copy(
            id = current.id,
            scope = current.scope,
            builtIn = current.builtIn,
            enabled = current.enabled,
            userModified = true,
            customOrder = current.customOrder,
            createdAt = current.createdAt.takeIf { it > 0 } ?: now,
            updatedAt = now
        )
        appDb.aiSkillDao.insert(skill)
        return skill
    }

    fun importFromText(content: String, overwriteExisting: Boolean = false): AiSkill {
        ensureBuiltInSkills()
        val parsed = parseSkillContent(content)
        require(parsed.id !in SYSTEM_WORKFLOW_IDS) { "不能覆盖内置 System Workflow" }
        val current = appDb.aiSkillDao.get(parsed.id)
        require(current?.builtIn != true) { "内置 Skill 只读，不允许覆盖" }
        validateUniqueSkill(parsed, current?.id)
        if (current != null && !overwriteExisting) {
            throw AiSkillExistsException(current.id, current.name)
        }
        val metadata = parseFrontmatter(parsed.content)
        val scope = metadata["scope"]
            ?.trim()
            ?.uppercase(Locale.ROOT)
            ?.takeIf { value -> AiSkillScope.entries.any { it.name == value } }
            ?: AiSkillScope.AGENT.name
        val now = System.currentTimeMillis()
        val skill = parsed.copy(
            id = current?.id ?: parsed.id,
            scope = current?.scope ?: scope,
            builtIn = current?.builtIn == true,
            enabled = current?.enabled ?: true,
            userModified = current?.builtIn == true,
            customOrder = current?.customOrder ?: nextCustomOrder(),
            createdAt = current?.createdAt?.takeIf { it > 0 } ?: now,
            updatedAt = now
        )
        appDb.aiSkillDao.insert(skill)
        return skill
    }

    fun importFromUrl(url: String, overwriteExisting: Boolean = false): AiSkill {
        return importFromText(downloadSkillContent(url), overwriteExisting)
    }

    fun resetBuiltIn(id: String): Boolean {
        if (id in SYSTEM_WORKFLOW_IDS) return false
        val default = builtInSkills().firstOrNull { it.id == id } ?: return false
        val current = appDb.aiSkillDao.get(id)
        val now = System.currentTimeMillis()
        appDb.aiSkillDao.insert(
            default.copy(
                enabled = current?.enabled ?: true,
                userModified = false,
                customOrder = current?.customOrder ?: default.customOrder,
                createdAt = current?.createdAt?.takeIf { it > 0 } ?: now,
                updatedAt = now
            )
        )
        return true
    }

    fun deleteSkill(id: String): Boolean {
        ensureBuiltInSkills()
        return appDb.aiSkillDao.deleteCustom(id) > 0
    }

    fun exportContent(skill: AiSkillDefinition): String {
        return skill.content
    }

    fun parseSkillContent(content: String): AiSkill {
        require(content.length <= MAX_SKILL_FILE_LENGTH) { "Skill 文件过大" }
        val trimmed = content.trim()
        val frontmatter = parseFrontmatter(trimmed)
        val id = frontmatter["id"]?.trim().orEmpty()
        val name = frontmatter["name"]?.trim().orEmpty()
        val description = frontmatter["description"]?.trim().orEmpty()
        require(id.isNotBlank()) { "Skill 缺少 id 字段" }
        require(name.isNotBlank()) { "Skill 缺少 name 字段" }
        require(description.isNotBlank()) { "Skill 缺少 description 字段" }
        parseRuntimeDeclaration(frontmatter)
        parsePresentation(frontmatter)
        return AiSkill(
            id = normalizeId(id),
            name = name,
            description = description,
            content = trimmed,
            scope = AiSkillScope.AGENT.name,
            builtIn = false,
            enabled = true
        )
    }

    fun skillPrompt(id: String): String? {
        ensureBuiltInSkills()
        return appDb.aiSkillDao.get(id)?.toDefinition()?.prompt
    }

    fun parseRuntimeDeclaration(content: String): AgentSkillRuntimeDeclaration {
        return parseRuntimeDeclaration(parseFrontmatter(content.trim()))
    }

    private fun ensureBuiltInSkills() {
        builtInSkills().filterNot { it.id in SYSTEM_WORKFLOW_IDS }.forEach { defaultSkill ->
            val existing = appDb.aiSkillDao.get(defaultSkill.id)
            if (existing == null) {
                appDb.aiSkillDao.insert(defaultSkill.withLegacyPromptIfNeeded())
            } else if (!existing.builtIn) {
                appDb.aiSkillDao.insert(existing.copy(builtIn = true))
            } else if (!existing.userModified && shouldUpgradeBuiltInSkill(existing, defaultSkill)) {
                appDb.aiSkillDao.insert(
                    defaultSkill.copy(
                        enabled = existing.enabled,
                        userModified = false,
                        customOrder = existing.customOrder,
                        createdAt = existing.createdAt,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun shouldUpgradeBuiltInSkill(existing: AiSkill, defaultSkill: AiSkill): Boolean {
        val currentVersion = parseFrontmatter(existing.content)["version"].orEmpty()
        val defaultVersion = parseFrontmatter(defaultSkill.content)["version"].orEmpty()
        val currentVersionNumber = currentVersion.toIntOrNull()
        val defaultVersionNumber = defaultVersion.toIntOrNull()
        if (currentVersionNumber != null && defaultVersionNumber != null && currentVersionNumber < defaultVersionNumber) {
            return true
        }
        if (currentVersion.isBlank() && existing.content.contains("不要只给固定按钮选项")) {
            return true
        }
        if (currentVersion == "2" && existing.content.contains("书架不是只有“分组整理”")) {
            return true
        }
        return false
    }

    private fun builtInSkills(): List<AiSkill> = builtInSkillDefaults

    private fun loadBuiltInSkills(): List<AiSkill> {
        val names = appCtx.assets.list(BUILT_IN_SKILL_ASSET_DIR).orEmpty()
        return names
            .filter { it.endsWith(".md", ignoreCase = true) }
            .sorted()
            .mapIndexedNotNull { index, fileName ->
                runCatching {
                    val content = appCtx.assets.open("$BUILT_IN_SKILL_ASSET_DIR/$fileName")
                        .bufferedReader()
                        .use { it.readText() }
                    parseBuiltInSkillContent(content, index)
                }.getOrNull()
            }
    }

    private fun AiSkill.toDefinition(contentHashOverride: String? = null): AiSkillDefinition {
        val metadata = parseFrontmatter(content)
        val body = extractBody(content)
        val suggestions = metadata["suggestions"]
            ?.split('|', ',', '，')
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        return AiSkillDefinition(
            id = id,
            name = name,
            summary = description,
            scope = runCatching { AiSkillScope.valueOf(scope) }.getOrDefault(AiSkillScope.AGENT),
            prompt = body,
            suggestions = suggestions,
            builtIn = builtIn,
            enabled = enabled,
            userModified = userModified,
            content = content,
            runtime = parseRuntimeDeclaration(metadata),
            presentation = parsePresentation(metadata),
            revision = metadata["version"]?.trim().orEmpty(),
            contentHash = contentHashOverride ?: content.sha256()
        )
    }

    private fun parsePresentation(frontmatter: Map<String, String>): AiSkillPresentation {
        fun optionalText(key: String): String? {
            return frontmatter[key]
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?.also { value ->
                    require(value.length <= 40) { "$key 最多 40 个字符" }
                    require(value.none { character -> character.isISOControl() }) {
                        "$key 不能包含控制字符"
                    }
                }
        }
        val subjectMode = frontmatter["conversation_subject"]?.trim().orEmpty()
        require(subjectMode.isBlank() || subjectMode == "auto" || subjectMode == "none") {
            "conversation_subject 只支持 auto 或 none"
        }
        return AiSkillPresentation(
            conversationGroup = optionalText("conversation_group"),
            conversationTitle = optionalText("conversation_title"),
            subjectFromConversation = subjectMode == "auto"
        )
    }

    private fun parseRuntimeDeclaration(frontmatter: Map<String, String>): AgentSkillRuntimeDeclaration {
        val mcpCapabilities = parsePipeList(
            value = frontmatter["mcp_capabilities"],
            fieldName = "mcp_capabilities"
        ).onEach { capabilityId ->
            require(CAPABILITY_ID_REGEX.matches(capabilityId)) {
                "mcp_capabilities 包含非法 capability：$capabilityId"
            }
            require(capabilityId in McpInternalToolCatalog.allCapabilityIds) {
                "mcp_capabilities 包含未知 capability：$capabilityId"
            }
        }
        require(mcpCapabilities.distinct().size == mcpCapabilities.size) {
            "mcp_capabilities 不能重复声明"
        }

        val hookReferences = parsePipeList(
            value = frontmatter["runtime_hooks"],
            fieldName = "runtime_hooks"
        ).map { reference ->
            val separator = reference.lastIndexOf('@')
            require(separator > 0 && separator < reference.lastIndex) {
                "runtime_hooks 必须使用 hook.id@version 格式：$reference"
            }
            val id = reference.substring(0, separator).trim()
            val version = reference.substring(separator + 1).trim().toIntOrNull()
            require(HOOK_ID_REGEX.matches(id)) { "runtime_hooks 包含非法 Hook id：$id" }
            require(version != null && version > 0) { "runtime_hooks 包含非法版本：$reference" }
            id to version
        }
        require(hookReferences.map { it.first }.distinct().size == hookReferences.size) {
            "runtime_hooks 不能重复声明同一个 Hook"
        }

        val declaredHookIds = hookReferences.mapTo(hashSetOf()) { it.first }
        val configuredHookIds = frontmatter.keys
            .filter { key -> key.startsWith(HOOK_CONFIG_PREFIX) }
            .map { key -> key.removePrefix(HOOK_CONFIG_PREFIX) }
        val undeclaredConfigs = configuredHookIds.filterNot(declaredHookIds::contains)
        require(undeclaredConfigs.isEmpty()) {
            "存在未声明 runtime Hook 的配置：${undeclaredConfigs.sorted().joinToString()}"
        }

        val bindings = hookReferences.map { (id, version) ->
            val rawConfig = frontmatter["$HOOK_CONFIG_PREFIX$id"].orEmpty()
            val config = if (rawConfig.isBlank()) {
                com.google.gson.JsonObject()
            } else {
                runCatching { JsonParser.parseString(rawConfig) }
                    .getOrElse { error ->
                        throw IllegalArgumentException("Hook $id 配置不是合法 JSON", error)
                    }
                    .also { element ->
                        require(element.isJsonObject) { "Hook $id 配置必须是 JSON object" }
                    }
                    .asJsonObject
            }
            AgentHookBinding(id = id, version = version, config = config)
        }
        return AgentSkillRuntimeDeclaration(
            mcpCapabilities = mcpCapabilities,
            runtimeHooks = AgentHookRegistry.validateBindings(
                bindings = bindings,
                allowedToolNames = McpInternalToolCatalog.resolveToolNames(mcpCapabilities)
            )
        )
    }

    private fun parsePipeList(value: String?, fieldName: String): List<String> {
        if (value.isNullOrBlank()) return emptyList()
        return value.split('|').mapIndexed { index, item ->
            item.trim().also {
                require(it.isNotBlank()) { "$fieldName 的第 ${index + 1} 项不能为空" }
            }
        }
    }

    private fun parseFrontmatter(content: String): Map<String, String> {
        if (!content.startsWith("---")) {
            return emptyMap()
        }
        val end = Regex("""\r?\n---(?:\r?\n|$)""").find(content, startIndex = 3)
            ?: return emptyMap()
        return content.substring(3, end.range.first).trim()
            .lineSequence()
            .mapNotNull { line ->
                val index = line.indexOf(':')
                if (index <= 0) return@mapNotNull null
                val key = line.substring(0, index).trim()
                val value = line.substring(index + 1).trim().removeSurrounding("\"")
                key.takeIf { it.isNotBlank() }?.let { it to value }
            }
            .toMap()
    }

    private fun parseBuiltInSkillContent(content: String, order: Int): AiSkill {
        val trimmed = content.trim()
        val frontmatter = parseFrontmatter(trimmed)
        val id = frontmatter["id"]?.trim().orEmpty()
        val name = frontmatter["name"]?.trim().orEmpty()
        val description = frontmatter["description"]?.trim().orEmpty()
        require(id.isNotBlank()) { "built-in Skill 缺少 id 字段" }
        require(name.isNotBlank()) { "built-in Skill 缺少 name 字段" }
        require(description.isNotBlank()) { "built-in Skill 缺少 description 字段" }
        parseRuntimeDeclaration(frontmatter)
        parsePresentation(frontmatter)
        val scope = frontmatter["scope"]
            ?.trim()
            ?.uppercase(Locale.ROOT)
            ?.takeIf { value -> AiSkillScope.entries.any { it.name == value } }
            ?: AiSkillScope.AGENT.name
        return AiSkill(
            id = normalizeId(id),
            name = name,
            description = description,
            content = trimmed,
            scope = scope,
            builtIn = true,
            enabled = true,
            customOrder = order
        )
    }

    private fun extractBody(content: String): String {
        if (!content.startsWith("---")) {
            return content
        }
        val end = Regex("""\r?\n---(?:\r?\n|$)""").find(content, startIndex = 3)
            ?: return content
        return content.substring(end.range.last + 1).trimStart('\r', '\n')
    }

    private fun normalizeId(value: String): String {
        return value.trim().lowercase(Locale.ROOT)
            .replace(Regex("""[^a-z0-9_\-\u4e00-\u9fa5]+"""), "_")
            .trim('_', '-')
            .ifBlank { "custom_skill" }
    }

    private fun String.sha256(): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun validateUniqueSkill(skill: AiSkill, currentId: String?) {
        val duplicateId = appDb.aiSkillDao.get(skill.id)
        require(duplicateId == null || duplicateId.id == currentId) { "Skill id 已存在：${skill.id}" }
        val duplicateName = appDb.aiSkillDao.getByName(skill.name)
        require(duplicateName == null || duplicateName.id == currentId) { "Skill name 已存在：${skill.name}" }
    }

    private fun AiSkill.withLegacyPromptIfNeeded(): AiSkill {
        val legacyPrompt = when (id) {
            SKILL_PARAGRAPH_PURIFY -> AiPromptStore.legacyPrompt(AiPromptStore.Prompt.PARAGRAPH_PURIFY)
            SKILL_CHAPTER_PURIFY -> AiPromptStore.legacyPrompt(AiPromptStore.Prompt.RULE_GENERATE)
            else -> null
        }?.trim()?.takeIf { it.isNotBlank() } ?: return this
        return copy(
            content = replaceBody(content, legacyPrompt),
            userModified = true,
            updatedAt = System.currentTimeMillis()
        )
    }

    private fun replaceBody(content: String, body: String): String {
        if (!content.startsWith("---")) {
            return body.trim()
        }
        val end = Regex("""\r?\n---(?:\r?\n|$)""").find(content, startIndex = 3)
            ?: return body.trim()
        return content.substring(0, end.range.last + 1).trimEnd() + "\n\n" + body.trim()
    }

    private fun nextCustomOrder(): Int {
        return (appDb.aiSkillDao.all.maxOfOrNull { it.customOrder } ?: 0) + 1
    }

    private fun downloadSkillContent(url: String): String {
        val target = normalizeDownloadUrl(url)
        val uri = URI(target)
        require(uri.scheme == "http" || uri.scheme == "https") { "仅支持 http/https 文件链接" }
        val connection = URL(target).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept", "text/plain,*/*")
        return try {
            require(connection.responseCode in 200..299) { "下载失败：HTTP ${connection.responseCode}" }
            connection.inputStream.bufferedReader().readText().also { content ->
                require(content.length <= MAX_SKILL_FILE_LENGTH) { "Skill 文件过大" }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun normalizeDownloadUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.contains("raw.githubusercontent.com")) {
            return trimmed
        }
        val regex = Regex("""https://github\.com/([^/]+)/([^/]+)/blob/([^/]+)/(.*)""")
        val match = regex.matchEntire(trimmed) ?: return trimmed
        val owner = match.groupValues[1]
        val repo = match.groupValues[2]
        val branch = match.groupValues[3]
        val path = match.groupValues[4]
        return "https://raw.githubusercontent.com/$owner/$repo/$branch/$path"
    }

    private val CAPABILITY_ID_REGEX = Regex("^[a-z0-9][a-z0-9_.-]*$")
    private val HOOK_ID_REGEX = Regex("^[a-z0-9][a-z0-9_.-]*$")
    private const val HOOK_CONFIG_PREFIX = "hook."
}
