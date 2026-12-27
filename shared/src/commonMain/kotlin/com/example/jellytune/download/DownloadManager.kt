package com.example.jellytune.download

import com.example.jellytune.api.JellyfinApi
import com.example.jellytune.data.DocumentStore
import com.example.jellytune.data.Settings
import com.example.jellytune.data.Track
import com.example.jellytune.log.AppLog
import com.example.jellytune.lyrics.Lyrics
import com.example.jellytune.lyrics.LyricsConvert
import com.example.jellytune.platform.currentTimeMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A downloaded track: its metadata (for the offline list) and where its files are. */
@Serializable
data class DownloadRecord(
    val track: Track,
    /** Settings.SAVE_DEST_DEFAULT or SAVE_DEST_CUSTOM at the time of saving. */
    val destKind: String,
    val location: String,
    val displayPath: String,
    val lyricsLocation: String? = null,
    val savedAtMs: Long = 0L,
)

enum class JobStatus { QUEUED, RUNNING, FAILED }

/** A download that is waiting, running or failed. */
data class DownloadJob(
    val track: Track,
    val status: JobStatus = JobStatus.QUEUED,
    val bytes: Long = 0L,
    val total: Long? = null,
    val error: String? = null,
) {
    val fraction: Float? get() = total?.takeIf { it > 0 }?.let { (bytes.toFloat() / it).coerceIn(0f, 1f) }
}

data class DownloadState(
    val records: List<DownloadRecord> = emptyList(),
    val jobs: List<DownloadJob> = emptyList(),
    /** IDs of records whose file is gone (the folder was deleted, moved or can't be accessed). */
    val missing: Set<String> = emptySet(),
) {
    val downloadedIds: Set<String> by lazy { records.map { it.track.id }.toSet() - missing }
    val activeCount: Int get() = jobs.count { it.status != JobStatus.FAILED }
}

/**
 * Downloads: a queue run [CONCURRENCY] at a time. The original file (GET /Items/{id}/Download, unchanged) goes
 * to `<Save to>/<album artist>/<album>/<disc-track> <title>.<ext>`, and synced lyrics to a .lrc next to it.
 *
 * The list of downloaded tracks and the queue are saved (documents [RECORDS_DOC] and [QUEUE_DOC]), so the
 * offline list works without the server and a queue interrupted by the end of the process starts again.
 */
