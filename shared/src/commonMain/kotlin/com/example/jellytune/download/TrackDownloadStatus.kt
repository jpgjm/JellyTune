package com.example.jellytune.download

import com.example.jellytune.data.Track

/** What the Now Playing download button shows for one track (the same choices as the track menu). */
sealed interface TrackDownloadStatus {
    /** Whether tapping starts a download (the platform prepares background work first). */
    val startsDownload: Boolean get() = this is NotDownloaded || this is Failed || this is FileMissing

    /** Can't be downloaded now (signed out): no button. */
    data object Unavailable : TrackDownloadStatus

    /** Not downloaded: tap downloads. */
    data object NotDownloaded : TrackDownloadStatus

    /** Waiting or running: tap cancels. [fraction] is null until the size is known. */
    data class InProgress(val fraction: Float?) : TrackDownloadStatus

    /** The last attempt failed: tap tries again. */
    data class Failed(val error: String?) : TrackDownloadStatus

    /** Downloaded, but the file is gone (folder deleted or moved): tap downloads again. */
    data object FileMissing : TrackDownloadStatus

    /** Downloaded: the button only shows it (deleting stays in the track menu). */
    data object Downloaded : TrackDownloadStatus

    companion object {
        fun of(track: Track?, downloads: DownloadState, signedIn: Boolean): TrackDownloadStatus {
            if (track == null) return Unavailable
            val job = downloads.jobs.firstOrNull { it.track.id == track.id }
            val record = downloads.records.any { it.track.id == track.id }
            return when {
                job != null && job.status == JobStatus.FAILED -> if (signedIn) Failed(job.error) else Unavailable
                job != null -> InProgress(job.fraction)
                record && track.id in downloads.missing -> if (signedIn) FileMissing else Unavailable
                record -> Downloaded
                signedIn -> NotDownloaded
                else -> Unavailable
            }
        }
    }
}
