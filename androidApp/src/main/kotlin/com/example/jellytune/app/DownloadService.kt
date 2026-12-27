package com.example.jellytune.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.example.jellytune.R
import com.example.jellytune.log.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service (type dataSync) that keeps the process alive while the download queue is not empty.
 * The downloads themselves run in DownloadManager; this only shows the notification with the count.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_downloads), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.channel_downloads_description)
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val graph = (application as MainApplication).graph
        startForeground(ID, notification(graph.downloads.state.value.activeCount), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        AppLog.i(TAG, "startForeground dataSync")
        scope.launch {
            graph.downloads.state.map { it.activeCount }.distinctUntilChanged().collect { n ->
                getSystemService(NotificationManager::class.java).notify(ID, notification(n))
            }
        }
        return START_NOT_STICKY
    }

    /** The system ends dataSync services after their time limit (Service.onTimeout, API 35). */
    override fun onTimeout(startId: Int, fgsType: Int) {
        AppLog.w(TAG, "onTimeout fgsType=$fgsType: stop")
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        AppLog.i(TAG, "destroyed")
        super.onDestroy()
    }

    private fun notification(left: Int): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(getString(R.string.downloading_title))
            .setContentText(resources.getQuantityString(R.plurals.downloading_text, left, left))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private companion object {
        const val TAG = "DownloadService"
        const val CHANNEL = "downloads"
        const val ID = 2
    }
}
