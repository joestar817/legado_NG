package io.legado.app.ui.tasks

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import io.legado.app.help.tasks.ScheduledTaskBackgroundState
import io.legado.app.help.tasks.classifyBackgroundVendor

/** 只读取 Android 公开状态。允许的系统设置入口也必须由用户点击触发。 */
internal object ScheduledTaskBackgroundAccess {
    fun read(context: Context): ScheduledTaskBackgroundState {
        val batteryExempt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
                    .isIgnoringBatteryOptimizations(context.packageName)
            }.getOrNull()
        } else null
        val restricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isBackgroundRestricted
            }.getOrNull()
        } else null
        return ScheduledTaskBackgroundState(
            batteryExempt, restricted, classifyBackgroundVendor(Build.MANUFACTURER, Build.BRAND),
        )
    }

    fun openAppSettings(context: Context): Boolean =
        open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context))) ||
            open(context, Intent(Settings.ACTION_APPLICATION_SETTINGS))

    /**
     * 复用应用现有 REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 权限；仅用户明确点击时
     * 发起标准系统确认框。拒绝、已授权或厂商不支持时不反复请求。
     */
    fun requestBatteryExemption(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || read(context).batteryExempt != false) return false
        return open(context, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri(context))) ||
            open(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) ||
            openAppSettings(context)
    }

    private fun packageUri(context: Context) = Uri.fromParts("package", context.packageName, null)

    private fun open(context: Context, intent: Intent): Boolean = runCatching {
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}
