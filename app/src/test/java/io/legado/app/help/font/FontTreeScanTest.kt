package io.legado.app.help.font

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.NgInterfaceFontStore
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.utils.defaultSharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import splitties.init.injectAsAppCtx
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31, 35], application = InterfaceFontTestApplication::class)
class FontTreeScanTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val preferences = context.defaultSharedPreferences
    private val previous = listOf(PreferKey.fontFolder, NgInterfaceFontStore.DIRECTORY, "ngInterfaceFont.choice")
        .associateWith { preferences.getString(it, null) }
    private val authority = "fonts.test.${UUID.randomUUID()}"
    private val tree = DocumentsContract.buildTreeDocumentUri(authority, "root")
    private val provider = FontTreeProvider()

    @Before fun setup() {
        provider.attachInfo(context, ProviderInfo().apply { authority = this@FontTreeScanTest.authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
        preferences.edit().putString(PreferKey.fontFolder, tree.toString())
            .remove(NgInterfaceFontStore.DIRECTORY).putString("ngInterfaceFont.choice", "system").commit()
    }

    @After fun restore() {
        preferences.edit().apply { previous.forEach { (key, value) -> putString(key, value) } }.commit()
        provider.source.delete()
    }

    @Test fun flatTreeUsesOneListingAndNoPerFileQueriesOrStreams() = runBlocking {
        for (count in listOf(3, 320, 320)) {
            provider.children["root"] = List(count) { FontTreeRow("id:$it", "字体 $it.TTF") }
            provider.listed.clear()
            val snapshot = FontDirectoryCatalog.scanForPicker()
            assertTrue(snapshot.errors.toString(), snapshot.errors.isEmpty())
            val entries = snapshot.entries.filter { it.directoryUri == tree.toString() }
            assertEquals(count, entries.map { it.id }.toSet().size)
            assertTrue(entries.all { it.size == provider.source.length() && it.sha256 == null })
            assertTrue(entries.all { it.needsWriteCheck && !it.canDelete })
            assertEquals(listOf("root"), provider.listed)
            assertEquals(0, provider.documentQueries)
            assertEquals(0, provider.opens)
        }
    }

    class PermissionApplication : Application() {
        var writable: Uri? = null
        val checked = mutableListOf<Uri>()

        override fun onCreate() {
            super.onCreate()
            injectAsAppCtx()
        }

        override fun checkUriPermission(uri: Uri, pid: Int, uid: Int, modeFlags: Int): Int {
            if (modeFlags != Intent.FLAG_GRANT_WRITE_URI_PERMISSION) {
                return super.checkUriPermission(uri, pid, uid, modeFlags)
            }
            checked += uri
            return if (uri == writable) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        }
    }

    @Test
    @Config(application = PermissionApplication::class)
    fun pickerDefersWriteChecksAndOnlyPinsAnAuthorizedTarget() = runBlocking {
        val app = context as PermissionApplication
        provider.children["root"] = List(320) { FontTreeRow("id:$it", "font-$it.ttf") }
        val entry = FontDirectoryCatalog.scanForPicker().entries.first { it.name == "font-42.ttf" }
        assertTrue(app.checked.isEmpty())
        assertFalse(entry.canDelete)
        assertThrows(IllegalStateException::class.java) { FontDirectoryCatalog.deletionTarget(entry) }
        assertEquals(0, provider.opens)
        val uri = Uri.parse(entry.uri)
        assertEquals(listOf(uri), app.checked)
        app.writable = uri
        val pinned = FontDirectoryCatalog.deletionTarget(entry)
        assertTrue(pinned.canDelete)
        assertFalse(pinned.needsWriteCheck)
        assertNotNull(pinned.sha256)
        assertEquals(setOf(uri), app.checked.toSet())
        assertEquals(1, provider.opens)
        assertEquals(0, provider.deletes)
    }

    @Test fun slowPickerCanSearchFirstResultsBeforeLastDirectoryFinishes() = runBlocking {
        val received = CountDownLatch(1)
        provider.children["root"] = listOf(FontTreeRow("first", "Alpha.ttf"), folder("later", "子目录"))
        provider.children["later"] = listOf(FontTreeRow("second", "Beta.ttf"))
        provider.beforeListing = { id ->
            if (id == "root") Thread.sleep(180)
            if (id == "later") check(received.await(5, TimeUnit.SECONDS))
        }
        val snapshots = FontDirectoryCatalog.pickerSnapshots().onEach {
            if (!it.complete) received.countDown()
        }.toList()
        assertFalse(snapshots.first().complete)
        assertEquals(listOf("Alpha.ttf"), snapshots.first().entries.map { it.name })
        assertTrue(snapshots.last().complete)
        assertEquals(listOf("Alpha.ttf", "Beta.ttf"), snapshots.last().entries.map { it.name })
        assertFalse(snapshots.last().entries.last().needsWriteCheck)
        assertEquals(0, provider.documentQueries)
        assertEquals(0, provider.opens)
    }

    @Test
    @Config(application = PermissionApplication::class)
    fun duplicateDirectDocumentsKeepTheWritableTreeRegardlessOfListingOrder() = runBlocking {
        val app = context as PermissionApplication
        val other = DocumentsContract.buildTreeDocumentUri(authority, "other")
        val row = FontTreeRow("shared", "shared.ttf")
        provider.children["root"] = listOf(row)
        provider.children["other"] = listOf(row)
        preferences.edit().putString(NgInterfaceFontStore.DIRECTORY, other.toString()).commit()
        for (writableTree in listOf(tree, other)) {
            val writable = DocumentsContract.buildDocumentUriUsingTree(writableTree, row.id)
            app.writable = writable
            val picked = FontDirectoryCatalog.scanForPicker().entries.single { it.name == row.name }
            assertEquals(writable.toString(), picked.uri)
            assertEquals(writableTree.toString(), picked.directoryUri)
            assertNull(picked.sha256)
        }
        assertEquals(0, provider.opens)
        assertEquals(0, provider.deletes)
    }

    @Test fun opaqueChildrenCanBeOpenedWithoutGrantingNestedDeletionOrFollowingCycles() {
        val same = "书体.otf"
        provider.children["root"] = listOf(FontTreeRow("a", same), folder("f1", "甲"), folder("f2", "乙"))
        provider.children["f1"] = listOf(FontTreeRow("b", same), folder("f3", "丙"))
        provider.children["f2"] = listOf(folder("f1", "甲"), folder("root", "回环"))
        provider.children["f3"] = listOf(FontTreeRow("c +:中", same), FontTreeRow("c +:中", same), FontTreeRow("x", "note.txt"))
        val snapshot = runBlocking { FontDirectoryCatalog.scanForPicker() }
        assertTrue(snapshot.errors.toString(), snapshot.errors.isEmpty())
        assertEquals(listOf("root", "f1", "f2", "f3"), provider.listed)
        val fonts = snapshot.entries.filter { it.name == same }
        assertEquals(setOf("", "甲", "甲/丙"), fonts.map { it.relativeFolder }.toSet())
        assertEquals(3, fonts.mapNotNull { it.sourceLabel }.distinct().size)
        val nested = fonts.single { it.relativeFolder == "甲/丙" }
        assertEquals(DocumentsContract.buildDocumentUriUsingTree(tree, "c +:中").toString(), nested.uri)
        val bytes = context.contentResolver.openInputStream(Uri.parse(nested.uri))!!.use { it.readBytes() }
        assertArrayEquals(provider.source.readBytes(), bytes)
        assertFalse(nested.canDelete)
        assertThrows(IllegalStateException::class.java) {
            runBlocking { FontDirectoryCatalog.delete(nested.copy(canDelete = true, sha256 = "bad")) }
        }
        assertEquals(0, provider.deletes)
    }

    @Test fun deniedDocumentAndSubtreeOrIncompleteCursorDoNotHideOtherResults() = runBlocking {
        provider.children["root"] = listOf(FontTreeRow("bad", "denied.ttf"), folder("blocked", "不可读"),
            folder("ok", "可读"), FontTreeRow("last", "last.ttf"))
        provider.children["ok"] = listOf(FontTreeRow("good", "good.ttf"))
        provider.blocked = "blocked"
        provider.deniedFile = "bad"
        val partial = FontDirectoryCatalog.scanForPicker()
        assertTrue(partial.errors.isNotEmpty())
        assertTrue(partial.entries.any { it.name == "good.ttf" })
        assertTrue(partial.entries.any { it.name == "last.ttf" })
        val verified = FontDirectoryCatalog.scan(refresh = true)
        assertEquals(setOf("good.ttf", "last.ttf"), verified.entries.filter { it.directoryUri != null }.map { it.name }.toSet())
        assertEquals(2, verified.errors.size)
        provider.children["root"] = emptyList()
        assertTrue(FontDirectoryCatalog.scanForPicker().errors.isEmpty())
        provider.extras.putBoolean(DocumentsContract.EXTRA_LOADING, true)
        assertTrue(FontDirectoryCatalog.scanForPicker().errors.isNotEmpty())
        provider.extras.clear()
        provider.extras.putString(DocumentsContract.EXTRA_ERROR, "failed")
        assertTrue(FontDirectoryCatalog.scanForPicker().errors.isNotEmpty())
    }

    @Test fun cancellingDuringQueryStopsTraversalAndOnlyNewFolderCanPublish() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        provider.children["root"] = listOf(folder("old", "旧目录"))
        provider.children["new"] = listOf(FontTreeRow("newFont", "新字体.ttf"))
        provider.beforeListing = { id ->
            if (id == "root") {
                started.countDown()
                check(release.await(10, TimeUnit.SECONDS))
            }
        }
        var published: List<String> = emptyList()
        val old = launch(Dispatchers.Default) { published = FontDirectoryCatalog.scanForPicker().entries.map { it.name } }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            old.cancel()
            val next = DocumentsContract.buildTreeDocumentUri(authority, "new")
            preferences.edit().putString(PreferKey.fontFolder, next.toString()).commit()
            published = FontDirectoryCatalog.scanForPicker().entries.map { it.name }
        } finally {
            release.countDown()
            old.join()
        }
        assertEquals(listOf("新字体.ttf"), published)
        assertFalse("old" in provider.listed)
        provider.beforeListing = { throw CancellationException() }
        assertThrows(CancellationException::class.java) { runBlocking { FontDirectoryCatalog.scanForPicker() } }
        Unit
    }

    private fun folder(id: String, name: String) = FontTreeRow(id, name, Document.MIME_TYPE_DIR)
}

