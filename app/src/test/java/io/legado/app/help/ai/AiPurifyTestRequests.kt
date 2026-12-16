package io.legado.app.help.ai

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** 初审直接发送段落，复核把原段落放在 source 中。按请求内容区分，避免把重试误计为复核。 */
internal fun JsonObject.isPurifyReviewRequest(): Boolean {
    val payload = getAsJsonArray("messages").last().asJsonObject.get("content").asString
    val row = JsonParser.parseString(payload).asJsonArray.first().asJsonObject
    return row.has("source")
}
