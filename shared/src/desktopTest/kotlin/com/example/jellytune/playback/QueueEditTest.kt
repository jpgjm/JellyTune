package com.example.jellytune.playback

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
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Queue state (current entry before / at / after the edit, playing or not, shuffle, disabled rows) × edit
 * (Play next, Add to queue, disable, undo, drag, a new play). RecordingPlayer applies QueueEdits, the same
 * functions the iOS and Windows players use.
 */
class QueueEditTest {
    private val graph = AppGraph(
        PlatformServices(
            MemoryKeyValueStore(), MemoryDocumentStore(), HttpClient(MockEngine { respond("", HttpStatusCode.NoContent) }),
            FakeFolders(), FakeTransfer(), FixedNetworkStatus(), "dev", "1.0", { "/tmp" }, {}, "mp3",
        ),
    )
    private val player = RecordingPlayer()
    private val pc get() = graph.playback

    init {
        graph.attachPlayer(player)
        graph.settings.setSession(Session("http://s", "u", "n", "t", "srv"))
    }

    private fun ids() = player.state.value.queue.map { it.track.id }
    private fun current() = player.state.value.current?.track?.id

    /** What the queue screen shows: enabled ids, disabled ones in brackets. */
    private fun shown() = DisabledQueueLogic.merge(player.state.value.queue, pc.disabled.value).joinToString(" ") {
        when (it) {
            is QueueRow.Active -> it.item.track.id
            is QueueRow.Disabled -> "[${it.disabled.item.track.id}]"
        }
    }

    private fun start(vararg id: String, at: Int = 0) = pc.play(id.map { track(it) }, at)

    @Test
    fun playNextGoesRightAfterTheCurrentTrack() {
        start("a", "b", "c", at = 1)
        pc.playNext(track("x"))
        assertEquals(listOf("a", "b", "x", "c"), ids())
        assertEquals("b", current())
    }

    @Test
    fun playNextIntoAnEmptyQueueQueuesItWithoutStarting() {
        pc.playNext(track("x"))
        assertEquals(listOf("x"), ids())
        assertFalse(player.state.value.isPlaying)
    }

    @Test
    fun addToQueueAppends() {
        start("a", "b")
        pc.addToQueue(track("x"))
        assertEquals(listOf("a", "b", "x"), ids())
    }

    @Test
    fun theSameTrackCanBeQueuedTwiceAndGetsTwoKeys() {
        start("a", "b")
        pc.addToQueue(track("a"))
        val keys = DisabledQueueLogic.keys(DisabledQueueLogic.merge(player.state.value.queue, pc.disabled.value))
        assertEquals(keys.size, keys.toSet().size, "$keys")
    }

    @Test
    fun disablingKeepsTheRowAndUndoPutsItBackInPlace() {
        start("a", "b", "c", "d", at = 0)
        pc.disable(2)
        assertEquals(listOf("a", "b", "d"), ids())
        assertEquals("a b [c] d", shown())
        pc.disable(1)
        assertEquals("a [b] [c] d", shown())
        pc.enable(pc.disabled.value.first { it.item.track.id == "c" }.id)
        assertEquals("a [b] c d", shown())
        pc.enable(pc.disabled.value.single().id)
        assertEquals("a b c d", shown())
        assertEquals("a", current())
    }

    @Test
    fun disablingTheCurrentTrackMovesOnAndKeepsPlaying() {
        start("a", "b", "c", at = 1)
        player.state.value = player.state.value.copy(isPlaying = true)
        pc.disable(1)
        assertEquals("c", current())
        assertTrue(player.state.value.isPlaying)
        assertEquals("a [b] c", shown())
    }

    @Test
    fun disablingTheLastTrackWithRepeatOffEndsThere() {
        start("a", "b", at = 1)
        player.state.value = player.state.value.copy(isPlaying = true)
        pc.disable(1)
        assertEquals("a", current())
        assertFalse(player.state.value.isPlaying)
    }

