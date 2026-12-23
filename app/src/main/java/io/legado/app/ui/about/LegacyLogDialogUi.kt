package io.legado.app.ui.about

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import io.legado.app.ui.design.components.compose.NgDialogDocument
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.theme.NgTheme

@Composable
internal fun LegacyLogDialogLayout(
    title: String,
    actions: List<NgPanelAction>,
    showDocumentBackground: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    NgDialogPanel(
        title = title,
        modifier = Modifier.fillMaxSize(),
        actions = actions,
        scrollBody = false,
    ) {
        NgDialogDocument(
            padding = PaddingValues(0.dp),
            showBackground = showDocumentBackground,
            content = content,
        )
    }
}

@Composable
internal fun legacyLogTextStyle(
    color: Color,
    fontSize: TextUnit,
    fontFamily: FontFamily? = NgTheme.fontFamily,
    textAlign: TextAlign = TextAlign.Unspecified,
): TextStyle = TextStyle(
    color = color,
    fontSize = fontSize,
    fontFamily = fontFamily,
    fontWeight = FontWeight.Normal,
    textAlign = textAlign,
    lineHeight = TextUnit.Unspecified,
    platformStyle = PlatformTextStyle(includeFontPadding = true),
)

@Composable
internal fun LegacyRotateLoading(
    visible: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    var topDegree by remember { mutableIntStateOf(10) }
    var bottomDegree by remember { mutableIntStateOf(190) }
    var arc by remember { mutableFloatStateOf(10f) }
    var changeBigger by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            topDegree = (topDegree + 10) % 360
            bottomDegree = (bottomDegree + 10) % 360
            if (changeBigger) {
                if (arc < 160f) arc += 2.5f
            } else if (arc > 10f) {
                arc -= 5f
            }
            if (arc >= 160f || arc <= 10f) changeBigger = !changeBigger
        }
    }
    Canvas(modifier = modifier.size(36.dp)) {
        val strokeWidth = 2.dp.toPx()
        val inset = strokeWidth * 2f
        val shadowOffset = 2.dp.toPx()
        val arcSize = Size(
            width = size.width - inset * 2f,
            height = size.height - inset * 2f,
        )
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        listOf(topDegree.toFloat(), bottomDegree.toFloat()).forEach { start ->
            drawArc(
                color = Color(0x1A000000),
                startAngle = start,
                sweepAngle = arc,
                useCenter = false,
                topLeft = Offset(inset + shadowOffset, inset + shadowOffset),
                size = arcSize,
                style = stroke,
            )
            drawArc(
                color = color,
                startAngle = start,
                sweepAngle = arc,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = stroke,
            )
        }
    }
}
