package com.example.jellytune.ui.search

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.jellytune.AppGraph
import com.example.jellytune.data.LibraryRepository
import com.example.jellytune.data.OfflineSearch
import com.example.jellytune.download.DownloadState
import com.example.jellytune.log.AppLog
import com.example.jellytune.resources.Res
import com.example.jellytune.resources.ic_album
import com.example.jellytune.resources.ic_arrow_back
import com.example.jellytune.resources.ic_category
import com.example.jellytune.resources.ic_close
import com.example.jellytune.resources.ic_content_paste
import com.example.jellytune.resources.ic_folder
import com.example.jellytune.resources.ic_person
import com.example.jellytune.ui.LibraryNav
import com.example.jellytune.ui.artworkUrl
import com.example.jellytune.ui.components.EntityRow
import com.example.jellytune.ui.components.LoadingBox
import com.example.jellytune.ui.components.TooltipIconButton
import com.example.jellytune.ui.components.TrackRow
import com.example.jellytune.ui.readPlainText
import com.example.jellytune.ui.trackMenu
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Search scopes, in the order of the home tabs; All first (same as MusicPlayer). */
enum class SearchScope(val label: String) {
    ALL("All"), TRACKS("Tracks"), ALBUMS("Albums"), ARTISTS("Artists"), GENRES("Genres"), FOLDERS("Folders"),
}

data class SearchUiState(
    val query: String = "",
    val scope: SearchScope = SearchScope.ALL,
    val loading: Boolean = false,
    val error: String? = null,
    /** true when the server couldn't be reached and [result] comes from the downloaded tracks. */
    val offline: Boolean = false,
    val result: LibraryRepository.SearchResult? = null,
    val downloads: DownloadState = DownloadState(),
    val currentTrackId: String? = null,
) {
    /** [result] narrowed to [scope]: the chips switch without asking the server again. */
    val shown: LibraryRepository.SearchResult?
        get() = result?.let { r ->
            fun on(s: SearchScope) = scope == SearchScope.ALL || scope == s
            LibraryRepository.SearchResult(
                tracks = if (on(SearchScope.TRACKS)) r.tracks else emptyList(),
                albums = if (on(SearchScope.ALBUMS)) r.albums else emptyList(),
                artists = if (on(SearchScope.ARTISTS)) r.artists else emptyList(),
                genres = if (on(SearchScope.GENRES)) r.genres else emptyList(),
                folders = if (on(SearchScope.FOLDERS)) r.folders else emptyList(),
            )
        }
}

/**
 * Searches the server 400 ms after typing stops: every kind at once (LibraryRepository.search), so the scope
 * chips only filter. When the server can't be reached, the downloaded tracks are searched (OfflineSearch).
 */
class SearchViewModel(private val graph: AppGraph) : ViewModel() {
    private val local = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = combine(
        local, graph.downloads.state, graph.playback.state.map { it.current?.track?.id }.distinctUntilChanged(),
    ) { s, d, cur -> s.copy(downloads = d, currentTrackId = cur) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUiState())
    private var job: Job? = null

    fun setScope(scope: SearchScope) {
        AppLog.d(TAG, "scope $scope")
        local.update { it.copy(scope = scope) }
    }

