package io.legado.app.help.glide

import android.graphics.drawable.BitmapDrawable
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bumptech.glide.Glide
import io.legado.app.model.BookCover
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.ui.widget.image.PhotoView
import io.legado.app.utils.ReaderBitmapBudget
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class ReaderImageDecodeDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** Generate the reporter's file dimensions without decoding a huge source Bitmap on device. */
    private fun createPng(width: Int, height: Int): File {
        val file = File.createTempFile("issue147-", ".png", context.cacheDir)
        val payload = ByteArrayOutputStream()
        DeflaterOutputStream(payload).use { compressed ->
            val row = ByteArray(width * 3 + 1)
            for (y in 0 until height) {
                java.util.Arrays.fill(row, 1, row.size, (y % 255).toByte())
                compressed.write(row)
            }
        }
        DataOutputStream(file.outputStream()).use { out ->
            out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
            fun chunk(name: String, data: ByteArray) {
                val type = name.toByteArray(Charsets.US_ASCII)
                out.writeInt(data.size); out.write(type); out.write(data)
                out.writeInt(CRC32().apply { update(type); update(data) }.value.toInt())
            }
            val header = ByteArrayOutputStream()
            DataOutputStream(header).use {
                it.writeInt(width); it.writeInt(height); it.write(byteArrayOf(8, 2, 0, 0, 0))
            }
            chunk("IHDR", header.toByteArray())
            chunk("IDAT", payload.toByteArray())
            chunk("IEND", byteArrayOf())
        }
        return file
    }

    @Test fun actualMangaRequestDecodesBothReportedSizesWithoutChangingOriginal() {
        val manager = Glide.with(context.applicationContext)
        val budget = ReaderBitmapBudget.forContext(context, ReaderBitmapBudget.Use.MANGA)
        for ((w,h) in listOf(5366 to 7180, 3000 to 4000)) {
            val file = createPng(w,h)
            val original = file.readBytes()
            val target = BookCover.loadManga(context,file.absolutePath,
                bookUrl = "issue147-local-regression",
                viewportWidth = 1116).submit()
            try {
                val drawable = target.get(20,TimeUnit.SECONDS) as BitmapDrawable
                val bitmap = drawable.bitmap
                assertTrue(budget.allows(bitmap.width, bitmap.height))
                assertTrue(bitmap.byteCount.toLong() <= budget.maxPixels*4)
                assertTrue(bitmap.width <= 1116)
                assertTrue(abs(bitmap.width.toDouble()/bitmap.height - w.toDouble()/h) < 0.002)
                assertArrayEquals(original,file.readBytes())
                android.util.Log.i("Issue147Device", "manga $w x $h -> ${bitmap.width}x${bitmap.height} bytes=${bitmap.byteCount}")
            } finally {
                manager.clear(target)
                file.delete()
            }
        }
    }

    private fun photoView(view: View?): PhotoView? {
        if (view is PhotoView) return view
        if (view is ViewGroup) for(i in 0 until view.childCount) {
            photoView(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    @Test fun actualPhotoDialogShowsBoundedHighResolutionImage() {
        val file = createPng(5366,7180)
        val original = file.readBytes()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // The home screen has continuous animations; do not wait for global UI idleness.
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var activity: MainActivity? = null
        val launchDeadline = System.nanoTime() + 15_000_000_000L
        while (activity == null && System.nanoTime() < launchDeadline) {
            instrumentation.runOnMainSync {
                activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().firstOrNull()
            }
            if (activity == null) Thread.sleep(80)
        }
        var dialog: PhotoDialog? = null
        try {
            val host = checkNotNull(activity)
            instrumentation.runOnMainSync {
                dialog = PhotoDialog(file.absolutePath)
                dialog!!.showNow(host.supportFragmentManager,"issue147-photo-regression")
            }
            android.util.Log.i("Issue147Device", "PhotoDialog shown")
            var measured: Triple<Int,Int,Int>? = null
            val deadline = System.nanoTime() + 20_000_000_000L
            while (measured == null && System.nanoTime() < deadline) {
                instrumentation.runOnMainSync {
                    val view = photoView(dialog?.dialog?.window?.decorView)
                    val bitmap = (view?.drawable as? BitmapDrawable)?.bitmap
                    if (view?.isShown == true && bitmap != null && bitmap.width > 300) {
                        measured = Triple(bitmap.width,bitmap.height,bitmap.byteCount)
                    }
                }
                if (measured == null) Thread.sleep(80)
            }
            val (w,h,bytes) = checkNotNull(measured)
            val budget=ReaderBitmapBudget.forContext(context,ReaderBitmapBudget.Use.PREVIEW)
            assertTrue(budget.allows(w,h))
            assertTrue(bytes.toLong()<=budget.maxPixels*4)
            assertTrue(abs(w.toDouble()/h - 5366.0/7180)<0.002)
            assertArrayEquals(original,file.readBytes())
            android.util.Log.i("Issue147Device", "actual PhotoDialog 5366x7180 -> ${w}x${h} bytes=$bytes")
        } finally {
            instrumentation.runOnMainSync { dialog?.dismissAllowingStateLoss() }
            file.delete()
        }
    }
}
