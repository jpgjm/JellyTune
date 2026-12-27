package com.example.jellytune.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.jellytune.AppGraph
import com.example.jellytune.AppInfo
import com.example.jellytune.download.JobStatus
import com.example.jellytune.resources.Res
import com.example.jellytune.resources.ic_album
import com.example.jellytune.resources.ic_category
import com.example.jellytune.resources.ic_cloud_off
import com.example.jellytune.resources.ic_download
import com.example.jellytune.resources.ic_folder
import com.example.jellytune.resources.ic_library_music
import com.example.jellytune.resources.ic_person
import com.example.jellytune.resources.ic_search
import com.example.jellytune.resources.ic_settings
import com.example.jellytune.resources.ic_shuffle
import com.example.jellytune.ui.LibraryNav
import com.example.jellytune.ui.artworkUrl
import com.example.jellytune.ui.components.Artwork
import com.example.jellytune.ui.components.EmptyState
import com.example.jellytune.ui.components.EntityRow
import com.example.jellytune.ui.components.LoadingBox
import com.example.jellytune.ui.components.MarqueeText
import com.example.jellytune.ui.components.MenuAction
import com.example.jellytune.ui.components.OverflowMenu
import com.example.jellytune.ui.components.TooltipIconButton
import com.example.jellytune.ui.components.TrackRow
import com.example.jellytune.ui.trackMenu
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.vectorResource

private val LIST_PADDING = PaddingValues(bottom = 96.dp)

