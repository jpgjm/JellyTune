package com.example.jellytune.ui

import android.content.ClipData
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalContext

/** Dynamic colors from the wallpaper (Android 12+; minSdk is 36). */
@Composable
actual fun platformColorScheme(dark: Boolean): ColorScheme? {
    val ctx = LocalContext.current
    return if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
}

actual suspend fun Clipboard.writePlainText(text: String) =
    setClipEntry(ClipEntry(ClipData.newPlainText("text", text)))

actual suspend fun Clipboard.readPlainText(): String? =
    getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
