package io.legado.app.help.tasks

import android.content.Context
import android.util.AtomicFile
import com.google.gson.annotations.SerializedName
import io.legado.app.utils.GSON
import java.io.File
import java.io.FileNotFoundException

/** 独立的设备本地存储；不随备份迁移自动执行权限。仅保存配置及脱敏结果。 */
internal class ScheduledTaskStore(context: Context) {
    private data class DiskState(
        @SerializedName("tasks") val tasks: Map<String, TaskSavedState> = emptyMap(),
    )

    private val file = AtomicFile(File(context.noBackupFilesDir, "scheduled-tasks-v1.json"))
    private var entries: Map<String, TaskSavedState>? = null

    @Synchronized
    fun all(): Map<String, TaskSavedState> {
        entries?.let { return it }
        val loaded = try {
            GSON.fromJson(String(file.readFully(), Charsets.UTF_8), DiskState::class.java)?.tasks.orEmpty()
        } catch (_: FileNotFoundException) {
            emptyMap()
        }
        return loaded.also { entries = it }
    }

    @Synchronized
    fun update(id: String, block: (TaskSavedState) -> TaskSavedState) {
        val old = all()
        val next = old + (id to block(old[id] ?: TaskSavedState()))
        write(next)
    }

    /** 已移除的业务账号/注册项不能继续携带自动执行授权。 */
    @Synchronized
    fun disableAbsent(registeredIds: Set<String>) {
        val old = all()
        val next = old.mapValues { (id, state) ->
            if (id !in registeredIds && state.config.enabled) {
                state.copy(config = state.config.copy(enabled = false))
            } else state
        }
        if (next != old) write(next)
    }

    private fun write(next: Map<String, TaskSavedState>) {
        val output = file.startWrite()
        try {
            output.write(GSON.toJson(DiskState(next)).toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
            entries = next
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }
}
