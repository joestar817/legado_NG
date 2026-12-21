package io.legado.app.ui.config

import androidx.annotation.StringRes
import io.legado.app.R
import io.legado.app.help.tts.TtsVoice

/** 展示顺序。分组不修改引擎目录，也不参与自动选声。 */
internal enum class TtsVoiceCategory(@param:StringRes val title: Int, val gender: String? = null) {
    BOY(R.string.tts_group_boy, "男"),
    GIRL(R.string.tts_group_girl, "女"),
    TEEN_MALE(R.string.tts_group_teen_male, "男"),
    TEEN_FEMALE(R.string.tts_group_teen_female, "女"),
    YOUNG_MALE(R.string.tts_group_young_male, "男"),
    YOUNG_FEMALE(R.string.tts_group_young_female, "女"),
    MIDDLE_MALE(R.string.tts_group_middle_male, "男"),
    MIDDLE_FEMALE(R.string.tts_group_middle_female, "女"),
    OLDER_MALE(R.string.tts_group_older_male, "男"),
    OLDER_FEMALE(R.string.tts_group_older_female, "女"),
    NARRATOR_MALE(R.string.tts_group_narrator_male, "男"),
    NARRATOR_FEMALE(R.string.tts_group_narrator_female, "女"),
    OTHER_MALE(R.string.tts_group_other_male, "男"),
    OTHER_FEMALE(R.string.tts_group_other_female, "女"),
    SYSTEM(R.string.tts_group_system),
    UNSPECIFIED(R.string.tts_group_gender_unknown),
}

private enum class VoiceAge(val male: TtsVoiceCategory, val female: TtsVoiceCategory) {
    CHILD(TtsVoiceCategory.BOY, TtsVoiceCategory.GIRL),
    TEEN(TtsVoiceCategory.TEEN_MALE, TtsVoiceCategory.TEEN_FEMALE),
    YOUNG(TtsVoiceCategory.YOUNG_MALE, TtsVoiceCategory.YOUNG_FEMALE),
    MIDDLE(TtsVoiceCategory.MIDDLE_MALE, TtsVoiceCategory.MIDDLE_FEMALE),
    OLDER(TtsVoiceCategory.OLDER_MALE, TtsVoiceCategory.OLDER_FEMALE),
    NARRATOR(TtsVoiceCategory.NARRATOR_MALE, TtsVoiceCategory.NARRATOR_FEMALE),
    UNKNOWN(TtsVoiceCategory.OTHER_MALE, TtsVoiceCategory.OTHER_FEMALE),
}

private fun ageForYears(years: Int) = when (years) {
    in 0..11 -> VoiceAge.CHILD
    in 12..17 -> VoiceAge.TEEN
    in 18..35 -> VoiceAge.YOUNG
    in 36..59 -> VoiceAge.MIDDLE
    in 60..120 -> VoiceAge.OLDER
    else -> null
}

private fun ageForLabel(value: String): VoiceAge? = when (value.trim().lowercase()) {
    "child", "儿童", "孩童", "童", "童声", "男童", "女童" -> VoiceAge.CHILD
    "teen", "少年", "少女", "少年男声", "少年女声" -> VoiceAge.TEEN
    "young_adult", "青年", "男青年", "女青年", "青年男声", "青年女声" -> VoiceAge.YOUNG
    "middle_aged", "mature", "中年", "男中年", "女中年", "中年男声", "中年女声" -> VoiceAge.MIDDLE
    "older_adult", "senior", "老年", "男老年", "女老年", "老年男声", "老年女声" -> VoiceAge.OLDER
    "narrator", "旁白", "男旁白", "女旁白" -> VoiceAge.NARRATOR
    else -> null
}

private fun TtsVoice.metadata(key: String): String? =
    extra?.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()

/** 仅使用明确的引擎字段或标签，不能从名字猜年龄或性别。 */
internal fun TtsVoice.voiceCategory(): TtsVoiceCategory {
    val stage = metadata("age_stage")
    if (stage == "系统" || stage == "system" || tags.any { it == "系统" || it == "系统音" }) {
        return TtsVoiceCategory.SYSTEM
    }
    val sex = TtsVoiceFilterSupport.genderLabel(gender) ?: return TtsVoiceCategory.UNSPECIFIED
    val age = when {
        stage == "旁白" || tags.any { it == "旁白" } -> VoiceAge.NARRATOR
        else -> {
            val min = metadata("age_min")?.toIntOrNull()
            val max = metadata("age_max")?.toIntOrNull()
            // 个别目录把童声也标为 teen。只在完整年龄区间都落在同一阶段时采用区间。
            val interval = if (min != null && max != null && min <= max) {
                ageForYears(min)?.takeIf { it == ageForYears(max) }
            } else null
            interval ?: stage?.let(::ageForLabel)
                ?: tags.firstNotNullOfOrNull { ageForLabel(it.substringBefore('-').removePrefix("高清")) }
                ?: VoiceAge.UNKNOWN
        }
    }
    return if (sex == "男") age.male else age.female
}

/** 两个页面共享的只读行信息。交互仍由各自的选音或管理入口处理。 */
internal interface TtsVoiceListEntry {
    val key: String
    val name: String
    val category: TtsVoiceCategory
    val genderLabel: String?
    val languageLabels: List<String>
    val style: String?
    val selected: Boolean get() = false
}

internal data class TtsVoiceSection<T : TtsVoiceListEntry>(
    val category: TtsVoiceCategory,
    val voices: List<T>,
    val currentNames: String,
)

internal fun <T : TtsVoiceListEntry> List<T>.voiceSections(): List<TtsVoiceSection<T>> {
    val groups = groupBy { it.category }
    return TtsVoiceCategory.entries.mapNotNull { category ->
        val rows = groups[category] ?: return@mapNotNull null
        val current = rows.filter { it.selected }
        TtsVoiceSection(
            category = category,
            voices = if (current.isEmpty()) rows else current + rows.filterNot { it.selected },
            currentNames = current.joinToString("、") { it.name },
        )
    }
}
