package com.example.jellytune.download

import com.example.jellytune.data.Settings
import com.example.jellytune.log.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What Settings shows for "Save to". */
data class SaveDestState(
    val kind: String = Settings.SAVE_DEST_DEFAULT,
    val defaultPath: String = "",
    /** Name of the picked folder (null when none was picked). */
    val customName: String? = null,
    /** Real path of the picked folder; null when it can't be used. */
    val customPath: String? = null,
) {
    val isCustom: Boolean get() = kind == Settings.SAVE_DEST_CUSTOM
    val customUnusable: Boolean get() = customName != null && customPath == null

    /** The folder downloads go to now; null when Custom is selected but can't be used. */
    val currentPath: String? get() = if (isCustom) customPath else defaultPath
}

/**
 * "Save to" (Default / Custom), the same rules as FarSend: when Custom is selected but can't be used,
 * [target] returns [TargetResult.Unavailable] and the download fails with that reason; Settings shows the
 * folder as "can't access" until it is picked again or Default is chosen. Nothing goes to Default silently.
 */
class SaveDestController(
    private val settings: Settings,
    val access: SaveFolderAccess,
) {
    private val _state = MutableStateFlow(build())
    val state: StateFlow<SaveDestState> = _state.asStateFlow()

    private fun build(): SaveDestState {
        val token = settings.saveDestToken.value
        return SaveDestState(
            kind = settings.saveDestKind.value,
            defaultPath = access.defaultPath,
            customName = token?.let { access.customName(it) },
            customPath = token?.let { access.customPath(it) },
        )
    }

    /** Re-reads the folders (after the app comes back to the front). */
    fun refresh() {
        _state.value = build()
    }

    fun selectDefault() {
        settings.setSaveDestKind(Settings.SAVE_DEST_DEFAULT)
        refresh()
        AppLog.i(TAG, "save to: default ${access.defaultPath}")
    }

    /** Switches back to the already picked folder (only offered when it can be used). */
    fun selectCustom() {
        settings.setSaveDestKind(Settings.SAVE_DEST_CUSTOM)
        refresh()
        AppLog.i(TAG, "save to: custom ${_state.value.customPath}")
    }

    /** A folder was picked: remember it and switch to it. */
    fun setCustomFolder(token: String) {
        access.onCustomReplaced(settings.saveDestToken.value, token)
        settings.setSaveDestToken(token)
        settings.setSaveDestKind(Settings.SAVE_DEST_CUSTOM)
        refresh()
        AppLog.i(TAG, "save to: picked ${_state.value.customPath ?: access.customName(token)}")
    }

    fun target(): TargetResult {
        if (settings.saveDestKind.value != Settings.SAVE_DEST_CUSTOM) {
            return TargetResult.Ready(access.defaultTarget(), Settings.SAVE_DEST_DEFAULT, null)
        }
        val token = settings.saveDestToken.value
            ?: return TargetResult.Unavailable(NOT_PICKED).also { AppLog.w(TAG, "custom selected but no folder") }
        val target = access.customTarget(token)
        if (target == null) {
            val name = access.customName(token)
            AppLog.w(TAG, "custom folder can't be used: $name")
            refresh()
            return TargetResult.Unavailable(unusable(name))
        }
        return TargetResult.Ready(target, Settings.SAVE_DEST_CUSTOM, token)
    }

    companion object {
        private const val TAG = "SaveDest"
        const val NOT_PICKED = "No folder is picked for \"Save to\". Pick one in Settings or choose Default."
        fun unusable(name: String) =
            "Can't access \"$name\". Pick the folder again in Settings or choose Default."
    }
}
