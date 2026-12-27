package com.example.jellytune.ui

import com.example.jellytune.download.SaveDestState

/** OS operations that need the platform UI (pickers, other apps). ViewModels never hold these. */
interface UiHooks {
    /** Shows the folder picker; [onPicked] gets the token (Android tree URI, Windows path, iOS bookmark). */
    fun pickSaveFolder(onPicked: (String) -> Unit)

    /** Opens the current "Save to" folder in the system file manager. */
    fun openSaveFolder(state: SaveDestState, customToken: String?)

    /** Label of the button that opens the folder ("Open in Files", "Open in File Explorer"). */
    val openFolderLabel: String

    /** Called before playback or a download starts (Android asks for the notification permission once). */
    fun beforeBackgroundWork() {}
}
