package io.legado.app.help.ai

import android.util.AtomicFile
import android.util.Log
import com.google.gson.annotations.SerializedName
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.tts.ReadAloudVoices
import io.legado.app.help.tts.voiceWorkKey
import io.legado.app.help.tts.TtsCapabilityRegistry
import io.legado.app.help.tts.TtsEngineCapability
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.BookTtsAutomationConfig
import io.legado.app.help.tts.BookTtsCastingCoordinator
import io.legado.app.help.tts.BookTtsCastingCoordinator.isPinnedInRoster
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.character.ChapterStoryboard
import io.legado.app.ui.book.character.StoryboardScene
import io.legado.app.ui.book.character.StoryboardIdentityLink
import io.legado.app.ui.book.character.StoryboardSegment
import io.legado.app.ui.book.character.StoryboardSegmentType
import io.legado.app.utils.GSON
import io.legado.app.utils.ChineseUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.fromJsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import splitties.init.appCtx
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

object AiTtsStoryboardHelper {

    private const val BASIC_ROUTING_REVISION = "explicit-source-v1"
    private const val EXPRESSIVE_ROUTING_REVISION = "explicit-source-expressions-v1"
    private const val SCENE_ROUTING_REVISION = "explicit-source-scenes-v1"
    private const val LOCAL_SCENE_ID_PREFIX = "tts_local_"
    private const val CACHE_DIR = "ai_tts_storyboard"
    private const val CACHE_VERSION = 17
    private const val IDENTITY_CACHE_VERSION = 2
    private const val EXPRESSIVE_CACHE_VERSION = 2
    private const val MEMORY_CACHE_TTL = 5 * 60 * 1000L
    private object StoryboardMode {
        const val BASIC = "basic"
        const val PERFORMANCE = "performance"
    }
    private val quotePairs = mapOf(
        '“' to '”',
        '‘' to '’',
        '「' to '」',
        '『' to '』',
        '"' to '"'
    )
    private val quoteCloseCandidates = mapOf(
        '“' to listOf('”', '“'),
        '‘' to listOf('’', '‘'),
        '「' to listOf('」'),
        '『' to listOf('』'),
        '"' to listOf('"', '”')
    )
    private val asymmetricQuoteOpeners = quotePairs.entries
        .filter { it.key != it.value }
        .associate { (open, close) -> close to open }
    private val sentencePunctuation = "。！？!?；;"
    private val opensLetterToRead = Regex(
        """(?:^|[。！？!?])([\p{sc=Han}·]{2,5})的(?:桌上|案上|手[边邊]|面前|[书書]桌上)[^。！？]{0,30}一封信[^。！？]{0,34}[他她](?:忙忙|连忙|連忙|随手|隨手|便|就)?(?:拆[开開]|[撕展打][开開]|[摊攤][开開])(?:信封|信纸|信紙|信)?(?:念|[读讀])道[：:]$""",
    )
    private val letterFarewell = Regex("""(?:再[见見]|此致|敬[礼禮]|保重|[顺順][祝颂頌][^。！？!?]{0,12})[。！？!?]?$""")
    private val directRecital = Regex(
        """(?:我且|我[来來]|我就|我再|[让讓]我)(?:念|[读讀]|背|[诵誦])(?:[给給][你您]听|[给給][你您]聽|一段|一遍|原文)?[：:]$""",
    )
    private val recitedQuotation = Regex(
        """[^“”‘’『』。！？!?]{1,24}(?:曰|云|雲|[说說](?:道)?)[：:](?:‘[^‘’“”『』]{2,240}’|『[^‘’“”『』]{2,240}』)(?:[^“”‘’『』]{0,50}(?:‘[^‘’“”『』]{2,240}’|『[^‘’“”『』]{2,240}』))*[。！？!?]?$""",
    )
    private val traditionalDirectReport = Regex(
        """^(?!(?:[書书]|信上|信中|文中|字幕|[標标]題|[條条]例|公告|[說说]明))(?!(?:那[時时]|[當当][時时])?人[說说]$)[^：:]{1,39}[說問講](?:道)?$""",
    )
    private val reportsDirectSpeech = Regex("""(?!(?:書|书|書上|书上|信上|信中|文中|字幕|標題|标题|條例|条例|公告|說明|说明))[\p{sc=Han}·]{1,13}(?:再|又|便)?[说說](?:道)?""")
    private val explanatoryAside = Regex("""[（(][這这](?:是|指的是|是指)[^（）()。！？!?:：]{2,32}(?:器具|工具|物件|意思|称呼|稱呼|叫法)[^（）()]{0,100}[）)]""")
    private val firmSentenceEnd = Regex("""[。！？!?]+""")
    private val continuesFirstPersonThought = Regex(
        """^(?:(?:但|可是|然而)?我(?:希望|也希望|不[願愿]意|不想|想|[願愿]意|盼|总覺得|總覺得|总觉得)|""" +
            """[他她][们們](?:應該|应该|应当|應當)|[这這](?:正如|好比|就像|也就是))""",
    )
    private val thoughtCues = listOf("心想", "心道", "暗道", "想道", "心里想", "心中想", "心里暗道", "心中暗道", "暗忖")
    private val colonDialogueCues = listOf(
        "说", "说道", "问", "问道", "喊", "喊道", "叫", "叫道", "道", "开口",
        "吐槽", "坦言", "回答", "答道", "回道", "回复", "说了句", "喊上一句", "补了一句"
    )
    private val narratedQuoteStrongCues = listOf(
        "那句", "这句", "那句话", "这句话", "原话", "所谓", "口头禅",
        "字眼", "词语", "称呼", "标题", "名字", "写着", "显示"
    )
    private val narratedQuoteShortCues = listOf(
        "一句", "一声", "一串", "几个字", "两个字", "三个字", "四个字", "五个字"
    )
    private val speakerGenders = setOf(
        StoryboardSegment.SpeakerGender.MALE,
        StoryboardSegment.SpeakerGender.FEMALE,
        StoryboardSegment.SpeakerGender.UNKNOWN
    )
    private val cacheMutex = Mutex()
    private val memoryCache = linkedMapOf<String, MemoryCacheEntry>()
    private val inFlightRequests = StoryboardInFlightRequests<ChapterStoryboard>(cacheMutex)
    internal val catalogIndex = StoryboardCatalogIndex(CACHE_VERSION, ::cacheDirectory)

    suspend fun getOrGenerate(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        content: String,
        characters: List<BookCharacter>,
        onColdRequest: () -> Unit = {},
    ): ChapterStoryboard = getOrGenerate(
        book = book,
        chapterIndex = chapterIndex,
        chapterTitle = chapterTitle,
        content = content,
        characters = characters,
        forceRegenerate = false,
        onColdRequest = onColdRequest
    )

    suspend fun regenerate(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        content: String,
        characters: List<BookCharacter>
    ): ChapterStoryboard = getOrGenerate(
        book = book,
        chapterIndex = chapterIndex,
        chapterTitle = chapterTitle,
        content = content,
        characters = characters,
        forceRegenerate = true
    )

    private suspend fun getOrGenerate(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        content: String,
        characters: List<BookCharacter>,
        forceRegenerate: Boolean,
        onColdRequest: () -> Unit = {},
    ): ChapterStoryboard {
        while (true) {
            currentCoroutineContext().ensureActive()
            loadOrGenerate(book, chapterIndex, chapterTitle, content, characters, forceRegenerate, onColdRequest)?.let {
                return it
            }
        }
    }

