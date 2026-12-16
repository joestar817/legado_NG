package io.legado.app.ui.design.components.compose

import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.legado.app.ui.design.theme.NgTheme

/**
 * 普通内容名称按容器选字号和行高，共用书架的名称字重。
 * 保留宿主字体、字间距与颜色。使用专门排版的入口可以只取 [nameWeight]。
 */
internal object NgContentTypography {
    val nameWeight: FontWeight
        @Composable
        @ReadOnlyComposable
        get() = FontWeight(NgTheme.typography.contentNameWeight)

    val listName: TextStyle
        @Composable get() = name(NgTheme.typography.itemTitleSp, 19)

    val denseListName: TextStyle
        @Composable get() = name(NgTheme.typography.compactItemTitleSp, 18)

    val compactListName: TextStyle
        @Composable get() = name(15, 19)

    val cardName: TextStyle
        @Composable get() = name(NgTheme.typography.itemTitleSp, 20)

    val compactCardName: TextStyle
        @Composable get() = name(15, 20)

    val headerName: TextStyle
        @Composable get() = name(NgTheme.typography.itemTitleSp, 22)

    val chapterName: TextStyle
        @Composable get() = name(17, 21)

    val longListHeader: TextStyle
        @Composable get() = regular(17, 21, FontWeight.Medium)

    val captionName: TextStyle
        @Composable get() = name(NgTheme.typography.summarySp, 18)

    val compactLabel: TextStyle
        @Composable get() = regular(11, 13, FontWeight.Normal)

    val smallSummary: TextStyle
        @Composable get() = regular(11, 14, FontWeight.Normal)

    @Composable
    private fun name(size: Int, lineHeight: Int) = regular(size, lineHeight, nameWeight)

    @Composable
    private fun regular(size: Int, lineHeight: Int, weight: FontWeight): TextStyle {
        val base = LocalTextStyle.current
        return remember(base, size, lineHeight, weight) {
            base.copy(fontSize = size.sp, lineHeight = lineHeight.sp, fontWeight = weight)
        }
    }
}
