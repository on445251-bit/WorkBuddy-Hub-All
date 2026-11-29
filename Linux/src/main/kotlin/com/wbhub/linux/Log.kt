package com.wbhub.linux

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A log that writes to a rotating file and, when one is attached, to the UI.
 *
 * The Android build logged to logcat, which does not exist here; a desktop user
 * has no other way to see why a request failed, so the lines are kept on disk
 * next to the settings and can be opened from the window.
 */
object Log {

    private const val MAX_BYTES = 1L * 1024 * 1024
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val lock = Any()

    @Volatile
    private var file: File? = null

    /** Receives every line as it is written, so the window can show a tail. */
    @Volatile
    var sink: ((String) -> Unit)? = null

    fun attach(target: File) {
        synchronized(lock) {
            file = target
            target.parentFile?.mkdirs()
            // Kept across restarts but bounded: a log that grows without limit
            // is a disk leak on a program that runs for weeks.
            if (target.exists() && target.length() > MAX_BYTES) {
                val previous = File(target.parentFile, target.name + ".1")
                runCatching {
                    if (previous.exists()) previous.delete()
                    target.renameTo(previous)
                }
            }
        }
    }

    fun i(tag: String, message: String) = write("I", tag, message, null)
    fun w(tag: String, message: String) = write("W", tag, message, null)
    fun w(tag: String, message: String, error: Throwable) = write("W", tag, message, error)
    fun e(tag: String, message: String) = write("E", tag, message, null)
    fun e(tag: String, message: String, error: Throwable) = write("E", tag, message, error)

    private fun write(level: String, tag: String, message: String, error: Throwable?) {
        val line = buildString {
            append(stamp.format(Date()))
            append(' ')
            append(level)
            append(' ')
            append(tag)
            append(": ")
            append(message)
            if (error != null) {
                append(" (")
                append(error.javaClass.simpleName)
                append(": ")
                append(error.message.orEmpty().take(300))
                append(')')
            }
        }
        synchronized(lock) {
            val target = file
            if (target != null) {
                runCatching { target.appendText(line + "\n") }
            }
        }
        sink?.invoke(line)
    }
}
