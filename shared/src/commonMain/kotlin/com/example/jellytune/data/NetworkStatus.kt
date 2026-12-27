package com.example.jellytune.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether the active network is metered (Android: NetworkCapabilities NET_CAPABILITY_NOT_METERED missing;
 * iOS: NWPath.isExpensive; desktop: never). Streaming uses the "metered" bitrate setting while true.
 */
interface NetworkStatus {
    val isMetered: StateFlow<Boolean>
}

class FixedNetworkStatus(metered: Boolean = false) : NetworkStatus {
    override val isMetered: StateFlow<Boolean> = MutableStateFlow(metered)
}
