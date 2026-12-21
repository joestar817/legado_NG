package io.legado.app.data.entities

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.google.gson.annotations.SerializedName

/** 空作品键保存全局默认值。书内三项分别覆盖，未指定的项跟随全局。 */
@Entity(tableName = "ttsReadingProfiles")
data class TtsReadingProfile(
    @PrimaryKey @SerializedName("workKey") val workKey: String,
    @SerializedName("singleEngine") val singleEngine: String? = null,
    @SerializedName("singleVoice") val singleVoice: String? = null,
    @SerializedName("narratorEngine") val narratorEngine: String? = null,
    @SerializedName("narratorVoice") val narratorVoice: String? = null,
    @SerializedName("roleEngine") val roleEngine: String? = null
)

data class VoiceRef(
    @SerializedName("engineId") val engineId: String,
    @SerializedName("voiceId") val voiceId: String
)
