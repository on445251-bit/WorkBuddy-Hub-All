package com.wbhub.win

import com.wbhub.win.bridge.BridgeServer
import com.wbhub.win.bridge.BridgeStatus
import com.wbhub.win.bridge.CallLogStore
import com.wbhub.win.bridge.CallRecord
import com.wbhub.win.bridge.LocalCertificate
import com.wbhub.win.proto.AutoTaskRunner
import com.wbhub.win.proto.Balance
import com.wbhub.win.proto.CheckinOutcome
import com.wbhub.win.proto.Credential
import com.wbhub.win.proto.CredentialStore
import com.wbhub.win.proto.GrowthClient
import com.wbhub.win.proto.HubModel
import com.wbhub.win.proto.Login
import com.wbhub.win.proto.ProtoModel
import com.wbhub.win.proto.SavedAccount
import com.wbhub.win.proto.UpstreamClient
import com.wbhub.win.proto.Wire
import com.wbhub.win.proto.toHubModel
import java.awt.Desktop
import java.io.File
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

/** One account's outcome in a batch action, so each result is reported separately. */
data class BatchItem(val label: String, val ok: Boolean, val message: String)

/** Which operation is in flight, so each control can show its own indicator. */
enum class Loading { MODELS, BALANCE, CHECKIN, STREAK, ACTIVITY, TRAVEL, NIGHT, LOGIN }

/** The sign-in state machine, as the credential page renders it. */
sealed class LoginState {
    data object Idle : LoginState()
    data class Waiting(val realm: Wire.Region, val authUrl: String) : LoginState()
    data class Failed(val message: String) : LoginState()
}

/**
 * The whole program's state and the actions that change it.
 *
 * Everything the UI shows is read from here, and everything it does is a method
 * on here; that keeps the network work, the credential store, and the bridge in
 * one place instead of spread across the windows. Long operations run on one
 * background thread and publish their result back to the event thread, so no
 * screen ever blocks on the network.
 */
class App {

    val prefs = Prefs(Paths.settings)
    val settings = Settings(prefs)
    val store = CredentialStore(Paths.data, prefs)
    val calls = CallLogStore(Paths.data) { settings.callLogLimit }

    private val upstream = UpstreamClient()
    private val growth = GrowthClient()
    private val autoTask = AutoTaskRunner(growth)

    /**
     * One worker for network calls.
     *
     * Serial on purpose: the upstream is rate-limited, and a burst of parallel
     * requests from one install looks like scripted traffic. A user pressing
     * three buttons waits a little; the account stays intact.
     */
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
    var loading: Loading? = null
        private set

    @Volatile
    var status: String = ""
        private set

    @Volatile
    var checkinMessage: String = ""
        private set

    @Volatile
    var checkinItems: List<BatchItem> = emptyList()
        private set

    @Volatile
    var login: LoginState = LoginState.Idle
        private set

    /** Whether the last login attempt ended, so the page can stop its spinner. */
    @Volatile
    var loginSaved: Boolean = false
        private set

    /** Called when the program wants to tell the user something out of band. */
    @Volatile
    var notify: ((String, String) -> Unit)? = null

    fun observe(listener: () -> Unit) {
        listeners += listener
    }

    private fun publish() {
        SwingUtilities.invokeLater { listeners.forEach { runCatching { it() } } }
    }

    private fun <T> withLoading(kind: Loading, block: () -> T): T {
        loading = kind
        publish()
        val started = System.currentTimeMillis()
        return try {
            block()
        } finally {
            // Upstream answers arrive in well under a second, and an indicator
            // that flashes that briefly reads as "nothing happened".
            val elapsed = System.currentTimeMillis() - started
            if (elapsed < MIN_LOADING_MS) Thread.sleep(MIN_LOADING_MS - elapsed)
            loading = null
            publish()
        }
    }

    private fun setStatus(text: String) {
        status = text
        publish()
    }

