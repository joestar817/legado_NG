package io.legado.app.ui.config

import android.os.Bundle
import android.os.SystemClock
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseFragment
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.VoiceUse
import io.legado.app.ui.book.bgm.BgmActivity
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.startActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReadAloudConfigFragment : BaseFragment(R.layout.fragment_read_aloud_config) {

    private var screenState by mutableStateOf(ReadAloudConfigScreenState())
    private val cardClickDebouncer = TtsSheetLaunchDebouncer()
    private var summaryJob: Job? = null
    private var skipNextResumeRefresh = false

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        val multiSettings = tag == ConfigTag.MULTI_READ_ALOUD_CONFIG
        activity?.setTitle(if (multiSettings) R.string.ng_multi_reading else R.string.read_aloud_settings)
        refreshContent()
        val voices = ReadAloudVoiceActions(requireActivity(), viewLifecycleOwner.lifecycleScope, ::refreshVoiceSummary)
        (view as ComposeView).apply {
            setViewCompositionStrategy(
                ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
            )
            setContent {
                NgAppTheme {
                    if (multiSettings) {
                        MultiReadAloudConfigScreen(
                            voices = screenState.voices,
                            onChooseRoleEngine = { runCardAction { voices.chooseRoleEngine("") } },
                            onChooseNarrator = { runCardAction { voices.choose("", VoiceUse.NARRATOR) } }
                        )
                    } else {
                        ReadAloudConfigScreen(
                            state = screenState,
                            onOpenTtsEngine = { openSettings(ConfigTag.TTS_ENGINE_CONFIG) },
                            onChooseSingle = { runCardAction { voices.choose("", VoiceUse.SINGLE) } },
                            onOpenMulti = { openSettings(ConfigTag.MULTI_READ_ALOUD_CONFIG) },
                            onOpenBgm = { runCardAction { BgmActivity.open(requireContext()) } },
                            onShowListeningCapsuleOnMainChanged = ::setShowListeningCapsuleOnMain,
                            onMediaButtonOnExitChanged = ::setMediaButtonOnExit,
                            onReadAloudByMediaButtonChanged = ::setReadAloudByMediaButton,
                            onIgnoreAudioFocusChanged = ::setIgnoreAudioFocus
                        )
                    }
                }
            }
        }
        skipNextResumeRefresh = true
    }

    override fun onResume() {
        super.onResume()
        if (skipNextResumeRefresh) {
            skipNextResumeRefresh = false
        } else if (view != null) {
            refreshContent()
        }
    }

    override fun onDestroyView() {
        summaryJob?.cancel()
        summaryJob = null
        skipNextResumeRefresh = false
        super.onDestroyView()
    }

    private fun refreshContent() {
        screenState = screenState.copy(
            showListeningCapsuleOnMain = AppConfig.showListeningCapsuleOnMain,
            mediaButtonOnExit = AppConfig.mediaButtonOnExit,
            readAloudByMediaButton = AppConfig.readAloudByMediaButton,
            ignoreAudioFocus = AppConfig.ignoreAudioFocus
        )
        refreshVoiceSummary()
    }

    private fun setShowListeningCapsuleOnMain(enabled: Boolean) {
        putPrefBoolean(PreferKey.showListeningCapsuleOnMain, enabled)
        screenState = screenState.copy(showListeningCapsuleOnMain = enabled)
    }

    private fun setMediaButtonOnExit(enabled: Boolean) {
        putPrefBoolean("mediaButtonOnExit", enabled)
        screenState = screenState.copy(mediaButtonOnExit = enabled)
    }

    private fun setReadAloudByMediaButton(enabled: Boolean) {
        putPrefBoolean(PreferKey.readAloudByMediaButton, enabled)
        screenState = screenState.copy(readAloudByMediaButton = enabled)
    }

    private fun setIgnoreAudioFocus(enabled: Boolean) {
        putPrefBoolean(PreferKey.ignoreAudioFocus, enabled)
        screenState = screenState.copy(ignoreAudioFocus = enabled)
    }

    private fun refreshVoiceSummary() {
        summaryJob?.cancel()
        summaryJob = viewLifecycleOwner.lifecycleScope.launch {
            val voices = withContext(Dispatchers.IO) { VoiceSettingsState.load("") }
            screenState = screenState.copy(voices = voices)
        }
    }

    private fun openSettings(tag: String) = runCardAction {
        requireContext().startActivity<ConfigActivity> { putExtra("configTag", tag) }
    }

    private fun runCardAction(action: () -> Unit) {
        if (cardClickDebouncer.tryAcquire(SystemClock.elapsedRealtime())) action()
    }
}
