package com.example.jellytune.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

/** Dynamic colors on Android; the default M3 colors elsewhere (null). */
@Composable
expect fun platformColorScheme(dark: Boolean): ColorScheme?

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = platformColorScheme(dark) ?: if (dark) darkColorScheme() else lightColorScheme()
    MaterialExpressiveTheme(colorScheme = scheme, content = content)
}
