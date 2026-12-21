package io.legado.app.ui.config

import com.google.gson.JsonObject
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsEngineType
import io.legado.app.help.tts.TtsVoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TtsVoiceGroupingTest {
    private val engine = TtsEngineSetting(id = "one", name = "一", type = TtsEngineType.SCRIPT)

    private fun voice(
        gender: String? = "male",
        stage: String? = null,
        tags: List<String> = emptyList(),
        years: IntRange? = null,
    ) = TtsVoice(
        "id", "少年", gender = gender, tags = tags,
        extra = JsonObject().apply {
            stage?.let { addProperty("age_stage", it) }
            years?.let {
                addProperty("age_min", it.first)
                addProperty("age_max", it.last)
            }
        },
    )

    @Test
    fun matchesAgeAndGenderAcrossEnginesWithoutInferringFromNames() {
        assertEquals(TtsVoiceCategory.BOY, voice(stage = "child").voiceCategory())
        assertEquals(TtsVoiceCategory.TEEN_FEMALE, voice("female", "teen").voiceCategory())
        assertEquals(TtsVoiceCategory.YOUNG_MALE, voice(stage = "young_adult").voiceCategory())
        assertEquals(TtsVoiceCategory.MIDDLE_FEMALE, voice("woman", "middle_aged").voiceCategory())
        assertEquals(TtsVoiceCategory.OLDER_MALE, voice("man", "older_adult").voiceCategory())
        assertEquals(TtsVoiceCategory.MIDDLE_MALE, voice(stage = "mature").voiceCategory())
        assertEquals(TtsVoiceCategory.OLDER_FEMALE, voice("female", "senior").voiceCategory())
        assertEquals(TtsVoiceCategory.YOUNG_MALE, voice(tags = listOf("青年男声-阳光叙事")).voiceCategory())
        assertEquals(TtsVoiceCategory.TEEN_FEMALE, voice("female", tags = listOf("高清少女-明快")).voiceCategory())
        assertEquals(TtsVoiceCategory.OTHER_MALE, voice().voiceCategory())
        assertEquals(TtsVoiceCategory.OTHER_FEMALE, voice("female", tags = listOf("温柔")).voiceCategory())
        assertEquals(TtsVoiceCategory.UNSPECIFIED, voice(null, "teen").voiceCategory())
    }

    @Test
    fun explicitPurposeAndNarrowAgeRangesTakePriority() {
        assertEquals(TtsVoiceCategory.SYSTEM, voice("female", "child", listOf("女童", "系统")).voiceCategory())
        assertEquals(TtsVoiceCategory.SYSTEM, voice(null, tags = listOf("系统音")).voiceCategory())
        assertEquals(TtsVoiceCategory.NARRATOR_MALE, voice(tags = listOf("旁白")).voiceCategory())
        assertEquals(TtsVoiceCategory.NARRATOR_FEMALE, voice("female", "旁白").voiceCategory())
        assertEquals(TtsVoiceCategory.GIRL, voice("female", "teen", years = 6..10).voiceCategory())
        assertEquals(TtsVoiceCategory.TEEN_MALE, voice(stage = "teen", years = 10..15).voiceCategory())
        assertEquals(TtsVoiceCategory.OTHER_MALE, voice(years = 18..12).voiceCategory())
        assertEquals(TtsVoiceCategory.OTHER_MALE, voice(tags = listOf("男童/少年-高亮稚嫩")).voiceCategory())
        val malformed = voice().also { it.extra!!.add("age_stage", JsonObject()) }
        assertEquals(TtsVoiceCategory.OTHER_MALE, malformed.voiceCategory())
    }

    @Test
    fun groupsAreOrderedAndCurrentVoiceIsPinnedByIdWithoutReorderingFlatList() {
        fun card(id: String, stage: String, selected: Boolean) =
            TtsVoiceOption(engine, voice(stage = stage).copy(id = id), false).toDrawerCard(selected)

        val cards = listOf(
            card("one", "young_adult", false),
            card("two", "child", true),
            card("three", "young_adult", true),
            card("four", "young_adult", false),
        )
        val sections = cards.voiceSections()
        assertEquals(listOf(TtsVoiceCategory.BOY, TtsVoiceCategory.YOUNG_MALE), sections.map { it.category })
        assertEquals(listOf(cards[2], cards[0], cards[3]), sections.last().voices)
        assertEquals(listOf("one", "two", "three", "four"), cards.map { it.option.voice.id })
        val groups = listOf(TtsVoiceDrawerGroup(engine.id, engine.name, cards))
        assertNull(groups.selectedVoiceTarget())
        val filtered = groups.filterVoices("", emptySet(), setOf("女"))
        assertEquals(emptyList<TtsVoiceSection<TtsVoiceDrawerCard>>(), filtered.single().cards.voiceSections())
    }
}
