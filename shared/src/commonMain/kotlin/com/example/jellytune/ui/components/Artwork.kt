package com.example.jellytune.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.example.jellytune.resources.Res
import com.example.jellytune.resources.ic_music_note
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.vectorResource

/**
 * Square list thumbnail of the server's artwork (GET /Items/{id}/Images/Primary). Artwork that isn't square
 * is center-cropped; it is otherwise shown as it is, so the corners aren't rounded (same as MusicPlayer's
 * ArtworkThumbnail; the placeholder is square too). The placeholder shows while loading, when the item has
 * no image and when offline.
 */
@Composable
fun Artwork(
    url: String?,
    modifier: Modifier = Modifier,
    placeholder: DrawableResource = Res.drawable.ic_music_note,
) {
    var loaded by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    Box(
        modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) Icon(vectorResource(placeholder), null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxSize(0.5f))
        if (url != null && !failed) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onSuccess = { loaded = true },
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Now Playing artwork: the whole image at its original aspect ratio, as large as fits (tall or wide artwork
 * isn't cropped), no rounded corners (same as MusicPlayer's ArtworkFull). Until it has loaded, or without
 * artwork, a square placeholder of 80 % of the width shows.
 */
@Composable
fun ArtworkFull(url: String?, modifier: Modifier = Modifier) {
    var loaded by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (!loaded) {
            Box(
                Modifier.fillMaxWidth(0.8f).aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(vectorResource(Res.drawable.ic_music_note), null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxSize(0.4f))
            }
        }
        if (url != null && !failed) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = { loaded = true },
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
