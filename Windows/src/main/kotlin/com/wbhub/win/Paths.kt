package com.wbhub.win

import java.io.File

/**
 * Where this install keeps its files.
 *
 * Windows has no app-private directory the way Android does, so the equivalent
 * is the per-user roaming profile: `%APPDATA%\WorkBuddyHub`. Nothing outside
 * this directory is written, and the directory is created on first use.
 */
object Paths {

    val home: File by lazy {
        val base = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
            ?: System.getProperty("user.home")
        File(base, "WorkBuddyHub").apply { mkdirs() }
    }

    /** Credential files, one per build. */
    val data: File by lazy { home.apply { mkdirs() } }

    /** The rotating log. */
    val log: File by lazy { File(home, "hub.log") }

    /** The settings file shared by the window, the tray, and the bridge. */
    val settings: File by lazy { File(home, "settings.properties") }

    /** The certificate files the HTTPS listener presents. */
    val tls: File by lazy { File(home, "tls").apply { mkdirs() } }

    fun resolve(name: String): File = File(data, name)
}
