package io.legado.app.ui.tasks

import android.os.Bundle
import android.widget.Toast
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.help.tasks.ScheduledTaskBackgroundState
import io.legado.app.help.tasks.ScheduledTasks
import io.legado.app.ui.design.components.compose.NgActionMenuHostBinding
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.utils.viewbindingdelegate.viewBinding

class ScheduledTasksActivity : BaseActivity<NgActionMenuHostBinding>() {
    override val binding by viewBinding(NgActionMenuHostBinding::inflate)
    override val bindNgToolbarMenu = false
    private var guideVisible by mutableStateOf(false)
    private var backgroundState: ScheduledTaskBackgroundState? by mutableStateOf(null)
    private val guidePreferences by lazy { getSharedPreferences("scheduled_task_background_guide", MODE_PRIVATE) }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        guideVisible = savedInstanceState?.getBoolean("backgroundGuideVisible", false) == true
        backgroundState = ScheduledTaskBackgroundAccess.read(this)
        binding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        binding.setContent {
            NgAppTheme {
                val rows by ScheduledTasks.rows.collectAsState()
                val error by ScheduledTasks.error.collectAsState()
                val registered by ScheduledTasks.jobRegistered.collectAsState()
                ScheduledTasksScreen(
                    rows, error, onBack = ::finish,
                    onBackgroundSettings = ::showBackgroundSettings,
                    onAutoChanged = ::configureAutomatic,
                )
                val state = backgroundState
                if (guideVisible && state != null) {
                    TaskBackgroundSettingsDialog(
                        state = state,
                        registered = registered,
                        hasEnabledTasks = rows.any { it.definition.available && it.saved.config.enabled },
                        onDismiss = { guideVisible = false },
                        onOpenAppSettings = { openBackgroundSettings(false) },
                        onBatteryRequest = { openBackgroundSettings(true) },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        backgroundState = ScheduledTaskBackgroundAccess.read(this)
        ScheduledTasks.refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("backgroundGuideVisible", guideVisible)
        super.onSaveInstanceState(outState)
    }

    private fun configureAutomatic(id: String, enabled: Boolean) {
        val current = ScheduledTasks.rows.value.firstOrNull { it.definition.id == id } ?: return
        if (current.saved.config.enabled == enabled || (enabled && !current.definition.available)) return
        ScheduledTasks.configure(id) { it.copy(enabled = enabled) }
        if (enabled && !guidePreferences.getBoolean("shown", false)) {
            backgroundState = ScheduledTaskBackgroundAccess.read(this)
            // 一台设备一次。普通设备未被系统限制时，不因默认电池优化强制打扰。
            if (backgroundState?.shouldShowFirstGuide == true) {
                guidePreferences.edit().putBoolean("shown", true).apply()
                guideVisible = true
            }
        }
    }

    private fun showBackgroundSettings() {
        backgroundState = ScheduledTaskBackgroundAccess.read(this)
        guidePreferences.edit().putBoolean("shown", true).apply()
        guideVisible = true
        ScheduledTasks.refresh()
    }

    private fun openBackgroundSettings(battery: Boolean) {
        backgroundState = ScheduledTaskBackgroundAccess.read(this)
        if (battery && backgroundState?.batteryExempt == true) return
        val opened = if (battery) ScheduledTaskBackgroundAccess.requestBatteryExemption(this)
            else ScheduledTaskBackgroundAccess.openAppSettings(this)
        if (!opened) {
            backgroundState = ScheduledTaskBackgroundAccess.read(this)
            Toast.makeText(this, R.string.scheduled_task_background_settings_unavailable, Toast.LENGTH_SHORT).show()
        }
    }
}
