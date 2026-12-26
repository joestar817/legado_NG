package io.legado.app.ui.book.read.aloud

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.config.ReadAloudDialogueSettings
import io.legado.app.ui.config.NgThemeSheetActionButton
import io.legado.app.ui.design.components.compose.NgBottomDrawerSurface
import io.legado.app.ui.design.components.compose.NgFormSwitchSettingRow
import io.legado.app.ui.design.components.compose.NgLongDrawerHeader
import io.legado.app.ui.design.components.compose.NgSlider
import io.legado.app.ui.design.components.compose.NgSliderVariant
import io.legado.app.ui.design.components.compose.ngDrawerPrimaryTextColor
import io.legado.app.ui.design.theme.NgTheme
import kotlin.math.roundToInt

@Composable
internal fun DialogueSettingsSheet(
    settings: ReadAloudDialogueSettings,
    onBack: () -> Unit,
    onPreview: (ReadAloudDialogueSettings) -> Unit,
    onCommit: () -> Unit,
    onPreviewHeight: (Int) -> Unit,
) {
    val screenHeight = LocalConfiguration.current.screenHeightDp
    val compact = screenHeight < 640
    fun applySettings(next: ReadAloudDialogueSettings) {
        onPreview(next)
        onCommit()
    }
    DisposableEffect(Unit) {
        onDispose { onPreviewHeight(0) }
    }
    NgBottomDrawerSurface(
        Modifier.fillMaxWidth().heightIn(max = (screenHeight * .68f).dp)
            .onSizeChanged { onPreviewHeight(it.height) },
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp)) {
            NgLongDrawerHeader(
                title = stringResource(R.string.read_aloud_dialogue_settings),
                centerTitle = true,
                navigationContent = {
                    NgThemeSheetActionButton(
                        onClick = onBack,
                        contentDescription = stringResource(R.string.back),
                        touchSize = 40.dp,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_chevron_left_search), null,
                            modifier = Modifier.size(22.dp),
                            tint = ngDrawerPrimaryTextColor(Color(NgTheme.colors.onSurfaceVariant)),
                        )
                    }
                },
                centeredTrailingContent = {
                    Text(
                        text = stringResource(R.string.restore_default),
                        color = Color(NgTheme.colors.primary),
                        fontSize = 14.sp,
                        modifier = Modifier.clickable(role = Role.Button) {
                            applySettings(ReadAloudDialogueSettings())
                        }.padding(horizontal = 4.dp, vertical = 10.dp),
                    )
                },
            )
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()).padding(bottom = if (compact) 8.dp else 16.dp),
            ) {
                ListeningSettingsGroup(title = null) {
                    NgFormSwitchSettingRow(
                        title = stringResource(R.string.read_aloud_dialogue_sides),
                        summary = stringResource(
                            if (settings.separateSides) R.string.read_aloud_dialogue_sides_hint
                            else R.string.read_aloud_dialogue_left_hint,
                        ),
                        checked = settings.separateSides,
                        onCheckedChange = { applySettings(settings.copy(separateSides = it)) },
                    )
                    ListeningDivider()
                    NgFormSwitchSettingRow(
                        title = stringResource(R.string.read_aloud_dialogue_reveal),
                        summary = stringResource(R.string.read_aloud_dialogue_reveal_hint),
                        checked = settings.reveal,
                        onCheckedChange = { applySettings(settings.copy(reveal = it)) },
                    )
                }
                Spacer(Modifier.height(if (compact) 8.dp else 10.dp))
                ListeningSettingsGroup(title = null) {
                    DialogueSlider(
                        stringResource(R.string.read_aloud_dialogue_avatar), settings.avatarSize, "dp",
                        32f..52f, 4, compact, onCommit,
                    ) { onPreview(settings.copy(avatarSize = it)) }
                    ListeningDivider()
                    DialogueSlider(
                        stringResource(R.string.read_aloud_dialogue_font), settings.fontSize, "sp",
                        14f..23f, 8, compact, onCommit,
                    ) { onPreview(settings.copy(fontSize = it)) }
                    ListeningDivider()
                    DialogueSlider(
                        stringResource(R.string.read_aloud_dialogue_transparency), settings.transparency, "%",
                        0f..100f, 0, compact, onCommit,
                    ) { onPreview(settings.copy(transparency = it)) }
                }
            }
        }
    }
}

@Composable
private fun DialogueSlider(
    title: String,
    value: Int,
    unit: String,
    limits: ClosedFloatingPointRange<Float>,
    steps: Int,
    compact: Boolean,
    onCommit: () -> Unit,
    onChange: (Int) -> Unit,
) {
    Column(Modifier.padding(horizontal = 14.dp).padding(top = if (compact) 4.dp else 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = Color(NgTheme.colors.onSurface), fontSize = 14.sp, lineHeight = 18.sp)
            Text("$value$unit", color = Color(NgTheme.colors.onSurfaceVariant), fontSize = 13.sp)
        }
        NgSlider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = limits,
            steps = steps,
            variant = if (steps > 0) NgSliderVariant.DISCRETE else NgSliderVariant.CONTINUOUS,
            onValueChangeFinished = onCommit,
            modifier = Modifier.height(if (compact) 36.dp else 42.dp)
                .semantics { contentDescription = title },
        )
    }
}
