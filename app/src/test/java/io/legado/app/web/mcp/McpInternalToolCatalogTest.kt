package io.legado.app.web.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpInternalToolCatalogTest {

    @Test
    fun readerCanLookUpKnownCharactersWithoutWriteTools() {
        assertEquals(
            setOf("bookshelf_character_list", "bookshelf_character_get"),
            McpInternalToolCatalog.resolveToolNames(listOf("bookshelf.query_characters"))
        )
    }

    @Test
    fun catalogCoversEveryRegisteredMcpTool() {
        assertEquals(EXPECTED_TOOL_NAMES, McpInternalToolCatalog.allToolNames)
        assertEquals(
            McpInternalToolCatalog.allCapabilityIds.size,
            McpInternalToolCatalog.allCapabilityIds.distinct().size
        )
    }

    @Test
    fun capabilitiesCanReuseToolsAcrossModules() {
        val tools = McpInternalToolCatalog.resolveToolNames(
            listOf("book_source.query", "bookshelf.search_and_change_source")
        )

        assertTrue("book_source_get" in tools)
        assertTrue("bookshelf_search" in tools)
        assertFalse("bookshelf_book_delete" in tools)
    }

    @Test
    fun unknownCapabilitiesDoNotExposeTools() {
        assertTrue(McpInternalToolCatalog.resolveToolNames(listOf("missing")).isEmpty())
    }

    @Test
    fun memoryDeletionIsNotExposedToModels() {
        val memoryToolNames = AgentMemoryMcpTools.tools()
            .mapNotNull { tool -> tool["name"] as? String }

        assertFalse("agent_memory_archive" in memoryToolNames)
        assertFalse(memoryToolNames.any { it.endsWith("_delete") || it.endsWith("_clear") })
    }

    @Test
    fun memoryIsTheOnlySemanticAgentStateCapability() {
        val memoryTools = McpInternalToolCatalog.resolveToolNames(listOf("ai.memory"))

        assertEquals(
            setOf(
                "agent_memory_status_get",
                "agent_memory_search",
                "agent_memory_upsert",
                "agent_memory_batch_upsert"
            ),
            memoryTools
        )
        assertFalse("ai.memory_checkpoint" in McpInternalToolCatalog.allCapabilityIds)
        assertFalse("agent_checkpoint_get" in McpInternalToolCatalog.allToolNames)
        assertFalse("agent_checkpoint_commit" in McpInternalToolCatalog.allToolNames)
        assertFalse("agent_tool_result_get" in McpInternalToolCatalog.allToolNames)
        assertFalse(
            McpInternalToolCatalog.capabilities
                .single { it.id == "ai.memory" }
                .requiresUserConfirmation
        )
    }

    @Test
    fun toolApprovalPolicyUsesSideEffectLevels() {
        assertEquals(
            McpToolSideEffect.AGENT_INTERNAL_WRITE,
            McpInternalToolCatalog.sideEffectOf("agent_memory_batch_upsert")
        )
        assertFalse(
            McpInternalToolCatalog.requiresUserConfirmation("agent_memory_batch_upsert")
        )
        assertEquals(
            McpToolSideEffect.APP_WRITE,
            McpInternalToolCatalog.sideEffectOf("bookshelf_character_upsert")
        )
        assertTrue(
            McpInternalToolCatalog.requiresUserConfirmation("bookshelf_character_upsert")
        )
        assertEquals(
            McpToolSideEffect.DESTRUCTIVE,
            McpInternalToolCatalog.sideEffectOf("bookshelf_character_delete")
        )
        assertTrue(
            McpInternalToolCatalog.requiresUserConfirmation("bookshelf_character_delete")
        )
        assertEquals(
            McpToolSideEffect.READ,
            McpInternalToolCatalog.sideEffectOf("bookshelf_text_window_get")
        )
        assertEquals(
            McpToolSideEffect.READ,
            McpInternalToolCatalog.sideEffectOf("bookshelf_chapter_snippets_get")
        )
        assertEquals(
            McpToolSideEffect.READ,
            McpInternalToolCatalog.sideEffectOf("bookshelf_text_search")
        )
        assertTrue(
            McpInternalToolCatalog.requiresUserConfirmation(
                toolName = "custom_tool",
                argumentsDeclareWrite = true
            )
        )
    }

    companion object {
        private val EXPECTED_TOOL_NAMES = setOf(
            "legado_ping",
            "legado_get_api_summary",
            "book_source_list",
            "book_source_stats_get",
            "book_source_get",
            "book_source_save",
            "book_source_delete",
            "book_source_set_enabled",
            "book_source_debug",
            "book_search",
            "book_source_explore_kinds_get",
            "ai_model_cache_list",
            "explore_source_list",
            "explore_source_set_enabled",
            "explore_books",
            "explore_book_info",
            "rss_source_list",
            "rss_source_stats_get",
            "rss_source_get",
            "rss_source_save",
            "rss_source_import",
            "rss_source_export",
            "rss_source_delete",
            "rss_source_set_enabled",
            "rss_source_categories",
            "rss_source_debug",
            "rss_articles_fetch",
            "rss_article_list",
            "rss_article_get",
            "rss_article_content_get",
            "rss_star_list",
            "rss_star_get",
            "rss_star_save",
            "rss_star_delete",
            "rss_read_record_list",
            "rss_read_record_get",
            "rss_read_record_save",
            "rss_read_record_delete",
            "rss_rule_subscription_list",
            "rss_rule_subscription_get",
            "rss_rule_subscription_save",
            "rss_rule_subscription_refresh",
            "rss_rule_subscription_delete",
            "network_log_list",
            "network_log_get",
            "network_log_clear",
            "read_aloud_storyboard_debug_get",
            "ai_chat_conversation_list",
            "ai_chat_conversation_get",
            "debug_log_list",
            "debug_log_get",
            "debug_log_clear",
            "bookshelf_group_list",
            "bookshelf_group_get",
            "bookshelf_group_upsert",
            "bookshelf_group_delete",
            "bookshelf_stats_get",
            "bookshelf_book_list",
            "bookshelf_book_get",
            "bookshelf_book_upsert",
            "bookshelf_book_delete",
            "bookshelf_book_group_update",
            "bookshelf_current_book_get",
            "bookshelf_chapter_list",
            "bookshelf_chapter_content_get",
            "bookshelf_text_window_get",
            "bookshelf_chapter_snippets_get",
            "bookshelf_text_search",
            "bookshelf_cache_status_get",
            "bookshelf_cache_download",
            "bookshelf_cache_clear",
            "bookshelf_bookmark_list",
            "bookshelf_bookmark_get",
            "bookshelf_bookmark_upsert",
            "bookshelf_bookmark_delete",
            "bookshelf_read_record_list",
            "bookshelf_read_record_get",
            "bookshelf_read_record_upsert",
            "bookshelf_read_record_delete",
            "bookshelf_search",
            "bookshelf_book_sources_get",
            "bookshelf_change_source_preview",
            "bookshelf_character_profile_get",
            "bookshelf_character_list",
            "bookshelf_character_get",
            "bookshelf_character_upsert",
            "bookshelf_character_delete",
            "bookshelf_character_set_enabled",
            "bookshelf_replace_rule_list",
            "bookshelf_replace_rule_get",
            "bookshelf_replace_rule_upsert",
            "bookshelf_replace_rule_delete",
            "bookshelf_replace_rule_set_enabled",
            "bookshelf_replace_rule_draft_upsert",
            "bookshelf_replace_rule_draft_apply",
            "bookshelf_replace_rule_rollback",
            "settings_rule_stats_get",
            "settings_txt_toc_rule_list",
            "settings_txt_toc_rule_get",
            "settings_txt_toc_rule_upsert",
            "settings_txt_toc_rule_delete",
            "settings_txt_toc_rule_set_enabled",
            "settings_replace_rule_list",
            "settings_replace_rule_get",
            "settings_replace_rule_upsert",
            "settings_replace_rule_delete",
            "settings_replace_rule_set_enabled",
            "settings_dict_rule_list",
            "settings_dict_rule_get",
            "settings_dict_rule_upsert",
            "settings_dict_rule_delete",
            "settings_dict_rule_set_enabled",
            "agent_memory_status_get",
            "agent_memory_search",
            "agent_memory_upsert",
            "agent_memory_batch_upsert"
        )
    }
}
