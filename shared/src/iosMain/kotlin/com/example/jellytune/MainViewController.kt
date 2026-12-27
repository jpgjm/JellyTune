package com.example.jellytune

import androidx.compose.ui.window.ComposeUIViewController
import com.example.jellytune.data.IosDocumentStore
import com.example.jellytune.data.IosKeyValueStore
import com.example.jellytune.data.IosNetworkStatus
import com.example.jellytune.download.IosFileTransfer
import com.example.jellytune.download.IosSaveFolderAccess
import com.example.jellytune.download.SaveDestState
import com.example.jellytune.log.AppLog
import com.example.jellytune.playback.IosAudioPlayer
import com.example.jellytune.platform.platformDescription
import com.example.jellytune.ui.App
import com.example.jellytune.ui.UiHooks
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.*
import platform.UIKit.*
import platform.UniformTypeIdentifiers.*
import platform.darwin.NSObject

private fun cachesDir(): String = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String
private fun supportDir(): String = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String

@OptIn(ExperimentalForeignApi::class)
private val graph: AppGraph by lazy {
    val version = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: "?"
    AppLog.i("App", "start ${AppInfo.NAME} v$version (iOS) ${platformDescription()}")
    val http = HttpClient(Darwin) {
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 60_000
        }
    }
    val temp = "${cachesDir()}/downloads"
    NSFileManager.defaultManager.createDirectoryAtPath(temp, true, null, null)
    IosFileTransfer.setTempDir { temp }
    IosFileTransfer.session // create the background session at launch
    AppGraph(
        PlatformServices(
            store = IosKeyValueStore(),
            documents = IosDocumentStore("${supportDir()}/documents"),
            http = http,
            saveFolders = IosSaveFolderAccess(),
            transfer = IosFileTransfer,
            network = IosNetworkStatus(),
            deviceName = UIDevice.currentDevice.model,
            appVersion = version,
            tempDir = { temp },
            deleteFile = { NSFileManager.defaultManager.removeItemAtPath(it, null) },
            // AVPlayer plays these; Ogg / Opus and others are transcoded to MP3 by the server
            streamContainers = "mp3,m4a,mp4,aac,flac,wav,aiff",
        ),
    ).also { it.attachPlayer(IosAudioPlayer()) }
}

/** The view controller that shows sheets (the topmost presented one of the key window). */
private fun topViewController(): UIViewController? {
    val scene = UIApplication.sharedApplication.connectedScenes.firstOrNull { it is UIWindowScene } as? UIWindowScene
    var vc = scene?.keyWindow?.rootViewController
    while (vc?.presentedViewController != null) vc = vc.presentedViewController
    return vc
}

@OptIn(ExperimentalForeignApi::class)
private object IosHooks : UiHooks {
    override val openFolderLabel = "Open in Files"
    private var pickerDelegate: NSObject? = null

    override fun pickSaveFolder(onPicked: (String) -> Unit) {
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeFolder))
        val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                val token = IosSaveFolderAccess.tokenFor(url)
                AppLog.d("IosHooks", "picked ${url.path} token=${token != null}")
                if (token != null) onPicked(token)
                pickerDelegate = null
            }

            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
                pickerDelegate = null
            }
        }
        pickerDelegate = delegate // the picker holds its delegate weakly
        picker.delegate = delegate
        topViewController()?.presentViewController(picker, true, null)
    }

    /** The Files app opens a folder through the shareddocuments:// scheme with its path. */
    override fun openSaveFolder(state: SaveDestState, customToken: String?) {
        val path = state.currentPath ?: return
        NSFileManager.defaultManager.createDirectoryAtPath(path, true, null, null)
        val url = NSURL.URLWithString("shareddocuments://" + path.replace(" ", "%20")) ?: return
        AppLog.d("IosHooks", "open $url")
        UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>(), null)
    }
}

/** Called from SwiftUI (UIViewControllerRepresentable). */
fun MainViewController(): UIViewController = ComposeUIViewController { App(graph, IosHooks) }

/** Called from the Swift app delegate when the background download session has events for the app. */
fun onBackgroundSessionEvents(completion: () -> Unit) {
    AppLog.i("App", "handleEventsForBackgroundURLSession")
    IosFileTransfer.backgroundEventsDone = completion
    graph.downloads // the graph (and the session) exist from here on
}
