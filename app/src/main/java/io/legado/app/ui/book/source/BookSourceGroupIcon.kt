package io.legado.app.ui.book.source

import androidx.annotation.DrawableRes
import io.legado.app.R

object BookSourceGroupIcon {

    @DrawableRes
    fun resolve(group: String): Int {
        return when (group) {
            "小说" -> R.drawable.ic_menu_tabler_book_2
            "漫画" -> R.drawable.ic_menu_tabler_layout_grid
            "音频" -> R.drawable.ic_menu_tabler_headphones
            "视频" -> R.drawable.ic_menu_tabler_video
            "其它" -> R.drawable.ic_menu_tabler_file_text
            else -> R.drawable.ic_menu_tabler_folder
        }
    }
}
