package io.legado.app.help.tasks

import com.google.gson.annotations.SerializedName
import java.time.ZonedDateTime
import java.time.LocalTime
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId

/** 业务模块注册任务，调度层只认识稳定 ID、可用性、时区和执行契约。 */
internal enum class ScheduledTaskCategory { AI_PROVIDER, TTS_ENGINE, BOOK_SOURCE }

internal enum class TaskOutcome {
    // 已发布的本地开发记录按原语义读取，升级不丢执行历史。
    @SerializedName(value = "success", alternate = ["completed", "already_completed"]) SUCCESS,
    @SerializedName("retryable_failure") RETRYABLE_FAILURE,
    @SerializedName(value = "failure", alternate = ["unavailable", "requires_action"]) FAILURE;

    val completed: Boolean get() = this == SUCCESS
}

internal data class TaskResult(val outcome: TaskOutcome)

internal enum class TaskTrigger {
    @SerializedName("manual") MANUAL,
    @SerializedName("system") SYSTEM,
    @SerializedName("foreground") FOREGROUND,
    @SerializedName("configuration") CONFIGURATION;

    val automatic: Boolean get() = this != MANUAL
}

internal data class DailyTaskConfig(
    @SerializedName("enabled") val enabled: Boolean = false,
    @SerializedName("minuteOfDay") val minuteOfDay: Int = 8 * 60,
    @SerializedName("catchUp") val catchUp: Boolean = true,
    // 新启用或调整时间后，不补设定之前已过去的周期。旧记录缺省0，保留已开启计划。
    @SerializedName("firstEligibleAtMillis") val firstEligibleAtMillis: Long = 0L,
    // 本地日历日期使首次执行资格在设备改变时区后仍跟随本地时钟。
    @SerializedName("firstEligibleDate") val firstEligibleDate: String? = null,
    @SerializedName("retryEnabled") val retryEnabled: Boolean = true,
    @SerializedName("retryIntervalMinutes") val retryIntervalMinutes: Int = 1,
    @SerializedName("maxRetries") val maxRetries: Int = 3,
)

internal data class TaskRunRecord(
    @SerializedName("atMillis") val atMillis: Long,
    @SerializedName("day") val day: String,
    @SerializedName("automatic") val automatic: Boolean,
    @SerializedName("outcome") val outcome: TaskOutcome,
    @SerializedName("trigger") val trigger: TaskTrigger? = null,
    @SerializedName("retryNumber") val retryNumber: Int = 0,
    @SerializedName("finishedAtMillis") val finishedAtMillis: Long? = null,
)

internal data class TaskSavedState(
    @SerializedName("config") val config: DailyTaskConfig = DailyTaskConfig(),
    @SerializedName("runs") val runs: List<TaskRunRecord> = emptyList(),
) {
    companion object {
        fun initial(defaultMinuteOfDay: Int): TaskSavedState {
            require(defaultMinuteOfDay in 0..1439)
            return TaskSavedState(config = DailyTaskConfig(minuteOfDay = defaultMinuteOfDay))
        }
    }
}

internal object DailyTaskPolicy {
    const val MIN_RETRY_INTERVAL = 1
    const val MAX_RETRY_INTERVAL = 120
    const val MIN_RETRIES = 1
    const val MAX_RETRIES = 10
    private const val SCHEDULE_WINDOW_MINUTES = 60

    /** 手动执行不受当日成功、时间或自动开关限制；具体业务负责自身幂等。 */
    fun canRunManually(available: Boolean, running: Boolean): Boolean = available && !running

