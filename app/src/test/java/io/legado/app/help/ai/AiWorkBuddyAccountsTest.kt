package io.legado.app.help.ai

import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class AiWorkBuddyAccountsTest {
    private val gson = Gson()
    private fun account(id: String, uid: String? = id, nickname: String? = "181****3147") =
        AiWorkBuddyAccount(id, nickname, uid, null, null, "access-$id", "refresh-$id", null)

    @Test fun legacyAndListRoundTripPreserveIdentity() {
        val old = account("original")
        assertEquals(listOf(old), decodeWorkBuddyAccounts(gson.toJson(old), gson))
        val accounts = listOf(old, account("another"))
        assertEquals(accounts, decodeWorkBuddyAccounts(gson.toJson(accounts), gson))
        assertTrue(decodeWorkBuddyAccounts("null", gson).isEmpty())
        assertTrue(decodeWorkBuddyAccounts(null, gson).isEmpty())
    }

    @Test fun corruptAndDuplicateRecordsAreRejected() {
        assertTrue(runCatching { decodeWorkBuddyAccounts("{}", gson) }.isFailure)
        assertTrue(runCatching { decodeWorkBuddyAccounts("[null]", gson) }.isFailure)
        val old = account("original")
        assertTrue(runCatching { decodeWorkBuddyAccounts(gson.toJson(listOf(old, old)), gson) }.isFailure)
    }

    @Test fun sameIdentityRetainsIdAndDoesNotReplaceAnotherAccount() {
        val first = account("original", "one")
        val second = account("second", "two")
        val fresh = account("fresh", "one")
        val (accounts, current) = mergeWorkBuddyAccount(listOf(first, second), fresh)!!
        assertEquals(first.id, current.id)
        assertEquals(fresh.accessToken, current.accessToken)
        assertEquals(listOf(current, second), accounts)
    }

    @Test fun differentScopeAndUnknownIdentityNeverMergeByNickname() {
        val first = account("original", "one")
        val second = account("second", "one").copy(enterpriseId = "organization")
        val (accounts, _) = mergeWorkBuddyAccount(listOf(first), second)!!
        assertEquals(listOf(first, second), accounts)
        val unknown = account("unknown", null)
        assertEquals(3, mergeWorkBuddyAccount(accounts, unknown)!!.first.size)
    }

    @Test fun reauthorizationRejectsOtherAccountAndUnverifiedIdentity() {
        val first = account("original", "one")
        val second = account("second", "two")
        assertNull(mergeWorkBuddyAccount(listOf(first), second, first.id))
        assertNull(mergeWorkBuddyAccount(listOf(first), account("unknown", null), first.id))
        assertEquals(first.id, mergeWorkBuddyAccount(listOf(first), account("fresh", "one"), first.id)!!.second.id)
    }

    @Test fun duplicateLabelsRemainDistinctAndPhoneIsMasked() {
        val first = account("first", nickname = "18112343147")
        val second = account("second", nickname = "181****3147")
        val labels = workBuddyAccountLabels(listOf(first, second), "WorkBuddy")
        assertEquals("181****3147 (1)", labels[first.id])
        assertEquals("181****3147 (2)", labels[second.id])
    }
}
