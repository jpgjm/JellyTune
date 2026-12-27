package com.example.jellytune.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import java.awt.datatransfer.StringSelection

@Composable
actual fun platformColorScheme(dark: Boolean): ColorScheme? = null

@OptIn(ExperimentalComposeUiApi::class)
actual suspend fun Clipboard.writePlainText(text: String) = setClipEntry(ClipEntry(StringSelection(text)))

/** On desktop the ClipEntry wraps an AWT Transferable. */
@OptIn(ExperimentalComposeUiApi::class)
actual suspend fun Clipboard.readPlainText(): String? {
    val t = getClipEntry()?.nativeClipEntry as? java.awt.datatransfer.Transferable ?: return null
    val flavor = java.awt.datatransfer.DataFlavor.stringFlavor
    return if (t.isDataFlavorSupported(flavor)) t.getTransferData(flavor) as? String else null
}
