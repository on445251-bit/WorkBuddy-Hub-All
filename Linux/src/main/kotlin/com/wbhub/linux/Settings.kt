package com.wbhub.linux

import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Every user-facing setting, in one place.
 *
 * The bridge reads these on every restart, the terminal UI re-renders on the
 * change signal, and the admin server re-reads them per request, so a toggle
 * flipped from either front end is seen by both.
 */
class Settings(private val prefs: Prefs) {

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** Called after any value changes, so a front end can re-read what it shows. */
    fun observe(listener: () -> Unit) {
        listeners += listener
    }

    private fun changed() {
        listeners.forEach { runCatching { it() } }
    }

    // ------------------------------------------------------------------ //
    // Migration
    // ------------------------------------------------------------------ //

    /**
     * Moves an install that predates the outward-facing port layout.
     *
     * Those builds listened on 8765/8770 and bound loopback only. The current
     * layout puts the endpoint on 18765 and the admin page on 18770, with the
     * metering gateway owning the outward 8765 — so an install that kept its
     * old numbers would either collide with the gateway or sit on a port the
     * gateway is not pointed at, and the failure would look like "the gateway
     * is broken" rather than "the port never moved".
     *
     * Only values the previous defaults produced are rewritten; a port the
     * operator chose is left alone, because guessing past an explicit choice is
     * how a running deployment gets silently rerouted.
     *
     * Runs once: the marker key records that this install has been migrated.
     */
    fun migrateLegacyDefaults() {
        if (prefs.getBoolean(KEY_MIGRATED, false)) return
        // A port that was never written is simply reading the new default.
        if (prefs.has(KEY_PORT) && prefs.getInt(KEY_PORT, LEGACY_PORT) == LEGACY_PORT) {
            prefs.putInt(KEY_PORT, DEFAULT_PORT)
        }
        if (prefs.has(KEY_ADMIN_PORT) && prefs.getInt(KEY_ADMIN_PORT, LEGACY_ADMIN_PORT) == LEGACY_ADMIN_PORT) {
            prefs.putInt(KEY_ADMIN_PORT, DEFAULT_ADMIN_PORT)
        }
        prefs.putBoolean(KEY_MIGRATED, true)
    }

    // ------------------------------------------------------------------ //
    // Endpoint
    // ------------------------------------------------------------------ //

    /**
     * Port the bridge listens on.
     *
     * Persisted so a restart keeps the chosen port: a client configured against
     * it would otherwise break every time the service is reopened.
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
     * fresh install usable without visiting the settings screen.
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
     * collecting its stream here. Off by default because the collection holds
     * the whole answer and delays the first byte until generation ends.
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

    /** Whether the bridge starts by itself when the service launches. */
    var autoStartBridge: Boolean
        get() = prefs.getBoolean(KEY_AUTO_START_BRIDGE, true)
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
     */
    var captureBlocked: Boolean
        get() = prefs.getBoolean(KEY_CAPTURE_BLOCKED, true)
        set(value) {
            prefs.putBoolean(KEY_CAPTURE_BLOCKED, value)
            changed()
        }

    // ------------------------------------------------------------------ //
    // Online management
    // ------------------------------------------------------------------ //

    /**
     * Whether the admin server runs.
     *
     * On by default, because "manage it from a browser" is half the point of
     * this build; it binds loopback only until [adminLan] is turned on, so the
     * default exposes nothing beyond this machine.
     */
    var adminEnabled: Boolean
        get() = prefs.getBoolean(KEY_ADMIN_ENABLED, true)
        set(value) {
            prefs.putBoolean(KEY_ADMIN_ENABLED, value)
            changed()
        }

    /**
     * Port the admin server listens on.
     *
     * Deliberately not `port + 1`: that is the HTTPS listener's, and two
     * features fighting over one port is a failure the user would have to
     * diagnose from a bind error.
     */
    var adminPort: Int
        get() = prefs.getInt(KEY_ADMIN_PORT, DEFAULT_ADMIN_PORT).coerceIn(MIN_PORT, MAX_PORT)
        set(value) {
            prefs.putInt(KEY_ADMIN_PORT, value.coerceIn(MIN_PORT, MAX_PORT))
            changed()
        }

    /**
     * Whether the admin server is reachable from the local network.
     *
     * Off by default. Turning it on is a deliberate act: the admin API can
     * start the endpoint and read the account list, so it is one step more
     * powerful than the endpoint itself and should not travel by accident.
     */
    var adminLan: Boolean
        get() = prefs.getBoolean(KEY_ADMIN_LAN, false)
        set(value) {
            prefs.putBoolean(KEY_ADMIN_LAN, value)
            changed()
        }