    fun setQuery(q: String) {
        if (q == local.value.query) return
        local.update { it.copy(query = q) }
        job?.cancel()
        if (q.isBlank()) {
            local.update { it.copy(result = null, loading = false, error = null, offline = false) }
            return
        }
        job = viewModelScope.launch {
            delay(DEBOUNCE_MS)
            local.update { it.copy(loading = true, error = null) }
            val term = q.trim()
            try {
                val r = graph.library.search(term)
                AppLog.d(TAG, "search \"$term\": ${r.tracks.size} tracks, ${r.albums.size} albums, ${r.artists.size} artists, ${r.genres.size} genres, ${r.folders.size} folders")
                local.update { it.copy(loading = false, result = r, offline = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val d = graph.downloads.state.value
                val downloaded = d.records.map { it.track }.filter { it.id !in d.missing }
                AppLog.w(TAG, "search: $e; searching ${downloaded.size} downloaded tracks")
                if (downloaded.isEmpty()) {
                    local.update { it.copy(loading = false, result = null, offline = false, error = e.message ?: e.toString()) }
                } else {
                    local.update { it.copy(loading = false, result = OfflineSearch.search(downloaded, term), offline = true, error = null) }
                }
            }
        }
    }

    fun play(index: Int) = uiState.value.shown?.tracks?.let { graph.playback.play(it, index) }

    companion object {
        private const val TAG = "SearchVM"
        const val DEBOUNCE_MS = 400L

        /** Pasted text can hold line breaks, which a one-line field can't show. */
        fun singleLine(text: String): String = text.replace(Regex("[\\r\\n]+"), " ")
    }
}

/**
 * Search with scope chips (All, Tracks, Albums, Artists, Genres, Folders), same as MusicPlayer. Kind headings
 * only for All (with one scope the selected chip is the heading). The single action is Paste while the field
 * is empty and Clear once it has text.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(viewModel: SearchViewModel, graph: AppGraph, nav: LibraryNav, onBack: () -> Unit, beforeBackgroundWork: () -> Unit) {
    val s by viewModel.uiState.collectAsStateWithLifecycle()
    // The field keeps its cursor with the text, so that Paste can put the cursor at the end
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(s.query)) }
    fun setText(text: String) {
        field = TextFieldValue(text, TextRange(text.length))
        viewModel.setQuery(text)
    }
    val focus = remember { FocusRequester() }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { focus.requestFocus() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    TextField(
                        value = field,
                        onValueChange = { v ->
                            val text = SearchViewModel.singleLine(v.text)
                            if (text == v.text) {
                                field = v
                                viewModel.setQuery(text)
                            } else {
                                setText(text)
                            }
                        },
                        placeholder = { Text("Search") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                },
                navigationIcon = { TooltipIconButton(Res.drawable.ic_arrow_back, "Back", onBack) },
                actions = {
                    if (field.text.isEmpty()) {
                        TooltipIconButton(Res.drawable.ic_content_paste, "Paste", {
                            scope.launch { clipboard.readPlainText()?.let { setText(SearchViewModel.singleLine(it)) } }
                        })
                    } else {
                        TooltipIconButton(Res.drawable.ic_close, "Clear", { setText("") })
                    }
                },
            )
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            // 6 choices: chips that scroll sideways when they don't fit
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SearchScope.entries.forEach { option ->
                    FilterChip(selected = s.scope == option, onClick = { viewModel.setScope(option) }, label = { Text(option.label) })
                }
            }
            if (s.loading) LoadingBox()
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
            if (s.offline) {
                Text(
                    "Can't reach the server. Showing downloaded tracks only.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            val r = s.shown ?: return@Column
            if (r.isEmpty) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No results", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                return@Column
            }
            val headers = s.scope == SearchScope.ALL
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (r.tracks.isNotEmpty()) {
                    if (headers) item(key = "h-tracks") { Header("Tracks") }
                    itemsIndexed(r.tracks, key = { _, t -> "tr-" + t.id }) { i, t ->
                        TrackRow(t, graph.artworkUrl(t.imageItemId, t.imageTag), t.id == s.currentTrackId, t.id in s.downloads.downloadedIds,
                            { beforeBackgroundWork(); viewModel.play(i) }, trackMenu(graph, t, s.downloads, nav, beforeBackgroundWork))
                    }
                }
                if (r.albums.isNotEmpty()) {
                    if (headers) item(key = "h-albums") { Header("Albums") }
                    items(r.albums, key = { "al-" + it.id }) { a ->
                        EntityRow(a.name.ifEmpty { "Unknown album" }, a.artist.ifEmpty { "Unknown artist" }, { nav.openAlbum(a.id, a.name) },
                            graph.artworkUrl(a.id, a.imageTag), Res.drawable.ic_album)
                    }
                }
                if (r.artists.isNotEmpty()) {
                    if (headers) item(key = "h-artists") { Header("Artists") }
                    items(r.artists, key = { "ar-" + it.id }) { a ->
                        EntityRow(a.name.ifEmpty { "Unknown artist" }, null, { nav.openArtist(a.id, a.name) },
                            graph.artworkUrl(a.id, a.imageTag), Res.drawable.ic_person)
                    }
                }
                if (r.genres.isNotEmpty()) {
                    if (headers) item(key = "h-genres") { Header("Genres") }
                    items(r.genres, key = { "ge-" + it.id }) { g ->
                        EntityRow(g.name, null, { nav.openGenre(g.id, g.name) }, placeholder = Res.drawable.ic_category)
                    }
                }
                if (r.folders.isNotEmpty()) {
                    if (headers) item(key = "h-folders") { Header("Folders") }
                    items(r.folders, key = { "fo-" + it.id }) { f ->
                        EntityRow(f.name, f.trackCount?.let(::trackCountText), { nav.openFolder(f.id, f.name) }, placeholder = Res.drawable.ic_folder)
                    }
                }
            }
        }
    }
}

/** "1 track" / "N tracks". */
fun trackCountText(n: Int): String = if (n == 1) "1 track" else "$n tracks"

@Composable
private fun Header(text: String) =
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
