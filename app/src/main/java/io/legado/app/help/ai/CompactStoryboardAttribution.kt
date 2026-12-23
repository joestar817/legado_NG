package io.legado.app.help.ai

import java.text.Normalizer
import java.util.Locale

/** Maps the model's speaker keys onto the book's unique names and aliases. */
internal class CompactStoryboardAttribution(
    private val roster: List<BasicStoryboardSource.Actor>,
    private val simplify: (String) -> String = { it },
) {
    private val registered = buildMap {
        val named = roster.indices.groupBy { key(roster[it].name) }
        val aliases = roster.indices.flatMap { i -> roster[i].aliases.map { key(it) to i } }
            .groupBy({ it.first }, { it.second })
        named.forEach { (name, roles) -> roles.singleOrNull()?.let { put(name, it + 1) } }
        aliases.forEach { (name, roles) ->
            if (name !in named) roles.distinct().singleOrNull()?.let { put(name, it + 1) }
        }
    }

    fun resolve(
        reply: BasicStoryboardProtocol.Reply,
        bindKnownGuestNames: Boolean = false,
    ): CompactStoryboardProtocol.Result {
        val newRoles = linkedMapOf<Int, CompactStoryboardProtocol.Role>()
        val numbers = mutableMapOf<Pair<String, Boolean>, Int>()
        val assignments = reply.voices.mapIndexed { index, voice ->
            val number = when (voice.speaker) {
                BasicStoryboardProtocol.NARRATOR -> CompactStoryboardProtocol.NARRATOR
                BasicStoryboardProtocol.DEFAULT_SPEAKER -> 0
                BasicStoryboardProtocol.MALE_SPEAKER -> CompactStoryboardProtocol.ANONYMOUS_MALE
                BasicStoryboardProtocol.FEMALE_SPEAKER -> CompactStoryboardProtocol.ANONYMOUS_FEMALE
                else -> registered[key(voice.speaker)]?.takeUnless { voice.guest && !bindKnownGuestNames }
                    ?: numbers.getOrPut(key(voice.speaker) to voice.guest) {
                        val id = roster.size + newRoles.size + 1
                        newRoles[id] = CompactStoryboardProtocol.Role(voice.speaker, "", false, voice.guest)
                        id
                    }
            }
            val expression = if (number == CompactStoryboardProtocol.NARRATOR) null else reply.expressions[index + 1]
            CompactStoryboardProtocol.Assignment(
                index + 1, number, voice.thought, expression?.style.orEmpty(), expression?.emotion.orEmpty(),
            )
        }
        return CompactStoryboardProtocol.Result(newRoles, assignments)
    }

    data class SpeakerProfile(val gender: String?, val ageBand: String?, val voiceGenderHint: String? = null)

    fun resolveProfiles(
        reply: BasicStoryboardProtocol.Reply,
        result: CompactStoryboardProtocol.Result,
        includeGuestProfiles: Boolean = false,
    ): Map<Int, SpeakerProfile> {
        return reply.profiles.entries.groupBy(
            { result.assignments[it.key - 1].roleNumber }, { it.value }
        ).filterKeys { it > 0 && (includeGuestProfiles || result.roles[it]?.isGuest != true) }.mapValues { (_, hints) ->
            // 同一角色的别名可以指向同一个编号。冲突字段留空，不再从引文猜测性别或年龄。
            val genders = hints.mapNotNull { it.gender }
            val code = genders.map { it.value }.distinct().singleOrNull()
            val temporary = genders.all { it.quote == "~" }
            SpeakerProfile(
                gender = code.takeUnless { temporary },
                ageBand = hints.mapNotNull { it.ageBand?.value }.distinct().singleOrNull(),
                voiceGenderHint = code.takeIf { temporary },
            )
        }.filterValues { it.gender != null || it.ageBand != null || it.voiceGenderHint != null }
    }

    private fun key(text: String): String =
        Normalizer.normalize(simplify(text.trim()), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
}
