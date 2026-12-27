package com.example.jellytune.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.jellytune.playback.DisabledQueueLogic
import com.example.jellytune.playback.QueueRow
import com.example.jellytune.resources.Res
import com.example.jellytune.resources.ic_arrow_back
import com.example.jellytune.resources.ic_close
import com.example.jellytune.resources.ic_drag_handle
import com.example.jellytune.resources.ic_music_note
import com.example.jellytune.resources.ic_undo
import com.example.jellytune.ui.components.Artwork
import com.example.jellytune.ui.components.LocateButton
import com.example.jellytune.ui.components.MarqueeText
import com.example.jellytune.ui.components.TooltipIconButton
import com.example.jellytune.ui.components.scrollToCurrent
import org.jetbrains.compose.resources.vectorResource
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** Text opacity of a disabled row (38 %, the Material "disabled" state). */
private const val DISABLED_ALPHA = 0.38f

/** One row with the key the lazy list follows it by while it is dragged. */
private class KeyedRow(val key: String, val row: QueueRow)

/**
 * The play queue (same as MusicPlayer 1.25.0):
 * - tapping a row jumps to that track
 * - dragging the handle moves a row (enabled and disabled alike); the list follows the finger and the player's
 *   queue changes once, when the row is dropped
 * - × disables a row: it stays greyed out and is skipped; Undo in its place puts it back at the same position
 * - it opens where the current track is visible; the button at the bottom right scrolls back to it
 * - each row shows its artwork next to the number
 * With shuffle on the list is in queue order, not play order (as on MusicPlayer).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(viewModel: PlayerViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val p = state.player
    val rows = remember(p.queue, state.disabled) { DisabledQueueLogic.merge(p.queue, state.disabled) }
    val keyed = remember(rows) { DisabledQueueLogic.keys(rows).mapIndexed { i, key -> KeyedRow(key, rows[i]) } }
    // The order on screen: differs from [keyed] only between the start of a drag and the update after the drop
    var shown by remember(keyed) { mutableStateOf(keyed) }
    val currentRow = rows.indexOfFirst { it is QueueRow.Active && it.playerIndex == p.index }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (currentRow - 1).coerceAtLeast(0))
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        shown = shown.toMutableList().apply { add(to.index, removeAt(from.index)) }
    }
    // Read through rememberUpdatedState: the drag handle keeps the callback it was first given (its pointerInput
    // isn't restarted when the list changes), so a plain lambda would use the rows of an earlier list
    val commit by rememberUpdatedState { key: String, to: Int ->
        val from = keyed.indexOfFirst { it.key == key }
        if (from >= 0 && from != to) viewModel.move(rows, from, to)
    }
    val shownIndex by rememberUpdatedState { key: String -> shown.indexOfFirst { it.key == key } }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Queue (${p.queue.size})") },
                navigationIcon = { TooltipIconButton(Res.drawable.ic_arrow_back, "Back", onBack) },
            )
        },
        floatingActionButton = { LocateButton(currentRow, "queue") { listState.scrollToCurrent(it) } },
    ) { inner ->
        LazyColumn(
            state = listState,
            modifier = Modifier.padding(inner).fillMaxSize(),
            // So that the button of the last row isn't hidden by the locate button
            contentPadding = PaddingValues(bottom = 72.dp),
        ) {
            itemsIndexed(shown, key = { _, item -> item.key }) { index, item ->
                ReorderableItem(
                    state = reorderState,
                    key = item.key,
                    // Rows only slide when the order changes; disabling a row doesn't fade it out and in
                    animateItemModifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                ) { isDragging ->
                    val handle = Modifier
                        .draggableHandle(onDragStopped = { commit(item.key, shownIndex(item.key)) })
                        .moveActions(
                            up = "Move up".takeIf { index > 0 },
                            down = "Move down".takeIf { index < shown.lastIndex },
                            onMove = { delta -> commit(item.key, index + delta) },
                        )
                    Surface(
                        color = if (isDragging) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
                        shadowElevation = if (isDragging) 4.dp else 0.dp,
                    ) {
                        when (val row = item.row) {
                            is QueueRow.Active -> {
                                val current = row.playerIndex == p.index
                                QueueRowLayout(
                                    artworkUrl = row.item.artworkUrl,
                                    title = row.item.track.title,
                                    artist = row.item.track.artistText,
                                    titleColor = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    artistColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    onClick = { viewModel.jumpTo(row.playerIndex) },
                                    leading = {
                                        if (current) {
                                            Icon(vectorResource(Res.drawable.ic_music_note), "Now playing", tint = MaterialTheme.colorScheme.primary)
                                        } else {
                                            Text(
                                                // The place in the order on screen, so that it is right while dragging
                                                (shown.take(index).count { it.row is QueueRow.Active } + 1).toString(),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    trailing = {
                                        DragHandle(handle)
                                        IconButton(onClick = { viewModel.disable(row.playerIndex) }) {
                                            Icon(vectorResource(Res.drawable.ic_close), "Disable this track", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    },
                                )
                            }
                            is QueueRow.Disabled -> {
                                val faded = MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_ALPHA)
                                QueueRowLayout(
                                    artworkUrl = row.disabled.item.artworkUrl,
                                    artworkAlpha = DISABLED_ALPHA,
                                    title = row.disabled.item.track.title,
                                    artist = row.disabled.item.track.artistText,
                                    titleColor = faded,
                                    artistColor = faded,
                                    // A disabled row doesn't play when tapped (the button on the right restores it)
                                    onClick = null,
                                    // No number: it isn't part of the playback order
                                    leading = { Text("–", style = MaterialTheme.typography.bodyMedium, color = faded) },
                                    trailing = {
                                        // The handle and the undo button can be used, so they aren't dimmed
                                        DragHandle(handle)
                                        IconButton(onClick = { viewModel.enable(row.disabled.id) }) {
                                            Icon(vectorResource(Res.drawable.ic_undo), "Undo disable", tint = MaterialTheme.colorScheme.primary)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The handle a row is dragged by: 48 dp, the size of an icon button. */
@Composable
private fun DragHandle(modifier: Modifier) {
    Box(modifier.size(48.dp), contentAlignment = Alignment.Center) {
        Icon(vectorResource(Res.drawable.ic_drag_handle), "Drag to reorder", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "Move up" / "Move down" for accessibility services, which can't drag. A null label leaves that action out. */
private fun Modifier.moveActions(up: String?, down: String?, onMove: (Int) -> Unit): Modifier = semantics {
    customActions = listOfNotNull(
        up?.let { CustomAccessibilityAction(it) { onMove(-1); true } },
        down?.let { CustomAccessibilityAction(it) { onMove(1); true } },
    )
}

@Composable
private fun QueueRowLayout(
    artworkUrl: String?,
    title: String,
    artist: String,
    titleColor: Color,
    artistColor: Color,
    onClick: (() -> Unit)?,
    leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
    artworkAlpha: Float = 1f,
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 64.dp)
            .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { leading() }
        Spacer(Modifier.width(8.dp))
        // The artwork next to the number (unmodified, square, like the list thumbnails); dimmed when disabled
        Artwork(artworkUrl, Modifier.size(40.dp).alpha(artworkAlpha))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            MarqueeText(title, style = MaterialTheme.typography.bodyLarge, color = titleColor, modifier = Modifier.fillMaxWidth())
            MarqueeText(artist.ifEmpty { "Unknown artist" }, style = MaterialTheme.typography.bodyMedium, color = artistColor, modifier = Modifier.fillMaxWidth())
        }
        trailing()
    }
}
