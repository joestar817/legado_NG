package io.legado.app.ui.design.components.compose

import android.content.Context
import android.graphics.Canvas
import android.graphics.RenderNode
import android.os.Build
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.viewbinding.ViewBinding
import io.legado.app.base.ComposeActivityBinding
import io.legado.app.ui.design.components.view.NgBackdropSourceLayout

/**
 * 为独立窗口里的操作菜单提供前景和页面级缓存。壁纸仍由 BaseActivity 单独提供，
 * 页面里的玻璃控件不会采样包含自身的前景。
 */
class NgActionMenuHostBinding private constructor(
    val composeView: ComposeView,
) : ViewBinding {
    private val page = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        NgActionMenuPage(composeView.context).apply { addView(composeView) }
    } else {
        composeView
    }

    override fun getRoot(): View = page

    fun setContent(content: @Composable () -> Unit) {
        composeView.setContent {
            CompositionLocalProvider(
                LocalNgActionMenuHost provides rememberNgActionMenuHost(page),
                content = content,
            )
        }
    }

    companion object {
        fun inflate(inflater: LayoutInflater): NgActionMenuHostBinding =
            NgActionMenuHostBinding(ComposeActivityBinding.inflate(inflater).composeView)
    }
}

internal class NgActionMenuHost(
    val owner: View,
    val page: View,
    createMeasurer: () -> TextMeasurer,
) : View.OnAttachStateChangeListener {
    // 只在实际打开菜单时分配，缓存不保留菜单项、回调或业务对象。
    val textMeasurer by lazy(LazyThreadSafetyMode.NONE, createMeasurer)
    val icons by lazy(LazyThreadSafetyMode.NONE) { LruCache<Int, VectorPainter>(32) }

    private var foreground: NgMenuForeground? = null

    /** XML、Fragment 和 Dialog 的 Compose 宿主不额外包一层 View。 */
    fun drawForeground(canvas: Canvas) {
        val parent = owner.parent as? AbstractComposeView
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || parent == null ||
            !canvas.isHardwareAccelerated || !owner.isHardwareAccelerated ||
            !parent.canReuseMenuContent(owner)
        ) {
            releaseForeground()
            owner.draw(canvas)
            return
        }
        val layer = foreground ?: NgMenuForeground().also {
            foreground = it
            owner.addOnAttachStateChangeListener(this)
        }
        layer.draw(canvas, parent) { parent.draw(it) }
    }

    override fun onViewAttachedToWindow(v: View) = Unit

    override fun onViewDetachedFromWindow(v: View) = releaseForeground()

    fun releaseForeground() {
        val layer = foreground ?: return
        owner.removeOnAttachStateChangeListener(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) layer.release()
        foreground = null
    }
}

// 只有全尺寸、无额外装饰的单子项容器，绘制结果才与原来直接采样的内容相同。
@RequiresApi(Build.VERSION_CODES.S)
internal fun AbstractComposeView.canReuseMenuContent(owner: View): Boolean =
    childCount == 1 && getChildAt(0) === owner && width > 0 && height > 0 &&
        owner.visibility == View.VISIBLE && owner.clipBounds == null && owner.animation == null &&
        owner.left == 0 && owner.top == 0 && owner.width == width && owner.height == height &&
        owner.scrollX == 0 && owner.scrollY == 0 && owner.matrix.isIdentity && owner.alpha == 1f &&
        scrollX == 0 && scrollY == 0 && background == null && foreground == null

internal val LocalNgActionMenuHost = staticCompositionLocalOf<NgActionMenuHost?> { null }
internal val LocalNgActiveMenuHost = staticCompositionLocalOf<NgActionMenuHost?> { null }

/** 同一个窗口里的菜单共享资源。新窗口需要自己的页面来源和生命周期。 */
@Composable
internal fun rememberNgActionMenuHost(page: View? = null): NgActionMenuHost {
    val owner = LocalView.current
    val inherited = LocalNgActionMenuHost.current
    if (page == null && inherited != null && inherited.owner === owner) return inherited
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val resolver = LocalFontFamilyResolver.current
    val host = remember(owner, page, density, direction, resolver, LocalConfiguration.current) {
        NgActionMenuHost(owner, page ?: owner) {
            TextMeasurer(resolver, density, direction, cacheSize = 48)
        }
    }
    DisposableEffect(host) { onDispose(host::releaseForeground) }
    return host
}

@Composable
internal fun currentNgActionMenuHost(): NgActionMenuHost? {
    val host = LocalNgActionMenuHost.current ?: return null
    // 弹窗或子窗口可继承 CompositionLocal，但必须采样各自的宿主。
    return host.takeIf { it.owner === LocalView.current }
}

/** 仅排版和静态矢量图标可在相同资源环境的弹层内复用。背景仍严格按 View 区分。 */
@Composable
internal fun ngActionMenuTextMeasurer(): TextMeasurer {
    val host = LocalNgActiveMenuHost.current ?: LocalNgActionMenuHost.current
    return if (host != null && (host.owner === LocalView.current || host.owner.context === LocalContext.current)) {
        host.textMeasurer
    } else {
        rememberTextMeasurer()
    }
}

/** Popup 每次都有新的资源缓存。仅复用本页同一主题下的静态矢量图标，颜色仍由 Icon 决定。 */
@Composable
internal fun ngActionMenuPainter(@DrawableRes id: Int): Painter {
    val host = LocalNgActiveMenuHost.current ?: LocalNgActionMenuHost.current
    if (host == null || host.owner.context !== LocalContext.current) return painterResource(id)
    host.icons.get(id)?.let { return it }
    val painter = painterResource(id)
    if (painter is VectorPainter) SideEffect { host.icons.put(id, painter) }
    return painter
}

/**
 * 唯一子项是贯穿页面生命周期的全屏 ComposeView。只录制对其硬件绘制节点的引用，
 * 子节点随原窗口正常绘制而更新。不要在每次采样时遍历子树，滚动中这会提前触发
 * Compose 的测量和布局。页面内容和菜单坐标的变化仍由玻璃渲染器跟踪。
 */
@RequiresApi(Build.VERSION_CODES.S)
private class NgActionMenuPage(context: Context) : NgBackdropSourceLayout(context) {
    private val contentLayer = NgMenuForeground()

    override fun drawForBackdrop(canvas: Canvas) {
        if (!canvas.isHardwareAccelerated || !isHardwareAccelerated || width <= 0 || height <= 0) {
            super.drawForBackdrop(canvas)
            return
        }
        contentLayer.draw(canvas, this) { super.dispatchDraw(it) }
    }

    override fun onDetachedFromWindow() {
        contentLayer.release()
        super.onDetachedFromWindow()
    }
}

/** 缓存硬件子节点引用，不保存页面像素。尺寸变化或节点失效时重新录制。 */
@RequiresApi(Build.VERSION_CODES.S)
internal class NgMenuForeground {
    private var node: RenderNode? = null
    private var recordedParent: View? = null

    inline fun draw(canvas: Canvas, parent: View, record: (Canvas) -> Unit) {
        val layer = node ?: RenderNode("NgActionMenuPage").also { node = it }
        if (layer.setPosition(0, 0, parent.width, parent.height) ||
            recordedParent !== parent || !layer.hasDisplayList()
        ) {
            val recording = layer.beginRecording(parent.width, parent.height)
            try {
                record(recording)
                recordedParent = parent
            } finally {
                layer.endRecording()
            }
        }
        canvas.drawRenderNode(layer)
    }

    fun release() {
        node?.discardDisplayList()
        node = null
        recordedParent = null
    }
}
