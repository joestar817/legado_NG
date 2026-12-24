package io.legado.app.help.tasks

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import android.os.PersistableBundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import splitties.init.appCtx
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicBoolean

internal data class ScheduledTaskRow(
    val definition: ScheduledTaskDefinition,
    val saved: TaskSavedState,
    val running: Boolean = false,
) {
    val runsToday: List<TaskRunRecord> get() = DailyTaskPolicy.todayRuns(saved.runs, ZonedDateTime.now())
    val completedToday: Boolean get() = runsToday.any { it.outcome.completed }
    val canRunManually: Boolean get() = DailyTaskPolicy.canRunManually(definition.available, running)
    val nextRetryAt: Long? get() = if (definition.available && !running)
        DailyTaskPolicy.nextRetryAt(saved.config, saved.runs, ZonedDateTime.now())
        else null
}

/** 一个持久化系统任务驱动所有注册项；无开启且可用任务时取消，不保活进程。 */
internal object ScheduledTasks {
    private const val JOB_ID = 0x4e4754
    internal const val RETRY_JOB_ID = 0x4e4755
    private const val RETRY_AT_KEY = "retryAt"
    private val retryJobActive = AtomicBoolean(false)
    @Volatile private var foreground = false
    private var foregroundRetry: Job? = null
    private var foregroundRetryAt: Long? = null
    private const val INTERVAL = 30 * 60 * 1000L
    private val store by lazy { ScheduledTaskStore(appCtx) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val manualRequested = AtomicBoolean(false)
    private val running = mutableSetOf<String>()
    private val _rows = MutableStateFlow<List<ScheduledTaskRow>>(emptyList())
    val rows = _rows.asStateFlow()
    private val _error = MutableStateFlow(false)
    val error = _error.asStateFlow()
    private val _jobRegistered = MutableStateFlow<Boolean?>(null)
    val jobRegistered = _jobRegistered.asStateFlow()
    private var lastForeground = -60_000L

    private fun snapshot(): List<ScheduledTaskRow> {
        val all = store.all()
        return ScheduledTaskRegistry.tasks().map { task ->
            ScheduledTaskRow(task, all[task.id] ?: TaskSavedState.initial(task.defaultMinuteOfDay),
                task.id in running)
        }
    }

    private fun publish(): List<ScheduledTaskRow> = snapshot().also { _rows.value = it }

    private fun reconcile(rows: List<ScheduledTaskRow>) {
        val scheduler = appCtx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        store.disableAbsent(rows.mapTo(mutableSetOf()) { it.definition.id })
        val active = rows.any { it.saved.config.enabled && it.definition.available }
        if (!active) {
            scheduler.cancel(JOB_ID)
            _jobRegistered.value = false
        } else {
            val registered = scheduler.allPendingJobs.any { it.id == JOB_ID }
            _jobRegistered.value = registered
            if (!registered) {
                val info = JobInfo.Builder(JOB_ID, ComponentName(appCtx, ScheduledTaskJobService::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .setPeriodic(INTERVAL)
                    .build()
                check(scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS)
                _jobRegistered.value = true
            }
        }
        reconcileRetry(scheduler, rows.mapNotNull { it.nextRetryAt }.minOrNull())
    }

    /** 只注册最早的一次重试；不把周期任务改成每分钟轮询，不替换正在执行的系统 Job。 */
    private fun reconcileRetry(scheduler: JobScheduler, at: Long?) {
        if (!retryJobActive.get()) {
            val pending = scheduler.allPendingJobs.firstOrNull { it.id == RETRY_JOB_ID }
            if (at == null) {
                if (pending != null) scheduler.cancel(RETRY_JOB_ID)
            } else if (pending?.extras?.getLong(RETRY_AT_KEY, -1L) != at) {
                val info = JobInfo.Builder(RETRY_JOB_ID, ComponentName(appCtx, ScheduledTaskJobService::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .setMinimumLatency((at - System.currentTimeMillis()).coerceAtLeast(0L))
                    .setExtras(PersistableBundle().apply { putLong(RETRY_AT_KEY, at) })
                    .build()
                check(scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS)
            }
        }
        val foregroundAt = at.takeIf { foreground }
        if (foregroundRetryAt == foregroundAt && foregroundRetry?.isActive == true) return
        foregroundRetry?.cancel()
        foregroundRetry = null
        foregroundRetryAt = foregroundAt
        if (foregroundAt != null) {
            // 已到期但没有网络时退避，避免前台循环空转。
            val wait = (foregroundAt - System.currentTimeMillis()).let { if (it <= 0) 30_000L else it }
            foregroundRetry = scope.launch {
                delay(wait)
                mutex.withLock {
                    foregroundRetry = null
                    foregroundRetryAt = null
                }
                if (foreground) launchAction { runDue(TaskTrigger.FOREGROUND) }
            }
        }
    }

    internal fun setRetryJobActive(active: Boolean) {
        retryJobActive.set(active)
        if (!active) refresh()
    }

    private fun launchAction(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
                _error.value = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _error.value = true
            }
        }
    }

    fun refresh() = launchAction { mutex.withLock { reconcile(publish()) } }

    @Synchronized
    fun onForeground() {
        val now = SystemClock.elapsedRealtime()
        val wasForeground = foreground
        foreground = true
        if (wasForeground && now - lastForeground < 60_000L) return
        lastForeground = now
        launchAction { runDue(TaskTrigger.FOREGROUND) }
    }

    fun onBackground() {
        foreground = false
        refresh()
    }

    fun configure(id: String, change: (DailyTaskConfig) -> DailyTaskConfig) = launchAction {
        mutex.withLock {
            val row = snapshot().firstOrNull { it.definition.id == id } ?: return@withLock
            val updated = DailyTaskPolicy.applyConfiguration(
                row.saved.config, change(row.saved.config), ZonedDateTime.now(),
            )
            if (updated.enabled && !row.definition.available) return@withLock
            store.update(id) { it.copy(config = updated) }
            reconcile(publish())
        }
        runDue(TaskTrigger.CONFIGURATION)
    }

    // 合并执行中的重复点击；只约束并发，不把历史成功当作拒绝手动执行的条件。
    private fun launchManual(block: suspend () -> Unit) {
        if (!manualRequested.compareAndSet(false, true)) return
        launchAction {
            try {
                mutex.withLock { block(); reconcile(publish()) }
            } finally {
                manualRequested.set(false)
            }
        }
    }

    fun runNow(id: String) = launchManual { execute(id, TaskTrigger.MANUAL) }

    fun runAll() = launchManual {
        snapshot().filter { it.saved.config.enabled && it.canRunManually }
            .forEach { execute(it.definition.id, TaskTrigger.MANUAL) }
    }

    @Suppress("DEPRECATION")
    suspend fun runDue(trigger: TaskTrigger) {
        require(trigger.automatic)
        mutex.withLock {
            if (store.all().values.none { it.config.enabled }) {
                reconcile(emptyList())
                return@withLock
            }
            val rows = publish()
            reconcile(rows)
            val network = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            if (network.activeNetworkInfo?.isConnected != true) return@withLock
            rows.forEach {
                val now = ZonedDateTime.now()
                if (it.definition.available && DailyTaskPolicy.isDue(it.saved.config, it.saved.runs, now)) {
                    execute(it.definition.id, trigger)
                }
            }
            reconcile(publish())
        }
    }

    private suspend fun execute(id: String, trigger: TaskTrigger) {
        val automatic = trigger.automatic
        val row = snapshot().firstOrNull { it.definition.id == id } ?: return
        val def = row.definition
        if (!row.canRunManually) return
        val now = ZonedDateTime.now()
        if (automatic && !DailyTaskPolicy.isDue(row.saved.config, row.saved.runs, now)) return
        // 先写入中断占位，进程被杀也有尝试次数上限；重复调用由业务服务器状态保护。
        val retryNumber = if (automatic) DailyTaskPolicy.retryNumber(row.saved.runs, now) else 0
        val pending = TaskRunRecord(now.toInstant().toEpochMilli(), now.toLocalDate().toString(),
            automatic, TaskOutcome.RETRYABLE_FAILURE, trigger, retryNumber)
        store.update(id) { it.copy(config = row.saved.config, runs = (listOf(pending) + it.runs).take(60)) }
        running.add(id)
        try {
            publish()
            val result = try {
                def.execute()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                TaskResult(TaskOutcome.FAILURE)
            }
            store.update(id) {
                it.copy(runs = listOf(pending.copy(outcome = result.outcome, finishedAtMillis = System.currentTimeMillis())) + it.runs.drop(1))
            }
        } finally {
            running.remove(id)
            publish()
        }
    }
}

/** Android 自行在可用网络及后台配额允许时唤醒；不申请精确闹钟权限。 */
class ScheduledTaskJobService : JobService() {
    private val work = mutableMapOf<Int, Job>()
    override fun onStartJob(params: JobParameters): Boolean {
        val retry = params.jobId == ScheduledTasks.RETRY_JOB_ID
        if (retry) ScheduledTasks.setRetryJobActive(true)
        work[params.jobId] = CoroutineScope(Dispatchers.Main.immediate).launch {
            var reschedule = false
            try {
                kotlinx.coroutines.withContext(Dispatchers.IO) { ScheduledTasks.runDue(TaskTrigger.SYSTEM) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                reschedule = true
            }
            work.remove(params.jobId)
            jobFinished(params, reschedule)
            if (retry) ScheduledTasks.setRetryJobActive(false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work.remove(params.jobId)?.cancel()
        if (params.jobId == ScheduledTasks.RETRY_JOB_ID) ScheduledTasks.setRetryJobActive(false)
        else ScheduledTasks.refresh() // 周期任务被系统中断时，持久化占位也应重新计算重试。
        return true
    }
}
