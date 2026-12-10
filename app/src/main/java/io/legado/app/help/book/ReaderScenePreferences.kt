package io.legado.app.help.book

import com.google.gson.annotations.SerializedName
import io.legado.app.data.entities.Book
import io.legado.app.utils.GSON
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import okio.ByteString.Companion.encodeUtf8
import splitties.init.appCtx

internal data class ReaderScenePreferences(
    @SerializedName("avatarReference") val avatarReference: Boolean = false,
    @SerializedName("style") val styleId: String? = null,
    @SerializedName("simple") val simple: Boolean = false,
    // An empty ID records a successful insertion with no style selected.
    @SerializedName("lastStandardStyle") val lastStandardStyleId: String? = null,
    @SerializedName("imageSize") val imageSizeKey: String? = null,
    @SerializedName("heightPercent") val heightPercent: Int = DEFAULT_HEIGHT_PERCENT,
    @SerializedName("hideSavedInText") val hideSavedInText: Boolean = false,
) {
    val heightLimitPercent: Int get() = heightPercent.coerceIn(MIN_HEIGHT_PERCENT, MAX_HEIGHT_PERCENT)
    val heightFraction: Float get() = heightLimitPercent / 100f

    companion object {
        const val DEFAULT_HEIGHT_PERCENT = 65
        const val MIN_HEIGHT_PERCENT = 30
        const val MAX_HEIGHT_PERCENT = 85

        private fun key(bookUrl: String) = "readerSceneSettings:" + bookUrl.encodeUtf8().sha256().hex()

        fun load(bookUrl: String): ReaderScenePreferences =
            runCatching {
                appCtx.getPrefString(key(bookUrl))?.let { GSON.fromJson(it, ReaderScenePreferences::class.java) }
            }.getOrNull() ?: ReaderScenePreferences()

        fun save(bookUrl: String, preferences: ReaderScenePreferences) {
            appCtx.putPrefString(key(bookUrl), GSON.toJson(preferences))
        }

        fun inherit(old: Book, new: Book) {
            if (old.bookUrl == new.bookUrl) return
            val preferences = load(old.bookUrl)
            save(new.bookUrl, preferences)
        }
    }
}
