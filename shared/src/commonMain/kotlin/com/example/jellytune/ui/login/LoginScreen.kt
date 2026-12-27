package com.example.jellytune.ui.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.jellytune.AppInfo
import com.example.jellytune.resources.Res
import com.example.jellytune.resources.ic_library_music
import org.jetbrains.compose.resources.vectorResource

/** Sign-in: server address → user name and password, or Quick Connect. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(viewModel: LoginViewModel, onOpenLogs: () -> Unit) {
    val s by viewModel.uiState.collectAsStateWithLifecycle()
    // The password stays in this TextFieldState (SecureTextField); the ViewModel gets each change
    val password = rememberTextFieldState()
    LaunchedEffect(password) { snapshotFlow { password.text.toString() }.collect(viewModel::setPassword) }
    Scaffold(topBar = { TopAppBar(title = { Text(AppInfo.NAME) }, actions = { TextButton(onClick = onOpenLogs) { Text("Logs") } }) }) { inner ->
        Column(
            Modifier.padding(inner).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(vectorResource(Res.drawable.ic_library_music), null, tint = MaterialTheme.colorScheme.primary)
            if (s.busy) LinearProgressIndicator(Modifier.widthIn(max = 480.dp).fillMaxWidth())
            val server = s.server
            if (server == null) {
                Text("Connect to your Jellyfin server", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = s.serverInput,
                    onValueChange = viewModel::setServerInput,
                    label = { Text("Server address") },
                    placeholder = { Text("http://192.168.1.10:8096") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                )
                Button(onClick = viewModel::connect, enabled = !s.busy && s.serverInput.isNotBlank()) { Text("Connect") }
            } else {
                Text(server.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${server.url}${if (server.version.isNotEmpty()) " · Jellyfin ${server.version}" else ""}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val code = s.quickConnectCode
                if (code != null) {
                    Text("Enter this code in Quick Connect on a signed-in device:", style = MaterialTheme.typography.bodyMedium)
                    Text(code, style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
                    LinearProgressIndicator(Modifier.widthIn(max = 240.dp).fillMaxWidth())
                    TextButton(onClick = viewModel::cancelQuickConnect) { Text("Cancel") }
                } else {
                    OutlinedTextField(
                        value = s.userName,
                        onValueChange = viewModel::setUserName,
                        label = { Text("User name") },
                        singleLine = true,
                        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                    )
                    OutlinedSecureTextField(
                        state = password,
                        label = { Text("Password") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                    )
                    Button(onClick = viewModel::signIn, enabled = !s.busy && s.userName.isNotBlank()) { Text("Sign in") }
                    if (server.quickConnect) {
                        OutlinedButton(onClick = viewModel::startQuickConnect, enabled = !s.busy) { Text("Use Quick Connect") }
                    }
                }
                TextButton(onClick = viewModel::changeServer) { Text("Change server") }
            }
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
