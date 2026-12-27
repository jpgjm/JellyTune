package com.example.jellytune.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.jellytune.AppGraph
import com.example.jellytune.data.Track
import com.example.jellytune.download.TrackDownloadStatus
import com.example.jellytune.log.AppLog
import com.example.jellytune.playback.LyricsState
import com.example.jellytune.playback.DisabledItem
import com.example.jellytune.playback.PlayerState
import com.example.jellytune.playback.QueueRow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class PlayerUiState(
    val player: PlayerState = PlayerState(),
    val lyrics: LyricsState = LyricsState(),
    /** Disabled queue entries (queue screen). */
    val disabled: List<DisabledItem> = emptyList(),
    /** The download button of Now Playing, for the current track. */
    val download: TrackDownloadStatus = TrackDownloadStatus.Unavailable,
)

/** The mini player, Now Playing and the queue. */
class PlayerViewModel(private val graph: AppGraph) : ViewModel() {
    private val playback = graph.playback

    val uiState: StateFlow<PlayerUiState> = combine(
        playback.state, playback.lyrics, playback.disabled, graph.downloads.state, graph.settings.session,
    ) { p, l, d, downloads, session ->
        PlayerUiState(p, l, d, TrackDownloadStatus.of(p.current?.track, downloads, session != null))
    }.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000),
        PlayerUiState(playback.state.value, playback.lyrics.value, playback.disabled.value),
    )

    /** The download button: download, cancel or try again, depending on [PlayerUiState.download]. */
    fun onDownloadButton() {
        val track = uiState.value.player.current?.track ?: return
        val status = uiState.value.download
        AppLog.d(TAG, "download button: $status for ${track.id}")
        when (status) {
            TrackDownloadStatus.NotDownloaded -> graph.downloads.enqueue(listOf(track))
            is TrackDownloadStatus.InProgress -> graph.downloads.cancel(track.id)
            is TrackDownloadStatus.Failed, TrackDownloadStatus.FileMissing -> graph.downloads.retry(track.id)
            TrackDownloadStatus.Downloaded, TrackDownloadStatus.Unavailable -> Unit
        }
    }

    fun togglePlay() = playback.togglePlay()
    fun next() = playback.player.next()
    fun previous() = playback.player.previous()
    fun seekTo(ms: Long) = playback.player.seekTo(ms)
    fun toggleShuffle() = playback.toggleShuffle()
    fun cycleRepeat() = playback.cycleRepeat()

    fun jumpTo(index: Int) = playback.jumpTo(index)
    fun disable(index: Int) = playback.disable(index)
    fun enable(id: Long) = playback.enable(id)
    fun move(rows: List<QueueRow>, from: Int, to: Int) = playback.move(rows, from, to)

    fun play(tracks: List<Track>, index: Int, shuffle: Boolean = false) = playback.play(tracks, index, shuffle)

    private companion object {
        const val TAG = "PlayerVM"
    }
}
