package com.example.jellytune.ui

import com.example.jellytune.AppGraph
import com.example.jellytune.FakeFolders
import com.example.jellytune.FakeTransfer
import com.example.jellytune.PlatformServices
import com.example.jellytune.data.FixedNetworkStatus
import com.example.jellytune.data.MemoryDocumentStore
import com.example.jellytune.data.MemoryKeyValueStore
import com.example.jellytune.data.Session
import com.example.jellytune.playback.AudioPlayer
import com.example.jellytune.playback.PlayItem
import com.example.jellytune.playback.PlayerState
import com.example.jellytune.playback.RepeatMode
import com.example.jellytune.ui.home.HomeTab
import com.example.jellytune.ui.home.HomeViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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

class RecordingPlayer : AudioPlayer {
    override val state = MutableStateFlow(PlayerState())
    val queues = mutableListOf<List<PlayItem>>()
    override fun setQueue(items: List<PlayItem>, startIndex: Int) {
        queues += items
        order.reset(items.size, startIndex, state.value.shuffle)
        state.value = PlayerState(items, startIndex, shuffle = state.value.shuffle, repeat = state.value.repeat)
    }
    override fun play() = Unit
    override fun pause() = Unit
    override fun seekTo(positionMs: Long) = Unit
    override fun next() = Unit
    override fun previous() = Unit
    override fun skipTo(index: Int) = Unit
    var shuffledPlays = 0
    override fun setQueueShuffled(items: List<PlayItem>) {
        shuffledPlays++
        queues += items
        state.value = PlayerState(items, 0, shuffle = true, repeat = state.value.repeat)
    }
    override fun setShuffle(enabled: Boolean) { state.value = state.value.copy(shuffle = enabled) }
    override fun setRepeat(mode: RepeatMode) { state.value = state.value.copy(repeat = mode) }
    // The edits of the iOS / Windows players (same rules as ExoPlayer)
    val order = com.example.jellytune.playback.QueueOrder()
    private fun edit(e: com.example.jellytune.playback.QueueEdit) { state.value = e.state }
    override fun insert(index: Int, items: List<PlayItem>) = edit(com.example.jellytune.playback.QueueEdits.insert(state.value, state.value.index, order, index, items))
    override fun remove(index: Int) = edit(com.example.jellytune.playback.QueueEdits.remove(state.value, state.value.index, order, index))
    override fun move(from: Int, to: Int) = edit(com.example.jellytune.playback.QueueEdits.move(state.value, state.value.index, from, to))
}

