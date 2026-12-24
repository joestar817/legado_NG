package io.legado.app.help.tasks

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import io.legado.app.R

internal data class ScheduledTaskDefinition(
    val id: String,
    val category: ScheduledTaskCategory,
    val title: String,
    @StringRes val actionRes: Int,
    @DrawableRes val iconRes: Int = R.drawable.ic_menu_tabler_clock,
    val available: Boolean,
    val execute: suspend () -> TaskResult,
    @StringRes val setupHintRes: Int? = null,
    val defaultMinuteOfDay: Int = 8 * 60,
    val scopeLabel: String? = null,
) {
    init { require(defaultMinuteOfDay in 0..1439) }

    val displayTitle: String get() = scopeLabel?.let { "$title · $it" } ?: title
}

internal fun interface ScheduledTaskSource {
    fun tasks(): List<ScheduledTaskDefinition>
}

/** 新增业务执行器时在这里接入模块的贡献，不修改调度、持久化或页面。 */
internal object ScheduledTaskRegistry {
    private val sources: List<ScheduledTaskSource> = listOf(
        io.legado.app.help.ai.WorkBuddyScheduledTasks,
    )

    fun tasks(): List<ScheduledTaskDefinition> = sources.flatMap { it.tasks() }.distinctBy { it.id }
}
