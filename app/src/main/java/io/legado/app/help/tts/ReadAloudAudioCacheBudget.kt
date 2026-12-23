package io.legado.app.help.tts

/** Global generated-audio budget, expressed in binary GiB. */
internal object ReadAloudAudioCacheBudget {
    const val DEFAULT_GIB = 5
    const val MIN_GIB = 1
    const val MAX_GIB = 1024
    const val GIB = 1024L * 1024 * 1024
    val presets = listOf(2, DEFAULT_GIB, 10, 20)

    fun normalize(gib: Int): Int = gib.takeIf { it in MIN_GIB..MAX_GIB } ?: DEFAULT_GIB

    fun bytes(gib: Int): Long = normalize(gib).toLong() * GIB

    fun customValue(input: String): Int? = input.trim().toIntOrNull()?.takeIf {
        it in MIN_GIB..MAX_GIB
    }
}
