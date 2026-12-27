package com.example.jellytune.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.jellytune.AppGraph
import com.example.jellytune.data.Album
import com.example.jellytune.data.Artist
import com.example.jellytune.data.FolderEntry
import com.example.jellytune.data.Genre
import com.example.jellytune.data.Page
import com.example.jellytune.data.Track
import com.example.jellytune.download.DownloadRecord
import com.example.jellytune.download.DownloadState
import com.example.jellytune.log.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A list loaded from the server, page by page. */
data class ListData<T>(
    val items: List<T> = emptyList(),
    /** -1 until the first page arrived. */
    val total: Int = -1,
    val loading: Boolean = false,
    val error: String? = null,
    /**
     * Server items read so far (the next StartIndex). Can be more than [items]: an item the server returns
     * again on a later page is dropped, because LazyColumn keys must be unique (a repeated key crashes).
     */
    val fetched: Int = 0,
) {
    val canLoadMore: Boolean get() = !loading && error == null && (total < 0 || fetched < total)
}

enum class HomeTab(val label: String) { TRACKS("Tracks"), ALBUMS("Albums"), ARTISTS("Artists"), GENRES("Genres"), FOLDERS("Folders"), DOWNLOADED("Downloaded") }

data class HomeLists(
    val tracks: ListData<Track> = ListData(),
    val albums: ListData<Album> = ListData(),
    val artists: ListData<Artist> = ListData(),
    val genres: ListData<Genre> = ListData(),
    val folders: ListData<FolderEntry> = ListData(),
)

data class HomeUiState(
    val lists: HomeLists = HomeLists(),
    val downloads: DownloadState = DownloadState(),
    val currentTrackId: String? = null,
    /** Downloaded tracks in album artist / album / disc / track order. */
    val downloadedSorted: List<DownloadRecord> = emptyList(),
)

/**
 * Home: the library tabs (from the server, a page of [PAGE_SIZE] at a time) and Downloaded (from the saved
 * download list, works offline). A tab loads when it is first shown.
 */
class HomeViewModel(private val graph: AppGraph) : ViewModel() {
    private val lists = MutableStateFlow(HomeLists())

    /** The request running for each tab; cancelled by [reload] so a late page can't land in the new list. */
    private val loads = mutableMapOf<HomeTab, Job>()

