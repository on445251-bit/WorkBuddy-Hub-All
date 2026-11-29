package com.wbhub.win

import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Every user-facing setting, in one place.
 *
 * The Android build spread these over a preferences object read from each
 * screen; here they live behind one class so a change can be announced. The
 * bridge reads them on every restart, and the window re-renders on the same
 * signal, so a toggle and the listener can never disagree.
 */
class Settings(private val prefs: Prefs) {

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** Called after any value changes, so the UI can re-read what it shows. */
    fun observe(listener: () -> Unit) {
        listeners += listener
    }

    private fun changed() {
        listeners.forEach { runCatching { it() } }
    }

    // ------------------------------------------------------------------ //
    // Endpoint
    // ------------------------------------------------------------------ //

    /**
     * Port the bridge listens on.
     *
     * Persisted so a restart keeps the chosen port: a client configured against
     * it would otherwise break every time the app is reopened.
     */
    var port: Int
        get() = prefs.getInt(KEY_PORT, DEFAULT_PORT).coerceIn(MIN_PORT, MAX_PORT)
        set(value) {
            prefs.putInt(KEY_PORT, value.coerceIn(MIN_PORT, MAX_PORT))
            changed()
        }

    /**
     * The key local clients present.
     *
     * Stored rather than fixed so a user can rotate it; the default keeps a
     * fresh install usable without visiting this screen.
     */
    var apiKey: String
        get() = prefs.getString(KEY_API_KEY)?.takeIf { it.isNotBlank() } ?: DEFAULT_API_KEY
        set(value) {
            prefs.putString(KEY_API_KEY, value.trim().ifBlank { DEFAULT_API_KEY })
            changed()
        }

    /**
     * The key peers on the local network must present.
     *
     * Separate from the local one on purpose: a key that travels over the
     * network is the one worth being able to change, and keeping it distinct
     * means revoking peer access does not disturb this machine's own clients.
     */
    var lanKey: String
        get() = prefs.getString(KEY_LAN_KEY)?.takeIf { it.isNotBlank() } ?: DEFAULT_LAN_KEY
        set(value) {
            prefs.putString(KEY_LAN_KEY, value.trim())
            changed()
        }

    /**
     * Whether the endpoint is reachable from the local network.
     *
     * Off by default: the endpoint holds a credential, and loopback is the only
     * binding that needs no further trust decision.
     */
    var lanEnabled: Boolean
        get() = prefs.getBoolean(KEY_LAN, false)
        set(value) {
            prefs.putBoolean(KEY_LAN, value)
            changed()
        }

    /**
     * Whether the endpoint also speaks TLS.
     *
     * Off by default. Plain HTTP on loopback is already private to this machine,
     * and a client configured against `http://` keeps working either way — this
     * opens a second listener on the next port rather than changing the first.
     */
    var httpsEnabled: Boolean
        get() = prefs.getBoolean(KEY_HTTPS, false)
        set(value) {
            prefs.putBoolean(KEY_HTTPS, value)
            changed()
        }

    /**
     * Whether a client asking for a single response gets one.
     *
     * The upstream has no non-streaming mode, so serving such a client means
     * collecting its stream here. That is off by default because the collection
     * holds the whole answer and delays the first byte until generation ends.
     */
    var aggregateNonStream: Boolean
        get() = prefs.getBoolean(KEY_AGGREGATE, false)
        set(value) {
            prefs.putBoolean(KEY_AGGREGATE, value)
            changed()
        }

    /** Whether the Anthropic Messages dialect is served. */
    var formatAnthropic: Boolean
        get() = prefs.getBoolean(KEY_FORMAT_ANTHROPIC, false)
        set(value) {
            prefs.putBoolean(KEY_FORMAT_ANTHROPIC, value)
            changed()
        }

    /** Whether the OpenAI Responses dialect is served. */
    var formatResponses: Boolean
        get() = prefs.getBoolean(KEY_FORMAT_RESPONSES, false)
        set(value) {
            prefs.putBoolean(KEY_FORMAT_RESPONSES, value)
            changed()
        }

    /**
     * Whether a client's self-identifying system prompt is rewritten.
     *
     * The upstream refuses the identity passages several clients open their
     * instructions with, and a client that sends one cannot be served at all.
     * On by default, because every client this endpoint exists to serve sends
     * one: leaving it off makes the endpoint look broken for exactly those.
     */
    var disguiseIdentity: Boolean
        get() = prefs.getBoolean(KEY_DISGUISE, true)
        set(value) {
            prefs.putBoolean(KEY_DISGUISE, value)
            changed()
        }

    /** Whether the bridge starts by itself when the app launches. */
    var autoStartBridge: Boolean
        get() = prefs.getBoolean(KEY_AUTO_START_BRIDGE, false)
        set(value) {
            prefs.putBoolean(KEY_AUTO_START_BRIDGE, value)
            changed()
        }

