package io.legado.app.ui.rss

import android.view.LayoutInflater
import android.view.ViewGroup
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
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.PopupProperties
import androidx.viewbinding.ViewBinding
import com.bumptech.glide.request.RequestOptions
import io.legado.app.R
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.ui.design.components.compose.NgExpandableActionMenu
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuItem
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuVariant
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuWidthVariant
import io.legado.app.ui.design.components.compose.NgFloatingTitleToolbar
import io.legado.app.ui.design.components.compose.NgFloatingToolbarActionButton
import io.legado.app.ui.design.components.compose.NgPopupToggleState
import io.legado.app.ui.design.theme.NgTheme

class RssComposeBinding private constructor(
    private val composeView: ComposeView
) : ViewBinding {
    override fun getRoot() = composeView

    companion object {
        fun inflate(inflater: LayoutInflater): RssComposeBinding {
            return RssComposeBinding(
                ComposeView(inflater.context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
            )
        }
    }
}

@Immutable
data class RssToolbarAction(
    val id: Int,
    @param:StringRes val titleRes: Int,
    @param:DrawableRes val iconRes: Int,
    val visible: Boolean = true,
    val dividerBefore: Boolean = false,
    @param:DrawableRes val menuIconRes: Int = iconRes
)

@Composable
fun RssPageScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: List<RssToolbarAction> = emptyList(),
    onAction: (Int) -> Unit = {},
    content: @Composable () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        RssPageTopBar(
            title = title,
            onBack = onBack,
            actions = actions.filter(RssToolbarAction::visible),
            onAction = onAction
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
    onAction: (Int) -> Unit
) {
    val menuState = remember { NgPopupToggleState() }
    NgFloatingTitleToolbar(
        title = title,
        onBack = onBack,
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        actions.firstOrNull()?.let { action ->
            NgFloatingToolbarActionButton(
                iconRes = action.iconRes,
                contentDescription = stringResource(action.titleRes),
                onClick = { onAction(action.id) },
            )
        }
        if (actions.size > 1) {
            Box {
                NgFloatingToolbarActionButton(
                    iconRes = R.drawable.ic_grid_menu,
                    contentDescription = stringResource(R.string.menu),
                    onClick = menuState::onAnchorClick,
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
                    menuContainerColor = colorResource(R.color.ng_surface_card),
                    properties = PopupProperties(focusable = true, clippingEnabled = false),
                )
            }
        }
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