    private suspend fun loadOrGenerate(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        content: String,
        characters: List<BookCharacter>,
        forceRegenerate: Boolean,
        onColdRequest: () -> Unit,
    ): ChapterStoryboard? {
        val requested = buildRequest(book, chapterIndex, chapterTitle, content, characters)
        var owner = false
        var retryForceRegenerate = false
        var hit: Pair<StoryboardRequest, StoryboardCache>? = null
        val pending = cacheMutex.withLock {
            val running = inFlightRequests[requested.cacheKey]
            if (running != null) {
                retryForceRegenerate = forceRegenerate
                return@withLock running
            }
            if (forceRegenerate) {
                memoryCache.entries.removeAll { (key, entry) ->
                    key == requested.cacheKey || entry.cache.identityCacheKey == requested.identityCacheKey
                }
                deleteDerivedCombinedCaches(requested)
                deleteLayeredCaches(requested.identityCacheKey)
            } else {
                hit = loadForPlayback(requested)
            }
            // 换引擎复用旧分镜时，客串令牌、阶段事实和进行中的请求都属于原修订。
            val key = hit?.first?.cacheKey ?: requested.cacheKey
            inFlightRequests[key] ?: inFlightRequests.start(key).also { owner = true }
        }
        if (retryForceRegenerate) {
            pending.join()
            return null
        }
        if (!owner) return pending.await()
        val request = hit?.first ?: requested
        val generation = if (hit == null) catalogIndex.started(book.bookUrl, chapterIndex) else null
        try {
            val started = System.nanoTime()
            val cached = hit?.second
            val cacheFile = cacheFile(request)
            val stages = VoiceStageStore.snapshot(book, chapterIndex, request.identityCacheKey)
            val needsStageFacts = stages != null && request.selection != null &&
                !stages.matchesMaturityFacts(cached?.voiceFactsJson)
            if (cached == null || needsStageFacts) onColdRequest()
            val previous = if (needsStageFacts || cached == null &&
                BasicStoryboardProtocol.needsPreviousChapter(request.paragraphs, request.units)
            ) readBasicPreviousTail(request) else ""
            val cache = cached ?: run {
                val generated = generate(request, previous)
                val result = generated.cache
                if (generated.cacheable) cacheMutex.withLock {
                    memoryCache[request.cacheKey] = MemoryCacheEntry(result, System.currentTimeMillis() + MEMORY_CACHE_TTL)
                    trimMemoryCache()
                    writeJson(cacheFile, result)
                    persistLayeredCaches(request, result)
                }
                result
            }
            val linked = BookTtsCastingCoordinator.prepareRoles(book, cache.toChapterStoryboard())
            currentCoroutineContext().ensureActive()
            var factsJson = cache.voiceFactsJson
            if (needsStageFacts) {
                val facts = try {
                    // 只在主分镜已确定真实发言身份后做独立身体阶段分析；失败不拦截正常听书。
                    withTimeoutOrNull(12_000L) {
                        requestMaturityFacts(request, cache, linked, stages, request.selection, previous)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    AppLog.put("AI听书阶段分析失败，沿用现有声音：${error.localizedMessage}")
                    null
                }
                if (facts != null) {
                    currentCoroutineContext().ensureActive()
                    factsJson = stages.packMaturityFacts(facts)
                    val upgraded = cache.copy(voiceFactsJson = factsJson)
                    cacheMutex.withLock {
                        memoryCache[request.cacheKey] = MemoryCacheEntry(upgraded, System.currentTimeMillis() + MEMORY_CACHE_TTL)
                        trimMemoryCache()
                        // 已有演员缓存只更新独立事实字段，原子替换避免失败毁掉可播放的旧缓存。
                        runCatching {
                            writeStageCacheAtomically(cacheFile, upgraded)
                            val identityFile = identityCacheFile(request.identityCacheKey)
                            val identity = readJson<StoryboardIdentityCache>(identityFile)
                            if (identity?.storyboard?.generatedAt == cache.generatedAt) {
                                writeStageCacheAtomically(identityFile,
                                    identity.copy(storyboard = identity.storyboard.copy(voiceFactsJson = factsJson)))
                            }
                        }.onFailure { AppLog.put("AI听书阶段缓存保存失败，继续朗读：${it.localizedMessage}") }
                    }
                }
            }
            val storyboard = stages?.resolve(linked, factsJson) ?: linked
            if (BuildConfig.DEBUG) {
                val elapsed = (System.nanoTime() - started) / 1_000_000
                Log.d("Legado", "AI听书 storyboard chapter=$chapterIndex cache=${cached != null} elapsedMs=$elapsed")
            }
            inFlightRequests.complete(request.cacheKey, pending, storyboard)
            return storyboard
        } catch (e: Throwable) {
            inFlightRequests.fail(request.cacheKey, pending, e)
            throw e
        } finally {
            generation?.let(catalogIndex::finished)
        }
    }

    suspend fun loadCachedOrMemory(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        content: String,
        characters: List<BookCharacter>
    ): ChapterStoryboard? {
        val request = buildRequest(book, chapterIndex, chapterTitle, content, characters)
        val cache = cacheMutex.withLock {
            loadMemoryCache(request) ?: loadCache(cacheFile(request), request) ?: loadLayeredCache(request)
        } ?: return null
        return VoiceStageStore.forPreview(book, cache.toChapterStoryboard())
    }

    fun loadCached(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        content: String,
        characters: List<BookCharacter>
    ): ChapterStoryboard? {
        val request = buildRequest(book, chapterIndex, chapterTitle, content, characters)
        val cache = loadCache(cacheFile(request), request) ?: loadLayeredCache(request) ?: return null
        return VoiceStageStore.forPreview(book, cache.toChapterStoryboard())
    }

    /** 目录只查看点击时的缓存。文件失效时不自动生成，也不切换当前朗读章节。 */
    internal fun readCatalogStoryboard(book: Book, index: Int, key: String): ChapterStoryboard? {
        if (!isStoryboardCatalogKey(key)) return null
        val cache = readCache(File(cacheDirectory(), "$key.json")) ?: return null
        if (cache.cacheVersion != CACHE_VERSION || cache.key != key || cache.bookUrl != book.bookUrl ||
            cache.chapterIndex != index) return null
        return VoiceStageStore.forPreview(book, cache.toChapterStoryboard())
    }

    fun listCachedStoryboards(
        book: Book,
        chapters: List<BookChapter>,
        characters: List<BookCharacter>
    ): List<CachedStoryboardEntry> {
        val enabledCharacters = characters.filter { it.enabled && it.name.isNotBlank() }
        val currentCharactersHash = charactersHash(enabledCharacters)
        val emptyCharactersHash = charactersHash(emptyList())
        val chaptersByTitle = chapters.groupBy { it.title }
        val entries = cacheDirectory().listFiles { file -> file.extension == "json" }
            .orEmpty()
            .mapNotNull { file ->
                val cache = readCache(file) ?: return@mapNotNull null
                if (cache.cacheVersion != CACHE_VERSION) return@mapNotNull null
                val chapterIndex = when {
                    cache.bookUrl == book.bookUrl && cache.chapterIndex >= 0 -> cache.chapterIndex
                    cache.bookUrl.isNotBlank() -> return@mapNotNull null
                    else -> chaptersByTitle[cache.chapterTitle]
                        .orEmpty()
                        .firstOrNull { chapter ->
                            cache.key in cacheIdentityCandidates(
                                book = book,
                                chapterIndex = chapter.index,
                                chapterTitle = cache.chapterTitle,
                                contentHash = cache.contentHash,
                                mode = cache.mode,
                                capabilities = cache.storyboardCapabilities,
                                providerId = cache.providerId,
                                modelId = cache.modelId,
                                charactersHashes = listOf(currentCharactersHash, emptyCharactersHash)
                            )
                        }
                        ?.index
                        ?: return@mapNotNull null
                }
                CachedStoryboardEntry(
                    chapterIndex = chapterIndex,
                    chapterTitle = cache.chapterTitle,
                    generatedAt = cache.generatedAt,
                    storyboard = cache.toChapterStoryboard(),
                    cacheKeys = setOf(file.nameWithoutExtension, cache.key)
                        .filter { it.isNotBlank() }
                        .toSet()
                )
            }
        return entries
            .groupBy { it.chapterIndex }
            .mapNotNull { (_, versions) ->
                versions.maxByOrNull { it.generatedAt }?.copy(
                    cacheKeys = versions.flatMapTo(linkedSetOf()) { it.cacheKeys }
                )
            }
            .sortedByDescending { it.chapterIndex }
    }

    suspend fun deleteCachedStoryboard(entry: CachedStoryboardEntry): Boolean {
        val cacheKeys = entry.cacheKeys
        if (cacheKeys.isEmpty()) return false
        val pending = cacheMutex.withLock {
            cacheKeys.mapNotNull(inFlightRequests::get).distinct()
        }
        pending.forEach { runCatching { it.await() } }
        val deletion = cacheMutex.withLock {
            cacheKeys.forEach { memoryCache.remove(it) }
            val files = cacheDirectory()
                .listFiles { file ->
                    file.extension == "json" && file.nameWithoutExtension in cacheKeys
                }
                .orEmpty()
            val removedCaches = files.mapNotNull(::readCache)
            val identityKeys = removedCaches
                .map { it.identityCacheKey }
                .filter { it.isNotBlank() }
                .distinct()
            val failed = files.filterNot { !it.exists() || it.delete() }
            check(failed.isEmpty()) { "无法删除 ${failed.size} 个分镜缓存文件" }
            identityKeys.forEach(::deleteLayeredCaches)
            files.isNotEmpty() to removedCaches.map {
                Triple(BookCharacterProfile.workKey(it.bookName, it.bookAuthor), it.bookUrl, it.chapterIndex)
            }.distinct()
        }
        if (deletion.first) catalogIndex.invalidate()
        deletion.second.forEach { (workKey, bookUrl, chapterIndex) ->
            BookTtsCastingCoordinator.discardCachedChapter(workKey, bookUrl, chapterIndex, cacheKeys)
        }
        return deletion.first
    }

    fun paragraphsFromContent(content: String): List<String> {
        val lines = content
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lineSequence()
            .filter { it.isNotEmpty() }
            .toList()
        return lines.ifEmpty { listOf(content).filter { it.isNotEmpty() } }
    }

    /** One semantic input for generation, preview, diagnostics and preloading, regardless of pagination. */
    fun readAloudContentFromChapter(chapter: TextChapter): String = chapter.readAloudText.text

    fun debugSnapshot(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        content: String,
        characters: List<BookCharacter>,
        includeStoryboard: Boolean,
        includePayload: Boolean = false,
        paragraphLimit: Int,
        unitLimit: Int,
        segmentLimit: Int,
        textCharLimit: Int
    ): Map<String, Any?> {
        val request = buildRequest(book, chapterIndex, chapterTitle, content, characters)
        val file = cacheFile(request)
        val now = System.currentTimeMillis()
        val memoryEntry = memoryCache[request.cacheKey]?.takeIf { it.expiresAt > now }
        val diskCache = loadCache(file, request)
        val cache = memoryEntry?.cache ?: diskCache
        val cacheSource = when {
            memoryEntry != null -> "memory"
            diskCache != null -> "disk"
            else -> "none"
        }
        val data = linkedMapOf<String, Any?>(
            "book" to mapOf(
                "name" to book.name,
                "author" to book.author,
                "book_url" to book.bookUrl
            ),
            "chapter" to mapOf(
                "index" to chapterIndex,
                "title" to chapterTitle
            ),
            "request" to mapOf(
                "cache_key" to request.cacheKey,
                "mode" to request.mode,
                "multi_role_engine_id" to request.multiRoleEngineId,
                "storyboard_capabilities" to request.storyboardCapabilities,
                "content_hash" to request.contentHash,
                "content_chars" to content.length,
                "paragraph_count" to request.paragraphs.size,
                "unit_count" to request.units.size,
                "enabled_character_count" to request.characters.size
            ),
            "cache" to mapOf(
                "source" to cacheSource,
                "exists" to (cache != null),
                "path" to file.absolutePath,
                "version" to cache?.cacheVersion,
                "mode" to cache?.mode,
                "generated_at" to cache?.generatedAt,
                "scene_count" to cache?.scenes?.size,
                "assignment_count" to cache?.assignments?.size
            ),
            "characters" to request.characters.map {
                mapOf(
                    "id" to it.id,
                    "name" to it.name,
                    "role_tag" to BookCharacter.RoleTag.assigned(it.roleTag).orEmpty(),
                    "enabled" to it.enabled
                )
            },
            "paragraphs" to request.paragraphs.take(paragraphLimit).map {
                mapOf(
                    "paragraph_index" to it.paragraphIndex,
                    "length" to it.text.length,
                    "leading_space_count" to it.text.takeWhile { ch -> ch.isWhitespace() }.length,
                    "preview" to it.text.limitDebugText(textCharLimit)
                )
            },
            "paragraph_total" to request.paragraphs.size,
            "units" to request.units.take(unitLimit).map { unit ->
                mapOf(
                    "unit_id" to unit.unitId,
                    "kind" to unit.kind,
                    "role_hint" to unit.roleHint,
                    "ranges" to unit.ranges.map { range ->
                        mapOf(
                            "paragraph_index" to range.paragraphIndex,
                            "start" to range.start,
                            "end" to range.end
                        )
                    },
                    "text_preview" to unit.textPreview.limitDebugText(textCharLimit),
                    "cue_before" to unit.cueBefore.limitDebugText(textCharLimit),
                    "cue_after" to unit.cueAfter.limitDebugText(textCharLimit)
                )
            },
            "unit_total" to request.units.size,
            "assignments" to cache?.assignments?.take(unitLimit)?.map {
                mapOf(
                    "unit_id" to it.unitId,
                    "role_type" to it.roleType,
                    "character_name" to it.characterName,
                    "character_id" to it.characterId,
                    "speaker_gender" to it.speakerGender,
                    "status" to it.status,
                    "confidence" to it.confidence,
                    "evidence" to it.evidence.limitDebugText(textCharLimit),
                    "performance_context" to it.performanceContext.map { context ->
                        context.limitDebugText(textCharLimit)
                    },
                    "performance_instruction" to it.performanceInstruction.limitDebugText(textCharLimit)
                )
            }.orEmpty()
        )
        if (includeStoryboard) {
            val storyboard = cache?.toChapterStoryboard()
            data["storyboard"] = mapOf(
                "scene_count" to (storyboard?.scenes?.size ?: 0),
                "segment_count" to (storyboard?.segmentCount ?: 0),
                "dialogue_count" to (storyboard?.dialogueCount ?: 0),
                "thought_count" to (storyboard?.thoughtCount ?: 0),
                "segments" to storyboard
                    ?.scenes
                    ?.asSequence()
                    ?.flatMap { scene ->
                        scene.segments.asSequence().map { scene.index to it }
                    }
                    ?.take(segmentLimit)
                    ?.map { (sceneIndex, segment) ->
                        mapOf(
                            "scene_index" to sceneIndex,
                            "type" to segment.type.name.lowercase(),
                            "speaker_id" to segment.speakerId,
                            "speaker_name" to segment.speakerName,
                            "speaker_gender" to segment.speakerGender,
                            "paragraph_index" to segment.paragraphIndex,
                            "start" to segment.start,
                            "end" to segment.end,
                            "text" to segment.text.limitDebugText(textCharLimit),
                            "evidence" to segment.evidence.limitDebugText(textCharLimit),
                            "performance_context" to segment.performanceContext.map { context ->
                                context.limitDebugText(textCharLimit)
                            },
                            "performance_instruction" to
                                segment.performanceInstruction.limitDebugText(textCharLimit)
                        )
                    }
                    ?.toList()
                    .orEmpty()
            )
        }
        if (includePayload) {
            val previous = if (BasicStoryboardProtocol.needsPreviousChapter(request.paragraphs, request.units)) {
                BasicStoryboardProtocol.previousTail(readCachedBasicChapter(request, 1))
            } else ""
            val (system, user) = unifiedPrompt(request, previous)
            data["payload"] = mapOf("protocol" to "unified-lines-v1", "system" to system, "user" to user)
        }
        return data
    }

    fun segmentsForParagraph(
        storyboard: ChapterStoryboard?,
        paragraphIndex: Int,
        fallbackText: String
    ): List<StoryboardSegment> {
        val segments = storyboard
            ?.scenes
            ?.asSequence()
            ?.flatMap { it.segments.asSequence() }
            ?.filter { it.paragraphIndex == paragraphIndex }
            ?.sortedBy { it.start }
            ?.toList()
            .orEmpty()
        return segments.ifEmpty {
            listOf(
                StoryboardSegment(
                    type = StoryboardSegmentType.NARRATION,
                    paragraphIndex = paragraphIndex,
                    text = fallbackText,
                    speakerName = null,
                    evidence = "旁白",
                    start = 0,
                    end = fallbackText.length
                )
            )
        }
    }

    private suspend fun generate(
        request: StoryboardRequest,
        previous: String,
    ): GenerateResult {
        // 分镜、声龄与缓存键必须使用同一次选择，生成期间可能切换模型。
        val selection = checkNotNull(request.selection) { appCtx.getString(R.string.ai_read_aloud_reasoning_select_model_first) }
        val prepared = requestUnifiedRouting(request, selection, previous)
        val preparedRequest = prepared.request
        val identityLinks = (identityLinksFromAssignments(
            assignments = prepared.assignments,
            characters = preparedRequest.characters,
            castRoles = preparedRequest.castRoles
        ) + prepared.identityLinks).distinctBy { Triple(it.aliasName, it.characterId, it.castRoleId) }
        return GenerateResult(
            cache = StoryboardCache(
                cacheVersion = CACHE_VERSION,
                key = preparedRequest.cacheKey,
                providerId = selection.providerId,
                modelId = selection.modelId,
                contentHash = preparedRequest.contentHash,
                identityCacheKey = preparedRequest.identityCacheKey,
                expressiveCacheKey = preparedRequest.expressiveCacheKey,
                generatedAt = System.currentTimeMillis(),
                bookUrl = preparedRequest.book.bookUrl,
                bookName = preparedRequest.book.name,
                bookAuthor = preparedRequest.book.author,
                chapterIndex = preparedRequest.chapterIndex,
                chapterTitle = preparedRequest.chapterTitle,
                mode = preparedRequest.mode,
                multiRoleEngineId = preparedRequest.multiRoleEngineId,
                storyboardCapabilities = preparedRequest.storyboardCapabilities,
                paragraphs = preparedRequest.paragraphs,
                scenes = preparedRequest.scenes,
                units = preparedRequest.units,
                assignments = prepared.assignments,
                identityLinks = identityLinks,
            ),
            cacheable = true
        )
    }

    /** Keep existing cache keys: complete legacy actor storyboards remain playable. */
    private suspend fun requestUnifiedRouting(
        request: StoryboardRequest,
        selection: AiModelSelection,
        previous: String,
    ): PreparedModelResult {
        val (system, user) = unifiedPrompt(request, previous)
        suspend fun generateAndDecode(retry: String? = null): UnifiedStoryboardMapped {
            val raw = selection.requestStoryboardText(
                logSource = "AI听书 · 统一分镜",
                messages = listOf(
                    AiMessage(AiMessage.Role.SYSTEM, if (retry == null) system else
                        "$system\n上一次分镜未通过结构校验：$retry。请按协议重新返回全部编号和场景。"),
                    AiMessage(AiMessage.Role.USER, user),
                ),
                // The line protocol is not a JSON object; do not force provider JSON mode.
                params = AiConfig.readAloudStoryboardParams(request.units.size).copy(jsonResponse = false),
            )
            return decodeUnifiedResponse(raw, request.paragraphs, request.units, request.characters, request.castRoles, request.storyboardCapabilities)
        }
        val mapped = requestUnifiedWithRepair(onRepair = { message ->
            AppLog.put("统一分镜结构无效，重试一次：$message")
        }, request = ::generateAndDecode)
        if (BuildConfig.DEBUG && mapped.optionalWarnings > 0) {
            Log.d("Legado", "AI听书 统一分镜忽略可选无效项：" + mapped.optionalWarnings)
        }
        return PreparedModelResult(request.copy(units = mapped.units, scenes = mapped.scenes), mapped.assignments, mapped.identityLinks)
    }

    private fun unifiedPrompt(request: StoryboardRequest, previous: String): Pair<String, String> {
        val roster = (
            request.characters.map { it.toKnownCharacter().let { card -> listOf(card.name, card.aliases) } } +
                request.castRoles.map { it.toKnownCastRole().let { role -> listOf(role.name, role.aliases) } }
            ).distinct()
        val system = UnifiedStoryboardProtocol.systemPrompt(
            readAssetPrompt("skills/tts_storyboard/modes/unified.md"), request.storyboardCapabilities, request.englishSource,
        )
        val user = UnifiedStoryboardProtocol.userPrompt(
            request.book.name, request.chapterTitle, GSON.toJson(roster), request.paragraphs, request.units, previous,
        )
        return system to user
    }

    /** 第二路只消费统一分镜已经确认的真实说话人，不再做一次对白归因。 */
    private suspend fun requestMaturityFacts(
        request: StoryboardRequest,
        cache: StoryboardCache,
        linked: ChapterStoryboard,
        stages: VoiceStageStore,
        selection: AiModelSelection,
        previous: String,
    ): List<VoiceStageProtocol.Fact> {
        val segments = linked.scenes.flatMap { it.segments }.filter { it.type != StoryboardSegmentType.NARRATION }
            .associateBy { Triple(it.paragraphIndex, it.start, it.end) }
        val speakerIds = segments.values.mapNotNull { it.castRoleId }.toSet()
        // 已确认发言人和本章直接提到的角色足够构成阶段分析名册；全局跳时仍会复核未出场的成长中角色。
        val roles = appDb.bookCharacterDao.getTtsCastRoles(request.book.voiceWorkKey).filter { role ->
            role.isRoutableRole() && (role.id in speakerIds ||
                (listOf(role.name) + role.toKnownCastRole().aliases).any { name ->
                    name.isNotBlank() && cache.paragraphs.any { name in it.text }
                })
        }
        val known = roles.associateBy { it.id }
        val names = roles.map { it.name }.toSet()
        val aliases = roles.associate { role -> role.name to role.toKnownCastRole().aliases }
        val spoken = cache.units.mapIndexedNotNull { i, unit ->
            val ids = unit.ranges.map { range ->
                segments[Triple(range.paragraphIndex, range.start, range.end)]?.castRoleId
            }.distinct()
            val name = ids.singleOrNull()?.let(known::get)?.name ?: return@mapIndexedNotNull null
            "D${i + 1}" to (name to unit.ranges)
        }.toMap()
        val speakers = spoken.mapValues { it.value.first }
        val user = VoiceStageProtocol.userPrompt(
            request.book.name, request.chapterTitle, stages.promptContext(names, speakers.values), aliases,
            speakers, previous, cache.paragraphs, cache.units,
        )
        val raw = selection.requestStoryboardText(
            logSource = "AI听书 · 身体阶段",
            messages = listOf(
                AiMessage(AiMessage.Role.SYSTEM, readAssetPrompt("skills/tts_storyboard/modes/voice_stage.md")),
                AiMessage(AiMessage.Role.USER, user),
            ),
            params = AiConfig.readAloudStoryboardParams(cache.units.size, largeUnitOutput = false),
        )
        return VoiceStageProtocol.decodeMaturity(raw, cache.paragraphs, names, spoken)
    }

    internal suspend fun <T> requestUnifiedWithRepair(onRepair: (String) -> Unit = {}, request: suspend (String?) -> T): T =
        try { request(null) } catch (error: UnifiedStoryboardProtocol.Invalid) {
            val message = error.localizedMessage ?: "结构无效"
            onRepair(message)
            request(message)
        }

    internal data class UnifiedStoryboardMapped(
        val units: List<CandidateUnit>,
        val scenes: List<SceneRange>,
        val assignments: List<ModelUnitResult>,
        val optionalWarnings: Int,
        val identityLinks: List<StoryboardIdentityLink> = emptyList(),
        val voiceFactsJson: String? = null,
    )

    /** The same production decoder is used by frozen real-response replay tests. */
    internal fun decodeUnifiedResponse(
        raw: String,
        paragraphs: List<ContextParagraph>,
        units: List<CandidateUnit>,
        characters: List<BookCharacter> = emptyList(),
        castRoles: List<BookTtsCastRole> = emptyList(),
        capabilities: List<String> = UnifiedStoryboardProtocol.actorCapabilities,
    ): UnifiedStoryboardMapped {
        val decoded = UnifiedStoryboardProtocol.decode(raw, paragraphs, units, capabilities)
        val knownCharacters = characters.map { it.toKnownCharacter() }
        val knownCastRoles = castRoles.map { it.toKnownCastRole() }
        val roster = knownCharacters.map { BasicStoryboardSource.Actor(it.name, it.aliases) } +
            knownCastRoles.map { BasicStoryboardSource.Actor(it.name, it.aliases) }
        val attribution = CompactStoryboardAttribution(roster, ChineseUtils::t2s)
        val resolved = attribution.resolve(decoded.reply, bindKnownGuestNames = true)
        val profiles = attribution.resolveProfiles(decoded.reply, resolved, includeGuestProfiles = true)
        val allUnits = assignSceneIds(units + decoded.reply.thoughtUnits, decoded.scenes)
        val nonverbalUnitIds = decoded.nonverbalUnits.map { allUnits[it - 1].unitId }.toSet()
        val assignments = compactModelUnits(
            resolved, allUnits, capabilities,
            decoded.scenes, knownCharacters, knownCastRoles, profiles,
            actorInstructions = decoded.instructions,
            unifiedExpressions = decoded.expressions,
        ).map { assignment ->
            // Preserve the semantic distinction in the cached assignment while sound effects are unavailable.
            // Narrator routing preserves exact text and cannot create a casting role.
            if (assignment.unitId in nonverbalUnitIds) assignment.copy(evidence = "非语言发声")
            else assignment
        }
        val links = decoded.aliases.mapNotNull { hint ->
            val nameKey = BookTtsCastingCoordinator.normalizeIdentityName(hint.speaker)
            val aliasKey = BookTtsCastingCoordinator.normalizeIdentityName(hint.alias)
            if (aliasKey.isBlank() || aliasKey == nameKey) return@mapNotNull null
            val matchedCharacter = knownCharacters.singleOrNull { BookTtsCastingCoordinator.normalizeIdentityName(it.name) == nameKey }
            val matchedCast = knownCastRoles.singleOrNull { BookTtsCastingCoordinator.normalizeIdentityName(it.name) == nameKey }
            if (matchedCharacter == null && matchedCast == null || matchedCharacter != null && matchedCast != null) return@mapNotNull null
            // Do not override an existing role or alias; the user can resolve genuinely conflicting names.
            if (roster.any { actor -> (listOf(actor.name) + actor.aliases).any { BookTtsCastingCoordinator.normalizeIdentityName(it) == aliasKey } }) return@mapNotNull null
            StoryboardIdentityLink(hint.alias, matchedCharacter?.characterId, matchedCast?.castRoleId, hint.evidence)
        }.distinctBy { Triple(it.aliasName, it.characterId, it.castRoleId) }
            .groupBy { BookTtsCastingCoordinator.normalizeIdentityName(it.aliasName) }.values.mapNotNull { it.singleOrNull() }
        return UnifiedStoryboardMapped(allUnits, decoded.scenes, assignments, decoded.optionalWarnings, links, decoded.voiceFacts?.let { GSON.toJson(it) })
    }

    private suspend fun readBasicPreviousTail(request: StoryboardRequest): String = withContext(Dispatchers.IO) {
        BasicStoryboardProtocol.previousTail(readCachedBasicChapter(request, 1))
    }

    private fun readCachedBasicChapter(
        request: StoryboardRequest,
        offset: Int,
    ): List<String> {
        if (request.chapterIndex < offset) return emptyList()
        try {
            val previous = appDb.bookChapterDao.getChapter(request.book.bookUrl, request.chapterIndex - offset)
                ?.takeUnless { it.isVolume } ?: return emptyList()
            val raw = BookHelp.getContent(request.book, previous) ?: return emptyList()
            return ContentProcessor.get(request.book)
                .getContent(request.book, previous, raw, includeTitle = false).textList
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return emptyList()
        }
    }

    private fun compactModelUnits(
        result: CompactStoryboardProtocol.Result,
        units: List<CandidateUnit>,
        capabilities: List<String>,
        sceneRanges: List<SceneRange>,
        characters: List<KnownCharacter>,
        castRoles: List<KnownCastRole>,
        profiles: Map<Int, CompactStoryboardAttribution.SpeakerProfile> = emptyMap(),
        actorInstructions: Map<Int, String> = emptyMap(),
        unifiedExpressions: Map<Int, UnifiedStoryboardProtocol.Expressive> = emptyMap(),
    ): List<ModelUnitResult> {
        val styles = TtsEngineCapability.STYLE_TAGS in capabilities
        val emotions = TtsEngineCapability.EMOTION in capabilities
        val scenes = sceneRanges.associateBy { it.sceneId }
        return result.assignments.map { assignment ->
            val source = units[assignment.unitNumber - 1]
            val number = assignment.roleNumber
            val roleType = when {
                number == CompactStoryboardProtocol.NARRATOR -> "narrator"
                assignment.isThought -> "thought"
                else -> "character"
            }
            if (roleType == "narrator") {
                return@map ModelUnitResult(unitId = source.unitId, roleType = roleType, status = "unknown")
            }

            val character = characters.getOrNull(number - 1)
            val castRole = castRoles.getOrNull(number - characters.size - 1)
            val newRole = result.roles[number]
            val profile = profiles[number]
            val name = character?.name ?: castRole?.name ?: newRole?.name
            val rosterGender = character?.gender ?: castRole?.gender
            val genderCode = profile?.gender ?: newRole?.gender
            val reportedGender = when {
                number == CompactStoryboardProtocol.ANONYMOUS_MALE || genderCode == "m" ->
                    StoryboardSegment.SpeakerGender.MALE
                number == CompactStoryboardProtocol.ANONYMOUS_FEMALE || genderCode == "f" ->
                    StoryboardSegment.SpeakerGender.FEMALE
                else -> StoryboardSegment.SpeakerGender.UNKNOWN
            }
            val gender = rosterGender?.takeIf { it in speakerGenders && it != StoryboardSegment.SpeakerGender.UNKNOWN }
                ?: reportedGender
            ModelUnitResult(
                unitId = source.unitId,
                roleType = roleType,
                characterName = name ?: "未具名发言",
                characterId = character?.characterId ?: 0L,
                castRoleId = castRole?.castRoleId ?: 0L,
                speakerGender = gender,
                speakerAgeBand = profile?.ageBand,
                voiceGenderHint = when (profile?.voiceGenderHint.takeIf { gender == StoryboardSegment.SpeakerGender.UNKNOWN }) {
                    "m" -> StoryboardSegment.SpeakerGender.MALE
                    "f" -> StoryboardSegment.SpeakerGender.FEMALE
                    else -> null
                },
                identityType = when {
                    character != null -> StoryboardSegment.IdentityType.FORMAL_CHARACTER
                    castRole != null -> StoryboardSegment.IdentityType.CAST_ROLE
                    newRole?.isGuest == true -> StoryboardSegment.IdentityType.GUEST
                    newRole != null -> StoryboardSegment.IdentityType.STABLE_CANDIDATE
                    else -> StoryboardSegment.IdentityType.GUEST
                },
                nameType = when {
                    character != null -> StoryboardSegment.NameType.PROPER_NAME
                    castRole != null -> castRole.nameType
                    newRole?.isGuest == true -> StoryboardSegment.NameType.GENERIC_LABEL
                    newRole?.isTitle == true -> StoryboardSegment.NameType.UNIQUE_TITLE
                    newRole != null -> StoryboardSegment.NameType.PROPER_NAME
                    else -> StoryboardSegment.NameType.GENERIC_LABEL
                },
                identityEvidence = if (name == null) StoryboardSegment.Evidence.UNKNOWN
                    else StoryboardSegment.Evidence.INFERRED,
                genderEvidence = when {
                    gender == StoryboardSegment.SpeakerGender.UNKNOWN -> StoryboardSegment.Evidence.UNKNOWN
                    gender == rosterGender -> castRole?.genderEvidence ?: StoryboardSegment.Evidence.EXPLICIT
                    else -> StoryboardSegment.Evidence.INFERRED
                },
                status = if (character != null || castRole != null) "assigned" else "unknown",
                performanceContext = if (TtsEngineCapability.SCENE_CONTEXT in capabilities) {
                    sanitizePerformanceContext(
                        listOfNotNull(scenes[source.sceneId]?.title), source.textPreview, true,
                    ).also { if (it.isEmpty()) throw UnifiedStoryboardProtocol.Invalid("对白场景缺少有效背景") }
                } else emptyList(),
                performanceInstruction = actorInstructions[assignment.unitNumber].orEmpty(),
                styleConcepts = unifiedExpressions[assignment.unitNumber]?.styles
                    ?: listOfNotNull(assignment.style.takeIf { styles && it.isNotBlank() }),
                emotion = unifiedExpressions[assignment.unitNumber]?.emotion
                    ?: assignment.emotion.takeIf { emotions && it.isNotBlank() },
                emotionIntensity = unifiedExpressions[assignment.unitNumber]?.intensity,
            )
        }
    }

    private fun assignSceneIds(units: List<CandidateUnit>, generated: List<SceneRange>): List<CandidateUnit> =
        units.map { unit ->
            val paragraphIndex = unit.ranges.firstOrNull()?.paragraphIndex
            val sceneId = generated.firstOrNull { scene ->
                paragraphIndex != null && paragraphIndex in scene.startParagraphIndex..scene.endParagraphIndex
            }?.sceneId
            check(sceneId != null) { "候选片段未命中自然场景：" + unit.unitId }
            unit.copy(sceneId = sceneId)
        }

    private suspend fun AiModelSelection.requestStoryboardText(
        logSource: String,
        messages: List<AiMessage>,
        params: AiTextParams,
    ): String {
        val result = try {
            val target = resolveBuiltinTextModel(AiBuiltinFeature.READ_ALOUD, this).requireModel()
            AiManager.generateTextWithoutReasoning(target, messages, params.copy(networkLogSource = logSource))
        } catch (error: AiAssistantReplyEndException) {
            if (error.reason == AiAssistantReplyEndReason.TRUNCATED) {
                throw StoryboardOutputTruncatedException(error)
            }
            throw error
        }
        if (result.finishReason.equals("length", ignoreCase = true)) {
            throw StoryboardOutputTruncatedException()
        }
        check(result.content.isNotBlank()) { result.emptyContentMessage() }
        return result.content
    }

    private fun AiModelSelection.storyboardUnitParams(
        targetUnitCount: Int,
    ): AiTextParams {
        val params = AiConfig.readAloudStoryboardParams(targetUnitCount)
        val outputLimit = AiProviderStore.provider(providerId)?.workBuddyStoryboardOutputLimit(modelId)
        return outputLimit?.let { params.copy(maxTokens = it) } ?: params
    }

    internal class StoryboardOutputTruncatedException(cause: Throwable? = null) :
        IllegalStateException("分镜输出达到模型上限", cause)

    private fun routingRevision(storyboardCapabilities: List<String>, englishSource: Boolean): String? {
        // Routing revisions below are legacy cache-key namespaces only. Generation is capability-driven.
        val sourceRoutingRevision = when {
            storyboardCapabilities.isEmpty() -> BASIC_ROUTING_REVISION
            ReadAloudStoryboardRouting.legacyExplicitSourceCache(storyboardCapabilities) -> if (TtsEngineCapability.SCENE_CONTEXT in storyboardCapabilities) {
                "$SCENE_ROUTING_REVISION:${storyboardCapabilities.joinToString(",")}"
            } else EXPRESSIVE_ROUTING_REVISION
            else -> null
        }
        return if (englishSource && sourceRoutingRevision != null) "$sourceRoutingRevision-english-v1" else sourceRoutingRevision
    }

    private fun buildRequest(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        content: String,
        characters: List<BookCharacter>
    ): StoryboardRequest {
        val paragraphs = paragraphsFromContent(content).mapIndexed { index, text ->
            ContextParagraph(index, text)
        }
        val contentHash = MD5Utils.md5Encode(content)
        // 角色尚未分配声音时，按本书选定的角色引擎准备分镜，不混入旁白的能力。
        val engine = ReadAloudVoices.roleEngine(book.voiceWorkKey)
        val multiRoleEngineId = engine?.id.orEmpty()
        val storyboardCapabilities = resolveStoryboardSkillCapabilities(
            declaredCapabilities = engine?.capabilities.orEmpty()
        )
        val mode = if (storyboardCapabilities.isEmpty()) {
            StoryboardMode.BASIC
        } else {
            StoryboardMode.PERFORMANCE
        }
        val enabledCharacters = characters.filter { it.enabled && it.name.isNotBlank() }
        val knownCastRoles = BookTtsCastingCoordinator.storyboardContextRoles(book, chapterIndex)
        val englishSource = BasicStoryboardProtocol.isEnglishSource(paragraphs)
        val routingRevision = routingRevision(storyboardCapabilities, englishSource)
        val selection = aiBuiltinModels.selection(AiBuiltinFeature.READ_ALOUD)
        val identityCacheKey = storyboardIdentityCacheKey(
            book = book,
            chapterIndex = chapterIndex,
            chapterTitle = chapterTitle,
            contentHash = contentHash,
            providerId = selection?.providerId.orEmpty(),
            modelId = selection?.modelId.orEmpty(),
            routingRevision = routingRevision,
        )
        val expressiveCacheKey = storyboardExpressiveCacheKey(
            identityCacheKey = identityCacheKey,
            capabilities = storyboardCapabilities
        )
        val cacheKey = storyboardCacheKey(
            book = book,
            chapterIndex = chapterIndex,
            chapterTitle = chapterTitle,
            contentHash = contentHash,
            mode = mode,
            capabilities = storyboardCapabilities,
            providerId = selection?.providerId.orEmpty(),
            modelId = selection?.modelId.orEmpty(),
            routingRevision = routingRevision,
        )
        return StoryboardRequest(
            book = book,
            chapterIndex = chapterIndex,
            chapterTitle = chapterTitle,
            contentHash = contentHash,
            cacheKey = cacheKey,
            identityCacheKey = identityCacheKey,
            expressiveCacheKey = expressiveCacheKey,
            mode = mode,
            selection = selection,
            charactersHash = charactersHash(enabledCharacters),
            multiRoleEngineId = multiRoleEngineId,
            storyboardCapabilities = storyboardCapabilities,
            paragraphs = paragraphs,
            characters = enabledCharacters,
            castRoles = knownCastRoles,
            units = buildUnifiedCandidateUnits(paragraphs, chapterTitle),
            routingRevision = routingRevision,
            englishSource = englishSource,
        )
    }

    /** Shared source boundary scanner; language conventions adapt within this layer, never by TTS engine. */
    internal fun buildUnifiedCandidateUnits(paragraphs: List<ContextParagraph>, chapterTitle: String? = null): List<CandidateUnit> =
        buildCandidateUnits(paragraphs, basic = true, chapterTitle = chapterTitle, preserveNestedQuotes = true)

    internal fun buildCandidateUnits(
        paragraphs: List<ContextParagraph>,
        basic: Boolean = false,
        chapterTitle: String? = null,
        preserveNestedQuotes: Boolean = false,
    ): List<CandidateUnit> {
        val heading = chapterTitle?.trim()?.takeIf(String::isNotEmpty)
        val body = if (basic && heading != null && paragraphs.firstOrNull()?.text?.trim() == heading) {
            paragraphs.drop(1)
        } else paragraphs
        val asides = if (basic) buildMap {
            for (paragraph in body) {
                val notes = StoryboardNarrationEvidence.editorialAsideRanges(paragraph.text)
                if (notes.isNotEmpty()) put(paragraph.paragraphIndex, notes)
            }
        } else emptyMap()
        // Skip notes during delimiter matching while keeping each offset in the original paragraph.
        val scanningParagraphs = if (asides.isEmpty()) body else body.map { paragraph ->
            val notes = asides[paragraph.paragraphIndex] ?: return@map paragraph
            val chars = paragraph.text.toCharArray()
            notes.forEach { chars.fill(' ', it.first, it.last + 1) }
            paragraph.copy(text = chars.concatToString())
        }
        val texts = scanningParagraphs.associate { it.paragraphIndex to it.text }
        val englishProse by lazy { BasicStoryboardProtocol.isEnglishSource(scanningParagraphs) }
        val hasClassicalDialogue = basic && scanningParagraphs.asSequence()
            .flatMap { paragraph -> classicalQuotedReport.findAll(paragraph.text) }.take(3).count() == 3
        val units = arrayListOf<CandidateUnit>()
        val quotePrefixes = mutableMapOf<Int, Int>()
        // A stage label must start with an uppercase letter, even in a bilingual chapter.
        val hasStageLabels = basic && scanningParagraphs.any { line ->
            line.text.firstOrNull { !it.isWhitespace() }?.isUpperCase() == true
        }
        val stagedDialogue = if (hasStageLabels) {
            StoryboardEnglishSpeechEvidence.labelledStageDialogue(scanningParagraphs)
        } else emptyMap()
        val dashDialogue = if (basic) BasicStoryboardSource.conventionalDashDialogue(scanningParagraphs) else emptyMap()
        if (basic) {
            addReadLetters(scanningParagraphs, texts, units, quotePrefixes)
            addReadIncompleteQuotes(scanningParagraphs, texts, units, quotePrefixes)
        }
        scanningParagraphs.forEachIndexed { position, paragraph ->
            val text = paragraph.text
            val freeStart = quotePrefixes.remove(paragraph.paragraphIndex) ?: 0
            val staged = stagedDialogue[paragraph.paragraphIndex]
            if (staged != null && freeStart == 0) {
                val (first, last) = staged.first() to staged.last()
                units += makeUnit(
                    kind = "labelled_stage_dialogue",
                    roleHint = "character",
                    ranges = staged,
                    textPreview = staged.joinToString("\n") { text.substring(it.start, it.end) },
                    cueBefore = contextBefore(texts, paragraph.paragraphIndex, first.start),
                    cueAfter = contextAfter(texts, paragraph.paragraphIndex, last.end),
                )
                return@forEachIndexed
            }
            val dashStart = dashDialogue[paragraph.paragraphIndex]?.takeIf { freeStart == 0 }
            val reopened = if (basic && freeStart == 0 && dashStart == null) {
                reopenedQuote(text, scanningParagraphs.getOrNull(position + 1)?.takeUnless { it.paragraphIndex in quotePrefixes })
            } else {
                null
            }
            val quoteStart = if (basic && freeStart == 0 && dashStart == null && reopened == null) {
                recoverStrayParagraphQuote(text, scanningParagraphs.getOrNull(position - 1)?.text) ?: freeStart
            } else freeStart
            val quoteSpans = when {
                dashStart != null -> listOf(UnitSpan(dashStart, text.trimEnd().length, "dash_dialogue", "character"))
                reopened != null -> listOf(reopened.first)
                basic -> {
                    val quoteText = if ('\'' in text && englishProse) {
                        StoryboardEnglishQuotes.normalizeAsciiSingleQuotes(text)
                    } else text
                    findQuoteSpans(quoteText, quoteStart, basic, sourceText = text, preserveNested = preserveNestedQuotes).flatMap { splitExchangedReplies(text, it) }
                }
                else -> findQuoteSpans(text, freeStart, basic, preserveNested = preserveNestedQuotes)
            }
            quoteSpans.forEach { span ->
                val continuation = if (reopened != null) {
                    listOf(reopened.second)
                } else if (basic && span.kind == "quote_unclosed") {
                    val lead = text.take(span.start).ifBlank { scanningParagraphs.getOrNull(position - 1)?.text.orEmpty() }
                    val open = text[span.start]
                    val continuedEnglish = if (open in "\"“" && englishProse) {
                        StoryboardEnglishQuotes.reopenedRanges(
                            scanningParagraphs, position, span.start, span.end,
                        ) { line, start, delimiter -> findNextQuoteClose(line, start, delimiter, recoverNested = true) }
                    } else emptyList()
                    continuedEnglish.ifEmpty { continuedQuoteRanges(
                        scanningParagraphs, position, open, performedVoiceLead.containsMatchIn(lead.trimEnd().takeLast(90)),
                    ) }.ifEmpty {
                        quotedRecitalContinuation(scanningParagraphs, position, span)
                    }.takeUnless { ranges -> ranges.any { it.paragraphIndex in quotePrefixes } }.orEmpty()
                } else {
                    emptyList()
                }
                continuation.forEach { quotePrefixes[it.paragraphIndex] = it.end }
                val ranges = listOf(TextRange(paragraph.paragraphIndex, span.start, span.end)) + continuation
                val preview = ranges.joinToString("\n") { texts.getValue(it.paragraphIndex).substring(it.start, it.end) }
                val roleHint = if (basic || span.kind == "bracket") span.roleHint
                    else quoteRoleHint(text, span.start, span.end)
                units += makeUnit(
                    kind = when {
                        roleHint == "narrator" -> "quote_reference"
                        continuation.isNotEmpty() -> "quote"
                        else -> span.kind
                    },
                    roleHint = roleHint,
                    ranges = ranges,
                    textPreview = preview,
                    cueBefore = contextBefore(texts, paragraph.paragraphIndex, span.start),
                    cueAfter = ranges.last().let { contextAfter(texts, it.paragraphIndex, it.end) }
                )
            }
            val authoredEpilogue = hasClassicalDialogue && position == scanningParagraphs.lastIndex &&
                writtenClassicalEpilogue.containsMatchIn(text.trimStart())
            val colonSpans = if (authoredEpilogue) emptyList()
                else findColonUnits(text, quoteSpans, basic, quoteStart, hasClassicalDialogue)
            colonSpans.forEach { originalSpan ->
                val oralEnd = if (basic && originalSpan.kind == "dialogue_colon" && originalSpan.aside == null) {
                    StoryboardUnquotedVoiceEvidence.translationStartsAfter(text, originalSpan.start, originalSpan.end)
                } else null
                val span = oralEnd?.let { originalSpan.copy(end = it) } ?: originalSpan
                val ranges = span.aside?.let { aside ->
                    listOf(
                        TextRange(paragraph.paragraphIndex, span.start, aside.first),
                        TextRange(paragraph.paragraphIndex, aside.last + 1, span.end),
                    )
                } ?: listOf(TextRange(paragraph.paragraphIndex, span.start, span.end))
                val preview = ranges.joinToString("\n") { text.substring(it.start, it.end) }
                units += makeUnit(
                    kind = span.kind,
                    roleHint = span.roleHint,
                    ranges = ranges,
                    textPreview = preview,
                    cueBefore = contextBefore(texts, paragraph.paragraphIndex, span.start),
                    cueAfter = contextAfter(texts, paragraph.paragraphIndex, span.end)
                )
            }
        }
        if (basic) {
            BasicStoryboardSource.supplementalUnits(scanningParagraphs, units).forEach { (ranges, kind, roleHint) ->
                val first = ranges.first()
                val last = ranges.last()
                units += makeUnit(
                    kind, roleHint, ranges,
                    ranges.joinToString("\n") { texts.getValue(it.paragraphIndex).substring(it.start, it.end) },
                    contextBefore(texts, first.paragraphIndex, first.start),
                    contextAfter(texts, last.paragraphIndex, last.end),
                )
            }
        }
        val candidates = if (asides.isEmpty()) units else {
            val original = paragraphs.associate { it.paragraphIndex to it.text }
            units.mapNotNull { unit ->
                val ranges = unit.ranges.flatMap { range ->
                    val notes = asides[range.paragraphIndex] ?: return@flatMap listOf(range)
                    rangesAroundEditorialAsides(range, notes)
                }
                if (ranges.isEmpty()) null else makeUnit(
                    unit.kind, unit.roleHint, ranges,
                    ranges.joinToString("\n") { original.getValue(it.paragraphIndex).substring(it.start, it.end) },
                    unit.cueBefore, unit.cueAfter,
                )
            }
        }
        return candidates.sortedWith(compareBy<CandidateUnit> {
            it.ranges.firstOrNull()?.paragraphIndex ?: 0
        }.thenBy {
            it.ranges.firstOrNull()?.start ?: 0
        }.thenBy {
            it.ranges.firstOrNull()?.end ?: 0
        })
    }

    private fun splitExchangedReplies(text: String, span: UnitSpan): List<UnitSpan> {
        val original = listOf(span)
        if (span.kind != "quote" || span.end - span.start !in 28..220 ||
            !conversationStillInProgress.containsMatchIn(text.drop(span.end).take(14))
        ) return original
        val content = text.substring(span.start + 1, span.end - 1)
        if (content.any { it in "“”「」『』\"" }) return original
        val report = embeddedRejoinder.findAll(content).singleOrNull() ?: return original
        val before = content.take(report.range.first)
        val reply = content.drop(report.range.last + 1)
        if (!requestsAnException.containsMatchIn(before) || !respondsToBothParticipants.containsMatchIn(reply)) return original
        return listOf(span.copy(end = span.start + 1 + report.range.first),
            span.copy(start = span.start + 2 + report.range.last))
    }

    private val conversationStillInProgress = Regex("""^(?:正[说說][话話][间間]|正[谈談][话話][间間]|[说說][话話][间間]|正[说說][着著])""")
    private val embeddedRejoinder = Regex(
        """(?<=[。！？!?])[\p{sc=Han}·]{2,8}?(?:[答问問](?:道|曰)?|[说說](?:道)?|道)[，,](?=(?:如何|怎[么麼]能|哪[能里裡]|不行|不能|不成))""",
    )
    private val requestsAnException = Regex(
        """(?:能不能|能否|可否|可能|可不可以|[还還]能)[^。！？!?]{0,15}(?:求|[请請]|通融|少|[减減])""",
    )
    private val respondsToBothParticipants = Regex("""(?:你|您)[^。！？!?]{3,100}我""")

    private fun rangesAroundEditorialAsides(range: TextRange, notes: List<IntRange>): List<TextRange> = buildList {
        var start = range.start
        for (note in notes) {
            if (note.last < start) continue
            if (note.first >= range.end) break
            if (start < note.first) add(range.copy(start = start, end = note.first))
            start = note.last + 1
        }
        if (start < range.end) add(range.copy(start = start))
    }


    private fun addReadLetters(
        paragraphs: List<ContextParagraph>,
        texts: Map<Int, String>,
        units: MutableList<CandidateUnit>,
        quotePrefixes: MutableMap<Int, Int>,
    ) {
        for ((position, intro) in paragraphs.withIndex()) {
            if (intro.paragraphIndex in quotePrefixes) continue
            val who = letterReaderInNarration(intro.text) ?: continue
            val readerEnds = Regex("^\\s*" + Regex.escape(who) +
                "(?:喜[欢歡]得|高[兴興]得|跳了起来|跳了起來|念完|[读讀]完|念罢|念罷|抬起[头頭]|放下信)")
            val last = (position + 2..minOf(position + 7, paragraphs.lastIndex)).firstOrNull { at ->
                letterFarewell.containsMatchIn(paragraphs[at - 1].text.trimEnd()) &&
                    readerEnds.containsMatchIn(paragraphs[at].text)
            } ?: continue
            val content = paragraphs.subList(position + 1, last)
            if (content.any { it.text.isBlank() || it.text.any(quotePairs::containsKey) } ||
                content.sumOf { it.text.length } > 600
            ) continue
            content.forEach { quotePrefixes[it.paragraphIndex] = it.text.length }
            val ranges = content.map { TextRange(it.paragraphIndex, 0, it.text.length) }
            units += makeUnit(
                kind = "read_letter",
                roleHint = "character",
                ranges = ranges,
                textPreview = content.joinToString("\n") { it.text },
                cueBefore = contextBefore(texts, ranges.first().paragraphIndex, 0),
                cueAfter = contextAfter(texts, ranges.last().paragraphIndex, ranges.last().end),
            )
        }
    }

    private fun addReadIncompleteQuotes(
        paragraphs: List<ContextParagraph>,
        texts: Map<Int, String>,
        units: MutableList<CandidateUnit>,
        quotePrefixes: MutableMap<Int, Int>,
    ) {
        for ((position, lead) in paragraphs.withIndex()) {
            if (lead.paragraphIndex in quotePrefixes || incompleteQuoteReader(lead.text) == null) continue
            val ranges = arrayListOf<TextRange>()
            for (next in position + 1..minOf(position + 3, paragraphs.lastIndex)) {
                val paragraph = paragraphs[next]
                val text = paragraph.text.trimEnd()
                val start = text.indexOfFirst { !it.isWhitespace() }
                if (paragraph.paragraphIndex in quotePrefixes || start < 0 || text.length - start > 100 ||
                    text.any(quotePairs::containsKey)
                ) break
                val close = text.indexOfFirst { it == '”' || it == '」' || it == '』' }
                if (close >= 0 && close != text.lastIndex) break
                ranges += TextRange(paragraph.paragraphIndex, start, text.length)
                if (close < 0) continue
                val first = ranges.first()
                ranges.forEach { quotePrefixes[it.paragraphIndex] = it.end }
                units += makeUnit(
                    kind = "read_incomplete_quote", roleHint = "character", ranges = ranges,
                    textPreview = ranges.joinToString("\n") {
                        texts.getValue(it.paragraphIndex).substring(it.start, it.end)
                    },
                    cueBefore = contextBefore(texts, first.paragraphIndex, first.start),
                    cueAfter = contextAfter(texts, paragraph.paragraphIndex, text.length),
                )
                break
            }
        }
    }

    private val introducesIncompleteReadAloud = Regex(
        """(?:^|[，,。！？!?])(女老[师師]|男老[师師]|老[师師]|[教敎]授|教[员員]|班[长長]|[领領][读讀]人)""" +
            """[^。！？：“”]{0,60}[，,]?(?:[读讀][着著]|念[着著]|念道|[读讀]道|朗[读讀])[：:]\s*$""",
    )

    internal fun incompleteQuoteReader(text: String): String? =
        introducesIncompleteReadAloud.find(text.trimEnd())?.groupValues?.get(1)

    internal fun letterReaderInNarration(text: String): String? =
        opensLetterToRead.find(text.trimEnd())?.groupValues?.get(1)

    internal fun unitRangesForParagraph(
        paragraphIndex: Int,
        units: Collection<CandidateUnit>,
    ): List<Pair<CandidateUnit, TextRange>> = buildList {
        units.forEach { unit ->
            unit.ranges.forEach { range ->
                if (range.paragraphIndex == paragraphIndex) add(unit to range)
            }
        }
    }.sortedBy { it.second.start }

    private val bracketedMessage = Regex("【[^【】]{1,360}】")

    private fun findQuoteSpans(
        text: String,
        freeStart: Int,
        recoverInvertedOpening: Boolean,
        sourceText: String = text,
        preserveNested: Boolean = false,
    ): List<UnitSpan> {
        val spans = arrayListOf<UnitSpan>()
        val nestedEnds = if (preserveNested) UnifiedStoryboardProtocol.nestedQuoteEnds(text) else emptyMap()
        val firstText = text.indexOfFirst { !it.isWhitespace() }
        var index = freeStart
        if (recoverInvertedOpening && firstText >= freeStart && text[firstText].isUpperCase()) {
            StoryboardEnglishSpeechEvidence.leadingSpeechMissingOpening(text, firstText)?.let { end ->
                spans += UnitSpan(firstText, end, "quote", "character")
                index = end
            }
        }
        while (index < text.length) {
            val open = text[index]
            // 只标出范围。系统播报、屏幕文字或普通术语由分镜模型区分。
            if (open == '【') {
                val bracket = bracketedMessage.matchAt(text, index)
                if (bracket != null) {
                    index = bracket.range.last + 1
                    spans += UnitSpan(bracket.range.first, index, "bracket", "character")
                    continue
                }
            }
            if (recoverInvertedOpening && open in asymmetricQuoteOpeners) {
                val paragraphStart = index == firstText
                val afterSentence = index > 0 && text[index - 1] in "。！？!?"
                val afterReport = !paragraphStart && !afterSentence &&
                    invertedSpeechReport.containsMatchIn(text.substring((index - 22).coerceAtLeast(freeStart), index))
                if (paragraphStart || afterSentence || afterReport) {
                    val close = findQuoteDelimiter(text, open, index + 1)
                    val normalOpen = text.indexOf(asymmetricQuoteOpeners.getValue(open), index + 1)
                    if (close > index + 1 && normalOpen !in index + 1 until close) {
                        val thought = afterSentence && brokenInlineThought(text, index, close)
                        val reported = afterReport && close - index in 3..125 && text[close - 1] in "。！？!?" &&
                            (index + 1 until close).any { text[it].isLetterOrDigit() }
                        if (thought || reported || paragraphStart && text.substring(index + 1, close).any(Char::isLetterOrDigit)) {
                            spans += UnitSpan(index, close + 1, "quote", if (thought) "thought" else "character")
                            index = close + 1
                            continue
                        }
                    }
                }
            }
            if (open !in quotePairs || open == '‘' && sourceText[index] == open &&
                StoryboardEnglishQuotes.isElidedOpening(text, index, recoverInvertedOpening)
            ) {
                index++
                continue
            }
            val account = if (recoverInvertedOpening && open in "“「") BasicStoryboardSource.inlineOralAccount(text, index) else null
            if (account != null) {
                spans += UnitSpan(index, account.quotedTurns.first().first, "inline_oral_account", "character", accountEnd = account.end)
                for (quote in account.quotedTurns) {
                    spans += UnitSpan(quote.first, quote.last + 1, "inline_oral_dialogue", "character")
                }
                index = account.end
                continue
            }
            val close = nestedEnds[index] ?: findNextQuoteClose(text, index + 1, open, recoverInvertedOpening)
            if (close < 0) {
                val thoughtBoundary = if (recoverInvertedOpening && index == firstText) {
                    thoughtReportAfterMissingClose.find(text, index + 1)?.range?.first
                        ?.takeIf { it - index in 6..150 }
                } else null
                spans += if (thoughtBoundary == null) UnitSpan(index, text.length, "quote_unclosed", "character")
                    else UnitSpan(index, thoughtBoundary, "quote", "thought")
                break
            }
            if (recoverInvertedOpening && open == '‘' && text[close] == open) {
                val reportStart = StoryboardEnglishSpeechEvidence.missingQuoteCloseBeforeReport(text, index + 1, close)
                if (reportStart != null) {
                    spans += UnitSpan(index, reportStart, "quote", "character")
                    index = close
                    continue
                }
                val previousEnd = spans.lastOrNull()?.end
                if (previousEnd != null && StoryboardEnglishQuotes.isReportedElision(text, previousEnd, index, close)) {
                    spans += UnitSpan(index, text.trimEnd().length, "quote", "character")
                    break
                }
            }
            if (recoverInvertedOpening && open != '"') {
                val newOpening = text.indexOf(open, index + 1)
                val thoughtEnd = if (newOpening in index + 1..close) {
                    thoughtEndBeforeNewQuotation(text, index, newOpening, open)
                } else null
                if (thoughtEnd != null) {
                    spans += UnitSpan(index, thoughtEnd, "quote", "thought")
                    index = thoughtEnd
                    continue
                }
            }
            val boundary = if (recoverInvertedOpening && index !in nestedEnds) {
                val nextOpening = if (open in "「『") text.indexOf(open, index + 1) else -1
                val expectedClose = quotePairs.getValue(open)
                val attemptedClose = if (nextOpening in index + 1 until close &&
                    text.count { it == open } > text.count { it == expectedClose }
                ) nextOpening else close
                endAfterBrokenQuotation(text, index, attemptedClose, open)
                    ?: endAfterEmbeddedTerm(text, index, close, open)
            } else null
            val end = boundary ?: (close + 1)
            spans += UnitSpan(index, end, "quote", "character")
            index = end
            if (recoverInvertedOpening && open == '‘' && boundary == null && text[close] == '’') {
                val strandedClose = findQuoteDelimiter(text, '’', end)
                if (strandedClose - end in 8..360 && findQuoteDelimiter(text, '‘', end) !in end until strandedClose) {
                    val resumedStart = StoryboardEnglishSpeechEvidence.resumedQuoteWithoutOpening(text, end, strandedClose)
                    if (resumedStart != null) {
                        spans += UnitSpan(resumedStart, strandedClose + 1, "english_reported_continuation", "character")
                        index = strandedClose + 1
                    }
                }
            }
        }
        return spans
    }

    private fun brokenInlineThought(text: String, open: Int, close: Int): Boolean {
        if (close - open !in 12..140 || !brokenThoughtStarts.matchesAt(text, open + 1) ||
            text[close - 1] !in "。！？!?"
        ) return false
        val before = text.substring((open - 70).coerceAtLeast(0), open)
        val after = text.substring(close + 1).trimStart()
        return inferredThoughtBeforeMissingOpening.containsMatchIn(before) &&
            returnsToThirdPersonAfterThought.containsMatchIn(after)
    }

    private val invertedSpeechReport = Regex("""(?:[说說问問答喊叫喝](?:道|曰)?|道|曰)[：:]?\s*$""")
    private val brokenThoughtStarts = Regex("""我(?:[纵縱]然|即使|既然|倘若|若|[现現]在|[还還]是|[怎豈岂])""")
    private val inferredThoughtBeforeMissingOpening = Regex(
        """(?:一[见見]|一看|想到|[闻聞]言|一听|一聽)(?:便|已|才)?(?:知道|知|[认認]出|料想|猜到|明白)[^“”「」]{3,59}[。！？!?]$""",
    )
    private val returnsToThirdPersonAfterThought = Regex(
        """^(?:于是|於是|随后|隨後|当下|當下|片刻后|片刻後|少顷|少頃|接[着著])[\u3400-\u9fff]{2,14}""",
    )

    private val immediateThoughtReport = Regex(
        """(?:[他她]|[\p{sc=Han}·]{2,12}?)(?:一[边邊])?(?:(?:在)?心[中里裏裡]|暗暗|暗自|默默)?""" +
            """(?:想(?:[着著道])?|暗[道忖]|思[忖索])[，,：:]\s*$""",
    )
    private val thirdPersonResumesAfterThought = Regex(
        """(?<=[。！？!?])(?:于是|於是|因此|[随隨]后|隨後|接[着著]|[这這][时時]|当下|當下|然而)""" +
            """[他她](?:(?:又|便|就|才|却|卻|立刻|[马馬]上)){0,2}(?:把|[将將]|[转轉]身|[抬低]起?[头頭]|收起|站起|走到)""",
    )
    private val audibleAfterClosedQuote = Regex(
        """^\s*(?:[他她]|[\p{sc=Han}·]{2,10}?)(?:[对對向朝][\p{sc=Han}·]{1,12}?)?""" +
            """(?:[低轻輕高]声|[低輕高]聲)?(?:[说說问問答喊叫](?:道|了[一声聲]+)?|道)[，,。！？!?；;]""",
    )

    private fun thoughtEndBeforeNewQuotation(text: String, start: Int, next: Int, open: Char): Int? {
        val lead = text.substring((start - 34).coerceAtLeast(0), start)
        if (!immediateThoughtReport.containsMatchIn(lead)) return null
        val close = quotePairs.getValue(open)
        if (text.count { it == open } <= text.count { it == close }) return null
        val gap = text.substring(start + 1, next)
        val transition = thirdPersonResumesAfterThought.find(gap) ?: return null
        if (transition.range.first !in 6..180) return null
        val nextClose = text.indexOf(close, next + 1)
        if (nextClose <= next + 1 || text.indexOf(open, next + 1) in next + 1 until nextClose) return null
        val before = gap.substring(transition.range.first).trimEnd()
        val after = text.substring(nextClose + 1).take(42)
        if (!freshAudibleReport.containsMatchIn(before) && !audibleAfterClosedQuote.containsMatchIn(after)) return null
        return start + 1 + transition.range.first
    }

    private val thoughtReportAfterMissingClose = Regex(
        """(?<=[。！？!?…])(?:在[^，,。！？“”]{2,16}[，,])?[他她](?:[在於于]心[中里裏]|暗暗|默默)(?:地)?(?:想|思索)(?:[着著了道])?[，,。]""",
    )
    private val narrativeAfterMissingClose = Regex(
        """(?<=[。！？!?])\s*(?:口(?:[里裏裡头頭])?(?:虽|雖)(?:如此|[这這]样)[说說]|[说說]完(?:[这這][句番][话話])?[,，]|[话話]音(?:一落|[刚剛]落)[,，])""",
    )
    private val nextSpeakerAfterMissingClose = Regex(
        """(?<=[。！？!?])[ 　]*(?![我你您他她它])([\p{sc=Han}·]{2,7}?)(?:又|便)?(?:[说說问問答]道|[笑叹嘆告问問答][曰云雲]|道)[：:]\s*$""",
    )
    private val narrativePerception = Regex(
        """^\s*(?![我你您他她它])([\p{sc=Han}·]{2,7}?)(?:[闻聞]得|[听聽][得到见見]|看[到见見]|[见見]到|望[见見])""",
    )
    private val writtenSourceCitedInNarration = Regex(
        """(?:[书書]中|[书書]上|[圣聖]人|古人|俗[话話]|常言)(?:[说說讲講]|道)(?:得好)?$""",
    )

    private fun recoverStrayParagraphQuote(text: String, previous: String?): Int? {
        val start = text.indexOfFirst { !it.isWhitespace() }
        val open = text.getOrNull(start) ?: return null
        if (open !in "「“") return null
        val firstSpeech = text.indexOf(open, start + 1)
        if (firstSpeech - start !in 16..260) return null
        val lead = text.substring(start + 1, firstSpeech)
        val observer = narrativePerception.find(lead)?.groupValues?.get(1) ?: return null
        val report = nextSpeakerAfterMissingClose.find(lead) ?: return null
        if (report.groupValues[1] == observer || firmSentenceEnd.findAll(lead).take(2).count() < 2) return null
        val narration = lead.take(report.range.first)
        if (narration.indices.any { i -> narration[i] in "：:" &&
                !writtenSourceCitedInNarration.containsMatchIn(narration.substring(previousBoundary(narration, i), i))
            }
        ) return null
        val close = quotePairs.getValue(open)
        if (lead.any { it in quotePairs || it in asymmetricQuoteOpeners } ||
            text.count { it == open } != text.count { it == close } + 1
        ) return null
        if (previous != null && (previous.trimEnd().lastOrNull() in listOf('：', ':') ||
                previous.count { it == open } > previous.count { it == close })
        ) return null
        val firstClose = text.indexOf(close, firstSpeech + 1)
        if (firstClose < 0 || text.indexOf(open, firstSpeech + 1) in firstSpeech + 1 until firstClose) return null
        val secondSpeech = text.indexOf(open, firstClose + 1)
        if (secondSpeech - firstClose !in 4..24 || text.indexOf(close, secondSpeech + 1) < 0) return null
        val replyLead = "。" + text.substring(firstClose + 1, secondSpeech)
        return firstSpeech.takeIf { nextSpeakerAfterMissingClose.find(replyLead)?.groupValues?.get(1) == observer }
    }

    private val speechReportBeforeOpening = Regex("""(?:[说說问問答]道|[奏禀稟][曰云雲道]|道|曰)[：:]\s*$""")
    private val freshAudibleReport = Regex(
        """(?:[低轻輕高]低?|[急疾]忙|才|便|突然|[这這]时)?(?:[念吟诵誦]道|[说說问問答叫喊]道|[开開]口(?:[说說问問]|道)|朗[读讀])\s*[：:]\s*$""",
    )

    private fun endAfterBrokenQuotation(text: String, opening: Int, other: Int, open: Char): Int? {
        if (other <= opening + 1 || text[other] != open || open == '"') return null
        val proposed = text.substring(opening + 1, other)
        val narrative = narrativeAfterMissingClose.find(proposed)?.takeIf { freshAudibleReport.containsMatchIn(proposed) }
        val resumption = narrative ?: nextSpeakerAfterMissingClose.find(proposed)
            ?.takeIf { speechReportBeforeOpening.containsMatchIn(text.substring((opening - 26).coerceAtLeast(0), opening)) }
            ?: return null
        if (resumption.range.first !in 4..135 ||
            text.indexOf(quotePairs.getValue(open), other + 1) < 0
        ) return null
        return opening + 1 + resumption.range.first
    }


    private val introducesQuotedTerm = Regex("""(?:所[称稱引]|所[谓謂]|[术術][语語]|借用|引用|[说說]到的)$""")
    private val quotedTermSentenceEnd = Regex("""^(?:的|之)(?:[意义義]|意思|[说說]法|[词詞][义義]|用法)[。！？!?]""")
    private val newSpeakerAfterTerm = Regex(
        """^[\p{sc=Han}·]{2,12}(?:[^。！？!?「」『』“”]{0,35})?(?:[问問答说說][道曰]|[发發][问問]|[回答应應]|[奏禀稟]道)[：:]$""",
    )

    private fun endAfterEmbeddedTerm(text: String, opening: Int, closer: Int, open: Char): Int? {
        if (closer - opening !in 7..210 || text.getOrNull(closer) != quotePairs[open]) return null
        val nested = text.lastIndexOf(open, closer - 1)
        if (nested - opening < 5 || closer - nested !in 2..19 ||
            !introducesQuotedTerm.containsMatchIn(text.substring(opening + 1, nested).takeLast(16)) ||
            (nested + 1 until closer).any { !text[it].isLetterOrDigit() }
        ) return null
        val after = quotedTermSentenceEnd.find(text.substring(closer + 1).take(15)) ?: return null
        val end = closer + after.value.length + 1
        val next = text.indexOf(open, end)
        if (next - end !in 4..55 || !newSpeakerAfterTerm.matches(text.substring(end, next).trim())) return null
        return end
    }

    private fun reopenedQuote(text: String, next: ContextParagraph?): Pair<UnitSpan, TextRange>? {
        if (next == null) return null
        val start = text.indexOfFirst { !it.isWhitespace() }
        val open = text.getOrNull(start) ?: return null
        if (open !in "“‘「『" || next.text.firstOrNull { !it.isWhitespace() } != open) return null
        val closer = quotePairs.getValue(open)
        var depth = 1
        var nested = false
        for (i in start + 1 until text.length) {
            if (open == '‘' && isApostrophe(text, i)) continue
            when (text[i]) {
                open -> {
                    nested = true
                    depth++
                }
                closer -> if (--depth == 0) return null
            }
        }
        if (!nested || depth != 1 || text.trimEnd().lastOrNull() !in listOf('。', '！', '？', '.', '!', '?', '…')) {
            return null
        }
        val nextStart = next.text.indexOf(open)
        val nextEnd = findNextQuoteClose(next.text, nextStart + 1, open, recoverNested = true)
        if (nextEnd <= nextStart + 1 || next.text.getOrNull(nextEnd) != closer ||
            next.text[nextEnd - 1] !in "。！？，!?…" || next.text.substring(nextEnd + 1).isNotBlank()
        ) return null
        return UnitSpan(start, text.length, "quote", "character") to TextRange(next.paragraphIndex, nextStart, nextEnd + 1)
    }

    private val performedVoiceLead = Regex(
        """(?:唱|哼|吟|朗[诵誦])(?:[着著道起了]|了起来|了起來)?\s*[：:]$""",
    )
    private val endingVocalEllipsis = Regex("[…⋯.]{2,}")

    private fun continuedQuoteRanges(
        paragraphs: List<ContextParagraph>,
        position: Int,
        open: Char,
        performed: Boolean,
    ): List<TextRange> {
        val closer = quotePairs.getValue(open)
        val ranges = arrayListOf<TextRange>()
        for (nextPosition in position + 1 until paragraphs.size) {
            val (paragraphIndex, text) = paragraphs[nextPosition]
            val quote = text.indices.firstOrNull { index ->
                (text[index] == closer || text[index] in quotePairs) && !isApostrophe(text, index)
            } ?: -1
            if (quote < 0) {
                if (text.none(Char::isLetterOrDigit)) return emptyList()
                ranges += TextRange(paragraphIndex, 0, text.length)
                continue
            }
            val end = when {
                text[quote] == closer -> quote
                text[quote] == open || text.take(quote).none(Char::isLetterOrDigit) -> return emptyList()
                else -> nestedContinuationClose(text, quote, open) ?: return emptyList()
            }
            val beforeClose = text.take(end)
            val endsWithVocalEllipsis = performed && ranges.isNotEmpty() &&
                endingVocalEllipsis.matches(beforeClose.trim()) && text.drop(end + 1).isBlank()
            if (!endsWithVocalEllipsis && beforeClose.none(Char::isLetterOrDigit)) return emptyList()
            ranges += TextRange(paragraphIndex, 0, end + 1)
            return ranges
        }
        return emptyList()
    }

    private fun nestedContinuationClose(text: String, first: Int, outer: Char): Int? {
        val close = quotePairs.getValue(outer)
        val prefix = text.take(first)
        if (freshAudibleReport.containsMatchIn(prefix)) return null
        var cursor = first
        while (cursor < text.length) {
            val quote = text[cursor]
            if (quote == close) return cursor
            if (quote == outer) return null
            if (quote in quotePairs) {
                val end = findQuoteDelimiter(text, quotePairs.getValue(quote), cursor + 1)
                if (end <= cursor + 1 || end - cursor > 120 || text.substring(cursor + 1, end).any {
                        it in quotePairs || it == close
                    }) return null
                cursor = end
            }
            cursor++
        }
        return null
    }

    private fun quotedRecitalContinuation(
        paragraphs: List<ContextParagraph>,
        position: Int,
        span: UnitSpan,
    ): List<TextRange> {
        val line = paragraphs[position].text
        if (!directRecital.containsMatchIn(line.substring(span.start, span.end).trimEnd())) return emptyList()
        val quotation = paragraphs.getOrNull(position + 1) ?: return emptyList()
        val next = paragraphs.getOrNull(position + 2)?.text.orEmpty().trimStart()
        if (quotation.text.length !in 18..800 || next.firstOrNull() != line[span.start] ||
            !recitedQuotation.matches(quotation.text.trim())
        ) return emptyList()
        return listOf(TextRange(quotation.paragraphIndex, 0, quotation.text.length))
    }

    private fun findNextQuoteClose(text: String, start: Int, open: Char, recoverNested: Boolean): Int {
        val fallback = quoteCloseCandidates[open].orEmpty()
            .map { findQuoteDelimiter(text, it, start) }.filter { it >= 0 }.minOrNull() ?: -1
        if (recoverNested && fallback >= start && open in "“‘" && text[fallback] == open) {
            inlineQuotedLabelClose(text, start, fallback, open)?.let { return it }
            if (open == '‘') StoryboardEnglishQuotes.closeAfterElision(text, fallback)?.let { return it }
        }
        if (recoverNested && open == '"' && text.getOrNull(fallback) == open) {
            StoryboardEnglishQuotes.nestedStraightTitleClose(text, start, fallback)?.let { return it }
        }
        if (!recoverNested || fallback < 0 || open == '"' ||
            (start until fallback).none { text[it] in quotePairs && text[it] !in listOf(open, '"') } ||
            text.indexOf(quotePairs.getValue(open), fallback + 1) < 0
        ) return fallback
        return balancedQuoteClose(text, start, open).takeIf { it > fallback } ?: fallback
    }

    private fun findQuoteDelimiter(text: String, delimiter: Char, start: Int): Int =
        if (delimiter == '‘' || delimiter == '’') StoryboardEnglishQuotes.findSingleQuote(text, delimiter, start)
        else text.indexOf(delimiter, start)

    private fun isApostrophe(text: String, index: Int): Boolean =
        text[index] in "‘’" && StoryboardEnglishQuotes.isApostrophe(text, index)

    private val anotherSpeechReport = Regex(
        """[。！？!?]\s*[\p{sc=Han}]{1,12}(?:[问問说說答]|[问問说說答]道|[开開]口道)$""",
    )

    private fun inlineQuotedLabelClose(text: String, start: Int, first: Int, open: Char): Int? {
        val close = quotePairs.getValue(open)
        val delimiters = charArrayOf(open, close)
        var previous = start
        var innerStart = first
        while (true) {
            val lead = text.substring(previous, innerStart).trimEnd()
            if (lead.lastOrNull()?.let { it in sentencePunctuation } == true || freshAudibleReport.containsMatchIn(lead) ||
                anotherSpeechReport.containsMatchIn(lead)
            ) return null
            val innerEnd = text.indexOfAny(delimiters, innerStart + 1)
            if (innerEnd - innerStart !in 2..32 || text[innerEnd] != close ||
                (innerStart + 1 until innerEnd).any { !text[it].isLetterOrDigit() && text[it] !in " ·-" }
            ) return null
            val next = text.indexOfAny(delimiters, innerEnd + 1)
            if (next < 0 || next - innerEnd > 240) return null
            if (text[next] == close) return next
            previous = innerEnd + 1
            innerStart = next
        }
    }

    private fun balancedQuoteClose(text: String, start: Int, open: Char): Int {
        val expected = ArrayDeque<Char>()
        expected.addLast(quotePairs.getValue(open))
        for (index in start until text.length) {
            val character = text[index]
            if (isApostrophe(text, index)) continue
            if (character == expected.last()) {
                expected.removeLast()
                if (expected.isEmpty()) return index
                continue
            }
            if (character in asymmetricQuoteOpeners) return -1
            val close = quotePairs[character] ?: continue
            if (close == expected.last() || character == '"' || expected.size >= 8) return -1
            expected.addLast(close)
        }
        return -1
    }

    private fun findColonUnits(
        text: String,
        quoteSpans: List<UnitSpan>,
        basic: Boolean,
        freeStart: Int,
        hasClassicalDialogue: Boolean,
    ): List<UnitSpan> {
        val results = arrayListOf<UnitSpan>()
        val quoteMask = BooleanArray(text.length)
        quoteSpans.forEach { span ->
            for (index in span.start until (span.accountEnd ?: span.end).coerceAtMost(text.length)) {
                if (index >= 0) quoteMask[index] = true
            }
        }
        if (basic) {
            val explicit = BasicStoryboardSource.framedMentalRanges(text, freeStart)
            val reflective = BasicStoryboardSource.sourceFirstPersonThoughts(text, freeStart)
            (explicit + reflective).forEach { span ->
                if (span.none { quoteMask[it] }) {
                    val kind = if (span in explicit) "framed_thought" else "thought_colon"
                    results += UnitSpan(span.first, span.last + 1, kind, "thought")
                    for (offset in span) quoteMask[offset] = true
                }
            }
        }
        var index = freeStart
        while (index < text.length) {
            if (quoteMask[index] || text[index] !in "：:") {
                index++
                continue
            }
            if (isRatioOrTimeColon(text, index)) {
                index++
                continue
            }
            val prefixStart = maxOf(freeStart, previousBoundary(text, index))
            val prefix = text.substring(prefixStart, index)
            val firstPersonThought = basic && BasicStoryboardSource.introducesFirstPersonThought(prefix)
            val classicalSpeech = hasClassicalDialogue && isClassicalSpeechLead(prefix)
            val roleHint = if (firstPersonThought || basic && BasicStoryboardSource.collectiveSilentPrayer(prefix)) {
                "thought"
            } else {
                colonRoleHint(prefix) ?: "character".takeIf {
                    classicalSpeech ||
                        basic && (traditionalDirectReport.matches(prefix.trim()) || participantsTellSomeone.matches(prefix.trim()))
                }
            }
            var speechStart = index + 1
            while (speechStart < text.length && text[speechStart].isWhitespace()) {
                speechStart++
            }
            if (roleHint == null || speechStart >= text.length || quoteMask[speechStart] || text[speechStart] in quotePairs) {
                index++
                continue
            }
            // Independently marked quotation ranges still delimit an unquoted turn.
            val limit = if (basic) {
                quoteSpans.firstOrNull { it.start >= speechStart }?.start ?: text.length
            } else {
                text.length
            }
            val aside = if (basic && roleHint == "character" && limit == text.length &&
                reportsDirectSpeech.matches(prefix.trim())
            ) speechAside(text, speechStart) else null
            val closingQuote = if (basic && roleHint == "character") {
                closingQuoteWithoutOpening(text, speechStart, limit)
            } else null
            var speechEnd = when {
                firstPersonThought -> firstPersonThoughtEnd(text, speechStart, limit)
                aside != null || roleHint == "thought" && !basic -> text.length
                closingQuote != null -> closingQuote
                classicalSpeech && roleHint == "character" -> classicalSpeechEnd(text, speechStart, limit)
                else -> minOf(nextSentenceEnd(text, speechStart), limit)
            }
            if (basic && speechEnd < limit && text[speechEnd] in asymmetricQuoteOpeners) speechEnd++
            if (speechEnd <= speechStart) {
                index++
                continue
            }
            results += UnitSpan(
                speechStart,
                speechEnd,
                when {
                    roleHint == "thought" -> "thought_colon"
                    classicalSpeech -> "unquoted_report_clause"
                    else -> "dialogue_colon"
                },
                roleHint,
                aside,
            )
            index = speechEnd
        }
        return results
    }

    private fun closingQuoteWithoutOpening(text: String, speechStart: Int, limit: Int): Int? {
        val closing = text.indexOfAny(charArrayOf('」', '』', '”'), speechStart)
        if (closing - speechStart !in 3..360 || closing >= limit || text[closing - 1] !in "。！？!?…") return null
        if (text.substring(speechStart, closing).any { it in quotePairs }) return null
        return closing + 1
    }

    private fun isClassicalSpeechLead(prefix: String): Boolean {
        val clause = prefix.trim().takeLast(44)
        return classicalSpokenLead.containsMatchIn(clause) && !classicalWrittenLead.containsMatchIn(clause)
    }

    private fun classicalSpeechEnd(text: String, start: Int, limit: Int): Int {
        var end = minOf(nextSentenceEnd(text, start), limit)
        repeat(3) {
            val next = minOf(nextSentenceEnd(text, end), limit)
            if (end == limit || next <= end || next - start > 220) return end
            val sentence = text.substring(end, next).trimStart()
            if (!classicalSpeechContinuing.containsMatchIn(sentence) || sentence.any { it in "：:" }) return end
            end = next
        }
        return end
    }

    private val classicalQuotedReport = Regex("""[曰云雲][：:]\s*[「『“]""")
    private val classicalSpokenLead = Regex("""(?:^|[。！？!?；;，,」』”])\s*[\p{sc=Han}·]{0,16}(?:曰|[云雲])$""")
    private val classicalWrittenLead = Regex(
        """(?:題|题|添|批|榜|[铭銘]|名|注|署|書|书|詩|诗|經|经|篇|卷|序|傳|传|碑|史|諺|谚|俗|古[语語]|文中|信中|某[書书]|所謂|所谓|舊說|旧说)(?:[中亦又]?)?(?:曰|[云雲])$""",
    )
    private val writtenClassicalEpilogue = Regex(
        """^[\p{sc=Han}·]{2,13}(?:[敘叙述撰]而?[歎嘆叹]|[撰著]後[記记]|[评評]曰)[曰]?[：:](?=[^“「『])""",
    )
    private val classicalSpeechContinuing = Regex("""^(?:若|苟|今|吾|予|汝|[尔爾]|君|卿|[况況]|且|但)""")

    private fun firstPersonThoughtEnd(text: String, start: Int, limit: Int): Int {
        var end = firmSentenceEnd.find(text, start)?.range?.last?.plus(1)?.coerceAtMost(limit) ?: limit
        while (end < limit && continuesFirstPersonThought.containsMatchIn(text.substring(end, limit).trimStart())) {
            end = firmSentenceEnd.find(text, end)?.range?.last?.plus(1)?.coerceAtMost(limit) ?: limit
        }
        return end
    }

    private fun speechAside(text: String, start: Int): IntRange? {
        if (text.length - start !in 35..500) return null
        val aside = explanatoryAside.findAll(text, start).singleOrNull() ?: return null
        val rest = text.substring(aside.range.last + 1).trimStart()
        if (aside.range.first - start < 5 || rest.firstOrNull() !in listOf('，', ',') ||
            firmSentenceEnd.find(rest)?.range?.last != rest.lastIndex
        ) return null
        return aside.range
    }

    private fun isRatioOrTimeColon(text: String, index: Int): Boolean {
        val before = text.getOrNull(index - 1)
        val after = text.getOrNull(index + 1)
        return before?.isDigit() == true && after?.isDigit() == true
    }

    private fun previousBoundary(text: String, index: Int): Int {
        var start = 0
        "。！？!?；;\n".forEach { char ->
            start = maxOf(start, text.lastIndexOf(char, startIndex = index - 1) + 1)
        }
        return start
    }

    private fun nextSentenceEnd(text: String, index: Int): Int {
        var cursor = index
        while (cursor < text.length) {
            if (text[cursor] in sentencePunctuation) {
                var end = cursor + 1
                while (end < text.length && text[end] in "。！？!?…") {
                    end++
                }
                return end
            }
            cursor++
        }
        return text.length
    }

    private val participantsTellSomeone = Regex(
        """^(?:我[们們]|咱[们們]|我[两兩二三四]人)(?:便|遂|就|又|一起|一同)?(?:告[诉訴]|[转轉]告|告知)[他她你您](?:[们們])?$""",
    )

    private fun colonRoleHint(prefix: String): String? {
        val value = prefix.trim().trim('“', '”', '‘', '’', '"', '\'', '，', ',', '。', ':', '：')
        if (value.isBlank() || value.length > 40) return null
        if (value == "系统" || value == "系統") return "character"
        if (thoughtCues.any { value.takeLast(16).contains(it) }) return "thought"
        if ((value.takeLast(16).contains("心里") || value.takeLast(16).contains("心中")) &&
            value.endsWith("想")
        ) return "thought"
        if (colonDialogueCues.any { value.takeLast(16).contains(it) }) return "character"
        return null
    }

    private fun looksLikeThought(text: String, start: Int, end: Int): Boolean {
        val before = text.substring(maxOf(0, start - 40), start)
        val after = text.substring(end, minOf(text.length, end + 40))
        return thoughtCues.any { before.contains(it) || after.contains(it) }
    }

    internal fun quoteRoleHint(text: String, start: Int, end: Int): String {
        if (looksLikeThought(text, start, end)) return "thought"
        if (looksLikeNarratedQuote(text, start, end)) return "narrator"
        return "character"
    }

    private fun looksLikeNarratedQuote(text: String, start: Int, end: Int): Boolean {
        if (start !in 0..text.length || end !in start..text.length) return false
        val prefix = text.substring(previousBoundary(text, start), start)
            .trim()
            .trimEnd('，', ',', '、')
        if (prefix.isBlank() || prefix.endsWith('：') || prefix.endsWith(':')) return false
        val nearbyPrefix = prefix.takeLast(28)
        if (narratedQuoteStrongCues.any(nearbyPrefix::contains)) return true
        val quotedLength = (end - start - 2).coerceAtLeast(0)
        return quotedLength <= 16 && narratedQuoteShortCues.any(nearbyPrefix::contains)
    }

    private fun contextBefore(
        paragraphs: Map<Int, String>,
        paragraphIndex: Int,
        start: Int,
        limit: Int = 120
    ): String {
        val current = paragraphs[paragraphIndex].orEmpty().take(start)
        val previous = paragraphs[paragraphIndex - 1].orEmpty()
        return (previous.takeLast(40) + "\n" + current).trim().takeLast(limit)
    }

    private fun contextAfter(
        paragraphs: Map<Int, String>,
        paragraphIndex: Int,
        end: Int,
        limit: Int = 120
    ): String {
        val current = paragraphs[paragraphIndex].orEmpty().drop(end)
        val next = paragraphs[paragraphIndex + 1].orEmpty()
        return (current + "\n" + next.take(40)).trim().take(limit)
    }

    internal fun makeUnit(
        kind: String,
        roleHint: String,
        ranges: List<TextRange>,
        textPreview: String,
        cueBefore: String,
        cueAfter: String
    ): CandidateUnit {
        val first = ranges.first()
        val last = ranges.last()
        val digest = MD5Utils.md5Encode(textPreview).take(8)
        return CandidateUnit(
            unitId = "u_${first.paragraphIndex}_${first.start}_${last.paragraphIndex}_${last.end}_${kind}_$digest",
            kind = kind,
            roleHint = roleHint,
            ranges = ranges,
            textPreview = textPreview,
            cueBefore = cueBefore,
            cueAfter = cueAfter
        )
    }

    private fun BookCharacter.toKnownCharacter(): KnownCharacter {
        val aliases = aliasesJson
            ?.let { GSON.fromJsonObject<List<String>>(it).getOrNull() }
            .orEmpty()
            .filter { it.isNotBlank() }
        return KnownCharacter(
            characterId = id,
            name = name,
            aliases = aliases,
            gender = gender,
            role = BookCharacter.RoleTag.assigned(roleTag).orEmpty()
        )
    }

    private fun BookTtsCastRole.toKnownCastRole(): KnownCastRole {
        val aliases = GSON.fromJsonObject<List<String>>(aliasesJson).getOrNull().orEmpty()
            .map(String::trim)
            .filter(String::isNotBlank)
            .distinct()
        val representativeTexts = GSON.fromJsonObject<List<String>>(representativeTextsJson).getOrNull().orEmpty()
            .map { it.trim().take(120) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(3)
        val evidenceItems = GSON.fromJsonObject<List<String>>(identityEvidenceJson).getOrNull().orEmpty()
            .map { it.trim().take(120) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(4)
        return KnownCastRole(
            castRoleId = id,
            name = name,
            aliases = aliases,
            gender = gender,
            identityState = identityState,
            nameType = nameType,
            identityEvidence = identityEvidence,
            genderEvidence = genderEvidence,
            chapterRange = if (firstChapterIndex == lastChapterIndex) {
                "${firstChapterIndex + 1}"
            } else {
                "${firstChapterIndex + 1}-${lastChapterIndex + 1}"
            },
            occurrenceCount = occurrenceCount,
            representativeTexts = representativeTexts,
            evidence = evidenceItems
        )
    }

    internal fun sanitizePerformanceContext(
        context: List<String>,
        targetText: String,
        enabled: Boolean
    ): List<String> {
        if (!enabled) return emptyList()
        val target = targetText.normalizeComparisonText()
        var remainingChars = 220
        return context.asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .filterNot {
                target.length >= 12 && target in it.normalizeComparisonText()
            }
            .distinct()
            .take(3)
            .mapNotNull { item ->
                if (remainingChars <= 0) return@mapNotNull null
                val sanitized = item.take(minOf(80, remainingChars)).trim()
                remainingChars -= sanitized.length
                sanitized.takeIf { it.isNotBlank() }
            }
            .toList()
    }

    internal fun sanitizePerformanceInstruction(
        instruction: String,
        targetText: String,
        enabled: Boolean
    ): String {
        if (!enabled) return ""
        val sanitized = instruction.trim().replace(Regex("\\s+"), " ")
        if (sanitized.length !in 2..40 || sanitized.none(Char::isLetter)) return ""
        val target = targetText.normalizeComparisonText()
        val normalizedInstruction = sanitized.normalizeComparisonText()
        if (target.isNotBlank() &&
            (target == normalizedInstruction || target.length >= 8 && target in normalizedInstruction)
        ) return ""
        return sanitized
    }

    private fun String.normalizeComparisonText(): String {
        return replace(Regex("[\\s“”‘’\\\"'，。！？!?；;：:、…—-]+"), "")
    }

    internal fun identityLinksFromAssignments(
        assignments: List<ModelUnitResult>,
        characters: List<BookCharacter>,
        castRoles: List<BookTtsCastRole>
    ): List<StoryboardIdentityLink> {
        if (assignments.isEmpty()) return emptyList()
        val characterIndex = characters.filter { it.id > 0L }.associateBy { it.id }
        val castRoleIndex = castRoles.filter { it.id > 0L }.associateBy { it.id }
        return assignments.mapNotNull { assignment ->
            if (assignment.nameType != StoryboardSegment.NameType.ALIAS ||
                assignment.identityEvidence != StoryboardSegment.Evidence.EXPLICIT ||
                assignment.confidence < 0.85f
            ) return@mapNotNull null
            val alias = assignment.characterName.trim()
            val targetName = when {
                assignment.characterId > 0L -> characterIndex[assignment.characterId]?.name
                assignment.castRoleId > 0L -> castRoleIndex[assignment.castRoleId]?.name
                else -> null
            }?.trim().orEmpty()
            val normalizedAlias = BookTtsCastingCoordinator.normalizeIdentityName(alias)
            if (targetName.isBlank() ||
                normalizedAlias.isBlank() ||
                normalizedAlias == BookTtsCastingCoordinator.normalizeIdentityName(targetName)
            ) return@mapNotNull null
            StoryboardIdentityLink(
                aliasName = alias,
                characterId = assignment.characterId.takeIf { it in characterIndex },
                castRoleId = assignment.castRoleId.takeIf { it in castRoleIndex },
                evidence = assignment.evidence.trim()
            )
        }.distinctBy { link ->
            Triple(
                BookTtsCastingCoordinator.normalizeIdentityName(link.aliasName),
                link.characterId,
                link.castRoleId
            )
        }
    }

    internal fun shouldKeepUnboundSpeaker(
        displayName: String,
        identityType: String,
        nameType: String
    ): Boolean = displayName.isNotBlank() && (
        identityType == StoryboardSegment.IdentityType.STABLE_CANDIDATE ||
            identityType == StoryboardSegment.IdentityType.PENDING ||
            identityType == StoryboardSegment.IdentityType.GUEST ||
            nameType == StoryboardSegment.NameType.PROPER_NAME ||
            nameType == StoryboardSegment.NameType.UNIQUE_TITLE ||
        nameType == StoryboardSegment.NameType.GENERIC_LABEL
        )

    internal fun normalizedUnboundIdentityType(identityType: String, nameType: String): String {
        val stableNameType = nameType == StoryboardSegment.NameType.PROPER_NAME ||
            nameType == StoryboardSegment.NameType.ALIAS ||
            nameType == StoryboardSegment.NameType.UNIQUE_TITLE
        if (identityType == StoryboardSegment.IdentityType.GUEST && stableNameType) {
            return StoryboardSegment.IdentityType.STABLE_CANDIDATE
        }
        return when (identityType) {
            StoryboardSegment.IdentityType.STABLE_CANDIDATE,
            StoryboardSegment.IdentityType.PENDING,
            StoryboardSegment.IdentityType.GUEST -> identityType
            else -> if (stableNameType) {
                StoryboardSegment.IdentityType.STABLE_CANDIDATE
            } else {
                StoryboardSegment.IdentityType.GUEST
            }
        }
    }

    internal fun resolvedSegmentType(assignment: ModelUnitResult?): StoryboardSegmentType {
        val roleType = assignment?.roleType
        val assignedOrClassifiedSpeaker = assignment?.status == "assigned" || assignment?.let {
            shouldKeepUnboundSpeaker(
                displayName = it.characterName,
                identityType = it.identityType,
                nameType = it.nameType
            )
        } == true
        return when {
            assignedOrClassifiedSpeaker && roleType == "character" ->
                StoryboardSegmentType.DIALOGUE
            assignedOrClassifiedSpeaker && roleType == "thought" ->
                StoryboardSegmentType.THOUGHT
            else -> StoryboardSegmentType.NARRATION
        }
    }

    internal fun StoryboardCache.toChapterStoryboard(): ChapterStoryboard {
        val assignmentMap = assignments.associateBy { it.unitId }
        val unitMap = units.associateBy { it.unitId }
        val paragraphSegments = paragraphs.associate { paragraph ->
            paragraph.paragraphIndex to buildSegmentsForParagraph(paragraph, unitMap, assignmentMap)
        }
        val storyboardScenes = buildScenes(
            paragraphs,
            paragraphSegments,
            scenes
        )
        return ChapterStoryboard(
            chapterTitle = chapterTitle,
            scenes = storyboardScenes,
            identityLinks = identityLinks,
            sourceCacheKey = key,
            sourceCacheRevision = generatedAt,
            sourceChapterIndex = chapterIndex
        )
    }

    private fun buildSegmentsForParagraph(
        paragraph: ContextParagraph,
        unitMap: Map<String, CandidateUnit>,
        assignmentMap: Map<String, ModelUnitResult>
    ): List<StoryboardSegment> {
        val paragraphRanges = unitRangesForParagraph(paragraph.paragraphIndex, unitMap.values)
        val segments = arrayListOf<StoryboardSegment>()
        var cursor = 0
        paragraphRanges.forEach { (unit, range) ->
            if (range.start > cursor) {
                addNarrationSegment(paragraph, cursor, range.start, segments)
            }
            val assignment = assignmentMap[unit.unitId]
            val type = resolvedSegmentType(assignment)
            segments += StoryboardSegment(
                type = type,
                paragraphIndex = paragraph.paragraphIndex,
                text = paragraph.text.substring(range.start, range.end.coerceAtMost(paragraph.text.length)),
                speakerName = assignment?.characterName
                    ?.trim()
                    ?.takeIf { type != StoryboardSegmentType.NARRATION && it.isNotBlank() },
                evidence = when {
                    type == StoryboardSegmentType.NARRATION &&
                        assignment?.evidence?.isNotBlank() == true -> assignment.evidence
                    type == StoryboardSegmentType.NARRATION -> "AI归因：旁白"
                    assignment?.evidence?.isNotBlank() == true -> "AI归因：${assignment.evidence}"
                    else -> "AI归因"
                },
                speakerId = assignment?.characterId?.takeIf { it > 0L && type != StoryboardSegmentType.NARRATION },
                castRoleId = assignment?.castRoleId?.takeIf { it > 0L && type != StoryboardSegmentType.NARRATION },
                speakerGender = if (type == StoryboardSegmentType.NARRATION) {
                    StoryboardSegment.SpeakerGender.UNKNOWN
                } else {
                    assignment?.speakerGender ?: StoryboardSegment.SpeakerGender.UNKNOWN
                },
                speakerAgeBand = assignment?.speakerAgeBand?.takeIf { type != StoryboardSegmentType.NARRATION },
                voiceGenderHint = assignment?.voiceGenderHint?.takeIf { type != StoryboardSegmentType.NARRATION },
                identityType = assignment?.identityType
                    ?.takeIf { type != StoryboardSegmentType.NARRATION }
                    ?: StoryboardSegment.IdentityType.NONE,
                nameType = assignment?.nameType
                    ?.takeIf { type != StoryboardSegmentType.NARRATION }
                    ?: StoryboardSegment.NameType.UNKNOWN,
                identityEvidence = assignment?.identityEvidence
                    ?.takeIf { type != StoryboardSegmentType.NARRATION }
                    ?: StoryboardSegment.Evidence.UNKNOWN,
                genderEvidence = assignment?.genderEvidence
                    ?.takeIf { type != StoryboardSegmentType.NARRATION }
                    ?: StoryboardSegment.Evidence.UNKNOWN,
                mergeCastRoleIds = assignment?.mergeCastRoleIds
                    ?.takeIf { type != StoryboardSegmentType.NARRATION }
                    .orEmpty(),
                start = range.start,
                end = range.end,
                performanceContext = if (type == StoryboardSegmentType.NARRATION) {
                    emptyList()
                } else {
                    assignment?.performanceContext.orEmpty()
                },
                performanceInstruction = if (type == StoryboardSegmentType.NARRATION) {
                    ""
                } else {
                    assignment?.performanceInstruction.orEmpty()
                },
                styleConcepts = assignment?.styleConcepts
                    ?.takeIf { type != StoryboardSegmentType.NARRATION }
                    .orEmpty(),
                emotion = assignment?.emotion?.takeIf { type != StoryboardSegmentType.NARRATION },
                emotionIntensity = assignment?.emotionIntensity
                    ?.takeIf { type != StoryboardSegmentType.NARRATION },
                expressiveConfidence = assignment?.expressiveConfidence
                    ?.takeIf { type != StoryboardSegmentType.NARRATION }
            )
            cursor = range.end
        }
        if (cursor < paragraph.text.length) {
            addNarrationSegment(paragraph, cursor, paragraph.text.length, segments)
        }
        return segments.filter { it.text.isNotBlank() }.mergeAdjacent()
    }

    private fun addNarrationSegment(
        paragraph: ContextParagraph,
        start: Int,
        end: Int,
        segments: MutableList<StoryboardSegment>
    ) {
        val text = paragraph.text.substring(start, end.coerceAtMost(paragraph.text.length))
        if (text.isBlank()) return
        segments += StoryboardSegment(
            type = StoryboardSegmentType.NARRATION,
            paragraphIndex = paragraph.paragraphIndex,
            text = text,
            speakerName = null,
            evidence = "旁白",
            start = start,
            end = end
        )
    }

    private fun List<StoryboardSegment>.mergeAdjacent(): List<StoryboardSegment> {
        val result = arrayListOf<StoryboardSegment>()
        forEach { segment ->
            val last = result.lastOrNull()
            if (last != null &&
                last.type == segment.type &&
                last.speakerId == segment.speakerId &&
                last.castRoleId == segment.castRoleId &&
                last.speakerName == segment.speakerName &&
                last.speakerGender == segment.speakerGender &&
                last.speakerAgeBand == segment.speakerAgeBand &&
                last.identityType == segment.identityType &&
                last.nameType == segment.nameType &&
                last.identityEvidence == segment.identityEvidence &&
                last.genderEvidence == segment.genderEvidence &&
                last.mergeCastRoleIds == segment.mergeCastRoleIds &&
                last.performanceContext == segment.performanceContext &&
                last.performanceInstruction == segment.performanceInstruction &&
                last.styleConcepts == segment.styleConcepts &&
                last.emotion == segment.emotion &&
                last.emotionIntensity == segment.emotionIntensity &&
                last.expressiveConfidence == segment.expressiveConfidence &&
                last.end == segment.start
            ) {
                result[result.lastIndex] = last.copy(
                    text = last.text + segment.text,
                    end = segment.end
                )
            } else {
                result += segment
            }
        }
        return result
    }

    private fun String.limitDebugText(limit: Int): String {
        val safeLimit = limit.coerceAtLeast(0)
        return if (safeLimit == 0 || length <= safeLimit) {
            this
        } else {
            take(safeLimit) + "…"
        }
    }

    private fun buildScenes(
        paragraphs: List<ContextParagraph>,
        paragraphSegments: Map<Int, List<StoryboardSegment>>,
        sceneRanges: List<SceneRange>
    ): List<StoryboardScene> {
        val groups: List<Pair<SceneRange?, List<ContextParagraph>>> = if (sceneRanges.isNotEmpty()) {
            sceneRanges.map { scene ->
                scene to paragraphs.filter {
                    it.paragraphIndex in scene.startParagraphIndex..scene.endParagraphIndex
                }
            }.filter { (_, group) -> group.isNotEmpty() }
        } else {
            val fallbackGroups = arrayListOf<MutableList<ContextParagraph>>()
            var current = arrayListOf<ContextParagraph>()
            var currentLength = 0
            paragraphs.forEach { paragraph ->
                if (current.isNotEmpty() &&
                    (current.size >= 8 || currentLength + paragraph.text.length > 900)
                ) {
                    fallbackGroups += current
                    current = arrayListOf()
                    currentLength = 0
                }
                current += paragraph
                currentLength += paragraph.text.length
            }
            if (current.isNotEmpty()) fallbackGroups += current
            fallbackGroups.map { null to it }
        }
        return groups.mapIndexed { index, (sceneRange, group) ->
            val segments = group.flatMap { paragraphSegments[it.paragraphIndex].orEmpty() }
            val names = segments
                .mapNotNull { it.speakerName ?: it.virtualSpeakerName() }
                .distinct()
            val summary = segments.firstOrNull { it.type == StoryboardSegmentType.NARRATION }?.text
                ?: group.firstOrNull()?.text.orEmpty()
            StoryboardScene(
                index = index + 1,
                title = sceneRange?.title?.takeIf { it.isNotBlank() }
                    ?: names.takeIf { it.isNotEmpty() }?.take(3)?.joinToString("、")
                    ?: group.firstOrNull()?.text.orEmpty().replace(Regex("\\s+"), " ").trim().take(28),
                summary = summary.replace(Regex("\\s+"), " ").trim().take(64),
                characters = names,
                segments = segments,
                contextText = group.joinToString("\n") { it.text },
            )
        }
    }

    private fun StoryboardSegment.virtualSpeakerName(): String? {
        if (type != StoryboardSegmentType.DIALOGUE && type != StoryboardSegmentType.THOUGHT) {
            return null
        }
        return when (speakerGender) {
            StoryboardSegment.SpeakerGender.MALE -> "对白男"
            StoryboardSegment.SpeakerGender.FEMALE -> "对白女"
            else -> null
        }
    }

    private fun persistLayeredCaches(request: StoryboardRequest, cache: StoryboardCache) {
        val identity = StoryboardIdentityCache(
            key = request.identityCacheKey,
            storyboard = cache.copy(
                key = request.identityCacheKey,
                mode = StoryboardMode.BASIC,
                multiRoleEngineId = "",
                storyboardCapabilities = emptyList(),
                expressiveCacheKey = "",
                scenes = cache.scenes,
                units = cache.units,
                assignments = cache.assignments.map { it.withoutExpressiveLayer() },
            )
        )
        writeJson(identityCacheFile(request.identityCacheKey), identity)
        if (request.storyboardCapabilities.isNotEmpty()) {
            val expressive = StoryboardExpressiveCache(
                key = request.expressiveCacheKey,
                identityKey = request.identityCacheKey,
                capabilities = request.storyboardCapabilities,
                generatedAt = cache.generatedAt,
                scenes = emptyList(),
                units = emptyList(),
                assignments = cache.assignments.map { it.expressiveLayerOnly() },
            )
            writeJson(expressiveCacheFile(request.expressiveCacheKey), expressive)
        }
    }

    private fun loadLayeredCache(request: StoryboardRequest): StoryboardCache? {
        val identity = loadIdentityCache(request) ?: return null
        val expressive = request.storyboardCapabilities.takeIf { it.isNotEmpty() }
            ?.let { readExpressiveCache(expressiveCacheFile(request.expressiveCacheKey)) }
            ?.takeIf {
                it.version == EXPRESSIVE_CACHE_VERSION &&
                    it.key == request.expressiveCacheKey &&
                    it.identityKey == request.identityCacheKey &&
                    it.capabilities == request.storyboardCapabilities
            }
        if (request.storyboardCapabilities.isNotEmpty()) {
            if (expressive == null || expressive.generatedAt != identity.storyboard.generatedAt ||
                expressive.assignments.map { it.unitId }.toSet() != identity.storyboard.assignments.map { it.unitId }.toSet()) return null
        }
        return composeLayeredCache(request, identity, expressive).takeIf {
            request.acceptsSceneRanges(it.scenes) && request.acceptsUnifiedCache(it)
        }
    }

    private fun StoryboardRequest.acceptsUnifiedCache(cache: StoryboardCache): Boolean =
        hasCompleteUnifiedCache(cache, units, storyboardCapabilities)

    /** The output schema is unchanged; complete legacy and new actor caches use the same key. */
    internal fun hasCompleteUnifiedCache(cache: StoryboardCache, requiredUnits: List<CandidateUnit> = emptyList(), capabilities: List<String> = UnifiedStoryboardProtocol.actorCapabilities): Boolean {
        // A valid old cache can remain; a missing or differently split candidate needs fresh generation.
        val cachedRanges = cache.units.mapTo(hashSetOf()) { it.ranges }
        if (requiredUnits.any { it.ranges !in cachedRanges }) return false
        val ids = cache.units.map { it.unitId }
        val assignments = cache.assignments.map { it.unitId }
        if (ids.size != ids.toSet().size || assignments.size != ids.size || assignments.toSet() != ids.toSet()) return false
        return cache.assignments.all {
            (it.roleType != "character" && it.roleType != "thought") ||
                ((TtsEngineCapability.PERFORMANCE_INSTRUCTION !in capabilities || it.performanceInstruction.isNotBlank()) &&
                    (TtsEngineCapability.SCENE_CONTEXT !in capabilities || it.performanceContext.isNotEmpty()))
        }
    }

    private fun StoryboardRequest.acceptsSceneRanges(scenes: List<SceneRange>): Boolean =
        routingRevision != null || scenes.none { it.sceneId.startsWith(LOCAL_SCENE_ID_PREFIX) }

    private fun loadIdentityCache(request: StoryboardRequest): StoryboardIdentityCache? {
        return readIdentityCache(identityCacheFile(request.identityCacheKey))
            ?.takeIf {
                it.version == IDENTITY_CACHE_VERSION &&
                    it.key == request.identityCacheKey &&
                    it.storyboard.contentHash == request.contentHash &&
                    it.storyboard.providerId == request.providerId &&
                    it.storyboard.modelId == request.modelId
            }
    }

    private fun composeLayeredCache(
        request: StoryboardRequest,
        identity: StoryboardIdentityCache,
        expressive: StoryboardExpressiveCache?
    ): StoryboardCache {
        val expressiveByUnit = expressive?.assignments.orEmpty().associateBy { it.unitId }
        val expressiveUnits = expressive?.units.orEmpty().associateBy { it.unitId }
        return identity.storyboard.copy(
            cacheVersion = CACHE_VERSION,
            key = request.cacheKey,
            identityCacheKey = request.identityCacheKey,
            expressiveCacheKey = request.expressiveCacheKey,
            bookUrl = request.book.bookUrl,
            bookName = request.book.name,
            bookAuthor = request.book.author,
            chapterIndex = request.chapterIndex,
            chapterTitle = request.chapterTitle,
            mode = request.mode,
            multiRoleEngineId = request.multiRoleEngineId,
            storyboardCapabilities = request.storyboardCapabilities,
            generatedAt = expressive?.generatedAt ?: identity.storyboard.generatedAt,
            scenes = expressive?.scenes?.takeIf { it.isNotEmpty() } ?: identity.storyboard.scenes,
            units = identity.storyboard.units.map { unit ->
                unit.copy(
                    sceneId = expressiveUnits[unit.unitId]?.sceneId?.takeIf { it.isNotBlank() }
                        ?: unit.sceneId
                )
            },
            assignments = identity.storyboard.assignments.map { base ->
                base.withExpressiveLayer(expressiveByUnit[base.unitId])
            },
        )
    }

    private fun ModelUnitResult.withoutExpressiveLayer() = copy(
        performanceContext = emptyList(),
        performanceInstruction = "",
        styleConcepts = emptyList(),
        emotion = null,
        emotionIntensity = null,
        expressiveConfidence = null
    )

    private fun ModelUnitResult.expressiveLayerOnly() = ModelUnitResult(
        unitId = unitId,
        performanceContext = performanceContext,
        performanceInstruction = performanceInstruction,
        styleConcepts = styleConcepts,
        emotion = emotion,
        emotionIntensity = emotionIntensity,
        expressiveConfidence = expressiveConfidence
    )

    private fun ModelUnitResult.withExpressiveLayer(expressive: ModelUnitResult?): ModelUnitResult = copy(
        performanceContext = expressive?.performanceContext.orEmpty(),
        performanceInstruction = expressive?.performanceInstruction.orEmpty(),
        styleConcepts = expressive?.styleConcepts.orEmpty(),
        emotion = expressive?.emotion,
        emotionIntensity = expressive?.emotionIntensity,
        expressiveConfidence = expressive?.expressiveConfidence
    )

    private fun deleteLayeredCaches(identityKey: String) {
        identityCacheFile(identityKey).delete()
        expressiveCacheDirectory().listFiles { file -> file.extension == "json" }
            .orEmpty()
            .filter { readExpressiveCache(it)?.identityKey == identityKey }
            .forEach(File::delete)
    }

    private fun deleteDerivedCombinedCaches(request: StoryboardRequest) {
        cacheDirectory().listFiles { file -> file.extension == "json" }
            .orEmpty()
            .filter { file ->
                val cache = readCache(file) ?: return@filter false
                cache.identityCacheKey == request.identityCacheKey ||
                    (cache.contentHash == request.contentHash &&
                        cache.bookUrl == request.book.bookUrl &&
                        cache.chapterIndex == request.chapterIndex &&
                        cache.providerId == request.providerId &&
                        cache.modelId == request.modelId)
            }
            .forEach(File::delete)
    }

    /** 旧阶段快照只存了跳时段号。按已有身份键单次读取，不搜索整本书或生成分镜。 */
    internal fun readStageIdentity(key: String): StoryboardCache? {
        if (!key.matches(Regex("[0-9a-fA-F]{32}"))) return null
        return readIdentityCache(identityCacheFile(key))?.takeIf {
            it.version == IDENTITY_CACHE_VERSION && it.key == key
        }?.storyboard
    }

    private fun readIdentityCache(file: File): StoryboardIdentityCache? = readJson(file)

    private fun readExpressiveCache(file: File): StoryboardExpressiveCache? = readJson(file)

    private inline fun <reified T> readJson(file: File): T? {
        if (!file.exists()) return null
        return runCatching { GSON.fromJson(file.readText(Charsets.UTF_8), T::class.java) }.getOrNull()
    }

    private fun writeJson(file: File, value: Any) {
        file.parentFile?.mkdirs()
        file.writeText(GSON.toJson(value), Charsets.UTF_8)
    }

    private fun writeStageCacheAtomically(file: File, value: Any) {
        file.parentFile?.mkdirs()
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            stream.write(GSON.toJson(value).toByteArray(Charsets.UTF_8))
            atomic.finishWrite(stream)
        } catch (error: Throwable) {
            atomic.failWrite(stream)
            throw error
        }
    }

    private fun loadCache(file: File, request: StoryboardRequest): StoryboardCache? {
        return readCache(file)?.takeIf {
            it.cacheVersion == CACHE_VERSION &&
                it.key == request.cacheKey &&
                it.contentHash == request.contentHash &&
                it.mode == request.mode &&
                request.acceptsSceneRanges(it.scenes) && request.acceptsUnifiedCache(it)
        }
    }

    private fun loadForPlayback(request: StoryboardRequest): Pair<StoryboardRequest, StoryboardCache>? {
        loadMemoryCache(request)?.let { return request to it }
        val file = cacheFile(request)
        val cache = loadCache(file, request) ?: loadCompatibleCache(request) ?: loadLayeredCache(request)
            ?: return loadPreviousEngineCache(request)
        return request to persistRequestIdentity(cache, request, file)
    }

    /** 换引擎后只查本章已知能力组合的精确键。保留整份分镜，不拼接不同回包。 */
    private fun loadPreviousEngineCache(request: StoryboardRequest): Pair<StoryboardRequest, StoryboardCache>? {
        if (request.multiRoleEngineId.isBlank()) return null
        return TtsEngineStore.engines().asSequence()
            .filter { it.usesGeneratedAudio && it.id != request.multiRoleEngineId }
            .map { resolveStoryboardSkillCapabilities(it.capabilities) }
            .distinct()
            .filter { it != request.storyboardCapabilities }
            .mapNotNull { capabilities ->
                val mode = if (capabilities.isEmpty()) StoryboardMode.BASIC else StoryboardMode.PERFORMANCE
                val revision = routingRevision(capabilities, request.englishSource)
                val key = storyboardCacheKey(
                    request.book, request.chapterIndex, request.chapterTitle, request.contentHash,
                    mode, capabilities, request.providerId, request.modelId, revision
                )
                val file = File(cacheDirectory(), "$key.json")
                if (!file.isFile) return@mapNotNull null
                val identity = storyboardIdentityCacheKey(
                    request.book, request.chapterIndex, request.chapterTitle, request.contentHash,
                    request.providerId, request.modelId, revision
                )
                val source = request.copy(
                    cacheKey = key, identityCacheKey = identity,
                    expressiveCacheKey = storyboardExpressiveCacheKey(identity, capabilities),
                    mode = mode, storyboardCapabilities = capabilities, routingRevision = revision
                )
                val cache = loadMemoryCache(source) ?: loadCache(file, source) ?: return@mapNotNull null
                if (cache.multiRoleEngineId.isNullOrBlank() || cache.multiRoleEngineId == request.multiRoleEngineId ||
                    cache.bookUrl != request.book.bookUrl || cache.chapterIndex != request.chapterIndex ||
                    cache.chapterTitle != request.chapterTitle || cache.paragraphs != request.paragraphs ||
                    cache.providerId != request.providerId || cache.modelId != request.modelId ||
                    cache.identityCacheKey != identity || cache.storyboardCapabilities != capabilities ||
                    !request.acceptsSceneRanges(cache.scenes) || !request.acceptsUnifiedCache(cache)
                ) return@mapNotNull null
                source to cache
            }.maxByOrNull { it.second.generatedAt }
    }

    private fun loadCompatibleCache(request: StoryboardRequest): StoryboardCache? {
        val legacyKeys = cacheIdentityCandidates(
            book = request.book,
            chapterIndex = request.chapterIndex,
            chapterTitle = request.chapterTitle,
            contentHash = request.contentHash,
            mode = request.mode,
            capabilities = request.storyboardCapabilities,
            providerId = request.providerId,
            modelId = request.modelId,
            charactersHashes = listOf(request.charactersHash, charactersHash(emptyList()))
        )
        // 播放只核对本章可计算的键。首次打开新章也不能逐本反序列化整个分镜目录。
        return legacyKeys.asSequence()
            .filter { it != request.cacheKey }
            .map { File(cacheDirectory(), "$it.json") }
            .mapNotNull(::readCache)
            .filter { cache ->
                cache.cacheVersion == CACHE_VERSION &&
                    cache.contentHash == request.contentHash &&
                    cache.chapterTitle == request.chapterTitle &&
                    cache.mode == request.mode &&
                    (request.routingRevision == null || cache.identityCacheKey == request.identityCacheKey) &&
                    cache.storyboardCapabilities == request.storyboardCapabilities &&
                    cache.providerId == request.providerId &&
                    cache.modelId == request.modelId &&
                    request.acceptsSceneRanges(cache.scenes) && request.acceptsUnifiedCache(cache) &&
                    (cache.bookUrl.isBlank() || cache.bookUrl == request.book.bookUrl) &&
                    (cache.chapterIndex < 0 || cache.chapterIndex == request.chapterIndex) &&
                    (cache.bookUrl == request.book.bookUrl || cache.key in legacyKeys)
            }
            .maxByOrNull { it.generatedAt }
    }

    private fun persistRequestIdentity(
        cache: StoryboardCache,
        request: StoryboardRequest,
        targetFile: File
    ): StoryboardCache {
        val normalized = cache.copy(
            key = request.cacheKey,
            identityCacheKey = request.identityCacheKey,
            expressiveCacheKey = request.expressiveCacheKey,
            bookUrl = request.book.bookUrl,
            bookName = request.book.name,
            bookAuthor = request.book.author,
            chapterIndex = request.chapterIndex,
        )
        if (normalized != cache || !targetFile.exists()) {
            targetFile.parentFile?.mkdirs()
            targetFile.writeText(GSON.toJson(normalized), Charsets.UTF_8)
            catalogIndex.invalidate()
        }
        return normalized
    }

    private fun readCache(file: File): StoryboardCache? {
        // Gson 允许 JSON 的显式 null 覆盖非空字段。损坏的旧引擎缓存不能阻断当前章节。
        fun validRows(rows: List<*>?) = rows != null && null !in rows
        return readJson<StoryboardCache>(file)?.takeIf {
            validRows(it.paragraphs) && validRows(it.scenes) && validRows(it.units) &&
                validRows(it.assignments) && validRows(it.identityLinks)
        }
    }

    private fun loadMemoryCache(request: StoryboardRequest): StoryboardCache? {
        val now = System.currentTimeMillis()
        return memoryCache[request.cacheKey]
            ?.takeIf { it.expiresAt > now }
            ?.cache
            ?.takeIf {
                it.cacheVersion == CACHE_VERSION &&
                    it.key == request.cacheKey &&
                    it.contentHash == request.contentHash &&
                    it.mode == request.mode &&
                    request.acceptsSceneRanges(it.scenes) && request.acceptsUnifiedCache(it)
            }
    }

    private fun trimMemoryCache() {
        val now = System.currentTimeMillis()
        val iterator = memoryCache.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value.expiresAt <= now || memoryCache.size > 8) {
                iterator.remove()
            }
        }
    }

