package io.legado.app.ui.book.read.aloud

import android.os.Bundle
import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgBottomDrawerSurface
import io.legado.app.ui.design.components.compose.NgLongDrawerHeader
import io.legado.app.ui.design.theme.NgTheme

/** 只呈现打开时的章节，原文位置交回播放器校验和跳听，不把全章写到 Bundle。 */
internal class DialogueLinesSheet : ReadAloudComposeBottomSheet() {
    internal var dialogue: DialogueChapter? = null
    internal var speaker: DialogueSpeaker? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val chapter = dialogue
        val person = speaker
        if (chapter == null || person == null) {
            dismissAllowingStateLoss()
            return
        }
        val lines = chapter.lines.filter { it.speaker?.key == person.key }
        (view as ComposeView).setContent {
            ListeningSheetTheme {
                NgBottomDrawerSurface(
                    Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * .72f).dp),
                ) {
                    Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        val name = person.name.ifBlank { stringResource(R.string.read_aloud_dialogue_unknown) }
                        NgLongDrawerHeader(
                            title = stringResource(R.string.read_aloud_dialogue_role_lines, name),
                            centerTitle = true,
                        )
                        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                            items(lines, key = { it.start }) { line ->
                                Row(
                                    Modifier.fillMaxWidth().clickable(
                                        role = Role.Button,
                                        onClickLabel = stringResource(R.string.read_aloud_dialogue_play_line),
                                    ) {
                                        dismissAllowingStateLoss()
                                        (activity as? ReadAloudPlayerActivity)?.playDialogueLine(chapter, line)
                                    }.padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(line.text, color = Color(NgTheme.colors.onSurface), fontSize = 15.sp)
                                        Text(
                                            stringResource(R.string.read_aloud_dialogue_chapter_line, line.paragraph + 1),
                                            color = Color(NgTheme.colors.onSurfaceVariant), fontSize = 12.sp,
                                        )
                                    }
                                    Icon(
                                        painterResource(R.drawable.ic_play_24dp), null,
                                        modifier = Modifier.size(22.dp), tint = Color(NgTheme.colors.primary),
                                    )
                                }
                                if (line !== lines.last()) ListeningDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}
