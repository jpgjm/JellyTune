package com.example.jellytune.app

import android.app.Application
import android.content.Intent
import android.os.Build
import com.example.jellytune.AppGraph
import com.example.jellytune.AppInfo
import com.example.jellytune.BuildConfig
import com.example.jellytune.PlatformServices
import com.example.jellytune.data.AndroidNetworkStatus
import com.example.jellytune.data.FileDocumentStore
import com.example.jellytune.data.PrefsKeyValueStore
import com.example.jellytune.data.device.DeviceBuildInfo
import com.example.jellytune.download.AndroidSaveFolderAccess
import com.example.jellytune.download.JvmFileTransfer
import com.example.jellytune.log.AppLog
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import java.io.File

/** Builds the data layer once for the process (manual DI). */
class MainApplication : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        AppLog.i(TAG, "start ${AppInfo.NAME} v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${DeviceBuildInfo.deviceInfo}")
        val http = HttpClient(OkHttp) {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 60_000
            }
        }
        val temp = File(cacheDir, "downloads").apply { mkdirs() }
        graph = AppGraph(
            PlatformServices(
                store = PrefsKeyValueStore(this),
                documents = FileDocumentStore(File(filesDir, "documents")),
                http = http,
                saveFolders = AndroidSaveFolderAccess(this),
                transfer = JvmFileTransfer(http),
                network = AndroidNetworkStatus(this),
                deviceName = Build.MODEL,
                appVersion = BuildConfig.VERSION_NAME,
                tempDir = { temp.apply { mkdirs() }.path },
                deleteFile = { File(it).delete() },
                // ExoPlayer plays these itself; anything else is transcoded to MP3 by the server
                streamContainers = "flac,mp3,m4a,mp4,aac,ogg,oga,opus,webm,wav",
                onDownloadsActive = ::onDownloadsActive,
            ),
        )
        graph.attachPlayer(Media3AudioPlayer(this))
    }

    private fun onDownloadsActive(active: Boolean) {
        val intent = Intent(this, DownloadService::class.java)
        if (active) {
            try {
                startForegroundService(intent)
            } catch (e: Exception) {
                // ForegroundServiceStartNotAllowedException when the app is in the background: downloads
                // still run while the process lives
                AppLog.w(TAG, "startForegroundService(DownloadService): $e")
            }
        } else {
            stopService(intent)
        }
    }

    private companion object {
        const val TAG = "App"
    }
}