    private fun cacheFile(request: StoryboardRequest): File {
        return File(cacheDirectory(), "${request.cacheKey}.json")
    }

    private fun identityCacheFile(key: String): File = File(identityCacheDirectory(), "$key.json")

    private fun expressiveCacheFile(key: String): File = File(expressiveCacheDirectory(), "$key.json")

    private fun identityCacheDirectory(): File = File(cacheDirectory(), "identity")

    private fun expressiveCacheDirectory(): File = File(cacheDirectory(), "expressive")

    private fun cacheDirectory(): File {
        return File(appCtx.cacheDir, CACHE_DIR)
    }

    private fun charactersHash(characters: List<BookCharacter>): String {
        return MD5Utils.md5Encode(
            characters
                .sortedBy { it.id }
                .joinToString("\n") { character ->
                    listOf(
                        character.id,
                        character.name,
                        character.aliasesJson.orEmpty(),
                        character.gender,
                        BookCharacter.RoleTag.assigned(character.roleTag).orEmpty()
                    ).joinToString("|")
                }
        )
    }

    private fun storyboardCacheKey(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        contentHash: String,
        mode: String,
        capabilities: List<String>,
        providerId: String,
        modelId: String,
        routingRevision: String? = BASIC_ROUTING_REVISION.takeIf { mode == StoryboardMode.BASIC },
    ): String {
        val capabilityIdentity = TtsCapabilityRegistry.versioned(capabilities)
        return MD5Utils.md5Encode(
            (listOf(
                CACHE_VERSION,
                book.bookUrl,
                book.name,
                book.author,
                chapterIndex,
                chapterTitle,
                contentHash,
                mode,
                capabilityIdentity.joinToString(","),
                providerId,
                modelId
            ) + listOfNotNull(routingRevision)).joinToString("\u0000")
        )
    }