    val uiState: StateFlow<HomeUiState> = combine(
        lists,
        graph.downloads.state,
        graph.playback.state.map { it.current?.track?.id }.distinctUntilChanged(),
    ) { l, d, cur ->
        HomeUiState(l, d, cur, sortRecords(d.records))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    fun onTabShown(tab: HomeTab) {
        val l = lists.value
        when (tab) {
            HomeTab.TRACKS -> if (l.tracks.total < 0 && !l.tracks.loading) loadMore(tab)
            HomeTab.ALBUMS -> if (l.albums.total < 0 && !l.albums.loading) loadMore(tab)
            HomeTab.ARTISTS -> if (l.artists.total < 0 && !l.artists.loading) loadMore(tab)
            HomeTab.GENRES -> if (l.genres.total < 0 && !l.genres.loading) loadMore(tab)
            HomeTab.FOLDERS -> if (l.folders.total < 0 && !l.folders.loading) loadMore(tab)
            HomeTab.DOWNLOADED -> graph.downloads.refreshAvailability()
        }
    }

    /** Drops everything loaded and loads [tab] again (pull to refresh / retry). */
    fun reload(tab: HomeTab) {
        graph.library.clearCache()
        loads.values.forEach { it.cancel() }
        loads.clear()
        lists.value = HomeLists()
        onTabShown(tab)
    }

    fun loadMore(tab: HomeTab) {
        val lib = graph.library
        when (tab) {
            HomeTab.TRACKS -> page(HomeTab.TRACKS, lists.value.tracks, { lists.update { s -> s.copy(tracks = it(s.tracks)) } }, { it.id }) { lib.tracks(it, PAGE_SIZE) }
            HomeTab.ALBUMS -> page(HomeTab.ALBUMS, lists.value.albums, { lists.update { s -> s.copy(albums = it(s.albums)) } }, { it.id }) { lib.albums(it, PAGE_SIZE) }
            HomeTab.ARTISTS -> page(HomeTab.ARTISTS, lists.value.artists, { lists.update { s -> s.copy(artists = it(s.artists)) } }, { it.id }) { lib.artists(it, PAGE_SIZE) }
            HomeTab.GENRES -> page(HomeTab.GENRES, lists.value.genres, { lists.update { s -> s.copy(genres = it(s.genres)) } }, { it.id }) { lib.genres().let { g -> Page(g, g.size) } }
            HomeTab.FOLDERS -> page(HomeTab.FOLDERS, lists.value.folders, { lists.update { s -> s.copy(folders = it(s.folders)) } }, { it.id }) { lib.folder(null).let { f -> Page(f, f.size) } }
            HomeTab.DOWNLOADED -> Unit
        }
    }

    private fun <T> page(
        tab: HomeTab,
        current: ListData<T>,
        set: ((ListData<T>) -> ListData<T>) -> Unit,
        id: (T) -> String,
        fetch: suspend (start: Int) -> Page<T>,
    ) {
        if (!current.canLoadMore && current.error == null) return
        set { it.copy(loading = true, error = null) }
        // Recorded before it starts (Main.immediate would run it before the assignment otherwise)
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val start = current.fetched
                val p = fetch(start)
                set {
                    val (items, dropped) = appendUnique(it.items, p.items, id)
                    if (dropped > 0) AppLog.w(TAG, "page from $start: dropped $dropped item(s) already in the list")
                    // An empty page ends the list even if TotalRecordCount says more (no endless re-fetch)
                    val total = if (p.items.isEmpty()) start else p.total
                    it.copy(items = items, total = total, fetched = start + p.items.size, loading = false)
                }
                AppLog.d(TAG, "page from $start: ${p.items.size} of ${p.total}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.w(TAG, "load failed: $e")
                set { it.copy(loading = false, error = e.message ?: e.toString()) }
            }
        }
        loads[tab] = job
        job.start()
    }

    /** Plays a server list from [index]. Tracks that aren't loaded yet aren't in the queue. */
    fun play(tracks: List<Track>, index: Int, shuffle: Boolean = false) = graph.playback.play(tracks, index, shuffle)

    fun playDownloaded(index: Int, shuffle: Boolean = false) {
        val s = uiState.value
        val playable = s.downloadedSorted.filter { it.track.id !in s.downloads.missing }.map { it.track }
        val id = s.downloadedSorted.getOrNull(index)?.track?.id
        graph.playback.play(playable, playable.indexOfFirst { it.id == id }.coerceAtLeast(0), shuffle)
    }

    fun retry(trackId: String) = graph.downloads.retry(trackId)
    fun cancel(trackId: String) = graph.downloads.cancel(trackId)
    fun delete(trackId: String) = graph.downloads.delete(trackId)
    fun clearFailed() = graph.downloads.clearFailed()

    companion object {
        private const val TAG = "HomeVM"
        const val PAGE_SIZE = 100

        /** [old] + the items of [page] whose id isn't in the list yet, and how many were dropped. */
        fun <T> appendUnique(old: List<T>, page: List<T>, id: (T) -> String): Pair<List<T>, Int> {
            val seen = old.mapTo(HashSet(old.size + page.size), id)
            val added = page.filter { seen.add(id(it)) }
            return (old + added) to (page.size - added.size)
        }

        fun sortRecords(records: List<DownloadRecord>): List<DownloadRecord> = records.sortedWith(
            compareBy<DownloadRecord>(
                { it.track.albumArtist.lowercase() },
                { it.track.album.lowercase() },
                { it.track.discNumber ?: 0 },
                { it.track.indexNumber ?: 0 },
                { it.track.title.lowercase() },
            ),
        )
    }
}
