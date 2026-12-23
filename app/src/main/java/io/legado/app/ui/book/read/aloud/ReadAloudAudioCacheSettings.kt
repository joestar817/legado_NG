package io.legado.app.ui.book.read.aloud

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import io.legado.app.R
import io.legado.app.help.tts.ReadAloudAudioCacheBudget
import io.legado.app.ui.design.components.compose.NgActionDialogWindow
import io.legado.app.ui.design.components.compose.NgConfirmationDialog
import io.legado.app.ui.design.components.compose.NgInputDialogContent
import io.legado.app.ui.design.components.compose.NgSingleChoiceDialogContent
import io.legado.app.ui.design.components.compose.NgSingleChoiceOption
import java.util.Locale

@Composable
internal fun ReadAloudAudioCacheLimitDialog(
    limitGiB: Int,
    usageBytes: Long?,
    onDismiss: () -> Unit,
    onChange: (Int) -> Unit,
) {
    var custom by remember { mutableStateOf(false) }
    var pendingLimit by remember { mutableStateOf<Int?>(null) }
    fun acceptValue(gib: Int) {
        if (gib == limitGiB) {
            onDismiss()
            return
        }
        // If the current estimate is not available, be conservative on reductions.
        if (gib < limitGiB &&
            (usageBytes == null || usageBytes > ReadAloudAudioCacheBudget.bytes(gib))
        ) {
            custom = false
            pendingLimit = gib
        } else {
            onChange(gib)
            onDismiss()
        }
    }

    val pending = pendingLimit
    when {
        pending != null -> NgConfirmationDialog(
            title = stringResource(R.string.read_aloud_audio_cache_reduce_title),
            message = stringResource(R.string.read_aloud_audio_cache_reduce_message, pending),
            confirmText = stringResource(R.string.ok),
            onDismiss = onDismiss,
            onConfirm = { onChange(pending); onDismiss() },
        )
        custom -> {
            var input by remember { mutableStateOf(limitGiB.toString()) }
            val value = ReadAloudAudioCacheBudget.customValue(input)
            NgActionDialogWindow(onDismiss = onDismiss) {
                NgInputDialogContent(
                    title = stringResource(R.string.read_aloud_audio_cache_custom_title),
                    value = input,
                    onValueChange = { input = it },
                    onCancel = onDismiss,
                    onConfirm = { value?.let { acceptValue(it) } },
                    confirmEnabled = value != null,
                    isError = input.isNotBlank() && value == null,
                    supportingText = stringResource(
                        R.string.read_aloud_audio_cache_custom_range,
                        ReadAloudAudioCacheBudget.MIN_GIB,
                        ReadAloudAudioCacheBudget.MAX_GIB,
                    ),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        }
        else -> {
            val presets = ReadAloudAudioCacheBudget.presets
            val isCustom = limitGiB !in presets
            NgActionDialogWindow(onDismiss = onDismiss) {
                NgSingleChoiceDialogContent(
                    title = stringResource(R.string.read_aloud_audio_cache_limit),
                    options = presets.map { NgSingleChoiceOption("$it GiB", it.toString()) } +
                        NgSingleChoiceOption(
                            if (isCustom) stringResource(R.string.read_aloud_audio_cache_custom_current, limitGiB)
                            else stringResource(R.string.read_aloud_audio_cache_custom),
                            "custom",
                        ),
                    selectedValue = if (isCustom) "custom" else limitGiB.toString(),
                    onSelected = { value ->
                        if (value == "custom") custom = true
                        else value.toIntOrNull()?.let { acceptValue(it) }
                    },
                )
            }
        }
    }
}

internal fun formatReadAloudAudioCacheSize(bytes: Long): String =
    if (bytes >= ReadAloudAudioCacheBudget.GIB) String.format(
        Locale.getDefault(), "%.2f GiB", bytes.toDouble() / ReadAloudAudioCacheBudget.GIB,
    ) else String.format(Locale.getDefault(), "%.1f MiB", bytes.toDouble() / (1024 * 1024))