class DownloadManager(
    private val scope: CoroutineScope,
    private val settings: Settings,
    private val saveDest: SaveDestController,
    private val transfer: FileTransfer,
    private val documents: DocumentStore,
    private val api: JellyfinApi,
    private val tempDir: () -> String,
    private val deleteFile: (String) -> Unit,
    /** Called with true when the first download starts and false when the queue is empty (Android service). */
    private val onActiveChanged: (Boolean) -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val recordsSerializer = ListSerializer(DownloadRecord.serializer())
    private val queueSerializer = ListSerializer(Track.serializer())
    private val mutex = Mutex()
    private val permits = Semaphore(CONCURRENCY)
    /** Running jobs by track ID (read and written from the UI thread and the download coroutines). */
    private val running = MutableStateFlow<Map<String, Job>>(emptyMap())

    private val _state = MutableStateFlow(DownloadState(records = loadRecords()))
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    private val wasActive = MutableStateFlow(false)

    init {
        checkAvailability()
        val queued = loadQueue()
        if (queued.isNotEmpty()) {
            AppLog.i(TAG, "resuming ${queued.size} queued downloads")
            enqueue(queued)
        }
    }

    private fun loadRecords(): List<DownloadRecord> = documents.read(RECORDS_DOC)?.let {
        runCatching { json.decodeFromString(recordsSerializer, it) }
            .onFailure { e -> AppLog.e(TAG, "can't read $RECORDS_DOC: $e") }
            .getOrNull()
    } ?: emptyList()

    private fun loadQueue(): List<Track> = documents.read(QUEUE_DOC)?.let {
        runCatching { json.decodeFromString(queueSerializer, it) }.getOrNull()
    } ?: emptyList()

    private fun persist() {
        val s = _state.value
        documents.write(RECORDS_DOC, json.encodeToString(recordsSerializer, s.records))
        documents.write(QUEUE_DOC, json.encodeToString(queueSerializer, s.jobs.filter { it.status != JobStatus.FAILED }.map { it.track }))
    }

    /** Checks every record's file in the background (call when the app comes to the front). */
    fun refreshAvailability() {
        scope.launch { checkAvailability() }
    }

    /** One query per file (MediaStore / SAF / file system), so never on the UI thread. */
    private fun checkAvailability() {
        saveDest.refresh()
        val access = saveDest.access
        val missing = _state.value.records.filter { !access.exists(it.location) }.map { it.track.id }.toSet()
        if (missing != _state.value.missing) AppLog.i(TAG, "missing files: ${missing.size}")
        _state.update { it.copy(missing = missing) }
    }

    fun record(trackId: String): DownloadRecord? = _state.value.records.firstOrNull { it.track.id == trackId }

    /** URI of the downloaded file for the player, or null when the track isn't downloaded or the file is gone. */
    fun localUri(trackId: String): String? {
        val r = record(trackId) ?: return null
        if (trackId in _state.value.missing) return null
        return saveDest.access.playableUri(r.location)
    }

    fun localLyrics(trackId: String): Lyrics? {
        val loc = record(trackId)?.lyricsLocation ?: return null
        return saveDest.access.readText(loc)?.let { com.example.jellytune.lyrics.LrcParser.parse(it) }
    }

    /** Queues [tracks] that are neither downloaded (with the file present) nor already queued. */
    fun enqueue(tracks: List<Track>) {
        val s = _state.value
        val queued = s.jobs.filter { it.status != JobStatus.FAILED }.map { it.track.id }.toSet()
        val new = tracks.distinctBy { it.id }.filter { it.id !in queued && it.id !in s.downloadedIds }
        if (new.isEmpty()) return
        AppLog.i(TAG, "queued ${new.size}: ${new.take(3).joinToString { it.title }}${if (new.size > 3) " …" else ""}")
        _state.update { st ->
            st.copy(jobs = st.jobs.filterNot { j -> new.any { it.id == j.track.id } } + new.map { DownloadJob(it) })
        }
        persist()
        updateActive()
        new.forEach { start(it) }
    }

    fun retry(trackId: String) {
        val job = _state.value.jobs.firstOrNull { it.track.id == trackId } ?: record(trackId)?.let { DownloadJob(it.track) } ?: return
        if (record(trackId) != null) removeRecordOnly(trackId)
        _state.update { st -> st.copy(jobs = st.jobs.filterNot { it.track.id == trackId }) }
        enqueue(listOf(job.track))
    }

    fun cancel(trackId: String) {
        var job: Job? = null
        running.update { m -> job = m[trackId]; m - trackId }
        job?.cancel()
        transfer.cancel(trackId)
        _state.update { st -> st.copy(jobs = st.jobs.filterNot { it.track.id == trackId }) }
        persist()
        updateActive()
        AppLog.i(TAG, "cancelled $trackId")
    }

    fun clearFailed() {
        _state.update { st -> st.copy(jobs = st.jobs.filter { it.status != JobStatus.FAILED }) }
    }

    /** Deletes the downloaded files of [trackId] and removes it from the list. */
    fun delete(trackId: String) {
        val r = record(trackId) ?: return
        val access = saveDest.access
        val ok = access.delete(r.location)
        r.lyricsLocation?.let { access.delete(it) }
        AppLog.i(TAG, "deleted ${r.displayPath} ok=$ok")
        removeRecordOnly(trackId)
    }

    private fun removeRecordOnly(trackId: String) {
        _state.update { st -> st.copy(records = st.records.filterNot { it.track.id == trackId }, missing = st.missing - trackId) }
        persist()
    }

    private fun updateActive() {
        val active = _state.value.activeCount > 0
        if (wasActive.compareAndSet(!active, active)) {
            AppLog.d(TAG, "active=$active")
            onActiveChanged(active)
        }
    }

    private fun setJob(id: String, f: (DownloadJob) -> DownloadJob) {
        _state.update { st -> st.copy(jobs = st.jobs.map { if (it.track.id == id) f(it) else it }) }
    }

    private fun start(track: Track) {
        // Recorded before it starts: with an immediate dispatcher the job could otherwise end (and remove
        // itself) before the assignment, leaving a finished job that cancel() would "cancel"
        val job = scope.launch(start = CoroutineStart.LAZY) {
            permits.withPermit {
                try {
                    run(track)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    AppLog.e(TAG, "failed ${track.title}: $e")
                    setJob(track.id) { it.copy(status = JobStatus.FAILED, error = e.message ?: e.toString()) }
                    mutex.withLock { persist() }
                } finally {
                    val self = coroutineContext[Job]
                    running.update { m -> if (m[track.id] === self) m - track.id else m }
                    updateActive()
                }
            }
        }
        running.update { it + (track.id to job) }
        job.start()
    }

    private suspend fun run(track: Track) {
        val session = settings.session.value ?: throw IllegalStateException("Not signed in")
        val target = when (val t = saveDest.target()) {
            is TargetResult.Unavailable -> throw IllegalStateException(t.reason)
            is TargetResult.Ready -> t
        }
        setJob(track.id) { it.copy(status = JobStatus.RUNNING, error = null) }
        val temp = "${tempDir()}/${track.id}${com.example.jellytune.AppInfo.PART_SUFFIX}"
        val url = JellyfinApi.downloadUrl(session.serverUrl, session.accessToken, track.id)
        var lastUpdate = 0L
        AppLog.i(TAG, "download start ${track.title} (${track.id})")
        transfer.download(track.id, url, mapOf("Authorization" to api.authHeader(session.accessToken)), temp) { bytes, total ->
            val now = currentTimeMillis()
            if (now - lastUpdate >= 250 || (total != null && bytes >= total)) {
                lastUpdate = now
                setJob(track.id) { it.copy(bytes = bytes, total = total) }
            }
        }
        val dirs = folderNames(track)
        val name = fileBaseName(track)
        val ext = track.fileExtension.ifEmpty { "bin" }
        val saved = try {
            target.target.saveFile(temp, dirs, "$name.$ext", FileNames.mimeType(ext))
        } finally {
            deleteFile(temp)
        }
        val lyricsLocation = if (track.hasLyrics) saveLyrics(track, target.target, dirs, name) else null
        AppLog.i(TAG, "saved ${saved.displayPath}${if (lyricsLocation != null) " + .lrc" else ""}")
        mutex.withLock {
            _state.update { st ->
                st.copy(
                    records = st.records.filterNot { it.track.id == track.id } +
                        DownloadRecord(track, target.kind, saved.location, saved.displayPath, lyricsLocation, currentTimeMillis()),
                    jobs = st.jobs.filterNot { it.track.id == track.id },
                    missing = st.missing - track.id,
                )
            }
            persist()
        }
    }

    /** Synced lyrics from the server as a .lrc next to the track; unsynced lyrics aren't saved. */
    private suspend fun saveLyrics(track: Track, target: SaveTarget, dirs: List<String>, name: String): String? {
        val session = settings.session.value ?: return null
        return try {
            val lyrics = api.lyrics(session.serverUrl, session.accessToken, track.id)?.let(LyricsConvert::fromDto)
            if (lyrics is Lyrics.Synced) target.saveText(LyricsConvert.toLrc(lyrics), dirs, "$name.lrc", "application/octet-stream").location
            else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.w(TAG, "lyrics not saved for ${track.title}: $e")
            null
        }
    }

    companion object {
        private const val TAG = "Download"
        const val CONCURRENCY = 3
        const val RECORDS_DOC = "downloads.json"
        const val QUEUE_DOC = "download_queue.json"

        /** `<album artist>/<album>` with names valid on every platform. */
        fun folderNames(track: Track): List<String> = listOf(
            FileNames.sanitize(track.albumArtist.ifEmpty { track.artists.firstOrNull() ?: "" }, "Unknown artist"),
            FileNames.sanitize(track.album, "Unknown album"),
        )

        /** "03 Title", "2-03 Title" for disc 2 and later, "Title" without a track number. */
        fun fileBaseName(track: Track): String {
            val n = track.indexNumber
            val prefix = when {
                n == null -> ""
                (track.discNumber ?: 1) > 1 -> "${track.discNumber}-${n.toString().padStart(2, '0')} "
                else -> "${n.toString().padStart(2, '0')} "
            }
            return FileNames.sanitize(prefix + track.title, "Track")
        }
    }
}
