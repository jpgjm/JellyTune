package com.example.jellytune.download

/** A file the app saved: [location] is how the platform finds it again, [displayPath] is shown to the user. */
data class SavedFile(val location: String, val displayPath: String)

/** One save folder (the default or the custom one). */
interface SaveTarget {
    /**
     * Moves the finished temporary file [tempPath] to `<folder>/<dirs…>/<fileName>` ("name (1).ext" when the
     * name is taken). Throws when it can't be written.
     */
    fun saveFile(tempPath: String, dirs: List<String>, fileName: String, mimeType: String): SavedFile

    /** Writes a small text file (the .lrc next to a track). */
    fun saveText(text: String, dirs: List<String>, fileName: String, mimeType: String): SavedFile
}

/**
 * Platform access to the save folders.
 * - Android: Download/JellyTune through MediaStore, or a folder picked with SAF (token = tree URI)
 * - Windows: %USERPROFILE%\Downloads\JellyTune, or a picked folder (token = path)
 * - iOS: Documents/JellyTune, or a folder picked in Files (token = security-scoped bookmark, base64)
 */
interface SaveFolderAccess {
    /** Real path of the default folder (shown in Settings). */
    val defaultPath: String

    fun defaultTarget(): SaveTarget

    /** Real path of the custom folder, or null when it can't be used (permission lost, folder deleted). */
    fun customPath(token: String): String?

    /** Name of the custom folder (shown when it can't be used). */
    fun customName(token: String): String

    /** The custom folder, or null when it can't be used. */
    fun customTarget(token: String): SaveTarget?

    /** A new custom folder was picked (Android: keep its permission and release the old one). */
    fun onCustomReplaced(oldToken: String?, newToken: String) {}

    /** Whether a saved file is still there. */
    fun exists(location: String): Boolean

    /** URI or path the player opens; null when the file is gone. */
    fun playableUri(location: String): String?

    /** Reads a saved text file (the .lrc). */
    fun readText(location: String): String?

    /** Deletes a saved file; true when it is gone afterwards. */
    fun delete(location: String): Boolean
}

/** Result of asking for the current save folder. */
sealed interface TargetResult {
    data class Ready(val target: SaveTarget, val kind: String, val token: String?) : TargetResult

    /** The custom folder can't be used: nothing is saved until it is picked again or Default is chosen. */
    data class Unavailable(val reason: String) : TargetResult
}

object FileNames {
    private val ILLEGAL = Regex("""[<>:"/\\|?*\u0000-\u001f]""")

    /** A name that is valid on Windows, Android and iOS (illegal characters → "_", no trailing dot or space). */
    fun sanitize(name: String, fallback: String): String {
        val s = name.replace(ILLEGAL, "_").trim().trimEnd('.', ' ').take(120)
        return s.ifEmpty { fallback }
    }

    /** "a.flac" → "a (1).flac", "a (2).flac" … the first name [taken] says is free. */
    fun firstFree(name: String, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = "$base ($i)$ext"
            if (!taken(candidate)) return candidate
            i++
        }
    }

    fun mimeType(extension: String): String = when (extension.lowercase()) {
        "flac" -> "audio/flac"
        "mp3" -> "audio/mpeg"
        "m4a", "mp4", "alac" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg", "oga", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        "aif", "aiff" -> "audio/aiff"
        "wma" -> "audio/x-ms-wma"
        "webm", "weba" -> "audio/webm"
        "dsf", "dff" -> "audio/dsd"
        else -> "application/octet-stream"
    }
}
