package io.legado.app.help.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream

internal data class ReadAloudAudioTask<T>(
    val cacheKey: String,
    val engineKey: String,
    val concurrencyLimit: (Int) -> Int,
    val prepare: suspend () -> T
)

internal fun hasReadAloudPlayablePrefix(
    preparedItemCount: Int,
    totalItemCount: Int,
    minimumPrefixCount: Int = 1,
): Boolean = totalItemCount > 0 && preparedItemCount >= minimumPrefixCount.coerceIn(1, totalItemCount)

/** At chapter start, a spoken title must be accompanied by the first audible body item. */
internal fun readAloudStartupPrefixCount(
    itemParagraphs: List<Int>,
    firstIsSpokenTitle: Boolean,
): Int {
    if (itemParagraphs.isEmpty()) return 0
    if (!firstIsSpokenTitle) return 1
    val firstBody = itemParagraphs.indexOfFirst { it != itemParagraphs.first() }
    return if (firstBody >= 0) firstBody + 1 else itemParagraphs.size
}

/** Hold only the startup prefix, then pass ordered completed items through without further delay. */
internal class ReadAloudStartupBuffer<T>(private val minimumPrefixCount: Int) {
    private val pending = arrayListOf<T>()
    private var opened = false
    val pendingCount: Int get() = pending.size

    fun offer(items: List<T>): List<T> {
        if (opened) return items
        pending.addAll(items)
        if (pending.size < minimumPrefixCount) return emptyList()
        opened = true
        return pending.toList().also { pending.clear() }
    }
}

internal fun hasReadAloudProductionGap(
    enqueuedItemCount: Int,
    totalItemCount: Int
): Boolean = enqueuedItemCount in 0 until totalItemCount

internal fun readAloudWholeChapterPageEndIndex(pageCount: Int): Int? =
    (pageCount - 1).takeIf { it >= 0 }

internal fun readAloudPlaybackCompletionTarget(
    currentParagraphIndex: Int,
    paragraphCount: Int,
    isSilent: (Int) -> Boolean
): Int {
    var target = (currentParagraphIndex + 1).coerceIn(0, paragraphCount)
    while (target < paragraphCount && isSilent(target)) {
        target++
    }
    return target
}

internal enum class ReadAloudPlaylistAppendAction {
    NONE,
    START,
    RESUME
}

internal fun readAloudPlaylistAppendAction(
    resumeProductionGap: Boolean,
    wasPlaylistEmpty: Boolean,
    playbackIdle: Boolean
): ReadAloudPlaylistAppendAction = when {
    resumeProductionGap -> ReadAloudPlaylistAppendAction.RESUME
    wasPlaylistEmpty && playbackIdle -> ReadAloudPlaylistAppendAction.START
    else -> ReadAloudPlaylistAppendAction.NONE
}

/**
 * Tracks whether an empty ExoPlayer queue means a real chapter end or only a
 * temporary gap while later TTS items are still being prepared.
 */
internal class ReadAloudPlaylistProductionState {
    private var generation = 0L
    private var producing = false
    private var endedWhileProducing = false

    @Synchronized
    fun begin(): Long {
        generation += 1L
        producing = true
        endedWhileProducing = false
        return generation
    }

    @Synchronized
    fun isCurrent(token: Long): Boolean = token == generation

    @Synchronized
    fun continueProduction(token: Long): Boolean {
        if (token != generation) return false
        producing = true
        return true
    }

    @Synchronized
    fun onItemAppended(token: Long): Boolean {
        if (token != generation) return false
        val shouldResume = producing && endedWhileProducing
        endedWhileProducing = false
        return shouldResume
    }

    @Synchronized
    fun onPlaybackEnded(): Boolean {
        if (!producing) return true
        endedWhileProducing = true
        return false
    }

    @Synchronized
    fun finish(token: Long): Boolean {
        if (token != generation) return false
        producing = false
        val shouldFinishChapter = endedWhileProducing
        endedWhileProducing = false
        return shouldFinishChapter
    }

    @Synchronized
    fun cancel(token: Long) {
        if (token != generation) return
        producing = false
        endedWhileProducing = false
    }
}

/**
 * 按播放顺序交付结果，同时让不同引擎在各自配额内并行准备音频。
 */
internal suspend fun <T> prepareReadAloudAudioTasks(
    tasks: List<ReadAloudAudioTask<T>>,
    globalConcurrency: StateFlow<Int>,
    onPreparedInOrder: suspend (T) -> Unit = {}
) = coroutineScope {
    if (tasks.isEmpty()) return@coroutineScope
    val uniqueTasks = linkedMapOf<String, ReadAloudAudioTask<T>>()
    tasks.forEach { task -> uniqueTasks.putIfAbsent(task.cacheKey, task) }
    val results = uniqueTasks.keys.associateWith { CompletableDeferred<T>() }
    val pending = uniqueTasks.values.toMutableList()
    // 引擎 ID 表示一项完成，null 只唤醒调度器。调高时无需等上一句返回。
    val wakeups = Channel<String?>(Channel.UNLIMITED)

    val scheduler = launch {
        val changes = launch {
            globalConcurrency.collect { wakeups.trySend(null) }
        }
        val activeByEngine = hashMapOf<String, Int>()
        var activeCount = 0
        try {
            while (pending.isNotEmpty() || activeCount > 0) {
                // 调低时让在途合成自然完成，空出名额后再发下一条。
                val globalLimit = globalConcurrency.value.coerceAtLeast(1)
                while (activeCount < globalLimit) {
                    val taskIndex = pending.indexOfFirst { task ->
                        activeByEngine.getOrDefault(task.engineKey, 0) <
                                task.concurrencyLimit(globalLimit).coerceAtLeast(1)
                    }
                    if (taskIndex < 0) break
                    val task = pending.removeAt(taskIndex)
                    activeCount++
                    activeByEngine[task.engineKey] =
                        activeByEngine.getOrDefault(task.engineKey, 0) + 1
                    launch {
                        try {
                            results.getValue(task.cacheKey).complete(task.prepare())
                        } catch (e: Throwable) {
                            results.getValue(task.cacheKey).completeExceptionally(e)
                        } finally {
                            wakeups.trySend(task.engineKey)
                        }
                    }
                }
                if (activeCount > 0) {
                    val engineKey = wakeups.receive() ?: continue
                    activeCount--
                    val remaining = activeByEngine.getOrDefault(engineKey, 1) - 1
                    if (remaining == 0) activeByEngine.remove(engineKey)
                    else activeByEngine[engineKey] = remaining
                }
            }
        } finally {
            changes.cancel()
            wakeups.close()
        }
    }

    try {
        tasks.forEach { task ->
            onPreparedInOrder(results.getValue(task.cacheKey).await())
        }
        scheduler.join()
    } finally {
        scheduler.cancel()
    }
}

internal suspend fun writeReadAloudAudioAtomically(
    target: File,
    input: InputStream
): File {
    target.parentFile?.mkdirs()
    if (target.isFile) {
        input.close()
        return target
    }
    val part = File.createTempFile("${target.name}.", ".part", target.parentFile)
    try {
        input.use { source ->
            part.outputStream().buffered().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = source.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        }
        currentCoroutineContext().ensureActive()
        if (target.isFile) {
            part.delete()
            return target
        }
        check(part.renameTo(target)) { "朗读音频缓存发布失败：${target.name}" }
        if (input is TtsMarkedAudioStream) input.publish(target)
        return target
    } catch (e: Throwable) {
        part.delete()
        throw e
    }
}
