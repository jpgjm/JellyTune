package com.example.jellytune.playback

import com.example.jellytune.log.AppLog
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import platform.AVFAudio.*
import platform.AVFoundation.*
import platform.CoreMedia.*
import platform.Foundation.*
import platform.MediaPlayer.*

/**
 * [AudioPlayer] on AVPlayer (one item at a time; the next one is loaded when an item ends). The audio
 * session category is Playback, so it keeps playing in the background (UIBackgroundModes audio) and with
 * the silent switch on. The lock screen and Control Center show MPNowPlayingInfoCenter and send the remote
 * commands (play, pause, next, previous, seek). AVPlayer plays MP3, AAC / ALAC (m4a), FLAC and WAV;
 * Ogg / Opus files can't be played from a download (streams are transcoded by the server).
 */
@OptIn(ExperimentalForeignApi::class)
class IosAudioPlayer : AudioPlayer {
    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state
    private val player = AVPlayer()
    private var loadedIndex = -1
    /** Shuffle / repeat order (AVPlayer plays one item; the queue is ours). */
    private val order = QueueOrder()

    init {
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayback, null)
        session.setActive(true, null)
        player.addPeriodicTimeObserverForInterval(CMTimeMake(1, 2), null) { time ->
            val pos = (CMTimeGetSeconds(time) * 1000).toLong().coerceAtLeast(0L)
            val dur = player.currentItem?.duration?.let { d -> CMTimeGetSeconds(d) }?.takeIf { !it.isNaN() && it > 0 }?.let { (it * 1000).toLong() }
            val status = player.timeControlStatus
            _state.update {
                it.copy(
                    positionMs = pos,
                    durationMs = dur ?: it.durationMs,
                    isPlaying = status == AVPlayerTimeControlStatusPlaying || status == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate,
                    isBuffering = status == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate,
                    error = if (player.currentItem?.status == AVPlayerItemStatusFailed) "Playback error" else it.error,
                )
            }
            updateNowPlaying()
        }
        NSNotificationCenter.defaultCenter.addObserverForName(AVPlayerItemDidPlayToEndTimeNotification, null, NSOperationQueue.mainQueue) { _ ->
            val s = _state.value
            val next = order.next(s.index, s.repeat, userAction = false)
            if (next != null) load(next, play = true) else _state.update { it.copy(isPlaying = false) }
        }
        val c = MPRemoteCommandCenter.sharedCommandCenter()
        c.playCommand.addTargetWithHandler { play(); MPRemoteCommandHandlerStatusSuccess }
        c.pauseCommand.addTargetWithHandler { pause(); MPRemoteCommandHandlerStatusSuccess }
        c.togglePlayPauseCommand.addTargetWithHandler { if (_state.value.isPlaying) pause() else play(); MPRemoteCommandHandlerStatusSuccess }
        c.nextTrackCommand.addTargetWithHandler { next(); MPRemoteCommandHandlerStatusSuccess }
        c.previousTrackCommand.addTargetWithHandler { previous(); MPRemoteCommandHandlerStatusSuccess }
        c.changePlaybackPositionCommand.addTargetWithHandler { e ->
            (e as? MPChangePlaybackPositionCommandEvent)?.let { seekTo((it.positionTime * 1000).toLong()) }
            MPRemoteCommandHandlerStatusSuccess
        }
    }

    private fun urlOf(item: PlayItem): NSURL? =
        if (item.isLocal) NSURL.fileURLWithPath(item.uri) else NSURL.URLWithString(item.uri)

    private fun load(index: Int, play: Boolean) {
        val item = _state.value.queue.getOrNull(index) ?: return
        val url = urlOf(item) ?: run {
            AppLog.e(TAG, "bad URL for ${item.track.title}")
            return
        }
        loadedIndex = index
        _state.update { it.copy(index = index, positionMs = 0L, durationMs = item.track.durationMs, error = null) }
        AppLog.d(TAG, "load $index ${item.track.title} local=${item.isLocal}")
        player.replaceCurrentItemWithPlayerItem(AVPlayerItem(uRL = url))
        if (play) player.play()
        updateNowPlaying()
    }

    private fun updateNowPlaying() {
        val s = _state.value
        val t = s.current?.track ?: run {
            MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null
            return
        }
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = mapOf<Any?, Any?>(
            MPMediaItemPropertyTitle to t.title,
            MPMediaItemPropertyArtist to t.artistText,
            MPMediaItemPropertyAlbumTitle to t.album,
            MPMediaItemPropertyPlaybackDuration to (s.durationMs / 1000.0),
            MPNowPlayingInfoPropertyElapsedPlaybackTime to (s.positionMs / 1000.0),
            MPNowPlayingInfoPropertyPlaybackRate to (if (s.isPlaying) 1.0 else 0.0),
        )
    }

    override fun setQueue(items: List<PlayItem>, startIndex: Int) {
        _state.update { PlayerState(queue = items, index = startIndex, shuffle = it.shuffle, repeat = it.repeat) }
        order.reset(items.size, startIndex, _state.value.shuffle)
        load(startIndex, play = false)
    }

    override fun setQueueShuffled(items: List<PlayItem>) {
        if (items.isEmpty()) return
        val start = order.shuffleAll(items.size)
        _state.update { PlayerState(queue = items, index = start, shuffle = true, repeat = it.repeat) }
        load(start, play = false)
    }

    override fun play() {
        val s = _state.value
        if (s.current == null) return
        if (loadedIndex != s.index) load(s.index, play = true) else player.play()
        _state.update { it.copy(isPlaying = true) }
    }

    override fun pause() {
        player.pause()
        _state.update { it.copy(isPlaying = false) }
        updateNowPlaying()
    }

    override fun seekTo(positionMs: Long) {
        player.seekToTime(CMTimeMakeWithSeconds(positionMs / 1000.0, 600))
        _state.update { it.copy(positionMs = positionMs) }
    }

    override fun next() {
        val s = _state.value
        order.next(s.index, s.repeat, userAction = true)?.let { load(it, play = true) }
    }

    /** Like ExoPlayer's seekToPrevious: past 3 s (or with nothing before) it restarts the track. */
    override fun previous() {
        val s = _state.value
        val prev = order.previous(s.index, s.repeat)
        if (s.positionMs > 3_000 || prev == null) seekTo(0) else load(prev, play = true)
    }

    override fun skipTo(index: Int) = load(index, play = true)

    override fun setShuffle(enabled: Boolean) {
        val s = _state.value
        order.reset(s.queue.size, s.index, enabled)
        _state.update { it.copy(shuffle = enabled) }
    }

    override fun setRepeat(mode: RepeatMode) = _state.update { it.copy(repeat = mode) }

    override fun insert(index: Int, items: List<PlayItem>) = applyEdit(QueueEdits.insert(_state.value, loadedIndex, order, index, items))

    override fun remove(index: Int) = applyEdit(QueueEdits.remove(_state.value, loadedIndex, order, index))

    override fun move(from: Int, to: Int) = applyEdit(QueueEdits.move(_state.value, loadedIndex, from, to))

    private fun applyEdit(e: QueueEdit) {
        _state.value = e.state
        loadedIndex = e.loadedIndex
        AppLog.d(TAG, "queue ${e.state.queue.size} index=${e.state.index} load=${e.load}")
        val target = e.load
        when {
            target != null -> load(target, play = e.play)
            e.state.queue.isEmpty() -> stopPlayback()
        }
    }

    private fun stopPlayback() {
        player.pause()
        player.replaceCurrentItemWithPlayerItem(null)
        updateNowPlaying()
    }

    private companion object {
        const val TAG = "IosPlayer"
    }
}
