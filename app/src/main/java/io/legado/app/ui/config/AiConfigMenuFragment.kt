package io.legado.app.ui.config

import android.os.Bundle
import android.content.Intent
import io.legado.app.help.pet.PetPluginStore
import io.legado.app.ui.pet.PetManagerActivity
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseFragment
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiProviderStore
import io.legado.app.help.ai.AiSkillRegistry
import io.legado.app.ui.design.theme.NgAppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AiConfigMenuFragment : BaseFragment(R.layout.fragment_ai_config_menu) {

    private var screenState by mutableStateOf(AiConfigMenuScreenState())
    private var skillSummaryJob: Job? = null
    private var navigationPending = false

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        activity?.setTitle(R.string.ai_setting)
        refreshContent()
        (view as ComposeView).apply {
            setViewCompositionStrategy(
                ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
            )
            setContent {
                NgAppTheme {
                    AiConfigMenuScreen(
                        state = screenState,
                        onOpenPage = ::openPage,
                        onManagePets = {
                            if (!navigationPending) {
                                navigationPending = true
                                startActivity(Intent(requireContext(), PetManagerActivity::class.java))
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        navigationPending = false
        activity?.setTitle(R.string.ai_setting)
        refreshContent()
    }

    override fun onDestroyView() {
        skillSummaryJob?.cancel()
        skillSummaryJob = null
        super.onDestroyView()
    }

    private fun openPage(page: String) {
        if (navigationPending) return
        val configActivity = activity as? ConfigActivity ?: return
        navigationPending = true
        configActivity.openAiConfigPage(page)
    }

    private fun refreshContent() {
        val providers = AiProviderStore.providers()
        screenState = AiConfigMenuScreenState(
            providerSummary = getString(
                R.string.ai_provider_menu_summary,
                providers.size.toString()
            ),
            skillSummary = screenState.skillSummary,
            chatEntryStyle = AiConfig.chatEntryStyle,
            installedPets = PetPluginStore.installedChoices(),
            builtinModelSummary = requireContext().builtinDefaultModelSummary(providers),
            assistantSummary = AiAssistantConfigUi.selectedModelLabel(providers),
        )
        refreshSkillSummary()
    }

    private fun refreshSkillSummary() {
        skillSummaryJob?.cancel()
        skillSummaryJob = viewLifecycleOwner.lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                AiSkillRegistry.managementSkills().size
            }
            if (view == null) return@launch
            screenState = screenState.copy(
                skillSummary = getString(
                    R.string.ai_prompt_menu_summary,
                    count.toString()
                )
            )
        }
    }
}
