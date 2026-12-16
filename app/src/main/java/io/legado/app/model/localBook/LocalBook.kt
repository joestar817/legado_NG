package io.legado.app.model.localBook

import android.net.Uri
import android.util.Base64
import androidx.documentfile.provider.DocumentFile
import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.exception.EmptyFileException
import io.legado.app.exception.NoBooksDirException
import io.legado.app.exception.NoStackTraceException
import io.legado.app.exception.TocEmptyException
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.EpubContentEntities
import io.legado.app.help.book.addType
import io.legado.app.help.book.getArchiveUri
import io.legado.app.help.book.getLocalUri
import io.legado.app.help.book.isLocalTxt
import io.legado.app.help.book.getRemoteUrl
import io.legado.app.help.book.isArchive
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isMobi
import io.legado.app.help.book.isPdf
import io.legado.app.help.book.isUmd
import io.legado.app.help.book.removeLocalUriCache
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.config.AppConfig
import io.legado.app.model.BookCacheManager
import io.legado.app.model.remote.WebDavBookLocation
import io.legado.app.model.remote.WebDavBookTransfer
import io.legado.app.model.remote.WebDavBookChoice
import io.legado.app.model.remote.webDavBookManager
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.utils.ArchiveUtils
import io.legado.app.utils.FileDoc
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import io.legado.app.utils.inputStream
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.isDataUrl
import io.legado.app.utils.printOnDebug
import kotlinx.coroutines.runBlocking
import splitties.init.appCtx
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.InputStream
import java.util.regex.Pattern
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import io.legado.app.utils.compress.LibArchiveUtils
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext

/**
 * 书籍文件导入 目录正文解析
 * 支持在线文件(txt epub umd 压缩文件 本地文件
 */
object LocalBook {

    class ImportResult(
        val successCount: Int,
        val failures: List<ImportFailure>
    ) {
        class ImportFailure(
            val fileName: String,
            val reason: String
        )
    }

    private val nameAuthorPatterns = arrayOf(
        Pattern.compile("(.*?)《([^《》]+)》.*?作者：(.*)"),
        Pattern.compile("(.*?)《([^《》]+)》(.*)"),
        Pattern.compile("(^)(.+) 作者：(.+)$"),
        Pattern.compile("(^)(.+) by (.+)$")
    )

    @Throws(FileNotFoundException::class, SecurityException::class)
    fun getBookInputStream(book: Book): InputStream {
        val uri = book.getLocalUri()
        val inputStream = uri.inputStream(appCtx).getOrNull()
            ?: let {
                book.removeLocalUriCache()
                val localArchiveUri = book.getArchiveUri()
                val webDavUrl = book.getRemoteUrl()
                if (localArchiveUri != null) {
                    // 重新导入对应的压缩包
                    importArchiveFile(localArchiveUri, book.originName) {
                        it.contains(book.originName)
                    }.firstOrNull()?.let {
                        getBookInputStream(it)
                    }
                } else if (webDavUrl != null && downloadRemoteBook(book)) {
                    // 下载远程链接
                    getBookInputStream(book)
                } else {
                    null
                }
            }
        if (inputStream != null) return inputStream
        book.removeLocalUriCache()
        throw FileNotFoundException("${uri.path} 文件不存在")
    }

