package io.legado.app.help.glide

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bumptech.glide.Glide
import com.bumptech.glide.load.Transformation
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.bitmap.BitmapResource
import com.bumptech.glide.load.resource.gif.GifDrawable
import io.legado.app.ui.book.manga.entities.EpaperTransformation
import io.legado.app.ui.book.manga.entities.GrayscaleTransformation
import io.legado.app.utils.ReaderBitmapBudget
import io.legado.app.utils.SvgUtils
import io.legado.app.utils.decodeReaderRaster
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import splitties.init.injectAsAppCtx
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlin.math.abs

class ReaderBitmapBudgetTest {
    @Test fun normalMangaFitsActualScreenAndDoesNotUpscaleSmallPictures() {
        val budget = ReaderBitmapBudget.forMemoryClass(384, false, ReaderBitmapBudget.Use.MANGA)
        val target = budget.fit(5366,7180,1116,budget.maxEdge)
        assertTrue(target.width in 1115..1116)
        assertTrue(target.height in 1492..1494)
        assertTrue(budget.allows(target.width, target.height))
        assertEquals(ReaderBitmapBudget.Size(48, 60),budget.fit(48,60,1116,2000))
    }

    @Test fun tallWideAndHugeDimensionsStayBoundedEvenOnLowRam() {
        val budget = ReaderBitmapBudget.forMemoryClass(128,true,ReaderBitmapBudget.Use.MANGA)
        for ((w,h) in listOf(1080 to 40000, 40000 to 1080, 50000 to 50000, 1 to Int.MAX_VALUE, Int.MAX_VALUE to 1)) {
            val size = budget.fit(w,h,1116,Int.MAX_VALUE)
            assertTrue("size=$size",budget.allows(size.width,size.height))
            val sample=budget.inSampleSize(w,h,1116,0)
            assertTrue(sample > 0 && (sample and (sample - 1)) == 0)
            val sw=((w.toLong()+sample-1)/sample).toInt()
            val sh=((h.toLong()+sample-1)/sample).toInt()
            assertTrue("sample=$sample $sw x $sh",budget.allows(sw,sh))
        }
    }

