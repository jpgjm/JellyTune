package com.example.jellytune.playback

import com.example.jellytune.api.JellyfinApi
import com.example.jellytune.api.PlaybackReport
import com.example.jellytune.api.TICKS_PER_MS
import com.example.jellytune.data.LibraryRepository
import com.example.jellytune.data.NetworkStatus
import com.example.jellytune.data.Settings
import com.example.jellytune.data.Track
import com.example.jellytune.download.DownloadManager
import com.example.jellytune.log.AppLog
import com.example.jellytune.lyrics.Lyrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Lyrics of the current track, and whether they are still loading. */
data class LyricsState(val trackId: String? = null, val loading: Boolean = false, val lyrics: Lyrics? = null)

/**
 * Starts playback (downloaded file first, the server's stream otherwise), loads the lyrics of the current
 * track (the saved .lrc first, then the server) and reports playback to the server
 * (POST /Sessions/Playing, …/Progress every [PROGRESS_INTERVAL_MS] and on pause, …/Stopped).
 */
class PlaybackController(
    private val scope: CoroutineScope,
    val player: AudioPlayer,
    private val settings: Settings,
    private val library: LibraryRepository,
    private val downloads: DownloadManager,
    private val api: JellyfinApi,
    private val network: NetworkStatus,
    /** Containers the platform player plays directly (the `container` parameter of /Audio/{id}/universal). */
    private val streamContainers: String,
) {
    val state: StateFlow<PlayerState> get() = player.state

    private val _lyrics = MutableStateFlow(LyricsState())
    val lyrics: StateFlow<LyricsState> = _lyrics.asStateFlow()

    private var lyricsJob: Job? = null
    private var reported: String? = null
    private var lastPaused = false

    init {
        // The remembered shuffle / repeat; later changes (also from the Android notification buttons) are saved
        player.setShuffle(settings.shuffle.value)
        player.setRepeat(settings.repeat.value)
        scope.launch {
            // Players show a set mode in their state at once, so the first value is already the restored one
            player.state.map { it.shuffle to it.repeat }.distinctUntilChanged().collect { (shuffle, repeat) ->
                if (shuffle == settings.shuffle.value && repeat == settings.repeat.value) return@collect
                AppLog.d(TAG, "shuffle=$shuffle repeat=$repeat")
                settings.setShuffle(shuffle)
                settings.setRepeat(repeat)
            }
        }
        scope.launch {
            player.state.map { it.current?.track?.id }.distinctUntilChanged().collect { id -> onTrackChanged(id) }
        }
        scope.launch {
            player.state.map { it.isPlaying }.distinctUntilChanged().collect { playing ->
                val cur = reported ?: return@collect
                if (lastPaused == playing) {
                    lastPaused = !playing
                    report(JellyfinApi.REPORT_PROGRESS, cur)
                }
            }
        }
        scope.launch {
            while (true) {
                delay(PROGRESS_INTERVAL_MS)
                val cur = reported
                if (cur != null && player.state.value.isPlaying) report(JellyfinApi.REPORT_PROGRESS, cur)
            }
        }
    }

    fun itemFor(track: Track): PlayItem {
        val local = downloads.localUri(track.id)
        val s = settings.session.value
        val art = if (s != null && track.imageItemId != null) {
            JellyfinApi.primaryImageUrl(s.serverUrl, track.imageItemId, track.imageTag)
        } else null
        if (local != null || s == null) return PlayItem(track, local ?: "", art, isLocal = local != null)
        val bitrate = if (network.isMetered.value) settings.meteredBitrate.value else 0
        val url = JellyfinApi.universalAudioUrl(
            s.serverUrl, s.accessToken, s.userId, settings.deviceId, track.id, streamContainers, bitrate,
        )
        return PlayItem(track, url, art, isLocal = false)
    }

    /**
     * Plays [tracks] from [index]. With [shuffle] (the shuffle buttons) shuffle is turned on and playback
     * starts from the first track of the shuffled order; otherwise the shuffle setting is kept.
     */
    fun play(tracks: List<Track>, index: Int, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        clearDisabled()
        val items = tracks.map(::itemFor).filter { it.uri.isNotEmpty() }
        if (items.isEmpty()) {
            AppLog.w(TAG, "nothing playable (offline and not downloaded)")
            return
        }
        AppLog.i(TAG, "play ${items.size} items (local ${items.count { it.isLocal }}, shuffle play=$shuffle)")
        if (shuffle) {
            player.setQueueShuffled(items)
        } else {
            val chosen = tracks[index.coerceIn(0, tracks.lastIndex)].id
            player.setQueue(items, items.indexOfFirst { it.track.id == chosen }.coerceAtLeast(0))
        }
        player.play()
    }

    fun togglePlay() = if (player.state.value.isPlaying) player.pause() else player.play()

    fun toggleShuffle() = player.setShuffle(!player.state.value.shuffle)

    fun cycleRepeat() = player.setRepeat(player.state.value.repeat.next())

    // ---- Queue editing (same as MusicPlayer). Called on the UI thread, like every player command. ----

    private val _disabled = MutableStateFlow<List<DisabledItem>>(emptyList())

    /** Disabled entries (greyed out on the queue screen). Not saved, like the queue; cleared by a new [play]. */
    val disabled: StateFlow<List<DisabledItem>> = _disabled.asStateFlow()
    private var nextDisabledId = 1L

    private fun clearDisabled() {
        if (_disabled.value.isNotEmpty()) AppLog.d(TAG, "disabled entries cleared: ${_disabled.value.size}")
        _disabled.value = emptyList()
    }

    /** Inserts [track] after the current entry. With an empty queue it becomes the queue (not started). */
    fun playNext(track: Track) {
        val item = itemFor(track).takeIf { it.uri.isNotEmpty() } ?: return AppLog.w(TAG, "play next: ${track.id} not playable")
        val s = player.state.value
        if (s.queue.isEmpty()) {
            AppLog.i(TAG, "play next into an empty queue: ${track.title}")
            player.setQueue(listOf(item), 0)
            return
        }
        val at = s.index + 1
        AppLog.i(TAG, "play next at $at: ${track.title}")
        _disabled.value = DisabledQueueLogic.insert(_disabled.value, s.index, 1)
        player.insert(at, listOf(item))
    }

    /** Appends [track] to the end of the queue. */
    fun addToQueue(track: Track) {
        val item = itemFor(track).takeIf { it.uri.isNotEmpty() } ?: return AppLog.w(TAG, "add to queue: ${track.id} not playable")
        val s = player.state.value
        AppLog.i(TAG, "add to queue at ${s.queue.size}: ${track.title}")
        if (s.queue.isEmpty()) player.setQueue(listOf(item), 0) else player.insert(s.queue.size, listOf(item))
    }

    /** Jumps to queue index [index] and plays. */
    fun jumpTo(index: Int) {
        AppLog.d(TAG, "jump to $index")
        player.skipTo(index)
    }

    /** Disables the entry at [index]: removed from the player's queue, kept on screen for undo. */
    fun disable(index: Int) {
        val s = player.state.value
        val item = s.queue.getOrNull(index) ?: return
        AppLog.i(TAG, "disable $index: ${item.track.title}")
        _disabled.value = DisabledQueueLogic.disable(_disabled.value, index, item, nextDisabledId++)
        player.remove(index)
    }

    /** Undoes disabling [id]: the entry goes back to its position. */
    fun enable(id: Long) {
        val (rest, target) = DisabledQueueLogic.enable(_disabled.value, id) ?: return
        val s = player.state.value
        val at = target.position.coerceIn(0, s.queue.size)
        AppLog.i(TAG, "undo disable at $at: ${target.item.track.title}")
        _disabled.value = rest
        if (s.queue.isEmpty()) player.setQueue(listOf(target.item), 0) else player.insert(at, listOf(target.item))
    }

    /**
     * The row at [from] of [rows] (the merged queue screen list) was dropped at [to]: moves the entry in the
     * player's queue and updates where the disabled entries are shown.
     */
    fun move(rows: List<QueueRow>, from: Int, to: Int) {
        if (from == to || from !in rows.indices || to !in rows.indices) return
        val m = DisabledQueueLogic.move(rows, from, to)
        AppLog.d(TAG, "row moved: $from -> $to (player ${m.playerFrom} -> ${m.playerTo})")
        if (m.movesPlayer) player.move(m.playerFrom, m.playerTo)
        _disabled.value = m.disabled
    }

    private fun onTrackChanged(id: String?) {
        reported?.let { prev -> report(JellyfinApi.REPORT_STOPPED, prev) }
        reported = null
        lyricsJob?.cancel()
        if (id == null) {
            _lyrics.value = LyricsState()
            return
        }
        val item = player.state.value.current ?: return
        if (settings.session.value != null) {
            reported = id
            lastPaused = false
            report(JellyfinApi.REPORT_START, id)
        }
        _lyrics.value = LyricsState(id, loading = true)
        lyricsJob = scope.launch {
            val local = downloads.localLyrics(id)
            val lyrics = local ?: if (item.track.hasLyrics) {
                try {
                    library.lyrics(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    AppLog.w(TAG, "lyrics: $e")
                    null
                }
            } else null
            AppLog.d(TAG, "lyrics for $id: ${lyrics?.let { it::class.simpleName } ?: "none"} (local=${local != null})")
            _lyrics.value = LyricsState(id, loading = false, lyrics = lyrics)
        }
    }

    private fun report(kind: String, itemId: String) {
        val s = settings.session.value ?: return
        val st = player.state.value
        val local = st.current?.takeIf { it.track.id == itemId }?.isLocal ?: false
        val body = PlaybackReport(
            itemId = itemId,
            positionTicks = (if (st.current?.track?.id == itemId) st.positionMs else 0L) * TICKS_PER_MS,
            isPaused = !st.isPlaying,
            playMethod = if (local) "DirectPlay" else "DirectStream",
        )
        scope.launch {
            try {
                api.reportPlayback(s.serverUrl, s.accessToken, kind, body)
                AppLog.d(TAG, "report $kind $itemId pos=${body.positionTicks / TICKS_PER_MS}ms paused=${body.isPaused}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.d(TAG, "report $kind failed: $e")
            }
        }
    }

    private companion object {
        const val TAG = "Playback"
        const val PROGRESS_INTERVAL_MS = 10_000L
    }
}
