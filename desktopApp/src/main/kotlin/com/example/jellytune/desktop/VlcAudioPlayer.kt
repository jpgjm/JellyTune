package com.example.jellytune.desktop

import com.example.jellytune.log.AppLog
import com.example.jellytune.playback.AudioPlayer
import com.example.jellytune.playback.PlayItem
import com.example.jellytune.playback.PlayerState
import com.example.jellytune.playback.QueueEdit
import com.example.jellytune.playback.QueueEdits
import com.example.jellytune.playback.QueueOrder
import com.example.jellytune.playback.RepeatMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.component.AudioPlayerComponent

/**
 * [AudioPlayer] on libVLC (vlcj AudioPlayerComponent). libVLC plays every format the server stores and
 * local files. VLC 3 (64-bit) must be installed; vlcj's NativeDiscovery finds it in the usual folders.
 * Events arrive on a libVLC thread, so libVLC is called back through MediaPlayer.submit.
 */
class VlcAudioPlayer : AudioPlayer {
    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state

    private val component = AudioPlayerComponent()
    private val mp: MediaPlayer = component.mediaPlayer()
    private var loadedIndex = -1
    /** Shuffle / repeat order: libVLC's media list player is not used, the queue is ours. */
    private val order = QueueOrder()

    init {
        mp.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) = _state.update { it.copy(isPlaying = true, isBuffering = false, error = null) }
            override fun paused(mediaPlayer: MediaPlayer) = _state.update { it.copy(isPlaying = false) }
            override fun stopped(mediaPlayer: MediaPlayer) = _state.update { it.copy(isPlaying = false) }
            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) = _state.update { it.copy(isBuffering = newCache < 100f) }
            override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) = _state.update { it.copy(positionMs = newTime) }
            override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) = _state.update { it.copy(durationMs = newLength) }
            override fun finished(mediaPlayer: MediaPlayer) {
                mediaPlayer.submit {
                    val s = _state.value
                    val next = order.next(s.index, s.repeat, userAction = false)
                    if (next != null) load(next, play = true)
                    else _state.update { it.copy(isPlaying = false, positionMs = 0L) }
                }
            }
            override fun error(mediaPlayer: MediaPlayer) {
                AppLog.e(TAG, "libVLC error on ${_state.value.current?.uri?.substringBefore("ApiKey")}")
                _state.update { it.copy(isPlaying = false, error = "Playback error") }
            }
        })
        AppLog.i(TAG, "libVLC ${runCatching { component.mediaPlayerFactory().application().version() }.getOrNull()}")
    }

    private fun load(index: Int, play: Boolean) {
        val item = _state.value.queue.getOrNull(index) ?: return
        loadedIndex = index
        _state.update { it.copy(index = index, positionMs = 0L, durationMs = item.track.durationMs, error = null) }
        AppLog.d(TAG, "load $index ${item.track.title} local=${item.isLocal}")
        if (play) mp.media().play(item.uri) else mp.media().prepare(item.uri)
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
        if (loadedIndex != s.index) load(s.index, play = true) else mp.controls().play()
    }

    override fun pause() = mp.controls().setPause(true)
    override fun seekTo(positionMs: Long) {
        mp.controls().setTime(positionMs)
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

    private fun stopPlayback() = mp.controls().stop()

    fun release() = component.release()

    private companion object {
        const val TAG = "VlcPlayer"
    }
}

/** Stand-in when libVLC isn't found: every command reports that VLC is needed. */
class MissingVlcPlayer(reason: String) : AudioPlayer {
    private val message = "VLC media player (64-bit) is needed to play music on Windows. Install it from videolan.org and restart. ($reason)"
    private val _state = MutableStateFlow(PlayerState(error = message))
    override val state: StateFlow<PlayerState> = _state
    override fun setQueue(items: List<PlayItem>, startIndex: Int) = _state.update { PlayerState(items, startIndex, error = message, shuffle = it.shuffle, repeat = it.repeat) }
    override fun play() = Unit
    override fun pause() = Unit
    override fun seekTo(positionMs: Long) = Unit
    override fun next() = Unit
    override fun previous() = Unit
    override fun skipTo(index: Int) = _state.update { it.copy(index = index) }
    override fun setQueueShuffled(items: List<PlayItem>) = setQueue(items, 0)
    override fun insert(index: Int, items: List<PlayItem>) = _state.update { it.copy(queue = it.queue.toMutableList().apply { addAll(index.coerceIn(0, size), items) }) }
    override fun remove(index: Int) = _state.update { s -> s.copy(queue = s.queue.filterIndexed { i, _ -> i != index }) }
    override fun move(from: Int, to: Int) = _state.update { s -> s.copy(queue = s.queue.toMutableList().apply { add(to, removeAt(from)) }) }
    override fun setShuffle(enabled: Boolean) = _state.update { it.copy(shuffle = enabled) }
    override fun setRepeat(mode: RepeatMode) = _state.update { it.copy(repeat = mode) }
}
