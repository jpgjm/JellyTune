package com.example.jellytune.download

import com.example.jellytune.AppInfo
import com.example.jellytune.log.AppLog
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.*

private const val TAG = "SaveFolders"
private const val DOC = "doc:"
private const val BOOKMARK = "bm:"

/** Documents/ of the app (its path changes with every install, so locations are stored relative to it). */
fun iosDocumentsDir(): String = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String

/**
 * Save folders on iOS.
 * - Default: Documents/JellyTune (shown in the Files app through UIFileSharingEnabled). Location
 *   `doc:<path under Documents>`.
 * - Custom: a folder picked in Files; the token is its security-scoped bookmark (base64). Resolving the
 *   bookmark opens the folder's security scope for the life of the process. Location `bm:<token>|<path in it>`.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosSaveFolderAccess : SaveFolderAccess {
    private val fm = NSFileManager.defaultManager
    private val resolved = mutableMapOf<String, String?>()

    override val defaultPath: String get() = "${iosDocumentsDir()}/${AppInfo.NAME}"

    override fun defaultTarget(): SaveTarget = PathSaveTarget(defaultPath) { rel -> "$DOC${AppInfo.NAME}/$rel" }

    /** Path of the bookmarked folder, or null when it can't be resolved or no longer exists. */
    private fun resolve(token: String): String? {
        if (resolved.containsKey(token)) return resolved[token]?.takeIf { fm.fileExistsAtPath(it) }
        val data = NSData.create(base64EncodedString = token, options = 0u) ?: return null
        val url = NSURL.URLByResolvingBookmarkData(data, NSURLBookmarkResolutionWithoutUI, null, null, null)
        val path = url?.path
        AppLog.d(TAG, "bookmark resolved: $path")
        resolved[token] = path
        return path?.takeIf { fm.fileExistsAtPath(it) }
    }

    override fun customPath(token: String): String? = resolve(token)

    override fun customName(token: String): String = resolve(token)?.substringAfterLast('/') ?: "Picked folder"

    override fun customTarget(token: String): SaveTarget? = resolve(token)?.let { root ->
        PathSaveTarget(root) { rel -> "$BOOKMARK$token|$rel" }
    }

    override fun onCustomReplaced(oldToken: String?, newToken: String) {
        resolved.remove(newToken)
    }

    private fun pathOf(location: String): String? = when {
        location.startsWith(DOC) -> "${iosDocumentsDir()}/${location.removePrefix(DOC)}"
        location.startsWith(BOOKMARK) -> {
            val rest = location.removePrefix(BOOKMARK)
            val token = rest.substringBefore('|')
            resolve(token)?.let { "$it/${rest.substringAfter('|')}" }
        }
        else -> null
    }

    override fun exists(location: String): Boolean = pathOf(location)?.let { fm.fileExistsAtPath(it) } == true

    override fun playableUri(location: String): String? = pathOf(location)?.takeIf { fm.fileExistsAtPath(it) }

    override fun readText(location: String): String? = pathOf(location)?.let { NSString.stringWithContentsOfFile(it, NSUTF8StringEncoding, null) }

    override fun delete(location: String): Boolean {
        val p = pathOf(location) ?: return false
        return !fm.fileExistsAtPath(p) || fm.removeItemAtPath(p, null)
    }

    companion object {
        /** Token (security-scoped bookmark, base64) for a folder picked in Files. */
        fun tokenFor(picked: NSURL): String? {
            val accessed = picked.startAccessingSecurityScopedResource()
            try {
                val data = picked.bookmarkDataWithOptions(0u, null, null, null) ?: return null
                return data.base64EncodedStringWithOptions(0u)
            } finally {
                if (accessed) picked.stopAccessingSecurityScopedResource()
            }
        }
    }
}

/** Files under a real folder; [locationOf] turns a path relative to [root] into the stored location. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class PathSaveTarget(private val root: String, private val locationOf: (String) -> String) : SaveTarget {
    private val fm = NSFileManager.defaultManager

    private fun prepare(dirs: List<String>, fileName: String): Pair<String, String> {
        val dir = (listOf(root) + dirs).joinToString("/")
        fm.createDirectoryAtPath(dir, true, null, null)
        val name = FileNames.firstFree(fileName) { fm.fileExistsAtPath("$dir/$it") }
        return "$dir/$name" to (dirs + name).joinToString("/")
    }

    override fun saveFile(tempPath: String, dirs: List<String>, fileName: String, mimeType: String): SavedFile {
        val (dest, rel) = prepare(dirs, fileName)
        if (!fm.moveItemAtPath(tempPath, dest, null) && !fm.copyItemAtPath(tempPath, dest, null)) {
            throw IllegalStateException("Can't write to the save folder: $dest")
        }
        return SavedFile(locationOf(rel), dest)
    }

    override fun saveText(text: String, dirs: List<String>, fileName: String, mimeType: String): SavedFile {
        val (dest, rel) = prepare(dirs, fileName)
        if (!NSString.create(string = text).writeToFile(dest, true, NSUTF8StringEncoding, null)) {
            throw IllegalStateException("Can't write $dest")
        }
        return SavedFile(locationOf(rel), dest)
    }
}