    // ------------------------------------------------------------------ //
    // Lifecycle
    // ------------------------------------------------------------------ //

    /** Starts the periodic work: model refresh, and the bridge when asked to. */
    fun start() {
        Log.attach(Paths.log)
        Log.i(TAG, "starting; data directory ${Paths.data.absolutePath}")
        store.mirrorActiveForDaemon()
        loadCachedCatalogue()
        refreshCredentialViews()
        if (settings.autoStartBridge) startBridge()
        timer = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "wbhub-timer").apply { isDaemon = true }
        }.also { scheduled ->
            scheduled.scheduleWithFixedDelay({ refreshModelsQuietly() }, 5, MODEL_REFRESH_SECONDS, TimeUnit.SECONDS)
        }
        worker.submit { refreshModelsQuietly() }
    }

    fun shutdown() {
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

    /** Writes the CA certificate beside the log so a client can be pointed at it. */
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
    // Accounts
    // ------------------------------------------------------------------ //

    fun activeRegion(): Wire.Region = store.activeRegion()

    fun activeAccount(): SavedAccount? = store.activeAccount()

    fun credential(): Credential? = store.active()

    fun accounts(region: Wire.Region): List<SavedAccount> = store.accounts(region)

    fun switchRegion(region: Wire.Region) {
        store.setActiveRegion(region)
        refreshCredentialViews()
        setStatus("已切换到${regionLabel(region)}账号")
        worker.submit {
            refreshModelsQuietly()
            refreshBalanceQuietly()
        }
    }

    fun switchAccount(accountId: String) {
        val region = store.activeRegion()
        store.selectAccount(region, accountId)
        refreshCredentialViews()
        setStatus("已切换账号")
        worker.submit {
            refreshModelsQuietly()
            refreshBalanceQuietly()
        }
    }

    fun deleteAccount(accountId: String) {
        val region = store.activeRegion()
        store.delete(region, accountId)
        refreshCredentialViews()
        setStatus("已删除账号")
        worker.submit {
            refreshModelsQuietly()
            refreshBalanceQuietly()
        }
    }

    /** Removes every account of one build, which is what signing out means. */
    fun signOut(region: Wire.Region) {
        store.clear(region)
        refreshCredentialViews()
        setStatus("已退出${regionLabel(region)}账号")
        publish()
    }

    private fun refreshCredentialViews() {
        // The bridge resolves the account per request, so nothing has to be
        // restarted for a switch to take effect; only what is displayed changes.
        publish()
    }

    // ------------------------------------------------------------------ //
    // Login
    // ------------------------------------------------------------------ //

    /**
     * Opens the browser on the upstream's sign-in page and waits for the token.
     *
     * The flow is the official CLI's: ask for a state, send the user to the URL
     * it hands back, then poll until the account is authorised. It produces the
     * API token, which a browser cookie never is.
     */
    fun login(region: Wire.Region) {
        if (!loginRunning.compareAndSet(false, true)) return
        loginSaved = false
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
            openBrowser(session.authUrl)
            val deadline = System.currentTimeMillis() + LOGIN_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                val result = runCatching { Login.poll(session.state, realm) }.getOrNull()
                when (result) {
                    is Login.Poll.Done -> {
                        store.save(region, result.credential)
                        store.setActiveRegion(region)
                        login = LoginState.Idle
                        loginSaved = true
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

    private fun openBrowser(url: String) {
        runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
            } else {
                ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start()
            }
        }.onFailure { Log.w(TAG, "cannot open a browser", it) }
    }

    // ------------------------------------------------------------------ //
    // Models and balance
    // ------------------------------------------------------------------ //

    /** Fetches the catalogue and publishes it; failures keep the previous list. */
    fun refreshModels() {
        worker.submit {
            withLoading(Loading.MODELS) { refreshModelsQuietly() }
        }
    }

    private fun refreshModelsQuietly() {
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
     * window opens; a client asking for models in that gap would otherwise be
     * told there are none. This is display-only — the first live fetch replaces
     * it — so a stale entry can cost no more than a rejected model name, and
     * that is reported clearly enough.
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

    /** Keeps [models] on disk so the next start has a list before the network does. */    private fun saveCatalogueCache() {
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
     * client's own content — useful for the person debugging, uninteresting to
     * anyone else, and never sent anywhere.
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
        worker.submit {
            withLoading(Loading.BALANCE) { refreshBalanceQuietly() }
        }
    }

    private fun refreshBalanceQuietly() {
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
    fun checkin(all: Boolean = false) {
        val region = store.activeRegion()
        val targets = if (all) store.accounts(region) else listOfNotNull(store.activeAccount())
        if (targets.isEmpty()) {
            checkinMessage = "${regionLabel(region)}还没有账号"
            publish()
            return
        }
        worker.submit {
            val items = withLoading(Loading.CHECKIN) {
                targets.map { account ->
                    val outcome = runCatching { upstream.checkin(account.toCredential()) }
                        .getOrElse { CheckinOutcome(false, it.message ?: "签到失败") }
                    BatchItem(account.label, outcome.ok, outcome.message)
                }
            }
            checkinItems = items
            checkinMessage = if (items.size == 1) {
                items.first().message
            } else {
                "已为 ${items.size} 个账号完成签到"
            }
            publish()
            refreshBalanceQuietly()
        }
    }

    /**
     * Runs one bonus routine against every account of the active build.
     *
     * Each routine gets its own button because they hit different endpoints,
     * some only work inside a time window, and a failure in one should not make
     * another look unsuccessful.
     */
    fun runRoutine(label: String, kind: Loading, routine: (Credential) -> AutoTaskRunner.Result) {
        val region = store.activeRegion()
        val targets = store.accounts(region)
        if (targets.isEmpty()) {
            checkinMessage = "${regionLabel(region)}还没有账号"
            checkinItems = emptyList()
            publish()
            return
        }
        worker.submit {
            val items = withLoading(kind) {
                targets.map { account ->
                    val result = runCatching { routine(account.toCredential()) }
                        .getOrElse { error ->
                            AutoTaskRunner.Result(
                                listOf(AutoTaskRunner.Step(label, false, error.message ?: "失败")),
                            )
                        }
                    BatchItem(account.label, result.steps.all { it.ok }, result.summary)
                }
            }
            checkinItems = items
            checkinMessage = "$label 已完成（${items.size} 个账号）"
            publish()
            refreshBalanceQuietly()
        }
    }

    fun runStreakBonus() = runRoutine("连登管家", Loading.STREAK) { autoTask.runStreakBonus(it) }

    fun runActivityReport() = runRoutine("活跃上报", Loading.ACTIVITY) {
        AutoTaskRunner.Result(listOf(autoTask.reportActivity(it)))
    }

    fun runTravel() = runRoutine("猫猫旅行", Loading.TRAVEL) { autoTask.runTravel(it) }

    fun runNightOwl() = runRoutine("夜猫子", Loading.NIGHT) { autoTask.runNightOwl(it) }

    // ------------------------------------------------------------------ //
    // History
    // ------------------------------------------------------------------ //

    fun loadCalls(): List<CallRecord> = calls.load()

    fun totals(): com.wbhub.win.bridge.AccountTotals = calls.totals()

    fun clearCalls() {
        calls.clear()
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
        private const val TAG = "WBHub"
        private const val MIN_LOADING_MS = 350L
        private const val POLL_INTERVAL_MS = 1_500L
        private const val LOGIN_TIMEOUT_MS = 5 * 60 * 1000L
        private const val MODEL_REFRESH_SECONDS = 5 * 60L
        private const val CATALOGUE_CACHE = "models-cache.json"
        private const val BLOCKED_CAPTURE = "last-blocked-request.json"
    }
}
