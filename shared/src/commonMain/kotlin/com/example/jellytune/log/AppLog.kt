package com.example.jellytune.log

import com.example.jellytune.platform.platformLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class LogLevel { DEBUG, INFO, WARN, ERROR }

data class LogEntry(val level: LogLevel, val tag: String, val message: String) {
    val line: String get() = "${level.name.first()} $tag: $message"
}

/**
 * In-app log: viewable and copyable on every platform (iOS has no console without a Mac).
 * Keeps the last [MAX] entries in memory and forwards each line to the platform log.
 */
object AppLog {
    private const val MAX = 3000
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries

    fun d(tag: String, message: String) = add(LogLevel.DEBUG, tag, message)
    fun i(tag: String, message: String) = add(LogLevel.INFO, tag, message)
    fun w(tag: String, message: String) = add(LogLevel.WARN, tag, message)
    fun e(tag: String, message: String) = add(LogLevel.ERROR, tag, message)

    fun clear() = _entries.update { emptyList() }

    fun snapshot(minLevel: LogLevel): String =
        _entries.value.filter { it.level >= minLevel }.joinToString("\n") { it.line }

    private fun add(level: LogLevel, tag: String, message: String) {
        platformLog(level.name, tag, message)
        _entries.update { (it + LogEntry(level, tag, message)).takeLast(MAX) }
    }
}
