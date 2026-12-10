package io.legado.app.ui.book.character

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bumptech.glide.Glide
import io.legado.app.R
import io.legado.app.ui.config.NgThemeSheetActionButton
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NgFormActionButton
import io.legado.app.ui.design.components.compose.NgLongDrawerHeader
import io.legado.app.ui.design.components.compose.NgLongDrawerHeaderVariant
import io.legado.app.ui.design.theme.NgTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

private const val AVATAR_SOURCE_EDGE = 2048
private const val AVATAR_OUTPUT_EDGE = 512
private const val AVATAR_FRAME_FRACTION = 0.74f

private val avatarCropSaver = listSaver<BookCharacterAvatarCrop, Float>(
    save = { listOf(it.zoom, it.center.x, it.center.y) },
    restore = { BookCharacterAvatarCrop(it[0], Offset(it[1], it[2])) },
)

@Composable
internal fun BookCharacterAvatarCropScreen(
    portrait: CharacterPortrait,
    onBack: () -> Unit,
    onCropped: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loaded by produceState<Result<Bitmap>?>(null, portrait.uri) {
        value = try {
            Result.success(runInterruptible(IO) { loadAvatarSource(context, portrait.uri) })
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    val bitmap = loaded?.getOrNull()
    val crop = bitmap?.let { source ->
        rememberSaveable(portrait.uri, stateSaver = avatarCropSaver) {
            mutableStateOf(BookCharacterAvatarCrop.initial(source.avatarImageSize()))
        }
    }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val goBack = { if (!saving) onBack() }
    BackHandler(onBack = goBack)

    fun save() {
        val source = bitmap ?: return
        if (saving) return
        val bounds = crop?.value?.bounds(source.avatarImageSize()) ?: return
        saving = true
        saveFailed = false
        scope.launch {
            var draft: BookCharacterPortraitCandidate? = null
            try {
                withContext(IO) { draft = stageAvatarCrop(context, source, bounds) }
                onCropped(checkNotNull(draft).uri)
                draft = null
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                saveFailed = true
            } finally {
                draft?.file?.delete()
                saving = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        NgLongDrawerHeader(
            title = stringResource(R.string.character_avatar_crop),
            centerTitle = true,
            variant = NgLongDrawerHeaderVariant.ROUND_ACTIONS,
            navigationContent = {
                NgThemeSheetActionButton(goBack, stringResource(R.string.back), enabled = !saving) {
                    Icon(
                        painterResource(R.drawable.ic_chevron_left_20),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = Color(NgTheme.colors.onSurface),
                    )
                }
            },
        )
        val screenHeight = LocalConfiguration.current.screenHeightDp.dp
        val previewSize = minOf(screenHeight * 0.52f, (screenHeight - 164.dp).coerceAtLeast(80.dp), 420.dp)
        val previewModifier = Modifier.widthIn(max = previewSize).fillMaxWidth().aspectRatio(1f)
        if (bitmap != null && crop != null) {
            AvatarCropPreview(bitmap, crop, enabled = !saving, modifier = previewModifier)
        } else {
            Box(previewModifier, contentAlignment = Alignment.Center) {
                if (loaded == null) {
                    CircularProgressIndicator(color = Color(NgTheme.colors.primary))
                } else {
                    Text(
                        stringResource(R.string.character_avatar_load_failed),
                        color = Color(NgTheme.colors.error),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        if (bitmap != null) {
            Text(
                text = stringResource(if (saveFailed) R.string.ai_image_save_failed else R.string.character_avatar_crop_hint),
                color = Color(if (saveFailed) NgTheme.colors.error else NgTheme.colors.onSurfaceVariant),
                fontSize = 13.sp,
            )
        }
        NgFormActionButton(
            text = stringResource(R.string.confirm),
            onClick = ::save,
            modifier = Modifier.fillMaxWidth(),
            enabled = bitmap != null && !saving,
            variant = NgButtonVariant.PRIMARY,
        )
    }
}

@Composable
private fun AvatarCropPreview(
    bitmap: Bitmap,
    crop: MutableState<BookCharacterAvatarCrop>,
    enabled: Boolean,
    modifier: Modifier,
) {
    val imageSize = remember(bitmap) { bitmap.avatarImageSize() }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val hint = stringResource(R.string.character_avatar_crop_hint)
    Canvas(
        modifier.clip(RoundedCornerShape(12.dp))
            .background(Color.Black)
            .semantics { contentDescription = hint }
            .pointerInput(image, crop, enabled) {
                if (enabled) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val diameter = minOf(size.width, size.height) * AVATAR_FRAME_FRACTION
                        val center = Offset(size.width / 2f, size.height / 2f)
                        crop.value = crop.value.transform(imageSize, diameter, centroid - center, pan, zoom)
                    }
                }
            },
    ) {
        val diameter = size.minDimension * AVATAR_FRAME_FRACTION
        val radius = diameter / 2f
        val source = crop.value.bounds(imageSize)
        val scale = diameter / source.width
        val translation = center - source.center * scale
        withTransform({
            translate(translation.x, translation.y)
            scale(scale, scale, pivot = Offset.Zero)
        }) {
            drawImage(image, dstSize = IntSize(image.width, image.height))
        }
        val shade = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size))
            addOval(Rect(center, radius))
        }
        drawPath(shade, Color.Black.copy(alpha = 0.60f))
        drawCircle(Color.White, radius, style = Stroke(2.dp.toPx()))
    }
}

private fun Bitmap.avatarImageSize() = Size(width.toFloat(), height.toFloat())

private fun loadAvatarSource(context: Context, uri: String): Bitmap {
    val requests = Glide.with(context.applicationContext)
    val target = requests.asBitmap()
        .load(checkNotNull(BookCharacterPortraits.localUri(uri)))
        .disallowHardwareConfig()
        .fitCenter()
        .submit(AVATAR_SOURCE_EDGE, AVATAR_SOURCE_EDGE)
    try {
        return checkNotNull(target.get().copy(Bitmap.Config.ARGB_8888, false))
    } finally {
        requests.clear(target)
    }
}

private fun stageAvatarCrop(context: Context, source: Bitmap, bounds: Rect): BookCharacterPortraitCandidate {
    val edge = bounds.width.roundToInt().coerceIn(1, AVATAR_OUTPUT_EDGE)
    val cropped = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
    try {
        val scale = edge / bounds.width
        AndroidCanvas(cropped).apply {
            scale(scale, scale)
            translate(-bounds.left, -bounds.top)
            drawBitmap(
                source,
                null,
                RectF(0f, 0f, source.width.toFloat(), source.height.toFloat()),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
        }
        val bytes = ByteArrayOutputStream()
        check(cropped.compress(Bitmap.CompressFormat.PNG, 100, bytes))
        return BookCharacterPortraitDraftFiles.stage(context, bytes.toByteArray())
    } finally {
        cropped.recycle()
    }
}
