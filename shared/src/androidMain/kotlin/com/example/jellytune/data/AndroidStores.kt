package com.example.jellytune.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.core.content.edit
import com.example.jellytune.log.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** SharedPreferences "settings". */
class PrefsKeyValueStore(context: Context) : KeyValueStore {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String?) = prefs.edit { if (value == null) remove(key) else putString(key, value) }
}

/**
 * Metered = the default network lacks NET_CAPABILITY_NOT_METERED (ConnectivityManager's default network
 * callback). Starts as not metered until the first callback.
 */
class AndroidNetworkStatus(context: Context) : NetworkStatus {
    private val _metered = MutableStateFlow(false)
    override val isMetered: StateFlow<Boolean> = _metered

    init {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val m = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                if (m != _metered.value) AppLog.i("Network", "NET_CAPABILITY_NOT_METERED=${!m}")
                _metered.value = m
            }
        })
    }
}