    internal fun <T> readAvailableTxt(book: Book, read: (BufferedReader) -> T): T? {
        if (!book.isLocalTxt) return null
        // Optional evidence. Use the existing local file directly so a missing cache cannot trigger a download.
        return try {
            val charset = book.fileCharset()
            book.getLocalUri().inputStream(appCtx).getOrNull()?.bufferedReader(charset)?.use(read)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    fun getLastModified(book: Book): Result<Long> {
        return kotlin.runCatching {
            val uri = book.bookUrl.toUri()
            if (uri.isContentScheme()) {
                return@runCatching DocumentFile.fromSingleUri(appCtx, uri)!!.lastModified()
            }
            val file = File(uri.path!!)
            if (file.exists()) {
                return@runCatching file.lastModified()
            }
            throw FileNotFoundException("${uri.path} 文件不存在")
        }
    }

    @Throws(TocEmptyException::class)
    fun getChapterList(book: Book): ArrayList<BookChapter> {
        val chapters = when {
            book.isEpub -> {
                EpubFile.getChapterList(book)
            }

            book.isUmd -> {
                UmdFile.getChapterList(book)
            }

            book.isPdf -> {
                PdfFile.getChapterList(book)
            }

            book.isMobi -> {
                MobiFile.getChapterList(book)
            }

            else -> {
                TextFile.getChapterList(book)
            }
        }
        if (chapters.isEmpty()) {
            throw TocEmptyException(appCtx.getString(R.string.chapter_list_empty))
        }
        val list = ArrayList(LinkedHashSet(chapters))
        val latestChapter = list.getOrElse(book.simulatedTotalChapterNum() - 1) { list.last() }
        if (book.getReverseToc()) list.reverse()
        list.forEachIndexed { index, bookChapter ->
            bookChapter.index = index
            if (bookChapter.title.isEmpty()) {
                bookChapter.title = "无标题章节"
            }
        }
        val replaceRules = ContentProcessor.get(book).getTitleReplaceRules()
        val replaceBook = book.toReplaceBook()
        book.durChapterTitle = list.getOrElse(book.durChapterIndex) { list.last() }
            .getDisplayTitle(
                replaceRules,
                book.getUseReplaceRule(),
                replaceBook = replaceBook
            )
        book.latestChapterTitle = latestChapter.getDisplayTitle(
            replaceRules,
            book.getUseReplaceRule(),
            replaceBook = replaceBook
        )
        book.totalChapterNum = list.size
        book.latestChapterTime = System.currentTimeMillis()
        return list
    }

    fun getContent(book: Book, chapter: BookChapter): String? {
        var content = try {
            when {
                book.isEpub -> {
                    EpubFile.getContent(book, chapter)
                }

                book.isUmd -> {
                    UmdFile.getContent(book, chapter)
                }

                book.isPdf -> {
                    PdfFile.getContent(book, chapter)
                }

                book.isMobi -> {
                    MobiFile.getContent(book, chapter)
                }

                else -> {
                    TextFile.getContent(book, chapter)
                }
            }
        } catch (e: Exception) {
            e.printOnDebug()
            AppLog.put("获取本地书籍内容失败\n${e.localizedMessage}", e)
            "获取本地书籍内容失败\n${e.localizedMessage}"
        }
        if (book.isEpub) {
            content ?: return null
            if (content.indexOf('&') > -1) return EpubContentEntities.normalize(content)
        }

        if (content.isNullOrEmpty() && !chapter.isVolume) {
            return null
        }

        return content
    }

    fun getCoverPath(book: Book): String {
        return getCoverPath(book.bookUrl)
    }

    private fun getCoverPath(bookUrl: String): String {
        return FileUtils.getPath(
            appCtx.externalFiles,
            "covers",
            "${MD5Utils.md5Encode16(bookUrl)}.jpg"
        )
    }

    /**
     * 下载在线的文件并自动导入到阅读（txt umd epub)
     */
    suspend fun importFileOnLine(
        str: String,
        fileName: String,
        source: BaseSource? = null,
    ): Book {
        return importFile(saveBookFile(str, fileName, source))
    }

    /**
     * 导入本地文件
     */
    fun importFile(uri: Uri): Book {
        val bookUrl: String
        //updateTime变量不要修改,否则会导致读取不到缓存
        FileDoc.fromUri(uri, false).apply {
            if (size == 0L) throw EmptyFileException("Unexpected empty File")

            bookUrl = toString()
        }
        var book = appDb.bookDao.getBook(bookUrl)
        if (book == null) {
            book = inspectFile(uri)
            appDb.bookDao.insert(book)
        } else {
            deleteBook(book, false)
            upBookInfo(book)
            // 触发 isLocalModified
            book.latestChapterTime = 0
            //已有书籍说明是更新,删除原有目录
            appDb.bookChapterDao.delByBook(bookUrl)
        }
        return book
    }

    /** Read metadata without inserting: remote imports must resolve collisions before writing. */
    internal fun inspectFile(uri: Uri): Book {
        val file = FileDoc.fromUri(uri, false)
        if (file.size == 0L) throw EmptyFileException("Unexpected empty File")
        val (name, author) = analyzeNameAuthor(file.name)
        return Book(
            type = BookType.text or BookType.local,
            bookUrl = file.toString(),
            name = name,
            author = author,
            originName = file.name,
            latestChapterTime = file.lastModified,
            order = appDb.bookDao.minOrder - 1,
        ).also(::upBookInfo)
    }

    fun upBookInfo(book: Book) {
        when {
            book.isEpub -> EpubFile.upBookInfo(book)
            book.isUmd -> UmdFile.upBookInfo(book)
            book.isPdf -> PdfFile.upBookInfo(book)
            book.isMobi -> MobiFile.upBookInfo(book)
        }
    }

    fun canExtractCover(book: Book): Boolean =
        book.isEpub || book.isUmd || book.isPdf || book.isMobi

    /** 重新提取本地书封面并写回缓存目录，返回本次是否写出成功（不支持的格式返回 false） */
    fun upCover(book: Book, force: Boolean = false): Boolean {
        return when {
            book.isEpub -> EpubFile.upCover(book, force)
            book.isUmd -> UmdFile.upCover(book, force)
            book.isPdf -> PdfFile.upCover(book, force)
            book.isMobi -> MobiFile.upCover(book, force)
            else -> false
        }
    }

    /* 导入压缩包内的书籍；只有接收失败结果的调用方才继续下一个条目。 */
    fun importArchiveFile(
        archiveFileUri: Uri,
        saveFileName: String? = null,
        onEntryFailure: ((entryName: String, reason: String) -> Unit)? = null,
        observer: BookImportObserver? = null,
        filter: ((String) -> Boolean)? = null,
    ): List<Book> {
        val archiveFileDoc = FileDoc.fromUri(archiveFileUri, false)
        val books = arrayListOf<Book>()
        var failureCount = 0
        fun importEntry(entryName: String, file: File) {
            val total = file.length()
            val book = try {
                observer?.onProgress(entryName, BookImportPhase.COPYING, 0, total)
                val uri = saveBookFile(FileInputStream(file), saveFileName ?: file.name,
                    onProgress = observer?.let { progress ->
                        { bytes -> progress.onProgress(entryName, BookImportPhase.COPYING, bytes, total) }
                    })
                observer?.onProgress(entryName, BookImportPhase.PARSING)
                importFile(uri).apply {
                    origin = "${BookType.localTag}::${archiveFileDoc.name}"
                    addType(BookType.archive)
                    save()
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (observer == null && onEntryFailure == null) throw error
                failureCount++
                val reason = error.localizedMessage ?: error.javaClass.simpleName
                val fullName = "${archiveFileDoc.name}/$entryName"
                AppLog.put("ImportArchiveFile Error:\n$fullName\n$reason", error)
                onEntryFailure?.invoke(fullName, reason)
                observer?.onFailure(entryName, error)
                return
            }
            books.add(book)
            observer?.onProgress(entryName, BookImportPhase.SUCCESS)
        }
        val extractionObserver = observer?.let { progress ->
            object : LibArchiveUtils.ExtractionObserver {
                override fun onStart(entryName: String) {
                    progress.beforeEntry(entryName)
                    progress.onProgress(entryName, BookImportPhase.EXTRACTING)
                }

                override fun onExtracted(entryName: String, file: File) {
                    importEntry(entryName, file)
                }
            }
        }
        val files = ArchiveUtils.deCompress(archiveFileDoc, observer = extractionObserver, filter = filter)
        if (files.isEmpty()) {
            throw NoStackTraceException(appCtx.getString(R.string.unsupport_archivefile_entry))
        }
        // 未接进度的旧入口保持先解压再导入的顺序与报错语义。
        if (observer == null) files.forEach { importEntry(it.name, it) }
        if (books.isEmpty() && observer == null) {
            throw NoStackTraceException(if (failureCount > 0) "压缩包内书籍全部导入失败"
                else appCtx.getString(R.string.unsupport_archivefile_entry))
        }
        return books
    }

    /* 批量导入 支持自动导入压缩包的支持书籍 */
    fun importFiles(uri: Uri): List<Book> {
        val books = mutableListOf<Book>()
        val fileDoc = FileDoc.fromUri(uri, false)
        if (ArchiveUtils.isArchive(fileDoc.name)) {
            books.addAll(
                importArchiveFile(uri) {
                    it.matches(AppPattern.bookFileRegex)
                }
            )
        } else {
            books.add(importFile(uri))
        }
        return books
    }

    suspend fun importFiles(
        uris: List<Uri>,
        onItemDone: (suspend (fileKey: String, success: Boolean) -> Unit)? = null
    ): ImportResult {
        val failures = arrayListOf<ImportResult.ImportFailure>()
        var successCount = 0
        uris.forEach { uri ->
            currentCoroutineContext().ensureActive()
            var fileKey = uri.toString()
            val failuresBefore = failures.size
            val success = try {
                val fileDoc = FileDoc.fromUri(uri, false)
                fileKey = fileDoc.toString()
                if (ArchiveUtils.isArchive(fileDoc.name)) {
                    val books = importArchiveFile(
                        archiveFileUri = uri,
                        onEntryFailure = { entryName, reason ->
                            failures.add(ImportResult.ImportFailure(entryName, reason))
                        },
                        filter = { it.matches(AppPattern.bookFileRegex) },
                    )
                    //按实际导入成功的书籍数统计，压缩包内部分失败不视为整体成功
                    successCount += books.size
                    failures.size == failuresBefore
                } else {
                    importFile(uri)
                    successCount++
                    true
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                AppLog.put("ImportFile Error:\nFile $fileKey\n${error.localizedMessage}", error)
                //压缩包内条目失败已逐条记录，避免重复计入整个压缩包
                if (failures.size == failuresBefore) {
                    failures.add(
                        ImportResult.ImportFailure(
                            fileKey,
                            error.localizedMessage ?: error.javaClass.simpleName
                        )
                    )
                }
                false
            }
            onItemDone?.invoke(fileKey, success)
        }
        return ImportResult(successCount, failures)
    }

    /**
     * 从文件分析书籍必要信息（书名 作者等）
     */
    private fun analyzeNameAuthor(fileName: String): Pair<String, String> {
        val tempFileName = fileName.substringBeforeLast(".")
        var name = ""
        var author = ""
        if (!AppConfig.bookImportFileName.isNullOrBlank()) {
            try {
                //在用户脚本后添加捕获author、name的代码，只要脚本中author、name有值就会被捕获
                val js =
                    AppConfig.bookImportFileName + "\nJSON.stringify({author:author,name:name})"
                //在脚本中定义如何分解文件名成书名、作者名
                val jsonStr = RhinoScriptEngine.run {
                    val bindings = ScriptBindings()
                    bindings["src"] = tempFileName
                    eval(js, bindings)
                }.toString()
                val bookMess = GSON.fromJsonObject<HashMap<String, String>>(jsonStr)
                    .getOrThrow()
                name = bookMess["name"] ?: ""
                author = bookMess["author"]?.takeIf { it.length != tempFileName.length } ?: ""
            } catch (e: Exception) {
                AppLog.put("执行导入文件名规则出错\n${e.localizedMessage}", e)
            }
        }
        if (name.isBlank()) {
            for (pattern in nameAuthorPatterns) {
                pattern.matcher(tempFileName).takeIf { it.find() }?.run {
                    name = group(2)!!
                    val group1 = group(1) ?: ""
                    val group3 = group(3) ?: ""
                    author = BookHelp.formatBookAuthor(group1 + group3)
                    return Pair(name, author)
                }
            }
            name = BookHelp.formatBookName(tempFileName)
            author = BookHelp.formatBookAuthor(tempFileName.replace(name, ""))
                .takeIf { it.length != tempFileName.length } ?: ""
        }
        return Pair(name, author)
    }

    fun deleteBook(book: Book, deleteOriginal: Boolean) {
        kotlin.runCatching {
            BookCacheManager.clear(book)
            if (!book.coverUrl.isNullOrEmpty()) {
                FileUtils.delete(book.coverUrl!!)
            }
            if (deleteOriginal) {
                if (book.bookUrl.isContentScheme()) {
                    val uri = book.bookUrl.toUri()
                    DocumentFile.fromSingleUri(appCtx, uri)?.delete()
                } else {
                    FileUtils.delete(book.bookUrl)
                }
            }
        }
    }

    /**
     * 下载在线的文件
     */
    suspend fun saveBookFile(
        str: String,
        fileName: String,
        source: BaseSource? = null,
    ): Uri {
        AppConfig.defaultBookTreeUri
            ?: throw NoBooksDirException()
        val inputStream = when {
            str.isAbsUrl() -> AnalyzeUrl(
                str, source = source, callTimeout = 0,
                coroutineContext = currentCoroutineContext()
            ).getInputStreamAwait()

            str.isDataUrl() -> ByteArrayInputStream(
                Base64.decode(
                    str.substringAfter("base64,"),
                    Base64.DEFAULT
                )
            )

            else -> throw NoStackTraceException("在线导入书籍支持http/https/DataURL")
        }
        return saveBookFile(inputStream, fileName)
    }

    @Throws(SecurityException::class)
    fun saveBookFile(
        inputStream: InputStream,
        fileName: String,
        onProgress: ((Long) -> Unit)? = null,
    ): Uri {
        inputStream.use {
            val defaultBookTreeUri = AppConfig.defaultBookTreeUri
            if (defaultBookTreeUri.isNullOrBlank()) throw NoBooksDirException()
            val treeUri = defaultBookTreeUri.toUri()
            return if (treeUri.isContentScheme()) {
                val treeDoc = DocumentFile.fromTreeUri(appCtx, treeUri)
                var doc = treeDoc!!.findFile(fileName)
                if (doc == null) {
                    doc = treeDoc.createFile(FileUtils.getMimeType(fileName), fileName)
                        ?: throw SecurityException("请重新设置书籍保存位置\nPermission Denial")
                }
                appCtx.contentResolver.openOutputStream(doc.uri)!!.use { oStream ->
                    it.copyBookTo(oStream, onProgress)
                }
                doc.uri
            } else {
                try {
                    val treeFile = File(treeUri.path!!)
                    val file = treeFile.getFile(fileName)
                    FileOutputStream(file).use { oStream ->
                        it.copyBookTo(oStream, onProgress)
                    }
                    Uri.fromFile(file)
                } catch (e: FileNotFoundException) {
                    throw SecurityException("请重新设置书籍保存位置\nPermission Denial\n$e").apply {
                        addSuppressed(e)
                    }
                }
            }
        }
    }

    private fun InputStream.copyBookTo(output: OutputStream, onProgress: ((Long) -> Unit)?) {
        if (onProgress == null) {
            copyTo(output)
            return
        }
        val buffer = ByteArray(64 * 1024)
        var copied = 0L
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            if (count == 0) continue
            output.write(buffer, 0, count)
            copied += count
            onProgress(copied)
        }
    }

    fun isOnBookShelf(
        fileName: String
    ): Boolean {
        return appDb.bookDao.hasFile(fileName)
    }

    //文件类书源 合并在线书籍信息 在线 > 本地
    fun mergeBook(localBook: Book, onLineBook: Book?): Book {
        onLineBook ?: return localBook
        localBook.name = onLineBook.name.ifBlank { localBook.name }
        localBook.author = onLineBook.author.ifBlank { localBook.author }
        localBook.coverUrl = onLineBook.coverUrl
        localBook.intro =
            if (onLineBook.intro.isNullOrBlank()) localBook.intro else onLineBook.intro
        localBook.save()
        return localBook
    }

    //下载book对应的远程文件 并更新Book
    private fun downloadRemoteBook(localBook: Book): Boolean {
        val webDavUrl = localBook.getRemoteUrl()
        if (webDavUrl.isNullOrBlank()) throw NoStackTraceException("Book file is not webDav File")
        try {
            AppConfig.defaultBookTreeUri
                ?: throw NoBooksDirException()
            val fileUri = runBlocking {
                val location = WebDavBookLocation.fromBook(localBook)!!
                val manager = webDavBookManager(location.serverId)
                val remote = manager.getRemoteBook(location.path) ?: error("云端文件已不存在")
                WebDavBookTransfer(manager).download(remote, false,
                    ask = { WebDavBookChoice.SAVE_COPY }, progress = { _, _ -> }).uri
            }
            if (localBook.isArchive) {
                // 压缩包
                val newBook = importArchiveFile(fileUri, localBook.originName) { name ->
                    name.contains(localBook.originName)
                }.first()
                localBook.origin = newBook.origin
                localBook.bookUrl = newBook.bookUrl
            } else {
                // txt epub pdf umd
                localBook.bookUrl = FileDoc.fromUri(fileUri, false).toString()
                localBook.originName = FileDoc.fromUri(fileUri, false).name
                localBook.save()
            }
            return true
        } catch (e: Exception) {
            e.printOnDebug()
            AppLog.put("自动下载webDav书籍失败", e)
            return false
        }
    }

}
