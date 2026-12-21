package io.legado.app.model

import android.content.Context
import android.content.Intent
import android.os.Bundle
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.PlaybackVoice
import io.legado.app.help.tts.ReadAloudVoices
import io.legado.app.help.tts.voiceWorkKey
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsEngineType
import io.legado.app.service.BaseReadAloudService
import io.legado.app.service.HttpReadAloudService
import io.legado.app.service.TTSReadAloudService
import io.legado.app.utils.LogUtils
import io.legado.app.utils.postEvent
import io.legado.app.utils.startForegroundServiceCompat
import io.legado.app.utils.toastOnUi
import splitties.init.appCtx

object ReadAloud {
    private data class Prepared(val key: String, val multi: Boolean, val voice: PlaybackVoice) {
        val service get() = if (voice.engine?.usesGeneratedAudio == true) {
            HttpReadAloudService::class.java
        } else TTSReadAloudService::class.java
    }

    @Volatile private var prepared: Prepared? = null

    val httpTtsEngineV2: TtsEngineSetting?
        get() = prepared?.voice?.engine?.takeIf { it.usesGeneratedAudio }
    val preparedTtsEngineV2: TtsEngineSetting
        get() = checkNotNull(prepared?.voice?.engine) { "朗读引擎尚未初始化" }
    private val aloudClass: Class<*> get() = prepared?.service ?: TTSReadAloudService::class.java

    private fun resolve(): Prepared {
        val key = ReadBook.book?.voiceWorkKey.orEmpty()
        val multi = AppConfig.readAloudMultiRole
        return Prepared(key, multi, ReadAloudVoices.playback(key, multi))
    }

    fun upReadAloudClass(): String? {
        if (BaseReadAloudService.isRun) stop(appCtx)
        return refreshReadAloudClass()
    }

    internal suspend fun prepareReadAloudClass(): String? {
        ReadBook.book?.voiceWorkKey?.let { ReadAloudVoices.prepare(it, AppConfig.readAloudMultiRole) }
        return refreshReadAloudClass()
    }

    fun refreshReadAloudClass(): String? {
        val current = resolve()
        prepared = current
        return current.voice.error
    }

    /** 资源升级不重启已在播的音频，也不让引擎内部的试听选择覆盖本书的选择。 */
    internal fun updatePreparedTtsEngine(engine: TtsEngineSetting) {
        val old = prepared ?: return
        val active = old.voice.engine?.takeIf { it.id == engine.id } ?: return
        if (!engine.isSelectable || engine.enabledVoices().none { it.id == active.activeVoiceId }) {
            voiceSettingsChanged(engineId = engine.id)
            return
        }
        if (old === prepared) prepared = old.copy(voice = PlaybackVoice(engine.copy(activeVoiceId = active.activeVoiceId)))
    }

    /** 引擎更新、切换角色引擎与换声共用此入口，编辑其他作品不打断当前播放。 */
    internal fun voiceSettingsChanged(key: String? = null, engineId: String? = null) {
        val old = prepared ?: return
        if (key != null && key.isNotEmpty() && key != old.key) return
        if (!BaseReadAloudService.isRun || ReadBook.book?.voiceWorkKey != old.key) return
        if (engineId != null && old.voice.engine?.id != engineId &&
            (!old.multi || !ReadAloudVoices.usesEngine(old.key, engineId))
        ) return
        val current = resolve()
        val wasPlaying = BaseReadAloudService.isPlay()
        if (current.voice.error != null) {
            stop(appCtx)
            appCtx.toastOnUi(current.voice.error)
            return
        }
        val systemChanged = current.voice.engine?.type == TtsEngineType.SYSTEM &&
            old.voice.engine?.id != current.voice.engine.id
        if (current.service != old.service || systemChanged) {
            stop(appCtx)
            prepared = current
            val position = ReadBook.durChapterPos
            val page = ReadBook.durPageIndex
            val start = ReadBook.curTextChapter?.getReadLength(page) ?: 0
            play(appCtx, wasPlaying, page, (position - start).coerceAtLeast(0),
                engineVerified = true, contentPosition = position)
        } else {
            prepared = current
            if (current.voice.engine?.usesGeneratedAudio == true) refreshTtsRoute(appCtx)
            else upTtsSpeechRate(appCtx)
        }
    }

    /**
     * @param engineVerified 仅供“服务已运行”或调用方刚在后台完成引擎校验的热路径使用。
     */
    fun play(
        context: Context,
        play: Boolean = true,
        pageIndex: Int = ReadBook.durPageIndex,
        startPos: Int = 0,
        forceRebuild: Boolean = false,
        engineVerified: Boolean = false,
        contentPosition: Int? = null,
    ) {
        val ready = prepared
        if (ready == null || ready.key != ReadBook.book?.voiceWorkKey.orEmpty() ||
            ready.multi != AppConfig.readAloudMultiRole || (!engineVerified && !BaseReadAloudService.isRun)
        ) refreshReadAloudClass()
        prepared?.voice?.error?.let {
            context.toastOnUi(it)
            return
        }
        val intent = Intent(context, aloudClass)
        intent.action = IntentAction.play
        intent.putExtra("play", play)
        intent.putExtra("pageIndex", pageIndex)
        intent.putExtra("startPos", startPos)
        intent.putExtra("forceRebuild", forceRebuild)
        contentPosition?.let { intent.putExtra("contentPosition", it) }
        LogUtils.d("ReadAloud", intent.toString())
        try {
            context.startForegroundServiceCompat(intent)
        } catch (e: Exception) {
            val msg = "启动朗读服务出错\n${e.localizedMessage}"
            AppLog.put(msg, e)
            context.toastOnUi(msg)
        }
    }

    fun playByEventBus(
        play: Boolean = true,
        pageIndex: Int = ReadBook.durPageIndex,
        startPos: Int = 0,
        forceRebuild: Boolean = false
    ) {
        val bundle = Bundle().apply {
            putBoolean("play", play)
            putInt("pageIndex", pageIndex)
            putInt("startPos", startPos)
            putBoolean("forceRebuild", forceRebuild)
        }
        postEvent(EventBus.READ_ALOUD_PLAY, bundle)
    }

    fun pause(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.pause
            context.startForegroundServiceCompat(intent)
        }
    }

    fun resume(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.resume
            context.startForegroundServiceCompat(intent)
        }
    }

    fun stop(context: Context) {
        io.legado.app.help.bgm.BgmPlaybackController.releaseForegroundPlayback()
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.stop
            context.startForegroundServiceCompat(intent)
        }
    }

    fun prevParagraph(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.prevParagraph
            context.startForegroundServiceCompat(intent)
        }
    }

    fun nextParagraph(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.nextParagraph
            context.startForegroundServiceCompat(intent)
        }
    }

    fun prevChapter(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.prev
            context.startForegroundServiceCompat(intent)
        }
    }

    fun nextChapter(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.next
            context.startForegroundServiceCompat(intent)
        }
    }

    fun upTtsSpeechRate(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.upTtsSpeechRate
            context.startForegroundServiceCompat(intent)
        }
    }

    fun refreshTtsRoute(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.refreshTtsRoute
            context.startForegroundServiceCompat(intent)
        }
    }

    fun refreshTtsPlaybackParams(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.refreshTtsPlaybackParams
            context.startForegroundServiceCompat(intent)
        }
    }

    fun prepareTtsCasting(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.prepareTtsCasting
            context.startForegroundServiceCompat(intent)
        }
    }

    fun setTimer(context: Context, minute: Int) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.setTimer
            intent.putExtra("minute", minute)
            context.startForegroundServiceCompat(intent)
        }
    }

}
