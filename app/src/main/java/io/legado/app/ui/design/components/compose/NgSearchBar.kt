package io.legado.app.ui.design.components.compose

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.config.NgVisualSystem
import io.legado.app.ui.design.theme.NgColorMath
import io.legado.app.ui.design.theme.NgTheme

enum class NgSearchBarVariant {
    STANDARD,
    COMPACT,
    COMPACT_FILTER,
    TOOLBAR
}

/** 只有使用独立配色的面板显式选择 PANEL。普通透明顶栏仍使用应用搜索资源。 */
enum class NgSearchBarColorMode { DEFAULT, PANEL }

internal data class NgPanelSearchColors(val text: Color, val secondary: Color, val accent: Color)

@Composable
internal fun rememberNgPanelSearchColors(containerColor: Color): NgPanelSearchColors {
    val colors = NgTheme.colors
    return remember(containerColor, colors) {
        // 透明搜索栏沿用下方的面板。合成色仅用于计算对比度，不额外绘制底板。
        val panel = Color(colors.drawerContainer).copy(alpha = 1f)
        val background = containerColor.compositeOver(panel)
        fun contrast(color: Color) = NgColorMath.contrastRatio(
            color.compositeOver(background).toArgb(), background.toArgb()
        )
        // 透明栏下的玻璃会透出页面背景，按更高的文字对比度选色，给实际合成留出余量。
        val textTarget = if (containerColor.alpha == 0f) 7.0 else 4.5
        val text = Color(colors.onSurface).takeIf { contrast(it) >= textTarget }
            ?: if (contrast(Color.Black) > contrast(Color.White)) Color.Black else Color.White
        NgPanelSearchColors(
            text = text,
            secondary = Color(colors.onSurfaceVariant).takeIf { contrast(it) >= textTarget } ?: text,
            accent = Color(colors.primary).takeIf { contrast(it) >= 3.0 } ?: text,
        )
    }
}

/** 普通调用保持原几何；新资源中心使用互不重叠的 48dp 触控槽。 */
enum class NgFloatingToolbarVariant { STANDARD, LARGE_TOUCH_TARGETS }

/**
 * 悬浮搜索顶栏的返回按钮。
 *
 * 返回箭头属于悬浮控件自身，不读取可自定义的普通顶栏文字色，避免液态／透明
 * 承载面上因顶栏配色变浅而失去对比度。
 */
@Composable
fun NgFloatingToolbarBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 34.dp,
    height: Dp = 36.dp,
) {
    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_chevron_left_search),
            contentDescription = stringResource(R.string.back),
            tint = colorResource(R.color.ng_search_icon),
            modifier = Modifier.size(24.dp),
        )
    }
}

/**
 * 管理列表共用的悬浮搜索顶栏：状态栏避让、玻璃承载、返回与搜索几何保持一致，
 * 业务页只提供尾部动作。
 */
@Composable
fun NgFloatingSearchToolbar(
    query: String,
    onQueryChange: (String) -> Unit,
    hint: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onSearch: (String) -> Unit = {},
    variant: NgFloatingToolbarVariant = NgFloatingToolbarVariant.STANDARD,
    searchFocusRequester: FocusRequester? = null,
    hideHintOnFocus: Boolean = true,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding(),
    ) {
        NgGlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 4.dp),
            role = NgMaterialRole.CONTROL,
            shape = RoundedCornerShape(NgTheme.shapes.mediumDp.dp),
            style = NgGlassDefaults.bookDetailStyle(
                containerColor = colorResource(R.color.ng_bookshelf_manage_header_surface),
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(end = 8.dp, top = if (variant == NgFloatingToolbarVariant.STANDARD) 8.dp else 2.dp, bottom = if (variant == NgFloatingToolbarVariant.STANDARD) 8.dp else 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NgFloatingToolbarBackButton(
                    onClick = onBack,
                    width = if (variant == NgFloatingToolbarVariant.STANDARD) 32.dp else 48.dp,
                    height = if (variant == NgFloatingToolbarVariant.STANDARD) 36.dp else 48.dp,
                )
                Spacer(Modifier.width(12.dp))
                NgSearchBar(
                    query = query,
                    onQueryChange = onQueryChange,
                    hint = hint,
                    modifier = Modifier.weight(1f).then(
                        if (searchFocusRequester != null) Modifier.focusRequester(searchFocusRequester) else Modifier,
                    ),
                    enabled = enabled,
                    variant = NgSearchBarVariant.TOOLBAR,
                    containerColor = Color.Transparent,
                    hideHintOnFocus = hideHintOnFocus,
                    onSearch = onSearch,
                )
                trailingContent?.let { content ->
                    Spacer(Modifier.width(6.dp))
                    content()
                }
            }
        }
    }
}

