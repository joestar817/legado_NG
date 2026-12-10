package io.legado.app.help.video

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import java.io.File
import splitties.init.appCtx

internal object VideoTimelineImages {
    private val directory get() = File(appCtx.cacheDir, "video-timeline")
    private const val MAX_BYTES = 32L * 1024 * 1024
    private const val MAX_IMAGES = 2_000

    private fun file(media: String, slot: String) = File(directory, "$media-$slot.jpg")

    @Synchronized
    fun read(media: String, slot: String): Bitmap? {
        val file = file(media, slot)
        if (!file.isFile) return null
        return BitmapFactory.decodeFile(file.path)?.also { file.setLastModified(System.currentTimeMillis()) }
    }

    fun contains(media: String, slot: String) = file(media, slot).isFile

    @Synchronized
    fun write(media: String, slot: String, bitmap: Bitmap) {
        directory.mkdirs()
        val file = AtomicFile(file(media, slot))
        val output = runCatching { file.startWrite() }.getOrNull() ?: return
        try {
            if (bitmap.compress(Bitmap.CompressFormat.JPEG, 78, output)) file.finishWrite(output)
            else file.failWrite(output)
        } catch (_: Exception) {
            file.failWrite(output)
        }
        val images = directory.listFiles { _, name -> name.endsWith(".jpg") }.orEmpty()
        var bytes = images.sumOf { it.length() }
        var count = images.size
        if (bytes <= MAX_BYTES && count <= MAX_IMAGES) return
        for (image in images.sortedBy { it.lastModified() }) {
            val length = image.length()
            if (image.delete()) {
                bytes -= length
                count--
            }
            if (bytes <= MAX_BYTES && count <= MAX_IMAGES) break
        }
    }
}
