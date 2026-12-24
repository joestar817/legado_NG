package io.legado.app.help.ai

import io.legado.app.R
import io.legado.app.help.tasks.ScheduledTaskCategory
import io.legado.app.help.tasks.ScheduledTaskDefinition
import io.legado.app.help.tasks.ScheduledTaskSource
import io.legado.app.help.tasks.TaskOutcome
import io.legado.app.help.tasks.TaskResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException

/** 复用现有个人账号签到接口和互斥锁，绝不持久化 token 或绕过授权。 */
internal object WorkBuddyScheduledTasks : ScheduledTaskSource {
    internal data class CreditChange(val accountId: String, val revision: Long)
    private val _creditChange = MutableStateFlow<CreditChange?>(null)
    val creditChange = _creditChange.asStateFlow()

    private fun invalidateCredits(accountId: String) {
        _creditChange.value = CreditChange(accountId, (_creditChange.value?.revision ?: 0L) + 1)
    }

    override fun tasks(): List<ScheduledTaskDefinition> {
        val accounts = workBuddySessions.accounts().filter { it.enterpriseId == null }
        val labels = workBuddyAccountLabels(accounts, "WorkBuddy")
        return if (accounts.isEmpty()) listOf(definition(null, null)) else accounts.map {
            definition(it, labels[it.id])
        }
    }

    private fun definition(account: AiWorkBuddyAccount?, label: String?): ScheduledTaskDefinition {
        val accountId = account?.id
        return ScheduledTaskDefinition(
            id = "workbuddy.daily." + (accountId ?: "unconfigured"),
            category = ScheduledTaskCategory.AI_PROVIDER,
            title = "WorkBuddy",
            scopeLabel = label,
            actionRes = R.string.scheduled_task_claim_credits,
            available = account != null && !account.reauthorizationRequired,
            execute = { claim(accountId) },
            setupHintRes = R.string.ai_workbuddy_sign_in_required,
            defaultMinuteOfDay = 10,
        )
    }

    private suspend fun claim(id: String?): TaskResult {
        // 以任务注册的账号为准，不切换当前 AI 使用账号。
        val account = workBuddySessions.account(id)
        if (id == null || account == null ||
            account.enterpriseId != null || account.reauthorizationRequired
        ) return TaskResult(TaskOutcome.FAILURE)
        return try {
            val result = workBuddySessions.claimDailyCredits(id)
            invalidateCredits(id)
            when (result.checkIn.status) {
                AiWorkBuddyCheckInStatus.CLAIMED -> TaskResult(TaskOutcome.SUCCESS)
                AiWorkBuddyCheckInStatus.UNAVAILABLE, AiWorkBuddyCheckInStatus.AVAILABLE -> TaskResult(TaskOutcome.FAILURE)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: AiWorkBuddyException) {
            val outcome = when {
                error.messageRes == R.string.ai_workbuddy_sign_in_required ||
                    error.messageRes == R.string.ai_workbuddy_session_expired ||
                    error.messageRes == R.string.ai_workbuddy_personal_credits_only ||
                    error.status == 401 || error.status == 403 -> TaskOutcome.FAILURE
                error.messageRes == R.string.ai_workbuddy_invalid_response ||
                    error.status == 408 || error.status == 429 ||
                    (error.status ?: 0) >= 500 -> TaskOutcome.RETRYABLE_FAILURE
                else -> TaskOutcome.FAILURE
            }
            TaskResult(outcome)
        } catch (_: IOException) {
            // 如果 POST 的响应丢失，下次先调用现有 status 接口，再决定是否领取。
            TaskResult(TaskOutcome.RETRYABLE_FAILURE)
        }
    }
}
