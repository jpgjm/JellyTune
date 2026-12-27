package com.example.jellytune.download

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** [SaveTarget] on a real folder (Windows default and custom). The location is the absolute path. */
class FileSaveTarget(private val root: () -> File) : SaveTarget {
    private fun dir(dirs: List<String>): File = dirs.fold(root()) { f, n -> File(f, n) }.also { it.mkdirs() }

    override fun saveFile(tempPath: String, dirs: List<String>, fileName: String, mimeType: String): SavedFile {
        val d = dir(dirs)
        val dest = File(d, FileNames.firstFree(fileName) { File(d, it).exists() })
        try {
            Files.move(File(tempPath).toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: Exception) {
            // Another volume: copy, then the caller deletes the temporary file
            Files.copy(File(tempPath).toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        return SavedFile(dest.absolutePath, dest.absolutePath)
    }

    override fun saveText(text: String, dirs: List<String>, fileName: String, mimeType: String): SavedFile {
        val d = dir(dirs)
        val dest = File(d, FileNames.firstFree(fileName) { File(d, it).exists() })
        dest.writeText(text)
        return SavedFile(dest.absolutePath, dest.absolutePath)
    }
}
