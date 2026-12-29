package io.legado.app.ui.book.read.config

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.config.ReadPageEffect
import io.legado.app.ui.design.components.compose.NgFormGroupDivider
import io.legado.app.ui.design.components.compose.NgSlider
import io.legado.app.ui.design.theme.NgTheme
import kotlin.math.roundToInt

@Composable
internal fun ReadPageEffectSettings(state: ReadMoreConfigUiState, actions: ReadMoreConfigActions) {
    val colors = NgTheme.colors
    val content = Color(colors.onSurface)
    var expanded by rememberSaveable { mutableStateOf(true) }
    NgFormGroupDivider()
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
        EditorNavigationRow(
            title = stringResource(R.string.read_effect_style),
            summary = stringResource(state.pageEffect.label),
            color = content,
            expanded = expanded,
            rowHeight = 46.dp,
            arrowVariant = EditorNavigationArrowVariant.RIGHT_TO_DOWN,
            onClick = { expanded = !expanded },
        )
        if (expanded) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ReadPageEffect.entries.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { item ->
                            val selected = item == state.pageEffect
                            Column(
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) Color(colors.selectedContainer) else Color.Transparent)
                                    .selectable(selected, role = Role.RadioButton) {
                                        if (!selected) actions.onEffectChanged(item)
                                    }
                                    .padding(vertical = 5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Image(painterResource(item.picture), null, Modifier.size(43.dp, 33.dp))
                                Text(
                                    stringResource(item.label),
                                    color = if (selected) Color(colors.primary) else content,
                                    fontSize = 13.sp, lineHeight = 17.sp, textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
            val label = stringResource(R.string.read_effect_speed)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, color = content, fontSize = 14.sp)
                Text("${state.pageEffectSpeed}×", color = Color(colors.primary), fontSize = 14.sp)
            }
            NgSlider(
                value = state.pageEffectSpeed,
                valueRange = .5f..2f,
                steps = 14,
                visualSteps = 0,
                emphasizedValue = 1f,
                onValueChange = { actions.onEffectSpeedChanged((it * 10).roundToInt() / 10f) },
                modifier = Modifier.padding(bottom = 6.dp).semantics { contentDescription = label },
            )
        }
    }
}

private val ReadPageEffect.picture get() = when (this) {
    ReadPageEffect.CURL -> R.drawable.read_effect_curl
    ReadPageEffect.GLIDE -> R.drawable.read_effect_glide
    ReadPageEffect.FAN -> R.drawable.read_effect_fan
    ReadPageEffect.INK -> R.drawable.read_effect_ink
    ReadPageEffect.FIREFLIES -> R.drawable.read_effect_fireflies
    ReadPageEffect.LINES -> R.drawable.read_effect_lines
}
