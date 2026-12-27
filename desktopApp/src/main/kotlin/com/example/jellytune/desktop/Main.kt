package com.example.jellytune.desktop

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.unit.dp
import com.example.jellytune.AppGraph
import com.example.jellytune.AppInfo
import com.example.jellytune.PlatformServices
import com.example.jellytune.data.FileDocumentStore
import com.example.jellytune.data.FixedNetworkStatus
import com.example.jellytune.download.JvmFileTransfer
import com.example.jellytune.log.AppLog
import com.example.jellytune.platform.platformDescription
import com.example.jellytune.ui.App
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import java.io.File

fun main() {
    // JNA (used by vlcj) extracts jnidispatch.dll to java.io.tmpdir (%TEMP%) unless jna.tmpdir is set
    // (jna 5.16.0 Native.getTempDir). Set it before anything loads JNA so the app writes only to its data folder.
    System.setProperty("jna.tmpdir", DesktopPaths.jnaTempDir().path)
    // Before anything uses SecureRandom: keeps the JDK from creating a CryptoAPI key container in %APPDATA%
    DefaultSecureRandom.installWindowsPrng()
    // jpackage passes the version as jpackage.app-version ("dev" in a Gradle run)
    val version = System.getProperty("jpackage.app-version")?.takeIf { it.isNotBlank() } ?: "dev"
    AppLog.i("App", "start ${AppInfo.NAME} v$version (desktop) ${platformDescription()} data=${DesktopPaths.baseDir}")
    val http = HttpClient(OkHttp) {
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 60_000
        }
    }
    val base = DesktopPaths.baseDir
    val temp = File(base, "tmp")
    val graph = AppGraph(
        PlatformServices(
            store = PropertiesStore(File(base, "settings.properties")),
            documents = FileDocumentStore(File(base, "documents")),
            http = http,
            saveFolders = DesktopSaveFolderAccess(),
            transfer = JvmFileTransfer(http),
            network = FixedNetworkStatus(metered = false),
            deviceName = System.getenv("COMPUTERNAME") ?: "Desktop",
            appVersion = version,
            tempDir = { temp.apply { mkdirs() }.path },
            deleteFile = { File(it).delete() },
            // libVLC plays these directly; anything else is transcoded to MP3 by the server
            streamContainers = "flac,mp3,m4a,mp4,aac,ogg,oga,opus,webm,wav,wma,aiff,ape,wv,dsf",
            imageCacheDir = DesktopPaths.imageCacheDir().path,
        ),
    )
    var vlcProblem = ""
    val vlc = try {
        VlcAudioPlayer()
    } catch (e: Throwable) {
        AppLog.e("App", "libVLC not available: $e")
        vlcProblem = e.message ?: e::class.simpleName ?: ""
        null
    }
    graph.attachPlayer(vlc ?: MissingVlcPlayer(vlcProblem))
    val hooks = DesktopHooks()
    application {
        // Esc goes back (Compose's BackNavigationEventInput -> NavDisplay)
        Window(
            onCloseRequest = {
                vlc?.release()
                exitApplication()
            },
            title = AppInfo.NAME,
            state = rememberWindowState(width = 1000.dp, height = 760.dp),
        ) { App(graph, hooks) }
    }
}