    private fun storyboardIdentityCacheKey(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        contentHash: String,
        providerId: String,
        modelId: String,
        routingRevision: String? = null,
    ): String = MD5Utils.md5Encode(
        (listOf(
            IDENTITY_CACHE_VERSION,
            book.bookUrl,
            book.name,
            book.author,
            chapterIndex,
            chapterTitle,
            contentHash,
            providerId,
            modelId
        ) + listOfNotNull(routingRevision)).joinToString("\u0000")
    )

    private fun storyboardExpressiveCacheKey(
        identityCacheKey: String,
        capabilities: List<String>
    ): String = MD5Utils.md5Encode(
        listOf(
            EXPRESSIVE_CACHE_VERSION,
            identityCacheKey,
            TtsCapabilityRegistry.versioned(capabilities).joinToString(",")
        ).joinToString("\u0000")
    )

    private fun cacheIdentityCandidates(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        contentHash: String,
        mode: String,
        capabilities: List<String>,
        providerId: String,
        modelId: String,
        charactersHashes: List<String>
    ): Set<String> {
        val stableKey = storyboardCacheKey(
            book,
            chapterIndex,
            chapterTitle,
            contentHash,
            mode,
            capabilities,
            providerId,
            modelId
        )
        val legacyKeys = charactersHashes.distinct().map { charactersHash ->
            val capabilityIdentity = TtsCapabilityRegistry.versioned(capabilities)
            MD5Utils.md5Encode(
                listOf(
                    CACHE_VERSION,
                    book.bookUrl,
                    book.name,
                    book.author,
                    chapterIndex,
                    chapterTitle,
                    contentHash,
                    charactersHash,
                    mode,
                    capabilityIdentity.joinToString(","),
                    providerId,
                    modelId
                ).joinToString("\u0000")
            )
        }
        return (legacyKeys + stableKey).toSet()
    }

