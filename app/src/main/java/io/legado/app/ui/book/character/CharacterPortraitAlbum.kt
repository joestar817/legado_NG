package io.legado.app.ui.book.character

import android.content.Context
import android.net.Uri
import com.google.gson.annotations.SerializedName
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BookCharacter
import io.legado.app.help.ai.ensureAiImageAlbumWritePermission
import io.legado.app.help.ai.saveAiImageToAlbum
import io.legado.app.utils.GSON
import java.io.Serializable
import java.util.UUID

data class CharacterPortrait(
    @SerializedName("uri") val uri: String,
    @SerializedName("title") val title: String,
    @SerializedName("description") val description: String = "",
    @SerializedName("prompt") val prompt: String = "",
    @SerializedName("id") val id: String = UUID.randomUUID().toString(),
) : Serializable

data class CharacterPortraitAlbum(
    @SerializedName("images") val images: List<CharacterPortrait> = emptyList(),
    @SerializedName("coverId") val coverId: String? = null,
) : Serializable {
    val cover get() = if (coverId == "") null else images.firstOrNull { it.id == coverId } ?: images.firstOrNull()
    fun add(image: CharacterPortrait) = copy(images = images + image, coverId = cover?.id ?: image.id)
    fun replace(image: CharacterPortrait) = copy(images = images.map { if (it.id == image.id) image else it })
    fun remove(id: String): CharacterPortraitAlbum {
        val index = images.indexOfFirst { it.id == id }
        if (index < 0) return this
        val rest = images.filterNot { it.id == id }
        return copy(images = rest, coverId = if (cover?.id == id) rest.getOrNull(index.coerceAtMost(rest.lastIndex))?.id else coverId)
    }
    fun move(id: String, offset: Int): CharacterPortraitAlbum {
        val index = images.indexOfFirst { it.id == id }
        if (index < 0 || index + offset !in images.indices) return this
        val reordered = images.toMutableList()
        reordered.add(index + offset, reordered.removeAt(index))
        return copy(images = reordered)
    }
}

internal fun BookCharacter.portraitAlbum(): CharacterPortraitAlbum {
    val saved = portraitAlbumJson
    if (saved != null) return GSON.fromJson(saved, CharacterPortraitAlbum::class.java)
    val uri = portraitUri?.takeUnless(String::isBlank) ?: return CharacterPortraitAlbum()
    return CharacterPortraitAlbum().add(CharacterPortrait(uri, initialPortraitTitle.orEmpty(), initialPortraitDescription.orEmpty(), id = uri))
}

internal class PreparedPortraitAlbum(
    val album: CharacterPortraitAlbum,
    private val undoWrites: List<() -> Unit>,
) {
    fun rollback() = rollback(undoWrites)

    companion object {
        private fun rollback(writes: List<() -> Unit>) = writes.asReversed().forEach { undo ->
            runCatching(undo).onFailure { AppLog.put("回滚立绘文件失败", it) }
        }

        suspend fun prepare(context: Context, old: CharacterPortraitAlbum, next: CharacterPortraitAlbum): PreparedPortraitAlbum {
            val kept = old.images.associate { it.id to it.uri }
            val undoWrites = mutableListOf<() -> Unit>()
            try {
                val saved = next.images.map { image ->
                    if (kept[image.id] == image.uri) return@map image
                    val generated = BookCharacterPortraitDraftFiles.stagedFile(context, image.uri)
                    val uri = if (generated != null) {
                        ensureAiImageAlbumWritePermission(context)
                        val published = saveAiImageToAlbum(context, generated)
                        undoWrites.add { context.contentResolver.delete(published, null, null) }
                        published
                    } else {
                        val file = BookCharacterPortraits.copyFrom(context, image.uri)
                        undoWrites.add { file.delete() }
                        Uri.fromFile(file)
                    }
                    image.copy(uri = uri.toString())
                }
                return PreparedPortraitAlbum(next.copy(images = saved), undoWrites)
            } catch (failure: Exception) {
                rollback(undoWrites)
                throw failure
            }
        }
    }
}

internal fun BookCharacter.applyAlbum(album: CharacterPortraitAlbum) {
    portraitUri = album.cover?.uri
    portraitAlbumJson = GSON.toJson(album)
}

internal fun BookCharacter.setPortraitCover(requestedUri: String) {
    val album = portraitAlbum()
    if (requestedUri.isBlank()) {
        // A blank cover ID explicitly clears the cover. A missing ID still uses the first image.
        applyAlbum(CharacterPortraitAlbum(album.images.filterNot { it.uri.isBlank() }, coverId = ""))
        return
    }
    val existing = album.images.firstOrNull { it.uri == requestedUri }
    if (existing == null) {
        val image = CharacterPortrait(requestedUri, "")
        applyAlbum(album.add(image).copy(coverId = image.id))
    } else {
        applyAlbum(album.copy(coverId = existing.id))
    }
}

internal fun CharacterPortraitAlbum.cleanRemoved(context: Context, next: CharacterPortraitAlbum) {
    val retained = next.images.mapTo(hashSetOf()) { it.uri }
    images.filterNot { it.uri in retained }.forEach {
        runCatching { BookCharacterPortraits.discardIfUnreferenced(context, it.uri) }
    }
}
