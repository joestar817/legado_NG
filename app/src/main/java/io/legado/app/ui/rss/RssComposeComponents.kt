package io.legado.app.ui.rss

import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.widget.AppCompatImageView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.PopupProperties
import com.bumptech.glide.request.RequestOptions
import io.legado.app.R
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.ui.design.components.compose.NgEditorTopBar
import io.legado.app.ui.design.components.compose.NgEditorTopBarIconButton
import io.legado.app.ui.design.components.compose.NgEditorTopBarVariant
import io.legado.app.ui.design.components.compose.NgExpandableActionMenu
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuItem
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuVariant
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuWidthVariant
import io.legado.app.ui.design.components.compose.NgFloatingTitleToolbar
import io.legado.app.ui.design.components.compose.NgFloatingToolbarActionButton
import io.legado.app.ui.design.components.compose.NgPopupToggleState
import io.legado.app.ui.design.theme.NgTheme

@Immutable
data class RssToolbarAction(
    val id: Int,
    @param:StringRes val titleRes: Int,
    @param:DrawableRes val iconRes: Int,
    val visible: Boolean = true,
    val dividerBefore: Boolean = false,
    @param:DrawableRes val menuIconRes: Int = iconRes
)

enum class RssPageToolbarStyle { FLOATING, WEB_CONTENT }

@Composable
fun RssPageScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: List<RssToolbarAction> = emptyList(),
    onAction: (Int) -> Unit = {},
    toolbarStyle: RssPageToolbarStyle = RssPageToolbarStyle.FLOATING,
    content: @Composable () -> Unit
) {
    val webContent = toolbarStyle == RssPageToolbarStyle.WEB_CONTENT
    Column(
        modifier = modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        RssPageTopBar(
            title = title,
            onBack = onBack,
            actions = actions.filter(RssToolbarAction::visible),
            onAction = onAction,
            webContent = webContent,
        )
        Box(Modifier.weight(1f)) {
            content()
        }
    }
}

@Composable
private fun RssPageTopBar(
    title: String,
    onBack: () -> Unit,
    actions: List<RssToolbarAction>,
    onAction: (Int) -> Unit,
    webContent: Boolean,
) {
    val toolbarActions: @Composable () -> Unit = {
        RssToolbarActions(actions, onAction, webContent)
    }
    if (webContent) {
        NgEditorTopBar(
            title = title,
            onBack = onBack,
            variant = NgEditorTopBarVariant.WEB_CONTENT,
            trailingContent = { toolbarActions() },
        )
    } else {
        NgFloatingTitleToolbar(
            title = title,
            onBack = onBack,
            modifier = Modifier.padding(horizontal = 16.dp),
            trailingContent = { toolbarActions() },
        )
    }
}

@Composable
private fun RssToolbarActions(
    actions: List<RssToolbarAction>,
    onAction: (Int) -> Unit,
    webContent: Boolean,
) {
    val menuState = remember { NgPopupToggleState() }
    actions.firstOrNull()?.let { action ->
        RssToolbarActionButton(
            iconRes = action.iconRes,
            contentDescription = stringResource(action.titleRes),
            onClick = { onAction(action.id) },
            webContent = webContent,
        )
    }
    if (actions.size > 1) {
        Box {
            RssToolbarActionButton(
                iconRes = R.drawable.ic_grid_menu,
                contentDescription = stringResource(R.string.menu),
                onClick = menuState::onAnchorClick,
                webContent = webContent,
            )
            NgExpandableActionMenu(
                expanded = menuState.expanded,
                onDismissRequest = menuState::onDismissRequest,
                widthVariant = NgExpandableActionMenuWidthVariant.VISIBLE_CONTENT,
                items = actions.drop(1).map {
                    NgExpandableActionMenuItem(it.id, it.titleRes, it.menuIconRes, dividerBefore = it.dividerBefore)
                },
                onItemClick = {
                    menuState.close()
                    onAction(it.itemId)
                },
                variant = NgExpandableActionMenuVariant.SIDE_SLIDE,
                sideSlideEndMargin = if (webContent) 10.dp else 8.dp,
                sideSlideAnchorGap = if (webContent) 8.dp else 16.dp,
                menuContainerColor = colorResource(R.color.ng_surface_card),
                properties = PopupProperties(focusable = true, clippingEnabled = false),
            )
        }
    }
}

@Composable
private fun RssToolbarActionButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    webContent: Boolean,
) {
    if (webContent) {
        NgEditorTopBarIconButton(
            icon = painterResource(iconRes),
            contentDescription = contentDescription,
            onClick = onClick,
            iconSize = 20.dp,
            tint = colorResource(R.color.ng_search_icon),
        )
    } else {
        NgFloatingToolbarActionButton(
            iconRes = iconRes,
            contentDescription = contentDescription,
            onClick = onClick,
        )
    }
}

@Composable
fun RssEmptyState(
    text: String,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            color = Color(NgTheme.colors.onSurfaceVariant),
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(32.dp)
        )
    }
}

@Composable
fun RssRemoteImage(
    imageUrl: String?,
    sourceOrigin: String?,
    @DrawableRes placeholder: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    centerCrop: Boolean = true
) {
    AndroidView(
        factory = { context ->
            AppCompatImageView(context).apply {
                scaleType = if (centerCrop) {
                    ImageView.ScaleType.CENTER_CROP
                } else {
                    ImageView.ScaleType.FIT_CENTER
                }
                setImageResource(placeholder)
            }
        },
        update = { imageView ->
            imageView.contentDescription = contentDescription
            val requestKey = sourceOrigin.orEmpty() + '\u0000' + imageUrl.orEmpty()
            if (imageView.tag != requestKey) {
                imageView.tag = requestKey
                val options = RequestOptions().set(
                    OkHttpModelLoader.sourceOriginOption,
                    sourceOrigin.orEmpty()
                )
                ImageLoader.load(imageView.context, imageUrl)
                    .apply(options)
                    .placeholder(placeholder)
                    .error(placeholder)
                    .let { if (centerCrop) it.centerCrop() else it.fitCenter() }
                    .into(imageView)
            }
        },
        modifier = modifier
    )
}
