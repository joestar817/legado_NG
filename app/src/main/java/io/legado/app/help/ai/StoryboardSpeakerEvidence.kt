package io.legado.app.help.ai

import java.text.Normalizer

/** Source cues used when selecting the text spans sent to the model. */
internal object StoryboardSpeakerEvidence {
    internal fun silentListenerThinking(silentLine: String, following: String): String? {
        val heardBy = namedSilentLine.matchEntire(Normalizer.normalize(silentLine.trim(), Normalizer.Form.NFKC))
            ?.groupValues?.get(1) ?: return null
        return heardBy.takeIf { standaloneInnerQuestion.matches(following.trim()) }
    }

    internal fun explicitResponseFrom(text: String, name: String): Boolean {
        val report = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val subject = report.lastIndexOf(name)
        if (subject < 0) return false
        val cue = report.drop(subject + name.length).take(35).substringBefore('“').substringBefore('「')
        return transmittedReply.containsMatchIn(cue)
    }

    private val namedSilentLine = Regex("""([㐀-鿿·]{2,9}):[“「『"][.…]{2,8}[”」』"]""")

    private val standaloneInnerQuestion = Regex("""(?:我|吾|俺|咱)[^，,。！!”“]{2,27}[？?]""")

    private val transmittedReply = Regex("""(?:给了(?:回应|回答|答复)|回[应答]|答了一句)(?:道)?:$""")
}
