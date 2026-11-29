package com.wbhub.win

import java.io.File

/**
 * The Windows sign-in autostart entry.
 *
 * Windows keeps these in one registry key per user, so the program can register
 * itself without an installer and without administrator rights. The command it
 * registers is its own launcher, which for a packaged build is the one jpackage
 * generated, so the entry starts the program the same way a double-click does.
 */
object Autostart {

    private const val KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val VALUE = "WorkBuddyHub"

    /**
     * The command line to register.
     *
     * `--tray` is passed because the point of autostart is the endpoint
     * answering, not a window appearing over whatever is already on screen.
     */
    fun command(): String {
        // jpackage sets this property inside the launcher it generates; without
        // it the program is running from a jar, and java itself is the answer.
        System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }?.let {
            return "\"$it\" --tray"
        }
        val java = ProcessHandle.current().info().command().orElse("javaw.exe")
        val entry = System.getProperty("java.class.path")
            .split(File.pathSeparator)
            .firstOrNull { it.endsWith(".jar") }
        return if (entry != null) "\"$java\" -jar \"$entry\" --tray" else "\"$java\" --tray"
    }

    /** Whether the entry is present, whatever it points at. */
    fun isEnabled(): Boolean = runCatching {
        ProcessBuilder("reg", "query", KEY, "/v", VALUE)
            .redirectErrorStream(true)
            .start()
            .waitFor() == 0
    }.getOrDefault(false)

    /** Adds or removes the entry; returns whether the change took effect. */
    fun apply(enabled: Boolean): Boolean = runCatching {
        val process = if (enabled) {
            ProcessBuilder("reg", "add", KEY, "/v", VALUE, "/t", "REG_SZ", "/d", command(), "/f")
        } else {
            ProcessBuilder("reg", "delete", KEY, "/v", VALUE, "/f")
        }
        process.redirectErrorStream(true).start().waitFor() == 0
    }.onFailure { Log.w("WBHub", "cannot update the autostart entry", it) }.getOrDefault(false)
}
