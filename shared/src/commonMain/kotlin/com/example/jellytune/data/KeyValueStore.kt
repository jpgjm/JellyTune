package com.example.jellytune.data

/** Small string settings (SharedPreferences on Android, a properties file on desktop, NSUserDefaults on iOS). */
interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
}

/** In-memory store (tests). */
class MemoryKeyValueStore : KeyValueStore {
    private val map = mutableMapOf<String, String>()
    override fun getString(key: String): String? = map[key]
    override fun putString(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
}

/**
 * Larger documents (the download list, the queue). One file per name in the app's private storage.
 * Writes go through a temporary file so a crash while writing keeps the previous content.
 */
interface DocumentStore {
    fun read(name: String): String?
    fun write(name: String, text: String)
}

class MemoryDocumentStore : DocumentStore {
    private val map = mutableMapOf<String, String>()
    override fun read(name: String): String? = map[name]
    override fun write(name: String, text: String) {
        map[name] = text
    }
}
