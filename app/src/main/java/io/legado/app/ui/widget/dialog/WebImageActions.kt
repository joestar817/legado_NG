package io.legado.app.ui.widget.dialog

import android.content.Context
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgActionListContent
import io.legado.app.ui.design.components.compose.NgActionListRow
import io.legado.app.ui.design.components.compose.showNgActionDialog

/** 浏览器、网页抽屉与订阅正文共用图片长按操作。保留原选择器先回调再关闭的顺序。 */
internal fun Context.showWebImageActions(onSave: () -> Unit, onSelectFolder: () -> Unit) {
    showNgActionDialog { dismiss ->
        NgActionListContent {
            item(key = "save") {
                NgActionListRow(stringResource(R.string.action_save)) {
                    onSave()
                    dismiss()
                }
            }
            item(key = "selectFolder") {
                NgActionListRow(stringResource(R.string.select_folder)) {
                    onSelectFolder()
                    dismiss()
                }
            }
        }
    }
}
