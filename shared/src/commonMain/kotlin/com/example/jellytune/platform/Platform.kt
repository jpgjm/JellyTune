package com.example.jellytune.platform

/**
 * One line with the OS, its version and the device (model, build). Logged at start-up and shown in Settings,
 * so a log or a screenshot tells which device and OS version it came from. No device identifiers.
 */
expect fun platformDescription(): String

/** Forwards a log line to the platform's own log (Logcat / stdout). */
expect fun platformLog(level: String, tag: String, message: String)

/** Wall clock in milliseconds. */
expect fun currentTimeMillis(): Long