    @Test fun budgetAllowsHigherResolutionPreviewButLimitsExpensiveColorConversions() {
        val manga=ReaderBitmapBudget.forMemoryClass(384,false,ReaderBitmapBudget.Use.MANGA)
        val preview=ReaderBitmapBudget.forMemoryClass(384,false,ReaderBitmapBudget.Use.PREVIEW)
        val filtered=ReaderBitmapBudget.forMemoryClass(384,false,ReaderBitmapBudget.Use.FILTERED_MANGA)
        assertTrue(preview.maxPixels > manga.maxPixels)
        assertTrue(filtered.maxPixels < manga.maxPixels)
        val previewSize=preview.fit(5366,7180,2232,4960)
        assertTrue(previewSize.width > 1116)
        assertTrue(preview.allows(previewSize.width,previewSize.height))
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class ReaderImageDecodeTest {
    private val app get()=RuntimeEnvironment.getApplication()

    /** Generate an actual image of the reported dimensions without allocating a full source Bitmap. */
    private fun png(name: String, width: Int, height: Int): File {
        val file=File(app.cacheDir,name)
        val payload=ByteArrayOutputStream()
        DeflaterOutputStream(payload).use { compressed ->
            val row=ByteArray(width*3+1)
            for(y in 0 until height) {
                java.util.Arrays.fill(row,1,row.size,(y%255).toByte())
                compressed.write(row)
            }
        }
        DataOutputStream(file.outputStream()).use { out ->
            out.write(byteArrayOf(0x89.toByte(),0x50,0x4e,0x47,0x0d,0x0a,0x1a,0x0a))
            fun chunk(name:String, data:ByteArray) {
                val type=name.toByteArray(Charsets.US_ASCII)
                out.writeInt(data.size)
                out.write(type)
                out.write(data)
                out.writeInt(CRC32().apply { update(type);update(data) }.value.toInt())
            }
            val header=ByteArrayOutputStream()
            DataOutputStream(header).use { data ->
                data.writeInt(width);data.writeInt(height);data.write(byteArrayOf(8,2,0,0,0))
            }
            chunk("IHDR",header.toByteArray())
            chunk("IDAT",payload.toByteArray())
            chunk("IEND",byteArrayOf())
        }
        return file
    }

    private data class Result(val w:Int,val h:Int,val bytes:Int)
    private fun loadRaster(file: File,budget: ReaderBitmapBudget,width:Int,height:Int,style: Transformation<Bitmap>?=null): Result {
        val executor=Executors.newSingleThreadExecutor()
        return try {
            executor.submit<Result> {
                val manager=Glide.with(app.applicationContext)
                val target=manager.load(file).skipMemoryCache(true).diskCacheStrategy(DiskCacheStrategy.NONE)
                    .withReaderDecodeBudget(budget,width,height,style).submit()
                try {
                    val drawable=target.get(20,TimeUnit.SECONDS) as BitmapDrawable
                    val bitmap=drawable.bitmap
                    Result(bitmap.width,bitmap.height,bitmap.byteCount)
                } finally { manager.clear(target) }
            }.get(30,TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
            Glide.get(app).clearMemory()
        }
    }

    @Test fun actualReportedSizesUseSafeMangaAndZoomPreviewDecodeWithoutChangingOriginal() {
        app.injectAsAppCtx()
        val manga=ReaderBitmapBudget.forMemoryClass(384,false,ReaderBitmapBudget.Use.MANGA)
        val preview=ReaderBitmapBudget.forMemoryClass(384,false,ReaderBitmapBudget.Use.PREVIEW)
        val filtered=ReaderBitmapBudget.forMemoryClass(384,false,ReaderBitmapBudget.Use.FILTERED_MANGA)
        for((w,h) in listOf(5366 to 7180,3000 to 4000)) {
            val file=png("issue147-$w.png",w,h)
            val bytes=file.readBytes()
            val normal=loadRaster(file,manga,1116,manga.maxEdge)
            val photo=loadRaster(file,preview,2232,4960)
            val gray=loadRaster(file,filtered,1116,filtered.maxEdge,GrayscaleTransformation())
            val ink=loadRaster(file,filtered,1116,filtered.maxEdge,EpaperTransformation())
            for((label,result,budget) in listOf(Triple("manga",normal,manga),Triple("preview",photo,preview),
                Triple("gray",gray,filtered),Triple("ink",ink,filtered))) {
                println("$w x $h $label -> ${result.w}x${result.h} ${result.bytes} bytes")
                assertTrue(budget.allows(result.w,result.h))
                assertTrue(result.bytes <= budget.maxPixels*4)
                assertTrue(abs(result.w.toDouble()/result.h-w.toDouble()/h)<0.002)
            }
            assertTrue(normal.w in 1115..1116)
            assertTrue(photo.w>normal.w)
            assertEquals(normal.w,gray.w)
            assertEquals(normal.h,gray.h)
            assertEquals(gray.w,ink.w)
            assertEquals(gray.h,ink.h)
            assertArrayEquals(bytes,file.readBytes())
        }
    }

    @Test fun extremeStripAndInlineRasterAndSvgRemainWithinBudget() {
        app.injectAsAppCtx()
        val budget=ReaderBitmapBudget.forMemoryClass(128,true,ReaderBitmapBudget.Use.INLINE)
        val file=png("issue147-strip.png",1080,24000)
        val image=loadRaster(file,budget,1116,budget.maxEdge)
        assertTrue(budget.allows(image.w,image.h))
        assertTrue(abs(image.w.toDouble()/image.h-1080.0/24000)<0.002)
        val bitmap=checkNotNull(decodeReaderRaster(file,1116,null,budget))
        try {
            assertTrue(budget.allows(bitmap.width,bitmap.height))
            assertTrue(bitmap.byteCount <= budget.maxPixels*4)
        } finally { bitmap.recycle() }
        val svg=File(app.cacheDir,"issue147-strip.svg").apply {
            writeText("""<svg xmlns="http://www.w3.org/2000/svg" width="1080" height="24000" viewBox="0 0 1080 24000"><rect width="1080" height="24000" fill="red"/></svg>""")
        }
        val rendered=checkNotNull(SvgUtils.createReaderBitmap(svg.path,1116,null,budget))
        try {
            assertTrue(budget.allows(rendered.width,rendered.height))
            assertTrue(abs(rendered.width.toDouble()/rendered.height-1080.0/24000)<0.002)
        } finally { rendered.recycle() }
    }

    @Test fun colorTransformsRetainDecodedGeometryAndBottomRightPixel() {
        app.injectAsAppCtx()
        val pool=Glide.get(app).bitmapPool
        for (transform in listOf(GrayscaleTransformation(),EpaperTransformation())) {
            val source=Bitmap.createBitmap(100,200,Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.BLACK)
                setPixel(99,199,Color.WHITE)
            }
            val resource=checkNotNull(BitmapResource.obtain(source,pool))
            val output=transform.transform(app,resource,50,200).get()
            try {
                assertEquals(100,output.width)
                assertEquals(200,output.height)
                assertEquals(Color.WHITE,output.getPixel(99,199))
            } finally { output.recycle();source.recycle() }
        }
    }

    @Test fun safeRequestStillDisplaysSmallAnimatedGifAtOriginalSize() {
        app.injectAsAppCtx()
        val file=File(app.cacheDir,"issue147-animation.gif")
        file.writeBytes(Base64.getDecoder().decode("R0lGODlhIAAYAIEAAP8AAAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQAFAAAACwAAAAAIAAYAAAILwABCBxIsKDBgwgTKlzIsKHDhxAjSpxIsaLFixgzatzIsaPHjyBDihxJsqTJjQEBACH5BAEUAAEALAAAAAAgABgAgQAA/wAAAAAAAAAAAAgvAAEIHEiwoMGDCBMqXMiwocOHECNKnEixosWLGDNq3Mixo8ePIEOKHEmypMmNAQEAOw=="))
        val budget=ReaderBitmapBudget.forMemoryClass(384,false,ReaderBitmapBudget.Use.MANGA)
        val executor=Executors.newSingleThreadExecutor()
        try {
            val result=executor.submit<Triple<Int,Int,Int>> {
                val manager=Glide.with(app.applicationContext)
                val request=manager.load(file).skipMemoryCache(true).diskCacheStrategy(DiskCacheStrategy.NONE)
                    .withReaderDecodeBudget(budget,1116,budget.maxEdge).submit()
                try {
                    val gif=request.get(20,TimeUnit.SECONDS) as GifDrawable
                    Triple(gif.intrinsicWidth,gif.intrinsicHeight,gif.frameCount)
                } finally { manager.clear(request) }
            }.get(30,TimeUnit.SECONDS)
            assertEquals(Triple(32,24,2),result)
        } finally {executor.shutdownNow();Glide.get(app).clearMemory()}
    }
}
