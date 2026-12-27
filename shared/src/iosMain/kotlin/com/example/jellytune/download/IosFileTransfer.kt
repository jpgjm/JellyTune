package com.example.jellytune.download

import com.example.jellytune.log.AppLog
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.Foundation.*
import platform.darwin.*
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [FileTransfer] on a background URLSession: nsurlsessiond carries on while the app is suspended or after
 * the system ended it, and relaunches the app in the background when it finishes. A finished file is moved
 * to its destination path right away (the system deletes its own copy when the delegate call returns), so a
 * transfer that finished while the app was not running is found there when DownloadManager asks again.
 *
 * Force quitting the app from the app switcher cancels the transfers (URLSessionConfiguration
 * background(withIdentifier:) documentation).
 */
@OptIn(ExperimentalForeignApi::class)
object IosFileTransfer : FileTransfer {
    private val fm = NSFileManager.defaultManager

    private class Waiter(val dest: String, val cont: Continuation<Unit>, val onProgress: (Long, Long?) -> Unit)

    private val waiters = mutableMapOf<String, Waiter>()
    private val finished = mutableMapOf<String, String?>() // key -> error message (null = ok)
    private val dests = mutableMapOf<String, String>()

    /** Set by the Swift app delegate (application(_:handleEventsForBackgroundURLSession:completionHandler:)). */
    var backgroundEventsDone: (() -> Unit)? = null

    private val delegate = object : NSObject(), NSURLSessionDownloadDelegateProtocol {
        override fun URLSession(session: NSURLSession, downloadTask: NSURLSessionDownloadTask, didFinishDownloadingToURL: NSURL) {
            val key = downloadTask.taskDescription ?: return
            val status = (downloadTask.response as? NSHTTPURLResponse)?.statusCode?.toInt() ?: 0
            if (status !in 200..299) {
                finished[key] = "HTTP $status"
                return
            }
            val dest = dests[key] ?: tempPathFor(key)
            fm.removeItemAtPath(dest, null)
            val src = didFinishDownloadingToURL.path ?: return
            finished[key] = if (fm.moveItemAtPath(src, dest, null)) null else "Can't move the downloaded file"
            AppLog.d(TAG, "finished $key -> $dest (${finished[key] ?: "ok"})")
        }

        override fun URLSession(
            session: NSURLSession,
            downloadTask: NSURLSessionDownloadTask,
            didWriteData: Long,
            totalBytesWritten: Long,
            totalBytesExpectedToWrite: Long,
        ) {
            val key = downloadTask.taskDescription ?: return
            waiters[key]?.onProgress?.invoke(totalBytesWritten, totalBytesExpectedToWrite.takeIf { it > 0 })
        }

        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
            val key = task.taskDescription ?: return
            val error = didCompleteWithError?.localizedDescription ?: finished[key]
            val w = waiters.remove(key)
            AppLog.i(TAG, "complete $key error=$error waiting=${w != null}")
            if (w == null) return
            if (error == null) w.cont.resume(Unit) else w.cont.resumeWithException(IllegalStateException(error))
            finished.remove(key)
        }

        override fun URLSessionDidFinishEventsForBackgroundURLSession(session: NSURLSession) {
            AppLog.d(TAG, "background events done")
            backgroundEventsDone?.invoke()
            backgroundEventsDone = null
        }
    }

    /** Created at launch (MainViewController) so events of a relaunch reach the delegate. */
    val session: NSURLSession by lazy {
        val id = (NSBundle.mainBundle.bundleIdentifier ?: "com.example.jellytune") + ".downloads"
        val config = NSURLSessionConfiguration.backgroundSessionConfigurationWithIdentifier(id).apply {
            discretionary = false
            sessionSendsLaunchEvents = true
        }
        AppLog.i(TAG, "background URLSession $id")
        NSURLSession.sessionWithConfiguration(config, delegate, NSOperationQueue.mainQueue)
    }

    private var tempDirProvider: () -> String = { "" }

    fun setTempDir(provider: () -> String) {
        tempDirProvider = provider
    }

    private fun tempPathFor(key: String) = "${tempDirProvider()}/$key${com.example.jellytune.AppInfo.PART_SUFFIX}"

    override suspend fun download(
        key: String,
        url: String,
        headers: Map<String, String>,
        destPath: String,
        onProgress: (bytes: Long, total: Long?) -> Unit,
    ) = withContext(Dispatchers.Main) {
        // The maps are only touched on the main queue (the session's delegate queue is the main queue too)
        suspendCancellableCoroutine { cont ->
        dests[key] = destPath
        // Finished while the app wasn't running (moved to destPath by the delegate)
        if (fm.fileExistsAtPath(destPath) && finished[key] == null) {
            AppLog.i(TAG, "$key already downloaded")
            cont.resume(Unit)
            return@suspendCancellableCoroutine
        }
        waiters[key] = Waiter(destPath, cont, onProgress)
        cont.invokeOnCancellation { cancel(key) } // may run on any thread: cancel() hops to main
        session.getTasksWithCompletionHandler { _, _, downloads ->
            val running = downloads?.filterIsInstance<NSURLSessionDownloadTask>()?.firstOrNull { it.taskDescription == key }
            if (running != null) {
                AppLog.i(TAG, "$key continues in the background session")
                return@getTasksWithCompletionHandler
            }
            val request = NSMutableURLRequest.requestWithURL(NSURL.URLWithString(url)!!)
            headers.forEach { (k, v) -> request.setValue(v, forHTTPHeaderField = k) }
            val task = session.downloadTaskWithRequest(request)
            task.taskDescription = key
            task.resume()
            AppLog.d(TAG, "started $key")
        }
        }
    }

    override fun cancel(key: String) {
        dispatch_async(dispatch_get_main_queue()) { waiters.remove(key) }
        session.getTasksWithCompletionHandler { _, _, downloads ->
            downloads?.filterIsInstance<NSURLSessionDownloadTask>()?.filter { it.taskDescription == key }?.forEach { it.cancel() }
        }
    }

    private const val TAG = "Transfer"
}
