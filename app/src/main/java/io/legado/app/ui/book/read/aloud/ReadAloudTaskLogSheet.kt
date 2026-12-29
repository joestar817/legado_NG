package io.legado.app.ui.book.read.aloud

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.help.tts.ReadAloudTaskLog
import io.legado.app.help.tts.ReadAloudTaskLog.Stage
import io.legado.app.help.tts.readAloudTaskLog
import io.legado.app.model.ReadBook
import io.legado.app.ui.design.components.compose.NgLazyListFastScroller
import io.legado.app.ui.design.components.compose.NgLazyListFastScrollerVariant
import io.legado.app.ui.design.theme.NgTheme
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal const val LISTENING_LOG_TITLE = "AI 听书日志"

@Composable
private fun listeningLog(): ReadAloudTaskLog.Snapshot {
    val state by readAloudTaskLog.state.collectAsStateWithLifecycle()
    return state.forBook(ReadBook.book?.bookUrl)
}

@Composable
internal fun listeningLogSummary(): String = listeningLog().entrySummary()

internal fun ReadAloudTaskLog.Snapshot.entrySummary(): String = when {
    current?.stage?.failed == true -> current.stage.label
    next?.stage?.failed == true -> "下一章${next.stage.label}"
    waitingSince != null -> "正在等待下一段音频"
    current?.stage == Stage.READY && next?.stage == Stage.AUDIO -> "下一章预合成 · ${next.ready}/${next.total}"
    else -> current?.summary ?: "查看分镜、合成和下一章进度"
}

private val ReadAloudTaskLog.Snapshot.historyStart: Int
    get() = (if (current == null) 0 else 2) + (if (events.isEmpty()) 0 else 1)

/** 优先定位实际失败事件。若历史已清空或超出保留上限，仍可定位原任务的当前状态。 */
internal fun ReadAloudTaskLog.Snapshot.failurePosition(eventId: Long?): Int? {
    if (eventId == null) return null
    val index = events.indexOfFirst { it.id == eventId && it.failed }
    return when {
        index >= 0 -> historyStart + index
        current?.failureEventId == eventId -> 0
        next?.failureEventId == eventId -> 1
        else -> null
    }
}

@Composable
internal fun ReadAloudTaskLogSheetContent(failureEventId: Long? = null, onBack: () -> Unit) {
    val state = listeningLog()
    val canClear = state.events.isNotEmpty()
    Column(Modifier.fillMaxSize().navigationBarsPadding().padding(vertical = 6.dp)) {
        ListeningSubDrawerHeader(
            title = LISTENING_LOG_TITLE,
            onBack = onBack,
            modifier = Modifier.padding(horizontal = 12.dp),
            centeredTrailingContent = {
                Text(
                    text = stringResource(R.string.clear_records),
                    color = Color(NgTheme.colors.primary).copy(alpha = if (canClear) 1f else .4f),
                    fontSize = 14.sp,
                    maxLines = 1,
                    modifier = Modifier.clickable(
                        enabled = canClear, role = Role.Button, onClick = readAloudTaskLog::clearHistory,
                    ).padding(horizontal = 4.dp, vertical = 10.dp),
                )
            },
        )
        ListeningLogContent(state, failureEventId)
    }
}

@Composable
private fun ListeningLogContent(state: ReadAloudTaskLog.Snapshot, failureEventId: Long?) {
    val target = state.failurePosition(failureEventId)
    // 只决定初次打开的位置。任务更新和手动滚动时由稳定的条目 key 保持视口。
    val list = rememberLazyListState(initialFirstVisibleItemIndex = target ?: 0)
    val time = remember { SimpleDateFormat("HH:mm:ss", Locale.ROOT) }
    val accent = Color(NgTheme.colors.primary)
    Box(Modifier.fillMaxSize().padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
        if (state.current == null && state.events.isEmpty()) {
            Text("本书暂无听书记录", color = Color(NgTheme.colors.onSurfaceVariant), fontSize = 15.sp)
            return@Box
        }
        Box(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            ListeningSettingsGroup(title = null) {
                LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(vertical = 4.dp)) {
                    state.current?.let { current ->
                        item(key = "current") {
                            ChapterProgress("当前章", current, target == 0, state.waitingSince)
                        }
                        item(key = "next") {
                            ListeningDivider()
                            if (state.next != null) ChapterProgress("下一章", state.next, target == 1)
                            else LogText("下一章", "已到最后一章")
                        }
                    }
                    if (state.events.isNotEmpty()) {
                        item(key = "history") {
                            if (state.current != null) ListeningDivider()
                            Text(
                                "最近记录", color = accent, fontSize = 14.sp,
                                modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 2.dp),
                            )
                        }
                        items(state.events, key = { it.id }) { event ->
                            val timestamp = remember(event.id) { time.format(Date(event.time)) }
                            SelectionContainer {
                                LogText(event.chapter, event.message, event.failed, event.id == failureEventId, timestamp)
                            }
                        }
                    }
                }
            }
        }
        NgLazyListFastScroller(
            state = list,
            itemCount = state.historyStart + state.events.size,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp),
            variant = NgLazyListFastScrollerVariant.FLOATING_HANDLE,
        )
    }
}

@Composable
private fun ChapterProgress(
    label: String,
    progress: ReadAloudTaskLog.Progress,
    highlighted: Boolean,
    waitingSince: Long? = null,
) {
    val running = waitingSince != null || progress.active.isNotEmpty() || progress.casting || progress.stage.timed
    val now by produceState(System.nanoTime() / 1_000_000, running) {
        while (running) {
            value = System.nanoTime() / 1_000_000
            delay(1000)
        }
    }
    LogText("$label · ${progress.title}", progress.description(now, waitingSince), progress.stage.failed, highlighted)
}

internal fun ReadAloudTaskLog.Progress.description(now: Long, waitingSince: Long?): String = buildString {
    fun seconds(start: Long) = (now - start).coerceAtLeast(0L) / 1000
    if (stage != Stage.READY && (stage != Stage.AUDIO || (active.isEmpty() && !casting))) {
        append(stage.label)
        if (stage.timed) append(" · ${seconds(since)} 秒")
    }
    castingSince?.let { append("${Stage.CASTING.label} · ${seconds(it)} 秒") }
    if (active.isNotEmpty()) {
        if (isNotEmpty()) append('\n')
        append("合成中 ${active.keys.sorted().joinToString("、")} · 已用 ${seconds(active.values.min())} 秒")
    }
    if (total > 0) {
        if (isNotEmpty()) append('\n')
        append("已就绪 $ready/$total")
        paragraph?.let { append(" · 至第 $it 段") }
    }
    waitingSince?.let { append("\n等待下一段音频 · ${seconds(it)} 秒") }
}

@Composable
private fun LogText(
    label: String,
    content: String,
    failed: Boolean = false,
    highlighted: Boolean = false,
    timestamp: String? = null,
) {
    val colors = NgTheme.colors
    val muted = Color(colors.onSurfaceVariant)
    val highlight = if (highlighted) {
        Modifier.background(Color(colors.error).copy(alpha = .10f)).semantics { selected = true }
    } else Modifier
    Column(Modifier.fillMaxWidth().then(highlight).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                label,
                modifier = Modifier.weight(1f),
                color = if (timestamp == null) Color(colors.primary) else muted,
                fontSize = if (timestamp == null) 13.sp else 12.sp,
                lineHeight = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (timestamp != null) Text(timestamp, color = muted, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Text(
            content,
            modifier = Modifier.padding(top = 2.dp),
            color = Color(if (failed) colors.error else colors.onSurface),
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
    }
}
