package com.example.jellytune.app

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.jellytune.log.AppLog
import com.example.jellytune.playback.AudioPlayer
import com.example.jellytune.playback.PlayItem
import com.example.jellytune.playback.PlayerState
import com.example.jellytune.playback.RepeatMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * [AudioPlayer] through a Media3 MediaController connected to [PlaybackService]. Commands sent before the
 * controller is connected wait and run in order. Call from the main thread.
 */
class Media3AudioPlayer(context: Context) : AudioPlayer {
    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state

    private val main = Handler(Looper.getMainLooper())
    private var controller: MediaController? = null
    private val pending = ArrayList<(MediaController) -> Unit>()
    private var queue: List<PlayItem> = emptyList()

    private val tick = object : Runnable {
        override fun run() {
            controller?.let { publish(it) }
            if (controller?.isPlaying == true) main.postDelayed(this, 500)
        }
    }

    init {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.onFailure { AppLog.e(TAG, "MediaController: $it") }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    publish(c)
                    if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && c.isPlaying) {
                        main.removeCallbacks(tick)
                        main.post(tick)
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    AppLog.e(TAG, "onPlayerError ${error.errorCodeName}: ${error.message}")
                    _state.value = _state.value.copy(error = "Playback error: ${error.errorCodeName}")
                }
            })
            AppLog.d(TAG, "MediaController connected, pending=${pending.size}")
            pending.forEach { it(c) }
            pending.clear()
            publish(c)
        }, { main.post(it) })
    }

    private fun run(block: (MediaController) -> Unit) {
        val c = controller
        if (c != null) block(c) else pending += block
    }

    private fun publish(c: MediaController) {
        // Queue edits from other controllers (the notification) can't change the list; the index follows the player
        val index = if (queue.isEmpty()) -1 else c.currentMediaItemIndex.coerceIn(0, queue.lastIndex)
        _state.value = PlayerState(
            queue = queue,
            index = index,
            isPlaying = c.isPlaying,
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            positionMs = c.currentPosition.coerceAtLeast(0L),
            durationMs = c.duration.takeIf { it > 0 } ?: 0L,
            error = if (c.playerError == null) null else _state.value.error,
            shuffle = c.shuffleModeEnabled,
            repeat = when (c.repeatMode) {
                Player.REPEAT_MODE_ONE -> RepeatMode.ONE
                Player.REPEAT_MODE_ALL -> RepeatMode.ALL
                else -> RepeatMode.OFF
            },
        )
    }

    override fun setQueue(items: List<PlayItem>, startIndex: Int) {
        queue = items
        val media = mediaItems(items)
        AppLog.d(TAG, "setMediaItems ${media.size} start=$startIndex")
        run {
            it.setMediaItems(media, startIndex, 0L)
            it.prepare()
        }
    }

    /** Shuffle mode first, then resetPosition = true starts from the first item of ExoPlayer's shuffled order. */
    override fun setQueueShuffled(items: List<PlayItem>) {
        queue = items
        val media = mediaItems(items)
        AppLog.d(TAG, "setMediaItems ${media.size} shuffled")
        _state.value = _state.value.copy(shuffle = true)
        run {
            it.shuffleModeEnabled = true
            it.setMediaItems(media, true)
            it.prepare()
        }
    }

    /*
     * Queue edits: our copy of the list ([queue]) changes first, then the controller (which applies the change to
     * its own state at once, so publish() right after sees the new current index). ExoPlayer keeps the current
     * entry playing; removing it moves on to the next one.
     */
    override fun insert(index: Int, items: List<PlayItem>) {
        val at = index.coerceIn(0, queue.size)
        queue = queue.toMutableList().apply { addAll(at, items) }
        AppLog.d(TAG, "addMediaItems at $at: ${items.size}")
        run {
            it.addMediaItems(at, mediaItems(items))
            if (it.playbackState == Player.STATE_IDLE) it.prepare()
            publish(it)
        }
    }

    override fun remove(index: Int) {
        if (index !in queue.indices) return
        queue = queue.toMutableList().apply { removeAt(index) }
        AppLog.d(TAG, "removeMediaItem $index")
        run {
            it.removeMediaItem(index)
            publish(it)
        }
    }

    override fun move(from: Int, to: Int) {
        if (from !in queue.indices || to !in queue.indices || from == to) return
        queue = queue.toMutableList().apply { add(to, removeAt(from)) }
        AppLog.d(TAG, "moveMediaItem $from -> $to")
        run {
            it.moveMediaItem(from, to)
            publish(it)
        }
    }

    private fun mediaItems(items: List<PlayItem>): List<MediaItem> = items.map { item ->
            MediaItem.Builder()
                .setMediaId(item.track.id)
                .setUri(item.uri.toUri())
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(item.track.title)
                        .setArtist(item.track.artistText)
                        .setAlbumTitle(item.track.album)
                        .setAlbumArtist(item.track.albumArtist)
                        .setArtworkUri(item.artworkUrl?.toUri())
                        .build(),
                )
                .build()
        }

    override fun play() = run { it.play() }
    override fun pause() = run { it.pause() }
    override fun seekTo(positionMs: Long) = run { it.seekTo(positionMs) }
    override fun next() = run { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }
    override fun previous() = run { it.seekToPrevious() }
    override fun skipTo(index: Int) = run {
        it.seekToDefaultPosition(index)
        it.play()
    }

    /** ExoPlayer's shuffle (DefaultShuffleOrder) and repeat modes; the notification buttons change the same modes. */
    override fun setShuffle(enabled: Boolean) {
        // In the state at once: before the controller connects the call waits in [pending]
        _state.value = _state.value.copy(shuffle = enabled)
        run { it.shuffleModeEnabled = enabled }
    }

    override fun setRepeat(mode: RepeatMode) {
        _state.value = _state.value.copy(repeat = mode)
        run { c -> c.repeatMode = repeatModeOf(mode) }
    }

    private fun repeatModeOf(mode: RepeatMode): Int =
        when (mode) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }

    private companion object {
        const val TAG = "Media3Player"
    }
}