/**
 * Home: six tabs (Tracks, Albums, Artists, Genres, Folders, Downloaded), switchable by swiping.
 * The shuffle button plays the visible list shuffled (Tracks and Downloaded).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    graph: AppGraph,
    nav: LibraryNav,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    beforeBackgroundWork: () -> Unit,
) {
    val s by viewModel.uiState.collectAsStateWithLifecycle()
    val tabs = HomeTab.entries
    val pager = rememberPagerState { tabs.size }
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager.currentPage) { viewModel.onTabShown(tabs[pager.currentPage]) }
    LifecycleResumeEffect(Unit) {
        graph.downloads.refreshAvailability()
        onPauseOrDispose { }
    }
    val tab = tabs[pager.currentPage]

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(AppInfo.NAME) },
                actions = {
                    TooltipIconButton(Res.drawable.ic_search, "Search", onOpenSearch)
                    TooltipIconButton(Res.drawable.ic_settings, "Settings", onOpenSettings)
                },
            )
        },
        floatingActionButton = {
            val canShuffle = when (tab) {
                HomeTab.TRACKS -> s.lists.tracks.items.isNotEmpty()
                HomeTab.DOWNLOADED -> s.downloadedSorted.isNotEmpty()
                else -> false
            }
            if (canShuffle) {
                FloatingActionButton(onClick = {
                    beforeBackgroundWork()
                    if (tab == HomeTab.TRACKS) viewModel.play(s.lists.tracks.items, 0, shuffle = true)
                    else viewModel.playDownloaded(0, shuffle = true)
                }) { Icon(vectorResource(Res.drawable.ic_shuffle), "Shuffle play") }
            }
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            PrimaryScrollableTabRow(selectedTabIndex = pager.currentPage, edgePadding = 8.dp, modifier = Modifier.fillMaxWidth()) {
                tabs.forEachIndexed { i, t ->
                    Tab(
                        selected = pager.currentPage == i,
                        onClick = { scope.launch { pager.animateScrollToPage(i) } },
                        text = { Text(t.label, maxLines = 1, softWrap = false) },
                    )
                }
            }
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                val play: (List<com.example.jellytune.data.Track>, Int) -> Unit = { list, i -> beforeBackgroundWork(); viewModel.play(list, i) }
                when (tabs[page]) {
                    HomeTab.TRACKS -> Paged(s.lists.tracks, { viewModel.loadMore(HomeTab.TRACKS) }, { viewModel.reload(HomeTab.TRACKS) }, nav) { state ->
                        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = LIST_PADDING) {
                            itemsIndexed(s.lists.tracks.items, key = { _, t -> t.id }) { i, t ->
                                TrackRow(
                                    t, graph.artworkUrl(t.imageItemId, t.imageTag), t.id == s.currentTrackId,
                                    t.id in s.downloads.downloadedIds, { play(s.lists.tracks.items, i) },
                                    trackMenu(graph, t, s.downloads, nav, beforeBackgroundWork),
                                )
                            }
                            footer(s.lists.tracks)
                        }
                    }
                    HomeTab.ALBUMS -> PagedGrid(s.lists.albums, { viewModel.loadMore(HomeTab.ALBUMS) }, { viewModel.reload(HomeTab.ALBUMS) }, nav) { state ->
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(152.dp), state = state, modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 96.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(s.lists.albums.items, key = { it.id }) { a ->
                                Column(Modifier.clickable { nav.openAlbum(a.id, a.name) }.padding(4.dp)) {
                                    Artwork(graph.artworkUrl(a.id, a.imageTag), Modifier.fillMaxWidth(), placeholder = Res.drawable.ic_album)
                                    MarqueeText(a.name.ifEmpty { "Unknown album" }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                                    MarqueeText(a.artist.ifEmpty { "Unknown artist" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                    HomeTab.ARTISTS -> Paged(s.lists.artists, { viewModel.loadMore(HomeTab.ARTISTS) }, { viewModel.reload(HomeTab.ARTISTS) }, nav) { state ->
                        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = LIST_PADDING) {
                            items(s.lists.artists.items, key = { it.id }) { a ->
                                EntityRow(a.name.ifEmpty { "Unknown artist" }, null, { nav.openArtist(a.id, a.name) },
                                    graph.artworkUrl(a.id, a.imageTag), Res.drawable.ic_person)
                            }
                            footer(s.lists.artists)
                        }
                    }
                    HomeTab.GENRES -> Paged(s.lists.genres, {}, { viewModel.reload(HomeTab.GENRES) }, nav) { state ->
                        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = LIST_PADDING) {
                            items(s.lists.genres.items, key = { it.id }) { g ->
                                EntityRow(g.name, null, { nav.openGenre(g.id, g.name) }, placeholder = Res.drawable.ic_category)
                            }
                        }
                    }
                    HomeTab.FOLDERS -> Paged(s.lists.folders, {}, { viewModel.reload(HomeTab.FOLDERS) }, nav) { state ->
                        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = LIST_PADDING) {
                            val tracks = s.lists.folders.items.mapNotNull { it.track }
                            items(s.lists.folders.items, key = { it.id }) { e ->
                                val t = e.track
                                if (t == null) EntityRow(e.name, null, { nav.openFolder(e.id, e.name) }, placeholder = Res.drawable.ic_folder)
                                else TrackRow(t, graph.artworkUrl(t.imageItemId, t.imageTag), t.id == s.currentTrackId,
                                    t.id in s.downloads.downloadedIds, { play(tracks, tracks.indexOf(t)) },
                                    trackMenu(graph, t, s.downloads, nav, beforeBackgroundWork))
                            }
                        }
                    }
                    HomeTab.DOWNLOADED -> DownloadedTab(s, viewModel, graph, nav, beforeBackgroundWork)
                }
            }
        }
    }
}

private fun <T> androidx.compose.foundation.lazy.LazyListScope.footer(d: ListData<T>) {
    if (d.loading && d.items.isNotEmpty()) item { LoadingBox() }
}

/** Loads the next page when the list is scrolled near its end; shows loading, empty and error states. */
@Composable
private fun <T> Paged(
    d: ListData<T>,
    loadMore: () -> Unit,
    reload: () -> Unit,
    nav: LibraryNav,
    content: @Composable (LazyListState) -> Unit,
) {
    val state = rememberLazyListState()
    val nearEnd by remember { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.layoutInfo.totalItemsCount - 20 } }
    LaunchedEffect(state) { snapshotFlow { nearEnd }.distinctUntilChanged().collect { if (it) loadMore() } }
    StateFrame(d, reload) { content(state) }
}

