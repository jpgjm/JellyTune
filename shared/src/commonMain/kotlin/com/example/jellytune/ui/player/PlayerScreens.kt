package com.example.jellytune.ui.player

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import com.example.jellytune.resources.ic_close
import com.example.jellytune.resources.ic_error_outline
import com.example.jellytune.resources.ic_download_done
import com.example.jellytune.resources.ic_download
import com.example.jellytune.download.TrackDownloadStatus
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.CircularProgressIndicator
import com.example.jellytune.resources.ic_repeat_one
import com.example.jellytune.resources.ic_repeat
import com.example.jellytune.resources.ic_shuffle
import com.example.jellytune.playback.RepeatMode
import com.example.jellytune.playback.PlayerState
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.jellytune.resources.Res
import com.example.jellytune.resources.ic_album
import com.example.jellytune.resources.ic_arrow_back
import com.example.jellytune.resources.ic_expand_more
import com.example.jellytune.resources.ic_image
import com.example.jellytune.resources.ic_lyrics
import com.example.jellytune.resources.ic_pause
import com.example.jellytune.resources.ic_person
import com.example.jellytune.resources.ic_play_arrow
import com.example.jellytune.resources.ic_queue_music
import com.example.jellytune.resources.ic_skip_next
import com.example.jellytune.resources.ic_skip_previous
import com.example.jellytune.ui.components.Artwork
import com.example.jellytune.ui.components.ArtworkFull
import com.example.jellytune.ui.components.LyricsView
import com.example.jellytune.ui.components.MarqueeText
import com.example.jellytune.ui.components.TimeText
import com.example.jellytune.ui.components.TooltipIconButton
import org.jetbrains.compose.resources.vectorResource

