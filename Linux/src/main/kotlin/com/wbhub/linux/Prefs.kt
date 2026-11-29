package com.wbhub.linux

import java.io.File
import java.util.Properties

/**
 * A small persisted key/value store.
 *
 * The Android build used shared preferences; the equivalent here is a
 * properties file, written on every change so a crash cannot lose a setting the
 * user just made. Reads are served from memory, which is what makes the bridge
 * able to consult it on every request without touching the disk.
 */
class Prefs(private val file: File) {

    private val values = Properties()
    private val lock = Any()

    init {
        runCatching {
            if (file.exists()) file.inputStream().use { values.load(it) }
        }.onFailure { Log.w("WBHub", "cannot read ${file.name}", it) }
    }

    fun getString(key: String, fallback: String? = null): String? =
        synchronized(lock) { values.getProperty(key) } ?: fallback

    /** Whether the key was ever written, as opposed to falling back to a default. */
    fun has(key: String): Boolean =
        synchronized(lock) { values.getProperty(key) != null }

    fun putString(key: String, value: String) {
        synchronized(lock) {
            values.setProperty(key, value)
            persist()
        }
    }

    fun remove(key: String) {
        synchronized(lock) {
            values.remove(key)
            persist()
        }
    }

    fun getBoolean(key: String, fallback: Boolean): Boolean =
        synchronized(lock) { values.getProperty(key) }?.toBooleanStrictOrNull() ?: fallback

    fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())

    fun getInt(key: String, fallback: Int): Int =
        synchronized(lock) { values.getProperty(key) }?.toIntOrNull() ?: fallback

    fun putInt(key: String, value: Int) = putString(key, value.toString())

    fun getLong(key: String, fallback: Long): Long =
        synchronized(lock) { values.getProperty(key) }?.toLongOrNull() ?: fallback

    fun putLong(key: String, value: Long) = putString(key, value.toString())

    fun getFloat(key: String, fallback: Float): Float =
        synchronized(lock) { values.getProperty(key) }?.toFloatOrNull() ?: fallback

    fun putFloat(key: String, value: Float) = putString(key, value.toString())

    /** Writes the whole map; called while the lock is held. */
    private fun persist() {
        runCatching {
            file.parentFile?.mkdirs()
            file.outputStream().use { values.store(it, "WorkBuddy Hub") }
            // Holds the admin token and the endpoint keys.
            file.ownerOnly()
        }.onFailure { Log.w("WBHub", "cannot write ${file.name}", it) }
    }
}
