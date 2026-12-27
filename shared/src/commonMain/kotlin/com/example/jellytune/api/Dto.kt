package com.example.jellytune.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * The parts of the Jellyfin API models the app reads (Jellyfin 12.x, PascalCase JSON).
 * Unknown fields are ignored (Json { ignoreUnknownKeys = true }).
 */

@Serializable
data class PublicSystemInfo(
    @SerialName("ServerName") val serverName: String? = null,
    @SerialName("Version") val version: String? = null,
    @SerialName("Id") val id: String? = null,
)

@Serializable
data class AuthenticateUserByName(
    @SerialName("Username") val username: String,
    @SerialName("Pw") val pw: String,
)

@Serializable
data class UserDto(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String? = null,
)

@Serializable
data class AuthenticationResult(
    @SerialName("User") val user: UserDto? = null,
    @SerialName("AccessToken") val accessToken: String? = null,
)

@Serializable
data class QuickConnectResult(
    @SerialName("Authenticated") val authenticated: Boolean = false,
    @SerialName("Secret") val secret: String = "",
    @SerialName("Code") val code: String = "",
)

@Serializable
data class QuickConnectDto(@SerialName("Secret") val secret: String)

@Serializable
data class NameGuidPair(
    @SerialName("Name") val name: String? = null,
    @SerialName("Id") val id: String,
)

@Serializable
data class UserItemDataDto(
    @SerialName("IsFavorite") val isFavorite: Boolean = false,
)

@Serializable
data class BaseItemDto(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String? = null,
    @SerialName("Type") val type: String? = null,
    @SerialName("IsFolder") val isFolder: Boolean? = null,
    @SerialName("CollectionType") val collectionType: String? = null,
    @SerialName("Album") val album: String? = null,
    @SerialName("AlbumId") val albumId: String? = null,
    @SerialName("AlbumArtist") val albumArtist: String? = null,
    @SerialName("AlbumArtists") val albumArtists: List<NameGuidPair>? = null,
    @SerialName("Artists") val artists: List<String>? = null,
    @SerialName("ArtistItems") val artistItems: List<NameGuidPair>? = null,
    @SerialName("Genres") val genres: List<String>? = null,
    @SerialName("IndexNumber") val indexNumber: Int? = null,
    @SerialName("ParentIndexNumber") val parentIndexNumber: Int? = null,
    @SerialName("ProductionYear") val productionYear: Int? = null,
    @SerialName("RunTimeTicks") val runTimeTicks: Long? = null,
    @SerialName("Container") val container: String? = null,
    @SerialName("Path") val path: String? = null,
    @SerialName("HasLyrics") val hasLyrics: Boolean? = null,
    @SerialName("ImageTags") val imageTags: Map<String, String>? = null,
    @SerialName("AlbumPrimaryImageTag") val albumPrimaryImageTag: String? = null,
    @SerialName("ChildCount") val childCount: Int? = null,
    /** Files below a folder (not folders, not virtual items), with fields=RecursiveItemCount. */
    @SerialName("RecursiveItemCount") val recursiveItemCount: Int? = null,
    @SerialName("SongCount") val songCount: Int? = null,
    @SerialName("AlbumCount") val albumCount: Int? = null,
    @SerialName("UserData") val userData: UserItemDataDto? = null,
)

@Serializable
data class BaseItemDtoQueryResult(
    @SerialName("Items") val items: List<BaseItemDto> = emptyList(),
    @SerialName("TotalRecordCount") val totalRecordCount: Int = 0,
    @SerialName("StartIndex") val startIndex: Int = 0,
)

/** GET /Audio/{itemId}/Lyrics. Start is in ticks (1 tick = 100 ns); null on unsynced lyrics. */
@Serializable
data class LyricDto(
    @SerialName("Lyrics") val lyrics: List<LyricLineDto> = emptyList(),
)

@Serializable
data class LyricLineDto(
    @SerialName("Text") val text: String = "",
    @SerialName("Start") val start: Long? = null,
)

/** Body of POST /Sessions/Playing, /Sessions/Playing/Progress and /Sessions/Playing/Stopped. */
@Serializable
data class PlaybackReport(
    @SerialName("ItemId") val itemId: String,
    @SerialName("PositionTicks") val positionTicks: Long,
    @SerialName("IsPaused") val isPaused: Boolean = false,
    @SerialName("CanSeek") val canSeek: Boolean = true,
    @SerialName("PlayMethod") val playMethod: String = "DirectStream",
    @SerialName("PlaySessionId") val playSessionId: String? = null,
)

object ItemTypes {
    const val AUDIO = "Audio"
    const val MUSIC_ALBUM = "MusicAlbum"
    const val MUSIC_ARTIST = "MusicArtist"
    const val FOLDER = "Folder"
}

/** Ticks (100 ns) per millisecond. */
const val TICKS_PER_MS = 10_000L
