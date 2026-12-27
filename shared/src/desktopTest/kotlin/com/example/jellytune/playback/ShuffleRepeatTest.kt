package com.example.jellytune.playback

import com.example.jellytune.AppGraph
import com.example.jellytune.FakeFolders
import com.example.jellytune.FakeTransfer
import com.example.jellytune.PlatformServices
import com.example.jellytune.data.MemoryDocumentStore
import com.example.jellytune.data.MemoryKeyValueStore
import com.example.jellytune.data.NetworkStatus
import com.example.jellytune.data.Settings
import com.example.jellytune.ui.RecordingPlayer
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Play order × (end of track, Next, Previous) × repeat mode, and the saved shuffle / repeat. */
class ShuffleRepeatTest {
    private fun order(size: Int, current: Int, shuffle: Boolean) = QueueOrder(Random(1)).apply { reset(size, current, shuffle) }

    @Test
    fun repeatCyclesOffAllOne() {
        assertEquals(listOf(RepeatMode.ALL, RepeatMode.ONE, RepeatMode.OFF), RepeatMode.entries.map { it.next() })
    }

    @Test
    fun endOfQueueStopsOnlyWithRepeatOff() {
        val o = order(3, 0, shuffle = false)
        assertNull(o.next(2, RepeatMode.OFF, userAction = false))
        assertNull(o.next(2, RepeatMode.OFF, userAction = true))
        assertEquals(0, o.next(2, RepeatMode.ALL, userAction = false))
    }

    @Test
    fun repeatOneRepeatsOnTrackEndButNextStillMovesOn() {
        val o = order(3, 1, shuffle = false)
        assertEquals(1, o.next(1, RepeatMode.ONE, userAction = false))
        assertEquals(2, o.next(1, RepeatMode.ONE, userAction = true))
        // repeat one counts as repeat off for Next / Previous (ExoPlayer's getRepeatModeForNavigation)
        assertNull(o.next(2, RepeatMode.ONE, userAction = true))
        assertNull(o.previous(0, RepeatMode.ONE))
    }

    @Test
    fun previousAtTheStartRestartsUnlessRepeating() {
        val o = order(3, 0, shuffle = false)
        assertNull(o.previous(0, RepeatMode.OFF))
        assertEquals(2, o.previous(0, RepeatMode.ALL))
    }

    @Test
    fun shuffleKeepsTheCurrentTrackFirstAndPlaysEveryTrackOnce() {
        val o = order(50, 17, shuffle = true)
        assertEquals(17, o.order.first())
        assertEquals((0 until 50).toSet(), o.order.toSet())
        val played = generateSequence(17) { o.next(it, RepeatMode.OFF, userAction = false) }.toList()
        assertEquals(50, played.size, "$played")
        assertEquals(50, played.toSet().size)
    }

    @Test
    fun shuffleOffMidQueueContinuesInListOrderFromTheCurrentTrack() {
        val o = order(10, 4, shuffle = true)
        o.reset(10, 4, shuffle = false)
        assertEquals(5, o.next(4, RepeatMode.OFF, userAction = false))
    }

    @Test
    fun shuffleAllStartsFromItsFirstEntry() {
        val o = QueueOrder(Random(3))
        val start = o.shuffleAll(8)
        assertEquals(o.order.first(), start)
        assertEquals((0 until 8).toSet(), o.order.toSet())
    }

    @Test
    fun emptyAndSingleQueues() {
        val o = QueueOrder()
        o.reset(0, 0, shuffle = true)
        assertNull(o.next(0, RepeatMode.ALL, userAction = true))
        assertNull(o.previous(0, RepeatMode.ALL))
        o.reset(1, 0, shuffle = true)
        assertEquals(0, o.next(0, RepeatMode.ALL, userAction = false))
        assertNull(o.next(0, RepeatMode.OFF, userAction = false))
    }

    private fun graph(store: MemoryKeyValueStore) = AppGraph(
        PlatformServices(
            store, MemoryDocumentStore(), HttpClient(MockEngine { respond("", HttpStatusCode.NotFound) }),
            FakeFolders(), FakeTransfer(), object : NetworkStatus { override val isMetered = MutableStateFlow(false) },
            "dev", "1.0", { "/tmp" }, {}, "mp3",
        ),
    )

    @Test
    fun shuffleAndRepeatAreSavedAndRestored() = runBlocking {
        val store = MemoryKeyValueStore()
        val first = graph(store)
        val p1 = RecordingPlayer()
        first.attachPlayer(p1)
        first.playback.toggleShuffle()
        first.playback.cycleRepeat()
        first.playback.cycleRepeat() // OFF -> ALL -> ONE
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while (store.getString(Settings.KEY_REPEAT) != RepeatMode.ONE.name || store.getString(Settings.KEY_SHUFFLE) != "true") {
                    kotlinx.coroutines.delay(10)
                }
            }
        }
        // a new process: the player gets the saved modes when it is attached
        val second = graph(store)
        val p2 = RecordingPlayer()
        second.attachPlayer(p2)
        assertEquals(true, p2.state.value.shuffle)
        assertEquals(RepeatMode.ONE, p2.state.value.repeat)
    }

    @Test
    fun aChangeFromOutsideTheAppIsSavedToo() = runBlocking {
        // the Android notification buttons change the player directly
        val store = MemoryKeyValueStore()
        val g = graph(store)
        val p = RecordingPlayer()
        g.attachPlayer(p)
        p.setRepeat(RepeatMode.ALL)
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { while (store.getString(Settings.KEY_REPEAT) != RepeatMode.ALL.name) kotlinx.coroutines.delay(10) }
        }
    }
}
