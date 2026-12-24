package io.legado.app.help.ai

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class AiWorkBuddyMultiAccountSessionTest {
    private class Storage(@Volatile private var accounts: List<AiWorkBuddyAccount>) : AiWorkBuddyAccountStorage {
        override fun read() = accounts
        override fun write(accounts: List<AiWorkBuddyAccount>) { this.accounts = accounts.toList() }
    }

    private fun account(id: String, expiresAt: Long? = null) =
        AiWorkBuddyAccount(id, id, id, null, null, "access-$id", "refresh-$id", expiresAt)

    private fun client(respond: (Request) -> String) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(200).message("Fixture").body(respond(request).toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    @Test fun refreshAndSignOutAffectOnlyTheSpecifiedAccount() = runBlocking {
        val first = account("one", expiresAt = 0)
        val second = account("two")
        val storage = Storage(listOf(first, second))
        val http = client { request ->
            assertEquals("refresh-one", request.header("X-Refresh-Token"))
            """{"code":0,"data":{"accessToken":"updated","refreshToken":"rotated","expiresIn":3600}}"""
        }
        val sessions = AiWorkBuddySessions(storage, { http })
        assertEquals("updated", sessions.withAccount(first.id) { it.accessToken })
        assertEquals(second, sessions.account(second.id))
        sessions.signOut(first.id)
        assertEquals(listOf(second), sessions.accounts())
        assertEquals("access-two", sessions.withAccount(second.id) { it.accessToken })
    }

    @Test fun repeatCheckInIsAccountSpecific() = runBlocking {
        val first = account("one")
        val second = account("two")
        val checked = mutableSetOf<String>()
        val calls = mutableListOf<Pair<String, String>>()
        val http = client { request ->
            val id = requireNotNull(request.header("X-User-Id"))
            assertEquals("Bearer access-$id", request.header("Authorization"))
            val path = request.url.encodedPath
            calls += id to path
            when (path) {
                WORK_BUDDY_CHECK_IN_STATUS_PATH ->
                    """{"code":0,"data":{"active":true,"today_checked_in":${id in checked},"daily_credit":100,"today_credit":100}}"""
                WORK_BUDDY_CHECK_IN_PATH -> {
                    assertTrue(checked.add(id))
                    """{"code":0,"data":{"credit":100}}"""
                }
                else -> error("Unexpected request")
            }
        }
        val sessions = AiWorkBuddySessions(Storage(listOf(first, second)), { http })
        assertEquals(100L, sessions.claimDailyCredits(first.id).awardedCredits)
        assertNull(sessions.claimDailyCredits(first.id).awardedCredits)
        assertEquals(100L, sessions.claimDailyCredits(second.id).awardedCredits)
        assertEquals(setOf("one", "two"), checked)
        assertEquals(listOf("one", "two"), calls.filter { it.second == WORK_BUDDY_CHECK_IN_PATH }.map { it.first })
    }
}
