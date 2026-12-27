package com.example.jellytune.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.jellytune.AppGraph
import com.example.jellytune.data.Album
import com.example.jellytune.data.FolderEntry
import com.example.jellytune.data.OfflineSearch
import com.example.jellytune.data.Track
import com.example.jellytune.download.DownloadState
import com.example.jellytune.log.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DetailKind { ALBUM, ARTIST, GENRE, FOLDER }

data class DetailContent(
    val loading: Boolean = true,
    val error: String? = null,
    /** true when the server couldn't be reached and the list comes from the downloaded tracks. */
    val offline: Boolean = false,
    val albums: List<Album> = emptyList(),
    val folders: List<FolderEntry> = emptyList(),
    val tracks: List<Track> = emptyList(),
)

data class DetailUiState(
    val content: DetailContent = DetailContent(),
    val downloads: DownloadState = DownloadState(),
    val currentTrackId: String? = null,
)

/** An album, artist (its albums and tracks), genre or server folder. */
class DetailViewModel(private val graph: AppGraph, val kind: DetailKind, val id: String, val name: String) : ViewModel() {
    private val content = MutableStateFlow(DetailContent())

    val uiState: StateFlow<DetailUiState> = combine(
        content, graph.downloads.state, graph.playback.state.map { it.current?.track?.id }.distinctUntilChanged(),
    ) { c, d, cur -> DetailUiState(c, d, cur) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DetailUiState())

    init {
        load()
    }

    fun load() {
        content.update { it.copy(loading = true, error = null) }
        if (kind == DetailKind.GENRE && id.startsWith(OfflineSearch.GENRE_ID_PREFIX)) {
            // A genre from the offline search: it has no server ID, so only the downloaded tracks are listed
            content.value = DetailContent(loading = false, offline = true, tracks = offlineTracks())
            return
        }
        viewModelScope.launch {
            val lib = graph.library
            try {
                val c = when (kind) {
                    DetailKind.ALBUM -> DetailContent(loading = false, tracks = lib.albumTracks(id))
                    DetailKind.ARTIST -> DetailContent(loading = false, albums = lib.artistAlbums(id), tracks = lib.artistTracks(id))
                    DetailKind.GENRE -> DetailContent(loading = false, tracks = lib.genreTracks(id))
                    DetailKind.FOLDER -> lib.folder(id).let { e ->
                        DetailContent(loading = false, folders = e.filter { it.isFolder }, tracks = e.mapNotNull { it.track })
                    }
                }
                AppLog.d(TAG, "$kind $name: ${c.albums.size} albums, ${c.folders.size} folders, ${c.tracks.size} tracks")
                // LazyColumn keys must be unique: an item listed twice by the server would crash the screen
                content.value = c.copy(
                    albums = c.albums.distinctBy { it.id },
                    folders = c.folders.distinctBy { it.id },
                    tracks = c.tracks.distinctBy { it.id },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.w(TAG, "$kind $id: $e")
                val offline = offlineTracks()
                content.value = DetailContent(loading = false, error = e.message ?: e.toString(), offline = offline.isNotEmpty(), tracks = offline)
            }
        }
    }

    /** The downloaded tracks that belong here (used when the server can't be reached). */
    private fun offlineTracks(): List<Track> {
        val d = graph.downloads.state.value
        return d.records.map { it.track }.filter { t ->
            t.id !in d.missing && when (kind) {
                DetailKind.ALBUM -> t.albumId == id
                DetailKind.ARTIST -> id in t.artistIds
                DetailKind.GENRE -> t.genres.any { it.equals(name, ignoreCase = true) }
                DetailKind.FOLDER -> false
            }
        }.sortedWith(compareBy({ it.discNumber ?: 0 }, { it.indexNumber ?: 0 }, { it.title }))
    }

    fun play(index: Int, shuffle: Boolean = false) = graph.playback.play(content.value.tracks, index, shuffle)

    fun downloadAll() {
        AppLog.i(TAG, "download all of $kind $name")
        graph.downloads.enqueue(content.value.tracks)
    }

    private companion object {
        const val TAG = "DetailVM"
    }
}
