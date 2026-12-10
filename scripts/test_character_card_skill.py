import json
import unittest
from pathlib import Path

from check_skill_versions import MAX_VERSION, parse_skill


ROOT = Path(__file__).resolve().parents[1]
PACKAGE = ROOT / "app/src/main/assets/skills/reader_character_card"
SKILL_PATH = PACKAGE / "SKILL.md"


class CharacterCardSkillPolicyTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.skill = SKILL_PATH.read_text(encoding="utf-8")
        cls.metadata = cls.skill.split("---", 2)[1]
        cls.body = (PACKAGE / "draft.md").read_text(encoding="utf-8")
        cls.candidates = (PACKAGE / "candidates.md").read_text(encoding="utf-8")
        cls.portrait = (PACKAGE / "portrait.md").read_text(encoding="utf-8")
        cls.header = next(line for line in cls.body.splitlines() if line.startswith("| 角色名称"))

    def test_uses_bound_skill_id_and_reader_tools(self):
        skill = parse_skill(str(SKILL_PATH), self.skill)
        self.assertEqual(skill.skill_id, PACKAGE.name)
        self.assertTrue(0 < skill.version <= MAX_VERSION)
        declaration = next(line for line in self.metadata.splitlines() if line.startswith("mcp_capabilities:"))
        self.assertEqual(set(declaration.partition(":")[2].strip().split("|")), {
            "bookshelf.read_content", "bookshelf.search_content", "bookshelf.cache_status", "bookshelf.query_characters",
        })

    def test_returns_the_form_consumed_by_the_native_reader(self):
        self.assertEqual([cell.strip() for cell in self.header.strip("|").split("|")], [
            "角色名称", "性别", "角色定位", "别称", "人物介绍", "外貌描写", "初始形象标题",
        ])
        self.assertIn("一行该人物的数据", self.body)
        self.assertIn("无法从已读正文辨认目标人物", self.body)

    def test_no_chat_workflow_or_write_instructions_in_reader_skill(self):
        for marker in ("legado-interaction", "character_card_apply_confirm", "REVISION_REQUEST",
                       "PREVIEW_REQUEST", "bookshelf_character_upsert", "bookshelf_character_delete",
                       "修订", "应用写入", "扫描强度", "回滚", "conversation_group:"):
            with self.subTest(marker=marker):
                self.assertNotIn(marker, self.skill + self.body + self.candidates + self.portrait)

    def test_package_links_each_entry_to_its_own_output_contract(self):
        self.assertIn("(candidates.md)", self.skill)
        self.assertIn("(draft.md)", self.skill)
        self.assertIn("(portrait.md)", self.skill)
        self.assertIn('{"names":[]}', self.candidates)
        self.assertNotIn(self.header, self.candidates)
        self.assertNotIn('{"names":[]}', self.body)
        self.assertIn("外貌描写和初始形象标题两列留空", self.body)
        payload = next(part for part in self.portrait.split("`") if part.startswith("{"))
        self.assertEqual(json.loads(payload), {"description": "", "title": "", "style_id": ""})
        for field in ("character", "aliases", "current_chapter", "neighboring_chapters", "portrait_styles"):
            self.assertIn(f"`{field}`", self.portrait)
        self.assertNotIn("bookshelf_", self.portrait)
        self.assertFalse((PACKAGE.parent / "character_card_generate.md").exists())

    def test_reads_the_selected_chapter_and_only_follows_gaps(self):
        for marker in ("current_chapter_index", "从 0 开始", "bookshelf_chapter_content_get",
                       "bookshelf_text_search", "bookshelf_text_window_get", "`chapter_count` 最多为 2",
                       "cached_chapter_index_ranges", "chapter_columns"):
            self.assertIn(marker, self.body)

    def test_intro_keeps_its_reading_stage_guidance(self):
        self.assertIn("避免透露后续转折", self.body)

    def test_role_and_intro_require_their_own_evidence(self):
        for marker in ("分别判断人物介绍、角色定位的证据", "另一处有代表性的命中",
                       "用该地址重试刚失败的操作", "无法确定时留空", "同一关系只交代一次"):
            self.assertIn(marker, self.body)

    def test_role_choices_and_evidence_for_a_recurring_character(self):
        role = self.body.split("**角色定位**", 1)[1].split("**人物介绍**", 1)[0]
        self.assertIn("只填男主、女主、重要配角、一般配角", role)
        self.assertIn("无法确定时留空", role)
        self.assertIn("summary_only=true", self.body)
        self.assertIn("matched_chapters", self.body)
        self.assertIn("同一本书可以有多位主角", role)
        for rule in ("完成需要的跨阶段补读后", "自己的主要故事线", "核心感情线的一方",
                     "本轮定位依据正文独立判断", "提及次数用于决定查读范围，不用于直接贴标签"):
            self.assertIn(rule, role)

    def test_early_only_evidence_requires_cross_stage_reading_for_frequent_names(self):
        follow_up = self.body.split("**跨阶段补读**", 1)[1].split("\n- 每批正文", 1)[0]
        for rule in ("前、中、后期都有较多命中", "已读正文只在前期", "从中后期选一处代表性命中读连续正文",
                     "即使前期已读了不同事件", "再定角色定位", "按单章规则读取", "优先选中段正文，番外只作补充"):
            self.assertIn(rule, follow_up)

    def test_follow_up_starts_with_the_hit_chapter_and_only_widens_for_specific_evidence(self):
        follow_up = self.body.split("**补读从单章开始**", 1)[1].split("\n- 命中占扫描范围", 1)[0]
        for rule in ("首次命中、别称首次出现和阶段代表都先只读命中章", "`index` 用作 `bookshelf_chapter_content_get` 的 `chapter_index`",
                     "不向前批量扫未命中章节", "人物证据断在章界", "一侧相邻一章", "`chapter_count` 最多为 2"):
            self.assertIn(rule, follow_up)
        self.assertNotIn("及其前后各一章", self.body)

    def test_aliases_are_ranked_by_book_wide_use_and_attributed_to_this_person(self):
        self.assertIn("拟收录的称呼放进 `queries`", self.body)
        self.assertIn("`total_matches` 和 `matched_chapters`", self.body)
        aliases = self.body.split("**角色名称、性别、别称**", 1)[1].split("**角色定位**", 1)[0]
        for rule in ("按常用程度排序", "零星几章", "独立指向本人"):
            self.assertIn(rule, aliases)
        self.assertNotIn("「点选称呼」", self.body)
        self.assertIn("随说话人改变所指", aliases)
        self.assertIn("短词的字面命中包含长称呼", aliases)
        self.assertIn("绰号也略去", aliases)

    def test_final_alias_review_includes_names_discovered_after_the_first_search(self):
        delivery = self.body.split("## 返回给阅读页", 1)[1].split(self.header, 1)[0]
        for rule in ("每个别称", "queries[].query", "补读中新发现", "命中次数和章数",
                     "bookshelf_text_search", "summary_only=true", "省略起止章", "其余字段照常交付"):
            self.assertIn(rule, delivery)

    def test_reader_keeps_lookup_and_budgeted_follow_up(self):
        for marker in ("bookshelf_character_list", "next_start_chapter_index", "别称首次出现",
                       "角色卡事实仍来自实际读取的连续正文", "snippet_chars=20", "snippets_per_chapter=1",
                       "重叠窗口合并", "独立的补读同批发出", "每人 12 章预算", "阶段代表"):
            self.assertIn(marker, self.body)


if __name__ == "__main__":
    unittest.main()
