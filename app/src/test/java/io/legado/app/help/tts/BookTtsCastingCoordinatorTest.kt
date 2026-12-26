package io.legado.app.help.tts

import com.google.gson.Gson
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.ui.book.character.StoryboardIdentityLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookTtsCastingCoordinatorTest {

    @Test
    fun storyboardIdentityLinkReadsIdBasedLinksAndIgnoresOldNameOnlyTargets() {
        val gson = Gson()
        val old = """{"aliasName":"Mrs. Reed","castRoleId":4,"evidence":"spoken introduction"}"""
        val link = gson.fromJson(old, StoryboardIdentityLink::class.java)
        assertEquals(StoryboardIdentityLink("Mrs. Reed", castRoleId = 4, evidence = "spoken introduction"), link)

        val nameOnly = """{"aliasName":"Mrs. Reed","canonicalName":"Clara Reed","evidence":"chapter"}"""
        val retiredLink = gson.fromJson(nameOnly, StoryboardIdentityLink::class.java)
        assertEquals(StoryboardIdentityLink("Mrs. Reed", evidence = "chapter"), retiredLink)
        assertFalse(gson.toJson(retiredLink).contains("canonicalName"))
    }

    @Test
    fun stableCastName_onlyAppliesStructuralSafetyNotSemanticBlacklist() {
        assertTrue(BookTtsCastingCoordinator.isStableCastName("服务员"))
        assertTrue(BookTtsCastingCoordinator.isStableCastName("一个男人"))
        assertFalse(BookTtsCastingCoordinator.isStableCastName("他"))
        assertFalse(BookTtsCastingCoordinator.isStableCastName("待确认说话人"))
        assertTrue(BookTtsCastingCoordinator.isStableCastName("赵文博"))
        assertTrue(BookTtsCastingCoordinator.isStableCastName("Francis Middlebrook"))
        assertTrue(BookTtsCastingCoordinator.isStableCastName("the Honorable Francis"))
        assertTrue(BookTtsCastingCoordinator.isStableCastName("我"))
        assertFalse(BookTtsCastingCoordinator.isStableCastName("默认对白"))
        assertFalse(BookTtsCastingCoordinator.isStableCastName("a".repeat(49)))
        assertTrue(BookTtsCastingCoordinator.isStableCastName("刘老师"))
    }

    @Test
    fun castingReadsOnlyRoleDescriptions() {
        val card = BookCharacter(identity = "学生", intro = "十七岁，寡言。", imagePrompt = "不发给模型")
        assertEquals("学生 · 十七岁，寡言。", BookTtsCastingCoordinator.castingSummary(card))
        assertEquals("短介绍", BookTtsCastingCoordinator.castingSummary(BookCharacter(shortIntro = "短介绍")))
        assertEquals(null, BookTtsCastingCoordinator.castingSummary(BookCharacter()))
    }

    @Test
    fun identityName_normalizesOuterPunctuationAndWhitespace() {
        assertEquals(
            "赵文博",
            BookTtsCastingCoordinator.normalizeIdentityName("  “赵文博” ： ")
        )
        assertEquals(
            "john smith",
            BookTtsCastingCoordinator.normalizeIdentityName("John   Smith")
        )
    }

    @Test
    fun blockedIdentityNamesIncludesOnlyIgnoredRosterEntriesAndTheirAliases() {
        val blocked = BookTtsCastingCoordinator.blockedIdentityNames(
            listOf(
                BookTtsCastRole(name = "保留角色", aliasesJson = """["保留别名"]"""),
                BookTtsCastRole(
                    name = "禁用角色",
                    aliasesJson = """["禁用别名"]""",
                    linkedCharacterId = 42L,
                    ignored = true,
                )
            )
        )

        assertEquals(setOf("禁用角色", "禁用别名"), blocked)
    }

    @Test
    fun confirmedAliasIsPermanentIdentityInsteadOfCacheScopedEvidence() {
        assertEquals(
            listOf("青青子衿"),
            BookTtsCastingCoordinator.persistentAliases(
                canonicalName = "沈言卿",
                names = listOf("沈言卿", "青青子衿", "青青子衿")
            )
        )
    }

    @Test
    fun explicitEvidenceAndProperNamesHaveHigherCorrectionPriority() {
        assertTrue(
            BookTtsCastingCoordinator.evidenceRank(BookTtsCastRole.Evidence.EXPLICIT) >
                BookTtsCastingCoordinator.evidenceRank(BookTtsCastRole.Evidence.INFERRED)
        )
        assertTrue(
            BookTtsCastingCoordinator.nameTypeRank(BookTtsCastRole.NameType.PROPER_NAME) >
                BookTtsCastingCoordinator.nameTypeRank(BookTtsCastRole.NameType.GENERIC_LABEL)
        )
    }

    @Test
    fun migratedUnknownRoleCanBeHiddenPendingButConfirmedRoleStaysStable() {
        assertTrue(
            BookTtsCastingCoordinator.canDowngradeLegacyStableRole(
                BookTtsCastRole(name = "小道童")
            )
        )
        assertFalse(
            BookTtsCastingCoordinator.canDowngradeLegacyStableRole(
                BookTtsCastRole(
                    name = "阿糯",
                    nameType = BookTtsCastRole.NameType.PROPER_NAME,
                    identityEvidence = BookTtsCastRole.Evidence.EXPLICIT
                )
            )
        )
    }

    @Test
    fun singleGuestClassificationCannotDowngradeStableOrNamedRole() {
        assertFalse(
            BookTtsCastingCoordinator.shouldDowngradeRoleToGuest(
                BookTtsCastRole(
                    name = "阿糯",
                    identityState = BookTtsCastRole.IdentityState.STABLE,
                    nameType = BookTtsCastRole.NameType.PROPER_NAME,
                    identityEvidence = BookTtsCastRole.Evidence.EXPLICIT
                ),
                hasExplicitGuestEvidence = true
            )
        )
        assertFalse(
            BookTtsCastingCoordinator.shouldDowngradeRoleToGuest(
                BookTtsCastRole(
                    name = "青青子衿",
                    identityState = BookTtsCastRole.IdentityState.PENDING,
                    nameType = BookTtsCastRole.NameType.ALIAS,
                    identityEvidence = BookTtsCastRole.Evidence.CONTEXTUAL
                ),
                hasExplicitGuestEvidence = true
            )
        )
    }

    @Test
    fun weakSingleChapterPendingRoleCanBeCorrectedToGuest() {
        assertTrue(
            BookTtsCastingCoordinator.shouldDowngradeRoleToGuest(
                BookTtsCastRole(
                    name = "镇魔司下属",
                    identityState = BookTtsCastRole.IdentityState.PENDING,
                    nameType = BookTtsCastRole.NameType.GENERIC_LABEL,
                    identityEvidence = BookTtsCastRole.Evidence.INFERRED,
                    firstChapterIndex = 2,
                    lastChapterIndex = 2
                ),
                hasExplicitGuestEvidence = true
            )
        )
    }
}
