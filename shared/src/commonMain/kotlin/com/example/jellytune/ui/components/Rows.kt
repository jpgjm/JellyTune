package com.example.jellytune.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.jellytune.data.Track
import com.example.jellytune.resources.Res
import com.example.jellytune.resources.ic_download_done
import com.example.jellytune.resources.ic_folder
import com.example.jellytune.resources.ic_more_vert
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.vectorResource

/** An entry of a track's "⋮" menu. */
data class MenuAction(val label: String, val onClick: () -> Unit)

/**
 * One track. Shows the artwork (or the track number inside an album), title, artists, a mark when it is
 * downloaded, the duration and a "⋮" menu.
 */
@Composable
fun TrackRow(
    track: Track,
    artworkUrl: String?,
    isCurrent: Boolean,
    isDownloaded: Boolean,
    onClick: () -> Unit,
    menu: List<MenuAction>,
    trackNumber: Int? = null,
    enabled: Boolean = true,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (trackNumber != null) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (trackNumber > 0) trackNumber.toString() else "–",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Artwork(artworkUrl, Modifier.size(48.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            MarqueeText(
                track.title,
                style = MaterialTheme.typography.bodyLarge,
                color = when {
                    !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    isCurrent -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.fillMaxWidth(),
            )
            MarqueeText(
                track.artistText.ifEmpty { "Unknown artist" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (isDownloaded) {
            Icon(
                vectorResource(Res.drawable.ic_download_done),
                contentDescription = "Downloaded",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp).size(18.dp),
            )
        }
        if (track.durationMs > 0L) {
            Text(
                TimeText.format(track.durationMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        OverflowMenu(menu)
    }
}

@Composable
fun OverflowMenu(actions: List<MenuAction>) {
    if (actions.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(vectorResource(Res.drawable.ic_more_vert), "More", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            actions.forEach { a ->
                DropdownMenuItem(text = { Text(a.label) }, onClick = { open = false; a.onClick() })
            }
        }
    }
}

/** A row with an image or an icon, a title and a subtitle (artists, genres, folders). */
@Composable
fun EntityRow(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    artworkUrl: String? = null,
    placeholder: DrawableResource = Res.drawable.ic_folder,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(artworkUrl, Modifier.size(48.dp), placeholder = placeholder)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            MarqueeText(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth())
            if (!subtitle.isNullOrEmpty()) {
                MarqueeText(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        trailing?.invoke()
    }
}
