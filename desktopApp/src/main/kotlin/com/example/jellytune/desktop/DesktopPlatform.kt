package com.example.jellytune.desktop

import com.example.jellytune.AppInfo
import com.example.jellytune.data.KeyValueStore
import com.example.jellytune.download.FileSaveTarget
import com.example.jellytune.download.SaveDestState
import com.example.jellytune.download.SaveFolderAccess
import com.example.jellytune.download.SaveTarget
import com.example.jellytune.log.AppLog
import com.example.jellytune.ui.UiHooks
import java.awt.Desktop
import java.io.File
import java.util.Properties
import javax.swing.JFileChooser
import javax.swing.SwingUtilities

/**
 * Where the desktop app keeps its files.
 * - Settings, the download list and temporary files (portable app): `<JellyTune folder>\data\` next to
 *   JellyTune.exe, so the folder can be moved as a whole. A Gradle run: %LOCALAPPDATA%\JellyTune.
 * - Artwork cache: `data\cache\` in the same place (Coil's disk cache; its JVM default is %TEMP%).
 * - JNA's native library (jnidispatch.dll, extracted for vlcj): `data\jna\` (its default is %TEMP%).
 * - Downloads: %USERPROFILE%\Downloads\JellyTune by default ("Save to" can pick another folder).
 */
object DesktopPaths {
    /** The jpackage launcher passes jpackage.app-path; null in a Gradle run. */
    private val launcherExe: String? = System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }

    val baseDir: File by lazy {
        val exe = launcherExe
        if (exe != null) return@lazy File(File(exe).absoluteFile.parentFile, "data")
        val local = System.getenv("LOCALAPPDATA")
        if (!local.isNullOrBlank()) File(local, AppInfo.NAME) else File(System.getProperty("user.home"), ".local/share/${AppInfo.NAME}")
    }

    fun imageCacheDir(): File = File(baseDir, "cache")

    fun jnaTempDir(): File = File(baseDir, "jna")

    fun downloadDir(): File = File(File(System.getProperty("user.home"), "Downloads"), AppInfo.NAME)
}

/** Settings in `<data>\settings.properties` (written through a temporary file). */
class PropertiesStore(private val file: File) : KeyValueStore {
    private val props = Properties().apply { if (file.isFile) file.inputStream().use { load(it) } }

    override fun getString(key: String): String? = props.getProperty(key)

    @Synchronized
    override fun putString(key: String, value: String?) {
        if (value == null) props.remove(key) else props.setProperty(key, value)
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.outputStream().use { props.store(it, null) }
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: Exception) {
            AppLog.e("Settings", "can't save ${file.path}: $e")
        }
    }
}

class DesktopSaveFolderAccess : SaveFolderAccess {
    override val defaultPath: String get() = DesktopPaths.downloadDir().path
    override fun defaultTarget(): SaveTarget = FileSaveTarget { DesktopPaths.downloadDir() }
    override fun customPath(token: String): String? = File(token).takeIf { it.isDirectory }?.path
    override fun customName(token: String): String = File(token).name.ifEmpty { token }
    override fun customTarget(token: String): SaveTarget? = File(token).takeIf { it.isDirectory }?.let { d -> FileSaveTarget { d } }
    override fun exists(location: String): Boolean = File(location).isFile
    override fun playableUri(location: String): String? = File(location).takeIf { it.isFile }?.absolutePath
    override fun readText(location: String): String? = runCatching { File(location).readText() }.getOrNull()
    override fun delete(location: String): Boolean = File(location).let { !it.exists() || it.delete() }
}

/** Folder picker (Swing JFileChooser) and File Explorer. */
class DesktopHooks : UiHooks {
    override val openFolderLabel = "Open in File Explorer"

    override fun pickSaveFolder(onPicked: (String) -> Unit) {
        SwingUtilities.invokeLater {
            val chooser = JFileChooser().apply {
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                dialogTitle = "Save downloads to"
                currentDirectory = DesktopPaths.downloadDir().parentFile
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                val dir = chooser.selectedFile.absolutePath
                AppLog.d(TAG, "picked $dir")
                onPicked(dir)
            }
        }
    }

    override fun openSaveFolder(state: SaveDestState, customToken: String?) {
        val path = state.currentPath ?: return
        val dir = File(path).apply { mkdirs() }
        try {
            Desktop.getDesktop().open(dir)
        } catch (e: Exception) {
            AppLog.w(TAG, "Desktop.open($dir): $e")
        }
    }

    private companion object {
        const val TAG = "DesktopHooks"
    }
}
