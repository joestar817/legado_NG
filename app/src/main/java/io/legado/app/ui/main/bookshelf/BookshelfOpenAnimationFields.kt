package io.legado.app.ui.main.bookshelf

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.config.BookshelfOpenAnimation
import io.legado.app.help.config.BookshelfOpenStyle
import io.legado.app.ui.design.components.compose.NgFormGroup
import io.legado.app.ui.design.components.compose.NgFormGroupDivider
import io.legado.app.ui.design.components.compose.NgFormSelectMenuVariant
import io.legado.app.ui.design.components.compose.NgFormSelectOption
import io.legado.app.ui.design.components.compose.NgFormSelectRow
import io.legado.app.ui.design.components.compose.NgFormSwitchSettingRow
import io.legado.app.ui.design.components.compose.NgSlider
import io.legado.app.ui.design.components.compose.NgSliderVariant
import io.legado.app.ui.design.theme.NgTheme
import kotlin.math.roundToInt

internal val bookshelfOpenAnimationSaver = listSaver<BookshelfOpenAnimation, Any>(
    save = { listOf(it.enabled, it.style.value, it.speed, it.close) },
    restore = {
        BookshelfOpenAnimation(
            enabled = it[0] as Boolean,
            style = BookshelfOpenStyle.fromValue(it[1] as Int),
            speed = BookshelfOpenAnimation.normalizeSpeed(it[2] as Int),
            close = it[3] as Boolean,
        )
    },
)

@Composable
internal fun BookshelfOpenAnimationFields(
    options: BookshelfOpenAnimation,
    onChange: (BookshelfOpenAnimation) -> Unit,
) {
    val eInk = NgTheme.snapshot.isEInk
    NgFormGroup(title = stringResource(R.string.bookshelf_open_group)) {
        NgFormSwitchSettingRow(
            title = stringResource(R.string.bookshelf_open_animation),
            checked = options.enabled && !eInk,
            enabled = !eInk,
            onCheckedChange = { onChange(options.copy(enabled = it)) },
        )
        if (options.enabled && !eInk) {
            NgFormGroupDivider()
            NgFormSelectRow(
                title = stringResource(R.string.bookshelf_open_style),
                selectedValue = options.style.value.toString(),
                options = BookshelfOpenStyle.entries.map { style ->
                    val title = when (style) {
                        BookshelfOpenStyle.SPINE -> R.string.bookshelf_open_spine
                        BookshelfOpenStyle.LEAVES -> R.string.bookshelf_open_leaves
                        BookshelfOpenStyle.PUSH -> R.string.bookshelf_open_push
                    }
                    NgFormSelectOption(stringResource(title), style.value.toString())
                },
                onValueChange = { onChange(options.copy(style = BookshelfOpenStyle.fromValue(it.toInt()))) },
                arrowIcon = painterResource(R.drawable.ic_ng_spinner_arrow_down),
                menuVariant = NgFormSelectMenuVariant.END_ANCHORED_CONTENT,
            )
            NgFormGroupDivider()
            OpenSpeedRow(options.speed) { onChange(options.copy(speed = it)) }
            NgFormGroupDivider()
            NgFormSwitchSettingRow(
                title = stringResource(R.string.bookshelf_close_animation),
                checked = options.close,
                onCheckedChange = { onChange(options.copy(close = it)) },
            )
        }
    }
}

@Composable
private fun OpenSpeedRow(speed: Int, onChange: (Int) -> Unit) {
    val title = stringResource(R.string.bookshelf_open_speed)
    val valueText = "${speed / 100f}×"
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp).padding(start = 14.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontSize = 14.sp, lineHeight = 18.sp, color = Color(NgTheme.colors.onSurface))
        with(BookshelfOpenAnimation) {
            NgSlider(
                value = speed.toFloat(),
                onValueChange = { onChange(normalizeSpeed(it.roundToInt())) },
                valueRange = MIN_SPEED.toFloat()..MAX_SPEED.toFloat(),
                steps = (MAX_SPEED - MIN_SPEED) / STEP - 1,
                variant = NgSliderVariant.COMPACT,
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp).semantics {
                    contentDescription = title
                    stateDescription = valueText
                },
            )
        }
        Text(
            valueText,
            modifier = Modifier.widthIn(min = 42.dp),
            fontSize = 13.sp,
            lineHeight = 17.sp,
            textAlign = TextAlign.End,
            color = Color(NgTheme.colors.onSurfaceVariant),
        )
    }
}