/** Paging × reload: a page that arrives after "Retry / reload" must not be appended to the new list. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun page(ids: List<String>, total: Int) =
        """{"Items":[${ids.joinToString(",") { """{"Id":"$it","Name":"T$it","Type":"Audio"}""" }}],"TotalRecordCount":$total}"""

    @Test
    fun aSlowPageFromBeforeTheReloadIsDropped() = runTest {
        val gates = ArrayDeque<CompletableDeferred<String>>()
        val engine = MockEngine { req ->
            val g = CompletableDeferred<String>().also { gates.addLast(it) }
            respond(g.await(), HttpStatusCode.OK, headersOf("Content-Type", "application/json"))
        }
        val store = MemoryKeyValueStore()
        val graph = AppGraph(
            PlatformServices(
                store, MemoryDocumentStore(), HttpClient(engine), FakeFolders(), FakeTransfer(), FixedNetworkStatus(),
                "dev", "1.0", { "/tmp" }, {}, "mp3",
            ),
        )
        graph.attachPlayer(RecordingPlayer())
        graph.settings.setSession(Session("http://s", "u", "n", "t", "srv"))
        val vm = HomeViewModel(graph)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { } }
        vm.onTabShown(HomeTab.TRACKS)
        while (gates.isEmpty()) kotlinx.coroutines.yield()
        val old = gates.removeFirst()
        vm.reload(HomeTab.TRACKS) // the user pressed Retry while the first request still runs
        while (gates.isEmpty()) kotlinx.coroutines.yield()
        gates.removeFirst().complete(page(listOf("n1", "n2"), 2))
        old.complete(page(listOf("o1"), 1))
        val s = vm.uiState.first { !it.lists.tracks.loading && it.lists.tracks.items.isNotEmpty() }
        kotlinx.coroutines.delay(50)
        assertEquals(listOf("n1", "n2"), vm.uiState.value.lists.tracks.items.map { it.id }, vm.uiState.value.lists.tracks.toString())
        assertEquals(2, s.lists.tracks.total)
    }

    private fun graphWith(engine: MockEngine): AppGraph = AppGraph(
        PlatformServices(
            MemoryKeyValueStore(), MemoryDocumentStore(), HttpClient(engine), FakeFolders(), FakeTransfer(), FixedNetworkStatus(),
            "dev", "1.0", { "/tmp" }, {}, "mp3",
        ),
    ).apply {
        attachPlayer(RecordingPlayer())
        settings.setSession(Session("http://s", "u", "n", "t", "srv"))
    }

    /**
     * The crash this guards against: a track the server lists on two pages had the same LazyColumn key twice
     * ("Key … was already used"). The repeated one is dropped and the next page starts after the server's items.
     */
    @Test
    fun anItemRepeatedOnTheNextPageIsDroppedAndPagingGoesOn() = runTest {
        val starts = mutableListOf<String?>()
        val engine = MockEngine { req ->
            val start = req.url.parameters["startIndex"]
            starts += start
            val body = when (start) {
                "0" -> page(listOf("a", "b", "c"), 7)
                "3" -> page(listOf("c", "d", "e"), 7) // "c" again (unstable sort on the server)
                else -> page(listOf("f"), 7)
            }
            respond(body, HttpStatusCode.OK, headersOf("Content-Type", "application/json"))
        }
        val vm = HomeViewModel(graphWith(engine))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { } }
        vm.onTabShown(HomeTab.TRACKS)
        vm.uiState.first { it.lists.tracks.fetched == 3 && !it.lists.tracks.loading }
        vm.loadMore(HomeTab.TRACKS)
        vm.uiState.first { it.lists.tracks.fetched == 6 && !it.lists.tracks.loading }
        vm.loadMore(HomeTab.TRACKS)
        val l = vm.uiState.first { it.lists.tracks.fetched == 7 && !it.lists.tracks.loading }.lists.tracks
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), l.items.map { it.id }, l.toString())
        assertEquals(l.items.size, l.items.map { it.id }.toSet().size)
        assertEquals(listOf<String?>("0", "3", "6"), starts)
        assertEquals(false, l.canLoadMore, l.toString())
    }

    @Test
    fun anEmptyPageEndsTheListEvenIfTheTotalSaysMore() = runTest {
        var calls = 0
        val engine = MockEngine { req ->
            calls++
            val body = if (req.url.parameters["startIndex"] == "0") page(listOf("a"), 5) else page(emptyList(), 5)
            respond(body, HttpStatusCode.OK, headersOf("Content-Type", "application/json"))
        }
        val vm = HomeViewModel(graphWith(engine))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { } }
        vm.onTabShown(HomeTab.TRACKS)
        vm.uiState.first { it.lists.tracks.fetched == 1 && !it.lists.tracks.loading }
        vm.loadMore(HomeTab.TRACKS)
        val l = vm.uiState.first { it.lists.tracks.total == 1 && !it.lists.tracks.loading }.lists.tracks
        assertEquals(false, l.canLoadMore, l.toString())
        vm.loadMore(HomeTab.TRACKS) // no endless re-fetch
        assertEquals(2, calls)
    }

    @Test
    fun appendUniqueAlsoDropsRepeatsInsideOnePage() {
        val (items, dropped) = HomeViewModel.appendUnique(listOf("a"), listOf("b", "a", "b", "c")) { it }
        assertEquals(listOf("a", "b", "c"), items)
        assertEquals(2, dropped)
    }
}

