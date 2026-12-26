package io.legado.app.help.tts

import io.legado.app.help.ai.AiGenerationFailureReason
import io.legado.app.help.ai.AiModelSelection
import io.legado.app.help.ai.generationFailure

/**
 * 在同书的选音锁内复查。锁本身只能合并成功落库的结果，失败后排队的前台和预取仍会看到空槽。
 * 不定时发请求。网络故障只在冷却后再次需要该声音时补试一次，其余失败等用户主动重试。
 */
internal class CastingFailures(private val now: () -> Long = { System.nanoTime() / 1_000_000L }) {
    data class Scope(val workKey: String, val engineId: String, val model: AiModelSelection)

    private data class Key(val scope: Scope, val target: RoleVoiceKey?)
    private data class Failure(val revision: Long, val retryAt: Long?, val status: Int?)
    private val failures = linkedMapOf<Key, Failure>()
    private var revision = 0L

    // 用户点重试只能解除点击前的失败，不能绕过正在排队的那次请求的结果。
    @Synchronized
    fun retryTicket(): Long = revision

    @Synchronized
    fun allowed(scope: Scope, targets: Set<RoleVoiceKey>, ticket: Long?): Set<RoleVoiceKey> {
        val time = now()
        fun blocked(target: RoleVoiceKey?) = failures[Key(scope, target)]?.takeUnless { failure ->
            ticket != null && ticket >= failure.revision || failure.retryAt != null && time >= failure.retryAt
        }
        fun stop(failure: Failure): Nothing {
            val code = failure.status?.let { "（HTTP $it）" }.orEmpty()
            error("自动选音上次失败$code，已暂停重复请求，请重试播放或手动指定声音")
        }
        blocked(null)?.let(::stop)
        // 上章某人没选到，仍可为本章新增角色或同一角色的另一个时期选音。
        val allowed = targets.filterTo(linkedSetOf()) { blocked(it) == null }
        if (allowed.isEmpty() && targets.isNotEmpty()) stop(checkNotNull(blocked(targets.first())))
        return allowed
    }

    @Synchronized
    fun record(scope: Scope, targets: Set<RoleVoiceKey>, ticket: Long?, error: Exception?) {
        if (targets.isEmpty()) return
        val failure = error?.generationFailure()
        val status = failure?.httpStatus
        val recoverable = status == 408 || status == 429 || status != null && status in 500..599 ||
            failure?.reason == AiGenerationFailureReason.NETWORK ||
            failure?.reason == AiGenerationFailureReason.TIMEOUT ||
            failure?.reason == AiGenerationFailureReason.INTERRUPTED
        val delay = (failure?.retryAfterSeconds ?: 0L).coerceIn(30L, Int.MAX_VALUE.toLong()) * 1000L
        val result = Failure(++revision, if (recoverable) now() + delay else null, status)
        // 鉴权、地址错误与限流同样影响本书其它章节的预取。
        if (status == 401 || status == 403 || status == 404 || status == 429) failures[Key(scope, null)] = result
        targets.forEach { target ->
            val key = Key(scope, target)
            val retry = ticket == null && failures.containsKey(key)
            failures[key] = if (retry) result.copy(retryAt = null) else result
        }
        while (failures.size > 512) failures.remove(failures.keys.first())
    }

    @Synchronized
    fun clear(scope: Scope, targets: Set<RoleVoiceKey>) {
        failures.remove(Key(scope, null))
        targets.forEach { failures.remove(Key(scope, it)) }
    }
}
