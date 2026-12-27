package com.example.jellytune.playback

import com.example.jellytune.AppGraph
import com.example.jellytune.FakeFolders
import com.example.jellytune.FakeTransfer
import com.example.jellytune.PlatformServices
import com.example.jellytune.data.MemoryDocumentStore
import com.example.jellytune.data.MemoryKeyValueStore
import com.example.jellytune.data.NetworkStatus
import com.example.jellytune.data.Session
import com.example.jellytune.track
import com.example.jellytune.ui.RecordingPlayer
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaybackControllerTest {
    private val metered = MutableStateFlow(false)
    private val folders = FakeFolders()
    private val transfer = FakeTransfer().apply { autoFinish = true }
    private val requests = mutableListOf<String>()
    private val graph = AppGraph(
        PlatformServices(
            MemoryKeyValueStore(), MemoryDocumentStore(),
            HttpClient(MockEngine { r -> synchronized(requests) { requests += r.url.encodedPath }; respond("", HttpStatusCode.NoContent) }),
            folders, transfer, object : NetworkStatus { override val isMetered = metered },
            "dev", "1.0", { kotlin.io.path.createTempDirectory("jt").toString() }, {}, "flac,mp3",
        ),
    )
    private val player = RecordingPlayer()

    init {
        graph.attachPlayer(player)
        graph.settings.setSession(Session("http://s", "u", "n", "tok", "srv"))
    }

    @Test
    fun downloadedTrackPlaysTheLocalFileOthersStream() = runTest {
        graph.downloads.enqueue(listOf(track("a")))
        while (graph.downloads.state.value.records.isEmpty()) kotlinx.coroutines.delay(10)
        graph.playback.play(listOf(track("a"), track("b")), 0)
        val q = player.queues.single()
        assertEquals(listOf(true, false), q.map { it.isLocal })
        assertEquals("default:Röbin/Album/01 Song a.flac", q[0].uri)
        assertTrue(q[1].uri.startsWith("http://s/Audio/b/universal?") && "maxStreamingBitrate=140000000" in q[1].uri, q[1].uri)
    }

    @Test
    fun meteredNetworkUsesTheBitrateSetting() {
        graph.settings.setMeteredBitrate(192_000)
        metered.value = true
        assertTrue("maxStreamingBitrate=192000" in graph.playback.itemFor(track("x")).uri)
        metered.value = false
        assertTrue("maxStreamingBitrate=140000000" in graph.playback.itemFor(track("x")).uri)
    }

    @Test
    fun shufflePlayTurnsShuffleOnAndKeepsTheListOrder() {
        val list = (1..20).map { track("t$it") }
        graph.playback.play(list, 7, shuffle = true)
        assertEquals(1, player.shuffledPlays)
        assertEquals(list.map { it.id }, player.queues.single().map { it.track.id })
        assertTrue(player.state.value.shuffle)
    }

    @Test
    fun aTappedTrackKeepsTheShuffleSettingAndStartsThere() {
        player.setShuffle(true)
        graph.playback.play((1..5).map { track("t$it") }, 3)
        assertEquals(0, player.shuffledPlays)
        assertEquals(3, player.state.value.index)
        assertTrue(player.state.value.shuffle)
    }

    @Test
    fun signedOutAndNotDownloadedIsNotQueued() {
        graph.settings.setSession(null)
        graph.playback.play(listOf(track("z")), 0)
        assertTrue(player.queues.isEmpty())
    }
}
