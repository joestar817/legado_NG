package io.legado.features.translation

import io.legado.features.api.host.ImageMemoryBudget
import io.legado.features.api.manga.*
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.text.LineBreaker
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.annotation.RequiresApi
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import androidx.core.graphics.get
import kotlin.time.Duration.Companion.milliseconds
internal class TranslationPipeline(
    private val host: TranslationPlatform,
    private val settings: TranslationSettings,
    private val publicTranslator: MangaPublicTranslator,
    private val aiTextStages: MangaTranslationQueue,
    private val publish: suspend (File, File) -> Unit,
) {
    private val ALGORITHM_VERSION = "ng-manga-translation-v2"
    private val TEXT_CACHE_VERSION = "ng-manga-text-cache-v1"
    private val RENDER_VERSION = "bubble-mask-v9"
    private val AI_TIMEOUT_MS = 60_000L
    private val ai = host.ai
    private val aiIdentity = ai?.identity.orEmpty()
    private val aiUnavailableUntil = ConcurrentHashMap<String, Long>()
    private val imageVersions = object {
        fun getBoolean(key: String, default: Boolean) = host.config.get("manga-translation-cache", key)?.toBooleanStrictOrNull() ?: default
    }
    private fun recordPageState(identity: String, cacheKey: String, file: File) {
        host.config.put("manga-translation-cache", "partial:$identity", MangaTranslationPageCache.isPartial(file).toString())
        host.config.put("manga-translation-cache", "partial-cache:$cacheKey", MangaTranslationPageCache.isPartial(file).toString())
    }
    data class Page(val original: File, val directory: File, val cacheKey: String, val identity: String) {
        val trace: String get() = identity.take(12)
    }

    private fun result(file: File, noText: Boolean) = TranslationPageResult(file, when {
        noText -> TranslationPageStatus.NO_TEXT
        MangaTranslationPageCache.isPartial(file) -> TranslationPageStatus.PARTIAL
        else -> TranslationPageStatus.COMPLETE
    })

    private fun digest(value: String) = sha256(value)
    fun prepare(request: TranslationRequest, original: File): Page {
        val identity = taskKey(request)
        val trace = identity.take(12)
        log(trace, "IMAGE_SNAPSHOT_READY")
        log(trace, "IMAGE_LOAD_OK bytes=${original.length()}")
        val sourceDigest = sha256(original)
        val cacheKey = sha256(
            listOf(
                ALGORITHM_VERSION,
                RENDER_VERSION,
                request.image.bookId,
                request.chapterId,
                request.pageIndex,
                request.image.source,
                request.image.configurationFingerprint,
                settings.providers,
                settings.maxPixels,
                sourceDigest,
                settings.sourceLanguage,
                settings.recognitionEngine,
                settings.targetLanguage,
                settings.textEngine,
                aiIdentity
            ).joinToString("|")
        )
        val directory = File(host.filesDirectory, "manga-translation/pages")
        return Page(original, directory, cacheKey, identity)
    }

    fun cached(page: Page, force: Boolean): TranslationPageResult? {
        val (_, directory, cacheKey, identity) = page
        val preferPartial = imageVersions.getBoolean("partial-cache:$cacheKey", false)
        return MangaTranslationPageCache.find(directory, cacheKey, force, preferPartial)?.takeIf { cached ->
            val check = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(cached.absolutePath, check)
            check.outWidth > 0 && check.outHeight > 0 && check.outWidth.toLong() * check.outHeight <= settings.maxPixels
        }?.let { cached ->
            recordPageState(identity, cacheKey, cached)
            log(page.trace, "PAGE_CACHE_HIT")
            result(cached, imageVersions.getBoolean("noText:$cacheKey", false))
        }
    }

    suspend fun translate(page: Page, key: String, imageStages: MangaTranslationQueue,
        inputMs: Long, queueMs: Long): TranslationPageResult {
        val (original, directory, cacheKey, identity) = page
        val trace = page.trace
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "译图缓存目录不可用" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(original.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "原图无法解码" }
        fun pixelCount(sample: Int) = ((bounds.outWidth.toLong() + sample - 1) / sample) *
            ((bounds.outHeight.toLong() + sample - 1) / sample)
        var sample = 1
        while (pixelCount(sample) > settings.maxPixels) {
            check(sample <= Int.MAX_VALUE / 2) { "原图尺寸过大" }
            sample *= 2
        }

        val ocrQueued = SystemClock.elapsedRealtime()
        var ocrStarted = ocrQueued
        val regions = imageStages.withPermit(key, foreground = false) {
            ocrStarted = SystemClock.elapsedRealtime()
            withBitmap(original, sample, pixelCount(sample)) { bitmap -> recognizeRegions(original, bitmap, trace) }
        }
        val ocrMs = SystemClock.elapsedRealtime() - ocrStarted
        val noText = regions.isEmpty()
        val textStarted = SystemClock.elapsedRealtime()
        val translations = if (noText) emptyMap() else translateText(regions, trace, key)
        val textMs = SystemClock.elapsedRealtime() - textStarted

        val temporary = File.createTempFile(".$cacheKey-", ".tmp", directory)
        try {
            val renderQueued = SystemClock.elapsedRealtime()
            var renderStarted = renderQueued
            var encodeMs = 0L
            val complete = imageStages.withPermit(key, foreground = false) {
                renderStarted = SystemClock.elapsedRealtime()
                withBitmap(original, sample, pixelCount(sample)) { bitmap ->
                    val composition = if (noText) null else compose(bitmap, regions, translations, trace)
                    try {
                        val state = composition?.let {
                            MangaTranslationPageCache.state(regions.mapTo(mutableSetOf()) { it.id }, translations, it.completedIds)
                        }
                        if (state != null) {
                            log(trace, "COMPOSE_DONE missing=${state.missingIds} unrendered=${state.unrenderedIds} retained=${state.retainedIds}")
                        }
                        val encodeStarted = SystemClock.elapsedRealtime()
                        writeBitmap(composition?.bitmap ?: bitmap, temporary)
                        encodeMs = SystemClock.elapsedRealtime() - encodeStarted
                        state?.complete ?: true
                    } finally {
                        composition?.bitmap?.recycle()
                    }
                }
            }
            val renderMs = SystemClock.elapsedRealtime() - renderStarted - encodeMs
            val target = MangaTranslationPageCache.target(directory, cacheKey, complete)
            val publishStarted = SystemClock.elapsedRealtime()
            currentCoroutineContext().ensureActive()
            publish(temporary, target)
            recordPageState(identity, cacheKey, target)
            host.config.put("manga-translation-cache", "noText:$cacheKey", noText.toString())
            val publishMs = SystemClock.elapsedRealtime() - publishStarted
            host.log.log("manga-translation", "[$trace] PAGE_TIMING inputMs=$inputMs queueMs=$queueMs " +
                "ocrWaitMs=${ocrStarted - ocrQueued} ocrMs=$ocrMs textMs=$textMs " +
                "renderWaitMs=${renderStarted - renderQueued} renderMs=$renderMs encodeMs=$encodeMs " +
                "publishMs=$publishMs blocks=${regions.size} complete=$complete", null)
            return result(target, noText)
        } finally {
            temporary.delete()
        }
    }

    private suspend fun <T> withBitmap(original: File, sample: Int, pixels: Long, action: suspend (Bitmap) -> T): T {
        val memory = ImageMemoryBudget.process.acquire(pixels * 12 + 12_000_000L)
        try {
            currentCoroutineContext().ensureActive()
            val bitmap = BitmapFactory.decodeFile(original.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: error("原图无法解码")
            try {
                return action(bitmap)
            } finally {
                bitmap.recycle()
            }
        } finally {
            memory.close()
        }
    }

    private fun writeBitmap(bitmap: Bitmap, file: File) {
        FileOutputStream(file).use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) { "译图写入失败" }
            stream.fd.sync()
        }
    }

    private suspend fun recognizeRegions(original: File, bitmap: Bitmap, trace: String): List<MangaTextRegion> {
        val recognized = try {
            recognize(host.context, original, bitmap, trace)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            log(trace, "OCR_FAILED", error)
            throw error
        }
        val regions = MangaTextEraser.mergeDuplicates(recognized.map { region ->
            MangaTextEraser.Box(region.bounds.left, region.bounds.top, region.bounds.right, region.bounds.bottom)
        }).mapIndexed { index, group ->
            recognized[group.index].copy(id = "r$index", bounds = Rect(
                group.bounds.left, group.bounds.top, group.bounds.right, group.bounds.bottom))
        }
        check(regions.size <= 512) { "单页文字区域过多" }
        return regions
    }

    private suspend fun recognize(context: Context, file: File, bitmap: Bitmap, trace: String): List<MangaTextRegion> {
        if (settings.recognitionEngine == "ai") {
            try {
                return withTimeoutOrNull(AI_TIMEOUT_MS.milliseconds) { recognizeWithAi(file, bitmap.width, bitmap.height, trace) }
                    ?: error("AI 识图超过 ${AI_TIMEOUT_MS / 1000} 秒")
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                log(trace, "OCR_AI_FALLBACK_MLKIT", error)
            }
        }
        require(settings.recognitionEngine in setOf("mlkit", "ai")) { "不支持的文字识别方式" }
        val language = when (val configured = settings.sourceLanguage.lowercase()) {
            "zh", "zh-cn", "zh-tw", "chinese" -> "auto"
            else -> configured
        }
        if (language in setOf("auto", "ja", "ja-jp", "japanese")) {
            if (language != "auto") return recognizeWithMlKit(bitmap, TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()))
            val results = mutableListOf<MangaTextRegion>()
            var succeeded = false
            val recognizers = listOf(
                "ja" to { TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()) },
                "latin" to { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
            )
            recognizers.forEach { (name, factory) ->
                try {
                    val blocks = recognizeWithMlKit(bitmap, factory())
                    results.addAll(blocks)
                    succeeded = true
                    log(trace, "OCR_PASS_OK language=$name blocks=${blocks.size}")
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    log(trace, "OCR_PASS_FAILED language=$name", error)
                }
            }
            check(succeeded) { "所有本地 OCR 识别器均失败" }
            return results.distinctBy { region ->
                "${region.text}|${region.bounds.left / 12}|${region.bounds.top / 12}"
            }.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
        }
        val recognizer = when (language) {
            "ko", "ko-kr", "korean" -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            "en", "en-us", "latin" -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            else -> error("ML Kit 不支持该源语言")
        }
        return recognizeWithMlKit(bitmap, recognizer)
    }

    private suspend fun recognizeWithMlKit(bitmap: Bitmap, recognizer: TextRecognizer): List<MangaTextRegion> {
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            // Native OCR is cooperative: keep bitmap ownership until its actual completion.
            val result = withContext(NonCancellable) { recognizer.process(image).awaitResult() }
            currentCoroutineContext().ensureActive()
            result.textBlocks.mapIndexedNotNull { index, block ->
                val box = block.boundingBox ?: return@mapIndexedNotNull null
                block.text.trim().takeIf { it.isNotBlank() }?.let { text ->
                    MangaTextRegion("r$index", text, box)
                }
            }
        } finally {
            recognizer.close()
        }
    }

    private suspend fun recognizeWithAi(file: File, width: Int, height: Int, trace: String): List<MangaTextRegion> {
        log(trace, "AI_OCR_START model=$aiIdentity timeoutMs=$AI_TIMEOUT_MS")
        val prompt = "识别漫画中的文字区域，只返回 JSON，不翻译，不解释。坐标使用整张图片的 0 到 1000 归一化像素范围，textBox 必须紧包围文字墨迹。格式：{\"regions\":[{\"id\":\"r0\",\"original\":\"原文\",\"textBox\":{\"left\":0,\"top\":0,\"right\":1000,\"bottom\":1000}}],\"noText\":false}"
        val response = checkNotNull(ai).also { check(it.supportsImages) { "宿主 AI 不支持图片识别" } }.structured(prompt, "识别漫画图片中的文字", file)
        log(trace, "AI_OCR_RESPONSE chars=${response.length} body=${preview(response, 3000)}")
        val root = JSONObject(cleanJson(response))
        if (root.optBoolean("noText", false)) return emptyList()
        val items = root.optJSONArray("regions") ?: error("AI 识图返回格式错误，缺少 regions")
        val regions = buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val text = item.optString("original").trim()
                val box = item.optJSONObject("textBox") ?: continue
                if (text.isBlank()) continue
                val left = box.optInt("left", 0).coerceIn(0, 1000) * width / 1000
                val top = box.optInt("top", 0).coerceIn(0, 1000) * height / 1000
                val right = box.optInt("right", 1000).coerceIn(left * 1000 / max(1, width), 1000) * width / 1000
                val bottom = box.optInt("bottom", 1000).coerceIn(top * 1000 / max(1, height), 1000) * height / 1000
                if (right > left && bottom > top) {
                    add(MangaTextRegion(item.optString("id").ifBlank { "r$index" }, text, Rect(left, top, right, bottom)))
                }
            }
        }
        check(regions.isNotEmpty()) { "AI 识图未返回有效文字区域" }
        return regions
    }

    private suspend fun translateText(regions: List<MangaTextRegion>, trace: String, identity: String): Map<String, String> {
        require(settings.textEngine in setOf("ai", "google", "bing", "auto", "deepl", "baidu", "libre")) { "不支持的文字翻译引擎" }
        log(trace, "TEXT_START engine=${settings.textEngine} target=${settings.targetLanguage} blocks=${regions.size}")
        val translated = MangaTranslationFallback.translate(
            blocks = regions.associate { it.id to it.text },
            primary = { missing ->
                if (settings.textEngine != "ai") emptyMap()
                else translateWithAiFallback(regions.filter { it.id in missing }, trace, identity)
            },
            fallback = { text ->
                publicTranslator.translate(
                    text,
                    settings.targetLanguage,
                    settings.textEngine,
                    identity,
                    log = { log(trace, it) },
                    config = settings.providers
                )
            },
            onFailure = { stage, error -> log(trace, "TEXT_FAILED stage=$stage", error) },
            initial = readTextCache(regions, trace),
            onTranslated = { translations -> writeTextCache(regions, translations, trace) }
        )
        val missing = regions.filter { it.id !in translated }.map { it.id }
        log(trace, "TEXT_DONE translated=${translated.size}/${regions.size} missing=$missing")
        translated.forEach { (id, text) -> log(trace, "TRANSLATION id=$id text=${preview(text)}") }
        return translated
    }

    private fun textCacheFile(text: String): File {
        val key = sha256(listOf(
            TEXT_CACHE_VERSION,
            settings.sourceLanguage,
            settings.targetLanguage,
            settings.textEngine,
            settings.providers,
            aiIdentity,
            text
        ).joinToString("|"))
        return File(host.filesDirectory, "manga-translation/text/$key.txt")
    }

    private fun readTextCache(regions: List<MangaTextRegion>, trace: String): Map<String, String> = buildMap {
        regions.forEach { region ->
            try {
                val file = textCacheFile(region.text)
                if (file.isFile) {
                    val text = file.readText()
                    if (text.isNotBlank()) put(region.id, text)
                }
            } catch (error: Exception) {
                log(trace, "BLOCK_CACHE_READ_FAILED id=${region.id}", error)
            }
        }
        log(trace, "BLOCK_CACHE_HIT blocks=$size/${regions.size}")
    }

    private suspend fun writeTextCache(regions: List<MangaTextRegion>, translations: Map<String, String>, trace: String) {
        regions.filter { it.id in translations }.forEach { region ->
            try {
                val file = textCacheFile(region.text)
                check(file.parentFile?.let { it.isDirectory || it.mkdirs() || it.isDirectory } == true) { "文字缓存目录不可用" }
                val temporary = File.createTempFile(".text-", ".tmp", file.parentFile)
                try {
                    temporary.outputStream().use { it.write(translations.getValue(region.id).toByteArray()); it.fd.sync() }
                    currentCoroutineContext().ensureActive()
                    publish(temporary, file)
                } finally { temporary.delete() }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                log(trace, "BLOCK_CACHE_WRITE_FAILED id=${region.id}", error)
            }
        }
    }

    private suspend fun translateWithAi(regions: List<MangaTextRegion>, trace: String): Map<String, String> {
        log(trace, "AI_START model=$aiIdentity timeoutMs=$AI_TIMEOUT_MS")
        val blocks = JSONArray().apply {
            regions.forEach { region ->
                put(JSONObject().apply {
                    put("id", region.id)
                    put("text", region.text)
                })
            }
        }
        val systemPrompt = "你是漫画文字翻译器。只翻译给定文字块，保留每个 id，不添加解释，不遗漏文字块。目标语言是 ${settings.targetLanguage}。只返回 JSON：{\"translations\":[{\"id\":\"r0\",\"translation\":\"译文\"}]}"
        val response = checkNotNull(ai) { "未配置 AI 提供商" }.structured(systemPrompt, JSONObject().put("blocks", blocks).toString())
        log(trace, "AI_RESPONSE chars=${response.length} body=${preview(response, 3000)}")
        val root = JSONObject(cleanJson(response))
        val items = root.optJSONArray("translations") ?: error("AI 翻译返回格式错误")
        val translated = buildMap {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val id = item.optString("id").trim()
                val text = item.optString("translation").trim()
                if (id.isNotBlank() && text.isNotBlank()) put(id, text)
            }
        }
        log(trace, "AI_PARSE_OK returned=${translated.size} missing=${regions.filter { translated[it.id].isNullOrBlank() }.map { it.id }}")
        return translated
    }

    private suspend fun translateWithAiFallback(regions: List<MangaTextRegion>, trace: String, key: String): Map<String, String> =
        aiTextStages.withPermit(key, foreground = false) {
            val identity = listOf(aiIdentity, aiIdentity,
                aiIdentity).joinToString("|")
            val remaining = (aiUnavailableUntil[identity] ?: 0L) - SystemClock.elapsedRealtime()
            if (remaining > 0) {
                log(trace, "AI_SKIP")
                return@withPermit emptyMap()
            }
            try {
                val translated = withTimeoutOrNull(AI_TIMEOUT_MS.milliseconds) { translateWithAi(regions, trace) }
                    ?: error("AI 翻译超过 ${AI_TIMEOUT_MS / 1000} 秒，切换保底翻译")
                check(translated.isNotEmpty()) { "AI 未返回有效译文，切换保底翻译" }
                aiUnavailableUntil.remove(identity)
                translated
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                aiUnavailableUntil[identity] = SystemClock.elapsedRealtime() + 60_000L
                log(trace, "AI_COOLDOWN")
                throw error
            }
        }

    private fun compose(
        source: Bitmap,
        regions: List<MangaTextRegion>,
        translations: Map<String, String>,
        trace: String
    ): MangaComposition {
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        try {
        val canvas = Canvas(output)
        val candidates = regions.mapNotNull { region ->
            val translation = translations[region.id]?.takeIf { it.isNotBlank() } ?: run {
                log(trace, "COMPOSE_KEEP_ORIGINAL id=${region.id}")
                return@mapNotNull null
            }
            val bounds = Rect(
                region.bounds.left.coerceIn(0, output.width),
                region.bounds.top.coerceIn(0, output.height),
                region.bounds.right.coerceIn(0, output.width),
                region.bounds.bottom.coerceIn(0, output.height)
            )
            if (bounds.width() < 2 || bounds.height() < 2) return@mapNotNull null
            MangaTextReplacement(region.id, translation, bounds)
        }
        val detectedBubbles = candidates.associate { it.id to findBubble(source, it.bounds) }
        val bubbles = detectedBubbles.values.filterNotNull().distinct()
        val groups = candidates.groupBy { replacement ->
            val bubble = detectedBubbles[replacement.id] ?: bubbles.filter { it.contains(replacement.bounds) }
                .minByOrNull { it.width().toLong() * it.height() }
            if (bubble == null) null to replacement.id else bubble to null
        }
        val placements = mutableListOf<MangaPreparedText>()
        fun place(replacements: List<MangaTextReplacement>, bubble: Rect?): Boolean {
            val ids = replacements.mapTo(mutableSetOf()) { it.id }
            val occupied = buildList {
                regions.forEach { if (it.id !in ids) add(it.bounds) }
                placements.forEach { add(it.textLayout.occupiedBounds()) }
            }
            val erasure = prepareErasure(source, replacements.map { it.bounds }, bubble, occupied) ?: return false
            val text = replacements.joinToString("\n") { it.text }
            val color = MangaTranslationBackground.textColor(erasure.background)
            val layout = fittedLayout(text, erasure.candidates, color)
                ?: fittedLayout(replacements.joinToString(" ") { it.text }, erasure.candidates, color)
                ?: return false
            placements.add(MangaPreparedText(replacements, erasure, layout))
            return true
        }
        for ((key, replacements) in groups) {
            val bubble = key.first
            if (place(replacements, bubble)) continue
            if (replacements.size > 1) {
                replacements.forEach { if (!place(listOf(it), bubble)) log(trace, "COMPOSE_KEEP_ORIGINAL id=${it.id} reason=text_does_not_fit") }
            } else {
                log(trace, "COMPOSE_KEEP_ORIGINAL id=${replacements.single().id} reason=text_does_not_fit")
            }
        }
        val replacementIds = placements.flatMap { item -> item.replacements.map { it.id } }.toSet()
        val compositionClip = canvas.save()
        try {
            regions.filter { it.id !in replacementIds }.forEach { region ->
                if (Build.VERSION.SDK_INT >= 26) canvas.clipOutRect(region.bounds)
                else { @Suppress("DEPRECATION") canvas.clipRect(region.bounds, android.graphics.Region.Op.DIFFERENCE) }
            }
            placements.forEach { item ->
                val erasure = item.erasure
                val patch = erasure.patch
                val paint = Paint().apply { color = erasure.background or 0xff000000.toInt() }
                for (index in erasure.runs.indices step 2) {
                    val start = erasure.runs[index]
                    val left = patch.left + start % patch.width()
                    val top = patch.top + start / patch.width()
                    canvas.drawRect(left.toFloat(), top.toFloat(),
                        (left + erasure.runs[index + 1] - start).toFloat(), top + 1f, paint)
                }
            }
            placements.forEach { item ->
                val (bounds, layout) = item.textLayout
                val saved = canvas.save()
                try {
                    canvas.clipRect(bounds)
                    canvas.translate(bounds.left.toFloat(), item.textLayout.top)
                    layout.draw(canvas)
                } finally {
                    canvas.restoreToCount(saved)
                }
                log(trace, "COMPOSE_REPLACE ids=${item.replacements.map { it.id }} textSize=${layout.paint.textSize} lines=${layout.lineCount}")
            }
        } finally {
            canvas.restoreToCount(compositionClip)
        }
        return MangaComposition(output, replacementIds)
        } catch (e: Throwable) { output.recycle(); throw e }
    }

    @SuppressLint("CheckResult")
    private fun textPatch(source: Bitmap, bounds: Rect): Rect? {
        val size = max(bounds.width(), bounds.height())
        val search = min(maxOf(64, source.width / 5, size * 3), ((1000 - size) / 2).coerceAtLeast(24))
        val patch = Rect(bounds)
        patch.inset(-search, -search)
        patch.intersect(0, 0, source.width, source.height)
        return patch.takeIf { it.width().toLong() * it.height() <= 1_000_000L }
    }

    private fun findBubble(source: Bitmap, bounds: Rect): Rect? {
        val patch = textPatch(source, bounds) ?: return null
        val width = patch.width()
        val height = patch.height()
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, patch.left, patch.top, width, height)
        return MangaTextEraser.enclosedInterior(pixels, width, height, bounds.relativeTo(patch), surroundingColor(source, bounds))
            ?.let { Rect(it.left + patch.left, it.top + patch.top, it.right + patch.left, it.bottom + patch.top) }
    }

    private fun Rect.relativeTo(patch: Rect) = MangaTextEraser.Box(
        left - patch.left, top - patch.top, right - patch.left, bottom - patch.top,
    )

    private fun prepareErasure(source: Bitmap, textAreas: List<Rect>, bubble: Rect?, occupied: List<Rect>): MangaTextErasure? {
        val bounds = Rect(textAreas.first())
        textAreas.drop(1).forEach(bounds::union)
        val patch = textPatch(source, bounds) ?: return null
        val width = patch.width()
        val height = patch.height()
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, patch.left, patch.top, width, height)
        val background = surroundingColor(source, textAreas.first())
        val padding = (textAreas.minOf { min(it.width(), it.height()) } * 0.12f).toInt().coerceIn(4, 12)
        val eraseAreas = textAreas.map {
            val text = it.relativeTo(patch)
            MangaTextEraser.Box(
                (text.left - padding).coerceAtLeast(0), (text.top - padding).coerceAtLeast(0),
                (text.right + padding).coerceAtMost(width), (text.bottom + padding).coerceAtMost(height),
            )
        }
        val overlay = MangaTextEraser.overlay(pixels, width, height, eraseAreas, background, padding)
        val text = bounds.relativeTo(patch)
        val preferred = bubble?.relativeTo(patch)?.intersection(MangaTextEraser.Box(0, 0, width, height))
        val obstacles = occupied.filter { Rect.intersects(patch, it) }.map { it.relativeTo(patch) }
        val expanded = if (preferred != null) {
            MangaTextEraser.layoutCandidates(pixels, overlay, width, height, text, background, padding, preferred, obstacles)
        } else emptyList()
        val safe = expanded.ifEmpty {
            val margin = (source.width / 16).coerceIn(12, 64)
            val nearby = Rect(bounds).apply {
                inset(-margin, -margin)
                intersect(patch)
            }.relativeTo(patch)
            MangaTextEraser.layoutCandidates(
                pixels, overlay, width, height, text, background, padding, nearby, obstacles,
                requireTextOverlap = true,
            )
        }
        if (safe.isEmpty()) return null
        val candidates = safe.map { Rect(it.left + patch.left, it.top + patch.top, it.right + patch.left, it.bottom + patch.top) }
        return MangaTextErasure(patch, MangaTextEraser.runs(overlay, width), candidates, background)
    }

    private fun fittedLayout(text: String, candidates: List<Rect>, color: Int): MangaTextLayout? {
        fun create(paint: TextPaint, width: Int): StaticLayout {
            if (Build.VERSION.SDK_INT < 23) {
                @Suppress("DEPRECATION")
                return StaticLayout(text, paint, width, Layout.Alignment.ALIGN_CENTER, 1f, 0f, true)
            }
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(true)
                .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
                .build()
        }
        fun findFit(size: Float): MangaTextLayout? {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                textSize = size
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            for (bounds in candidates) {
                if (size > min(bounds.width(), bounds.height())) continue
                val layout = create(paint, bounds.width())
                if (layout.height <= bounds.height() &&
                    (0 until layout.lineCount).all { layout.getLineWidth(it) <= bounds.width() + 0.5f }
                ) return MangaTextLayout(bounds, layout)
            }
            return null
        }
        var low = 0.5f
        var high = candidates.maxOf { min(it.width(), it.height()) }.toFloat()
        var best = findFit(low) ?: return null
        repeat(14) {
            val size = (low + high) / 2
            val fit = findFit(size)
            if (fit != null) {
                best = fit
                low = size
            } else {
                high = size
            }
        }
        return best
    }

    private fun surroundingColor(bitmap: Bitmap, bounds: Rect): Int {
        val samples = ArrayList<Int>()
        val stepX = max(1, bounds.width() / 64)
        val stepY = max(1, bounds.height() / 64)
        for (distance in listOf(2, 4, 6)) {
            for (x in bounds.left until bounds.right step stepX) {
                if (bounds.top >= distance) samples.add(bitmap[x, bounds.top - distance])
                if (bounds.bottom - 1 + distance < bitmap.height) samples.add(bitmap[x, bounds.bottom - 1 + distance])
            }
            for (y in bounds.top until bounds.bottom step stepY) {
                if (bounds.left >= distance) samples.add(bitmap[bounds.left - distance, y])
                if (bounds.right - 1 + distance < bitmap.width) samples.add(bitmap[bounds.right - 1 + distance, y])
            }
        }
        if (samples.isEmpty()) {
            for (y in bounds.top until bounds.bottom step stepY) {
                for (x in bounds.left until bounds.right step stepX) samples.add(bitmap[x, y])
            }
        }
        return MangaTranslationBackground.estimate(samples.toIntArray())
    }

    private fun taskKey(request: TranslationRequest): String = digest(request.toString() + settings.toString() + aiIdentity)

    private fun cleanJson(raw: String): String {
        val trimmed = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
    }

    private fun log(trace: String, event: String, error: Throwable? = null) {
        if (event == "FAILED" && error != null) {
            host.log.log("manga-translation", "[$trace] $event", error)
        }
    }

    private fun preview(text: String, limit: Int = 500): String = text
        .replace("\r", "\\r")
        .replace("\n", "\\n")
        .let { if (it.length > limit) it.take(limit) + "…" else it }

    private fun sha256(file: File): String = file.inputStream().use { input -> val hash = MessageDigest.getInstance("SHA-256"); val buffer = ByteArray(DEFAULT_BUFFER_SIZE); while (true) { val size = input.read(buffer); if (size < 0) break; hash.update(buffer, 0, size) }; hash.digest().joinToString("") { "%02x".format(it) } }

    private fun sha256(value: String): String = sha256(value.toByteArray())

    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value)
        .joinToString("") { byte -> "%02x".format(byte) }

    private data class MangaTextRegion(val id: String, val text: String, val bounds: Rect)

    private data class MangaTextReplacement(val id: String, val text: String, val bounds: Rect)

    private data class MangaTextErasure(val patch: Rect, val runs: IntArray, val candidates: List<Rect>, val background: Int)

    private data class MangaTextLayout(val bounds: Rect, val layout: StaticLayout) {
        val top: Float get() = bounds.top + (bounds.height() - layout.height) / 2f

        fun occupiedBounds(): Rect {
            val lines = 0 until layout.lineCount
            val left = floor(lines.minOf(layout::getLineLeft)).toInt().coerceIn(0, bounds.width())
            val right = ceil(lines.maxOf(layout::getLineRight)).toInt().coerceIn(left, bounds.width())
            return Rect(bounds.left + left, floor(top).toInt(), bounds.left + right, ceil(top + layout.height).toInt())
        }
    }

    private data class MangaPreparedText(val replacements: List<MangaTextReplacement>, val erasure: MangaTextErasure, val textLayout: MangaTextLayout)

    private data class MangaComposition(val bitmap: Bitmap, val completedIds: Set<String>)

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { continuation.resume(it) }
        addOnFailureListener { continuation.resumeWithException(it) }
        addOnCanceledListener { continuation.cancel(CancellationException("任务已取消")) }
        continuation.invokeOnCancellation { }
    }
}
