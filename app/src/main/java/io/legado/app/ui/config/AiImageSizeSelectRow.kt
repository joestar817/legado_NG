package io.legado.app.ui.config

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.ai.AiImageOutputSize
import io.legado.app.help.ai.selectionKey
import io.legado.app.ui.design.components.compose.NgFormSelectMenuVariant
import io.legado.app.ui.design.components.compose.NgFormSelectOption
import io.legado.app.ui.design.components.compose.NgFormSelectRow

@Composable
internal fun AiImageSizeSelectRow(
    sizes: List<AiImageOutputSize>,
    selected: AiImageOutputSize?,
    onSizeChange: (AiImageOutputSize) -> Unit,
    title: String = stringResource(R.string.ai_character_portrait_size),
    contentStartPadding: Dp = 14.dp,
) {
    val choices = remember(sizes) { sizes.sortedBy { it.width.compareTo(it.height) }.associateBy { it.selectionKey } }
    NgFormSelectRow(
        title = title,
        selectedValue = selected?.selectionKey.orEmpty(),
        options = choices.map { (key, entry) ->
            if (entry == AiImageOutputSize.ModelDefault) {
                return@map NgFormSelectOption(stringResource(R.string.ai_image_size_model_default), key)
            }
            val label = when {
                entry.width < entry.height -> R.string.ai_character_portrait_size_vertical
                entry.width > entry.height -> R.string.ai_character_portrait_size_horizontal
                else -> R.string.ai_character_portrait_size_square
            }
            NgFormSelectOption(stringResource(label, entry.width, entry.height), key)
        },
        onValueChange = { key -> choices[key]?.let(onSizeChange) },
        arrowIcon = painterResource(R.drawable.ic_ng_spinner_arrow_down),
        enabled = selected != null,
        menuVariant = NgFormSelectMenuVariant.END_ANCHORED_CONTENT,
        contentStartPadding = contentStartPadding,
        useVisibleWindowBounds = true,
    )
}
