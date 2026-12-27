package com.example.jellytune.ui.logs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.jellytune.log.AppLog
import com.example.jellytune.log.LogEntry
import com.example.jellytune.log.LogLevel
import com.example.jellytune.resources.Res
import com.example.jellytune.resources.ic_arrow_back
import com.example.jellytune.ui.components.TooltipIconButton
import com.example.jellytune.ui.writePlainText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LogUiState(val minLevel: LogLevel = LogLevel.DEBUG, val entries: List<LogEntry> = emptyList())

class LogViewModel : ViewModel() {
    private val minLevel = MutableStateFlow(LogLevel.DEBUG)
    val uiState: StateFlow<LogUiState> = combine(minLevel, AppLog.entries) { level, all -> LogUiState(level, all.filter { it.level >= level }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LogUiState())

    fun setMinLevel(level: LogLevel) {
        minLevel.value = level
    }

    fun snapshot(): String = AppLog.snapshot(minLevel.value)
    fun clear() = AppLog.clear()
}

/** In-app log with a level filter, Copy and Clear. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(viewModel: LogViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Logs") },
                navigationIcon = { TooltipIconButton(Res.drawable.ic_arrow_back, "Back", onBack) },
                actions = {
                    TextButton(onClick = { val t = viewModel.snapshot(); scope.launch { clipboard.writePlainText(t) } }) { Text("Copy") }
                    TextButton(onClick = viewModel::clear) { Text("Clear") }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LogLevel.entries.forEach { level ->
                    FilterChip(selected = state.minLevel == level, onClick = { viewModel.setMinLevel(level) }, label = { Text(level.name) })
                }
            }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                items(state.entries) { e -> Text(e.line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            }
        }
    }
}
