package com.wbhub.linux

import java.io.File

/**
 * Where this install keeps its files.
 *
 * Linux has a convention for this, so it is followed rather than invented:
 * state lives under `$XDG_DATA_HOME` (default `~/.local/share`), which is what
 * a backup or a reset is expected to touch. `WBHUB_HOME` overrides the whole
 * thing, which is what a systemd unit or a container wants.
 *
 * Nothing outside this directory is written.
 */
object Paths {

    /** The install directory; created on first use. */
    val home: File by lazy {
        // The system property wins because `--render` points it at a throwaway
        // directory: a layout preview must not read or write the real settings.
        val fromProperty = System.getProperty("wbhub.home")?.takeIf { it.isNotBlank() }
        val override = System.getenv("WBHUB_HOME")?.takeIf { it.isNotBlank() }
        val base = when {
            fromProperty != null -> File(fromProperty)
            override != null -> File(override)
            else -> {
                val dataHome = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
                    ?: File(System.getProperty("user.home"), ".local/share").absolutePath
                File(dataHome, "workbuddy-hub")
            }
        }
        base.apply { mkdirs() }
    }

    /** Credential files, one per build, plus the call history. */
    val data: File by lazy { home.apply { mkdirs() } }

    /** The rotating log. */
    val log: File by lazy { File(home, "hub.log") }

    /** The settings file shared by the terminal UI, the admin server, and the bridge. */
    val settings: File by lazy { File(home, "settings.properties") }

    /** The certificate files the HTTPS listener presents. */
    val tls: File by lazy { File(home, "tls").apply { mkdirs() } }

    fun resolve(name: String): File = File(data, name)

    /** The directory as a path a shell would accept. */
    val display: String get() = home.absolutePath
}

/**
 * Makes a file readable and writable by its owner only.
 *
 * Several files here hold a token — the saved accounts, the mirrored active
 * account, the settings with the admin token. A default umask leaves them 0644,
 * which on a shared machine means anyone who can log in can read them. The
 * permission is set after every write rather than once at creation, because a
 * write through a fresh file descriptor recreates the file with the umask's
 * mode.
 */
fun File.ownerOnly() {
    runCatching {
        setReadable(false, false)
        setReadable(true, true)
        setWritable(false, false)
        setWritable(true, true)
    }
}

