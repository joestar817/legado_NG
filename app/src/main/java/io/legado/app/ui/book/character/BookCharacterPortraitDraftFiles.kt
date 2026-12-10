package io.legado.app.ui.book.character

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Job
import java.io.File

internal data class BookCharacterPortraitCandidate(val file: File, val width: Int, val height: Int) {
    val uri: String = Uri.fromFile(file).toString()
}

internal object BookCharacterPortraitDraftFiles {
    fun stage(context: Context, bytes: ByteArray): BookCharacterPortraitCandidate {
        require(bytes.isNotEmpty() && bytes.size.toLong() <= BookCharacterPortraits.MAX_IMAGE_BYTES)
        val directory = directory(context)
        check(directory.mkdirs() || directory.isDirectory)
        val file = File.createTempFile("portrait-draft-", ".image", directory)
        try {
            file.writeBytes(bytes)
            val (width, height) = BookCharacterPortraits.validatedSize(file)
            val sampleSize = Integer.highestOneBit((maxOf(width, height) / 512).coerceAtLeast(1))
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            checkNotNull(BitmapFactory.decodeFile(file.path, options)).recycle()
            return BookCharacterPortraitCandidate(file, width, height)
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    fun contains(context: Context, value: String?): Boolean = stagedFile(context, value) != null

    fun discard(context: Context, value: String?) {
        runCatching { stagedFile(context, value)?.delete() }
    }

    fun stagedFile(context: Context, value: String?): File? {
        val uri = BookCharacterPortraits.localUri(value) ?: return null
        if (uri.scheme != "file") return null
        val file = uri.path?.let(::File) ?: return null
        return file.takeIf {
            it.parentFile == directory(context) &&
                it.name.startsWith("portrait-draft-") && it.name.endsWith(".image") &&
                value == Uri.fromFile(it).toString()
        }
    }

    private fun directory(context: Context) = File(context.cacheDir, "character-portrait-drafts")
}

/** Keeps adopted files alive while the outer editor can still save or retry a draft. */
internal class BookCharacterPortraitDrafts(context: Context) {
    private val appContext = context.applicationContext
    private val adoptedUris = linkedSetOf<String>()

    fun track(uri: String?) {
        if (uri != null && BookCharacterPortraitDraftFiles.contains(appContext, uri)) {
            adoptedUris.add(uri)
        }
    }

    fun discardAfter(job: Job? = null) {
        val pending = adoptedUris.toList()
        adoptedUris.clear()
        if (pending.isEmpty()) return
        val discard = { pending.forEach { BookCharacterPortraitDraftFiles.discard(appContext, it) } }
        if (job == null) discard() else job.invokeOnCompletion { discard() }
    }
}
