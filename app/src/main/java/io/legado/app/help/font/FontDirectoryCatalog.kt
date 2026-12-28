package io.legado.app.help.font

import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.util.AtomicFile
import androidx.annotation.Keep
import androidx.documentfile.provider.DocumentFile
import com.google.gson.annotations.SerializedName
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.NgInterfaceFontStore
import io.legado.app.help.resource.ResourceFiles
import io.legado.app.help.resource.ResourceRepository
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

internal data class FontFileEntry(
    val id: String,
    val name: String,
    val uri: String,
    val size: Long,
    val managed: LocalFontAsset?,
    val canDelete: Boolean,
    val directoryUri: String?,
    val sha256: String?,
    val deleteUnavailableReason: String? = null,
    val relativeFolder: String = "",
    val modified: Long = 0L,
    val sourceLabel: String? = null,
    val needsWriteCheck: Boolean = false,
)

internal data class FontDirectorySnapshot(
    val entries: List<FontFileEntry>,
    val errors: List<String>,
    val complete: Boolean = true,
)

/** Read-only directory discovery. Only resource downloads create app-owned font files. */
internal object FontDirectoryCatalog {
    private data class Stamp(val uri: String, val size: Long, val modified: Long)
    private data class Fingerprint(val sha256: String, val size: Long)
    @Keep
    private data class PendingFontReset(
        @SerializedName("uri") val uri: String,
        @SerializedName("directory") val directory: String?,
    )

