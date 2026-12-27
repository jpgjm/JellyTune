package com.example.jellytune.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import com.example.jellytune.AppInfo
import com.example.jellytune.download.SaveDestState
import com.example.jellytune.log.AppLog
import com.example.jellytune.ui.App
import com.example.jellytune.ui.UiHooks

/** The only activity. No lifecycle callbacks are overridden (screens use LifecycleResumeEffect). */
class MainActivity : ComponentActivity() {
    private var folderCallback: ((String) -> Unit)? = null
    private var askedNotifications = false

    private val treeLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        AppLog.d(TAG, "OpenDocumentTree result: $uri")
        if (uri != null) folderCallback?.invoke(uri.toString())
        folderCallback = null
    }

    private val notificationLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        AppLog.i(TAG, "POST_NOTIFICATIONS granted=$granted")
    }

    private val hooks = object : UiHooks {
        override fun pickSaveFolder(onPicked: (String) -> Unit) {
            folderCallback = onPicked
            treeLauncher.launch(null)
        }

        override fun openSaveFolder(state: SaveDestState, customToken: String?) = openFolderInFiles(state, customToken)

        override val openFolderLabel: String = "Open in Files"

        /** Media controls and download progress are notifications: ask once per process when they're needed. */
        override fun beforeBackgroundWork() {
            if (askedNotifications) return
            askedNotifications = true
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val graph = (application as MainApplication).graph
        setContent { App(graph, hooks) }
    }

    /** Opens the folder in the Files app (DocumentsUI) with ACTION_VIEW on its document URI. */
    private fun openFolderInFiles(state: SaveDestState, token: String?) {
        val uri = if (state.isCustom && state.customPath != null && token != null) {
            val tree = token.toUri()
            DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        } else {
            DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, "primary:Download/${AppInfo.NAME}")
        }
        AppLog.d(TAG, "open folder: $uri")
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR))
        } catch (e: ActivityNotFoundException) {
            AppLog.w(TAG, "no app opens $uri: $e")
        }
    }

    private companion object {
        const val TAG = "MainActivity"
        const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    }
}