    internal fun storyboardCacheKeyForTest(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        contentHash: String,
        mode: String,
        capabilities: List<String>,
        providerId: String,
        modelId: String
    ): String = storyboardCacheKey(
        book,
        chapterIndex,
        chapterTitle,
        contentHash,
        mode,
        capabilities,
        providerId,
        modelId
    )

    internal fun storyboardIdentityCacheKeyForTest(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        contentHash: String,
        providerId: String,
        modelId: String
    ): String = storyboardIdentityCacheKey(
        book,
        chapterIndex,
        chapterTitle,
        contentHash,
        providerId,
        modelId
    )

    internal fun storyboardExpressiveCacheKeyForTest(
        identityCacheKey: String,
        capabilities: List<String>
    ): String = storyboardExpressiveCacheKey(identityCacheKey, capabilities)

    internal fun resolveStoryboardSkillCapabilities(
        declaredCapabilities: Set<String>
    ): List<String> = ReadAloudStoryboardRouting.capabilities(declaredCapabilities)

    private fun readAssetPrompt(asset: String): String {
        val raw = appCtx.assets.open(asset).bufferedReader(Charsets.UTF_8).use { it.readText() }
        if (!raw.startsWith("---")) return raw.trim()
        val end = Regex("\\r?\\n---(?:\\r?\\n|$)").find(raw, startIndex = 3) ?: return raw.trim()
        return raw.substring(end.range.last + 1).trim()
    }

