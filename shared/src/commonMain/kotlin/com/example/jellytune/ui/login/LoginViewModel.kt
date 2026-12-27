package com.example.jellytune.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.jellytune.data.AuthRepository
import com.example.jellytune.data.Settings
import com.example.jellytune.log.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LoginUiState(
    val serverInput: String = "",
    /** Set once the server answered GET /System/Info/Public. */
    val server: AuthRepository.Probe? = null,
    val userName: String = "",
    val password: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    /** The Quick Connect code to enter in another signed-in client; null when not started. */
    val quickConnectCode: String? = null,
)

class LoginViewModel(private val auth: AuthRepository, settings: Settings) : ViewModel() {
    private val _uiState = MutableStateFlow(LoginUiState(serverInput = settings.lastServerUrl))
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()
    private var quickConnectJob: Job? = null

    fun setServerInput(v: String) = _uiState.update { it.copy(serverInput = v, error = null) }
    fun setUserName(v: String) = _uiState.update { it.copy(userName = v, error = null) }
    fun setPassword(v: String) = _uiState.update { it.copy(password = v, error = null) }

    /** Back to the server address. */
    fun changeServer() {
        quickConnectJob?.cancel()
        _uiState.update { it.copy(server = null, quickConnectCode = null, error = null) }
    }

    fun connect() = work("connect") {
        val probe = auth.probe(_uiState.value.serverInput)
        _uiState.update { it.copy(server = probe, serverInput = probe.url) }
    }

    fun signIn() {
        val s = _uiState.value
        val probe = s.server ?: return
        work("sign in") { auth.signIn(probe, s.userName, s.password) }
    }

    /** POST /QuickConnect/Initiate, then polls every 3 s until the code is approved. */
    fun startQuickConnect() {
        val probe = _uiState.value.server ?: return
        quickConnectJob?.cancel()
        quickConnectJob = viewModelScope.launch {
            try {
                val r = auth.quickConnectStart(probe)
                _uiState.update { it.copy(quickConnectCode = r.code, error = null) }
                AppLog.i(TAG, "Quick Connect code ${r.code}")
                while (!auth.quickConnectPoll(probe, r.secret)) delay(3_000)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.w(TAG, "Quick Connect: $e")
                _uiState.update { it.copy(quickConnectCode = null, error = message(e)) }
            }
        }
    }

    fun cancelQuickConnect() {
        quickConnectJob?.cancel()
        _uiState.update { it.copy(quickConnectCode = null) }
    }

    private fun work(what: String, block: suspend () -> Unit) {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.w(TAG, "$what: $e")
                _uiState.update { it.copy(error = message(e)) }
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    private fun message(e: Throwable): String = when {
        e is com.example.jellytune.api.ApiException && e.status == 401 -> "Wrong user name or password."
        e is com.example.jellytune.api.ApiException -> e.message ?: "The server returned an error."
        e is IllegalArgumentException -> e.message ?: "Check the address."
        else -> "Can't reach the server: ${e.message ?: e::class.simpleName}"
    }

    private companion object {
        const val TAG = "LoginVM"
    }
}
