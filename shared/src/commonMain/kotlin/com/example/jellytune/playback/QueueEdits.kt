package com.example.jellytune.playback

/**
 * A queue edit for players that keep the queue themselves (iOS AVPlayer, Windows libVLC).
 *
 * @property state The new state (queue and current index)
 * @property loadedIndex The new index of the entry the player has loaded (-1 when none)
 * @property load Entry to load because the current one was removed, or null
 * @property play Whether to start [load] playing (it was playing before the edit)
 */
data class QueueEdit(val state: PlayerState, val loadedIndex: Int, val load: Int? = null, val play: Boolean = false)

/**
 * Queue edits as pure functions (unit tested). They follow ExoPlayer's behavior, which Android uses: the
 * current entry keeps playing; removing it moves on to the next entry in play order (or stops at the end).
 * [order] is updated in place.
 */
object QueueEdits {
    fun insert(s: PlayerState, loaded: Int, order: QueueOrder, index: Int, items: List<PlayItem>): QueueEdit {
        val at = index.coerceIn(0, s.queue.size)
        val n = items.size
        order.insert(at, n)
        val queue = s.queue.toMutableList().apply { addAll(at, items) }
        fun shift(i: Int) = if (i >= at && i >= 0) i + n else i
        // The current entry stays current: it moves back when the new entries go before it
        val current = if (s.queue.isEmpty()) 0 else shift(s.index)
        return QueueEdit(s.copy(queue = queue, index = current), if (loaded < 0) loaded else shift(loaded))
    }

    fun remove(s: PlayerState, loaded: Int, order: QueueOrder, index: Int): QueueEdit {
        if (index !in s.queue.indices) return QueueEdit(s, loaded)
        val queue = s.queue.toMutableList().apply { removeAt(index) }
        fun down(i: Int) = if (i > index) i - 1 else i
        if (index != s.index) {
            order.remove(index)
            return QueueEdit(s.copy(queue = queue, index = down(s.index)), if (loaded == index) -1 else down(loaded))
        }
        // The current entry: the next one in play order (Next's rule, so repeat one doesn't keep it)
        val next = order.next(index, s.repeat, userAction = true)?.takeIf { it != index }
        order.remove(index)
        if (queue.isEmpty()) return QueueEdit(s.copy(queue = emptyList(), index = 0, isPlaying = false, positionMs = 0L, durationMs = 0L), -1)
        return if (next != null) {
            val target = down(next)
            QueueEdit(s.copy(queue = queue, index = target, positionMs = 0L), -1, load = target, play = s.isPlaying)
        } else {
            // It was the last one in play order: playback ends on the entry now at the end of the list
            val target = index.coerceAtMost(queue.lastIndex)
            QueueEdit(s.copy(queue = queue, index = target, isPlaying = false, positionMs = 0L), -1, load = target, play = false)
        }
    }

    fun move(s: PlayerState, loaded: Int, from: Int, to: Int): QueueEdit {
        if (from !in s.queue.indices || to !in s.queue.indices || from == to) return QueueEdit(s, loaded)
        val queue = s.queue.toMutableList().apply { add(to, removeAt(from)) }
        // The play order of indexes stays as it is (ExoPlayer's ShuffleOrder.cloneAndMove)
        return QueueEdit(s.copy(queue = queue, index = movedIndex(s.index, from, to)), if (loaded < 0) loaded else movedIndex(loaded, from, to))
    }
}