    @Test
    fun disablingTheLastTrackWithRepeatAllWraps() {
        start("a", "b", "c", at = 2)
        player.setRepeat(RepeatMode.ALL)
        player.state.value = player.state.value.copy(isPlaying = true)
        pc.disable(2)
        assertEquals("a", current())
        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun disablingEveryTrackEmptiesTheQueueAndUndoRefillsIt() {
        start("a")
        pc.disable(0)
        assertTrue(ids().isEmpty())
        assertEquals("[a]", shown())
        pc.enable(pc.disabled.value.single().id)
        assertEquals(listOf("a"), ids())
    }

    @Test
    fun playNextKeepsADisabledRowBeforeItsNeighbour() {
        start("a", "b", "c", at = 0)
        pc.disable(1) // [b] before c
        pc.playNext(track("x"))
        assertEquals("a x [b] c", shown())
    }

    @Test
    fun draggingTheCurrentTrackKeepsItCurrent() {
        start("a", "b", "c", "d", at = 1)
        val rows = DisabledQueueLogic.merge(player.state.value.queue, pc.disabled.value)
        pc.move(rows, 1, 3)
        assertEquals(listOf("a", "c", "d", "b"), ids())
        assertEquals("b", current())
    }

    @Test
    fun draggingPastTheCurrentTrackShiftsItsIndex() {
        start("a", "b", "c", "d", at = 2)
        pc.move(DisabledQueueLogic.merge(player.state.value.queue, pc.disabled.value), 0, 3)
        assertEquals(listOf("b", "c", "d", "a"), ids())
        assertEquals("c", current())
        assertEquals(1, player.state.value.index)
    }

    @Test
    fun draggingWithDisabledRowsMatchesTheScreenOrder() {
        start("a", "b", "c", "d", "e", at = 0)
        pc.disable(1)
        pc.disable(2) // a [b] c [d] e
        assertEquals("a [b] c [d] e", shown())
        for ((from, to) in listOf(0 to 4, 4 to 0, 1 to 3, 3 to 2, 2 to 4)) {
            val rows = DisabledQueueLogic.merge(player.state.value.queue, pc.disabled.value)
            val labels = shown().split(" ").toMutableList().apply { add(to, removeAt(from)) }
            pc.move(rows, from, to)
            assertEquals(labels.joinToString(" "), shown(), "move $from -> $to")
        }
    }

    @Test
    fun aNewPlayClearsTheDisabledRows() {
        start("a", "b")
        pc.disable(1)
        start("x", "y")
        assertEquals("x y", shown())
    }

    @Test
    fun aTrackThatCantPlayIsNotQueued() {
        start("a")
        graph.settings.setSession(null) // signed out and not downloaded: no URI
        pc.playNext(track("z"))
        pc.addToQueue(track("z"))
        assertEquals(listOf("a"), ids())
    }

    // ---- play order bookkeeping (QueueOrder / QueueEdits) ----

    @Test
    fun shuffledInsertsGoToRandomPlacesButEveryTrackStillPlaysOnce() {
        val o = QueueOrder(Random(5)).apply { reset(6, 2, shuffle = true) }
        o.insert(3, 2)
        assertEquals((0 until 8).toSet(), o.order.toSet())
        assertEquals(8, o.order.size)
        o.remove(0)
        assertEquals((0 until 7).toSet(), o.order.toSet())
    }

    @Test
    fun unshuffledEditsKeepListOrder() {
        val o = QueueOrder().apply { reset(4, 0, shuffle = false) }
        o.insert(1, 2)
        assertEquals((0 until 6).toList(), o.order)
        o.remove(3)
        assertEquals((0 until 5).toList(), o.order)
    }

    @Test
    fun removingTheCurrentTrackInShuffleGoesToTheNextInPlayOrder() {
        val o = QueueOrder(Random(9)).apply { reset(5, 0, shuffle = true) }
        val expectedNext = o.order[1]
        val s = PlayerState((0 until 5).map { PlayItem(track("t$it"), "u", null, false) }, 0, isPlaying = true, shuffle = true)
        val e = QueueEdits.remove(s, 0, o, 0)
        assertEquals("t$expectedNext", e.state.current?.track?.id)
        assertEquals(e.state.index, e.load)
        assertTrue(e.play)
    }

    @Test
    fun movedIndexCoversEveryCase() {
        assertEquals(3, movedIndex(1, 1, 3))
        assertEquals(1, movedIndex(2, 0, 3))
        assertEquals(3, movedIndex(2, 3, 0))
        assertEquals(0, movedIndex(0, 2, 3))
    }
}
