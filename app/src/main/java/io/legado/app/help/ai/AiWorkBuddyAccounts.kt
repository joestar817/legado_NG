package io.legado.app.help.ai

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName

internal data class AiWorkBuddyAccount(
    @SerializedName("id") val id: String,
    @SerializedName("nickname") val nickname: String?,
    @SerializedName("uid") val uid: String?,
    @SerializedName("enterprise_id") val enterpriseId: String?,
    @SerializedName("domain") val domain: String?,
    @SerializedName("access_token") val accessToken: String,
    @SerializedName("refresh_token") val refreshToken: String,
    @SerializedName("expires_at") val expiresAt: Long?,
    @SerializedName("reauthorization_required") val reauthorizationRequired: Boolean = false,
) {
    override fun toString() = "AiWorkBuddyAccount"
}

/** 兼容原有单账号密文，后续写入统一列表格式；账号 ID 与任务授权保持不变。 */
internal fun decodeWorkBuddyAccounts(json: String?, gson: Gson): List<AiWorkBuddyAccount> {
    if (json == null) return emptyList()
    val root = JsonParser.parseString(json)
    val entries = when {
        root.isJsonNull -> emptyList()
        root.isJsonArray -> root.asJsonArray.map { gson.fromJson(it, AiWorkBuddyAccount::class.java) }
        root.isJsonObject -> listOf(gson.fromJson(root, AiWorkBuddyAccount::class.java))
        else -> error("Invalid WorkBuddy account store")
    }
    require(entries.all { it != null && !it.id.isNullOrBlank() &&
        !it.accessToken.isNullOrBlank() && !it.refreshToken.isNullOrBlank() })
    require(entries.map { it.id }.distinct().size == entries.size)
    return entries
}

/** 服务端稳定身份（UID + 企业范围）相同才更新原记录，不依据昵称合并。 */
internal fun mergeWorkBuddyAccount(
    accounts: List<AiWorkBuddyAccount>,
    incoming: AiWorkBuddyAccount,
    expectedAccountId: String? = null,
): Pair<List<AiWorkBuddyAccount>, AiWorkBuddyAccount>? {
    val sameIdentity = accounts.firstOrNull {
        !incoming.uid.isNullOrBlank() && incoming.uid == it.uid && incoming.enterpriseId == it.enterpriseId
    }
    if (expectedAccountId != null && sameIdentity?.id != expectedAccountId) return null
    val updated = if (sameIdentity == null) incoming else incoming.copy(id = sameIdentity.id)
    val registered = if (sameIdentity == null) accounts + updated else accounts.map {
        if (it.id == updated.id) updated else it
    }
    return registered to updated
}

internal fun workBuddyAccountLabels(accounts: List<AiWorkBuddyAccount>, fallback: String): Map<String, String> {
    val labels = accounts.map { account ->
        val name = account.nickname?.takeIf { it.isNotBlank() } ?: fallback
        when {
            name.matches(Regex("""\+?\d{7,}""")) -> name.take(3) + "****" + name.takeLast(4)
            '@' in name -> name.take(2) + "***@" + name.substringAfterLast('@')
            else -> name
        }
    }
    val counts = labels.groupingBy { it }.eachCount()
    val seen = mutableMapOf<String, Int>()
    return accounts.mapIndexed { index, account ->
        val label = labels[index]
        val ordinal = (seen[label] ?: 0) + 1
        seen[label] = ordinal
        account.id to if (counts.getValue(label) > 1) "$label ($ordinal)" else label
    }.toMap()
}