    /** 只有真正启用过的计划才有补执行资格；修改时间也从新计划下一次发生算起。 */
    fun applyConfiguration(previous: DailyTaskConfig, requested: DailyTaskConfig, now: ZonedDateTime): DailyTaskConfig {
        require(requested.minuteOfDay in 0..1439)
        require(requested.retryIntervalMinutes in MIN_RETRY_INTERVAL..MAX_RETRY_INTERVAL)
        require(requested.maxRetries in MIN_RETRIES..MAX_RETRIES)
        if (!requested.enabled) return requested.copy(firstEligibleAtMillis = 0L, firstEligibleDate = null)
        if (previous.enabled && previous.minuteOfDay == requested.minuteOfDay) {
            return requested.copy(firstEligibleAtMillis = previous.firstEligibleAtMillis, firstEligibleDate = previous.firstEligibleDate)
        }
        val localTime = LocalTime.of(requested.minuteOfDay / 60, requested.minuteOfDay % 60)
        val today = now.toLocalDate().atTime(localTime).atZone(now.zone)
        val next = if (today.isBefore(now)) now.toLocalDate().plusDays(1).atTime(localTime).atZone(now.zone) else today
        return requested.copy(firstEligibleAtMillis = next.toInstant().toEpochMilli(), firstEligibleDate = next.toLocalDate().toString())
    }

    private fun firstEligibleDate(config: DailyTaskConfig): LocalDate? =
        config.firstEligibleDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            // 旧版所有计划固定使用北京时间；仅用于读取原先保存的首个日期，不参与新调度。
            ?: config.firstEligibleAtMillis.takeIf { it > 0 }?.let {
                Instant.ofEpochMilli(it).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate()
            }

    private fun eligible(config: DailyTaskConfig, now: ZonedDateTime): Boolean =
        config.enabled && config.minuteOfDay in 0..1439 &&
            firstEligibleDate(config)?.let { !now.toLocalDate().isBefore(it) } != false &&
            now.hour * 60 + now.minute >= config.minuteOfDay

    /** 历史日期保留原记录；当前日归属从真实时间戳按设备当前时区重算。 */
    fun todayRuns(runs: List<TaskRunRecord>, now: ZonedDateTime): List<TaskRunRecord> =
        runs.filter { Instant.ofEpochMilli(it.atMillis).atZone(now.zone).toLocalDate() == now.toLocalDate() }

    /** 单日自动尝试独立计数；手动成功停止计划，手动失败不消耗或重启自动重试。 */
    fun nextRetryAt(config: DailyTaskConfig, runs: List<TaskRunRecord>, now: ZonedDateTime): Long? {
        if (!eligible(config, now) || !config.retryEnabled ||
            config.retryIntervalMinutes !in MIN_RETRY_INTERVAL..MAX_RETRY_INTERVAL ||
            config.maxRetries !in MIN_RETRIES..MAX_RETRIES) return null
        val today = todayRuns(runs, now)
        if (today.any { it.outcome.completed }) return null
        val auto = today.filter { it.automatic }
        val last = auto.maxByOrNull { it.atMillis } ?: return null
        if (last.outcome != TaskOutcome.RETRYABLE_FAILURE || auto.size > config.maxRetries) return null
        val next = (last.finishedAtMillis ?: last.atMillis) + config.retryIntervalMinutes * 60_000L
        val end = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        return next.takeIf { it < end }
    }

    fun retryNumber(runs: List<TaskRunRecord>, now: ZonedDateTime): Int =
        todayRuns(runs, now).count { it.automatic }

    /** 只补当天；关闭补执行时初次执行限一小时，已开始的重试链仍可完成。 */
    fun isDue(config: DailyTaskConfig, runs: List<TaskRunRecord>, now: ZonedDateTime): Boolean {
        if (!eligible(config, now)) return false
        val today = todayRuns(runs, now)
        if (today.any { it.outcome.completed }) return false
        if (today.any { it.automatic }) {
            return nextRetryAt(config, runs, now)?.let { it <= now.toInstant().toEpochMilli() } == true
        }
        val elapsed = now.hour * 60 + now.minute - config.minuteOfDay
        return config.catchUp || elapsed < SCHEDULE_WINDOW_MINUTES
    }
}
