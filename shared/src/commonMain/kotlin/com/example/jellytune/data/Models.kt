package com.example.jellytune.data

import com.example.jellytune.api.BaseItemDto
import com.example.jellytune.api.TICKS_PER_MS
import kotlinx.serialization.Serializable

/** A track as the app uses it (from the server, or from the download list when offline). */
@Serializable
data class Track(
    val id: String,
    val title: String,
    val album: String = "",
    val albumId: String? = null,
    val albumArtist: String = "",
    val artists: List<String> = emptyList(),
    /** IDs of [artists] (ArtistItems), for opening an artist. */
    val artistIds: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val indexNumber: Int? = null,
    val discNumber: Int? = null,
    val durationMs: Long = 0L,
    /** File extension of the original file without the dot ("flac", "mp3"); "" when unknown. */
    val fileExtension: String = "",
    val hasLyrics: Boolean = false,
    /** Item whose Primary image is the artwork (the album, or the track itself). */
    val imageItemId: String? = null,
    val imageTag: String? = null,
    val year: Int? = null,
) {
    val artistText: String get() = artists.joinToString(", ").ifEmpty { albumArtist }
}

@Serializable
data class Album(
    val id: String,
    val name: String,
    val artist: String,
    val year: Int? = null,
    val imageTag: String? = null,
)

@Serializable
data class Artist(val id: String, val name: String, val imageTag: String? = null)

@Serializable
data class Genre(val id: String, val name: String)

/** One entry of a folder listing: a sub folder or a track. */
data class FolderEntry(
    val id: String,
    val name: String,
    val isFolder: Boolean,
    val track: Track?,
    /** Files below the folder (search results only; RecursiveItemCount). */
    val trackCount: Int? = null,
)

/** A music library (UserViews entry with CollectionType "music"). */
data class MusicLibrary(val id: String, val name: String)

object ItemMapper {
    fun track(d: BaseItemDto): Track = Track(
        id = d.id,
        title = d.name ?: "",
        album = d.album ?: "",
        albumId = d.albumId,
        albumArtist = d.albumArtist ?: d.albumArtists?.firstOrNull()?.name ?: "",
        // ArtistItems first, so that artists[i] and artistIds[i] are the same artist (Now Playing links)
        artists = d.artistItems?.filter { it.name != null }?.map { it.name!! }?.takeIf { it.isNotEmpty() } ?: d.artists ?: emptyList(),
        artistIds = d.artistItems?.filter { it.name != null }?.map { it.id } ?: emptyList(),
        genres = d.genres ?: emptyList(),
        indexNumber = d.indexNumber,
        discNumber = d.parentIndexNumber,
        durationMs = (d.runTimeTicks ?: 0L) / TICKS_PER_MS,
        fileExtension = extensionOf(d.path, d.container),
        hasLyrics = d.hasLyrics == true,
        imageItemId = if (d.albumPrimaryImageTag != null) d.albumId else if (d.imageTags?.get("Primary") != null) d.id else d.albumId,
        imageTag = d.albumPrimaryImageTag ?: d.imageTags?.get("Primary"),
        year = d.productionYear,
    )

    fun album(d: BaseItemDto) = Album(
        id = d.id,
        name = d.name ?: "",
        artist = d.albumArtist ?: d.albumArtists?.firstOrNull()?.name ?: d.artists?.firstOrNull() ?: "",
        year = d.productionYear,
        imageTag = d.imageTags?.get("Primary"),
    )

    fun artist(d: BaseItemDto) = Artist(d.id, d.name ?: "", d.imageTags?.get("Primary"))

    fun genre(d: BaseItemDto) = Genre(d.id, d.name ?: "")

    /** Extension of the server path when known ("…/a.flac" → "flac"), else the first container name. */
    fun extensionOf(path: String?, container: String?): String {
        val fromPath = path?.substringAfterLast('/')?.substringAfterLast('\\')
            ?.let { n -> if ('.' in n) n.substringAfterLast('.') else null }
        val ext = fromPath ?: container?.split(',')?.firstOrNull()
        return ext?.trim()?.lowercase()?.filter { it.isLetterOrDigit() } ?: ""
    }
}
