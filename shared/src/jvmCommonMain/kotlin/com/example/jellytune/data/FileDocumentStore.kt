package com.example.jellytune.data

import com.example.jellytune.log.AppLog
import java.io.File

/** [DocumentStore] in a private folder. Writes to "<name>.tmp" first, then renames over the old file. */
class FileDocumentStore(private val dir: File) : DocumentStore {
    override fun read(name: String): String? = File(dir, name).takeIf { it.isFile }?.readText()

    @Synchronized
    override fun write(name: String, text: String) {
        try {
            dir.mkdirs()
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(text)
            val dest = File(dir, name)
            if (!tmp.renameTo(dest)) {
                dest.delete()
                if (!tmp.renameTo(dest)) error("rename failed")
            }
        } catch (e: Exception) {
            AppLog.e("Documents", "can't save $name: $e")
        }
    }
}
