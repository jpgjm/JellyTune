package com.example.jellytune.ui

import com.example.jellytune.AppGraph
import com.example.jellytune.api.JellyfinApi
import com.example.jellytune.data.Track
import com.example.jellytune.download.DownloadState
import com.example.jellytune.ui.components.MenuAction

/** Navigation targets the track menu can open. */
interface LibraryNav {
    fun openAlbum(id: String, name: String)
    fun openArtist(id: String, name: String)
    fun openGenre(id: String, name: String)
    fun openFolder(id: String, name: String)
    fun openNowPlaying()
}

/** Artwork URL of an item, or null when signed out / no image. */
fun AppGraph.artworkUrl(itemId: String?, tag: String?): String? {
    val s = settings.session.value ?: return null
    if (itemId == null) return null
    return JellyfinApi.primaryImageUrl(s.serverUrl, itemId, tag)
}

/** The "⋮" menu of a track: play next / add to queue, download / delete, open its album and artist. */
fun trackMenu(graph: AppGraph, track: Track, downloads: DownloadState, nav: LibraryNav, beforeDownload: () -> Unit): List<MenuAction> = buildList {
    // Same as MusicPlayer's track sheet: the queue actions first
    add(MenuAction("Play next") { graph.playback.playNext(track) })
    add(MenuAction("Add to queue") { graph.playback.addToQueue(track) })
    val record = downloads.records.any { it.track.id == track.id }
    val missing = track.id in downloads.missing
    val queued = downloads.jobs.any { it.track.id == track.id }
    when {
        queued -> add(MenuAction("Cancel download") { graph.downloads.cancel(track.id) })
        record && missing -> add(MenuAction("Download again") { beforeDownload(); graph.downloads.retry(track.id) })
        record -> add(MenuAction("Delete download") { graph.downloads.delete(track.id) })
        graph.settings.session.value != null -> add(MenuAction("Download") { beforeDownload(); graph.downloads.enqueue(listOf(track)) })
    }
    track.albumId?.let { id -> add(MenuAction("Go to album") { nav.openAlbum(id, track.album) }) }
    track.artistIds.firstOrNull()?.let { id -> add(MenuAction("Go to artist") { nav.openArtist(id, track.artists.firstOrNull() ?: "") }) }
}
