package com.example.jellytune.data.device

import android.os.Build

/** Device information on one line, for the start-up log and Settings (no device identifiers). */
object DeviceBuildInfo {
    val deviceInfo: String
        get() = "Model=${Build.MODEL} Device=${Build.DEVICE} Android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) " +
            "Manufacturer=${Build.MANUFACTURER} Brand=${Build.BRAND} Board=${Build.BOARD} Display=${Build.DISPLAY} Id=${Build.ID}"
}
