package com.wbhub.linux.admin

import com.wbhub.linux.Hub
import com.wbhub.linux.Log
import com.wbhub.linux.proto.Wire
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A small HTTP interface for managing the service from a browser.
 *
 * It is a second front end onto the same [Hub] the terminal drives, not a
 * second program: every action here is the method the terminal calls, so the
 * two can never disagree about what "start the service" means.
 *
 * It binds loopback unless LAN access is switched on, and every `/api` call
 * needs the admin token. The page itself is served without one — it carries no
 * data, and asking for the token before the page can ask for it is a chicken
 * and egg the browser cannot solve.
 */
class AdminServer(
    private val port: Int,
    private val token: () -> String,
    private val lan: () -> Boolean,
    private val hub: Hub,
) {

    private val running = AtomicBoolean(false)
    private val pool = Executors.newCachedThreadPool()
    private var server: ServerSocket? = null

    /** Host values a loopback-addressed request may carry. */
    private val loopbackHosts = setOf("127.0.0.1", "localhost", "[::1]")

    /** Upper bound on a request body; every endpoint here takes a small object. */
    private val bodyLimit = 256 * 1024

    /** Upper bound on one request line or header, and on how many of them arrive. */
    private val lineLimit = 8 * 1024
    private val headerLimit = 100

    fun start(): Boolean {
        if (running.getAndSet(true)) return true
        val address = if (lan()) "0.0.0.0" else "127.0.0.1"
        val socket = try {
            ServerSocket(port, 32, InetAddress.getByName(address))
        } catch (e: Exception) {
            Log.e(TAG, "cannot bind admin $address:$port", e)
            running.set(false)
            return false
        }
        server = socket
        Thread {
            while (running.get()) {
                val accepted = try {
                    socket.accept()
                } catch (e: SocketException) {
                    break
                } catch (e: Exception) {
                    if (running.get()) Log.w(TAG, "admin accept failed", e)
                    continue
                }
                pool.submit { handle(accepted) }
            }
        }.apply { isDaemon = true; name = "wbhub-admin"; start() }
        return true
    }

    fun stop() {
        running.set(false)
        runCatching { server?.close() }
        pool.shutdownNow()
    }

    // ------------------------------------------------------------------ //
    // Request handling
    // ------------------------------------------------------------------ //

    private fun handle(socket: Socket) {
        val input = BufferedInputStream(socket.getInputStream())
        val output = BufferedOutputStream(socket.getOutputStream())
        try {
            socket.soTimeout = 20_000
            val requestLine = readLine(input, lineLimit) ?: return
            if (requestLine.length >= lineLimit) {
                sendJson(output, 431, """{"error":"request line too long"}""")
                return
            }
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]

            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input, lineLimit) ?: return
                if (line.isEmpty()) break
                if (line.length >= lineLimit || headers.size >= headerLimit) {
                    sendJson(output, 431, """{"error":"headers too large"}""")
                    return
                }
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }
            }
            // The origin checks come before the body is read: a page that is
            // not allowed to drive this interface gets no say in how much of it
            // the server buffers first.
            //
            // The page itself is same-origin with the interface, so a browser
            // sends no Origin for it; an Origin that is present means some other
            // page is driving the call, and that is exactly the case a token in
            // localStorage would otherwise not stop.
            if (!originIsAllowed(headers["origin"])) {
                sendJson(output, 403, """{"error":"origin not allowed"}""")
                return
            }
            if (!hostIsAllowed(headers["host"])) {
                sendJson(output, 403, """{"error":"host not allowed"}""")
                return
            }
            val length = headers["content-length"]?.toIntOrNull() ?: 0
            if (length > bodyLimit) {
                sendJson(output, 413, """{"error":"request too large"}""")
                return
            }
            val body = if (length > 0) {
                val buffer = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = input.read(buffer, read, length - read)
                    if (n < 0) break
                    read += n
                }
                String(buffer, 0, read, StandardCharsets.UTF_8)
            } else {
                ""
            }

            val path = target.substringBefore('?')
            val query = parseQuery(target.substringAfter('?', ""))

            // The page and its assets are public: they hold no state, and the
            // token is exactly what the page exists to collect.
            if (path == "/" || path == "/index.html") {
                sendText(output, 200, "text/html; charset=utf-8", WebUi.HTML)
                return
            }
            if (path == "/favicon.ico") {
                sendText(output, 204, "text/plain", "")
                return
            }
            if (!path.startsWith("/api/")) {
                sendJson(output, 404, """{"error":"not found"}""")
                return
            }
            if (!authorized(headers, query)) {
                sendJson(output, 401, """{"error":"unauthorized"}""")
                return
            }
            route(output, method, path, query, body)
        } catch (e: Exception) {
            Log.e(TAG, "admin request failed", e)
            runCatching { sendJson(output, 500, """{"error":"internal"}""") }
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun route(
        output: OutputStream,
        method: String,
        path: String,
        query: Map<String, String>,
        body: String,
    ) {
        val json = runCatching { if (body.isBlank()) JSONObject() else JSONObject(body) }
            .getOrDefault(JSONObject())
        when {
            method == "GET" && path == "/api/status" ->
                sendJson(output, 200, hub.snapshot().toString())

            method == "GET" && path == "/api/calls" -> {
                val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 500) ?: 100
                sendJson(output, 200, hub.snapshot(includeCalls = true, callLimit = limit).toString())
            }

            method == "GET" && path == "/api/logs" -> {
                val lines = query["lines"]?.toIntOrNull()?.coerceIn(10, 2000) ?: 200
                sendJson(
                    output,
                    200,
                    JSONObject().put("lines", JSONArray(hub.logTail(lines))).toString(),
                )
            }

            method == "POST" && path == "/api/bridge" -> {
                when (json.optString("action")) {
                    "start" -> hub.startBridge()
                    "stop" -> hub.stopBridge()
                    "restart" -> hub.restartBridge()
                    else -> {
                        sendJson(output, 400, """{"error":"unknown action"}""")
                        return
                    }
                }
                sendJson(output, 200, hub.snapshot().toString())
            }

            method == "POST" && path == "/api/login" -> {
                val region = regionOf(json.optString("region"))
                if (hub.loginBusy) {
                    sendJson(output, 409, """{"error":"already in progress"}""")
                    return
                }
                hub.login(region, openBrowser = false)
                sendJson(output, 202, """{"ok":true}""")
            }

            method == "POST" && path == "/api/login/open" -> {
                hub.openCurrentLoginUrl()
                sendJson(output, 200, """{"ok":true}""")
            }

            method == "POST" && path == "/api/login/dismiss" -> {
                hub.dismissLogin()
                sendJson(output, 200, """{"ok":true}""")
            }

            method == "POST" && path == "/api/accounts/switch" -> {
                val id = json.optString("id")
                hub.switchRegion(regionOf(json.optString("region")))
                if (id.isNotEmpty()) hub.switchAccount(id)
                sendJson(output, 200, hub.snapshot().toString())
            }

            method == "POST" && path == "/api/accounts/region" -> {
                hub.switchRegion(regionOf(json.optString("region")))
                sendJson(output, 200, hub.snapshot().toString())
            }

            method == "POST" && path == "/api/accounts/delete" -> {
                hub.deleteAccount(json.optString("id"))
                sendJson(output, 200, hub.snapshot().toString())
            }

            method == "POST" && path == "/api/checkin" -> {
                // The reply is the status the action ends at; the per-account
                // lines arrive through the snapshot's status field, which is
                // what the page shows as a toast.
                hub.checkin(all = json.optBoolean("all", false))
                sendJson(output, 202, """{"ok":true}""")
            }

            method == "POST" && path == "/api/routine" -> {
                when (json.optString("kind")) {
                    "streak" -> hub.runStreakBonus()
                    "activity" -> hub.runActivityReport()
                    "travel" -> hub.runTravel()
                    "night" -> hub.runNightOwl()
                    else -> {
                        sendJson(output, 400, """{"error":"unknown routine"}""")
                        return
                    }
                }
                sendJson(output, 202, """{"ok":true}""")
            }

            method == "POST" && path == "/api/refresh" -> {
                when (json.optString("what")) {
                    "models" -> hub.refreshModels()
                    "balance" -> hub.refreshBalance()
                    else -> {
                        hub.refreshModels()
                        hub.refreshBalance()
                    }
                }
                sendJson(output, 202, """{"ok":true}""")
            }

            method == "POST" && path == "/api/settings" -> {
                val before = hub.settings.snapshot()
                var changed = false
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (hub.settings.apply(key, json.opt(key).toString())) changed = true
                }
                if (changed) applyListenerChanges(before)
                sendJson(output, 200, hub.snapshot().toString())
            }

            method == "POST" && path == "/api/admin/rotate" -> {
                val next = hub.settings.rotateAdminToken()
                sendJson(output, 200, JSONObject().put("token", next).toString())
            }

            method == "POST" && path == "/api/calls/clear" -> {
                hub.clearCalls()
                sendJson(output, 200, """{"ok":true}""")
            }

            method == "POST" && path == "/api/calls/totals/clear" -> {
                hub.clearTotals()
                sendJson(output, 200, """{"ok":true}""")
            }

            method == "POST" && path == "/api/issuer" -> {
                val file = hub.exportIssuer()
                sendJson(
                    output,
                    200,
                    JSONObject()
                        .put("ok", file != null)
                        .put("path", file?.absolutePath ?: "")
                        .toString(),
                )
            }

            else -> sendJson(output, 404, """{"error":"not found"}""")
        }
    }

    /**
     * Rebuilds the listeners a settings change invalidated.
     *
     * A socket cannot be re-bound in place, so the ones whose configuration
     * moved are dropped and started again; everything else is left alone, which
     * is what keeps a checkbox from interrupting a stream that is in flight.
     */
    private fun applyListenerChanges(before: Map<String, Any>) {
        val after = hub.settings.snapshot()
        val bridgeKeys = setOf(
            "port", "apiKey", "lanKey", "lanEnabled", "httpsEnabled",
            "aggregateNonStream", "formatAnthropic", "formatResponses", "disguiseIdentity",
        )
        val bridgeChanged = bridgeKeys.any { before[it] != after[it] }
        if (bridgeChanged && hub.running) hub.restartBridge()

        val adminKeys = setOf("adminPort", "adminLan", "adminEnabled")
        val adminChanged = adminKeys.any { before[it] != after[it] }
        if (adminChanged) {
            if (hub.settings.adminEnabled) hub.restartAdmin() else hub.stopAdmin()
        }
    }

    // ------------------------------------------------------------------ //
    // Transport
    // ------------------------------------------------------------------ //

    /**
     * Whether the caller presented the admin token.
     *
     * Compared in constant time: a byte-by-byte comparison that returns early
     * leaks the token's prefix to anyone willing to time the responses.
     */
    private fun authorized(headers: Map<String, String>, query: Map<String, String>): Boolean {
        val expected = token()
        if (expected.isEmpty()) return false
        val header = headers["authorization"].orEmpty()
        val presented = when {
            header.startsWith("Bearer ", ignoreCase = true) -> header.substring(7).trim()
            header.isNotEmpty() -> header.trim()
            else -> headers["x-admin-token"]?.trim() ?: query["token"]?.trim().orEmpty()
        }
        if (presented.isEmpty()) return false
        return MessageDigest.isEqual(
            expected.toByteArray(StandardCharsets.UTF_8),
            presented.toByteArray(StandardCharsets.UTF_8),
        )
    }

    /**
     * Whether a Host header names something this server answers on.
     *
     * Loopback always passes. With LAN access on, a peer addresses the device
     * by an address it actually holds or by a name resolving to one, so those
     * pass too; an arbitrary name still does not. This is what stops a page
     * that re-resolves its own domain to 127.0.0.1 from reaching the interface:
     * the browser keeps sending the name it typed, not the address it reached.
     */
    private fun hostIsAllowed(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val name = hostnameOf(host).lowercase()
        if (name in loopbackHosts) return true
        if (!lan()) return false
        return isPrivateAddress(name)
    }

    /**
     * Whether a browser-sent Origin is allowed; an absent Origin passes.
     *
     * The page is served from this same origin, so its own fetches carry no
     * Origin. One that is present was sent by a different page — the shape a
     * cross-site request forgery has — and only a page this device or, in LAN
     * mode, a peer on the same network could legitimately be that.
     */
    private fun originIsAllowed(origin: String?): Boolean {
        if (origin.isNullOrBlank()) return true
        return runCatching {
            val host = java.net.URI(origin).host?.lowercase()
            when {
                host == null -> false
                host in loopbackHosts || host == "::1" -> true
                lan() -> isPrivateAddress(host)
                else -> false
            }
        }.getOrDefault(false)
    }

    /** Strips an optional port, IPv6-bracket aware. */
    private fun hostnameOf(host: String): String {
        var name = host.trim().lowercase()
        if (name.startsWith("[")) {
            val end = name.indexOf(']')
            return if (end == -1) name else name.substring(0, end + 1)
        }
        val colon = name.lastIndexOf(':')
        if (colon != -1 && !name.substring(0, colon).contains(":") &&
            name.substring(colon + 1).all { it.isDigit() }
        ) {
            name = name.substring(0, colon)
        }
        return name
    }

    /**
     * Whether an address is inside a private range.
     *
     * Same rule the bridge applies: a management interface exposed to the
     * local network is still only for that network.
     */
    private fun isPrivateAddress(host: String): Boolean {
        if (host == "::1") return true
        val parts = host.split(".")
        if (parts.size != 4) {
            return runCatching {
                InetAddress.getAllByName(host).any { isPrivateAddress(it.hostAddress.orEmpty()) }
            }.getOrDefault(false)
        }
        val octets = parts.map { it.toIntOrNull() ?: return false }
        return when {
            octets[0] == 10 -> true
            octets[0] == 192 && octets[1] == 168 -> true
            octets[0] == 172 && octets[1] in 16..31 -> true
            octets[0] == 169 && octets[1] == 254 -> true
            else -> false
        }
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        return raw.split('&').mapNotNull { pair ->
            if (pair.isEmpty()) return@mapNotNull null
            val key = URLDecoder.decode(pair.substringBefore('='), "UTF-8")
            val value = URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
            key to value
        }.toMap()
    }

    private fun regionOf(value: String): Wire.Region =
        if (value.equals("GLOBAL", ignoreCase = true) || value.equals("国际版")) {
            Wire.Region.GLOBAL
        } else {
            Wire.Region.CN
        }

    /** Reads one CRLF-terminated line; [limit] bounds how long it may get. */
    private fun readLine(input: InputStream, limit: Int = Int.MAX_VALUE): String? {
        val buffer = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buffer.isEmpty()) null else buffer.toString()
            if (b == '\n'.code) return buffer.toString().removeSuffix("\r")
            if (buffer.length >= limit) return buffer.toString()
            buffer.append(b.toChar())
        }
    }

    private fun sendJson(output: OutputStream, code: Int, payload: String) =
        sendText(output, code, "application/json; charset=utf-8", payload)

    private fun sendText(output: OutputStream, code: Int, contentType: String, payload: String) {
        val bytes = payload.toByteArray(StandardCharsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 ").append(code).append(' ').append(statusText(code)).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            // A management page that can be cached is one that shows stale
            // state after a deploy, which reads as a broken button.
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Connection: close\r\n\r\n")
        }
        runCatching {
            output.write(head.toByteArray(StandardCharsets.US_ASCII))
            output.write(bytes)
            output.flush()
        }
    }

    private fun statusText(code: Int): String = when (code) {
        200 -> "OK"
        202 -> "Accepted"
        204 -> "No Content"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        409 -> "Conflict"
        413 -> "Payload Too Large"
        431 -> "Request Header Fields Too Large"
        500 -> "Internal Server Error"
        else -> "OK"
    }

    private companion object {
        const val TAG = "WBHub"
    }
}
