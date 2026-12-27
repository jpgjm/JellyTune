package com.example.jellytune.download

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.net.toUri
import com.example.jellytune.AppInfo
import com.example.jellytune.log.AppLog
import java.io.File
import java.io.IOException

private const val TAG = "SaveFolders"

/**
 * Save folders on Android.
 * - Default: Download/JellyTune through MediaStore (MediaStore.Downloads, RELATIVE_PATH, IS_PENDING while
 *   writing). An app may add files to Downloads and read, update and delete its own files without any
 *   permission (scoped storage). The location is the content://media/… URI.
 * - Custom: a folder picked with ACTION_OPEN_DOCUMENT_TREE; the read and write grant is persisted
 *   (takePersistableUriPermission). The location is the document URI inside the tree.
 */
class AndroidSaveFolderAccess(private val context: Context) : SaveFolderAccess {
    private val resolver = context.contentResolver

    @Suppress("DEPRECATION") // Only builds the path string shown in Settings; files go through MediaStore
    override val defaultPath: String
        get() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), AppInfo.NAME).path

    override fun defaultTarget(): SaveTarget = MediaStoreDownloadsTarget(context)

    private fun canWrite(uri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission && it.isReadPermission }

    /** The tree still exists (renaming, moving or deleting it through SAF revokes the grant, a delete from a shell doesn't). */
    private fun treeExists(uri: Uri): Boolean = try {
        val doc = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        resolver.query(doc, arrayOf(Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.moveToFirst() } == true
    } catch (e: Exception) {
        AppLog.w(TAG, "tree $uri: $e")
        false
    }

    override fun customPath(token: String): String? {
        val uri = token.toUri()
        if (!canWrite(uri)) {
            AppLog.w(TAG, "no persisted read/write permission for $uri")
            return null
        }
        if (!treeExists(uri)) return null
        return treeRealPath(uri)
    }

    override fun customName(token: String): String = treeRealPath(token.toUri()).substringAfterLast('/')

    override fun customTarget(token: String): SaveTarget? {
        val uri = token.toUri()
        return if (canWrite(uri) && treeExists(uri)) SafTreeTarget(context, uri) else null
    }

    /**
     * Keeps the new folder's grant. The old grant is kept too: tracks downloaded there stay playable
     * (persisted grants are limited to 512 per app, far more than a user picks).
     */
    override fun onCustomReplaced(oldToken: String?, newToken: String) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        resolver.takePersistableUriPermission(newToken.toUri(), flags)
        AppLog.d(TAG, "takePersistableUriPermission $newToken (previous $oldToken kept)")
    }

    override fun exists(location: String): Boolean = try {
        resolver.query(location.toUri(), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { it.moveToFirst() } == true
    } catch (e: Exception) {
        // SecurityException after the grant was removed, IllegalArgumentException for a deleted document
        AppLog.d(TAG, "exists $location: $e")
        false
    }

    override fun playableUri(location: String): String? = if (exists(location)) location else null

    override fun readText(location: String): String? = try {
        resolver.openInputStream(location.toUri())?.use { it.readBytes().decodeToString() }
    } catch (e: Exception) {
        AppLog.w(TAG, "read $location: $e")
        null
    }

    override fun delete(location: String): Boolean = try {
        val uri = location.toUri()
        if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.deleteDocument(resolver, uri)
        else resolver.delete(uri, null, null) > 0
    } catch (e: Exception) {
        AppLog.w(TAG, "delete $location: $e")
        !exists(location)
    }

    companion object {
        /** "primary:Download/X" → /storage/emulated/0/Download/X; other providers keep the URI. */
        @Suppress("DEPRECATION")
        fun treeRealPath(treeUri: Uri): String {
            if (treeUri.authority != "com.android.externalstorage.documents") return treeUri.toString()
            val id = DocumentsContract.getTreeDocumentId(treeUri)
            val volume = id.substringBefore(':')
            val rel = id.substringAfter(':', "")
            val base = if (volume == "primary") Environment.getExternalStorageDirectory().path else "/storage/$volume"
            return if (rel.isEmpty()) base else "$base/$rel"
        }
    }
}

