package com.wbhub.linux

import com.wbhub.linux.admin.AdminServer
import com.wbhub.linux.bridge.BridgeServer
import com.wbhub.linux.bridge.BridgeStatus
import com.wbhub.linux.bridge.CallLogStore
import com.wbhub.linux.bridge.CallRecord
import com.wbhub.linux.bridge.LocalCertificate
import com.wbhub.linux.proto.AutoTaskRunner
import com.wbhub.linux.proto.Balance
import com.wbhub.linux.proto.CheckinOutcome
import com.wbhub.linux.proto.Credential
import com.wbhub.linux.proto.CredentialStore
import com.wbhub.linux.proto.GrowthClient
import com.wbhub.linux.proto.HubModel
import com.wbhub.linux.proto.Login
import com.wbhub.linux.proto.ProtoModel
import com.wbhub.linux.proto.SavedAccount
import com.wbhub.linux.proto.UpstreamClient
import com.wbhub.linux.proto.Wire
import com.wbhub.linux.proto.toHubModel
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** One account's outcome in a batch action, so each result is reported separately. */
data class BatchItem(val label: String, val ok: Boolean, val message: String)

/** The sign-in state machine, as either front end renders it. */
sealed class LoginState {
    data object Idle : LoginState()
    data class Waiting(val region: Wire.Region, val authUrl: String) : LoginState()
    data class Done(val nickname: String) : LoginState()
    data class Failed(val message: String) : LoginState()
}

/**
 * The whole program's state and the actions that change it.
 *
 * Both front ends — the terminal UI and the admin server — are views onto this
 * object. Nothing here draws anything and nothing here reads a key: the state
 * is published through [observe], and an action is a method. That is what makes
 * "manage it from a browser" the same program rather than a second one.
 *
 * Network work runs on one serial worker. The upstream is rate-limited, and a
 * burst of parallel requests from one install looks like scripted traffic; a
 * user pressing three buttons waits a little, the account stays intact.
 */
class Hub {

    val prefs = Prefs(Paths.settings)
    val settings = Settings(prefs)
    val store = CredentialStore(Paths.data, prefs)
    val calls = CallLogStore(Paths.data) { settings.callLogLimit }

