package io.legado.app.help.tts

import io.legado.app.utils.MD5Utils
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.putPrefBoolean
import splitties.init.appCtx

/** 角色识别与缺声补选属于多人朗读本身。两个效果开关都不修改已有绑定。 */
object BookTtsAutomationConfig {

    data class Settings(
        val stagedVoices: Boolean = true,
        val thoughtEffect: Boolean = true
    )

    fun get(workKey: String): Settings = Settings(
        stagedVoices = stagedVoicesEnabled(workKey),
        thoughtEffect = thoughtEffectEnabled(workKey)
    )

    fun stagedVoicesEnabled(workKey: String): Boolean =
        appCtx.getPrefBoolean(key(STAGED_VOICE_KEY_PREFIX, workKey), true)

    fun setStagedVoices(workKey: String, enabled: Boolean) {
        appCtx.putPrefBoolean(key(STAGED_VOICE_KEY_PREFIX, workKey), enabled)
    }

    fun thoughtEffectEnabled(workKey: String): Boolean =
        appCtx.getPrefBoolean(key(THOUGHT_EFFECT_KEY_PREFIX, workKey), true)

    fun setThoughtEffect(workKey: String, enabled: Boolean) {
        appCtx.putPrefBoolean(key(THOUGHT_EFFECT_KEY_PREFIX, workKey), enabled)
    }

    private fun key(prefix: String, workKey: String): String {
        return "$prefix:${MD5Utils.md5Encode16(workKey)}"
    }

    private const val THOUGHT_EFFECT_KEY_PREFIX = "bookTtsThoughtEffect"
    private const val STAGED_VOICE_KEY_PREFIX = "bookTtsStagedVoices"
}