@Composable
private fun <T> PagedGrid(
    d: ListData<T>,
    loadMore: () -> Unit,
    reload: () -> Unit,
    nav: LibraryNav,
    content: @Composable (LazyGridState) -> Unit,
) {
    val state = rememberLazyGridState()
    val nearEnd by remember { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.layoutInfo.totalItemsCount - 20 } }
    LaunchedEffect(state) { snapshotFlow { nearEnd }.distinctUntilChanged().collect { if (it) loadMore() } }
    StateFrame(d, reload) { content(state) }
}

@Composable
private fun <T> StateFrame(d: ListData<T>, reload: () -> Unit, content: @Composable () -> Unit) {
    when {
        d.items.isEmpty() && d.error != null -> EmptyState(
            Res.drawable.ic_cloud_off, "Can't load from the server", d.error, "Retry", reload,
        )
        d.items.isEmpty() && (d.loading || d.total < 0) -> LoadingBox()
        d.items.isEmpty() -> EmptyState(Res.drawable.ic_library_music, "Nothing here")
        else -> content()
    }
}

/** Downloads in progress or failed, then the downloaded tracks (playable offline). */
@Composable
private fun DownloadedTab(s: HomeUiState, viewModel: HomeViewModel, graph: AppGraph, nav: LibraryNav, beforeBackgroundWork: () -> Unit) {
    val d = s.downloads
    if (d.jobs.isEmpty() && s.downloadedSorted.isEmpty()) {
        EmptyState(Res.drawable.ic_download, "No downloads", "Use \"Download\" in a track's menu or on an album, artist or genre.")
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = LIST_PADDING) {
        if (d.jobs.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp)) {
                    Text("Downloading (${d.activeCount})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(top = 12.dp))
                    if (d.jobs.any { it.status == JobStatus.FAILED }) TextButton(onClick = viewModel::clearFailed) { Text("Clear failed") }
                }
            }
            items(d.jobs, key = { "job-" + it.track.id }) { j ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Row {
                        Column(Modifier.weight(1f)) {
                            MarqueeText(j.track.title, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                when (j.status) {
                                    JobStatus.QUEUED -> "Waiting"
                                    JobStatus.RUNNING -> j.fraction?.let { "${(it * 100).toInt()}%" } ?: "Downloading"
                                    JobStatus.FAILED -> j.error ?: "Failed"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (j.status == JobStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OverflowMenu(
                            if (j.status == JobStatus.FAILED) listOf(MenuAction("Retry") { beforeBackgroundWork(); viewModel.retry(j.track.id) }, MenuAction("Remove") { viewModel.cancel(j.track.id) })
                            else listOf(MenuAction("Cancel") { viewModel.cancel(j.track.id) }),
                        )
                    }
                    if (j.status == JobStatus.RUNNING) {
                        val f = j.fraction
                        if (f != null) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
        }
        if (s.downloadedSorted.isNotEmpty()) {
            item { Text("Downloaded (${s.downloadedSorted.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(16.dp)) }
        }
        itemsIndexed(s.downloadedSorted, key = { _, r -> "rec-" + r.track.id }) { i, r ->
            val missing = r.track.id in d.missing
            Column {
                TrackRow(
                    r.track, graph.artworkUrl(r.track.imageItemId, r.track.imageTag), r.track.id == s.currentTrackId,
                    isDownloaded = !missing, onClick = { beforeBackgroundWork(); viewModel.playDownloaded(i) },
                    menu = trackMenu(graph, r.track, d, nav, beforeBackgroundWork), enabled = !missing,
                )
                if (missing) {
                    Text(
                        "File not found: ${r.displayPath}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 80.dp, end = 16.dp, bottom = 8.dp),
                    )
                }
            }
        }
    }
}
