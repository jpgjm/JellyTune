package com.example.jellytune.download

import com.example.jellytune.FakeFolders
import com.example.jellytune.FakeTransfer
import com.example.jellytune.data.MemoryDocumentStore
import com.example.jellytune.data.Settings
import com.example.jellytune.json
import com.example.jellytune.mockApi
import com.example.jellytune.signedInSettings
import com.example.jellytune.track
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * State × event: queued / running / finished × cancel, failure, unusable custom folder, restart of the
 * process (a new DownloadManager on the same documents), duplicate enqueue, the concurrency limit.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadManagerTest {
    private val temp: File = Files.createTempDirectory("jt-dl").toFile()
    private val docs = MemoryDocumentStore()
    private val folders = FakeFolders()
    private val transfer = FakeTransfer()
    private val settings = signedInSettings()
    private val activeChanges = mutableListOf<Boolean>()

    private fun TestScope.manager(scope: CoroutineScope = backgroundScope, lyricsJson: String? = null): DownloadManager {
        val (api, _) = mockApi { req ->
            if (lyricsJson != null && req.url.encodedPath.endsWith("/Lyrics")) json(lyricsJson) else respond("", HttpStatusCode.NotFound)
        }
        val sd = SaveDestController(settings, folders)
        return DownloadManager(scope, settings, sd, transfer, docs, api, { temp.path }, { File(it).delete() }, { activeChanges += it })
    }

    @Test
    fun finishedDownloadIsRecordedAndTheTempFileIsGone() = runTest(UnconfinedTestDispatcher()) {
        val m = manager()
        m.enqueue(listOf(track("a", n = 3, title = "Fast: Run?")))
        assertEquals(JobStatus.RUNNING, m.state.value.jobs.single().status)
        transfer.finish("a")
        advanceUntilIdle()
        val s = m.state.value
        assertTrue(s.jobs.isEmpty(), s.toString())
        assertEquals("default:Röbin/Album/03 Fast_ Run_.flac", s.records.single().location)
        assertEquals("audio of a", folders.files[s.records.single().location])
        assertTrue(temp.listFiles()!!.isEmpty(), temp.listFiles()!!.joinToString())
        assertEquals(listOf(true, false), activeChanges)
    }

    @Test
    fun cancelWhileRunningStopsAndSavesNothing() = runTest(UnconfinedTestDispatcher()) {
        val m = manager()
        m.enqueue(listOf(track("a")))
        m.cancel("a")
        transfer.finish("a") // the transfer would have finished after the cancel
        advanceUntilIdle()
        assertTrue(m.state.value.jobs.isEmpty() && m.state.value.records.isEmpty(), m.state.value.toString())
        assertTrue(folders.files.isEmpty())
        assertEquals(listOf("a"), transfer.cancelled)
        assertEquals(false, activeChanges.last())
    }

    @Test
    fun failureKeepsTheJobAsFailedAndRetryRunsItAgain() = runTest(UnconfinedTestDispatcher()) {
        val m = manager()
        m.enqueue(listOf(track("a")))
        transfer.fail("a", "HTTP 500")
        advanceUntilIdle()
        val failed = m.state.value.jobs.single()
        assertEquals(JobStatus.FAILED, failed.status)
        assertEquals("HTTP 500", failed.error)
        assertEquals(false, activeChanges.last(), "a failed job is not active")
        transfer.gates.remove("a")
        m.retry("a")
        transfer.finish("a")
        advanceUntilIdle()
        assertEquals(1, m.state.value.records.size, m.state.value.toString())
        assertEquals(listOf("a", "a"), transfer.started)
    }

    @Test
    fun unusableCustomFolderFailsWithTheReasonAndNothingGoesToDefault() = runTest(UnconfinedTestDispatcher()) {
        val m = manager()
        SaveDestController(settings, folders).setCustomFolder("Music")
        folders.customUsable = false
        m.enqueue(listOf(track("a")))
        advanceUntilIdle()
        val job = m.state.value.jobs.single()
        assertEquals(JobStatus.FAILED, job.status)
        assertEquals(SaveDestController.unusable("Music"), job.error)
        assertTrue(transfer.started.isEmpty(), "nothing is downloaded when it can't be saved")
        assertTrue(folders.files.isEmpty())
        assertEquals(Settings.SAVE_DEST_CUSTOM, settings.saveDestKind.value, "the choice is not changed silently")
    }

    @Test
    fun queueSurvivesARestartAndFinishedOnesAreNotDownloadedAgain() = runTest(UnconfinedTestDispatcher()) {
        val first = CoroutineScope(coroutineContext + kotlinx.coroutines.Job())
        val m1 = manager(first)
        transfer.autoFinish = false
        m1.enqueue(listOf(track("a"), track("b")))
        transfer.finish("a")
        advanceUntilIdle()
        assertEquals(1, m1.state.value.records.size)
        first.coroutineContext[kotlinx.coroutines.Job]!!.cancel() // the process ends while "b" runs
        transfer.autoFinish = true
        val m2 = manager()
        advanceUntilIdle()
        assertEquals(setOf("a", "b"), m2.state.value.records.map { it.track.id }.toSet(), m2.state.value.toString())
        assertEquals(listOf("a", "b", "b"), transfer.started)
    }

    @Test
    fun duplicatesAndDownloadedTracksAreNotQueuedTwice() = runTest(UnconfinedTestDispatcher()) {
        transfer.autoFinish = true
        val m = manager()
        m.enqueue(listOf(track("a"), track("a")))
        advanceUntilIdle()
        m.enqueue(listOf(track("a")))
        advanceUntilIdle()
        assertEquals(listOf("a"), transfer.started)
    }

    @Test
    fun onlyThreeRunAtATime() = runTest(UnconfinedTestDispatcher()) {
        val m = manager()
        m.enqueue((1..5).map { track("t$it") })
        assertEquals(listOf("t1", "t2", "t3"), transfer.started)
        assertEquals(2, m.state.value.jobs.count { it.status == JobStatus.QUEUED })
        transfer.finish("t2")
        advanceUntilIdle()
        assertEquals("t4", transfer.started.last())
    }

    @Test
    fun missingFileIsReportedAndNotPlayedLocally() = runTest(UnconfinedTestDispatcher()) {
        transfer.autoFinish = true
        val m = manager()
        m.enqueue(listOf(track("a")))
        advanceUntilIdle()
        folders.files.clear() // deleted outside the app
        m.refreshAvailability()
        assertEquals(setOf("a"), m.state.value.missing)
        assertNull(m.localUri("a"))
        assertFalse("a" in m.state.value.downloadedIds)
        m.retry("a")
        advanceUntilIdle()
        assertTrue(m.state.value.missing.isEmpty(), m.state.value.toString())
        assertEquals("audio of a", folders.files.values.single())
    }

    @Test
    fun syncedLyricsAreSavedAsLrcNextToTheTrack() = runTest(UnconfinedTestDispatcher()) {
        transfer.autoFinish = true
        val m = manager(lyricsJson = """{"Lyrics":[{"Text":"Hola","Start":12340000},{"Text":"Adiós","Start":65000000}]}""")
        m.enqueue(listOf(track("a", lyrics = true)))
        // The mock HTTP engine answers on its own thread, outside the test scheduler: wait in real time
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.withTimeout(5_000) { while (m.state.value.records.isEmpty()) kotlinx.coroutines.delay(10) }
        }
        val r = m.state.value.records.single()
        assertEquals("default:Röbin/Album/01 Song a.lrc", r.lyricsLocation)
        assertEquals("[00:01.23]Hola\n[00:06.50]Adiós", folders.files[r.lyricsLocation])
    }

    @Test
    fun fileNames() {
        assertEquals("2-07 X", DownloadManager.fileBaseName(track("a", title = "X", n = 7).copy(discNumber = 2)))
        assertEquals("X", DownloadManager.fileBaseName(track("a", title = "X", n = null)))
        assertEquals(listOf("Unknown artist", "Unknown album"), DownloadManager.folderNames(track("a", album = "", artist = "").copy(artists = emptyList())))
        assertEquals("a (2).flac", FileNames.firstFree("a.flac") { it == "a.flac" || it == "a (1).flac" })
        assertEquals("AC_DC", FileNames.sanitize("AC/DC", "x"))
        assertEquals("x", FileNames.sanitize(" ... ", "x"))
    }
}
