package com.example.jellytune.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.jellytune.AppGraph
import com.example.jellytune.data.Session
import com.example.jellytune.data.Settings
import com.example.jellytune.download.SaveDestState
import com.example.jellytune.log.AppLog
import com.example.jellytune.platform.platformDescription
import com.example.jellytune.resources.Res
import com.example.jellytune.resources.ic_arrow_back
import com.example.jellytune.ui.UiHooks
import com.example.jellytune.ui.components.TooltipIconButton
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class SettingsUiState(
    val session: Session? = null,
    val saveDest: SaveDestState = SaveDestState(),
    val meteredBitrate: Int = 0,
    val downloadedCount: Int = 0,
    val deviceInfo: String = "",
)

class SettingsViewModel(private val graph: AppGraph) : ViewModel() {
    val uiState: StateFlow<SettingsUiState> = combine(
        graph.settings.session, graph.saveDest.state, graph.settings.meteredBitrate, graph.downloads.state,
    ) { s, d, b, dl -> SettingsUiState(s, d, b, dl.records.size, platformDescription()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState(deviceInfo = platformDescription()))

    val customToken: String? get() = graph.settings.saveDestToken.value

    fun refresh() = graph.downloads.refreshAvailability()
    fun selectDefault() = graph.saveDest.selectDefault()
    fun selectCustom() = graph.saveDest.selectCustom()
    fun setCustomFolder(token: String) {
        graph.saveDest.setCustomFolder(token)
        graph.downloads.refreshAvailability()
    }
    fun setMeteredBitrate(b: Int) = graph.settings.setMeteredBitrate(b)

    fun signOut() {
        AppLog.i(TAG, "sign out")
        graph.auth.signOut()
    }

    private companion object {
        const val TAG = "SettingsVM"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel, hooks: UiHooks, onBack: () -> Unit, onOpenLogs: () -> Unit) {
    val s by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Settings") }, navigationIcon = { TooltipIconButton(Res.drawable.ic_arrow_back, "Back", onBack) })
        },
    ) { inner ->
        Column(
            Modifier.padding(inner).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Section("Account") {
                val session = s.session
                if (session != null) {
                    Text(session.userName, style = MaterialTheme.typography.titleMedium)
                    Text("${session.serverName} · ${session.serverUrl}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = viewModel::signOut) { Text("Sign out") }
                    Text(
                        "Downloaded tracks stay on this device after signing out.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SaveToSection(s.saveDest, s.downloadedCount, hooks, viewModel)
            Section("Streaming on metered networks") {
                Text(
                    "Mobile data and other metered networks use this limit. The server transcodes to MP3 above it. Wi-Fi always streams the original.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Settings.METERED_BITRATES.forEach { b ->
                    RadioRow(if (b == 0) "Original quality" else "${b / 1000} kbps", s.meteredBitrate == b) { viewModel.setMeteredBitrate(b) }
                }
            }
            Section("About") {
                Text(s.deviceInfo, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onOpenLogs) { Text("Logs") }
            }
        }
    }
}

@Composable
private fun SaveToSection(d: SaveDestState, downloadedCount: Int, hooks: UiHooks, viewModel: SettingsViewModel) {
    Section("Save to") {
        Text(
            "Downloaded tracks are saved as the original files. $downloadedCount downloaded.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        RadioRow("Default", !d.isCustom, d.defaultPath) { viewModel.selectDefault() }
        val customName = d.customName
        if (customName != null) {
            RadioRow(
                customName,
                d.isCustom,
                if (d.customUnusable) "Can't access this folder. Pick it again or choose Default." else d.customPath,
                error = d.customUnusable,
                enabled = !d.customUnusable,
            ) { viewModel.selectCustom() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { hooks.pickSaveFolder { viewModel.setCustomFolder(it) } }) {
                Text(if (customName == null) "Pick a folder" else "Pick another folder")
            }
            OutlinedButton(onClick = { hooks.openSaveFolder(d, viewModel.customToken) }, enabled = d.currentPath != null) {
                Text(hooks.openFolderLabel)
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun RadioRow(
    label: String,
    selected: Boolean,
    detail: String? = null,
    error: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Column(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
