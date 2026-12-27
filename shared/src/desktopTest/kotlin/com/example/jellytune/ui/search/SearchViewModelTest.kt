package com.example.jellytune.ui.search

import com.example.jellytune.AppGraph
import com.example.jellytune.FakeFolders
import com.example.jellytune.FakeTransfer
import com.example.jellytune.PlatformServices
import com.example.jellytune.data.FixedNetworkStatus
import com.example.jellytune.data.MemoryDocumentStore
import com.example.jellytune.data.MemoryKeyValueStore
import com.example.jellytune.data.OfflineSearch
import com.example.jellytune.data.Session
import com.example.jellytune.track
import com.example.jellytune.ui.RecordingPlayer
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Search × (scope chip, server down, typing / clearing during the 400 ms wait). */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private val requests = mutableListOf<String>()
    private var serverDown = false

    private fun items(vararg pairs: Pair<String, String>, extra: String = "") =
        """{"Items":[${pairs.joinToString(",") { (id, type) -> """{"Id":"$id","Name":"Röbin $id","Type":"$type"$extra}""" }}],"TotalRecordCount":${pairs.size}}"""

    private val engine = MockEngine { req ->
        synchronized(requests) { requests += req.url.encodedPath + "?" + req.url.encodedQuery }
        if (serverDown) throw java.io.IOException("unreachable")
        val p = req.url.parameters
        val body = when {
            req.url.encodedPath == "/UserViews" -> """{"Items":[{"Id":"lib","Name":"Music","CollectionType":"music"}],"TotalRecordCount":1}"""
            req.url.encodedPath == "/Genres" -> items("g1" to "MusicGenre")
            p["filters"] == "IsFolder" -> """{"Items":[{"Id":"f1","Name":"Röbin folder","Type":"Folder","IsFolder":true,"RecursiveItemCount":12}],"TotalRecordCount":1}"""
            p["includeItemTypes"] == "Audio" -> items("t1" to "Audio", "t1" to "Audio") // listed twice
            p["includeItemTypes"] == "MusicAlbum" -> items("al1" to "MusicAlbum")
            p["includeItemTypes"] == "MusicArtist" -> items("ar1" to "MusicArtist")
            else -> items()
        }
        respond(body, HttpStatusCode.OK, headersOf("Content-Type", "application/json"))
    }

    private val transfer = FakeTransfer().apply { autoFinish = true }
    private val graph = AppGraph(
        PlatformServices(
            MemoryKeyValueStore(), MemoryDocumentStore(), HttpClient(engine), FakeFolders(), transfer, FixedNetworkStatus(),
            "dev", "1.0", { kotlin.io.path.createTempDirectory("jt").toString() }, {}, "mp3",
        ),
    ).apply {
        attachPlayer(RecordingPlayer())
        settings.setSession(Session("http://s", "u", "n", "t", "srv"))
    }

    @Test
    fun everyKindIsSearchedOnceAndTheChipsOnlyFilter() = runTest {
        val vm = SearchViewModel(graph)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { } }
        vm.setQuery("röbin")
        val s = vm.uiState.first { it.result != null }
        val r = s.shown!!
        assertEquals(listOf("t1"), r.tracks.map { it.id }) // the repeated track is dropped (unique keys)
        assertEquals(listOf("al1"), r.albums.map { it.id })
        assertEquals(listOf("ar1"), r.artists.map { it.id })
        assertEquals(listOf("g1"), r.genres.map { it.id })
        assertEquals(12, r.folders.single().trackCount)
        val before = synchronized(requests) { requests.size }
        vm.setScope(SearchScope.FOLDERS)
        val f = vm.uiState.first { it.scope == SearchScope.FOLDERS }.shown!!
        assertTrue(f.tracks.isEmpty() && f.albums.isEmpty() && f.artists.isEmpty() && f.genres.isEmpty())
        assertEquals(1, f.folders.size)
        assertEquals(before, synchronized(requests) { requests.size }, "no new request for a chip")
        assertTrue(synchronized(requests) { requests.any { it.startsWith("/Genres?") && "searchTerm=r%C3%B6bin" in it && "parentId=lib" in it } }, "$requests")
    }

    @Test
    fun serverDownSearchesTheDownloadedTracks() = runTest {
        graph.downloads.enqueue(listOf(track("d1", title = "Canción"), track("d2", title = "Other")))
        kotlinx.coroutines.withContext(Dispatchers.Default) {
            while (graph.downloads.state.value.records.size < 2) kotlinx.coroutines.delay(10)
        }
        serverDown = true
        val vm = SearchViewModel(graph)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { } }
        vm.setQuery("canc")
        val s = vm.uiState.first { it.result != null || it.error != null }
        assertTrue(s.offline, s.toString())
        assertNull(s.error)
        assertEquals(listOf("d1"), s.shown!!.tracks.map { it.id })
    }

    @Test
    fun serverDownWithNothingDownloadedShowsTheError() = runTest {
        serverDown = true
        val vm = SearchViewModel(graph)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { } }
        vm.setQuery("x")
        val s = vm.uiState.first { it.error != null || it.result != null }
        assertTrue(s.error != null && !s.offline, s.toString())
    }

    @Test
    fun clearingDuringTheWaitSendsNothing() = runTest {
        val vm = SearchViewModel(graph)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { } }
        vm.setQuery("röb")
        advanceTimeBy(SearchViewModel.DEBOUNCE_MS - 1)
        vm.setQuery("")
        advanceTimeBy(SearchViewModel.DEBOUNCE_MS * 2)
        runCurrent()
        assertTrue(synchronized(requests) { requests.isEmpty() }, "$requests")
        assertNull(vm.uiState.value.result)
        assertEquals(false, vm.uiState.value.loading)
    }

    @Test
    fun pastedLineBreaksBecomeSpaces() {
        assertEquals("a b c", SearchViewModel.singleLine("a\r\nb\nc"))
    }

    @Test
    fun offlineGenresGetAnIdTheGenreScreenKnows() {
        val t = track("x").copy(genres = listOf("Jazz"), artists = listOf("A", "B"), artistIds = listOf("ia", "ib"))
        val r = OfflineSearch.search(listOf(t, t), "b")
        assertEquals(listOf("ib"), r.artists.map { it.id })
        val g = OfflineSearch.search(listOf(t), "jaz").genres.single()
        assertEquals(OfflineSearch.GENRE_ID_PREFIX + "Jazz", g.id)
    }

    @Test
    fun anOfflineGenreOpensTheDownloadedTracksWithoutAskingTheServer() = runTest {
        graph.downloads.enqueue(listOf(track("j1").copy(genres = listOf("Jazz")), track("p1").copy(genres = listOf("Pop"))))
        kotlinx.coroutines.withContext(Dispatchers.Default) {
            while (graph.downloads.state.value.records.size < 2) kotlinx.coroutines.delay(10)
        }
        val before = synchronized(requests) { requests.size }
        val vm = com.example.jellytune.ui.detail.DetailViewModel(
            graph, com.example.jellytune.ui.detail.DetailKind.GENRE, OfflineSearch.GENRE_ID_PREFIX + "Jazz", "Jazz",
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { } }
        val c = vm.uiState.first { !it.content.loading }.content
        assertEquals(listOf("j1"), c.tracks.map { it.id })
        assertTrue(c.offline)
        assertEquals(before, synchronized(requests) { requests.size })
    }
}

