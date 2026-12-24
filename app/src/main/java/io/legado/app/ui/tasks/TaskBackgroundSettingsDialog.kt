package io.legado.app.ui.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.tasks.BackgroundVendor
import io.legado.app.help.tasks.ScheduledTaskBackgroundState
import io.legado.app.ui.design.components.compose.NgActionDialogContent
import io.legado.app.ui.design.components.compose.NgActionDialogWindow
import io.legado.app.ui.design.components.compose.NgFormActionButton
import io.legado.app.ui.design.components.compose.NgFormActionButtonAppearance
import io.legado.app.ui.design.theme.NgTheme

@Composable
internal fun TaskBackgroundSettingsDialog(
    state: ScheduledTaskBackgroundState,
    registered: Boolean?,
    hasEnabledTasks: Boolean,
    onDismiss: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onBatteryRequest: () -> Unit,
) {
    val batteryPrimary = state.primaryIsBatteryRequest
    NgActionDialogWindow(onDismiss = onDismiss) {
        NgActionDialogContent(
            title = stringResource(R.string.scheduled_task_background_title),
            cancelText = stringResource(R.string.scheduled_task_close),
            confirmText = stringResource(
                if (batteryPrimary) R.string.scheduled_task_background_ignore_battery
                else R.string.scheduled_task_background_open_settings,
            ),
            onCancel = onDismiss,
            onConfirm = if (batteryPrimary) onBatteryRequest else onOpenAppSettings,
            cancelEnabled = true,
            confirmEnabled = true,
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BackgroundStatusRow(
                    stringResource(R.string.scheduled_task_background_registration),
                    stringResource(when {
                        !hasEnabledTasks -> R.string.scheduled_task_background_no_enabled
                        registered == true -> R.string.scheduled_task_background_registered
                        registered == false -> R.string.scheduled_task_background_not_registered
                        else -> R.string.scheduled_task_background_checking
                    }),
                )
                BackgroundStatusRow(
                    stringResource(R.string.scheduled_task_background_battery),
                    stringResource(when (state.batteryExempt) {
                        true -> R.string.scheduled_task_background_exempted
                        false -> R.string.scheduled_task_background_optimized
                        null -> R.string.scheduled_task_background_unknown
                    }),
                )
                BackgroundStatusRow(
                    stringResource(R.string.scheduled_task_background_restriction),
                    stringResource(when (state.backgroundRestricted) {
                        true -> R.string.scheduled_task_background_restricted
                        false -> R.string.scheduled_task_background_not_restricted
                        null -> R.string.scheduled_task_background_unknown
                    }),
                )
                Text(
                    text = stringResource(when (state.vendor) {
                        BackgroundVendor.ZTE -> R.string.scheduled_task_background_zte_hint
                        BackgroundVendor.CUSTOM_ANDROID -> R.string.scheduled_task_background_vendor_hint
                        BackgroundVendor.OTHER -> R.string.scheduled_task_background_default_hint
                    }),
                    fontSize = 13.sp, lineHeight = 18.sp,
                    color = Color(NgTheme.colors.onSurfaceVariant),
                )
                Text(
                    stringResource(R.string.scheduled_task_background_stop_hint),
                    fontSize = 13.sp, lineHeight = 18.sp,
                    color = Color(NgTheme.colors.onSurfaceVariant),
                )
                if (batteryPrimary || state.batteryExempt == false) {
                    NgFormActionButton(
                        text = stringResource(
                            if (batteryPrimary) R.string.scheduled_task_background_open_settings
                            else R.string.scheduled_task_background_ignore_battery,
                        ),
                        onClick = if (batteryPrimary) onOpenAppSettings else onBatteryRequest,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                        appearance = NgFormActionButtonAppearance.TEXT,
                    )
                }
            }
        }
    }
}

@Composable
private fun BackgroundStatusRow(title: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 19.sp,
            color = Color(NgTheme.colors.onSurface))
        Text(value, fontSize = 13.sp, lineHeight = 18.sp,
            color = Color(NgTheme.colors.onSurfaceVariant))
    }
}
