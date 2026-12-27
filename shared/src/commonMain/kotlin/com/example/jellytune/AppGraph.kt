package com.example.jellytune

import com.example.jellytune.api.ClientIdentity
import com.example.jellytune.api.JellyfinApi
import com.example.jellytune.data.AuthRepository
import com.example.jellytune.data.DocumentStore
import com.example.jellytune.data.KeyValueStore
import com.example.jellytune.data.LibraryRepository
import com.example.jellytune.data.NetworkStatus
import com.example.jellytune.data.Settings
import com.example.jellytune.download.DownloadManager
import com.example.jellytune.download.FileTransfer
import com.example.jellytune.download.SaveDestController
import com.example.jellytune.download.SaveFolderAccess
import com.example.jellytune.playback.AudioPlayer
import com.example.jellytune.playback.PlaybackController
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** What each platform provides to the shared code. */
class PlatformServices(
    val store: KeyValueStore,
    val documents: DocumentStore,
    val http: HttpClient,
    val saveFolders: SaveFolderAccess,
    val transfer: FileTransfer,
    val network: NetworkStatus,
    /** Device name sent to the server (model or computer name). */
    val deviceName: String,
    val appVersion: String,
    /** Directory for files being downloaded. */
    val tempDir: () -> String,
    val deleteFile: (String) -> Unit,
    /** Containers the platform player plays directly (/Audio/{id}/universal `container`). */
    val streamContainers: String,
    /** Android: start / stop the foreground service that keeps downloads running. */
    val onDownloadsActive: (Boolean) -> Unit = {},
    /**
     * Folder for Coil's artwork disk cache, or null for Coil's default: coil3_disk_cache in okio's
     * SYSTEM_TEMPORARY_DIRECTORY (coil3/disk/UtilsKt.singletonDiskCache, coil-core 3.7.0), which is inside the
     * app on Android (its cache folder) but %TEMP% on Windows. Windows sets `<JellyTune folder>\data\cache` so the
     * portable folder holds it.
     */
    val imageCacheDir: String? = null,
)

/**
 * The data layer, built once per process by the platform entry point (manual DI). The player is created
 * by the platform after the graph (it may need the graph's scope), so it is passed to [attachPlayer].
 */
class AppGraph(val platform: PlatformServices) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = Settings(platform.store)
    val api = JellyfinApi(platform.http, ClientIdentity(platform.deviceName, settings.deviceId, platform.appVersion))
    val library = LibraryRepository(api, settings)
    val auth = AuthRepository(api, settings, library)
    val saveDest = SaveDestController(settings, platform.saveFolders)
    val downloads = DownloadManager(
        scope = scope,
        settings = settings,
        saveDest = saveDest,
        transfer = platform.transfer,
        documents = platform.documents,
        api = api,
        tempDir = platform.tempDir,
        deleteFile = platform.deleteFile,
        onActiveChanged = platform.onDownloadsActive,
    )

    lateinit var playback: PlaybackController
        private set

    fun attachPlayer(player: AudioPlayer) {
        // One thread at a time: the controller's collectors share its "reported item" state
        val playbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        playback = PlaybackController(
            playbackScope, player, settings, library, downloads, api, platform.network, platform.streamContainers,
        )
    }
}
