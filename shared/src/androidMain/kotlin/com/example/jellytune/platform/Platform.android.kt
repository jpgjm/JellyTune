package com.example.jellytune.platform

import android.util.Log
import com.example.jellytune.data.device.DeviceBuildInfo

actual fun platformDescription(): String = DeviceBuildInfo.deviceInfo

actual fun platformLog(level: String, tag: String, message: String) {
    val t = "JT/$tag"
    when (level) {
        "ERROR" -> Log.e(t, message)
        "WARN" -> Log.w(t, message)
        "INFO" -> Log.i(t, message)
        else -> Log.d(t, message)
    }
}
