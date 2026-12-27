package com.example.jellytune.data

import com.example.jellytune.log.AppLog
import com.example.jellytune.playback.RepeatMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

/** The signed-in server and user. */
data class Session(
    val serverUrl: String,
    val userId: String,
    val userName: String,
    val accessToken: String,
    val serverName: String,
)

/**
 * App settings. Every key is listed in docs/README.md "Saved data".
 */
class Settings(private val store: KeyValueStore) {
    private val _session = MutableStateFlow(readSession())
    val session: StateFlow<Session?> = _session.asStateFlow()

    private val _saveDestKind = MutableStateFlow(store.getString(KEY_SAVE_DEST_KIND) ?: SAVE_DEST_DEFAULT)
    val saveDestKind: StateFlow<String> = _saveDestKind.asStateFlow()

    private val _saveDestToken = MutableStateFlow(store.getString(KEY_SAVE_DEST_TOKEN))
    val saveDestToken: StateFlow<String?> = _saveDestToken.asStateFlow()

    private val _meteredBitrate = MutableStateFlow(store.getString(KEY_METERED_BITRATE)?.toIntOrNull() ?: 0)

    /** maxStreamingBitrate on metered networks in bits per second; 0 = original quality. */
    val meteredBitrate: StateFlow<Int> = _meteredBitrate.asStateFlow()

    private val _shuffle = MutableStateFlow(store.getString(KEY_SHUFFLE) == "true")

    /** Shuffle and repeat are remembered between launches (the queue is not). */
    val shuffle: StateFlow<Boolean> = _shuffle.asStateFlow()

    private val _repeat = MutableStateFlow(
        store.getString(KEY_REPEAT)?.let { v -> RepeatMode.entries.firstOrNull { it.name == v } }
            ?: RepeatMode.OFF,
    )
    val repeat: StateFlow<RepeatMode> = _repeat.asStateFlow()

    fun setShuffle(on: Boolean) {
        store.putString(KEY_SHUFFLE, on.toString())
        _shuffle.value = on
    }

    fun setRepeat(mode: RepeatMode) {
        store.putString(KEY_REPEAT, mode.name)
        _repeat.value = mode
    }

    /** Stable random ID of this installation (the DeviceId of the Authorization header). */
    val deviceId: String = store.getString(KEY_DEVICE_ID) ?: newDeviceId().also { store.putString(KEY_DEVICE_ID, it) }

    private fun readSession(): Session? {
        val url = store.getString(KEY_SERVER_URL) ?: return null
        val token = store.getString(KEY_ACCESS_TOKEN) ?: return null
        val userId = store.getString(KEY_USER_ID) ?: return null
        return Session(url, userId, store.getString(KEY_USER_NAME) ?: "", token, store.getString(KEY_SERVER_NAME) ?: "")
    }

    fun setSession(s: Session?) {
        store.putString(KEY_SERVER_URL, s?.serverUrl)
        store.putString(KEY_ACCESS_TOKEN, s?.accessToken)
        store.putString(KEY_USER_ID, s?.userId)
        store.putString(KEY_USER_NAME, s?.userName)
        store.putString(KEY_SERVER_NAME, s?.serverName)
        _session.value = s
        AppLog.i(TAG, if (s == null) "signed out" else "signed in: user=${s.userName} server=${s.serverUrl}")
    }

    /** The last server URL typed on the sign-in screen (kept after signing out). */
    var lastServerUrl: String
        get() = store.getString(KEY_LAST_SERVER_URL) ?: ""
        set(value) = store.putString(KEY_LAST_SERVER_URL, value)

    fun setSaveDestKind(kind: String) {
        store.putString(KEY_SAVE_DEST_KIND, kind)
        _saveDestKind.value = kind
    }

    fun setSaveDestToken(token: String?) {
        store.putString(KEY_SAVE_DEST_TOKEN, token)
        _saveDestToken.value = token
    }

    fun setMeteredBitrate(bitsPerSecond: Int) {
        store.putString(KEY_METERED_BITRATE, bitsPerSecond.toString())
        _meteredBitrate.value = bitsPerSecond
        AppLog.i(TAG, "maxStreamingBitrate on metered networks: $bitsPerSecond")
    }

    private fun newDeviceId(): String = buildString {
        repeat(32) { append("0123456789abcdef"[Random.nextInt(16)]) }
    }

    companion object {
        private const val TAG = "Settings"
        const val SAVE_DEST_DEFAULT = "default"
        const val SAVE_DEST_CUSTOM = "custom"

        const val KEY_SERVER_URL = "server_url"
        const val KEY_SERVER_NAME = "server_name"
        const val KEY_LAST_SERVER_URL = "last_server_url"
        const val KEY_ACCESS_TOKEN = "access_token"
        const val KEY_USER_ID = "user_id"
        const val KEY_USER_NAME = "user_name"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_SAVE_DEST_KIND = "save_dest_kind"
        const val KEY_SAVE_DEST_TOKEN = "save_dest_token"
        const val KEY_METERED_BITRATE = "metered_max_streaming_bitrate"
        const val KEY_SHUFFLE = "shuffle"
        const val KEY_REPEAT = "repeat_mode"

        /** Choices for [meteredBitrate] (0 = original). */
        val METERED_BITRATES = listOf(0, 320_000, 256_000, 192_000, 128_000)
    }
}
