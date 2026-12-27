package com.example.jellytune.data

import com.example.jellytune.api.ItemTypes
import com.example.jellytune.api.JellyfinApi
import com.example.jellytune.log.AppLog
import com.example.jellytune.lyrics.Lyrics
import com.example.jellytune.lyrics.LyricsConvert
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** One page of a list from the server. */
data class Page<T>(val items: List<T>, val total: Int)

/** Fields added to track queries: Path (file extension of the original) and Genres. */
private const val TRACK_FIELDS = "Path,Genres"

/** Results per kind in a search. */
const val SEARCH_LIMIT = 100

/**
 * Reads the library from the signed-in server. Throws on network or HTTP errors (the caller shows them and
 * falls back to the downloaded tracks).
 */
class LibraryRepository(
    private val api: JellyfinApi,
    private val settings: Settings,
) {
    private var librariesCache: Pair<String, List<MusicLibrary>>? = null

    private fun session(): Session = settings.session.value ?: throw IllegalStateException("Not signed in")

    private suspend fun items(query: Map<String, String>) = session().let { s ->
        api.items(s.serverUrl, s.accessToken, query + ("userId" to s.userId))
    }

    /** Music libraries of the user (UserViews with CollectionType "music"), cached per session. */
    suspend fun musicLibraries(): List<MusicLibrary> {
        val s = session()
        librariesCache?.let { (token, list) -> if (token == s.accessToken) return list }
        val list = api.userViews(s.serverUrl, s.accessToken, s.userId).items
            .filter { it.collectionType == "music" }
            .map { MusicLibrary(it.id, it.name ?: "") }
        AppLog.i(TAG, "music libraries: ${list.joinToString { "${it.name} (${it.id})" }}")
        librariesCache = s.accessToken to list
        return list
    }

    suspend fun tracks(start: Int, limit: Int): Page<Track> {
        val r = items(
            mapOf(
                "includeItemTypes" to ItemTypes.AUDIO, "recursive" to "true", "sortBy" to "SortName",
                "sortOrder" to "Ascending", "startIndex" to "$start", "limit" to "$limit", "fields" to TRACK_FIELDS,
            ),
        )
        return Page(r.items.map(ItemMapper::track), r.totalRecordCount)
    }

    suspend fun albums(start: Int, limit: Int): Page<Album> {
        val r = items(
            mapOf(
                "includeItemTypes" to ItemTypes.MUSIC_ALBUM, "recursive" to "true", "sortBy" to "SortName",
                "sortOrder" to "Ascending", "startIndex" to "$start", "limit" to "$limit",
            ),
        )
        return Page(r.items.map(ItemMapper::album), r.totalRecordCount)
    }

    suspend fun artists(start: Int, limit: Int): Page<Artist> {
        val r = items(
            mapOf(
                "includeItemTypes" to ItemTypes.MUSIC_ARTIST, "recursive" to "true", "sortBy" to "SortName",
                "sortOrder" to "Ascending", "startIndex" to "$start", "limit" to "$limit",
            ),
        )
        return Page(r.items.map(ItemMapper::artist), r.totalRecordCount)
    }

    /** Genres of every music library (GET /Genres with the library as parentId), merged by name. */
    suspend fun genres(): List<Genre> {
        val s = session()
        val all = musicLibraries().flatMap { lib ->
            api.genres(
                s.serverUrl, s.accessToken,
                mapOf("parentId" to lib.id, "userId" to s.userId, "sortBy" to "SortName", "sortOrder" to "Ascending"),
            ).items.map(ItemMapper::genre)
        }
        return all.distinctBy { it.id }.sortedBy { it.name.lowercase() }
    }

    suspend fun albumTracks(albumId: String): List<Track> = items(
        mapOf(
            "parentId" to albumId, "includeItemTypes" to ItemTypes.AUDIO, "recursive" to "true",
            "sortBy" to "ParentIndexNumber,IndexNumber,SortName", "fields" to TRACK_FIELDS,
        ),
    ).items.map(ItemMapper::track)

    suspend fun artistAlbums(artistId: String): List<Album> = items(
        mapOf(
            "albumArtistIds" to artistId, "includeItemTypes" to ItemTypes.MUSIC_ALBUM, "recursive" to "true",
            "sortBy" to "ProductionYear,SortName", "sortOrder" to "Descending",
        ),
    ).items.map(ItemMapper::album)

    suspend fun artistTracks(artistId: String): List<Track> = items(
        mapOf(
            "artistIds" to artistId, "includeItemTypes" to ItemTypes.AUDIO, "recursive" to "true",
            "sortBy" to "Album,ParentIndexNumber,IndexNumber,SortName", "fields" to TRACK_FIELDS,
        ),
    ).items.map(ItemMapper::track)

    suspend fun genreTracks(genreId: String): List<Track> = items(
        mapOf(
            "genreIds" to genreId, "includeItemTypes" to ItemTypes.AUDIO, "recursive" to "true",
            "sortBy" to "AlbumArtist,Album,ParentIndexNumber,IndexNumber,SortName", "fields" to TRACK_FIELDS,
        ),
    ).items.map(ItemMapper::track)

    /**
     * Children of a folder on the server (the library's own folder structure). [parentId] null = the root:
     * the music libraries themselves, or the children of the only one.
     */
    suspend fun folder(parentId: String?): List<FolderEntry> {
        val id = parentId ?: musicLibraries().let { libs ->
            if (libs.size != 1) return libs.map { FolderEntry(it.id, it.name, true, null) }
            libs.first().id
        }
        return items(mapOf("parentId" to id, "sortBy" to "IsFolder,SortName", "fields" to TRACK_FIELDS)).items
            .sortedWith(compareByDescending<com.example.jellytune.api.BaseItemDto> { it.isFolder == true })
            .mapNotNull { d ->
                when {
                    d.isFolder == true -> FolderEntry(d.id, d.name ?: "", true, null)
                    d.type == ItemTypes.AUDIO -> ItemMapper.track(d).let { FolderEntry(d.id, it.title, false, it) }
                    else -> null
                }
            }
    }

    data class SearchResult(
        val tracks: List<Track> = emptyList(),
        val albums: List<Album> = emptyList(),
        val artists: List<Artist> = emptyList(),
        val genres: List<Genre> = emptyList(),
        val folders: List<FolderEntry> = emptyList(),
    ) {
        val isEmpty: Boolean get() = tracks.isEmpty() && albums.isEmpty() && artists.isEmpty() && genres.isEmpty() && folders.isEmpty()
    }

    /**
     * Searches every kind at once (the scope chips then filter without asking the server again). Tracks,
     * albums and artists: GET /Items?searchTerm. Genres: GET /Genres?searchTerm per music library. Folders:
     * GET /Items?searchTerm&filters=IsFolder per music library, with RecursiveItemCount for the track count.
     * Each kind is limited to [limit] results, and an item listed twice is dropped (unique list keys).
     */
    suspend fun search(term: String, limit: Int = SEARCH_LIMIT): SearchResult = coroutineScope {
        val s = session()
        fun kind(type: String) = async {
            items(
                mapOf(
                    "searchTerm" to term, "recursive" to "true", "limit" to "$limit", "fields" to TRACK_FIELDS,
                    "includeItemTypes" to type, "sortBy" to "SortName", "sortOrder" to "Ascending",
                ),
            ).items
        }
        val tracks = kind(ItemTypes.AUDIO)
        val albums = kind(ItemTypes.MUSIC_ALBUM)
        val artists = kind(ItemTypes.MUSIC_ARTIST)
        val libs = musicLibraries()
        val genres = async {
            libs.flatMap { lib ->
                api.genres(
                    s.serverUrl, s.accessToken,
                    mapOf("parentId" to lib.id, "userId" to s.userId, "searchTerm" to term, "limit" to "$limit", "sortBy" to "SortName"),
                ).items.map(ItemMapper::genre)
            }
        }
        val folders = async {
            libs.flatMap { lib ->
                items(
                    mapOf(
                        "parentId" to lib.id, "searchTerm" to term, "recursive" to "true", "filters" to "IsFolder",
                        "limit" to "$limit", "sortBy" to "SortName", "fields" to "RecursiveItemCount",
                    ),
                ).items.map { FolderEntry(it.id, it.name ?: "", true, null, it.recursiveItemCount) }
            }
        }
        SearchResult(
            tracks = tracks.await().map(ItemMapper::track).distinctBy { it.id },
            albums = albums.await().map(ItemMapper::album).distinctBy { it.id },
            artists = artists.await().map(ItemMapper::artist).distinctBy { it.id },
            genres = genres.await().distinctBy { it.id }.sortedBy { it.name.lowercase() },
            folders = folders.await().distinctBy { it.id }.sortedBy { it.name.lowercase() },
        )
    }

    /** Lyrics from the server (GET /Audio/{id}/Lyrics); null when there are none. */
    suspend fun lyrics(trackId: String): Lyrics? {
        val s = session()
        return api.lyrics(s.serverUrl, s.accessToken, trackId)?.let(LyricsConvert::fromDto)
    }

    fun clearCache() {
        librariesCache = null
    }

    private companion object {
        const val TAG = "Library"
    }
}
