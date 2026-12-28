package io.legado.app.help.font

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import splitties.init.appCtx
import java.io.File

/** Resolve SAF aliases using roots reported by Android, never by assuming a /storage/<id> path. */
internal object FontStoragePaths {
    private const val PROVIDER = "content://com.android.externalstorage.documents/"

    fun normalize(value: String?): String? = if (value?.startsWith(PROVIDER) == true) {
        Resolver().normalize(value)
    } else FontReferenceIdentity.normalize(value)

    /** One scan shares volume discovery. Re-check mounted roots for later scans and deletion. */
    class Resolver {
        private val primary by lazy { Environment.getExternalStorageDirectory().canonicalFile }
        private val secondary by lazy { secondaryRoots() }

        fun normalize(value: String): String? = FontReferenceIdentity.normalize(value) { volume ->
            if (volume == "primary") primary else secondary[volume]
        }
    }

    private fun secondaryRoots(): Map<String, File> {
        val roots = sortedMapOf<String, File>(String.CASE_INSENSITIVE_ORDER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val manager = appCtx.getSystemService(Context.STORAGE_SERVICE) as StorageManager
            manager.storageVolumes.forEach { volume ->
                val id = volume.uuid
                val directory = volume.directory
                if (!volume.isPrimary && id != null && directory?.isDirectory == true) {
                    roots[id] = directory.canonicalFile
                }
            }
        }
        // Public API on 21-29 also identifies each mounted app-accessible secondary volume.
        appCtx.getExternalFilesDirs(null).filterNotNull().forEach { files ->
            val actual = files.canonicalFile
            val packageDir = actual.parentFile
            val dataDir = packageDir?.parentFile
            val androidDir = dataDir?.parentFile
            val root = androidDir?.parentFile
            if (actual.name == "files" && packageDir?.name == appCtx.packageName && dataDir?.name == "data" &&
                androidDir?.name == "Android" && root != null && root.isDirectory &&
                root.name.matches(Regex("[A-Fa-f0-9]{4,}(?:-[A-Fa-f0-9]+)+")) &&
                File(root, "Android/data/${appCtx.packageName}/files").canonicalFile == actual) {
                if (root.name !in roots) roots[root.name] = root
            }
        }
        return roots
    }

    fun hasUnresolvedVolume(value: String, identity: String): Boolean = value.startsWith(PROVIDER) &&
        identity.startsWith("document:com.android.externalstorage.documents:")
}
