package com.example.jellytune.playback

import kotlin.random.Random

/** Repeat: off → all → one → off (the order of the Now Playing button, same as MusicPlayer). */
enum class RepeatMode {
    OFF, ALL, ONE;

    fun next(): RepeatMode = when (this) {
        OFF -> ALL
        ALL -> ONE
        ONE -> OFF
    }
}

/**
 * Play order for players without their own shuffle (Windows libVLC, iOS AVPlayer). Android uses ExoPlayer's
 * shuffle and repeat modes instead. Shuffle puts the current entry first and the rest in random order, so
 * every track is played once before the order repeats.
 */
class QueueOrder(private val random: Random = Random.Default) {
    /** Queue indexes in play order. */
    var order: List<Int> = emptyList()
        private set
    private var shuffled = false

    fun reset(size: Int, current: Int, shuffle: Boolean) {
        val all = (0 until size).toList()
        shuffled = shuffle
        order = if (!shuffle || size <= 1 || current !in all) all else listOf(current) + (all - current).shuffled(random)
    }

    /** A new shuffled order; returns its first index (the track shuffle play starts with). */
    fun shuffleAll(size: Int): Int {
        shuffled = true
        order = (0 until size).shuffled(random)
        return order.firstOrNull() ?: 0
    }

    /**
     * [count] entries were inserted at queue index [index]. Shuffled, each new entry goes to a random place in
     * the play order, like ExoPlayer's DefaultShuffleOrder.cloneAndInsert (media3-exoplayer 1.11.2), so
     * "Play next" with shuffle on behaves the same on every platform.
     */
    fun insert(index: Int, count: Int) {
        if (count <= 0) return
        val shifted = order.map { if (it >= index) it + count else it }
        if (!shuffled) {
            order = (0 until shifted.size + count).toList()
            return
        }
        val result = shifted.toMutableList()
        for (value in index until index + count) result.add(random.nextInt(result.size + 1), value)
        order = result
    }

    /** The entry at queue index [index] was removed: it leaves the play order, later indexes move down. */
    fun remove(index: Int) {
        order = order.filter { it != index }.map { if (it > index) it - 1 else it }
    }

    // A move keeps the play order of indexes as it is (ExoPlayer: ShuffleOrder.cloneAndMove returns the same order)

    /**
     * Index after [current] when a track ends ([userAction] false) or Next is pressed; null at the end.
     * Repeat one repeats only at the end of a track: Next and Previous treat it as repeat off, like
     * ExoPlayer (media3-common 1.11.2 BasePlayer.getRepeatModeForNavigation).
     */
    fun next(current: Int, repeat: RepeatMode, userAction: Boolean): Int? {
        if (order.isEmpty()) return null
        if (repeat == RepeatMode.ONE && !userAction) return current
        val pos = order.indexOf(current)
        return when {
            pos < 0 -> order.first()
            pos < order.lastIndex -> order[pos + 1]
            repeat == RepeatMode.ALL -> order.first()
            else -> null
        }
    }

    /** Index before [current] for Previous; null at the start (wraps only with repeat all). */
    fun previous(current: Int, repeat: RepeatMode): Int? {
        if (order.isEmpty()) return null
        val pos = order.indexOf(current)
        return when {
            pos > 0 -> order[pos - 1]
            repeat == RepeatMode.ALL -> order.last()
            else -> null
        }
    }
}