/** Small player at the bottom. Tapping opens Now Playing; play / pause and next are within reach. */
@Composable
fun MiniPlayer(viewModel: PlayerViewModel, onOpen: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val p = state.player
    val item = p.current ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.navigationBarsPadding()) {
            LinearProgressIndicator(
                progress = { if (p.durationMs > 0) (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth(),
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(item.artworkUrl, Modifier.size(48.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    MarqueeText(item.track.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.fillMaxWidth())
                    MarqueeText(
                        item.track.artistText.ifEmpty { "Unknown artist" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.width(8.dp))
                FilledTonalIconButton(onClick = viewModel::togglePlay) {
                    Icon(
                        vectorResource(if (p.isPlaying) Res.drawable.ic_pause else Res.drawable.ic_play_arrow),
                        if (p.isPlaying) "Pause" else "Play",
                    )
                }
                IconButton(onClick = viewModel::next) { Icon(vectorResource(Res.drawable.ic_skip_next), "Next") }
            }
        }
    }
}

/**
 * Now Playing: artwork or lyrics at the top (switch in the top bar), then title, artist, album, the seek bar
 * and the controls in the lower half. Landscape: artwork / lyrics on the left, controls on the right.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    viewModel: PlayerViewModel,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenAlbum: (id: String, name: String) -> Unit,
    onOpenArtist: (id: String, name: String) -> Unit,
    beforeBackgroundWork: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val p = state.player
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(p.current == null) { if (p.current == null) onBack() }
    val item = p.current ?: return
    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { TooltipIconButton(Res.drawable.ic_expand_more, "Close", onBack) },
                actions = {
                    // Download, lyrics, queue: what acts on the track first, then what switches the view
                    DownloadButton(state.download) {
                        if (state.download.startsDownload) beforeBackgroundWork()
                        viewModel.onDownloadButton()
                    }
                    TooltipIconButton(
                        if (showLyrics) Res.drawable.ic_image else Res.drawable.ic_lyrics,
                        if (showLyrics) "Show artwork" else "Show lyrics",
                        { showLyrics = !showLyrics },
                    )
                    TooltipIconButton(Res.drawable.ic_queue_music, "Queue", onOpenQueue)
                },
            )
        },
    ) { inner ->
        BoxWithConstraints(Modifier.padding(inner).fillMaxSize()) {
            val visual: @Composable (Modifier) -> Unit = { m ->
                Crossfade(showLyrics, modifier = m, label = "art-lyrics") { lyricsShown ->
                    if (lyricsShown) LyricsView(state.lyrics, p.positionMs, viewModel::seekTo, Modifier.fillMaxSize())
                    else ArtworkFull(item.artworkUrl, Modifier.fillMaxSize())
                }
            }
            val controls: @Composable (Modifier) -> Unit = { m ->
                Column(m) {
                    MarqueeText(item.track.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.fillMaxWidth())
                    ArtistLine(item.track.artists, item.track.artistIds, onOpenArtist)
                    InfoLine(
                        Res.drawable.ic_album,
                        item.track.album.ifEmpty { "Unknown album" },
                        item.track.albumId?.let { id -> { onOpenAlbum(id, item.track.album) } },
                    )
                    Spacer(Modifier.height(4.dp))
                    SeekBar(p.positionMs, if (p.durationMs > 0) p.durationMs else item.track.durationMs, viewModel::seekTo)
                    TransportRow(p, viewModel)
                    if (p.error != null) {
                        Text(p.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (maxWidth > maxHeight) {
                Row(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
                    visual(Modifier.weight(1f).fillMaxHeight())
                    Spacer(Modifier.width(24.dp))
                    controls(Modifier.weight(1f).align(Alignment.CenterVertically))
                }
            } else {
                Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
                    visual(Modifier.weight(1f).fillMaxWidth())
                    Spacer(Modifier.height(16.dp))
                    controls(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

/**
 * The Now Playing download button (same choices as the track menu): download; a progress ring with × while
 * waiting or running (tap cancels); retry after a failure or when the file is gone; a check mark when downloaded
 * (no action: deleting is in the track menu, so a slip can't delete). Hidden when it can't download (signed out).
 */
@Composable
private fun DownloadButton(status: TrackDownloadStatus, onClick: () -> Unit) {
    when (status) {
        TrackDownloadStatus.Unavailable -> Unit
        TrackDownloadStatus.NotDownloaded -> TooltipIconButton(Res.drawable.ic_download, "Download", onClick)
        is TrackDownloadStatus.InProgress -> Box(contentAlignment = Alignment.Center) {
            val f = status.fraction
            if (f != null) CircularProgressIndicator(progress = { f }, modifier = Modifier.size(36.dp), strokeWidth = 3.dp)
            else CircularProgressIndicator(Modifier.size(36.dp), strokeWidth = 3.dp)
            TooltipIconButton(Res.drawable.ic_close, "Cancel download", onClick)
        }
        is TrackDownloadStatus.Failed -> TooltipIconButton(Res.drawable.ic_error_outline, "Download failed. Try again", onClick)
        TrackDownloadStatus.FileMissing -> TooltipIconButton(Res.drawable.ic_error_outline, "File not found. Download again", onClick)
        TrackDownloadStatus.Downloaded -> TooltipIconButton(Res.drawable.ic_download_done, "Downloaded", {})
    }
}

/**
 * Shuffle, previous, play / pause, next, repeat (same as MusicPlayer). Shuffle and repeat get a background
 * (secondaryContainer) only while on, so "colored = active" is clear at a glance.
 */
@Composable
private fun TransportRow(p: PlayerState, viewModel: PlayerViewModel) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconToggleButton(checked = p.shuffle, onCheckedChange = { viewModel.toggleShuffle() }, colors = toggleColors()) {
            Icon(vectorResource(Res.drawable.ic_shuffle), if (p.shuffle) "Shuffle on" else "Shuffle off")
        }
        IconButton(onClick = viewModel::previous, modifier = Modifier.size(56.dp)) {
            Icon(vectorResource(Res.drawable.ic_skip_previous), "Previous", Modifier.size(36.dp))
        }
        FilledIconButton(onClick = viewModel::togglePlay, modifier = Modifier.size(80.dp)) {
            Icon(
                vectorResource(if (p.isPlaying) Res.drawable.ic_pause else Res.drawable.ic_play_arrow),
                if (p.isPlaying) "Pause" else "Play",
                Modifier.size(40.dp),
            )
        }
        IconButton(onClick = viewModel::next, modifier = Modifier.size(56.dp)) {
            Icon(vectorResource(Res.drawable.ic_skip_next), "Next", Modifier.size(36.dp))
        }
        IconToggleButton(checked = p.repeat != RepeatMode.OFF, onCheckedChange = { viewModel.cycleRepeat() }, colors = toggleColors()) {
            Icon(
                vectorResource(if (p.repeat == RepeatMode.ONE) Res.drawable.ic_repeat_one else Res.drawable.ic_repeat),
                when (p.repeat) {
                    RepeatMode.ONE -> "Repeat one"
                    RepeatMode.ALL -> "Repeat all"
                    RepeatMode.OFF -> "Repeat off"
                },
            )
        }
    }
}

/** Toggle colors: off = no background, on = secondaryContainer. */
@Composable
private fun toggleColors() = IconButtonDefaults.iconToggleButtonColors(
    checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
    checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
)

/**
 * Artist row (same as MusicPlayer): with several artists each name is tappable on its own and opens that
 * artist. A name without an ID (offline data that has none) is plain text. Scrolls sideways when too long.
 */
@Composable
private fun ArtistLine(names: List<String>, ids: List<String>, onOpen: (id: String, name: String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(vectorResource(Res.drawable.ic_person), "Artists", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
            val shown = names.ifEmpty { listOf("") }
            shown.forEachIndexed { i, name ->
                val id = ids.getOrNull(i)
                Text(
                    name.ifEmpty { "Unknown artist" },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clip(MaterialTheme.shapes.small)
                        .then(if (id != null && name.isNotEmpty()) Modifier.clickable { onOpen(id, name) } else Modifier)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun InfoLine(icon: org.jetbrains.compose.resources.DrawableResource, text: String, onClick: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(vectorResource(icon), null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        MarqueeText(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}

/** Seek bar (SliderState): follows the position except while dragged; seeks when the finger is lifted. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekBar(positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit) {
    val max = durationMs.coerceAtLeast(1L).toFloat()
    val state = remember(max) { SliderState(0f, 0, 0f..max) }
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(positionMs, max) { if (!held && !state.isDragging) state.value = positionMs.toFloat().coerceIn(0f, max) }
    Column {
        Slider(
            state = state,
            onValueChange = { held = true; state.value = it },
            enabled = durationMs > 0,
            onValueChangeFinished = { onSeek(state.value.toLong()); held = false },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(TimeText.format(state.value.toLong()), style = MaterialTheme.typography.labelMedium)
            Text(TimeText.format(durationMs), style = MaterialTheme.typography.labelMedium)
        }
    }
}