    private val pendingResetFile get() = File(ResourceFiles.root, "pending-external-font-reset.json")
    private val fingerprints = object : LinkedHashMap<Stamp, Fingerprint>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Stamp, Fingerprint>?) = size > 256
    }

    fun identity(value: String): String = requireNotNull(
        FontStoragePaths.normalize(value),
    ) { "无效字体路径" }

    fun list(refresh: Boolean = false): List<FontFileEntry> = scan(refresh).entries

    /** Put the resource that opened a picker first without changing the active font. */
    fun prioritize(entries: List<FontFileEntry>, preferredPath: String?): List<FontFileEntry> {
        if (preferredPath.isNullOrBlank()) return entries
        val preferred = runCatching { identity(preferredPath) }.getOrNull() ?: return entries
        val index = entries.indexOfFirst { it.id == preferred }
        if (index <= 0) return entries
        return listOf(entries[index]) + entries.take(index) + entries.drop(index + 1)
    }

    /** Keep quick scans atomic. Slow trees can already be searched while later folders load. */
    fun pickerSnapshots() = channelFlow<FontDirectorySnapshot> {
        send(scanForPicker { trySend(it) })
    }.conflate()

    suspend fun scanForPicker(): FontDirectorySnapshot = scanForPicker(null)

    private suspend fun scanForPicker(
        progress: ((FontDirectorySnapshot) -> Unit)?,
    ): FontDirectorySnapshot = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            continuation.resumeWith(runCatching { scan(refresh = false, forPicker = true, signal, progress) })
        }
    }

    fun scan(refresh: Boolean = false): FontDirectorySnapshot =
        scan(refresh, forPicker = false, CancellationSignal())

    private fun scan(
        refresh: Boolean,
        forPicker: Boolean,
        signal: CancellationSignal,
        progress: ((FontDirectorySnapshot) -> Unit)? = null,
    ): FontDirectorySnapshot {
        if (refresh) synchronized(fingerprints) { fingerprints.clear() }
        val entries = linkedMapOf<String, FontFileEntry>()
        val errors = linkedSetOf<String>()
        var nextUpdate = System.nanoTime() + 150_000_000L
        var nextCount = 1
        synchronized(FontLibraryStore.lock) {
            runCatching { recoverPendingReset() }.onFailure {
                if (it is CancellationException) throw it
                errors += "字体删除后尚未完成设置切换，请检查目录权限后重试"
            }
        }
        FontLibraryStore.list(refresh).forEach { asset ->
            asset.paths.forEach { path ->
                val file = File(path)
                val one = asset.copy(path = path, paths = listOf(path), size = file.length())
                val entry = FontFileEntry(identity(path), asset.name, file.toURI().toString(), file.length(),
                    one, file.parentFile?.canWrite() == true, null, asset.id)
                entries[entry.id] = entry
            }
        }
        // Recover names of legacy hash-named copies only from possible matches.
        val unnamed = Regex("本地字体 [a-f0-9]{8}")
        val sizes = entries.values.filter { it.name.matches(unnamed) }.mapTo(hashSetOf()) { it.size }
        val resolver = FontStoragePaths.Resolver()
        directories().forEach { directory ->
            FontDirectoryReader(signal, errors) { uri, metadata, folder ->
                val id = metadata.canonicalPath ?: requireNotNull(resolver.normalize(uri.toString()))
                val previous = entries[id]
                if (previous?.managed != null) return@FontDirectoryReader
                val matchLegacy = sizes.isNotEmpty() && (metadata.size == 0L || metadata.size in sizes)
                val entry = externalEntry(uri, directory, metadata, id, folder, refresh,
                    verify = (!forPicker && folder.isEmpty()) || matchLegacy, signal = signal)
                // Two grants can expose the same document. Resolve deferred permissions
                // only for competing aliases, so a read-only tree cannot hide a writable one.
                if (previous == null ||
                    (previous.relativeFolder.isNotEmpty() && folder.isEmpty()) ||
                    (previous.uri != entry.uri && entry.hasDeleteAccess() && !previous.hasDeleteAccess())
                ) {
                    entries[id] = entry
                }
                // Bound the total work of sorting intermediate lists even on very large trees.
                if (progress != null && entries.size >= nextCount && System.nanoTime() >= nextUpdate) {
                    progress(FontDirectorySnapshot(labeledFonts(entries.values, unnamed), emptyList(), complete = false))
                    nextCount = entries.size * 2
                    nextUpdate = System.nanoTime() + 250_000_000L
                }
            }.read(directory)
        }
        // Old selections may reference a single file outside the currently selected directory.
        appCtx.getPrefString("ngInterfaceFont.choice")?.takeUnless { it.isBlank() || it in NgInterfaceFontStore.systemChoices }?.let { choice ->
            try {
                val id = identity(choice)
                if (id !in entries) {
                    entries[id] = readExternal(Uri.parse(choice), null, NgInterfaceFontStore.name(appCtx), refresh,
                        NgInterfaceFontStore.choiceSubfolder(appCtx))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                errors += "部分字体文件无法读取，请检查目录权限"
            }
        }
        return FontDirectorySnapshot(labeledFonts(entries.values, unnamed), errors.toList())
    }

    private fun labeledFonts(entries: Collection<FontFileEntry>, unnamed: Regex): List<FontFileEntry> {
        val sourceNames = entries.filter { it.managed == null && it.sha256 != null }.associate { it.sha256 to it.name }
        val named = entries.map { entry ->
            if (entry.managed != null && entry.name.matches(unnamed)) {
                sourceNames[entry.sha256]?.let { entry.copy(name = it) } ?: entry
            } else entry
        }
        val labeled = named.groupBy { it.name.lowercase() }.values.flatMap { group ->
            if (group.size == 1) return@flatMap group
            val paths = group.associateWith { it.folderLabel() }
            val labels = paths.mapValues { (entry, path) ->
                entry.relativeFolder.ifEmpty { path.substringAfterLast('/').substringAfterLast('\\') }
            }
            val counts = labels.values.groupingBy { it }.eachCount()
            group.map { entry ->
                val label = labels.getValue(entry)
                entry.copy(sourceLabel = if (counts[label] == 1) label else paths.getValue(entry))
            }
        }
        return labeled.sortedWith(compareBy<FontFileEntry> { it.name.lowercase() }.thenBy { it.id })
    }

    private fun FontFileEntry.folderLabel(): String {
        val directory = directoryUri ?: return id.substringBeforeLast(File.separator, id)
        val root = Uri.parse(directory)
        val label = if (root.scheme == "content") DocumentsContract.getTreeDocumentId(root)
            else localFontFile(directory).path
        return if (relativeFolder.isEmpty()) label else "$label/$relativeFolder"
    }

    fun registerDirectory(uri: Uri) {
        if (uri.scheme == "content") {
            val tree = requireNotNull(DocumentFile.fromTreeUri(appCtx, uri)) { "目录不可用" }
            require(tree.isDirectory && tree.canRead()) { "无法读取目录，请重新授权" }
        } else {
            val folder = localFontFile(uri.toString())
            require(folder.isDirectory && folder.canRead()) { "无法读取目录" }
        }
        appCtx.putPrefString(NgInterfaceFontStore.DIRECTORY, uri.toString())
        FontLibraryStore.notifyChanged()
    }

    suspend fun delete(entry: FontFileEntry, confirmedUsages: List<String>? = null) = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        if (entry.managed != null) {
            ResourceRepository.deleteFont(entry.managed, confirmedUsages)
            return@withContext
        }
        withContext(NonCancellable) {
            synchronized(FontLibraryStore.lock) {
                recoverPendingReset()
                deleteExternal(entry, confirmedUsages)
            }
        }
    }

    private fun deleteExternal(entry: FontFileEntry, confirmedUsages: List<String>?) {
        check(entry.relativeFolder.isEmpty() && entry.canDelete && entry.sha256 != null) {
            entry.deleteUnavailableReason ?: "请刷新字体列表后重试"
        }
        val allowed = entry.directoryUri?.let { directory ->
            directory in directories() && isChild(entry.uri, directory)
        } ?: (NgInterfaceFontStore.choiceSubfolder(appCtx).isEmpty() && appCtx.getPrefString("ngInterfaceFont.choice")
            ?.takeUnless { it.isBlank() || it in NgInterfaceFontStore.systemChoices }
            ?.let { identity(it) == entry.id } == true)
        check(allowed) { "字体来源已变化，请刷新列表后重试" }
        val current = readExternal(Uri.parse(entry.uri), entry.directoryUri, entry.name, refresh = true)
        check(current.id == entry.id && current.sha256 != null && current.sha256 == entry.sha256) {
            "字体文件已变化，请刷新后重新确认"
        }
        check(current.canDelete) { current.deleteUnavailableReason ?: "没有删除权限或此来源不支持删除，请重新选择目录授权" }
        FontUsageInspector.verifyDeletion(listOf(entry.uri), confirmedUsages)
        if (confirmedUsages != null) {
            ResourceFiles.writeJson(pendingResetFile, PendingFontReset(entry.uri, entry.directoryUri))
        }
        val uri = Uri.parse(current.uri)
        if (uri.scheme == "content") {
            check(DocumentsContract.deleteDocument(appCtx.contentResolver, uri)) { "未能删除原文件，请检查目录权限" }
            confirmDocumentDeleted(uri, entry.directoryUri)
        } else {
            val file = localFontFile(current.uri)
            check(file.isFile && file.delete() && !file.exists()) { "未能删除原文件，请检查目录权限" }
        }
        if (confirmedUsages != null) completePendingReset(entry.uri)
        synchronized(fingerprints) { fingerprints.keys.removeAll { identity(it.uri) == entry.id } }
        FontLibraryStore.notifyChanged()
    }

    /** Recovery only switches references after confirming absence; it never deletes an external file. */
    private fun recoverPendingReset() {
        val pending = ResourceFiles.readJson(pendingResetFile, PendingFontReset::class.java) ?: return
        val uri = Uri.parse(pending.uri)
        val exists = if (uri.scheme == "content") {
            documentExists(uri, pending.directory)
        } else {
            val file = localFontFile(pending.uri)
            val names = requireNotNull(file.parentFile?.list()) { "无法核对字体目录" }
            file.name in names
        }
        if (exists) {
            AtomicFile(pendingResetFile).delete()
        } else {
            completePendingReset(pending.uri)
            FontLibraryStore.notifyChanged()
        }
    }

    private fun completePendingReset(uri: String) {
        FontUsageInspector.resetAfterDeletion(listOf(uri))
        AtomicFile(pendingResetFile).delete()
    }

    /** Missing documents may return null or lose their grant; confirm absence before reporting success. */
    internal fun confirmDocumentDeleted(uri: Uri, directory: String?) {
        check(!documentExists(uri, directory)) { "原文件仍存在，未能删除" }
    }

    private fun documentExists(uri: Uri, directory: String?): Boolean {
        val directoryConfirmed = directory?.let {
            if (isChild(uri.toString(), it, requireComplete = true)) return true
            true
        } ?: false
        val documentCursor = try {
            appCtx.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A deleted tree URI can fail enforceTree with a missing-file exception, not just lose its grant.
            // Only a complete parent listing can independently prove absence when that query fails.
            if (!directoryConfirmed) throw IllegalStateException("无法确认删除结果，请刷新后重试", error)
            null
        }
        val documentExists = documentCursor?.use { cursor ->
            // Keep malformed cursor/iteration failures outside the query exception handling.
            cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            when {
                cursor.moveToFirst() -> true
                cursor.isCompleteDocumentQuery() -> false
                else -> null
            }
        }
        return documentExists ?: if (directoryConfirmed) false else error("无法确认删除结果，请刷新后重试")
    }

    private fun directories(): List<String> = listOfNotNull(
        appCtx.getPrefString(NgInterfaceFontStore.DIRECTORY), appCtx.getPrefString(PreferKey.fontFolder),
    ).filter { it.isNotBlank() }.distinct()

    private fun FontFileEntry.hasDeleteAccess(): Boolean =
        canDelete || (needsWriteCheck && Uri.parse(uri).hasFontWritePermission())

    /** Pin the bytes of a visible delete target before enabling its button. Delete re-reads them. */
    fun deletionTarget(entry: FontFileEntry): FontFileEntry {
        check(entry.relativeFolder.isEmpty() && entry.hasDeleteAccess()) { "该字体不可删除" }
        if (entry.sha256 != null) return entry
        val current = readExternal(Uri.parse(entry.uri), entry.directoryUri, entry.name, refresh = false)
        check(current.canDelete && current.id == entry.id && current.name == entry.name &&
            (entry.size == 0L || current.size == entry.size) &&
            (entry.modified == 0L || current.modified == entry.modified)
        ) { "字体文件已变化，请刷新后重新确认" }
        return current.copy(sourceLabel = entry.sourceLabel)
    }

    private fun readExternal(
        uri: Uri, directory: String?, fallbackName: String, refresh: Boolean, folder: String = "",
    ): FontFileEntry {
        val value = uri.toString()
        val metadata = if (uri.scheme == "content") {
            val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_FLAGS,
                DocumentsContract.Document.COLUMN_MIME_TYPE)
            requireNotNull(appCtx.contentResolver.query(uri, projection, null, null, null)) { "字体不可读取" }.use { cursor ->
                check(cursor.moveToFirst()) { "字体已不存在" }
                fun text(column: String): String? = cursor.getColumnIndex(column).takeIf { it >= 0 }?.let(cursor::getString)
                check(text(DocumentsContract.Document.COLUMN_MIME_TYPE) != DocumentsContract.Document.MIME_TYPE_DIR) { "请选择字体文件" }
                val name = text(DocumentsContract.Document.COLUMN_DISPLAY_NAME)?.takeIf { it.isNotBlank() } ?: fallbackName
                cursor.fontMetadata(name, direct = true)
            }
        } else {
            val file = localFontFile(value)
            require(file.isFile && file.canRead()) { "字体不可读取" }
            FontMetadata(file.name, file.length(), file.lastModified(), file.parentFile?.canWrite() == true)
        }
        return externalEntry(uri, directory, metadata, identity(value), folder, refresh, verify = true)
    }

    private fun externalEntry(
        uri: Uri, directory: String?, metadata: FontMetadata, id: String, folder: String,
        refresh: Boolean, verify: Boolean, signal: CancellationSignal? = null,
    ): FontFileEntry {
        val value = uri.toString()
        val digest = if (verify) {
            val stamp = Stamp(value, metadata.size, metadata.modified)
            val cached = synchronized(fingerprints) { if (refresh) null else fingerprints[stamp] }
            cached ?: (if (uri.scheme == "content") appCtx.contentResolver.openInputStream(uri)
                else localFontFile(value).inputStream()).let { input ->
                requireNotNull(input) { "字体不可读取" }.use { fingerprint(it, signal) }
            }.also { synchronized(fingerprints) { fingerprints[stamp] = it } }
        } else null
        val unresolved = FontStoragePaths.hasUnresolvedVolume(value, id)
        val reason = when {
            folder.isNotEmpty() -> "子目录中的字体请使用文件管理器删除"
            unresolved -> "无法核对此存储卷的字体使用情况，请使用文件管理器删除"
            else -> null
        }
        // A provider flag alone never authorizes deletion. Defer the per-document IPC until
        // the picker actually needs a visible delete button. Management still checks up front.
        val candidate = metadata.supportsDelete && reason == null
        val needsWriteCheck = candidate && uri.scheme == "content" && !verify
        val canDelete = candidate && !needsWriteCheck && (uri.scheme != "content" || uri.hasFontWritePermission())
        return FontFileEntry(id, metadata.name, value, digest?.size ?: metadata.size, null,
            canDelete, directory, digest?.sha256, reason, folder, metadata.modified, needsWriteCheck = needsWriteCheck)
    }

    private fun isChild(value: String, directory: String, requireComplete: Boolean = false): Boolean {
        val uri = Uri.parse(value)
        val parent = Uri.parse(directory)
        if (parent.scheme != "content") return localFontFile(value).canonicalFile.parentFile == localFontFile(directory).canonicalFile
        if (uri.scheme != "content" || uri.authority != parent.authority) return false
        // Match an actual current tree child; do not authorize arbitrary URIs merely by a prefix.
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(parent, DocumentsContract.getTreeDocumentId(parent))
        return requireNotNull(appCtx.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)) {
            "无法核对目录权限"
        }.use { cursor ->
            if (requireComplete) check(cursor.isCompleteDocumentQuery()) { "无法确认删除结果，请刷新后重试" }
            val documentIdColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            var found = false
            while (cursor.moveToNext()) {
                val child = DocumentsContract.buildDocumentUriUsingTree(parent, cursor.getString(documentIdColumn))
                if (identity(child.toString()) == identity(value)) found = true
            }
            found
        }
    }

    private fun fingerprint(input: InputStream, signal: CancellationSignal?): Fingerprint {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = ByteArray(32 * 1024)
        var size = 0L
        while (true) {
            if (signal?.isCanceled == true) throw CancellationException()
            val count = input.read(bytes)
            if (count < 0) break
            digest.update(bytes, 0, count)
            size += count
        }
        return Fingerprint(digest.digest().joinToString("") { "%02x".format(it) }, size)
    }
}
