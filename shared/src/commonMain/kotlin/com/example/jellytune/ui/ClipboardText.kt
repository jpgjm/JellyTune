package com.example.jellytune.ui

import androidx.compose.ui.platform.Clipboard

/** Puts plain text on the clipboard (ClipEntry is built differently on each platform). */
expect suspend fun Clipboard.writePlainText(text: String)

/** The clipboard's plain text, or null when it holds none. */
expect suspend fun Clipboard.readPlainText(): String?