/** Download/JellyTune/<dirs> through MediaStore.Downloads. */
class MediaStoreDownloadsTarget(context: Context) : SaveTarget {
    private val resolver = context.contentResolver

    private fun insert(dirs: List<String>, fileName: String, mimeType: String, write: (java.io.OutputStream) -> Unit): SavedFile {
        val relative = (listOf(Environment.DIRECTORY_DOWNLOADS, AppInfo.NAME) + dirs).joinToString("/") + "/"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("MediaStore insert failed: $relative$fileName")
        try {
            resolver.openOutputStream(uri, "w")?.use(write) ?: throw IOException("Can't open $uri")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            val _ = runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        // MediaStore picks a free name ("name (1).ext") when the name is taken
        val shown = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: fileName
        AppLog.d(TAG, "MediaStore.Downloads: $uri RELATIVE_PATH=$relative DISPLAY_NAME=$shown")
        return SavedFile(uri.toString(), "/storage/emulated/0/$relative$shown")
    }

    override fun saveFile(tempPath: String, dirs: List<String>, fileName: String, mimeType: String): SavedFile =
        insert(dirs, fileName, mimeType) { out -> File(tempPath).inputStream().use { it.copyTo(out, 64 * 1024) } }

    override fun saveText(text: String, dirs: List<String>, fileName: String, mimeType: String): SavedFile =
        insert(dirs, fileName, mimeType) { it.write(text.encodeToByteArray()) }
}

/** `<tree>/<dirs>/<name>` inside a SAF tree (ExternalStorageProvider), creating the folders when missing. */
class SafTreeTarget(context: Context, private val treeUri: Uri) : SaveTarget {
    private val resolver = context.contentResolver

    private data class Child(val uri: Uri, val name: String, val isDir: Boolean)

    private fun children(dir: Uri): List<Child> {
        val list = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, DocumentsContract.getDocumentId(dir))
        val cols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val out = ArrayList<Child>()
        resolver.query(list, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                out += Child(DocumentsContract.buildDocumentUriUsingTree(treeUri, c.getString(0)), c.getString(1) ?: "", c.getString(2) == Document.MIME_TYPE_DIR)
            }
        }
        return out
    }

    private fun dir(dirs: List<String>): Uri {
        var cur = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        for (name in dirs) {
            cur = children(cur).firstOrNull { it.isDir && it.name == name }?.uri
                ?: DocumentsContract.createDocument(resolver, cur, Document.MIME_TYPE_DIR, name)
                ?: throw IOException("Can't create the folder \"$name\"")
        }
        return cur
    }

    private fun create(dirs: List<String>, fileName: String, mimeType: String, write: (java.io.OutputStream) -> Unit): SavedFile {
        val d = dir(dirs)
        val taken = children(d).map { it.name }.toSet()
        val name = FileNames.firstFree(fileName) { it in taken }
        // application/octet-stream keeps the name as given (a typed MIME type may make the provider change the extension)
        val uri = DocumentsContract.createDocument(resolver, d, "application/octet-stream", name)
            ?: throw IOException("Can't create \"$name\"")
        try {
            resolver.openOutputStream(uri, "w")?.use(write) ?: throw IOException("Can't open \"$name\"")
        } catch (e: Exception) {
            val _ = runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw e
        }
        val path = (listOf(AndroidSaveFolderAccess.treeRealPath(treeUri)) + dirs + name).joinToString("/")
        AppLog.d(TAG, "SAF: $path ($mimeType)")
        return SavedFile(uri.toString(), path)
    }

    override fun saveFile(tempPath: String, dirs: List<String>, fileName: String, mimeType: String): SavedFile =
        create(dirs, fileName, mimeType) { out -> File(tempPath).inputStream().use { it.copyTo(out, 64 * 1024) } }

    override fun saveText(text: String, dirs: List<String>, fileName: String, mimeType: String): SavedFile =
        create(dirs, fileName, mimeType) { it.write(text.encodeToByteArray()) }
}