    /**
     * Whether a request the upstream refuses is written to disk.
     *
     * A refusal arrives as a sentence with no code in it ("请求被拦截"), and the
     * only way to learn which part of a 20 kB prompt tripped the filter is to
     * look at what was sent. Keeping the last one, overwritten each time, makes
     * that possible without asking anyone to reproduce with a packet capture.
     * On by default for that reason; off is one switch away for anyone who does
     * not want prompts on disk.
     */
    var captureBlocked: Boolean
        get() = prefs.getBoolean(KEY_CAPTURE_BLOCKED, true)
        set(value) {
            prefs.putBoolean(KEY_CAPTURE_BLOCKED, value)
            changed()
        }

    // ------------------------------------------------------------------ //
    // Window and tray
    // ------------------------------------------------------------------ //

    /**
     * Whether closing the window hides it to the tray instead of exiting.
     *
     * On by default: the point of the program is to keep answering while the
     * user works, and a closed window that also stops the endpoint would make
     * the bridge something to keep re-opening.
     */
    var closeToTray: Boolean
        get() = prefs.getBoolean(KEY_CLOSE_TO_TRAY, true)
        set(value) {
            prefs.putBoolean(KEY_CLOSE_TO_TRAY, value)
            changed()
        }

    /** Whether the program is registered to start with Windows. */
    var startWithWindows: Boolean
        get() = prefs.getBoolean(KEY_START_WITH_WINDOWS, false)
        set(value) {
            prefs.putBoolean(KEY_START_WITH_WINDOWS, value)
            changed()
        }

    /** Whether a desktop notification is shown when a login completes. */
    var notifyOnLogin: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_LOGIN, true)
        set(value) {
            prefs.putBoolean(KEY_NOTIFY_LOGIN, value)
            changed()
        }

    // ------------------------------------------------------------------ //
    // History
    // ------------------------------------------------------------------ //

    /**
     * How many call records to keep.
     *
     * A user setting rather than a constant: the records are stored on this
     * machine and their size is the user's to trade against how far back they
     * want to look.
     */
    var callLogLimit: Int
        get() = prefs.getInt(KEY_CALL_LIMIT, DEFAULT_CALL_LIMIT).coerceIn(MIN_CALL_LIMIT, MAX_CALL_LIMIT)
        set(value) {
            prefs.putInt(KEY_CALL_LIMIT, value.coerceIn(MIN_CALL_LIMIT, MAX_CALL_LIMIT))
            changed()
        }

    companion object {
        const val DEFAULT_PORT = 8765

        /** Ports below 1024 need privileges, above 65535 do not exist. */
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535

        const val DEFAULT_API_KEY = "wb-local"
        const val DEFAULT_LAN_KEY = "wb-lan"

        /**
         * Bounds on the call history.
         *
         * The upper end is what a few hundred kilobytes per thousand records
         * buys: large enough to look back weeks, small enough not to be a
         * hidden cost.
         */
        const val MIN_CALL_LIMIT = 100
        const val MAX_CALL_LIMIT = 100_000
        const val DEFAULT_CALL_LIMIT = 500

        private const val KEY_PORT = "port"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_LAN_KEY = "lan_key"
        private const val KEY_LAN = "lan_enabled"
        private const val KEY_HTTPS = "https_enabled"
        private const val KEY_AGGREGATE = "aggregate_non_stream"
        private const val KEY_FORMAT_ANTHROPIC = "format_anthropic"
        private const val KEY_FORMAT_RESPONSES = "format_responses"
        private const val KEY_DISGUISE = "disguise_client_identity"
        private const val KEY_AUTO_START_BRIDGE = "auto_start_bridge"
        private const val KEY_CAPTURE_BLOCKED = "capture_blocked"
        private const val KEY_CLOSE_TO_TRAY = "close_to_tray"
        private const val KEY_START_WITH_WINDOWS = "start_with_windows"
        private const val KEY_NOTIFY_LOGIN = "notify_on_login"
        private const val KEY_CALL_LIMIT = "call_log_limit"
    }
}

/**
 * The addresses a peer on the local network should use.
 *
 * Only addresses of an up, non-loopback interface are reported, and private
 * ones are preferred: a virtual adapter for a VPN or a container bridge is
 * reachable from this machine but usually not from a phone on the same Wi-Fi,
 * so it is listed last rather than first.
 */
object LanAddresses {

    fun current(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { iface -> iface.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
            .map { it.hostAddress.orEmpty() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedBy { if (isPrivate(it)) 0 else 1 }
    }.getOrDefault(emptyList())

    private fun isPrivate(host: String): Boolean {
        val parts = host.split(".").mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return false
        return when {
            parts[0] == 10 -> true
            parts[0] == 192 && parts[1] == 168 -> true
            parts[0] == 172 && parts[1] in 16..31 -> true
            else -> false
        }
    }
}