    /**
     * The bearer token the admin API requires.
     *
     * Generated on first read rather than shipped as a constant: a default
     * token would be the same on every install, which for an interface that can
     * read tokens is not a default at all. Stored so it survives restarts, and
     * rotatable from either front end.
     */
    var adminToken: String
        get() {
            val stored = prefs.getString(KEY_ADMIN_TOKEN)?.trim()
            if (!stored.isNullOrEmpty()) return stored
            val generated = generateToken()
            prefs.putString(KEY_ADMIN_TOKEN, generated)
            return generated
        }
        set(value) {
            prefs.putString(KEY_ADMIN_TOKEN, value.trim())
            changed()
        }

    /** Replaces the admin token with a fresh random one. */
    fun rotateAdminToken(): String {
        val next = generateToken()
        adminToken = next
        return next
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

    // ------------------------------------------------------------------ //
    // Bulk access, for the admin API
    // ------------------------------------------------------------------ //

    /** Every setting as a JSON-friendly map, with secrets marked. */
    fun snapshot(): Map<String, Any> = linkedMapOf(
        "port" to port,
        "apiKey" to apiKey,
        "lanKey" to lanKey,
        "lanEnabled" to lanEnabled,
        "httpsEnabled" to httpsEnabled,
        "aggregateNonStream" to aggregateNonStream,
        "formatAnthropic" to formatAnthropic,
        "formatResponses" to formatResponses,
        "disguiseIdentity" to disguiseIdentity,
        "autoStartBridge" to autoStartBridge,
        "captureBlocked" to captureBlocked,
        "adminEnabled" to adminEnabled,
        "adminPort" to adminPort,
        "adminLan" to adminLan,
        "adminToken" to adminToken,
        "callLogLimit" to callLogLimit,
    )

    /**
     * Applies one setting by name, ignoring unknown names.
     *
     * Returns whether anything changed, so the caller can decide to restart the
     * listener rather than doing it on every no-op.
     */
    fun apply(key: String, value: String): Boolean {
        val before = snapshot()[key] ?: return false
        val updated: Any = when (before) {
            is Boolean -> parseBool(value) ?: return false
            is Int -> value.trim().toIntOrNull() ?: return false
            else -> value
        }
        when (key) {
            "port" -> port = updated as Int
            "apiKey" -> apiKey = updated as String
            "lanKey" -> lanKey = updated as String
            "lanEnabled" -> lanEnabled = updated as Boolean
            "httpsEnabled" -> httpsEnabled = updated as Boolean
            "aggregateNonStream" -> aggregateNonStream = updated as Boolean
            "formatAnthropic" -> formatAnthropic = updated as Boolean
            "formatResponses" -> formatResponses = updated as Boolean
            "disguiseIdentity" -> disguiseIdentity = updated as Boolean
            "autoStartBridge" -> autoStartBridge = updated as Boolean
            "captureBlocked" -> captureBlocked = updated as Boolean
            "adminEnabled" -> adminEnabled = updated as Boolean
            "adminPort" -> adminPort = updated as Int
            "adminLan" -> adminLan = updated as Boolean
            "adminToken" -> adminToken = updated as String
            "callLogLimit" -> callLogLimit = updated as Int
            else -> return false
        }
        return true
    }

    private fun parseBool(value: String): Boolean? = when (value.trim().lowercase()) {
        "true", "1", "on", "yes" -> true
        "false", "0", "off", "no" -> false
        else -> null
    }

    companion object {
        /**
         * The port the endpoint listens on.
         *
         * 18765 rather than the loopback-era default: this build is the inner
         * hop of a chain, with the metering gateway in front of it on the
         * outward port (see the deployment note in README). A fresh install
         * therefore starts private to the machine and the operator opens it up
         * deliberately, or points the gateway at it.
         */
        const val DEFAULT_PORT = 18765

        /** Ports below 1024 need privileges, above 65535 do not exist. */
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535

        const val DEFAULT_API_KEY = "wb-local"
        const val DEFAULT_LAN_KEY = "wb-lan"

        /** The admin listener's own port; see [adminPort] for why it is not port + 1. */
        const val DEFAULT_ADMIN_PORT = 18770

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
        private const val KEY_ADMIN_ENABLED = "admin_enabled"
        private const val KEY_ADMIN_PORT = "admin_port"
        private const val KEY_ADMIN_LAN = "admin_lan"
        private const val KEY_ADMIN_TOKEN = "admin_token"
        private const val KEY_CALL_LIMIT = "call_log_limit"
        private const val KEY_MIGRATED = "migrated_outward_layout"

        /** Ports the first release used, before the outward-facing layout. */
        private const val LEGACY_PORT = 8765
        private const val LEGACY_ADMIN_PORT = 8770

        /** 24 hex characters from the platform's own entropy source. */
        private fun generateToken(): String {
            val bytes = ByteArray(12)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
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