    val upstream = UpstreamClient()
    val growth = GrowthClient()
    val autoTask = AutoTaskRunner(growth)

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "wbhub-worker").apply { isDaemon = true }
    }
    private var timer: ScheduledExecutorService? = null
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val loginRunning = AtomicBoolean(false)

    // ------------------------------------------------------------------ //
    // Observable state
    // ------------------------------------------------------------------ //

    @Volatile
    var running: Boolean = false
        private set

    /** The port actually bound, which differs from the setting while stopped. */
    @Volatile
    var boundPort: Int = 0
        private set

    @Volatile
    var catalogue: List<ProtoModel> = emptyList()
        private set

    @Volatile
    var models: List<HubModel> = emptyList()
        private set

    @Volatile
    var balance: Balance? = null
        private set

    @Volatile
    var status: String = ""
        private set

    @Volatile
    var login: LoginState = LoginState.Idle
        private set

    /** Whether the admin listener is up, and on which port. */
    @Volatile
    var adminRunning: Boolean = false
        private set

    @Volatile
    var adminBoundPort: Int = 0
        private set

    /** Set once, at startup, so the UI can show how long this process has served. */
    @Volatile
    var startedAt: Long = System.currentTimeMillis() / 1000
        private set

    /**
     * The newest few calls, kept in memory.
     *
     * The status endpoint is polled every couple of seconds, and reading the
     * history file each time would mean parsing the whole log to show a dozen
     * lines. This cache is filled once at startup and updated as calls land.
     */
    @Volatile
    private var recent: List<CallRecord> = emptyList()

    /** Called when the program wants to tell the user something out of band. */
    @Volatile
    var notify: ((String, String) -> Unit)? = null

    fun observe(listener: () -> Unit) {
        listeners += listener
    }

    private fun publish() {
        listeners.forEach { runCatching { it() } }
    }

    fun setStatus(text: String) {
        status = text
        publish()
    }

    // ------------------------------------------------------------------ //
    // Lifecycle
    // ------------------------------------------------------------------ //

    /** Starts the periodic work: model refresh, the endpoint, and the admin server. */
    fun start() {
        Log.attach(Paths.log)
        Log.i(TAG, "starting; data directory ${Paths.home.absolutePath}")
        // Before anything reads a port: an install carried over from the
        // loopback-only layout would otherwise bind the gateway's outward port.
        settings.migrateLegacyDefaults()
        startedAt = System.currentTimeMillis() / 1000
        store.mirrorActiveForDaemon()
        loadCachedCatalogue()
        recent = loadCalls().takeLast(RECENT_LIMIT)
        // Touch the token so a fresh install has one before either front end asks.
        runCatching { settings.adminToken }
        if (settings.autoStartBridge) startBridge()
        if (settings.adminEnabled) startAdmin()
        timer = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "wbhub-timer").apply { isDaemon = true }
        }.also { scheduled ->
            scheduled.scheduleWithFixedDelay(
                { refreshModelsQuietly() },
                5,
                MODEL_REFRESH_SECONDS,
                TimeUnit.SECONDS,
            )
        }
        worker.submit { refreshModelsQuietly() }
    }

    fun shutdown() {
        stopAdmin()
        stopBridge()
        timer?.shutdownNow()
        worker.shutdownNow()
    }

    // ------------------------------------------------------------------ //
    // Bridge
    // ------------------------------------------------------------------ //

    /** Starts the endpoint with the settings as they are now. */
    fun startBridge() {
        if (running) return
        val port = settings.port
        val server = BridgeServer(
            port = port,
            secret = settings.apiKey,
            lanKey = settings.lanKey,
            credential = { store.resolve { c -> upstream.refreshToken(c) } },
            models = { models.map { it.id } },
            multiplierOf = { id -> models.firstOrNull { it.id == id }?.multiplier ?: -1.0 },
            lanEnabled = settings.lanEnabled,
            aggregateNonStream = settings.aggregateNonStream,
            anthropicEnabled = settings.formatAnthropic,
            responsesEnabled = settings.formatResponses,
            disguiseIdentity = settings.disguiseIdentity,
            httpsEnabled = settings.httpsEnabled,
            certificate = { tlsCertificate() },
            captureBlocked = { settings.captureBlocked },
            onBlocked = { body, detail -> captureBlockedRequest(body, detail) },
            onCall = { record ->
                calls.append(record)
                recent = (listOf(record) + recent).take(RECENT_LIMIT)
                publish()
            },
        )
        bridge = server
        // A refused bind is the one failure worth naming precisely, and the
        // listener reports it directly.
        if (!server.start()) {
            bridge = null
            setStatus("端口 $port 已被占用，换个端口试试")
            return
        }
        running = true
        boundPort = port
        BridgeStatus.reset(port)
        BridgeStatus.region = store.active()?.region?.name?.lowercase() ?: "none"
        setStatus("")
        Log.i(TAG, "bridge started on $port")
        // A model list is what a client reads first, so it is fetched as soon as
        // the endpoint can answer rather than at the next scheduled refresh.
        worker.submit { refreshModelsQuietly() }
        publish()
    }

    fun stopBridge() {
        if (!running) return
        bridge?.stop()
        bridge = null
        running = false
        BridgeStatus.stopped()
        Log.i(TAG, "bridge stopped")
        setStatus("服务已停止")
        publish()
    }

    /**
     * Rebuilds the listener so a changed setting takes effect.
     *
     * The socket cannot be re-bound in place, so the old one is dropped and a
     * new server started; credentials and history are untouched.
     */
    fun restartBridge() {
        if (!running) {
            startBridge()
            return
        }
        bridge?.stop()
        bridge = null
        running = false
        startBridge()
    }

    private var bridge: BridgeServer? = null

    /**
     * The certificate to present, naming every address a client may dial.
     *
     * The names are decided here rather than in the server because only this
     * class knows whether the endpoint is reachable beyond this machine: with
     * LAN access on, a peer dials this machine's own address, and a certificate
     * that named only loopback would fail that client's hostname check.
     */
    private fun tlsCertificate(): LocalCertificate.Material? {
        val hosts = buildList {
            add("localhost")
            add("127.0.0.1")
            add("::1")
            if (settings.lanEnabled) addAll(LanAddresses.current())
        }
        return LocalCertificate.load(Paths.tls, hosts)
    }

    /** The CA certificate a client must trust for the HTTPS listener. */
    fun issuerCertificate(): ByteArray? = LocalCertificate.issuer(Paths.tls)

    /** Writes the CA certificate into the data directory so a client can be pointed at it. */
    fun exportIssuer(): File? {
        val bytes = issuerCertificate() ?: return null
        val target = File(Paths.data, "wb-tls-ca.cer")
        runCatching { target.writeBytes(bytes) }
        return target
    }

    /** The base URLs a client can be configured with, given the current state. */
    fun baseUrls(): List<String> = buildList {
        val port = if (running) boundPort else settings.port
        add("http://127.0.0.1:$port/v1")
        if (settings.httpsEnabled) add("https://127.0.0.1:${port + 1}/v1")
        if (settings.lanEnabled) {
            LanAddresses.current().forEach { add("http://$it:$port/v1") }
        }
    }

    // ------------------------------------------------------------------ //
    // Admin server
    // ------------------------------------------------------------------ //

    fun startAdmin() {
        if (adminRunning) return
        val server = AdminServer(
            port = settings.adminPort,
            token = { settings.adminToken },
            lan = { settings.adminLan },
            hub = this,
        )
        if (!server.start()) {
            setStatus("管理端口 ${settings.adminPort} 已被占用")
            return
        }
        admin = server
        adminRunning = true
        adminBoundPort = settings.adminPort
        Log.i(TAG, "admin listening on ${if (settings.adminLan) "0.0.0.0" else "127.0.0.1"}:${settings.adminPort}")
        publish()
    }

    fun stopAdmin() {
        if (!adminRunning) return
        admin?.stop()
        admin = null
        adminRunning = false
        adminBoundPort = 0
        publish()
    }

    fun restartAdmin() {
        admin?.stop()
        admin = null
        adminRunning = false
        startAdmin()
    }

    private var admin: AdminServer? = null

    /** The URL a browser should open to reach the admin interface. */
    fun adminUrl(): String {
        val port = if (adminRunning) adminBoundPort else settings.adminPort
        val host = if (settings.adminLan) (LanAddresses.current().firstOrNull() ?: "127.0.0.1") else "127.0.0.1"
        return "http://$host:$port/?token=${settings.adminToken}"
    }

    // ------------------------------------------------------------------ //
    // Accounts
    // ------------------------------------------------------------------ //

    fun activeRegion(): Wire.Region = store.activeRegion()

    fun activeAccount(): SavedAccount? = store.activeAccount()

    fun credential(): Credential? = store.active()

    fun accounts(region: Wire.Region): List<SavedAccount> = store.accounts(region)

    fun switchRegion(region: Wire.Region) {
        store.setActiveRegion(region)
        publish()
        setStatus("已切换到${regionLabel(region)}账号")
        worker.submit {
            refreshModelsQuietly()
            refreshBalanceQuietly()
        }
    }

    fun switchAccount(accountId: String) {
        val region = store.activeRegion()
        store.selectAccount(region, accountId)
        publish()
        setStatus("已切换账号")
        worker.submit {
            refreshModelsQuietly()
            refreshBalanceQuietly()
        }
    }

    fun deleteAccount(accountId: String) {
        val region = store.activeRegion()
        store.delete(region, accountId)
        publish()
        setStatus("已删除账号")
        worker.submit {
            refreshModelsQuietly()
            refreshBalanceQuietly()
        }
    }

    /** Removes every account of one build, which is what signing out means. */
    fun signOut(region: Wire.Region) {
        store.clear(region)
        publish()
        setStatus("已退出${regionLabel(region)}账号")
    }

    // ------------------------------------------------------------------ //
    // Login
    // ------------------------------------------------------------------ //

    /**
     * Opens the upstream's sign-in page and waits for the token.
     *
     * The flow is the official CLI's: ask for a state, hand the user the URL it
     * returns, then poll until the account is authorised. It produces the API
     * token, which a browser cookie never is.
     *
     * The URL is published through [login] rather than opened blindly, because
     * on a headless server there is no browser to open it with — the person
     * reading the terminal or the web page is the one who can visit it.
     */
    fun login(region: Wire.Region, openBrowser: Boolean = false) {
        if (!loginRunning.compareAndSet(false, true)) return
        login = LoginState.Idle
        setStatus("")
        publish()
        worker.submit {
            val realm = region.toRealm()
            val session = runCatching { Login.start(realm) }.getOrElse { error ->
                login = LoginState.Failed(error.message ?: "获取登录链接失败")
                loginRunning.set(false)
                publish()
                return@submit
            }
            login = LoginState.Waiting(region, session.authUrl)
            publish()
            if (openBrowser) openInBrowser(session.authUrl)
            val deadline = System.currentTimeMillis() + LOGIN_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                val result = runCatching { Login.poll(session.state, realm) }.getOrNull()
                when (result) {
                    is Login.Poll.Done -> {
                        store.save(region, result.credential)
                        store.setActiveRegion(region)
                        login = LoginState.Done(result.credential.nickname.ifBlank { "凭证已保存" })
                        loginRunning.set(false)
                        notify?.invoke("登录成功", result.credential.nickname.ifBlank { "凭证已保存" })
                        setStatus("凭证已保存")
                        publish()
                        refreshModelsQuietly()
                        refreshBalanceQuietly()
                        return@submit
                    }
                    is Login.Poll.Failed -> {
                        login = LoginState.Failed(result.message)
                        loginRunning.set(false)
                        publish()
                        return@submit
                    }
                    else -> Thread.sleep(POLL_INTERVAL_MS)
                }
            }
            login = LoginState.Failed("登录超时，请重试")
            loginRunning.set(false)
            publish()
        }
    }

    /** Whether a sign-in is in flight, so a front end can disable its button. */
    val loginBusy: Boolean get() = loginRunning.get()

    /**
     * Opens the pending sign-in URL in a browser on this machine.
     *
     * Separate from [login] because the URL already exists by the time either
     * front end shows it: re-running the flow would start a second session and
     * invalidate the link the user is looking at.
     */
    fun openCurrentLoginUrl() {
        val state = login as? LoginState.Waiting ?: return
        openInBrowser(state.authUrl)
    }

    /** Clears a finished or failed sign-in so its overlay goes away. */
    fun dismissLogin() {
        if (login !is LoginState.Waiting) {
            login = LoginState.Idle
            publish()
        }
    }

    /**
     * Hands a URL to the desktop's opener.
     *
     * `xdg-open` is the Linux convention and is a no-op when there is no
     * desktop, which is the normal case on a server — the URL is still shown,
     * so the failure costs nothing.
     */
    private fun openInBrowser(url: String) {
        runCatching {
            ProcessBuilder("xdg-open", url)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
        }.onFailure { Log.w(TAG, "cannot open a browser", it) }
    }

    // ------------------------------------------------------------------ //
    // Models and balance
    // ------------------------------------------------------------------ //

    /** Fetches the catalogue and publishes it; failures keep the previous list. */
    fun refreshModels() {
        worker.submit { refreshModelsQuietly() }
    }

    fun refreshModelsQuietly() {
        val credential = store.resolve { c -> upstream.refreshToken(c) } ?: return
        val fetched = runCatching { upstream.fetchModels(credential) }.getOrElse { error ->
            Log.w(TAG, "catalogue fetch failed", error)
            return
        }
        if (fetched.isEmpty()) return
        catalogue = fetched
        models = fetched.map { it.toHubModel() }
        saveCatalogueCache()
        publish()
    }

    /**
     * Restores the catalogue the last successful fetch left behind.
     *
     * The live list needs a round trip, which has not finished the moment the
     * service starts; a client asking for models in that gap would otherwise be
     * told there are none. This is display-only — the first live fetch replaces
     * it — so a stale entry can cost no more than a rejected model name.
     */
    private fun loadCachedCatalogue() {
        val file = File(Paths.data, CATALOGUE_CACHE)
        if (!file.exists()) return
        runCatching {
            val array = JSONArray(file.readText())
            val restored = ArrayList<HubModel>(array.length())
            for (i in 0 until array.length()) {
                val row = array.optJSONObject(i) ?: continue
                val id = row.optString("id")
                if (id.isEmpty()) continue
                restored += HubModel(
                    id = id,
                    name = row.optString("name", id),
                    rate = row.optString("rate"),
                    multiplier = row.optDouble("multiplier", -1.0),
                    vendor = row.optString("vendor"),
                    supportsImages = row.optBoolean("images"),
                    supportsReasoning = row.optBoolean("reasoning"),
                    contextWindow = row.optInt("context"),
                )
            }
            if (restored.isNotEmpty()) models = restored
        }.onFailure { Log.w(TAG, "cached catalogue ignored", it) }
    }

    /** Keeps [models] on disk so the next start has a list before the network does. */
    private fun saveCatalogueCache() {
        runCatching {
            val array = JSONArray()
            models.forEach { m ->
                array.put(
                    JSONObject()
                        .put("id", m.id)
                        .put("name", m.name)
                        .put("rate", m.rate)
                        .put("multiplier", m.multiplier)
                        .put("vendor", m.vendor)
                        .put("images", m.supportsImages)
                        .put("reasoning", m.supportsReasoning)
                        .put("context", m.contextWindow),
                )
            }
            File(Paths.data, CATALOGUE_CACHE).writeText(array.toString())
        }.onFailure { Log.w(TAG, "catalogue cache write failed", it) }
    }

    /**
     * Writes the request the upstream refused, so the cause can be found later.
     *
     * One file, overwritten every time: what matters is the most recent
     * refusal, and keeping a history of prompts on disk is not something to do
     * by default. The file holds whatever the client sent, so it is the
     * client's own content.
     */
    private fun captureBlockedRequest(body: String, detail: String) {
        runCatching {
            File(Paths.data, BLOCKED_CAPTURE).writeText(
                JSONObject()
                    .put("at", System.currentTimeMillis())
                    .put("error", detail)
                    .put("bytes", body.length)
                    .put("body", body)
                    .toString(2),
            )
            Log.i(TAG, "refused request captured (${body.length} chars): $detail")
        }.onFailure { Log.w(TAG, "blocked request capture failed", it) }
    }

    fun refreshBalance() {
        worker.submit { refreshBalanceQuietly() }
    }

    fun refreshBalanceQuietly() {
        val credential = store.resolve { c -> upstream.refreshToken(c) } ?: return
        val fetched = runCatching { upstream.fetchCredits(credential) }.getOrElse { error ->
            Log.w(TAG, "balance fetch failed", error)
            setStatus("余额查询失败：${error.message ?: "未知错误"}")
            return
        }
        balance = fetched
        publish()
    }

    // ------------------------------------------------------------------ //
    // Rewards
    // ------------------------------------------------------------------ //

    /** Checks in the account in use, or every account of the build when asked. */
    fun checkin(all: Boolean = false, done: (List<BatchItem>) -> Unit = {}) {
        val region = store.activeRegion()
        val targets = if (all) store.accounts(region) else listOfNotNull(store.activeAccount())
        if (targets.isEmpty()) {
            setStatus("${regionLabel(region)}还没有账号")
            done(emptyList())
            return
        }
        worker.submit {
            val items = targets.map { account ->
                val outcome = runCatching { upstream.checkin(account.toCredential()) }
                    .getOrElse { CheckinOutcome(false, it.message ?: "签到失败") }
                BatchItem(account.label, outcome.ok, outcome.message)
            }
            done(items)
            setStatus(if (items.size == 1) items.first().message else "已为 ${items.size} 个账号完成签到")
            refreshBalanceQuietly()
        }
    }

    /**
     * Runs one bonus routine against every account of the active build.
     *
     * Each routine gets its own entry point because they hit different
     * endpoints, some only work inside a time window, and a failure in one
     * should not make another look unsuccessful.
     */
    fun runRoutine(
        label: String,
        routine: (Credential) -> AutoTaskRunner.Result,
        done: (List<BatchItem>) -> Unit = {},
    ) {
        val region = store.activeRegion()
        val targets = store.accounts(region)
        if (targets.isEmpty()) {
            setStatus("${regionLabel(region)}还没有账号")
            done(emptyList())
            return
        }
        worker.submit {
            val items = targets.map { account ->
                val result = runCatching { routine(account.toCredential()) }
                    .getOrElse { error ->
                        AutoTaskRunner.Result(
                            listOf(AutoTaskRunner.Step(label, false, error.message ?: "失败")),
                        )
                    }
                BatchItem(account.label, result.steps.all { it.ok }, result.summary)
            }
            done(items)
            setStatus("$label 已完成（${items.size} 个账号）")
            refreshBalanceQuietly()
        }
    }

    fun runStreakBonus(done: (List<BatchItem>) -> Unit = {}) =
        runRoutine("连登管家", { autoTask.runStreakBonus(it) }, done)

    fun runActivityReport(done: (List<BatchItem>) -> Unit = {}) =
        runRoutine("活跃上报", { AutoTaskRunner.Result(listOf(autoTask.reportActivity(it))) }, done)

    fun runTravel(done: (List<BatchItem>) -> Unit = {}) =
        runRoutine("猫猫旅行", { autoTask.runTravel(it) }, done)

    fun runNightOwl(done: (List<BatchItem>) -> Unit = {}) =
        runRoutine("夜猫子", { autoTask.runNightOwl(it) }, done)

    // ------------------------------------------------------------------ //
    // History
    // ------------------------------------------------------------------ //

    fun loadCalls(): List<CallRecord> = calls.load()

    /**
     * The newest calls, from the in-memory cache.
     *
     * The terminal redraws ten times a second; reading the history file at that
     * rate would be a disk hit per frame to display a dozen lines that only
     * change when a call lands.
     */
    fun recentCalls(): List<CallRecord> = recent

    fun totals(): com.wbhub.linux.bridge.AccountTotals = calls.totals()

    fun clearCalls() {
        calls.clear()
        recent = emptyList()
        publish()
    }

    fun clearTotals() {
        calls.clearTotals()
        publish()
    }

    fun trimCalls() {
        calls.trimToLimit()
        publish()
    }

    /** The size the history file occupies right now. */
    fun logBytes(): Long = calls.fileBytes()

    // ------------------------------------------------------------------ //
    // Snapshot, for the admin API and the terminal's overview page
    // ------------------------------------------------------------------ //

    /**
     * Everything either front end needs, as one object.
     *
     * Built per request rather than cached: the numbers are already in memory,
     * and a cache would be one more thing that can disagree with the truth.
     */
    fun snapshot(includeCalls: Boolean = false, callLimit: Int = 60): JSONObject {
        val active = activeAccount()
        val object0 = JSONObject()
        object0.put("version", VERSION)
        object0.put("uptime", (System.currentTimeMillis() / 1000) - startedAt)
        object0.put("status", status)
        object0.put("dataDir", Paths.home.absolutePath)

        object0.put(
            "bridge",
            JSONObject().apply {
                put("running", running)
                put("port", if (running) boundPort else settings.port)
                put("requests", BridgeStatus.requestCount.get())
                put("remote", BridgeStatus.remoteCount.get())
                put("lastRequest", BridgeStatus.lastRequest)
                put("lastError", BridgeStatus.lastError)
                put("urls", JSONArray(baseUrls()))
            },
        )

        object0.put(
            "admin",
            JSONObject().apply {
                put("running", adminRunning)
                put("port", if (adminRunning) adminBoundPort else settings.adminPort)
                put("lan", settings.adminLan)
                put("url", adminUrl())
                put("token", settings.adminToken)
            },
        )

        object0.put(
            "account",
            if (active == null) {
                JSONObject.NULL
            } else {
                JSONObject().apply {
                    put("id", active.id)
                    put("label", active.label)
                    put("region", active.region.name)
                    put("uid", active.uid)
                    put("domain", active.domain)
                    put("expiresAt", active.expiresAt)
                    put("expiry", expiryText(active))
                    put("enterprise", !active.enterpriseId.isNullOrEmpty())
                }
            },
        )

        object0.put(
            "accounts",
            JSONObject().apply {
                for (region in Wire.Region.entries) {
                    val rows = JSONArray()
                    accounts(region).forEach { account ->
                        rows.put(
                            JSONObject().apply {
                                put("id", account.id)
                                put("label", account.label)
                                put("region", region.name)
                                put("uid", account.uid)
                                put("expiry", expiryText(account))
                                put("expiresAt", account.expiresAt)
                                put("active", account.id == active?.id && region == activeRegion())
                                put("enterprise", !account.enterpriseId.isNullOrEmpty())
                            },
                        )
                    }
                    put(region.name, rows)
                }
            },
        )

        object0.put(
            "models",
            JSONArray().apply {
                models.forEach { m ->
                    put(
                        JSONObject().apply {
                            put("id", m.id)
                            put("name", m.name)
                            put("rate", m.rate)
                            put("multiplier", m.multiplier)
                            put("vendor", m.vendor)
                            put("images", m.supportsImages)
                            put("reasoning", m.supportsReasoning)
                            put("context", m.contextWindow)
                        },
                    )
                }
            },
        )

        object0.put(
            "balance",
            balance?.let { b ->
                JSONObject().apply {
                    put("total", b.total)
                    put("unlimited", b.unlimited)
                    put("cycleEnd", b.cycleEnd)
                    put(
                        "accounts",
                        JSONArray().apply {
                            b.accounts.forEach { a ->
                                put(
                                    JSONObject().apply {
                                        put("name", a.name)
                                        put("remain", a.remain)
                                        put("size", a.size)
                                        put("unlimited", a.unlimited)
                                    },
                                )
                            }
                        },
                    )
                }
            } ?: JSONObject.NULL,
        )

        object0.put(
            "login",
            when (val state = login) {
                is LoginState.Idle -> JSONObject().put("state", "idle")
                is LoginState.Waiting -> JSONObject()
                    .put("state", "waiting")
                    .put("region", state.region.name)
                    .put("url", state.authUrl)
                is LoginState.Done -> JSONObject().put("state", "done").put("message", state.nickname)
                is LoginState.Failed -> JSONObject().put("state", "failed").put("message", state.message)
            },
        )

        object0.put(
            "totals",
            JSONObject().apply {
                val all = totals().total
                put("calls", all.calls)
                put("failures", all.failures)
                put("prompt", all.promptTokens)
                put("completion", all.completionTokens)
                put("credits", all.credits)
            },
        )

        object0.put("settings", JSONObject(settings.snapshot()))

        object0.put(
            "recent",
            JSONArray().apply {
                recent.asReversed().forEach { record ->
                    put(
                        JSONObject().apply {
                            put("ts", record.timestamp)
                            put("model", record.model)
                            put("ok", record.outcome == CallRecord.Outcome.OK)
                            put("prompt", record.promptTokens)
                            put("completion", record.completionTokens)
                            put("credits", record.credits)
                            put("sourceIp", record.sourceIp)
                            put("account", record.accountLabel)
                        },
                    )
                }
            },
        )

        if (includeCalls) {
            val list = loadCalls()
            val slice = if (list.size > callLimit) list.subList(list.size - callLimit, list.size) else list
            object0.put(
                "calls",
                JSONArray().apply {
                    slice.asReversed().forEach { record ->
                        put(
                            JSONObject().apply {
                                put("ts", record.timestamp)
                                put("model", record.model)
                                put("ok", record.outcome == CallRecord.Outcome.OK)
                                put("prompt", record.promptTokens)
                                put("completion", record.completionTokens)
                                put("credits", record.credits)
                                put("detail", record.detail)
                                put("sourceIp", record.sourceIp)
                                put("account", record.accountLabel)
                                put("multiplier", record.multiplier)
                            },
                        )
                    }
                },
            )
        }
        return object0
    }

    /** The tail of the log file, newest last. */
    fun logTail(lines: Int): List<String> {
        val file = Paths.log
        if (!file.exists()) return emptyList()
        return runCatching {
            val all = file.readLines()
            if (all.size > lines) all.subList(all.size - lines, all.size) else all
        }.getOrDefault(emptyList())
    }

    // ------------------------------------------------------------------ //
    // Helpers
    // ------------------------------------------------------------------ //

    fun regionLabel(region: Wire.Region): String =
        if (region == Wire.Region.GLOBAL) "国际版" else "国内版"

    fun expiryText(account: SavedAccount): String {
        val expiresAt = account.expiresAt
        if (expiresAt <= 0) return "未知"
        val remaining = expiresAt - System.currentTimeMillis() / 1000
        return when {
            remaining <= 0 -> "已过期"
            remaining < 3600 -> "${remaining / 60} 分钟后过期"
            remaining < 86_400 -> "${remaining / 3600} 小时后过期"
            else -> "${remaining / 86_400} 天后过期"
        }
    }

    private fun Wire.Region.toRealm(): Login.Realm =
        if (this == Wire.Region.GLOBAL) Login.Realm.GLOBAL else Login.Realm.CN

    companion object {
        const val VERSION = "1.0.0"

        private const val TAG = "WBHub"
        private const val POLL_INTERVAL_MS = 1_500L
        private const val LOGIN_TIMEOUT_MS = 5 * 60 * 1000L
        private const val MODEL_REFRESH_SECONDS = 5 * 60L
        private const val CATALOGUE_CACHE = "models-cache.json"
        private const val BLOCKED_CAPTURE = "last-blocked-request.json"

        /** How many calls the overview keeps in memory. */
        private const val RECENT_LIMIT = 12
    }
}
