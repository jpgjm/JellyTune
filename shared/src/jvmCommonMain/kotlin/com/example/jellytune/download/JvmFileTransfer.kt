package com.example.jellytune.download

import com.example.jellytune.log.AppLog
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** [FileTransfer] with Ktor (OkHttp) in the app process: Android and Windows. */
class JvmFileTransfer(private val http: HttpClient) : FileTransfer {
    private val jobs = ConcurrentHashMap<String, Job>()

    override suspend fun download(
        key: String,
        url: String,
        headers: Map<String, String>,
        destPath: String,
        onProgress: (bytes: Long, total: Long?) -> Unit,
    ) = withContext(Dispatchers.IO) {
        jobs[key] = currentCoroutineContext().job
        try {
            val dest = File(destPath)
            dest.parentFile?.mkdirs()
            http.prepareGet(url) { headers.forEach { (k, v) -> header(k, v) } }.execute { r ->
                if (!r.status.isSuccess()) throw IOException("HTTP ${r.status.value}")
                val total = r.contentLength()
                val channel = r.bodyAsChannel()
                val buf = ByteArray(64 * 1024)
                var done = 0L
                dest.outputStream().use { out ->
                    while (true) {
                        val n = channel.readAvailable(buf, 0, buf.size)
                        if (n < 0) break
                        if (n == 0) continue
                        out.write(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
                if (total != null && done != total) throw IOException("Incomplete download: $done of $total bytes")
                AppLog.d(TAG, "downloaded $key: $done bytes")
            }
        } finally {
            jobs.remove(key)
        }
    }

    override fun cancel(key: String) {
        jobs.remove(key)?.cancel()
    }

    private companion object {
        const val TAG = "Transfer"
    }
}
