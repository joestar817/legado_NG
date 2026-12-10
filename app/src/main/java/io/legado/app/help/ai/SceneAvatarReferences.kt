package io.legado.app.help.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import io.legado.app.data.entities.BookCharacter
import io.legado.app.ui.book.character.BookCharacterPortraits
import io.legado.app.ui.book.character.aliases
import io.legado.app.ui.book.read.CharacterCardSelection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class SceneAvatar(val name: String, val uri: String)

internal fun selectSceneAvatars(
    names: List<String>,
    source: List<String>,
    cards: List<BookCharacter>,
): List<SceneAvatar> {
    val enabled = cards.filter { it.enabled }
    val seen = hashSetOf<Long>()
    return names.mapNotNull { reportedName ->
        val name = CharacterCardSelection.normalizeSelectedName(reportedName) ?: return@mapNotNull null
        val card = cards.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: enabled.singleOrNull { CharacterCardSelection.match(name, listOf(it)) != null }
            ?: return@mapNotNull null
        val uri = card.avatarUri?.takeIf { card.enabled && it.isNotBlank() } ?: return@mapNotNull null
        if ((listOf(name, card.name) + card.aliases()).none { alias ->
                alias.isNotBlank() && source.any { alias in it }
            } || !seen.add(card.id)) return@mapNotNull null
        SceneAvatar(name, uri)
    }
}

internal data class SceneAvatarSheet(val image: AiImageReference, val names: List<String>)

private const val AVATAR_TILE_EDGE = 384
private const val AVATAR_LABEL_HEIGHT = 38
private const val SHEET_PADDING = 14
private const val SHEET_GAP = 10
private const val SHEET_MAX_EDGE = 1280

private class AvatarSheetLayout(count: Int) {
    val columns = if (count <= 3) count else ceil(sqrt(count.toDouble())).toInt()
    private val rows = (count - 1) / columns + 1
    private val width = SHEET_PADDING * 2 + columns * AVATAR_TILE_EDGE + (columns - 1) * SHEET_GAP
    private val height = SHEET_PADDING * 2 + rows * (AVATAR_TILE_EDGE + AVATAR_LABEL_HEIGHT) + (rows - 1) * SHEET_GAP
    val scale = minOf(1f, SHEET_MAX_EDGE.toFloat() / maxOf(width, height))
    val bitmapWidth = (width * scale).roundToInt()
    val bitmapHeight = (height * scale).roundToInt()
}

/** Called on the image worker before sending a request. The sheet stays in memory. */
internal suspend fun composeSceneAvatarSheet(
    context: Context,
    avatars: List<SceneAvatar>,
): SceneAvatarSheet? {
    if (avatars.isEmpty()) return null
    val decodeEdge = (AVATAR_TILE_EDGE * AvatarSheetLayout(avatars.size).scale).roundToInt().coerceAtLeast(1)
    val loaded = mutableListOf<Pair<String, Bitmap>>()
    try {
        for (avatar in avatars) {
            currentCoroutineContext().ensureActive()
            val file = BookCharacterPortraits.savedAvatarFile(context, avatar.uri) ?: continue
            val bitmap = decodeAvatar(file, decodeEdge) ?: continue
            loaded += avatar.name to bitmap
        }
        if (loaded.isEmpty()) return null

        val layout = AvatarSheetLayout(loaded.size)
        val sheet = Bitmap.createBitmap(layout.bitmapWidth, layout.bitmapHeight, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(sheet).apply {
                drawColor(Color.rgb(244, 243, 240))
                scale(layout.scale, layout.scale)
            }
            val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(35, 34, 34)
                textAlign = Paint.Align.CENTER
            }
            loaded.forEachIndexed { index, (name, image) ->
                currentCoroutineContext().ensureActive()
                val x = SHEET_PADDING + index % layout.columns * (AVATAR_TILE_EDGE + SHEET_GAP)
                val y = SHEET_PADDING + index / layout.columns * (AVATAR_TILE_EDGE + AVATAR_LABEL_HEIGHT + SHEET_GAP)
                val edge = minOf(image.width, image.height)
                val left = (image.width - edge) / 2
                val top = (image.height - edge) / 2
                canvas.drawBitmap(image, Rect(left, top, left + edge, top + edge),
                    Rect(x, y, x + AVATAR_TILE_EDGE, y + AVATAR_TILE_EDGE), imagePaint)
                labelPaint.textSize = 25f
                val labelWidth = labelPaint.measureText(name)
                if (labelWidth > AVATAR_TILE_EDGE - 12) labelPaint.textSize *= (AVATAR_TILE_EDGE - 12) / labelWidth
                val labelY = y + AVATAR_TILE_EDGE + AVATAR_LABEL_HEIGHT / 2f -
                    (labelPaint.ascent() + labelPaint.descent()) / 2f
                canvas.drawText(name, x + AVATAR_TILE_EDGE / 2f, labelY, labelPaint)
            }
            currentCoroutineContext().ensureActive()
            val output = ByteArrayOutputStream()
            if (!sheet.compress(Bitmap.CompressFormat.PNG, 100, output) ||
                output.size() !in 1..AI_IMAGE_REFERENCE_MAX_BYTES) return null
            return SceneAvatarSheet(AiImageReference(output.toByteArray(), "image/png"), loaded.map { it.first })
        } finally {
            sheet.recycle()
        }
    } finally {
        loaded.forEach { it.second.recycle() }
    }
}

private fun decodeAvatar(file: File, edge: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    val options = BitmapFactory.Options().apply {
        inSampleSize = 1
        while (longest / inSampleSize / 2 >= edge) inSampleSize *= 2
    }
    return BitmapFactory.decodeFile(file.path, options)
}
