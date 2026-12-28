package io.legado.app.help.font

import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.Process
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.CancellationException
import splitties.init.appCtx
import java.io.File

internal data class FontMetadata(
    val name: String,
    val size: Long,
    val modified: Long,
    val supportsDelete: Boolean,
    val canonicalPath: String? = null,
)

/** The relative folder is for display only. Keep the original grant and opaque document ID for access. */
internal class FontDirectoryReader(
    private val signal: CancellationSignal,
    private val errors: MutableSet<String>,
    private val accept: (Uri, FontMetadata, String) -> Unit,
) {
    fun read(directory: String) = attemptDirectory {
        val uri = Uri.parse(directory)
        if (uri.scheme == "content") readTree(uri) else readFiles(localFontFile(directory))
    }

    private fun readFiles(root: File) {
        val folders = ArrayDeque<Pair<File, String>>()
        folders.add(root.canonicalFile to "")
        val seen = hashSetOf<File>()
        while (folders.isNotEmpty()) {
            val (parent, path) = folders.removeFirst()
            if (!seen.add(parent)) continue
            attemptDirectory {
                val writable = path.isEmpty() && parent.canWrite()
                for (child in checkNotNull(parent.listFiles())) {
                    attemptFile {
                        val isDirectory = child.isDirectory
                        if (!isDirectory && !isFontName(child.name)) return@attemptFile
                        // Do not follow a link out of the chosen folder or back into an ancestor.
                        val file = child.canonicalFile
                        if (file.parentFile != parent || file.name != child.name) return@attemptFile
                        if (isDirectory) {
                            folders.add(file to subfolder(path, file.name))
                        } else {
                            check(file.isFile && file.canRead())
                            accept(Uri.parse(file.toURI().toString()),
                                FontMetadata(file.name, file.length(), file.lastModified(), writable, file.path), path)
                        }
                    }
                }
            }
        }
    }

    private fun readTree(tree: Uri) {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val folders = ArrayDeque<Pair<String, String>>()
        folders.add(rootId to "")
        val seen = hashSetOf<String>()
        val projection = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)
        while (folders.isNotEmpty()) {
            val (parent, path) = folders.removeFirst()
            if (!seen.add(parent)) continue
            attemptDirectory {
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
                val cursor = appCtx.contentResolver.query(children, projection, null, null, null, signal)
                checkNotNull(cursor).use {
                    val idColumn = it.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
                    val nameColumn = it.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
                    val mimeColumn = it.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
                    while (it.moveToNext()) {
                        attemptFile {
                            val id = checkNotNull(it.getString(idColumn))
                            val name = it.getString(nameColumn).orEmpty()
                            if (it.getString(mimeColumn) == Document.MIME_TYPE_DIR) {
                                folders.add(id to subfolder(path, name.ifBlank { id }))
                            } else if (isFontName(name)) {
                                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                                accept(uri, it.fontMetadata(name, direct = path.isEmpty()), path)
                            }
                        }
                    }
                    check(it.isCompleteDocumentQuery())
                }
            }
        }
    }

    private fun subfolder(parent: String, name: String) = if (parent.isEmpty()) name else "$parent/$name"

    private fun isFontName(name: String) = name.endsWith(".ttf", true) || name.endsWith(".otf", true)

    private inline fun attemptDirectory(action: () -> Unit) =
        attempt("部分字体目录无法读取，请重新选择目录", action)

    private inline fun attemptFile(action: () -> Unit) =
        attempt("部分字体文件无法读取，请检查目录权限", action)

    private inline fun attempt(message: String, action: () -> Unit) {
        if (signal.isCanceled) throw CancellationException()
        try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (signal.isCanceled) throw CancellationException()
            errors += message
        }
    }
}

internal fun Cursor.isCompleteDocumentQuery(): Boolean =
    !extras.getBoolean(DocumentsContract.EXTRA_LOADING) &&
        extras.getCharSequence(DocumentsContract.EXTRA_ERROR).isNullOrEmpty()

internal fun Cursor.fontMetadata(name: String, direct: Boolean): FontMetadata {
    fun number(column: String) = getColumnIndex(column).takeIf { it >= 0 }?.let(::getLong) ?: 0L
    val supportsDelete = direct && number(Document.COLUMN_FLAGS) and Document.FLAG_SUPPORTS_DELETE.toLong() != 0L
    return FontMetadata(name, number(Document.COLUMN_SIZE), number(Document.COLUMN_LAST_MODIFIED), supportsDelete)
}

internal fun Uri.hasFontWritePermission(): Boolean =
    appCtx.checkUriPermission(this, Process.myPid(), Process.myUid(),
        Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED

internal fun localFontFile(value: String): File {
    File(value).takeIf { it.isAbsolute }?.let { return it }
    require(Uri.parse(value).scheme == "file") { "无效本地字体路径" }
    return File(java.net.URI(value.replace(" ", "%20")))
}
