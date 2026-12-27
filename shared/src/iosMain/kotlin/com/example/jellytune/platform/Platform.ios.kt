package com.example.jellytune.platform

import platform.Foundation.*
import platform.UIKit.*

/** iOS version, build and device model (UIDevice, NSProcessInfo). No identifiers. */
actual fun platformDescription(): String {
    val d = UIDevice.currentDevice
    return "${d.systemName} ${d.systemVersion} (${NSProcessInfo.processInfo.operatingSystemVersionString}), ${d.model}"
}

// stdout reaches the device console; the in-app log screen is the main way to read logs without a Mac
actual fun platformLog(level: String, tag: String, message: String) = println("$level $tag: $message")

actual fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()
