package com.wbhub.linux.tui

import java.io.File
import java.io.RandomAccessFile

/**
 * The controlling terminal, opened directly.
 *
 * Everything here goes through `/dev/tty` rather than stdin/stdout: the TUI has
 * to work when the process was started with its streams redirected (from a
 * systemd unit, or a shell pipeline), and the terminal is the thing a person is
 * actually looking at.
 *
 * Raw mode is entered with `stty` because the JDK has no API for it — Java's
 * console support assumes cooked input, and a TUI that waits for a newline
 * before it sees a key press is not a TUI.
 */
object Term {

    private var tty: RandomAccessFile? = null
    private var saved: String? = null

    var rows: Int = 24
        private set
    var cols: Int = 80
        private set

    private var measuredAt = 0L

    /** Whether a real terminal was found and put into raw mode. */
    val interactive: Boolean get() = tty != null

    /**
     * Opens the terminal and enters raw mode.
     *
     * `min 0 time 1` is what makes the read a clock as well as a reader: a read
     * returns within a tenth of a second even when nothing was typed, so the
     * render loop can tick without a second thread.
     */
    fun open(): Boolean {
        val device = File("/dev/tty")
        if (!device.exists()) return false
        val handle = runCatching { RandomAccessFile(device, "rw") }.getOrNull() ?: return false
        tty = handle
        saved = runCatching { stty("-g")?.trim()?.ifEmpty { null } }.getOrNull()
        if (stty("raw -echo min 0 time 1") == null) {
            // A terminal that refuses raw mode is not one this UI can drive;
            // leaving it half-configured would be worse than not starting.
            close()
            return false
        }
        measure(force = true)
        write("\u001b[?1049h\u001b[?25l\u001b[2J")
        return true
    }

    /** Restores the terminal to the state it was found in. */
    fun close() {
        val handle = tty ?: return
        runCatching { write("\u001b[0m\u001b[?25h\u001b[?1049l") }
        saved?.let { runCatching { stty(it) } }
        runCatching { handle.close() }
        tty = null
        saved = null
    }

    fun write(text: String) {
        val handle = tty ?: return
        runCatching { handle.write(text.toByteArray(Charsets.UTF_8)) }
    }

    fun flush() = Unit

