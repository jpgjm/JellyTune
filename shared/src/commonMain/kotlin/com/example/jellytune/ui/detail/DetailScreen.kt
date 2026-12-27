package com.example.jellytune.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.jellytune.AppGraph
import com.example.jellytune.resources.Res
import com.example.jellytune.resources.ic_album
import com.example.jellytune.resources.ic_arrow_back
import com.example.jellytune.resources.ic_cloud_off
import com.example.jellytune.resources.ic_download
import com.example.jellytune.resources.ic_folder
import com.example.jellytune.resources.ic_play_arrow
import com.example.jellytune.resources.ic_shuffle
import com.example.jellytune.ui.LibraryNav
import com.example.jellytune.ui.artworkUrl
import com.example.jellytune.ui.components.Artwork
import com.example.jellytune.ui.components.EmptyState
import com.example.jellytune.ui.components.EntityRow
import com.example.jellytune.ui.components.LoadingBox
import com.example.jellytune.ui.components.MarqueeText
import com.example.jellytune.ui.components.TooltipIconButton
import com.example.jellytune.ui.components.TrackRow
import com.example.jellytune.ui.trackMenu
import org.jetbrains.compose.resources.vectorResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    viewModel: DetailViewModel,
    graph: AppGraph,
    nav: LibraryNav,
    onBack: () -> Unit,
    beforeBackgroundWork: () -> Unit,
) {
    val s by viewModel.uiState.collectAsStateWithLifecycle()
    val c = s.content
    Scaffold(
        topBar = {
            TopAppBar(
                title = { MarqueeText(viewModel.name.ifEmpty { "Unknown" }, style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { TooltipIconButton(Res.drawable.ic_arrow_back, "Back", onBack) },
                actions = {
                    if (c.tracks.isNotEmpty() && !c.offline && graph.settings.session.value != null) {
                        TooltipIconButton(Res.drawable.ic_download, "Download all", onClick = { beforeBackgroundWork(); viewModel.downloadAll() })
                    }
                },
            )
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            when {
                c.loading -> LoadingBox()
                c.error != null && c.tracks.isEmpty() -> EmptyState(Res.drawable.ic_cloud_off, "Can't load from the server", c.error, "Retry", viewModel::load)
                c.tracks.isEmpty() && c.albums.isEmpty() && c.folders.isEmpty() -> EmptyState(Res.drawable.ic_folder, "Nothing here")
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (viewModel.kind == DetailKind.ALBUM) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Artwork(graph.artworkUrl(viewModel.id, null), Modifier.size(120.dp), placeholder = Res.drawable.ic_album)
                                    Column(Modifier.padding(start = 16.dp)) {
                                        val first = c.tracks.firstOrNull()
                                        Text(first?.albumArtist?.ifEmpty { null } ?: "Unknown artist", style = MaterialTheme.typography.titleMedium)
                                        first?.year?.let { Text("$it", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                        Text("${c.tracks.size} tracks", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            if (c.offline) {
                                Text(
                                    "Offline: showing downloaded tracks only.",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            if (c.tracks.isNotEmpty()) {
                                // Same as MusicPlayer: two equal halves; Play is the primary action, Shuffle one step weaker
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(onClick = { beforeBackgroundWork(); viewModel.play(0) }, modifier = Modifier.weight(1f)) {
                                        Icon(vectorResource(Res.drawable.ic_play_arrow), null, Modifier.size(20.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Play", maxLines = 1)
                                    }
                                    FilledTonalButton(onClick = { beforeBackgroundWork(); viewModel.play(0, shuffle = true) }, modifier = Modifier.weight(1f)) {
                                        Icon(vectorResource(Res.drawable.ic_shuffle), null, Modifier.size(20.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Shuffle", maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                    if (c.albums.isNotEmpty()) {
                        item { Text("Albums", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                        items(c.albums, key = { "a-" + it.id }) { a ->
                            EntityRow(a.name.ifEmpty { "Unknown album" }, a.year?.toString(), { nav.openAlbum(a.id, a.name) },
                                graph.artworkUrl(a.id, a.imageTag), Res.drawable.ic_album)
                        }
                        item { Text("Tracks", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                    }
                    items(c.folders, key = { "f-" + it.id }) { f ->
                        EntityRow(f.name, null, { nav.openFolder(f.id, f.name) }, placeholder = Res.drawable.ic_folder)
                    }
                    itemsIndexed(c.tracks, key = { _, t -> "t-" + t.id }) { i, t ->
                        TrackRow(
                            t, graph.artworkUrl(t.imageItemId, t.imageTag), t.id == s.currentTrackId,
                            t.id in s.downloads.downloadedIds, { beforeBackgroundWork(); viewModel.play(i) },
                            trackMenu(graph, t, s.downloads, nav, beforeBackgroundWork),
                            trackNumber = if (viewModel.kind == DetailKind.ALBUM) (t.indexNumber ?: 0) else null,
                        )
                    }
                }
            }
        }
    }
}
