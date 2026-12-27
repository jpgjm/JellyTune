package com.example.jellytune.download

import com.example.jellytune.AppGraph
import com.example.jellytune.FakeFolders
import com.example.jellytune.FakeTransfer
import com.example.jellytune.PlatformServices
import com.example.jellytune.data.FixedNetworkStatus
import com.example.jellytune.data.MemoryDocumentStore
import com.example.jellytune.data.MemoryKeyValueStore
import com.example.jellytune.data.Session
import com.example.jellytune.track
import com.example.jellytune.ui.RecordingPlayer
import com.example.jellytune.ui.player.PlayerViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Now Playing download button: status × (tap, finish, failure, signed out, file gone, another track). */
@OptIn(ExperimentalCoroutinesApi::class)
class TrackDownloadStatusTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private val t = track("a")

    @Test
    fun eachStateOfTheTrack() {
        val none = DownloadState()
        assertEquals(TrackDownloadStatus.Unavailable, TrackDownloadStatus.of(null, none, true))
        assertEquals(TrackDownloadStatus.NotDownloaded, TrackDownloadStatus.of(t, none, true))
        assertEquals(TrackDownloadStatus.Unavailable, TrackDownloadStatus.of(t, none, false))
        val running = DownloadState(jobs = listOf(DownloadJob(t, JobStatus.RUNNING, 5, 10)))
        assertEquals(TrackDownloadStatus.InProgress(0.5f), TrackDownloadStatus.of(t, running, true))
        // a running download can still be cancelled after signing out
        assertEquals(TrackDownloadStatus.InProgress(0.5f), TrackDownloadStatus.of(t, running, false))
        assertEquals(TrackDownloadStatus.InProgress(null), TrackDownloadStatus.of(t, DownloadState(jobs = listOf(DownloadJob(t))), true))
        val failed = DownloadState(jobs = listOf(DownloadJob(t, JobStatus.FAILED, error = "HTTP 403")))
        assertEquals(TrackDownloadStatus.Failed("HTTP 403"), TrackDownloadStatus.of(t, failed, true))
        val rec = DownloadRecord(t, "default", "default:x", "/x")
        assertEquals(TrackDownloadStatus.Downloaded, TrackDownloadStatus.of(t, DownloadState(records = listOf(rec)), false))
        val gone = DownloadState(records = listOf(rec), missing = setOf("a"))
        assertEquals(TrackDownloadStatus.FileMissing, TrackDownloadStatus.of(t, gone, true))
        assertEquals(TrackDownloadStatus.Unavailable, TrackDownloadStatus.of(t, gone, false))
        assertEquals(TrackDownloadStatus.NotDownloaded, TrackDownloadStatus.of(track("b"), DownloadState(records = listOf(rec)), true))
    }

    @Test
    fun tappingDownloadsThenCancelsAndTheCheckMarkDoesNothing() = runTest {
        val transfer = FakeTransfer()
        val graph = AppGraph(
            PlatformServices(
                MemoryKeyValueStore(), MemoryDocumentStore(), HttpClient(MockEngine { respond("", HttpStatusCode.NotFound) }),
                FakeFolders(), transfer, FixedNetworkStatus(), "dev", "1.0", { kotlin.io.path.createTempDirectory("jt").toString() }, {}, "mp3",
            ),
        )
        graph.attachPlayer(RecordingPlayer())
        graph.settings.setSession(Session("http://s", "u", "n", "t", "srv"))
        graph.playback.play(listOf(t), 0)
        val vm = PlayerViewModel(graph)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { } }
        assertEquals(TrackDownloadStatus.NotDownloaded, vm.uiState.first { it.player.current != null }.download)

        vm.onDownloadButton()
        vm.uiState.first { it.download is TrackDownloadStatus.InProgress }
        vm.onDownloadButton() // cancel
        assertEquals(TrackDownloadStatus.NotDownloaded, vm.uiState.first { it.download == TrackDownloadStatus.NotDownloaded }.download)
        assertTrue("a" in transfer.cancelled)

        vm.onDownloadButton()
        kotlinx.coroutines.withContext(Dispatchers.Default) { while ("a" !in transfer.started || transfer.started.count { it == "a" } < 2) kotlinx.coroutines.delay(10) }
        transfer.finish("a")
        vm.uiState.first { it.download == TrackDownloadStatus.Downloaded }
        val before = graph.downloads.state.value
        vm.onDownloadButton() // the check mark: nothing happens
        assertEquals(before, graph.downloads.state.value)
    }
}
