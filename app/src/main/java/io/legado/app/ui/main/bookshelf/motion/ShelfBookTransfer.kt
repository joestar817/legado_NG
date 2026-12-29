package io.legado.app.ui.main.bookshelf.motion

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import android.view.WindowManager
import androidx.fragment.app.Fragment
import io.legado.app.data.entities.Book
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.BookshelfOpenAnimation
import io.legado.app.help.config.BookshelfOpenAnimationStore
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.utils.startActivityForBook
import java.lang.ref.WeakReference
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Resolve the destination through the normal book router before adding any visual state. */
internal fun Fragment.openShelfBook(book: Book, anchor: ShelfCoverAnchor) {
    val host = requireActivity()
    startActivityForBook(book) {
        if (component?.className == ReadBookActivity::class.java.name) {
            ShelfBookTransfer.prepare(this, host.window, anchor)
        }
    }
}

internal class ShelfBookTransfer private constructor(
    val options: BookshelfOpenAnimation,
    anchor: ShelfCoverAnchor,
    val bounds: RectF,
    val width: Int,
    val height: Int,
) {
    val source = WeakReference(anchor)
    val bookUrl = anchor.bookUrl
    private val id = UUID.randomUUID().toString()
    private var shelf: Bitmap? = null
    private var folder: Bitmap? = null
    private var folderBounds: RectF? = null
    private var dim = 0f

    /** Only called for a newly launched reader, before the first frame. */
    fun snapshot(): Bitmap? {
        val background = shelf ?: return null
        val dialog = folderBounds ?: return background
        val panel = folder ?: return null
        val canvas = Canvas(background)
        canvas.scale(background.width.toFloat() / width, background.height.toFloat() / height)
        canvas.drawColor(Color.argb((dim * 255).roundToInt(), 0, 0, 0))
        canvas.drawBitmap(panel, null, dialog, Paint(Paint.FILTER_BITMAP_FLAG))
        return background
    }

    companion object {
        private const val EXTRA = "legado.bookshelf.openMotion"
        private val main = Handler(Looper.getMainLooper())
        private var pending: ShelfBookTransfer? = null

        fun prepare(intent: Intent, window: Window, anchor: ShelfCoverAnchor) {
            val options = BookshelfOpenAnimationStore.read()
            if (!options.enabled || !animationsAllowed() || !anchor.view.isAttachedToWindow) return
            val origin = anchor.window(window) ?: return
            val rect = anchor.bounds() ?: return
            val decor = window.decorView
            val request = ShelfBookTransfer(options, anchor, rect, decor.width, decor.height)
            if (origin !== window) {
                // Folder contents live in a separate window which is dismissed by the original click.
                val parent = IntArray(2)
                val child = IntArray(2)
                decor.getLocationOnScreen(parent)
                origin.decorView.getLocationOnScreen(child)
                val dx = (child[0] - parent[0]).toFloat()
                val dy = (child[1] - parent[1]).toFloat()
                rect.offset(dx, dy)
                request.folderBounds = RectF(dx, dy, dx + origin.decorView.width, dy + origin.decorView.height)
                request.dim = origin.attributes.dimAmount.takeIf {
                    origin.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0
                } ?: 0f
                if (!copyWindow(origin) { request.folder = it }) return
            }
            if (!copyWindow(window) { request.shelf = it }) return
            pending = request
            // Only an opaque, one-use identifier crosses Binder. Never retain an Activity or
            // wait for a screenshot before navigating to the reader.
            val token = request.id
            intent.putExtra(EXTRA, token)
            intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            main.postDelayed({ if (pending?.id == token) pending = null }, 2500L)
        }

        fun take(intent: Intent): ShelfBookTransfer? {
            val token = intent.getStringExtra(EXTRA) ?: return null
            intent.removeExtra(EXTRA)
            val request = pending?.takeIf { it.id == token } ?: return null
            pending = null
            return request.takeIf { it.bookUrl == intent.getStringExtra("bookUrl") }
        }

        fun animationsAllowed(): Boolean = !AppConfig.isEInkMode &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled())

        fun copyWindow(window: Window, onCopied: (Bitmap) -> Unit): Boolean {
            if (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) return false
            val decor = window.decorView
            if (!decor.isAttachedToWindow || decor.width <= 0 || decor.height <= 0) return false
            val scale = sqrt(1_600_000f / decor.width / decor.height).coerceAtMost(1f)
            return try {
                val bitmap = Bitmap.createBitmap(
                    (decor.width * scale).roundToInt(), (decor.height * scale).roundToInt(),
                    Bitmap.Config.ARGB_8888,
                )
                bitmap.density = Bitmap.DENSITY_NONE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    PixelCopy.request(window, bitmap, { result ->
                        if (result == PixelCopy.SUCCESS) onCopied(bitmap)
                    }, main)
                } else {
                    val canvas = Canvas(bitmap)
                    canvas.scale(scale, scale)
                    decor.draw(canvas)
                    onCopied(bitmap)
                }
                true
            } catch (_: RuntimeException) {
                // A disappearing surface must not prevent the book from opening.
                false
            } catch (_: OutOfMemoryError) {
                false
            }
        }
    }
}