/** 不带搜索框的悬浮标题顶栏，供原页面没有搜索能力的管理列表使用。 */
@Composable
fun NgFloatingTitleToolbar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    variant: NgFloatingToolbarVariant = NgFloatingToolbarVariant.STANDARD,
    titleFontWeight: FontWeight = FontWeight.Medium,
    cornerRadius: Dp? = null,
    titleLeadingContent: (@Composable RowScope.() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding(),
    ) {
        NgGlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 4.dp),
            role = NgMaterialRole.CONTROL,
            shape = RoundedCornerShape(cornerRadius ?: NgTheme.shapes.mediumDp.dp),
            liquidCornerRadius = cornerRadius,
            style = NgGlassDefaults.bookDetailStyle(
                containerColor = colorResource(R.color.ng_bookshelf_manage_header_surface),
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(end = 8.dp, top = if (variant == NgFloatingToolbarVariant.STANDARD) 8.dp else 2.dp, bottom = if (variant == NgFloatingToolbarVariant.STANDARD) 8.dp else 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NgFloatingToolbarBackButton(
                    onClick = onBack,
                    width = if (variant == NgFloatingToolbarVariant.STANDARD) 32.dp else 48.dp,
                    height = if (variant == NgFloatingToolbarVariant.STANDARD) 36.dp else 48.dp,
                )
                Spacer(Modifier.width(12.dp))
                titleLeadingContent?.let { content ->
                    content()
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    text = title,
                    modifier = Modifier.weight(1f),
                    color = colorResource(R.color.ng_search_content),
                    fontSize = 17.sp,
                    lineHeight = 21.sp,
                    fontWeight = titleFontWeight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                trailingContent?.let { content ->
                    Spacer(Modifier.width(6.dp))
                    content()
                }
            }
        }
    }
}

/** 悬浮搜索顶栏内的36dp动作槽。 */
@Composable
fun NgFloatingToolbarActionButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconSize: Dp = 20.dp,
    tint: Color? = null,
    enabled: Boolean = true,
    variant: NgFloatingToolbarVariant = NgFloatingToolbarVariant.STANDARD,
) {
    val resolvedTint = tint ?: colorResource(R.color.ng_search_icon)
    Box(
        modifier = modifier
            .size(if (variant == NgFloatingToolbarVariant.STANDARD) 36.dp else 48.dp)
            .alpha(if (enabled) 1f else 0.38f)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            modifier = Modifier.size(iconSize),
            tint = resolvedTint,
        )
    }
}

/** 与 Toolbar 搜索框并排使用的 36dp 图标动作；两者共享同一视觉材质语义。 */
@Composable
fun NgSearchBarActionButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    icon: Painter = painterResource(R.drawable.ic_grid_menu),
    enabled: Boolean = true,
) {
    val cornerRadius = 10.dp
    val shape = RoundedCornerShape(cornerRadius)
    val containerColor = colorResource(R.color.ng_search_surface)
    val contentColor = colorResource(R.color.ng_search_icon)
    val surfaceStyle = rememberNgSearchSurfaceStyle(
        containerColor = containerColor,
        strokeColor = Color.Transparent,
        contentColor = contentColor,
        isToolbar = true,
    )
    NgVisualSurface(
        modifier = modifier
            .size(36.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        role = NgMaterialRole.TOP_NAVIGATION,
        cornerRadius = cornerRadius,
        shape = shape,
        style = surfaceStyle,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(20.dp),
                tint = contentColor,
            )
        }
    }
}

