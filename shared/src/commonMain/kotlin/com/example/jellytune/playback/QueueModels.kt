package com.example.jellytune.playback

/**
 * A disabled queue entry (× on the queue screen). It is removed from the player's queue, so playback skips it,
 * but the queue screen still shows it greyed out, and undo puts it back (same as MusicPlayer).
 *
 * @property id Number used to refer to it when undoing
 * @property position Where it goes back (index in the player's queue). The screen shows it just before the
 *   entry at this index
 */
data class DisabledItem(val id: Long, val position: Int, val item: PlayItem)

/** One row of the queue screen: enabled and disabled entries mixed in their original order. */
sealed interface QueueRow {
    /** @property playerIndex Index in the player's queue */
    data class Active(val playerIndex: Int, val item: PlayItem) : QueueRow
    data class Disabled(val disabled: DisabledItem) : QueueRow
}

/**
 * The outcome of dragging one row of the queue screen ([DisabledQueueLogic.move]).
 *
 * @property playerFrom Player index the entry is moved from, or [NO_PLAYER_MOVE] when a disabled row was dragged
 * @property playerTo Player index it is moved to. Equal to [playerFrom] when it only passed disabled rows
 * @property disabled The disabled entries with their new positions, in screen order
 */
data class QueueMove(val playerFrom: Int, val playerTo: Int, val disabled: List<DisabledItem>) {
    val movesPlayer: Boolean get() = playerFrom != playerTo

    companion object {
        const val NO_PLAYER_MOVE = -1
    }
}

/**
 * Position arithmetic for disabled entries (ported from MusicPlayer 1.25.0). The list is always kept in screen
 * order (ascending position; equal positions keep their original order).
 */
object DisabledQueueLogic {

    /** The list after disabling the entry at player index [playerIndex]. */
    fun disable(items: List<DisabledItem>, playerIndex: Int, item: PlayItem, id: Long): List<DisabledItem> {
        val before = items.filter { it.position <= playerIndex }
        // The player has one entry fewer: the ones after it move one forward
        val after = items.filter { it.position > playerIndex }.map { it.copy(position = it.position - 1) }
        return before + DisabledItem(id, playerIndex, item) + after
    }

    /** The list after undoing [id], and the entry to put back; null when [id] doesn't exist. */
    fun enable(items: List<DisabledItem>, id: Long): Pair<List<DisabledItem>, DisabledItem>? {
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return null
        val target = items[index]
        val rest = items.subList(0, index) + items.subList(index + 1, items.size).map { it.copy(position = it.position + 1) }
        return rest to target
    }

    /** The list after inserting [count] entries at player index [playerIndex] ("Play next"). */
    fun insert(items: List<DisabledItem>, playerIndex: Int, count: Int): List<DisabledItem> =
        items.map { if (it.position > playerIndex) it.copy(position = it.position + count) else it }

    /**
     * The changes when the row at [from] of [rows] (the merged list on screen) is dragged to [to]: the rows are
     * reordered as on screen, then an enabled entry gets its new player index (enabled rows before it) and every
     * disabled entry the position that keeps it where it is shown (enabled rows before it).
     */
    fun move(rows: List<QueueRow>, from: Int, to: Int): QueueMove {
        val moved = rows[from]
        val reordered = rows.toMutableList().apply { add(to, removeAt(from)) }
        val disabled = ArrayList<DisabledItem>()
        var enabledBefore = 0
        var playerTo = QueueMove.NO_PLAYER_MOVE
        for (row in reordered) {
            when (row) {
                is QueueRow.Active -> {
                    if (row === moved) playerTo = enabledBefore
                    enabledBefore++
                }
                is QueueRow.Disabled -> disabled += row.disabled.copy(position = enabledBefore)
            }
        }
        val playerFrom = (moved as? QueueRow.Active)?.playerIndex ?: QueueMove.NO_PLAYER_MOVE
        return QueueMove(playerFrom, playerTo, disabled)
    }

    /**
     * A key per row that stays the same when the list is reordered (a lazy list follows a dragged row by it).
     * The same track can be queued twice: an enabled row is its track ID plus how many times that ID came
     * before it; a disabled row its own number.
     */
    fun keys(rows: List<QueueRow>): List<String> {
        val seen = HashMap<String, Int>()
        return rows.map { row ->
            when (row) {
                is QueueRow.Active -> {
                    val id = row.item.track.id
                    val occurrence = (seen[id] ?: 0).also { seen[id] = it + 1 }
                    "a|$occurrence|$id"
                }
                is QueueRow.Disabled -> "d|${row.disabled.id}"
            }
        }
    }

    /** Merges the player's [queue] and [disabled] into one list in their original order. */
    fun merge(queue: List<PlayItem>, disabled: List<DisabledItem>): List<QueueRow> {
        if (disabled.isEmpty()) return queue.mapIndexed { index, item -> QueueRow.Active(index, item) }
        val rows = ArrayList<QueueRow>(queue.size + disabled.size)
        var next = 0
        for ((index, item) in queue.withIndex()) {
            while (next < disabled.size && disabled[next].position <= index) rows += QueueRow.Disabled(disabled[next++])
            rows += QueueRow.Active(index, item)
        }
        while (next < disabled.size) rows += QueueRow.Disabled(disabled[next++])
        return rows
    }
}