    private fun normalizeModelOutput(text: String): String {
        var output = text.trim()
        if (output.startsWith("```")) {
            output = output.lines()
                .drop(1)
                .dropLastWhile { it.trim() == "```" }
                .joinToString("\n")
                .trim()
        }
        return output
    }

    private fun AiTextResult.emptyContentMessage(): String {
        val reasoning = reasoning.orEmpty().trim()
        return if (reasoning.isNotBlank()) {
            if (finishReason == "length") {
                "AI 仅返回思考过程，未返回分镜。请调低或关闭思考深度后重试"
            } else {
                "AI 仅返回思考过程，未返回分镜"
            }
        } else {
            "AI 返回空内容"
        }
    }

    private data class UnitSpan(
        val start: Int,
        val end: Int,
        val kind: String,
        val roleHint: String,
        val aside: IntRange? = null,
        val accountEnd: Int? = null,
    )

    private data class StoryboardRequest(
        val book: Book,
        val chapterIndex: Int,
        val chapterTitle: String,
        val contentHash: String,
        val cacheKey: String,
        val identityCacheKey: String,
        val expressiveCacheKey: String,
        val mode: String,
        val selection: AiModelSelection?,
        val charactersHash: String,
        val multiRoleEngineId: String,
        val storyboardCapabilities: List<String>,
        val paragraphs: List<ContextParagraph>,
        val characters: List<BookCharacter>,
        val castRoles: List<BookTtsCastRole>,
        val units: List<CandidateUnit>,
        val scenes: List<SceneRange> = emptyList(),
        val routingRevision: String? = null,
        val englishSource: Boolean = false
    ) {
        val providerId get() = selection?.providerId.orEmpty()
        val modelId get() = selection?.modelId.orEmpty()
    }

