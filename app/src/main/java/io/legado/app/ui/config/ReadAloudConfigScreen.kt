package io.legado.app.ui.config

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.design.components.NgSettingsTrailing
import io.legado.app.ui.design.components.compose.NgSettingsGroup
import io.legado.app.ui.design.components.compose.NgSettingsIcon
import io.legado.app.ui.design.components.compose.NgSettingsItem
import io.legado.app.ui.design.components.compose.NgSettingsSectionLabel

internal data class ReadAloudConfigScreenState(
    val voices: VoiceSettingsState? = null,
    val showListeningCapsuleOnMain: Boolean = false,
    val mediaButtonOnExit: Boolean = true,
    val readAloudByMediaButton: Boolean = false,
    val ignoreAudioFocus: Boolean = false
)

@Composable
internal fun ReadAloudConfigScreen(
    state: ReadAloudConfigScreenState,
    onOpenTtsEngine: () -> Unit,
    onChooseSingle: () -> Unit,
    onOpenMulti: () -> Unit,
    onOpenBgm: () -> Unit,
    onShowListeningCapsuleOnMainChanged: (Boolean) -> Unit,
    onMediaButtonOnExitChanged: (Boolean) -> Unit,
    onReadAloudByMediaButtonChanged: (Boolean) -> Unit,
    onIgnoreAudioFocusChanged: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 16.dp, bottom = 24.dp)
    ) {
        NgSettingsSectionLabel(stringResource(R.string.read_aloud_settings_section_features))
        NgSettingsGroup {
            ReadAloudConfigEntry(
                title = stringResource(R.string.tts_engine_settings),
                summary = stringResource(R.string.tts_engine_settings_summary),
                icon = painterResource(R.drawable.ic_ai_capability_tts),
                onClick = onOpenTtsEngine
            )
            ReadAloudConfigEntry(
                title = stringResource(R.string.bgm_title),
                summary = stringResource(R.string.bgm_library_summary),
                icon = rememberVectorPainter(Icons.Rounded.MusicNote),
                onClick = onOpenBgm
            )
        }

        NgSettingsSectionLabel(stringResource(R.string.ng_default_dubbing))
        NgSettingsGroup {
            ReadAloudConfigEntry(
                title = stringResource(R.string.ng_single_reading),
                summary = state.voices?.single.orEmpty(),
                icon = painterResource(R.drawable.ic_tts_tab_voice),
                onClick = onChooseSingle,
            )
            ReadAloudConfigEntry(
                title = stringResource(R.string.ng_multi_reading),
                summary = state.voices?.multiSummary.orEmpty(),
                icon = painterResource(R.drawable.ic_groups),
                onClick = onOpenMulti,
            )
        }

        NgSettingsSectionLabel(stringResource(R.string.read_aloud_settings_section_controls))
        NgSettingsGroup {
            ReadAloudConfigSwitchEntry(
                title = stringResource(R.string.show_listening_capsule_on_main),
                summary = stringResource(R.string.show_listening_capsule_on_main_summary),
                iconRes = R.drawable.ic_bookshelf_dock_audio,
                checked = state.showListeningCapsuleOnMain,
                onCheckedChange = onShowListeningCapsuleOnMainChanged
            )
            ReadAloudConfigSwitchEntry(
                title = stringResource(R.string.media_button_on_exit_title),
                summary = stringResource(R.string.media_button_on_exit_summary),
                iconRes = R.drawable.ic_play_outline_24dp,
                checked = state.mediaButtonOnExit,
                onCheckedChange = onMediaButtonOnExitChanged
            )
            ReadAloudConfigSwitchEntry(
                title = stringResource(R.string.read_aloud_by_media_button_title),
                summary = stringResource(R.string.read_aloud_by_media_button_summary),
                iconRes = R.drawable.ic_tts_headphones,
                checked = state.readAloudByMediaButton,
                onCheckedChange = onReadAloudByMediaButtonChanged
            )
            ReadAloudConfigSwitchEntry(
                title = stringResource(R.string.ignore_audio_focus_title),
                summary = stringResource(R.string.ignore_audio_focus_summary),
                iconRes = R.drawable.ic_volume_up,
                checked = state.ignoreAudioFocus,
                onCheckedChange = onIgnoreAudioFocusChanged
            )
        }
    }
}

@Composable
internal fun MultiReadAloudConfigScreen(
    voices: VoiceSettingsState?,
    onChooseRoleEngine: () -> Unit,
    onChooseNarrator: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 16.dp, bottom = 24.dp)
    ) {
        NgSettingsGroup {
            ReadAloudConfigEntry(
                title = stringResource(R.string.speak_engine),
                summary = voices?.roleEngine.orEmpty(),
                icon = painterResource(R.drawable.ic_ai_capability_tts),
                onClick = onChooseRoleEngine,
            )
            ReadAloudConfigEntry(
                title = stringResource(R.string.ng_default_narrator),
                summary = voices?.narrator.orEmpty(),
                icon = painterResource(R.drawable.ic_character_voice_outline),
                onClick = onChooseNarrator,
            )
        }
    }
}

@Composable
private fun ReadAloudConfigSwitchEntry(
    title: String,
    summary: String,
    @DrawableRes iconRes: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    NgSettingsItem(
        title = title,
        summary = summary,
        trailing = NgSettingsTrailing.SWITCH,
        checked = checked,
        onCheckedChange = onCheckedChange,
        onClick = { onCheckedChange(!checked) },
        leading = {
            NgSettingsIcon(
                painter = painterResource(iconRes),
                contentDescription = null
            )
        }
    )
}

@Composable
internal fun ReadAloudConfigEntry(
    title: String,
    summary: String,
    icon: Painter,
    onClick: () -> Unit
) {
    NgSettingsItem(
        title = title,
        summary = summary,
        onClick = onClick,
        leading = {
            NgSettingsIcon(
                painter = icon,
                contentDescription = null
            )
        }
    )
}
