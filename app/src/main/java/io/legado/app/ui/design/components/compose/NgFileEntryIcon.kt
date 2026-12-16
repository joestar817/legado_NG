package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.LibraryAddCheck
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.design.theme.NgTheme

/** 文件浏览列表中的固定语义图标，业务页面只传文件类型。 */
enum class NgFileEntryIconKind {
    DIRECTORY,
    FILE,
    ARCHIVE,
    ON_BOOKSHELF,
}

/**
 * 用轻量主题色容器区分目录、压缩包和已入书架文件。
 *
 * 容器沿用 NG 运行时色板，不复刻系统文件管理器的深色图标底板。
 */
@Composable
fun NgFileEntryIcon(
    kind: NgFileEntryIconKind,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val colors = NgTheme.colors
    val containerColor = when (kind) {
        NgFileEntryIconKind.DIRECTORY -> Color(colors.primaryContainer)
        NgFileEntryIconKind.FILE -> Color(colors.surfaceContainerLow)
        NgFileEntryIconKind.ARCHIVE -> colorResource(R.color.ng_warning_container)
        NgFileEntryIconKind.ON_BOOKSHELF -> colorResource(R.color.ng_success_container)
    }
    val iconColor = when (kind) {
        NgFileEntryIconKind.DIRECTORY -> Color(colors.primary)
        NgFileEntryIconKind.FILE -> Color(colors.onSurfaceVariant)
        NgFileEntryIconKind.ARCHIVE -> colorResource(R.color.ng_warning)
        NgFileEntryIconKind.ON_BOOKSHELF -> colorResource(R.color.ng_success)
    }
    val icon = when (kind) {
        NgFileEntryIconKind.DIRECTORY -> Icons.Rounded.Folder
        NgFileEntryIconKind.FILE -> Icons.AutoMirrored.Rounded.InsertDriveFile
        NgFileEntryIconKind.ARCHIVE -> Icons.Rounded.FolderZip
        NgFileEntryIconKind.ON_BOOKSHELF -> Icons.Rounded.LibraryAddCheck
    }

    Box(
        modifier = modifier
            .size(36.dp)
            .clip(RoundedCornerShape(NgTheme.shapes.smallDp.dp))
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconColor,
            modifier = Modifier.size(21.dp),
        )
    }
}
