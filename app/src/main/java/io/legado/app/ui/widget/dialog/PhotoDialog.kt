package io.legado.app.ui.widget.dialog

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.viewinterop.AndroidView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.help.book.BookHelp
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.help.glide.withReaderDecodeBudget
import io.legado.app.model.BookCover
import io.legado.app.model.ReadBook
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.widget.image.PhotoView
import io.legado.app.utils.ReaderBitmapBudget
import io.legado.app.utils.setLayout

/** 全屏图片预览；Compose 接管外壳，PhotoView 继续提供缩放手势。 */
class PhotoDialog() : BaseComposeDialogFragment() {

    constructor(src: String, sourceOrigin: String? = null, isBook: Boolean = false) : this() {
        arguments = Bundle().apply {
            putString(ARG_SRC, src)
            putString(ARG_SOURCE_ORIGIN, sourceOrigin)
            putBoolean(ARG_IS_BOOK, isBook)
        }
    }

    override fun onStart() {
        super.onStart()
        setLayout(1f, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        val args = arguments ?: run {
            dismissAllowingStateLoss()
            return
        }
        val src = args.getString(ARG_SRC) ?: run {
            dismissAllowingStateLoss()
            return
        }
        val sourceOrigin = args.getString(ARG_SOURCE_ORIGIN)
        val isBook = args.getBoolean(ARG_IS_BOOK)
        (view as ComposeView).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NgAppTheme(updateSystemBars = false) {
                    PhotoDialogContent(
                        src = src,
                        sourceOrigin = sourceOrigin,
                        isBook = isBook,
                    )
                }
            }
        }
    }

    private companion object {
        const val ARG_SRC = "src"
        const val ARG_SOURCE_ORIGIN = "sourceOrigin"
        const val ARG_IS_BOOK = "isBook"
    }
}

@SuppressLint("CheckResult")
@Composable
private fun PhotoDialogContent(
    src: String,
    sourceOrigin: String?,
    isBook: Boolean,
) {
    AndroidView(
        factory = { context ->
            PhotoView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                // The actual dialog size is known after layout. Re-request on genuine resize,
                // not on every zoom gesture or Compose recomposition.
                addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                    val width = right - left
                    val height = bottom - top
                    if (width > 0 && height > 0 &&
                        (width != oldRight - oldLeft || height != oldBottom - oldTop)
                    ) {
                        loadPhoto(this, src, sourceOrigin, isBook, width, height)
                    }
                }
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .background(colorResource(R.color.background)),
        onRelease = { view -> Glide.with(view.context.applicationContext).clear(view) },
        update = {},
    )
}

@SuppressLint("CheckResult")
private fun loadPhoto(
    photoView: PhotoView,
    src: String,
    sourceOrigin: String?,
    isBook: Boolean,
    viewportWidth: Int,
    viewportHeight: Int,
) {
    // Never borrow a possibly recycled or low-resolution inline LRU bitmap.
    val file = if (isBook) ReadBook.book?.let { book ->
        BookHelp.getImage(book, src)
    } else null
    val request = if (file?.isFile == true && file.length() > 0) {
        ImageLoader.load(photoView.context, file)
            .error(R.drawable.image_loading_error)
            .diskCacheStrategy(DiskCacheStrategy.NONE)
    } else {
        ImageLoader.load(photoView.context, src).apply {
            sourceOrigin?.let {
                apply(RequestOptions().set(OkHttpModelLoader.sourceOriginOption, it))
            }
        }.error(if (isBook) BookCover.defaultDrawable else R.drawable.image_loading_error)
            .diskCacheStrategy(DiskCacheStrategy.DATA)
    }
    val budget = ReaderBitmapBudget.forContext(photoView.context, ReaderBitmapBudget.Use.PREVIEW)
    // Allow zoom detail within a bounded higher-resolution preview; the cached original is untouched.
    request.withReaderDecodeBudget(budget,
        (viewportWidth.toLong() * 2).coerceAtMost(budget.maxEdge.toLong()).toInt(),
        (viewportHeight.toLong() * 2).coerceAtMost(budget.maxEdge.toLong()).toInt(),
    ).into(photoView)
}