    /**
     * Re-reads the window size, at most a few times a second.
     *
     * A terminal resize arrives as SIGWINCH, which the JVM does not expose, so
     * the size is polled instead. Spawning `stty` costs a millisecond, which is
     * fine a few times a second and wasteful at sixty.
     */
    fun measure(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - measuredAt < 400) return
        measuredAt = now
        val reported = runCatching { stty("size")?.trim() }.getOrNull()
        if (!reported.isNullOrEmpty()) {
            val parts = reported.split(" ").mapNotNull { it.toIntOrNull() }
            if (parts.size == 2 && parts[0] > 0 && parts[1] > 0) {
                rows = parts[0]
                cols = parts[1]
                return
            }
        }
        rows = System.getenv("LINES")?.toIntOrNull() ?: rows
        cols = System.getenv("COLUMNS")?.toIntOrNull() ?: cols
    }

    /**
     * Reads one key, or null when nothing arrived in time.
     *
     * The byte-level parsing is unavoidable: an escape sequence is a small
     * grammar, and the JDK offers no reader that speaks it.
     */
    fun readKey(): Key? {
        val handle = tty ?: return null
        val first = runCatching { handle.read() }.getOrNull() ?: return null
        if (first < 0) return null
        return when (first) {
            0x1B -> readEscape(handle)
            0x0D, 0x0A -> Key.Special(Nav.ENTER)
            0x09 -> Key.Special(Nav.TAB)
            0x7F, 0x08 -> Key.Special(Nav.BACKSPACE)
            in 0x00..0x1F -> Key.Ctrl((first + 0x60).toChar())
            else -> readUtf8(handle, first)
        }
    }

    /** Parses what follows an ESC: a CSI sequence, an SS3 sequence, or a bare ESC. */
    private fun readEscape(handle: RandomAccessFile): Key {
        val next = runCatching { handle.read() }.getOrNull() ?: return Key.Special(Nav.ESC)
        // A lone ESC is what a timeout looks like here, because the read
        // returns -1 rather than blocking for the rest of a sequence.
        if (next < 0) return Key.Special(Nav.ESC)
        return when (next.toChar()) {
            '[' -> readCsi(handle)
            'O' -> readSs3(handle)
            // Alt+<key>: reported as the key itself, since no binding uses Alt.
            else -> Key.Special(Nav.ESC)
        }
    }

    private fun readCsi(handle: RandomAccessFile): Key {
        val params = StringBuilder()
        var final = 0
        while (true) {
            val b = runCatching { handle.read() }.getOrNull() ?: break
            if (b < 0) break
            val c = b.toChar()
            if (c in '0'..'9' || c == ';' || c == '?') {
                params.append(c)
                continue
            }
            final = b
            break
        }
        val body = params.toString().trimStart('?')
        val first = body.substringBefore(';').toIntOrNull() ?: 0
        return when (final.toChar()) {
            'A' -> Key.Special(Nav.UP)
            'B' -> Key.Special(Nav.DOWN)
            'C' -> Key.Special(Nav.RIGHT)
            'D' -> Key.Special(Nav.LEFT)
            'H' -> Key.Special(Nav.HOME)
            'F' -> Key.Special(Nav.END)
            'Z' -> Key.Special(Nav.BTAB)
            '~' -> when (first) {
                1, 7 -> Key.Special(Nav.HOME)
                2 -> Key.Special(Nav.INS)
                3 -> Key.Special(Nav.DEL)
                4, 8 -> Key.Special(Nav.END)
                5 -> Key.Special(Nav.PGUP)
                6 -> Key.Special(Nav.PGDN)
                else -> Key.Special(Nav.ESC)
            }
            else -> Key.Special(Nav.ESC)
        }
    }

    private fun readSs3(handle: RandomAccessFile): Key {
        val b = runCatching { handle.read() }.getOrNull() ?: return Key.Special(Nav.ESC)
        if (b < 0) return Key.Special(Nav.ESC)
        return when (b.toChar()) {
            'A' -> Key.Special(Nav.UP)
            'B' -> Key.Special(Nav.DOWN)
            'C' -> Key.Special(Nav.RIGHT)
            'D' -> Key.Special(Nav.LEFT)
            'H' -> Key.Special(Nav.HOME)
            'F' -> Key.Special(Nav.END)
            else -> Key.Special(Nav.ESC)
        }
    }

    /** Completes a UTF-8 sequence whose first byte is [first]. */
    private fun readUtf8(handle: RandomAccessFile, first: Int): Key {
        val extra = when {
            first and 0xE0 == 0xC0 -> 1
            first and 0xF0 == 0xE0 -> 2
            first and 0xF8 == 0xF0 -> 3
            else -> return Key.Ch(first.toChar())
        }
        val bytes = IntArray(extra)
        for (i in 0 until extra) {
            val b = runCatching { handle.read() }.getOrNull() ?: return Key.Ch('?')
            if (b < 0) return Key.Ch('?')
            bytes[i] = b
        }
        var code = when (extra) {
            1 -> first and 0x1F
            2 -> first and 0x0F
            else -> first and 0x07
        }
        for (b in bytes) code = (code shl 6) or (b and 0x3F)
        return Key.Ch(Character.toChars(code).firstOrNull() ?: '?')
    }

    /**
     * Runs one `stty` subcommand against the terminal.
     *
     * `-F` is the GNU spelling; the BSD one is `-f`, and both are tried because
     * this build is meant to run on whichever Linux is in front of the user.
     */
    private fun stty(arguments: String): String? {
        for (flag in listOf("-F", "-f")) {
            val text = runCatching {
                val process = ProcessBuilder("sh", "-c", "stty $flag /dev/tty $arguments 2>/dev/null")
                    .redirectErrorStream(true)
                    .start()
                val out = process.inputStream.bufferedReader().readText()
                process.waitFor()
                if (process.exitValue() == 0) out else null
            }.getOrNull()
            if (text != null) return text
        }
        return null
    }
}

/** The keys this interface reacts to. */
sealed class Key {
    data class Ch(val c: Char) : Key()
    data class Ctrl(val c: Char) : Key()
    data class Special(val nav: Nav) : Key()

    /** Whether the key is a printable character, i.e. something a field accepts. */
    val printable: Char?
        get() = (this as? Ch)?.c
}

/** Non-character keys, named rather than numbered. */
enum class Nav {
    UP, DOWN, LEFT, RIGHT,
    HOME, END, PGUP, PGDN,
    DEL, INS,
    TAB, BTAB,
    ENTER, ESC, BACKSPACE,
}
