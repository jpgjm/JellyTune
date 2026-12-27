package com.example.jellytune.data

import com.example.jellytune.api.AuthenticationResult
import com.example.jellytune.api.JellyfinApi
import com.example.jellytune.api.QuickConnectResult
import com.example.jellytune.log.AppLog

/** Sign-in: user name and password, or Quick Connect (a code approved from another signed-in client). */
class AuthRepository(
    private val api: JellyfinApi,
    private val settings: Settings,
    private val library: LibraryRepository,
) {
    /** Checks the server (GET /System/Info/Public) and returns the normalized URL, the server name and Quick Connect. */
    suspend fun probe(input: String): Probe {
        val url = JellyfinApi.normalizeServerUrl(input)
        require(url.isNotEmpty()) { "Enter the server address." }
        val info = api.publicInfo(url)
        val qc = runCatching { api.quickConnectEnabled(url) }.getOrDefault(false)
        AppLog.i(TAG, "server $url: ${info.serverName} ${info.version}, QuickConnect=$qc")
        settings.lastServerUrl = url
        return Probe(url, info.serverName ?: url, info.version ?: "", qc)
    }

    data class Probe(val url: String, val name: String, val version: String, val quickConnect: Boolean)

    suspend fun signIn(probe: Probe, user: String, password: String) {
        save(probe, api.authenticateByName(probe.url, user.trim(), password))
    }

    suspend fun quickConnectStart(probe: Probe): QuickConnectResult = api.quickConnectInitiate(probe.url)

    /** true once the code was approved and the session is saved. */
    suspend fun quickConnectPoll(probe: Probe, secret: String): Boolean {
        if (!api.quickConnectState(probe.url, secret).authenticated) return false
        save(probe, api.authenticateWithQuickConnect(probe.url, secret))
        return true
    }

    private fun save(probe: Probe, r: AuthenticationResult) {
        val token = r.accessToken ?: error("The server returned no access token.")
        val user = r.user ?: error("The server returned no user.")
        library.clearCache()
        settings.setSession(Session(probe.url, user.id, user.name ?: "", token, probe.name))
    }

    fun signOut() {
        library.clearCache()
        settings.setSession(null)
    }

    private companion object {
        const val TAG = "Auth"
    }
}
