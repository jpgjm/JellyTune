package com.example.jellytune.download

/**
 * Downloads one URL to a local file. Android and Windows: Ktor in the app process (Android keeps the
 * process with a foreground service while downloads run). iOS: a background URLSession, so a transfer
 * continues while the app is suspended or after the system ended it.
 */
interface FileTransfer {
    /**
     * Downloads [url] into [destPath] (replaced if present). [key] identifies the transfer (the track ID):
     * on iOS a transfer that finished while the app was not running is picked up by the same key.
     * Throws on failure or cancellation.
     */
    suspend fun download(
        key: String,
        url: String,
        headers: Map<String, String>,
        destPath: String,
        onProgress: (bytes: Long, total: Long?) -> Unit,
    )

    /** Cancels a running transfer (it then throws from [download]). */
    fun cancel(key: String)
}
