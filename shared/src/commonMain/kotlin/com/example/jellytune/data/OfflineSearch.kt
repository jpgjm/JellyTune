package com.example.jellytune.data

/**
 * Search over the downloaded tracks, used when the server can't be reached. Track titles, album names,
 * artist names and genres are matched (case ignored, part of the text). Folders aren't known offline.
 * Genres have no server ID here: their ID is [GENRE_ID_PREFIX] + the name, and the genre screen lists the
 * downloaded tracks with that name for such an ID.
 */
object OfflineSearch {
    const val GENRE_ID_PREFIX = "offline-genre:"

    fun search(tracks: List<Track>, term: String): LibraryRepository.SearchResult {
        val q = term.trim()
        if (q.isEmpty()) return LibraryRepository.SearchResult()
        fun has(s: String) = s.contains(q, ignoreCase = true)
        val unique = tracks.distinctBy { it.id }
        val albums = unique.filter { it.albumId != null && has(it.album) }
            .distinctBy { it.albumId }
            .map { Album(it.albumId!!, it.album, it.albumArtist, imageTag = it.imageTag) }
        val artists = unique.flatMap { t -> t.artistIds.zip(t.artists) }
            .filter { (_, name) -> has(name) }
            .distinctBy { (id, _) -> id }
            .map { (id, name) -> Artist(id, name) }
        val genres = unique.flatMap { it.genres }.filter(::has)
            .distinctBy { it.lowercase() }
            .map { Genre(GENRE_ID_PREFIX + it, it) }
        return LibraryRepository.SearchResult(
            tracks = unique.filter { has(it.title) }.sortedBy { it.title.lowercase() },
            albums = albums.sortedBy { it.name.lowercase() },
            artists = artists.sortedBy { it.name.lowercase() },
            genres = genres.sortedBy { it.name.lowercase() },
        )
    }
}
