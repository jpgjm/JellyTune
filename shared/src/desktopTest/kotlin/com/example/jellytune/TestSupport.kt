package com.example.jellytune

import com.example.jellytune.api.ClientIdentity
import com.example.jellytune.api.JellyfinApi
import com.example.jellytune.data.Session
import com.example.jellytune.data.Settings
import com.example.jellytune.data.MemoryKeyValueStore
import com.example.jellytune.data.Track
import com.example.jellytune.download.FileTransfer
import com.example.jellytune.download.SaveFolderAccess
import com.example.jellytune.download.SaveTarget
import com.example.jellytune.download.SavedFile
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import java.io.File

fun track(id: String, title: String = "Song $id", album: String = "Album", artist: String = "Röbin", n: Int? = 1, ext: String = "flac", lyrics: Boolean = false) =
    Track(id = id, title = title, album = album, albumId = "alb", albumArtist = artist, artists = listOf(artist), artistIds = listOf("art"), indexNumber = n, fileExtension = ext, hasLyrics = lyrics, durationMs = 1000)

/** Settings signed in to a fake server. */
fun signedInSettings(): Settings = Settings(MemoryKeyValueStore()).apply {
    setSession(Session("http://server", "user1", "Canción", "tok", "Home"))
}

fun mockApi(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { respond("", HttpStatusCode.NotFound) }): Pair<JellyfinApi, MutableList<HttpRequestData>> {
    val requests = mutableListOf<HttpRequestData>()
    val engine = MockEngine { req -> requests += req; handler(req) }
    return JellyfinApi(HttpClient(engine), ClientIdentity("Test device", "dev1", "1.0.0")) to requests
}

fun MockRequestHandleScope.json(body: String) = respond(body, HttpStatusCode.OK, headersOf("Content-Type", "application/json"))

/**
 * Transfer whose downloads wait until the test lets them finish ([finish] / [fail]); records what ran.
 * Writes the file only when finished.
 */
class FakeTransfer : FileTransfer {
    val gates = mutableMapOf<String, CompletableDeferred<String?>>()
    val started = mutableListOf<String>()
    val cancelled = mutableListOf<String>()
    var autoFinish = false

    override suspend fun download(key: String, url: String, headers: Map<String, String>, destPath: String, onProgress: (Long, Long?) -> Unit) {
        started += key
        val error = if (autoFinish) null else gates.getOrPut(key) { CompletableDeferred() }.await()
        if (error != null) throw IllegalStateException(error)
        onProgress(10, 10)
        File(destPath).apply { parentFile?.mkdirs() }.writeText("audio of $key")
    }

    override fun cancel(key: String) {
        cancelled += key
    }

    fun finish(key: String) = gates.getOrPut(key) { CompletableDeferred() }.complete(null)
    fun fail(key: String, msg: String) = gates.getOrPut(key) { CompletableDeferred() }.complete(msg)
}

/** In-memory folders: location "default:<path>" or "custom:<path>"; the custom one can be made unusable. */
class FakeFolders : SaveFolderAccess {
    val files = mutableMapOf<String, String>()
    var customUsable = true

    private inner class Target(val prefix: String) : SaveTarget {
        override fun saveFile(tempPath: String, dirs: List<String>, fileName: String, mimeType: String): SavedFile =
            put(dirs, fileName, File(tempPath).readText())

        override fun saveText(text: String, dirs: List<String>, fileName: String, mimeType: String): SavedFile = put(dirs, fileName, text)

        private fun put(dirs: List<String>, fileName: String, content: String): SavedFile {
            val loc = "$prefix:" + (dirs + fileName).joinToString("/")
            files[loc] = content
            return SavedFile(loc, loc)
        }
    }

    override val defaultPath = "/default"
    override fun defaultTarget(): SaveTarget = Target("default")
    override fun customPath(token: String): String? = if (customUsable) "/custom/$token" else null
    override fun customName(token: String): String = token
    override fun customTarget(token: String): SaveTarget? = if (customUsable) Target("custom") else null
    override fun exists(location: String): Boolean = location in files && (customUsable || !location.startsWith("custom:"))
    override fun playableUri(location: String): String? = if (exists(location)) location else null
    override fun readText(location: String): String? = files[location]
    override fun delete(location: String): Boolean {
        files.remove(location)
        return true
    }
}