    private data class PreparedModelResult(
        val request: StoryboardRequest,
        val assignments: List<ModelUnitResult>,
        val identityLinks: List<StoryboardIdentityLink> = emptyList(),
    )

    private data class GenerateResult(
        val cache: StoryboardCache,
        val cacheable: Boolean
    )

    private data class MemoryCacheEntry(
        val cache: StoryboardCache,
        val expiresAt: Long
    )

    data class CachedStoryboardEntry(
        val chapterIndex: Int,
        val chapterTitle: String,
        val generatedAt: Long,
        val storyboard: ChapterStoryboard,
        val cacheKeys: Set<String> = emptySet()
    )

    data class StoryboardCache(
        @SerializedName("cacheVersion")
        val cacheVersion: Int = CACHE_VERSION,
        @SerializedName("key")
        val key: String = "",
        @SerializedName("providerId")
        val providerId: String = "",
        @SerializedName("modelId")
        val modelId: String = "",
        @SerializedName("contentHash")
        val contentHash: String = "",
        @SerializedName("identityCacheKey")
        val identityCacheKey: String = "",
        @SerializedName("expressiveCacheKey")
        val expressiveCacheKey: String = "",
        @SerializedName("generatedAt")
        val generatedAt: Long = 0L,
        @SerializedName("bookUrl")
        val bookUrl: String = "",
        @SerializedName("bookName")
        val bookName: String = "",
        @SerializedName("bookAuthor")
        val bookAuthor: String = "",
        @SerializedName("chapterIndex")
        val chapterIndex: Int = -1,
        @SerializedName("chapterTitle")
        val chapterTitle: String = "",
        @SerializedName("mode")
        val mode: String = StoryboardMode.BASIC,
        @SerializedName("multiRoleEngineId")
        val multiRoleEngineId: String = "",
        @SerializedName("storyboardCapabilities")
        val storyboardCapabilities: List<String> = emptyList(),
        @SerializedName("paragraphs")
        val paragraphs: List<ContextParagraph> = emptyList(),
        @SerializedName("scenes")
        val scenes: List<SceneRange> = emptyList(),
        @SerializedName("units")
        val units: List<CandidateUnit> = emptyList(),
        @SerializedName("assignments")
        val assignments: List<ModelUnitResult> = emptyList(),
        @SerializedName("identityLinks")
        val identityLinks: List<StoryboardIdentityLink> = emptyList(),
        @SerializedName("voiceFactsJson")
        val voiceFactsJson: String? = null,
    )

