package io.legado.app.ui.book.character

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgFloatingTitleToolbar
import io.legado.app.ui.design.components.compose.NgFloatingToolbarActionButton
import io.legado.app.ui.design.components.compose.NgMaterialRole
import io.legado.app.ui.design.components.compose.NgSettingsCardSurface
import io.legado.app.ui.design.theme.NgTheme

@Immutable
internal data class StoryboardDetailSummaryUi(
    val sceneCount: Int,
    val segmentCount: Int,
    val dialogueCount: Int,
    val personCount: Int,
)

@Composable
internal fun BookStoryboardDetailHeader(
    chapterTitle: String,
    summary: StoryboardDetailSummaryUi?,
    refreshEnabled: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        val corner = NgTheme.shapes.smallDp.dp
        NgFloatingTitleToolbar(
            title = chapterTitle,
            onBack = onBack,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
            titleFontWeight = FontWeight.Normal,
            cornerRadius = corner,
        ) {
            NgFloatingToolbarActionButton(
                iconRes = R.drawable.ic_refresh_black_24dp,
                contentDescription = stringResource(R.string.book_storyboard_regenerate),
                enabled = refreshEnabled,
                onClick = onRefresh,
            )
        }

        summary?.let { detail ->
            NgSettingsCardSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(52.dp),
                cornerRadius = corner,
                role = NgMaterialRole.CONTENT,
            ) {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val compact = maxWidth < 328.dp
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StoryboardSummaryMetric(
                            iconRes = R.drawable.ic_storyboard_summary_movie,
                            text = "${detail.sceneCount} 个场景 · ${detail.segmentCount} 个片段",
                            compact = compact,
                        )
                        StoryboardSummaryMetric(
                            iconRes = R.drawable.ic_ai_chat_suggestion,
                            text = "${detail.dialogueCount} 段对白 · ${detail.personCount} 个角色",
                            compact = compact,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun StoryboardSummaryMetric(
    @DrawableRes iconRes: Int,
    text: String,
    compact: Boolean,
) {
    val primary = Color(NgTheme.colors.onSurface)
    val secondary = Color(NgTheme.colors.onSurfaceVariant)
    val label = if (compact) text.replace(" ", "") else text
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = secondary,
            modifier = Modifier.size(15.dp),
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = buildAnnotatedString {
                var cursor = 0
                METRIC_VALUE_REGEX.findAll(label).forEach { match ->
                    if (match.range.first > cursor) {
                        withStyle(SpanStyle(color = secondary)) {
                            append(label.substring(cursor, match.range.first))
                        }
                    }
                    withStyle(
                        SpanStyle(
                            color = primary,
                            fontWeight = FontWeight.Medium,
                        ),
                    ) {
                        append(match.value)
                    }
                    cursor = match.range.last + 1
                }
                if (cursor < label.length) {
                    withStyle(SpanStyle(color = secondary)) {
                        append(label.substring(cursor))
                    }
                }
            },
            fontSize = if (compact) 12.sp else 13.sp,
            letterSpacing = 0.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val METRIC_VALUE_REGEX = Regex("""\d+|—""")