/** 统一 NG 搜索框；列表页使用 44dp 标准规格，顶栏使用 36dp Toolbar 规格。 */
@Composable
fun NgSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    searchIcon: Painter = painterResource(R.drawable.ic_search),
    variant: NgSearchBarVariant = NgSearchBarVariant.STANDARD,
    containerColor: Color? = null,
    allowLiquidGlass: Boolean = true,
    hideHintOnFocus: Boolean = true,
    onFocusChanged: (Boolean) -> Unit = {},
    leadingActionLabel: String? = null,
    onLeadingAction: (() -> Unit)? = null,
    colorMode: NgSearchBarColorMode = NgSearchBarColorMode.DEFAULT,
    onSearch: (String) -> Unit = {}
) {
    val isToolbar = variant == NgSearchBarVariant.TOOLBAR
    val isLegacyCompact = variant == NgSearchBarVariant.COMPACT ||
        variant == NgSearchBarVariant.COMPACT_FILTER
    val fieldHeight = when (variant) {
        NgSearchBarVariant.STANDARD -> 44.dp
        NgSearchBarVariant.COMPACT,
        NgSearchBarVariant.COMPACT_FILTER -> 40.dp
        NgSearchBarVariant.TOOLBAR -> 36.dp
    }
    val cornerRadius = when (variant) {
        NgSearchBarVariant.STANDARD,
        NgSearchBarVariant.COMPACT -> 22.dp
        NgSearchBarVariant.COMPACT_FILTER -> 14.dp
        NgSearchBarVariant.TOOLBAR -> 18.dp
    }
    val shape = RoundedCornerShape(cornerRadius)
    val usePanel = colorMode == NgSearchBarColorMode.PANEL
    val resolvedContainerColor = containerColor ?: if (usePanel) {
        Color(NgTheme.colors.inputContainer)
    } else colorResource(R.color.ng_search_surface)
    val panelColors = if (usePanel) rememberNgPanelSearchColors(resolvedContainerColor) else null
    val contentColor = panelColors?.text ?: colorResource(R.color.ng_search_content)
    val iconColor = panelColors?.secondary ?: colorResource(R.color.ng_search_icon)
    val secondaryColor = panelColors?.secondary ?: colorResource(R.color.ng_search_hint)
    val strokeColor = if (isToolbar || variant == NgSearchBarVariant.COMPACT_FILTER) {
        Color.Transparent
    } else {
        colorResource(R.color.ng_card_stroke)
    }
    val surfaceStyle = rememberNgSearchSurfaceStyle(
        containerColor = resolvedContainerColor,
        strokeColor = strokeColor,
        contentColor = contentColor,
        isToolbar = isToolbar,
    )
    var focused by remember { mutableStateOf(false) }
    val clearInteractionSource = remember { MutableInteractionSource() }
    NgVisualSurface(
        modifier = modifier
            .fillMaxWidth()
            .height(fieldHeight),
        role = if (isToolbar) {
            NgMaterialRole.TOP_NAVIGATION
        } else {
            NgMaterialRole.CONTROL
        },
        cornerRadius = cornerRadius,
        shape = shape,
        style = surfaceStyle,
        visualSystemOverride = when {
            !allowLiquidGlass -> NgVisualSystem.TRANSPARENT_GLASS
            resolvedContainerColor.alpha == 0f -> NgVisualSystem.TRANSPARENT_GLASS
            else -> null
        },
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxSize()
                .onFocusChanged { state ->
                    focused = state.isFocused
                    onFocusChanged(state.isFocused)
                },
            enabled = enabled,
            singleLine = true,
            textStyle = TextStyle(
                fontFamily = NgTheme.fontFamily,
                color = contentColor,
                fontSize = 15.sp,
                lineHeight = 18.sp,
                letterSpacing = 0.sp,
            ),
            cursorBrush = SolidColor(panelColors?.accent ?: Color(NgTheme.colors.primary)),
            keyboardOptions = KeyboardOptions(
                imeAction = androidx.compose.ui.text.input.ImeAction.Search
            ),
            keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = if (isToolbar) 14.dp else 16.dp,
                            end = if (isToolbar) 6.dp else 8.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val iconSize = if (isToolbar) 20.dp else 22.dp
                    val iconGap = if (isToolbar) 8.dp else 10.dp
                    if (onLeadingAction == null) {
                        Icon(searchIcon, stringResource(R.string.search), Modifier.size(iconSize), iconColor)
                        Spacer(Modifier.width(iconGap))
                    } else {
                        Box(
                            modifier = Modifier.width(iconSize + iconGap).fillMaxHeight()
                                .clickable(role = Role.Button, onClick = onLeadingAction),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Icon(searchIcon, leadingActionLabel, Modifier.size(iconSize), iconColor)
                        }
                    }
                    androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                        if (query.isEmpty() && (!hideHintOnFocus || !focused)) {
                            Text(
                                text = hint,
                                color = secondaryColor,
                                fontSize = 15.sp,
                                lineHeight = 18.sp,
                                letterSpacing = 0.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        innerTextField()
                    }
                    if (query.isNotEmpty()) {
                        if (isLegacyCompact) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clickable(
                                        interactionSource = clearInteractionSource,
                                        indication = null,
                                        enabled = enabled,
                                        role = Role.Button,
                                    ) {
                                        onQueryChange("")
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_baseline_close),
                                    contentDescription = stringResource(R.string.clear),
                                    modifier = Modifier.size(20.dp),
                                    tint = secondaryColor
                                )
                            }
                        } else {
                            IconButton(
                                onClick = { onQueryChange("") },
                                modifier = Modifier.size(
                                    if (variant == NgSearchBarVariant.TOOLBAR) 30.dp else 38.dp
                                ),
                                enabled = enabled
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_baseline_close),
                                    contentDescription = stringResource(R.string.clear),
                                    modifier = Modifier.size(if (isToolbar) 18.dp else 20.dp),
                                    tint = secondaryColor
                                )
                            }
                        }
                    }
                }
            }
        )
    }
}

@Composable
private fun rememberNgSearchSurfaceStyle(
    containerColor: Color,
    strokeColor: Color,
    contentColor: Color,
    isToolbar: Boolean,
): NgGlassStyle {
    val snapshot = NgTheme.snapshot
    return remember(
        containerColor,
        strokeColor,
        contentColor,
        snapshot.isEInk,
        isToolbar,
    ) {
        NgGlassStyle(
            containerTop = containerColor,
            containerBottom = containerColor,
            accentGlow = Color.Transparent,
            borderColor = strokeColor,
            edgeHighlight = if (snapshot.isEInk) {
                Color.Transparent
            } else {
                Color.White.copy(alpha = 0.60f)
            },
            surfaceGloss = Color.Transparent,
            depthEdge = Color.Transparent,
            contentColor = contentColor,
            blurRadius = 0.dp,
            shadowElevation = 0.dp,
            borderWidth = if (isToolbar) 0.dp else 0.8.dp,
            highlightWidth = 0.dp,
        )
    }
}
