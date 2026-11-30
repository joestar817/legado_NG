package io.legado.app.ui.book.character

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import io.legado.app.data.appDb
import io.legado.app.help.ai.AI_IMAGE_REFERENCE_MAX_BYTES
import io.legado.app.help.ai.AiImageReference
import io.legado.app.utils.GSON
import java.io.ByteArrayOutputStream
import java.io.File

internal object BookCharacterPortraits {
    const val MAX_IMAGE_BYTES = 32L * 1024 * 1024
    private const val MAX_IMAGE_PIXELS = 50_000_000L
    private const val REFERENCE_LONG_EDGE = 1280

    fun localUri(value: String?): Uri? {
        val uri = value?.takeIf(String::isNotBlank)?.let(Uri::parse) ?: return null
        return when {
            uri.scheme == "content" || uri.scheme == "file" -> uri
            uri.scheme == null && File(value).isAbsolute -> Uri.fromFile(File(value))
            else -> null
        }
    }

    fun savedAvatarFile(context: Context, value: String?): File? {
        val uri = localUri(value)?.takeIf { it.scheme == "file" } ?: return null
        val file = uri.path?.let(::File) ?: return null
        if (!file.name.startsWith("portrait-") || file.extension != "image") return null
        return runCatching {
            file.canonicalFile.takeIf { it.parentFile == directory(context).canonicalFile && it.isFile }
        }.getOrNull()
    }

    fun copyFrom(context: Context, selection: String): File {
        val uri = requireNotNull(localUri(selection))
        val directory = directory(context)
        check(directory.mkdirs() || directory.isDirectory)
        val file = File.createTempFile("portrait-", ".image", directory)
        try {
            val input = checkNotNull(context.contentResolver.openInputStream(uri))
            input.use {
                file.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var remaining = MAX_IMAGE_BYTES
                    while (true) {
                        val count = input.read(buffer, 0, minOf(remaining + 1, buffer.size.toLong()).toInt())
                        if (count == -1) break
                        check(count <= remaining)
                        output.write(buffer, 0, count)
                        remaining -= count
                    }
                }
            }
            validatedSize(file)
            return file
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    fun validatedSize(file: File): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        check(bounds.outWidth > 0 && bounds.outHeight > 0 &&
            bounds.outWidth.toLong() * bounds.outHeight <= MAX_IMAGE_PIXELS)
        return bounds.outWidth to bounds.outHeight
    }

    fun loadReference(context: Context, selection: String): AiImageReference {
        val uri = requireNotNull(localUri(selection))
        val requests = Glide.with(context)
        val target = requests.asBitmap().load(uri).fitCenter()
            .diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true)
            .submit(REFERENCE_LONG_EDGE, REFERENCE_LONG_EDGE)
        try {
            val bitmap = target.get()
            val hasAlpha = bitmap.hasAlpha()
            val format = if (hasAlpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            val mimeType = if (hasAlpha) "image/png" else "image/jpeg"
            val output = ByteArrayOutputStream()
            check(bitmap.compress(format, 92, output) && output.size() in 1..AI_IMAGE_REFERENCE_MAX_BYTES)
            return AiImageReference(output.toByteArray(), mimeType)
        } finally {
            requests.clear(target)
        }
    }

    fun discardIfUnreferenced(context: Context, value: String?) {
        val uri = localUri(value) ?: return
        val file = uri.path?.let(::File) ?: return
        if (uri.scheme != "file" || file.parentFile != directory(context) ||
            !file.name.startsWith("portrait-") || !file.name.endsWith(".image")) return
        val canonicalUri = Uri.fromFile(file).toString()
        if (value != canonicalUri) return
        appDb.runInTransaction {
            val dao = appDb.bookCharacterDao
            if (!dao.hasCharacterImageReference(canonicalUri) && dao.albumsMentioningPortrait(canonicalUri).none { json ->
                    GSON.fromJson(json, CharacterPortraitAlbum::class.java).images.any { it.uri == canonicalUri }
                }) {
                file.delete()
            }
        }
    }

    private fun directory(context: Context) = File(context.filesDir, "character-portraits")
}
