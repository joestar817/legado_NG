package io.legado.app.help.tts

import androidx.room.Room
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import fi.iki.elonen.NanoHTTPD
import io.legado.app.constant.PreferKey
import io.legado.app.data.AppDatabase
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiModel
import io.legado.app.help.ai.AiModelInfo
import io.legado.app.help.ai.AiModelValue
import io.legado.app.help.ai.AiProviderSetting
import io.legado.app.help.ai.AiProviderStore
import io.legado.app.help.ai.AiProviderType
import io.legado.app.help.ai.modelConfigurationKey
import io.legado.app.help.ai.withFetchedModels
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import org.robolectric.RuntimeEnvironment
import splitties.init.appCtx
import java.io.DataInputStream

internal fun withVoiceDatabase(test: (AppDatabase) -> Unit) {
    val delegate = Class.forName("io.legado.app.data.AppDatabaseKt")
        .getDeclaredField("appDb\$delegate").apply { isAccessible = true }.get(null)
    val databaseValue = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
    val previousDatabase = databaseValue.get(delegate)
    val previousEngineConfig = appCtx.getPrefString(PreferKey.ttsEngineV2SettingsJson)
    val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
        .allowMainThreadQueries().build()
    databaseValue.set(delegate, db)
    try {
        test(db)
    } finally {
        TtsEngineStore.saveEngines(emptyList())
        appCtx.putPrefString(PreferKey.ttsEngineV2SettingsJson, previousEngineConfig)
        databaseValue.set(delegate, previousDatabase)
        db.close()
    }
}

internal fun castingPayload(body: JsonObject): JsonObject = JsonParser.parseString(
    body["messages"].asJsonArray.last().asJsonObject["content"].asString
).asJsonObject

internal fun testEngine(key: String): TtsEngineSetting {
    val engine = TtsEngineSetting(id = "fixture-engine", name = "测试", type = TtsEngineType.SCRIPT,
        voices = listOf(TtsVoice("v1", "小男孩", "zh-CN", "male"), TtsVoice("v2", "少年", "zh-CN", "male"),
            TtsVoice("v3", "女声", "zh-CN", "female")))
    TtsEngineStore.saveEngines(listOf(engine))
    ReadAloudVoices.chooseRoleEngine(key, engine.id)
    return engine
}

internal fun withTestModel(reply: (JsonObject) -> Pair<Int, String>, test: (String) -> Unit) {
    val providerId = "casting-fixture"
    val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            check(session.method == Method.POST && session.uri == "/v1/chat/completions")
            // OkHttp 发送固定长度的 JSON。直接读入内存，避免 NanoHTTPD 在 Windows 上遗留映射的临时文件。
            val bytes = ByteArray(session.headers.getValue("content-length").toInt())
            DataInputStream(session.inputStream).readFully(bytes)
            val body = JsonParser.parseString(bytes.toString(Charsets.UTF_8)).asJsonObject
            val (status, content) = reply(body)
            val response = if (status == 200) {
                """{"model":${body["model"]},"choices":[{"finish_reason":"stop","message":
                    {"role":"assistant","content":${JsonPrimitive(content)}}}]}"""
            } else """{"error":{"message":"rejected"}}"""
            return newFixedLengthResponse(Response.Status.lookup(status), "application/json; charset=UTF-8", response)
        }
    }
    server.start()
    try {
        val provider = AiProviderSetting(
            id = providerId, name = "Fixture", type = AiProviderType.OPENAI,
            builtIn = false, apiKey = "fixture", baseUrl = "http://127.0.0.1:${server.listeningPort}/v1",
        )
        val info = AiModelInfo(
            provider.modelConfigurationKey(), reasoning = AiModelValue(true),
            inputModalities = AiModelValue(listOf("text")), outputModalities = AiModelValue(listOf("text")),
            effortLevels = AiModelValue(listOf("none", "high")),
        )
        AiProviderStore.saveProvider(provider.withFetchedModels(
            listOf(AiModel("first", modelInfo = info), AiModel("second", modelInfo = info))
        ))
        AiConfig.saveReadAloudStoryboardModel(provider.id, "first")
        test(provider.id)
    } finally {
        server.stop()
        AiConfig.clearReadAloudStoryboardModel()
        AiProviderStore.deleteCustomProvider(providerId)
    }
}