    private data class StoryboardIdentityCache(
        @SerializedName("version")
        val version: Int = IDENTITY_CACHE_VERSION,
        @SerializedName("key")
        val key: String = "",
        @SerializedName("storyboard")
        val storyboard: StoryboardCache = StoryboardCache()
    )

    private data class StoryboardExpressiveCache(
        @SerializedName("version")
        val version: Int = EXPRESSIVE_CACHE_VERSION,
        @SerializedName("key")
        val key: String = "",
        @SerializedName("identityKey")
        val identityKey: String = "",
        @SerializedName("capabilities")
        val capabilities: List<String> = emptyList(),
        @SerializedName("generatedAt")
        val generatedAt: Long = 0L,
        @SerializedName("scenes")
        val scenes: List<SceneRange> = emptyList(),
        @SerializedName("units")
        val units: List<CandidateUnit> = emptyList(),
        @SerializedName("assignments")
        val assignments: List<ModelUnitResult> = emptyList(),
    )

    data class ContextParagraph(
        @SerializedName("paragraphIndex")
        val paragraphIndex: Int = 0,
        @SerializedName("text")
        val text: String = ""
    )

    data class CandidateUnit(
        @SerializedName("unitId")
        val unitId: String = "",
        @SerializedName("sceneId")
        val sceneId: String = "",
        @SerializedName("kind")
        val kind: String = "",
        @SerializedName("roleHint")
        val roleHint: String = "",
        @SerializedName("ranges")
        val ranges: List<TextRange> = emptyList(),
        @SerializedName("textPreview")
        val textPreview: String = "",
        @SerializedName("cueBefore")
        val cueBefore: String = "",
        @SerializedName("cueAfter")
        val cueAfter: String = ""
    )

    data class TextRange(
        @SerializedName("paragraphIndex")
        val paragraphIndex: Int = 0,
        @SerializedName("start")
        val start: Int = 0,
        @SerializedName("end")
        val end: Int = 0
    )

    data class SceneRange(
        @SerializedName("sceneId")
        val sceneId: String = "",
        @SerializedName("title")
        val title: String = "",
        @SerializedName("startParagraphIndex")
        val startParagraphIndex: Int = 0,
        @SerializedName("endParagraphIndex")
        val endParagraphIndex: Int = 0
    )

    private data class KnownCharacter(
        @SerializedName("characterId")
        val characterId: Long,
        @SerializedName("name")
        val name: String,
        @SerializedName("aliases")
        val aliases: List<String>,
        @SerializedName("gender")
        val gender: String,
        @SerializedName("role")
        val role: String
    )

    private data class KnownCastRole(
        @SerializedName("castRoleId")
        val castRoleId: Long,
        @SerializedName("name")
        val name: String,
        @SerializedName("aliases")
        val aliases: List<String>,
        @SerializedName("gender")
        val gender: String,
        @SerializedName("identityState")
        val identityState: String,
        @SerializedName("nameType")
        val nameType: String,
        @SerializedName("identityEvidence")
        val identityEvidence: String,
        @SerializedName("genderEvidence")
        val genderEvidence: String,
        @SerializedName("chapterRange")
        val chapterRange: String,
        @SerializedName("occurrenceCount")
        val occurrenceCount: Int,
        @SerializedName("representativeTexts")
        val representativeTexts: List<String>,
        @SerializedName("evidence")
        val evidence: List<String>
    )

    data class ModelUnitResult(
        @SerializedName("unitId")
        val unitId: String = "",
        @SerializedName("roleType")
        val roleType: String = "",
        @SerializedName("characterName")
        val characterName: String = "",
        @SerializedName("characterId")
        val characterId: Long = 0L,
        @SerializedName("castRoleId")
        val castRoleId: Long = 0L,
        @SerializedName("speakerGender")
        val speakerGender: String = StoryboardSegment.SpeakerGender.UNKNOWN,
        @SerializedName("identityType")
        val identityType: String = StoryboardSegment.IdentityType.NONE,
        @SerializedName("nameType")
        val nameType: String = StoryboardSegment.NameType.UNKNOWN,
        @SerializedName("identityEvidence")
        val identityEvidence: String = StoryboardSegment.Evidence.UNKNOWN,
        @SerializedName("genderEvidence")
        val genderEvidence: String = StoryboardSegment.Evidence.UNKNOWN,
        @SerializedName("mergeCastRoleIds")
        val mergeCastRoleIds: List<Long> = emptyList(),
        @SerializedName("status")
        val status: String = "",
        @SerializedName("confidence")
        val confidence: Float = 0f,
        @SerializedName("evidence")
        val evidence: String = "",
        @SerializedName("performanceContext")
        val performanceContext: List<String> = emptyList(),
        @SerializedName("performanceInstruction")
        val performanceInstruction: String = "",
        @SerializedName("styleConcepts")
        val styleConcepts: List<String> = emptyList(),
        @SerializedName("emotion")
        val emotion: String? = null,
        @SerializedName("emotionIntensity")
        val emotionIntensity: Float? = null,
        @SerializedName("expressiveConfidence")
        val expressiveConfidence: Float? = null,
        @SerializedName("speakerAgeBand")
        val speakerAgeBand: String? = null,
        @SerializedName("voiceGenderHint")
        val voiceGenderHint: String? = null,
    )
}
