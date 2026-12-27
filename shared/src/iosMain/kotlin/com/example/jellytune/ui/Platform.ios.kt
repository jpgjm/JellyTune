package com.example.jellytune.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard

@Composable
actual fun platformColorScheme(dark: Boolean): ColorScheme? = null

@OptIn(ExperimentalComposeUiApi::class)
actual suspend fun Clipboard.writePlainText(text: String) = setClipEntry(ClipEntry.withPlainText(text))

@OptIn(ExperimentalComposeUiApi::class)
actual suspend fun Clipboard.readPlainText(): String? = getClipEntry()?.getPlainText()
