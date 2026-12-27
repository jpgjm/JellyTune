package com.example.jellytune.data

import com.example.jellytune.log.AppLog
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import platform.Foundation.*
import platform.Network.*
import platform.darwin.*

class IosKeyValueStore : KeyValueStore {
    private val d = NSUserDefaults.standardUserDefaults
    override fun getString(key: String): String? = d.stringForKey(key)
    override fun putString(key: String, value: String?) {
        if (value == null) d.removeObjectForKey(key) else d.setObject(value, key)
    }
}

/** Documents in Library/Application Support/documents (written atomically by Foundation). */
@OptIn(ExperimentalForeignApi::class)
class IosDocumentStore(private val dir: String) : DocumentStore {
    override fun read(name: String): String? =
        NSString.stringWithContentsOfFile("$dir/$name", NSUTF8StringEncoding, null)

    override fun write(name: String, text: String) {
        NSFileManager.defaultManager.createDirectoryAtPath(dir, true, null, null)
        @Suppress("CAST_NEVER_SUCCEEDS")
        val ok = (NSString.create(string = text)).writeToFile("$dir/$name", true, NSUTF8StringEncoding, null)
        if (!ok) AppLog.e("Documents", "can't save $name")
    }
}

/** NWPathMonitor: metered = the current path is expensive (cellular, Personal Hotspot). */
class IosNetworkStatus : NetworkStatus {
    private val _metered = MutableStateFlow(false)
    override val isMetered: StateFlow<Boolean> = _metered
    private val monitor = nw_path_monitor_create()

    init {
        nw_path_monitor_set_update_handler(monitor) { path ->
            val m = nw_path_is_expensive(path)
            if (m != _metered.value) AppLog.i("Network", "NWPath isExpensive=$m")
            _metered.value = m
        }
        nw_path_monitor_set_queue(monitor, dispatch_get_main_queue())
        nw_path_monitor_start(monitor)
    }
}
