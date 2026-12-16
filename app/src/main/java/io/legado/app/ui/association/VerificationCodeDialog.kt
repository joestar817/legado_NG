package io.legado.app.ui.association

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.viewModels
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.Target
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.databinding.DialogVerificationCodeViewBinding
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.help.source.SourceVerificationHelp
import io.legado.app.model.ImageProvider
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.components.compose.ngDeleteMessage
import io.legado.app.ui.design.components.compose.showNgConfirmationDialog
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.ui.widget.dialog.applyNgDialogWindow
import io.legado.app.ui.widget.dialog.setNgPanelContent
import io.legado.app.utils.dpToPx
import io.legado.app.utils.showDialogFragment
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 图片验证码对话框
 * 结果保存在内存中
 * val key = "${sourceOrigin ?: ""}_verificationResult"
 * CacheManager.get(key)
 */
class VerificationCodeDialog() : BaseComposeDialogFragment() {

    constructor(
        imageUrl: String,
        sourceOrigin: String? = null,
        sourceName: String? = null,
        sourceType: Int
    ) : this() {
        arguments = Bundle().apply {
            putString("imageUrl", imageUrl)
            putString("sourceOrigin", sourceOrigin)
            putString("sourceName", sourceName)
            putInt("sourceType", sourceType)
        }
    }

    val viewModel by viewModels<VerificationCodeViewModel>()

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
    }

    private var sourceOrigin: String? = null

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        val arguments = arguments ?: return
        viewModel.initData(arguments)
        sourceOrigin = arguments.getString("sourceOrigin")
        val imageUrl = arguments.getString("imageUrl") ?: return
        val form = DialogVerificationCodeViewBinding.inflate(layoutInflater)
        val input = form.verificationCode
        val image = form.verificationCodeImageView
        fun submit() {
            val sourceKey = sourceOrigin ?: return
            SourceVerificationHelp.setResult(sourceKey, input.text.toString())
            dismiss()
        }
        fun refresh() {
            input.text = null
            loadImage(imageUrl, sourceOrigin, image)
        }
        input.setOnFocusChangeListener { _, hasFocus ->
            input.hint = if (hasFocus) null else getString(R.string.verification_code)
        }
        input.setOnEditorActionListener { _, actionId, event ->
            if (
                actionId == EditorInfo.IME_ACTION_DONE ||
                event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP
            ) {
                submit()
                true
            } else {
                false
            }
        }
        image.setOnClickListener { showDialogFragment(PhotoDialog(imageUrl, sourceOrigin)) }
        (view as ComposeView).setNgPanelContent {
            NgDialogPanel(
                title = null,
                actions = listOf(
                    NgPanelAction(stringResource(R.string.refresh), ::refresh),
                    NgPanelAction(stringResource(R.string.ok), ::submit, variant = NgButtonVariant.PRIMARY),
                ),
            ) {
                SourceActionDialogHeader(
                    title = stringResource(R.string.input_verification_code),
                    sourceName = arguments.getString("sourceName"),
                    onAction = ::onSourceActionClick,
                )
                AndroidView(factory = { form.root }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
            }
        }
        loadImage(imageUrl, sourceOrigin, image)
    }

    @SuppressLint("CheckResult")
    private fun loadImage(url: String, sourceUrl: String?, image: ImageView) {
        ImageProvider.remove(url)
        ImageLoader.loadBitmap(requireContext(), url).apply {
            sourceUrl?.let {
                apply(RequestOptions().set(OkHttpModelLoader.sourceOriginOption, it))
            }
        }.error(R.drawable.image_loading_error)
            .diskCacheStrategy(DiskCacheStrategy.NONE)
            .skipMemoryCache(true)
            .override(Target.SIZE_ORIGINAL)
            .listener(object : RequestListener<Bitmap> {
                override fun onLoadFailed(
                    e: GlideException?,
                    model: Any?,
                    target: Target<Bitmap?>,
                    isFirstResource: Boolean
                ): Boolean {
                    return false
                }

                override fun onResourceReady(
                    resource: Bitmap,
                    model: Any,
                    target: Target<Bitmap?>?,
                    dataSource: DataSource,
                    isFirstResource: Boolean
                ): Boolean {
                    updateImageSize(resource, image)
                    val bitmap = resource.copy(resource.config ?: Bitmap.Config.ARGB_8888, true)
                    ImageProvider.put(url, bitmap) // 传给 PhotoDialog
                    return false
                }
            })
            .into(image)
    }

    private fun updateImageSize(bitmap: Bitmap, image: ImageView) {
        val bitmapWidth = bitmap.width.takeIf { it > 0 } ?: return
        val bitmapHeight = bitmap.height.takeIf { it > 0 } ?: return
        val maxWidth = (resources.displayMetrics.widthPixels - 80.dpToPx()).coerceAtLeast(1)
        val minHeight = 44.dpToPx()
        val maxHeight = 72.dpToPx()
        val targetHeight = bitmapHeight.coerceIn(minHeight, maxHeight)
        val scale = min(maxWidth.toFloat() / bitmapWidth, targetHeight.toFloat() / bitmapHeight)
        image.layoutParams =
            image.layoutParams.apply {
                width = (bitmapWidth * scale).roundToInt()
                height = (bitmapHeight * scale).roundToInt()
            }
    }

    private fun onSourceActionClick(itemId: Int) {
        when (itemId) {
            R.id.menu_disable_source -> disableSource()
            R.id.menu_delete_source -> confirmDeleteSource()
        }
    }

    private fun disableSource() {
        viewModel.disableSource {
            dismiss()
        }
    }

    private fun confirmDeleteSource() {
        requireContext().showNgConfirmationDialog(
            title = getString(R.string.ng_delete_source),
            message = requireContext().ngDeleteMessage(viewModel.sourceName),
            confirmText = getString(R.string.delete),
        ) { viewModel.deleteSource { dismiss() } }
    }

    override fun onDestroy() {
        SourceVerificationHelp.checkResult(sourceOrigin!!)
        super.onDestroy()
        activity?.finish()
    }

}
