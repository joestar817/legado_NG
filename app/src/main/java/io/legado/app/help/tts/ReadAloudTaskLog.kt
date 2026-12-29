package io.legado.app.help.tts

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 仅保留本书最近的听书任务。日志不接收正文、请求参数和原始异常。 */
internal val readAloudTaskLog = ReadAloudTaskLog()

internal class ReadAloudTaskLog(
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    enum class Stage(val label: String, val timed: Boolean = false) {
        PENDING("尚未预合成"),
        DISABLED("分镜预加载已关闭"),
        READING("正在准备章节", true),
        STORYBOARD("正在准备分镜", true),
        GENERATING("正在生成分镜", true),
        CASTING("正在分配发音人", true),
        WAIT_AUDIO("分镜已就绪，等待预合成"),
        AUDIO("正在准备音频"),
        READY("音频已就绪"),
        EMPTY("没有可朗读内容"),
        UNAVAILABLE("章节暂不可用"),
        CANCELLED("已取消"),
        STORYBOARD_FAILED("分镜失败"),
        CASTING_FAILED("选音失败"),
        AUDIO_FAILED("音频合成失败");

        val failed: Boolean
            get() = this == STORYBOARD_FAILED || this == CASTING_FAILED || this == AUDIO_FAILED
    }

    data class Progress(
        val index: Int,
        val title: String,
        val stage: Stage = Stage.PENDING,
        val since: Long = 0L,
        val total: Int = 0,
        val ready: Int = 0,
        val paragraph: Int? = null,
        val active: Map<Int, Long> = emptyMap(),
        val castingSince: Long? = null,
        val failureEventId: Long? = null,
    ) {
        val casting get() = castingSince != null
        val summary: String
            get() = when {
                stage != Stage.AUDIO -> stage.label
                active.isNotEmpty() -> "合成中 · 已就绪 $ready/$total"
                casting -> Stage.CASTING.label
                else -> "准备中 · 已就绪 $ready/$total"
            }
    }

    data class Event(val id: Long, val time: Long, val chapter: String, val message: String, val failed: Boolean)

    data class Snapshot(
        private val book: String? = null,
        val current: Progress? = null,
        val next: Progress? = null,
        val events: List<Event> = emptyList(),
        val waitingSince: Long? = null,
    ) {
        fun forBook(key: String?): Snapshot = if (book == key) this else Snapshot()
    }

    private val snapshots = MutableStateFlow(Snapshot())
    val state = snapshots.asStateFlow()
    private var current: Chapter? = null
    private var next: Chapter? = null
    private var eventId = 0L

    @Synchronized
    fun start(book: String?, index: Int, title: String?, hasNext: Boolean, preload: Boolean): Chapter {
        val task = Chapter(index)
        current = task
        next = if (hasNext) task.following else null
        val previous = snapshots.value.forBook(book)
        snapshots.value = Snapshot(
            book = book,
            current = Progress(index, task.title(title), Stage.READING, elapsed()),
            next = next?.let { Progress(index + 1, it.title(null), if (preload) Stage.PENDING else Stage.DISABLED) },
            events = previous.events,
        )
        task.event("开始准备朗读")
        return task
    }

    @Synchronized
    fun clearHistory() {
        snapshots.value = snapshots.value.copy(events = emptyList())
    }

    // 每次重建队列都换一组句柄。同章重试、换书及服务重启后，旧协程不能回写新进度。
    inner class Chapter(private val index: Int) {
        val following: Chapter by lazy { Chapter(index + 1) }

        fun title(name: String?): String = name?.trim()?.takeIf { it.isNotEmpty() }?.take(80)
            ?: "目录第 ${index + 1} 项"

        fun chapterTitle(name: String) = update { it.copy(title = title(name)) }

        private fun progress(): Progress? = when (this) {
            current -> snapshots.value.current
            next -> snapshots.value.next
            else -> null
        }

        private inline fun update(
            message: String? = null,
            failure: Boolean = false,
            change: (Progress) -> Progress = { it },
        ) = synchronized(this@ReadAloudTaskLog) {
            val snapshot = snapshots.value
            val old = progress() ?: return@synchronized
            var progress = change(old)
            val events = if (message == null) snapshot.events else {
                val event = Event(++eventId, System.currentTimeMillis(), progress.title, message, failure)
                // 目录和日志同时发布同一个事件编号。同名章节、同章重试都不按文案猜位置。
                if (failure) progress = progress.copy(failureEventId = event.id)
                listOf(event) + snapshot.events.take(99)
            }
            snapshots.value = if (current === this) snapshot.copy(current = progress, events = events)
                else snapshot.copy(next = progress, events = events)
        }

        fun event(message: String) = update(message)

        fun stage(stage: Stage, chapterTitle: String? = null) = update(stage.label, failure = stage.failed) {
            it.copy(
                title = if (chapterTitle == null) it.title else title(chapterTitle),
                stage = stage, since = elapsed(), active = emptyMap(), castingSince = null,
                failureEventId = null,
            )
        }

        fun cancelPreload() = synchronized(this@ReadAloudTaskLog) {
            if (current !== this) return@synchronized
            val phase = snapshots.value.next?.stage ?: return@synchronized
            if (phase.timed || phase == Stage.AUDIO || phase == Stage.WAIT_AUDIO) {
                next?.stage(Stage.CANCELLED)
            }
            // 即使预加载刚入队、尚未上报 READING，也不能再接收旧协程的回调。
            next = null
        }

        fun audio(total: Int, cached: Int = 0, paragraph: Int? = null) {
            val message = when {
                total == 0 -> Stage.EMPTY.label
                cached > 0 -> "复用开头 $cached/$total 个音频片段"
                else -> "准备音频 · 共 $total 个片段"
            }
            update(message) {
                val stage = when {
                    total == 0 -> Stage.EMPTY
                    cached == total -> Stage.READY
                    else -> Stage.AUDIO
                }
                it.copy(
                    stage = stage, since = elapsed(), total = total, ready = cached, paragraph = paragraph,
                    failureEventId = null,
                )
            }
        }

        fun casting(started: Boolean) = synchronized(this@ReadAloudTaskLog) {
            val old = progress() ?: return@synchronized
            if (old.casting == started) return@synchronized
            update(if (started) Stage.CASTING.label else "选音完成") {
                it.copy(castingSince = if (started) elapsed() else null)
            }
        }

        fun started(number: Int) = update {
            if (number in it.active) it else it.copy(active = it.active + (number to elapsed()))
        }

        fun finished(number: Int) = update {
            if (number in it.active) it.copy(active = it.active - number) else it
        }

        // 只在按原文顺序交付时推进；并发中先完成的后一句不能越过仍未返回的前一句。
        fun prepared(number: Int, paragraph: Int) = synchronized(this@ReadAloudTaskLog) {
            val old = progress() ?: return@synchronized
            if (old.stage != Stage.AUDIO || number != old.ready + 1 || number > old.total) return@synchronized
            val total = old.total
            val message = when {
                number == total -> "音频已就绪 $number/$total"
                number == 1 || number % 10 == 0 -> "连续就绪 $number/$total · 第 $paragraph 段"
                else -> null
            }
            update(message) {
                it.copy(
                    ready = number, paragraph = paragraph,
                    stage = if (number == total) Stage.READY else Stage.AUDIO,
                    since = elapsed(),
                )
            }
        }

        fun readyCount(): Int = synchronized(this@ReadAloudTaskLog) { progress()?.ready ?: 0 }

        fun playbackWaiting(waiting: Boolean) = synchronized(this@ReadAloudTaskLog) {
            if (this !== current) return@synchronized
            val snapshot = snapshots.value
            if (waiting == (snapshot.waitingSince != null)) return@synchronized
            val now = elapsed()
            snapshots.value = snapshot.copy(waitingSince = if (waiting) now else null)
            event(if (waiting) "等待下一段音频" else "恢复播放 · 等待 ${(now - (snapshot.waitingSince ?: now)) / 1000} 秒")
        }

        fun paused() = synchronized(this@ReadAloudTaskLog) {
            if (this !== current) return@synchronized
            snapshots.value = snapshots.value.copy(waitingSince = null)
            event("暂停播放")
        }

        fun handoff(hasNext: Boolean) = synchronized(this@ReadAloudTaskLog) {
            if (next !== this) return@synchronized
            current = this
            next = if (hasNext) following else null
            snapshots.value = snapshots.value.copy(
                current = snapshots.value.next,
                next = next?.let { Progress(index + 1, it.title(null)) },
                waitingSince = null,
            )
            event("切换到已预合成的章节")
        }

        fun stop() = synchronized(this@ReadAloudTaskLog) {
            if (current !== this) return@synchronized
            event("本次朗读已结束")
            current = null
            next = null
            snapshots.value = snapshots.value.copy(current = null, next = null, waitingSince = null)
        }
    }
}
