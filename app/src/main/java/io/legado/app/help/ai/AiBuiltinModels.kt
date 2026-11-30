package io.legado.app.help.ai

import android.content.SharedPreferences
import androidx.core.content.edit
import io.legado.app.constant.PreferKey
import io.legado.app.utils.defaultSharedPreferences
import splitties.init.appCtx

internal interface AiBuiltinModelFeature {
    val providerKey: String
    val modelKey: String
}

internal enum class AiBuiltinFeature(
    override val providerKey: String,
    override val modelKey: String,
) : AiBuiltinModelFeature {
    PURIFY(PreferKey.aiPurifyProviderId, PreferKey.aiPurifyModelId),
    CHARACTER_CARD(PreferKey.aiCharacterCardProviderId, PreferKey.aiCharacterCardModelId),
    READ_ALOUD(PreferKey.aiReadAloudStoryboardProviderId, PreferKey.aiReadAloudStoryboardModelId),
    SCENE_ILLUSTRATION(PreferKey.aiSceneIllustrationProviderId, PreferKey.aiSceneIllustrationModelId),
}

internal enum class AiBuiltinImageFeature(
    override val providerKey: String,
    override val modelKey: String,
) : AiBuiltinModelFeature {
    CHARACTER_CARD(PreferKey.aiCharacterPortraitImageProviderId, PreferKey.aiCharacterPortraitImageModelId),
    SCENE_ILLUSTRATION(PreferKey.aiSceneImageProviderId, PreferKey.aiSceneImageModelId),
}

internal val aiBuiltinModels = AiBuiltinModelPreferences.reasoning { appCtx.defaultSharedPreferences }
internal val aiBuiltinImageModels = AiBuiltinModelPreferences.image { appCtx.defaultSharedPreferences }

internal class AiBuiltinModelPreferences<F : AiBuiltinModelFeature> private constructor(
    private val features: List<F>,
    private val defaultProviderKey: String,
    private val defaultModelKey: String,
    private val preferences: () -> SharedPreferences,
) {
    @Synchronized
    fun defaultSelection(): AiModelSelection? =
        read(defaultProviderKey, defaultModelKey)

    @Synchronized
    fun overrideSelection(feature: F): AiModelSelection? =
        read(feature.providerKey, feature.modelKey)

    @Synchronized
    fun selection(feature: F): AiModelSelection? =
        overrideSelection(feature) ?: defaultSelection()

    @Synchronized
    fun saveDefault(selection: AiModelSelection?) {
        preferences().edit {
            store(defaultProviderKey, defaultModelKey, selection)
        }
    }

    @Synchronized
    fun saveOverride(feature: F, selection: AiModelSelection?) {
        preferences().edit { store(feature.providerKey, feature.modelKey, selection) }
    }

    @Synchronized
    fun followDefaultForAll(): Map<F, AiModelSelection> {
        val overrides = features.mapNotNull { feature ->
            overrideSelection(feature)?.let { feature to it }
        }.toMap()
        preferences().edit {
            features.forEach { store(it.providerKey, it.modelKey, null) }
        }
        return overrides
    }

    @Synchronized
    fun restoreOverrides(overrides: Map<F, AiModelSelection>) {
        preferences().edit {
            overrides.forEach { (feature, selection) ->
                if (overrideSelection(feature) == null) {
                    store(feature.providerKey, feature.modelKey, selection)
                }
            }
        }
    }

    private fun read(providerKey: String, modelKey: String): AiModelSelection? {
        val storage = preferences()
        val providerId = storage.getString(providerKey, null)?.takeIf(String::isNotBlank) ?: return null
        val modelId = storage.getString(modelKey, null)?.takeIf(String::isNotBlank) ?: return null
        return AiModelSelection(providerId, modelId)
    }

    private fun SharedPreferences.Editor.store(
        providerKey: String,
        modelKey: String,
        selection: AiModelSelection?,
    ) {
        if (selection == null) {
            remove(providerKey)
            remove(modelKey)
        } else {
            putString(providerKey, selection.providerId.trim())
            putString(modelKey, selection.modelId.trim())
        }
    }

    companion object {
        fun reasoning(preferences: () -> SharedPreferences) = AiBuiltinModelPreferences(
            AiBuiltinFeature.entries, PreferKey.aiBuiltinDefaultProviderId,
            PreferKey.aiBuiltinDefaultModelId, preferences,
        )

        fun image(preferences: () -> SharedPreferences) = AiBuiltinModelPreferences(
            AiBuiltinImageFeature.entries, PreferKey.aiImageGenerationProviderId,
            PreferKey.aiImageGenerationModelId, preferences,
        )
    }
}
