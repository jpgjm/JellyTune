package com.example.jellytune.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.jellytune.lyrics.Lyrics
import com.example.jellytune.playback.LyricsState

/**
 * Lyrics. Synced: the sung line is highlighted and kept in view; tapping a line seeks there.
 * Unsynced: the whole text scrolls. None: says so.
 */
@Composable
fun LyricsView(state: LyricsState, positionMs: Long, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    when (val lyrics = state.lyrics) {
        null -> Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                if (state.loading) "Loading lyrics…" else "No lyrics",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is Lyrics.Plain -> Box(modifier.verticalScroll(rememberScrollState())) {
            Text(
                lyrics.text,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 16.dp),
            )
        }
        is Lyrics.Synced -> SyncedLyrics(lyrics, positionMs, onSeek, modifier)
    }
}

@Composable
private fun SyncedLyrics(lyrics: Lyrics.Synced, positionMs: Long, onSeek: (Long) -> Unit, modifier: Modifier) {
    val shown = remember(lyrics) { lyrics.lines.withIndex().filter { it.value.text.isNotEmpty() } }
    val currentLine = lyrics.indexAt(positionMs)
    val active = shown.indexOfFirst { it.index == currentLine }
    val scrollIndex = shown.indexOfLast { it.index <= currentLine }
    val listState = rememberLazyListState()
    LaunchedEffect(scrollIndex) {
        if (scrollIndex >= 0 && !listState.isScrollInProgress) {
            listState.animateScrollToItem((scrollIndex - 2).coerceAtLeast(0))
        }
    }
    LazyColumn(state = listState, modifier = modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 16.dp)) {
        itemsIndexed(shown) { i, line ->
            val isActive = i == active
            Text(
                line.value.text,
                style = if (isActive) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable { onSeek(line.value.timeMs) }.padding(horizontal = 8.dp, vertical = 10.dp),
            )
        }
    }
}
