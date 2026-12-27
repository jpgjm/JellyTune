package com.example.jellytune.playback

import com.example.jellytune.data.Track
import kotlinx.coroutines.flow.StateFlow

/** One entry of the play queue: the track, what the player opens, and the artwork for the system controls. */
data class PlayItem(
    val track: Track,
    /** A downloaded file (content URI / path) or the server's stream URL. */
    val uri: String,
    val artworkUrl: String?,
    val isLocal: Boolean,
)

data class PlayerState(
    val queue: List<PlayItem> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String? = null,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
) {
    val current: PlayItem? get() = queue.getOrNull(index)
}

/**
 * The platform player. Android: Media3 ExoPlayer in a MediaSessionService (notification and lock screen
 * controls). iOS: AVQueuePlayer with the Now Playing info and remote commands. Windows: libVLC (vlcj).
 * Implementations update [state] (the position about twice a second while playing).
 */
interface AudioPlayer {
    val state: StateFlow<PlayerState>
    fun setQueue(items: List<PlayItem>, startIndex: Int)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun next()
    fun previous()
    fun skipTo(index: Int)

    /**
     * Shuffle play (the shuffle buttons): turns shuffle on and starts from the first track of the new
     * shuffled order, like MusicPlayer's playShuffled.
     */
    fun setQueueShuffled(items: List<PlayItem>)

    /**
     * Shuffle on / off. Only the play order changes; the queue list stays in its order. Like [setRepeat], the
     * new mode is in [state] when this returns (also before the player is ready).
     */
    fun setShuffle(enabled: Boolean)

    fun setRepeat(mode: RepeatMode)

    /**
     * Inserts [items] at queue index [index] (Play next, Add to queue, undoing a disable). The current entry
     * keeps playing. Like the other queue edits, the new queue is in [state] when this returns.
     */
    fun insert(index: Int, items: List<PlayItem>)

    /** Removes the entry at [index] (disable). When it is the current one, playback moves to the next entry. */
    fun remove(index: Int)

    /** Moves the entry at [from] to [to] (queue screen drag) without interrupting playback. */
    fun move(from: Int, to: Int)
}

/** Where index [i] of a queue goes when the entry at [from] is moved to [to]. */
fun movedIndex(i: Int, from: Int, to: Int): Int = when {
    i == from -> to
    from < i && to >= i -> i - 1
    from > i && to <= i -> i + 1
    else -> i
}