internal data class FontTreeRow(val id: String, val name: String, val type: String = "font/ttf")

/** One real TTF backs many separate virtual documents. No device folders are opened or modified. */
internal class FontTreeProvider : ContentProvider() {
    val children = mutableMapOf<String, List<FontTreeRow>>()
    val listed = mutableListOf<String>()
    val extras = Bundle()
    var documentQueries = 0
    var opens = 0
    var deletes = 0
    var blocked: String? = null
    var deniedFile: String? = null
    var beforeListing: (String) -> Unit = {}
    lateinit var source: File

    override fun onCreate(): Boolean {
        val app = requireNotNull(context)
        source = File.createTempFile("font-tree-", ".ttf", app.cacheDir)
        app.assets.open("font/number.ttf").use { input -> source.outputStream().use { input.copyTo(it) } }
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val id = DocumentsContract.getDocumentId(uri)
        val rows = if (uri.lastPathSegment == "children") {
            if (id == blocked) throw SecurityException()
            beforeListing(id)
            listed += id
            children.getValue(id)
        } else {
            documentQueries++
            if (id in children) listOf(FontTreeRow(id, id, Document.MIME_TYPE_DIR))
            else children.values.flatten().filter { it.id == id }
        }
        val columns = requireNotNull(projection).toList().toTypedArray()
        val result = object : MatrixCursor(columns) {
            override fun getExtras() = this@FontTreeProvider.extras
        }
        for (row in rows) result.addRow(columns.map {
            when (it) {
                Document.COLUMN_DOCUMENT_ID -> row.id
                Document.COLUMN_DISPLAY_NAME -> row.name
                Document.COLUMN_MIME_TYPE -> row.type
                Document.COLUMN_FLAGS -> Document.FLAG_SUPPORTS_DELETE
                Document.COLUMN_SIZE -> source.length()
                Document.COLUMN_LAST_MODIFIED -> source.lastModified()
                else -> null
            }
        }.toTypedArray<Any?>())
        return result
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        opens++
        if (DocumentsContract.getDocumentId(uri) == deniedFile) throw SecurityException()
        return ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "font/ttf"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = ++deletes
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
