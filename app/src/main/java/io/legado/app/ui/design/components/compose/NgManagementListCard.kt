package io.legado.app.ui.design.components.compose

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.components.NgManagementListCardVariant
import io.legado.app.ui.design.components.NgManagementTrailing
import io.legado.app.ui.design.components.NgStatusTagSpec
import io.legado.app.ui.design.components.NgStatusTagStyle
import io.legado.app.ui.design.theme.NgTheme

/**
 * 与已验收 View 版相同的管理列表卡片骨架。
 *
 * 业务页面负责 UiModel、排序和菜单；组件只维护信息层级与点击区域。
 */
enum class NgManagementListCardSize { STANDARD, COMPACT_SINGLE_LINE }

@Composable
fun NgManagementListCard(
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    headerTags: List<NgStatusTagSpec> = emptyList(),
    detailTags: List<NgStatusTagSpec> = emptyList(),
    variant: NgManagementListCardVariant = NgManagementListCardVariant.DEFAULT,
    trailing: NgManagementTrailing = NgManagementTrailing.NONE,
    trailingContentDescription: String? = null,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLeadingClick: (() -> Unit)? = null,
    onTrailingClick: (() -> Unit)? = null,
    trailingModifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null,
    containerColor: Color? = null,
    borderColor: Color? = null,
    borderWidth: Dp = 0.dp,
    titleColor: Color? = null,
    titleFontFamily: FontFamily? = null,
    size: NgManagementListCardSize = NgManagementListCardSize.STANDARD,
    summaryTag: NgStatusTagSpec? = null,
    titleFontWeight: FontWeight? = null,
    detailCaption: String? = null,
    leading: @Composable () -> Unit
) {
    require(headerTags.size <= 2) { "Management card supports at most 2 header tags" }
    require(detailTags.size <= 3) { "Management card supports at most 3 detail tags" }
    val isTask = variant == NgManagementListCardVariant.TASK_COMPACT
    require(!isTask || (detailTags.size == 1 && summaryTag == null && headerTags.isEmpty()))
    val isCompactGrid = variant == NgManagementListCardVariant.COMPACT_GRID
    val isMultilineSummary = variant == NgManagementListCardVariant.MULTILINE_SUMMARY
    val isProviderTwoRow = variant == NgManagementListCardVariant.PROVIDER_TWO_ROW
    val inlineSummaryTag = summaryTag?.takeIf { isProviderTwoRow && detailTags.isNotEmpty() }
    val compactLine = size == NgManagementListCardSize.COMPACT_SINGLE_LINE
    require(!compactLine || (summary.isNullOrEmpty() && headerTags.isEmpty() && detailTags.isEmpty() && summaryTag == null))
    val shape = RoundedCornerShape(
        if (compactLine || isTask) 12.dp else if (isCompactGrid) NgTheme.shapes.smallDp.dp else NgTheme.shapes.largeDp.dp
    )
    val resolvedContainerColor = containerColor ?: ngContentCardColor()
    val selectionWidth = when {
        !selected -> 0.dp
        compactLine || isCompactGrid -> 4.dp
        else -> 6.dp
    }
    val leadingWidth = if (compactLine || isCompactGrid) 44.dp else 58.dp
    val trailingWidth = when {
        trailingContent != null -> if (isTask) 54.dp else if (isCompactGrid) 30.dp else 36.dp
        trailing != NgManagementTrailing.NONE && onTrailingClick != null -> 36.dp
        isCompactGrid -> 6.dp
        else -> 14.dp
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (compactLine) 48.dp else if (isTask) 74.dp else if (isCompactGrid) 54.dp else 70.dp)
            .clip(shape)
            .ngListCardBackground(resolvedContainerColor)
            .then(
                if (borderColor != null && borderWidth > 0.dp) {
                    Modifier.border(borderWidth, borderColor, shape)
                } else {
                    Modifier
                }
            )
            .then(
                if (selected) {
                    Modifier.semantics { this.selected = true }
                } else {
                    Modifier
                }
            )
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        // 让中间的名称和标签按实际换行决定高度。两侧操作区跟随最终高度，不预估行数。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = selectionWidth + leadingWidth + if (isCompactGrid) 0.dp else 4.dp,
                    end = trailingWidth,
                    top = if (compactLine || isCompactGrid || isTask) 6.dp else 10.dp,
                    bottom = if (compactLine || isCompactGrid || isTask) 6.dp else 10.dp,
                ),
            verticalArrangement = Arrangement.Center
        ) {
            NgManagementTitleRow(headerTags, isProviderTwoRow) { titleModifier ->
                Text(
                    text = title,
                    modifier = titleModifier,
                    color = titleColor ?: ngDrawerPrimaryTextColor(colorResource(R.color.ng_on_surface)),
                    fontFamily = titleFontFamily,
                    fontSize = if (compactLine || isTask) 16.sp else if (isCompactGrid) {
                        NgTheme.typography.denseItemTitleSp.sp
                    } else {
                        NgTheme.typography.itemTitleSp.sp
                    },
                    lineHeight = if (isCompactGrid) 14.sp else 19.sp,
                    letterSpacing = 0.sp,
                    fontWeight = titleFontWeight ?: NgContentTypography.nameWeight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isTask && !summary.isNullOrBlank()) {
                Text(
                    text = summary,
                    color = ngDrawerSecondaryTextColor(colorResource(R.color.ng_on_surface_variant)),
                    fontSize = 12.sp, lineHeight = 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (isTask && detailTags.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NgStatusTag(detailTags.first())
                    if (!detailCaption.isNullOrBlank()) {
                        Text(detailCaption, fontSize = 11.sp, lineHeight = 15.sp,
                            color = ngDrawerSecondaryTextColor(colorResource(R.color.ng_on_surface_variant)),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else if (detailTags.isNotEmpty()) {
                Spacer(Modifier.height(if (isCompactGrid) 3.dp else 6.dp))
                NgStatusTagRow(
                    tags = detailTags,
                    modifier = Modifier.fillMaxWidth(),
                    providerRow = isProviderTwoRow,
                    leadingTag = inlineSummaryTag,
                )
            }
            if (summaryTag != null && inlineSummaryTag == null) {
                Spacer(Modifier.height(if (isProviderTwoRow) 6.dp else 4.dp))
                NgStatusTag(spec = summaryTag)
            }
            if (!isTask && !summary.isNullOrBlank()) {
                Spacer(Modifier.height(if (isCompactGrid) 1.dp else 4.dp))
                Text(
                    text = summary,
                    color = ngDrawerSecondaryTextColor(colorResource(R.color.ng_on_surface_variant)),
                    fontSize = if (isCompactGrid) {
                        NgTheme.typography.denseItemSummarySp.sp
                    } else {
                        NgTheme.typography.summarySp.sp
                    },
                    lineHeight = if (isCompactGrid) 12.sp else 16.sp,
                    fontWeight = FontWeight.Normal,
                    letterSpacing = 0.sp,
                    maxLines = if (isMultilineSummary) 2 else 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(Modifier.matchParentSize(), verticalAlignment = Alignment.CenterVertically) {
            if (selected) {
                Box(Modifier.width(selectionWidth).fillMaxHeight().background(Color(NgTheme.colors.primary)))
            }
            Box(
                modifier = Modifier
                    .width(leadingWidth)
                    .fillMaxHeight()
                    .then(if (onLeadingClick != null) Modifier.clickable(onClick = onLeadingClick) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                leading()
            }
            Spacer(Modifier.weight(1f))
            if (trailingContent != null) {
                Box(
                    modifier = Modifier.width(trailingWidth).fillMaxHeight(),
                    contentAlignment = Alignment.Center,
                ) {
                    trailingContent()
                }
            } else if (trailing != NgManagementTrailing.NONE && onTrailingClick != null) {
                NgManagementTrailingIcon(
                    trailing = trailing,
                    contentDescription = trailingContentDescription,
                    modifier = trailingModifier,
                    onClick = onTrailingClick,
                )
            }
        }
    }
}

/** 36dp 视觉槽，不引入 Material IconButton 的 48dp 最小布局约束。 */
@Composable
fun NgManagementTrailingIcon(
    trailing: NgManagementTrailing,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    require(trailing != NgManagementTrailing.NONE) {
        "NgManagementTrailingIcon requires DRAG or MORE"
    }
    Box(
        modifier = modifier
            .width(36.dp)
            .fillMaxHeight()
            .then(
                if (onClick != null) {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier.semantics {
                        contentDescription?.let { this.contentDescription = it }
                    }
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(
                when (trailing) {
                    NgManagementTrailing.DRAG -> R.drawable.ic_drag_handle
                    NgManagementTrailing.MORE -> R.drawable.ic_more_vert
                    NgManagementTrailing.NONE -> error("Handled above")
                }
            ),
            contentDescription = if (onClick != null) contentDescription else null,
            modifier = Modifier.size(20.dp),
            tint = colorResource(R.color.ng_on_surface)
        )
    }
}

@Composable
fun NgManagementLeadingIcon(
    painter: Painter,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    tint: Color = Color.Unspecified,
    containerColor: Color? = null
) {
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(containerColor ?: colorResource(R.color.ng_icon_container))
            .padding(7.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painter,
            contentDescription = contentDescription,
            modifier = Modifier.size(24.dp),
            tint = tint
        )
    }
}

@Composable
fun NgManagementLeadingIcon(
    @DrawableRes iconRes: Int,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    tint: Color = Color.Unspecified,
    containerColor: Color? = null
) {
    NgManagementLeadingIcon(
        painter = painterResource(iconRes),
        modifier = modifier,
        contentDescription = contentDescription,
        tint = tint,
        containerColor = containerColor
    )
}

@Composable
fun NgManagementLeadingText(
    text: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    textColor: Color = Color(NgTheme.colors.primary),
    variant: NgManagementListCardVariant = NgManagementListCardVariant.DEFAULT,
) {
    val isCompactGrid = variant == NgManagementListCardVariant.COMPACT_GRID
    Box(
        modifier = modifier
            .size(if (isCompactGrid) 30.dp else 38.dp)
            .clip(CircleShape)
            .background(colorResource(R.color.ng_icon_container))
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = if (isCompactGrid) NgTheme.typography.denseBadgeSp.sp else 15.sp,
            lineHeight = if (isCompactGrid) 14.sp else 18.sp,
            letterSpacing = 0.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                fontFamily = NgTheme.fontFamily,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = LineHeightStyle(
                    alignment = LineHeightStyle.Alignment.Center,
                    trim = LineHeightStyle.Trim.Both,
                ),
            ),
            modifier = Modifier.defaultMinSize(minWidth = 24.dp)
        )
    }
}

/** 能排下时保持提供商名称紧跟状态、技能标签靠右。空间不足时，状态整组另起一行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NgManagementTitleRow(
    tags: List<NgStatusTagSpec>,
    providerRow: Boolean,
    title: @Composable (Modifier) -> Unit,
) {
    val header = if (providerRow) Modifier.heightIn(min = 24.dp) else Modifier
    if (tags.isEmpty()) {
        Box(header.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
            title(Modifier)
        }
        return
    }
    require(tags.all { it.style == NgStatusTagStyle.COMPACT }) {
        "Header tags must use COMPACT style"
    }
    FlowRow(
        modifier = header.fillMaxWidth(),
        horizontalArrangement = if (providerRow) Arrangement.spacedBy(4.dp) else Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        title(Modifier.align(Alignment.CenterVertically).padding(end = if (providerRow) 0.dp else 8.dp))
        NgStatusTagRow(
            tags = tags,
            modifier = Modifier.align(Alignment.CenterVertically),
            providerRow = providerRow,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NgStatusTagRow(
    tags: List<NgStatusTagSpec>,
    modifier: Modifier,
    providerRow: Boolean,
    leadingTag: NgStatusTagSpec? = null,
) {
    val gap = if (providerRow) 4.dp else when (tags.first().style) {
        NgStatusTagStyle.INLINE -> 4.dp
        NgStatusTagStyle.COMPACT -> 6.dp
        NgStatusTagStyle.REGULAR, NgStatusTagStyle.TTS_ROLE -> 8.dp
    }
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (leadingTag != null) {
            NgStatusTag(spec = leadingTag, modifier = Modifier.align(Alignment.CenterVertically))
        }
        tags.forEach { tag ->
            NgStatusTag(spec = tag, modifier = Modifier.align(Alignment.CenterVertically))
        }
    }
}
