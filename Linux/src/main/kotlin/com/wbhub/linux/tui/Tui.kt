package com.wbhub.linux.tui

import com.wbhub.linux.Hub
import com.wbhub.linux.LoginState
import com.wbhub.linux.Paths
import com.wbhub.linux.bridge.BridgeStatus
import com.wbhub.linux.bridge.CallRecord
import com.wbhub.linux.proto.Wire
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The pages the tab bar switches between. */
enum class Tab(val label: String) {
    OVERVIEW("概览"),
    ACCOUNTS("账号"),
    BRIDGE("端点"),
    CALLS("记录"),
    SETTINGS("设置"),
    LOGS("日志"),
}

/**
 * The terminal front end.
 *
 * It owns no state of its own beyond which page is open and where the caret is:
 * everything shown is read from [Hub] on each frame, so a change made through
 * the admin server appears here within a tick without either side notifying the
 * other.
 */
class Tui(private val hub: Hub) {

    private var screen = Screen(24, 80)
    private var tab = Tab.OVERVIEW

    /** Selected row on the current page. */
    private var row = 0

    /** Scroll offset for the pages that can hold more than fits. */
    private var scroll = 0

    /** An in-progress edit of one field. */
    private var edit: Edit? = null

    /** A pending confirmation, and what it would do. */
    private var confirm: Confirm? = null

    /** Whether the help overlay is open. */
    private var help = false

    private var message = ""
    private var messageAt = 0L

    // The pages that show history read it from disk, which is far too slow to
    // do on every frame at ten frames a second. Each of these is refreshed on a
    // short timer instead, and a key press forces the one it affects.
    private var callsCache: List<CallRecord> = emptyList()
    private var totalsCache: com.wbhub.linux.bridge.AccountTotals =
        com.wbhub.linux.bridge.AccountTotals()
    private var callsAt = 0L
    private var logCache: List<String> = emptyList()
    private var logAt = 0L

    private fun refreshCalls(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - callsAt < 1_200) return
        callsAt = now
        callsCache = hub.loadCalls()
        totalsCache = hub.totals()
    }

    private fun refreshLog(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - logAt < 900) return
        logAt = now
        logCache = hub.logTail(400)
    }

    private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)

    // ------------------------------------------------------------------ //
    // Loop
    // ------------------------------------------------------------------ //

    /**
     * Runs the interface until the user leaves it.
     *
     * Returns false when there was no terminal to drive, so the caller can fall
     * back to serving headless instead of pretending a UI opened.
     */
    fun run(): Boolean {
        if (!Term.open()) return false
        hub.start()
        try {
            while (true) {
                Term.measure()
                if (screen.rows != Term.rows || screen.cols != Term.cols) {
                    screen.resize(Term.rows, Term.cols)
                    screen.invalidate()
                }
                render()
                screen.flush { Term.write(it) }
                val key = Term.readKey() ?: continue
                if (!handle(key)) return true
            }
        } finally {
            hub.shutdown()
            Term.close()
        }
    }

    /**
     * Renders one frame to a string, for `--render` and for tests.
     *
     * [keys] is a comma-separated script of keys to feed first, so a layout can
     * be checked in the state a few presses would reach — and so a key handler
     * that walks off the end of a list fails here rather than in someone's
     * terminal.
     */
    fun renderOnce(rows: Int, cols: Int, page: Tab, keys: String = ""): String {
        screen = Screen(rows, cols)
        tab = page
        replay(keys)
        render()
        val sb = StringBuilder("\u001b[2J")
        // The buffer starts empty, so the first flush emits every row.
        screen.flush { sb.append(it) }
        return sb.toString()
    }

    /** Feeds a scripted key sequence; names for the keys that are not characters. */
    private fun replay(script: String) {
        if (script.isBlank()) return
        for (token in script.split(',')) {
            val name = token.trim()
            when (name.lowercase()) {
                "" -> Unit
                "up" -> handle(Key.Special(Nav.UP))
                "down" -> handle(Key.Special(Nav.DOWN))
                "left" -> handle(Key.Special(Nav.LEFT))
                "right" -> handle(Key.Special(Nav.RIGHT))
                "tab" -> handle(Key.Special(Nav.TAB))
                "btab" -> handle(Key.Special(Nav.BTAB))
                "enter" -> handle(Key.Special(Nav.ENTER))
                "esc" -> handle(Key.Special(Nav.ESC))
                "pgup" -> handle(Key.Special(Nav.PGUP))
                "pgdn" -> handle(Key.Special(Nav.PGDN))
                "backspace" -> handle(Key.Special(Nav.BACKSPACE))
                "space" -> handle(Key.Ch(' '))
                // A run of characters is typed one at a time, which is what a
                // text field would see.
                else -> name.forEach { handle(Key.Ch(it)) }
            }
        }
    }

    private fun toast(text: String) {
        message = text
        messageAt = System.currentTimeMillis()
    }

    // ------------------------------------------------------------------ //
    // Frame
    // ------------------------------------------------------------------ //

    private fun render() {
        screen.clear()
        val w = screen.cols
        val h = screen.rows
        if (w < 52 || h < 14) {
            screen.center(0, h / 2, "终端太小（至少 52×14）", Style.WARN, w)
            return
        }
        // The page that is about to draw is the only one whose history has to
        // be fresh; the others would be a disk read for nothing.
        if (tab == Tab.CALLS) refreshCalls()
        if (tab == Tab.LOGS) refreshLog()
        drawHeader(w)
        drawTabs(w)
        val bodyTop = 2
        val bodyHeight = h - 3
        when (tab) {
            Tab.OVERVIEW -> drawOverview(0, bodyTop, w, bodyHeight)
            Tab.ACCOUNTS -> drawAccounts(0, bodyTop, w, bodyHeight)
            Tab.BRIDGE -> drawFields(0, bodyTop, w, bodyHeight, bridgeFields(), "端点设置")
            Tab.CALLS -> drawCalls(0, bodyTop, w, bodyHeight)
            Tab.SETTINGS -> drawFields(0, bodyTop, w, bodyHeight, settingsFields(), "服务设置")
            Tab.LOGS -> drawLogs(0, bodyTop, w, bodyHeight)
        }
        drawFooter(w, h)
        if (help) drawHelp(w, h)
        drawLogin(w, h)
        drawConfirm(w, h)
        drawEdit()
    }

    private fun drawHeader(w: Int) {
        val now = clock.format(Date())
        val state = if (hub.running) "运行中 :${hub.boundPort}" else "已停止"
        val stateStyle = if (hub.running) Style.OK else Style.WARN
        screen.fill(0, 0, w, 1, " ", Style(reverse = true))
        screen.put(1, 0, " WorkBuddy Hub · Linux ", Style(reverse = true, bold = true))
        screen.put(24, 0, "v${Hub.VERSION}", Style(reverse = true, dim = true))
        // Right-aligned so the clock and the state do not drift as the port
        // number changes width.
        val tail = "$state  $now "
        val tailX = w - Screen.displayWidth(tail) - 1
        if (tailX > 26) {
            screen.put(tailX, 0, state, stateStyle.copy(reverse = true, bold = true))
            screen.put(tailX + Screen.displayWidth(state) + 2, 0, "$now ", Style(reverse = true, dim = true))
        }
    }

    private fun drawTabs(w: Int) {
        var x = 1
        Tab.entries.forEachIndexed { index, item ->
            val label = " ${index + 1} ${item.label} "
            val style = if (item == tab) Style.SELECTED_BOLD else Style.DIM
            screen.put(x, 1, label, style)
            x += Screen.displayWidth(label) + 1
        }
        val right = "Tab 切换"
        if (w > x + right.length + 2) {
            screen.right(0, 1, right, Style.DIM, w - 1)
        }
    }

    private fun drawFooter(w: Int, h: Int) {
        screen.hline(0, h - 2, w, Style.BORDER)
        val hints = when (tab) {
            Tab.OVERVIEW -> "s 启停  R 重启  r 刷新  l 登录  c 签到"
            Tab.ACCOUNTS -> "↑↓ 选择  Enter 切换  d 删除  l 登录国内  L 登录国际"
            Tab.BRIDGE -> "↑↓ 选择  Enter 编辑/切换  o 导出证书"
            Tab.CALLS -> "↑↓ 滚动  PgUp/PgDn 翻页  x 清空"
            Tab.SETTINGS -> "↑↓ 选择  Enter 编辑/切换"
            Tab.LOGS -> "↑↓ 滚动  PgUp/PgDn 翻页"
        }
        val base = " 1-6 页面  Tab 下一个  ? 帮助  q 退出"
        screen.put(1, h - 1, hints, Style.DIM)
        val room = w - Screen.displayWidth(hints) - 3
        if (room > Screen.displayWidth(base)) {
            screen.right(0, h - 1, base, Style.DIM, w - 1)
        }
        val age = System.currentTimeMillis() - messageAt
        if (message.isNotEmpty() && age < 8_000) {
            val text = Screen.truncate(" $message ", w - 2)
            screen.put(1, h - 2, text, Style.ACCENT)
        }
    }

    // ------------------------------------------------------------------ //
    // Overview
    // ------------------------------------------------------------------ //

    private fun drawOverview(x: Int, y: Int, w: Int, h: Int) {
        // Side by side once each column is wide enough to hold a status line;
        // below that the two boxes stack, which stays readable on an 80-column
        // terminal.
        val sideBySide = w >= 92
        // One column between the boxes, so their borders do not merge into a
        // double line that reads as a single box with a divider.
        val leftWidth = if (sideBySide) w / 2 - 1 else w
        val leftHeight = if (sideBySide) h else h / 2
        drawStatusBox(x, y, leftWidth, leftHeight)
        if (sideBySide) {
            drawRecentBox(x + leftWidth + 1, y, w - leftWidth - 1, h)
        } else if (h > 12) {
            drawRecentBox(x, y + leftHeight, w, h - leftHeight)
        }
    }

    private fun drawStatusBox(x: Int, y: Int, w: Int, h: Int) {
        screen.box(x, y, w, h, title = "状态")
        if (w < 20 || h < 4) return
        val active = hub.activeAccount()
        val balance = hub.balance
        var line = y + 1
        val labelWidth = 8
        fun entry(label: String, value: String, style: Style = Style.DEFAULT) {
            if (line >= y + h - 1) return
            screen.put(x + 2, line, Screen.pad(label, labelWidth), Style.DIM)
            screen.text(x + 2 + labelWidth + 1, line, value, style, w - labelWidth - 5)
            line++
        }
        entry(
            "服务",
            if (hub.running) "运行中 · 监听 ${if (hub.settings.lanEnabled) "0.0.0.0" else "127.0.0.1"}:${hub.boundPort}" else "已停止",
            if (hub.running) Style.OK else Style.WARN,
        )
        entry("请求", "${BridgeStatus.requestCount.get()} 次（局域网 ${BridgeStatus.remoteCount.get()}）")
        if (BridgeStatus.lastRequest.isNotEmpty()) entry("最近", BridgeStatus.lastRequest, Style.DIM)
        if (BridgeStatus.lastError.isNotEmpty()) entry("错误", BridgeStatus.lastError, Style.ERR)
        entry(
            "账号",
            if (active == null) "未登录" else "${active.label} · ${hub.regionLabel(active.region)} · ${hub.expiryText(active)}",
            if (active == null) Style.WARN else Style.DEFAULT,
        )
        entry(
            "余额",
            when {
                balance == null -> "—"
                balance.unlimited -> "不限量"
                else -> "%.2f 积分".format(balance.total)
            },
            Style.ACCENT,
        )
        entry("模型", "${hub.models.size} 个可用")
        entry("管理", if (hub.adminRunning) "http://127.0.0.1:${hub.adminBoundPort}" else "未启用")
        if (h > 12) {
            val urls = hub.baseUrls()
            if (urls.isNotEmpty()) {
                line++
                if (line < y + h - 1) {
                    screen.put(x + 2, line, "Base URL", Style.DIM)
                    line++
                }
                urls.take(3).forEach { url ->
                    if (line < y + h - 1) {
                        screen.text(x + 3, line, url, Style.ACCENT, w - 5)
                        line++
                    }
                }
            }
        }
        if (h > 14 && line < y + h - 1) {
            line++
            if (line < y + h - 1) {
                screen.put(x + 2, line, "API Key", Style.DIM)
                screen.text(x + 2 + 9, line, hub.settings.apiKey, Style.DEFAULT, w - 14)
            }
        }
    }

    private fun drawRecentBox(x: Int, y: Int, w: Int, h: Int) {
        screen.box(x, y, w, h, title = "最近调用")
        if (w < 24 || h < 4) return
        val calls = hub.recentCalls().asReversed().take(h - 2)
        if (calls.isEmpty()) {
            screen.put(x + 2, y + 1, "还没有调用记录", Style.DIM)
            return
        }
        var line = y + 1
        for (record in calls) {
            if (line >= y + h - 1) break
            val mark = if (record.outcome == CallRecord.Outcome.OK) "●" else "✕"
            val markStyle = if (record.outcome == CallRecord.Outcome.OK) Style.OK else Style.ERR
            screen.put(x + 2, line, mark, markStyle)
            screen.put(x + 4, line, record.timeText, Style.DIM)
            val modelRoom = w - 24
            screen.text(x + 16, line, record.model, Style.DEFAULT, modelRoom)
            screen.right(x, line, "${record.totalTokens}t", Style.DIM, w - 2)
            line++
        }
    }

    // ------------------------------------------------------------------ //
    // Accounts
    // ------------------------------------------------------------------ //

    private fun accountRows(): List<SavedAccountRow> {
        val rows = mutableListOf<SavedAccountRow>()
        for (region in Wire.Region.entries) {
            rows += SavedAccountRow.Header(region, hub.activeRegion() == region)
            val accounts = hub.accounts(region)
            if (accounts.isEmpty()) {
                rows += SavedAccountRow.Empty
            } else {
                accounts.forEach { account ->
                    rows += SavedAccountRow.Account(region, account)
                }
            }
        }
        return rows
    }

    private fun drawAccounts(x: Int, y: Int, w: Int, h: Int) {
        screen.box(x, y, w, h, title = "账号")
        if (w < 24 || h < 4) return
        val rows = accountRows()
        row = row.coerceIn(0, (rows.size - 1).coerceAtLeast(0))
        var line = y + 1
        rows.forEachIndexed { index, item ->
            if (line >= y + h - 1) return@forEachIndexed
            val selected = index == row
            when (item) {
                is SavedAccountRow.Header -> {
                    // Selected headers are highlighted the same way as rows, so
                    // the cursor is visible wherever it sits in the list.
                    if (selected) screen.fill(x + 1, line, w - 2, 1, " ", Style.SELECTED)
                    val text = " ${hub.regionLabel(item.region)} "
                    screen.put(x + 1, line, text, if (selected) Style.SELECTED_BOLD else Style.BOLD)
                    if (item.active) {
                        screen.put(
                            x + 1 + Screen.displayWidth(text),
                            line,
                            "(当前)",
                            if (selected) Style.SELECTED else Style.DIM,
                        )
                    }
                    line++
                }
                is SavedAccountRow.Empty -> {
                    screen.put(x + 3, line, "还没有账号，按 l 登录", if (selected) Style.SELECTED else Style.DIM)
                    line++
                }
                is SavedAccountRow.Account -> {
                    if (selected) screen.fill(x + 1, line, w - 2, 1, " ", Style.SELECTED)
                    val mark = if (item.account.id == hub.activeAccount()?.id) "●" else "○"
                    screen.put(x + 3, line, mark, if (selected) Style.SELECTED else Style.OK)
                    screen.text(x + 5, line, item.account.label, if (selected) Style.SELECTED_BOLD else Style.DEFAULT, 20)
                    screen.put(x + 27, line, "uid " + item.account.uid.take(10), if (selected) Style.SELECTED else Style.DIM)
                    val expiry = hub.expiryText(item.account)
                    val expiryStyle = if (expiry == "已过期") Style.ERR else Style.DIM
                    screen.right(x, line, expiry, if (selected) Style.SELECTED else expiryStyle, w - 2)
                    line++
                }
            }
        }
    }

    // ------------------------------------------------------------------ //
    // Field pages
    // ------------------------------------------------------------------ //

    private class Field(
        val label: String,
        val hint: String,
        val value: () -> String,
        val onText: ((String) -> Unit)? = null,
        val onToggle: (() -> Unit)? = null,
        val onAction: (() -> Unit)? = null,
        val numeric: Boolean = false,
        val secret: Boolean = false,
        val note: String = "",
    )

    private fun bridgeFields(): List<Field> {
        val s = hub.settings
        fun restart() {
            if (hub.running) hub.restartBridge()
        }
        return listOf(
            Field("端口", "监听端口，改动会重启服务", { s.port.toString() }, { v -> v.toIntOrNull()?.let { s.port = it; restart() } }, numeric = true),
            Field("API Key", "本机客户端使用的凭据", { s.apiKey }, { v -> s.apiKey = v; restart() }),
            Field("局域网", "允许局域网设备访问", { if (s.lanEnabled) "开" else "关" }, onToggle = { s.lanEnabled = !s.lanEnabled; restart() }),
            Field("LAN Key", "局域网设备使用的凭据", { s.lanKey }, { v -> s.lanKey = v; restart() }),
            Field("HTTPS", "在端口+1上再开一个 TLS 监听", { if (s.httpsEnabled) "开" else "关" }, onToggle = { s.httpsEnabled = !s.httpsEnabled; restart() }),
            Field("Anthropic", "/v1/messages 方言", { if (s.formatAnthropic) "开" else "关" }, onToggle = { s.formatAnthropic = !s.formatAnthropic; restart() }),
            Field("Responses", "/v1/responses 方言", { if (s.formatResponses) "开" else "关" }, onToggle = { s.formatResponses = !s.formatResponses; restart() }),
            Field("伪装身份", "改写客户端自报身份，否则上游会拒绝", { if (s.disguiseIdentity) "开" else "关" }, onToggle = { s.disguiseIdentity = !s.disguiseIdentity; restart() }),
            Field("聚合非流式", "上游只有流式，打开后本机聚合（首字变慢）", { if (s.aggregateNonStream) "开" else "关" }, onToggle = { s.aggregateNonStream = !s.aggregateNonStream; restart() }),
            Field("记录拦截", "被上游拒绝时把请求存到数据目录", { if (s.captureBlocked) "开" else "关" }, onToggle = { s.captureBlocked = !s.captureBlocked }),
            Field("", "", { "" }, onAction = {
                if (hub.running) {
                    hub.stopBridge()
                    toast("服务已停止")
                } else {
                    hub.startBridge()
                    toast(if (hub.running) "服务已启动" else "启动失败，端口可能被占用")
                }
            }, note = "toggle-service"),
            Field("", "", { "" }, onAction = {
                hub.restartBridge()
                toast("服务已重启")
            }, note = "restart-service"),
            Field("", "", { "" }, onAction = {
                val file = hub.exportIssuer()
                toast(if (file == null) "还没有证书，先开启 HTTPS 并启动一次" else "CA 已导出：${file.absolutePath}")
            }, note = "export-ca"),
        )
    }

    private fun settingsFields(): List<Field> {
        val s = hub.settings
        return listOf(
            Field("管理服务", "浏览器管理界面的开关", { if (s.adminEnabled) "开" else "关" }, onToggle = {
                s.adminEnabled = !s.adminEnabled
                if (s.adminEnabled) hub.startAdmin() else hub.stopAdmin()
            }),
            Field("管理端口", "管理界面监听端口", { s.adminPort.toString() }, { v ->
                v.toIntOrNull()?.let {
                    s.adminPort = it
                    if (hub.adminRunning) hub.restartAdmin()
                }
            }, numeric = true),
            Field("局域网管理", "允许从局域网打开管理界面", { if (s.adminLan) "开" else "关" }, onToggle = {
                s.adminLan = !s.adminLan
                if (hub.adminRunning) hub.restartAdmin()
            }),
            Field("管理令牌", "管理 API 的 Bearer Token", { s.adminToken }, { v -> if (v.isNotBlank()) s.adminToken = v }, secret = true),
            Field("", "", { "" }, onAction = {
                hub.settings.rotateAdminToken()
                toast("令牌已重新生成")
            }, note = "rotate-token"),
            Field("自动启动", "进程启动时自动开服务", { if (s.autoStartBridge) "开" else "关" }, onToggle = { s.autoStartBridge = !s.autoStartBridge }),
            Field("保留记录", "调用记录条数上限", { s.callLogLimit.toString() }, { v ->
                v.toIntOrNull()?.let { s.callLogLimit = it; hub.trimCalls() }
            }, numeric = true),
            Field("", "", { "" }, onAction = {
                hub.clearCalls()
                refreshCalls(force = true)
                toast("调用记录已清空")
            }, note = "clear-calls"),
            Field("", "", { "" }, onAction = {
                hub.clearTotals()
                toast("累计统计已重置")
            }, note = "clear-totals"),
            Field("数据目录", "设置、账号、记录都在这里", { Paths.home.absolutePath }, note = "readonly"),
        )
    }

    private fun fieldLabel(field: Field, index: Int): String = when (field.note) {
        "toggle-service" -> if (hub.running) "停止服务" else "启动服务"
        "restart-service" -> "重启服务"
        "export-ca" -> "导出 CA 证书"
        "rotate-token" -> "重新生成令牌"
        "clear-calls" -> "清空调用记录"
        "clear-totals" -> "重置累计统计"
        else -> field.label.ifEmpty { "第 ${index + 1} 项" }
    }

    private fun drawFields(x: Int, y: Int, w: Int, h: Int, fields: List<Field>, title: String) {
        screen.box(x, y, w, h, title = title)
        if (w < 30 || h < 4) return
        row = row.coerceIn(0, (fields.size - 1).coerceAtLeast(0))
        val visible = h - 2
        if (row < scroll) scroll = row
        if (row >= scroll + visible) scroll = row - visible + 1
        val labelWidth = 12
        var line = y + 1
        for (index in scroll until fields.size) {
            if (line >= y + h - 1) break
            val field = fields[index]
            val selected = index == row
            val isAction = field.onAction != null
            val label = fieldLabel(field, index)
            if (selected) screen.fill(x + 1, line, w - 2, 1, " ", Style.SELECTED)
            val baseStyle = if (selected) Style.SELECTED else Style.DEFAULT
            if (isAction) {
                val button = "[ $label ]"
                screen.put(x + 3, line, button, if (selected) Style.SELECTED_BOLD else Style.ACCENT)
            } else {
                screen.put(x + 2, line, Screen.pad(label, labelWidth), if (selected) Style.SELECTED else Style.DIM)
                // While a field is being edited its own buffer is shown, not the
                // stored value: the settings only change when the edit is
                // committed, so reading them here would show nothing as the user
                // types.
                val editing = edit?.takeIf { index == row }
                val raw = editing?.buffer?.toString() ?: field.value()
                val shown = when {
                    editing != null -> raw
                    field.secret && raw.length > 8 -> raw.take(4) + "…" + raw.takeLast(4)
                    else -> raw
                }
                val valueStyle = when {
                    selected -> Style.SELECTED_BOLD
                    field.note == "readonly" -> Style.DIM
                    else -> Style.DEFAULT
                }
                screen.text(x + 2 + labelWidth + 1, line, shown, valueStyle, w - labelWidth - 5)
            }
            line++
        }
        // The hint for the selected row sits on the last line of the box, which
        // is the one place it cannot collide with the list itself.
        val focused = fields.getOrNull(row)
        val hintY = y + h - 1
        if (focused != null && hintY > y) {
            val hint = when {
                focused.note == "readonly" -> "只读"
                focused.onAction != null -> "Enter 执行"
                focused.onToggle != null -> "Enter / 空格 切换"
                else -> "Enter 编辑"
            } + (if (focused.hint.isNotEmpty()) " · ${focused.hint}" else "")
            screen.put(x + 2, hintY, " " + Screen.truncate(hint, w - 4) + " ", Style.DIM)
        }
    }

    // ------------------------------------------------------------------ //
    // Calls
    // ------------------------------------------------------------------ //

    private fun drawCalls(x: Int, y: Int, w: Int, h: Int) {
        val totals = totalsCache.total
        screen.box(x, y, w, h, title = "调用记录")
        if (w < 40 || h < 5) return
        val header = "  时间            模型                     Tokens     积分   来源"
        screen.put(x + 1, y + 1, Screen.pad(header, w - 2), Style.DIM)
        val records = callsCache.asReversed()
        val visible = h - 4
        val maxScroll = (records.size - visible).coerceAtLeast(0)
        scroll = scroll.coerceIn(0, maxScroll)
        var line = y + 2
        if (records.isEmpty()) {
            screen.put(x + 3, line, "还没有调用记录", Style.DIM)
        }
        for (index in scroll until records.size) {
            if (line >= y + h - 2) break
            val record = records[index]
            val mark = if (record.outcome == CallRecord.Outcome.OK) "●" else "✕"
            screen.put(x + 1, line, mark, if (record.outcome == CallRecord.Outcome.OK) Style.OK else Style.ERR)
            screen.put(x + 3, line, record.timeText, Style.DIM)
            screen.text(x + 17, line, record.model, Style.DEFAULT, 24)
            // Right edges rather than left ones, so the numeric columns stay put
            // whatever the model name's length.
            screen.right(x, line, "${record.promptTokens}/${record.completionTokens}", Style.DIM, w - 26)
            val credits = if (record.outcome == CallRecord.Outcome.OK) "%.3f".format(record.credits) else "—"
            screen.right(x, line, credits, Style.ACCENT, w - 14)
            val source = if (record.isRemote) record.sourceIp else "本机"
            screen.right(x, line, source, Style.DIM, w - 2)
            line++
        }
        val summary = "累计 ${totals.calls} 次成功 / ${totals.failures} 次失败 · " +
            "${totals.totalTokens} tokens · %.2f 积分".format(totals.credits)
        screen.put(x + 2, y + h - 1, " " + Screen.truncate(summary, w - 4) + " ", Style.DIM)
    }

    // ------------------------------------------------------------------ //
    // Logs
    // ------------------------------------------------------------------ //

    private fun drawLogs(x: Int, y: Int, w: Int, h: Int) {
        screen.box(x, y, w, h, title = "运行日志")
        if (w < 20 || h < 4) return
        val lines = logCache
        val visible = h - 2
        val maxScroll = (lines.size - visible).coerceAtLeast(0)
        scroll = scroll.coerceIn(0, maxScroll)
        var line = y + 1
        for (index in scroll until lines.size) {
            if (line >= y + h - 1) break
            val text = lines[index]
            val style = when {
                text.contains(" E ") -> Style.ERR
                text.contains(" W ") -> Style.WARN
                else -> Style.DIM
            }
            screen.text(x + 1, line, text, style, w - 2)
            line++
        }
    }

    // ------------------------------------------------------------------ //
    // Overlays
    // ------------------------------------------------------------------ //

    private fun drawHelp(w: Int, h: Int) {
        val lines = listOf(
            "1-6        切换页面",
            "Tab / ⇧Tab  下一页 / 上一页",
            "↑ ↓        移动选择",
            "Enter      编辑 / 切换 / 执行",
            "空格       切换开关",
            "s          启动或停止服务",
            "R          重启服务",
            "r          刷新模型与余额",
            "l / L      登录国内版 / 国际版",
            "c          签到（当前账号）",
            "o          导出 CA 证书",
            "x          清空调用记录",
            "?          关闭本帮助",
            "q          退出（服务同时停止）",
        )
        val boxWidth = (lines.maxOf { Screen.displayWidth(it) } + 8).coerceAtMost(w - 4)
        val boxHeight = lines.size + 4
        if (h < boxHeight + 2) return
        val bx = (w - boxWidth) / 2
        val by = (h - boxHeight) / 2
        screen.fill(bx, by, boxWidth, boxHeight, " ", Style.DEFAULT)
        screen.box(bx, by, boxWidth, boxHeight, title = "快捷键")
        lines.forEachIndexed { index, text ->
            screen.put(bx + 3, by + 2 + index, text, Style.DEFAULT)
        }
    }

    private fun drawLogin(w: Int, h: Int) {
        val state = hub.login
        if (state !is LoginState.Waiting && state !is LoginState.Failed) return
        val boxWidth = (w - 8).coerceAtMost(96)
        val boxHeight = 8
        val bx = (w - boxWidth) / 2
        val by = (h - boxHeight) / 2
        screen.fill(bx, by, boxWidth, boxHeight, " ", Style.DEFAULT)
        screen.box(bx, by, boxWidth, boxHeight, title = "登录")
        when (state) {
            is LoginState.Waiting -> {
                screen.put(bx + 2, by + 2, "在浏览器打开下面的地址完成授权，完成后这里会自动继续：", Style.DEFAULT)
                screen.put(bx + 2, by + 3, "按 o 用本机浏览器打开", Style.DIM)
                // A URL is one unbreakable token, so it is shown across the full
                // width and wrapped rather than truncated.
                val url = state.authUrl
                var line = by + 4
                var index = 0
                while (index < url.length && line < by + boxHeight - 1) {
                    val (piece, next) = takeColumns(url, index, boxWidth - 4)
                    screen.put(bx + 2, line, piece, Style.ACCENT)
                    index = next
                    line++
                }
            }
            is LoginState.Failed -> {
                screen.put(bx + 2, by + 2, "登录失败：${state.message}", Style.ERR)
                screen.put(bx + 2, by + 4, "按 Esc 关闭，再按 l 重试", Style.DIM)
            }
            else -> Unit
        }
    }

    private fun drawConfirm(w: Int, h: Int) {
        val pending = confirm ?: return
        val boxWidth = (Screen.displayWidth(pending.text) + 8).coerceAtMost(w - 4)
        val bx = (w - boxWidth) / 2
        val by = h / 2 - 2
        screen.fill(bx, by, boxWidth, 5, " ", Style.DEFAULT)
        screen.box(bx, by, boxWidth, 5, title = "确认")
        screen.put(bx + 3, by + 2, Screen.truncate(pending.text, boxWidth - 6), Style.DEFAULT)
        screen.put(bx + 3, by + 3, "y 确认   其它键取消", Style.DIM)
    }

    private fun drawEdit() {
        val current = edit ?: return
        // The caret is placed after what has been typed, measured in columns
        // rather than characters so a Chinese value lines up.
        screen.cursorX = (current.x + Screen.displayWidth(current.buffer.toString()))
            .coerceIn(0, screen.cols - 1)
        screen.cursorY = current.y
        screen.cursorVisible = true
    }

    // ------------------------------------------------------------------ //
    // Input
    // ------------------------------------------------------------------ //

    /** Handles one key; returns false when the program should exit. */
    private fun handle(key: Key): Boolean {
        // A confirmation and an edit both swallow everything else, in that
        // order: an edit is opened from a list the confirmation covers.
        confirm?.let { pending ->
            confirm = null
            if (key is Key.Ch && key.c.equals('y', ignoreCase = true)) pending.action()
            return true
        }
        edit?.let { current ->
            handleEdit(current, key)
            return true
        }
        if (help) {
            help = false
            return true
        }
        // The login overlay is informational; Esc dismisses a failure.
        val loginState = hub.login
        if (loginState is LoginState.Failed && key is Key.Special && key.nav == Nav.ESC) {
            hub.dismissLogin()
            return true
        }
        if (loginState is LoginState.Waiting && key is Key.Ch && key.c.equals('o')) {
            hub.openCurrentLoginUrl()
            return true
        }

        when (key) {
            is Key.Special -> when (key.nav) {
                Nav.TAB -> switchTab(1)
                Nav.BTAB -> switchTab(-1)
                Nav.UP -> move(-1)
                Nav.DOWN -> move(1)
                Nav.PGUP -> if (tab == Tab.CALLS || tab == Tab.LOGS) scroll -= 10 else move(-5)
                Nav.PGDN -> if (tab == Tab.CALLS || tab == Tab.LOGS) scroll += 10 else move(5)
                Nav.LEFT -> if (tab == Tab.CALLS || tab == Tab.LOGS) scroll -= 10
                Nav.RIGHT -> if (tab == Tab.CALLS || tab == Tab.LOGS) scroll += 10
                Nav.ENTER -> activate()
                Nav.ESC -> if (tab == Tab.CALLS || tab == Tab.LOGS) scroll = 0
                else -> Unit
            }
            is Key.Ctrl -> if (key.c == 'c') return false
            is Key.Ch -> return handleChar(key.c)
        }
        return true
    }

    private fun handleChar(c: Char): Boolean {
        when (c) {
            'q', 'Q' -> return false
            '?' -> help = !help
            in '1'..'6' -> {
                tab = Tab.entries[c.digitToInt() - 1]
                row = 0
                scroll = 0
            }
            's' -> {
                if (hub.running) {
                    hub.stopBridge()
                    toast("服务已停止")
                } else {
                    hub.startBridge()
                    toast(if (hub.running) "服务已启动" else "启动失败，端口可能被占用")
                }
            }
            'R' -> {
                hub.restartBridge()
                toast("服务已重启")
            }
            'r' -> {
                hub.refreshModels()
                hub.refreshBalance()
                toast("正在刷新模型与余额")
            }
            'l' -> startLogin(Wire.Region.CN)
            'L' -> startLogin(Wire.Region.GLOBAL)
            'c' -> {
                hub.checkin(all = false) { items ->
                    toast(items.firstOrNull()?.message ?: "签到完成")
                }
            }
            'o' -> {
                val file = hub.exportIssuer()
                toast(if (file == null) "还没有证书，先开启 HTTPS 并启动一次" else "CA 已导出：${file.absolutePath}")
            }
            'x' -> if (tab == Tab.CALLS) {
                confirm = Confirm("清空全部调用记录？") {
                    hub.clearCalls()
                    refreshCalls(force = true)
                    toast("调用记录已清空")
                }
            }
            ' ' -> {
                if (tab == Tab.BRIDGE || tab == Tab.SETTINGS) {
                    val fields = if (tab == Tab.BRIDGE) bridgeFields() else settingsFields()
                    fields.getOrNull(row)?.onToggle?.invoke()
                }
            }
            'd', 'D' -> if (tab == Tab.ACCOUNTS) deleteSelectedAccount()
            else -> Unit
        }
        return true
    }

    private fun startLogin(region: Wire.Region) {
        if (hub.loginBusy) {
            toast("登录已在进行中")
            return
        }
        val desktop = System.getenv("DISPLAY") != null || System.getenv("WAYLAND_DISPLAY") != null
        hub.login(region, openBrowser = desktop)
        toast("正在获取${hub.regionLabel(region)}登录链接")
    }

    private fun switchTab(delta: Int) {
        val entries = Tab.entries
        tab = entries[(tab.ordinal + delta + entries.size) % entries.size]
        row = 0
        scroll = 0
    }

    private fun move(delta: Int) {
        when (tab) {
            Tab.ACCOUNTS -> row = (row + delta).coerceIn(0, (accountRows().size - 1).coerceAtLeast(0))
            Tab.BRIDGE -> row = (row + delta).coerceIn(0, bridgeFields().size - 1)
            Tab.SETTINGS -> row = (row + delta).coerceIn(0, settingsFields().size - 1)
            Tab.CALLS -> scroll = (scroll + delta).coerceAtLeast(0)
            Tab.LOGS -> scroll = (scroll + delta).coerceAtLeast(0)
            Tab.OVERVIEW -> Unit
        }
    }

    private fun activate() {
        when (tab) {
            Tab.ACCOUNTS -> {
                val rows = accountRows()
                when (val item = rows.getOrNull(row)) {
                    is SavedAccountRow.Header -> hub.switchRegion(item.region)
                    is SavedAccountRow.Account -> {
                        hub.switchRegion(item.region)
                        hub.switchAccount(item.account.id)
                        toast("已切换到 ${item.account.label}")
                    }
                    else -> Unit
                }
            }
            Tab.BRIDGE -> activateField(bridgeFields())
            Tab.SETTINGS -> activateField(settingsFields())
            Tab.CALLS, Tab.LOGS, Tab.OVERVIEW -> Unit
        }
    }

    private fun activateField(fields: List<Field>) {
        val field = fields.getOrNull(row) ?: return
        when {
            field.onAction != null -> field.onAction.invoke()
            field.onToggle != null -> field.onToggle.invoke()
            field.onText != null -> {
                val current = field.value()
                edit = Edit(
                    label = field.label,
                    buffer = StringBuilder(current),
                    x = 2 + 13,
                    y = 2 + 1 + (row - scroll),
                    numeric = field.numeric,
                    commit = field.onText,
                )
                screen.cursorVisible = true
            }
            else -> Unit
        }
    }

    private fun handleEdit(current: Edit, key: Key) {
        when (key) {
            is Key.Special -> when (key.nav) {
                Nav.ENTER -> {
                    edit = null
                    screen.cursorVisible = false
                    current.commit(current.buffer.toString())
                    toast("${current.label} 已保存")
                }
                Nav.ESC -> {
                    edit = null
                    screen.cursorVisible = false
                }
                Nav.BACKSPACE -> if (current.buffer.isNotEmpty()) {
                    current.buffer.deleteCharAt(current.buffer.length - 1)
                }
                else -> Unit
            }
            is Key.Ch -> {
                val c = key.c
                if (current.numeric && !c.isDigit()) return
                if (c.isISOControl()) return
                current.buffer.append(c)
            }
            is Key.Ctrl -> Unit
        }
    }

    private fun deleteSelectedAccount() {
        val rows = accountRows()
        val item = rows.getOrNull(row) as? SavedAccountRow.Account ?: return
        confirm = Confirm("删除账号 ${item.account.label}？") {
            hub.deleteAccount(item.account.id)
            toast("已删除 ${item.account.label}")
        }
    }

    // ------------------------------------------------------------------ //
    // Small types
    // ------------------------------------------------------------------ //

    /**
     * The longest slice of [text] from [start] that fits in [width] columns.
     *
     * Returns the slice and where the next one begins. Used for the sign-in
     * URL, which is one unbreakable token: truncating it would hide the part
     * that makes it work, so it is wrapped instead.
     */
    private fun takeColumns(text: String, start: Int, width: Int): Pair<String, Int> {
        var used = 0
        var index = start
        while (index < text.length) {
            val code = text.codePointAt(index)
            val cell = Screen.charWidth(code)
            if (used + cell > width) break
            used += cell
            index += Character.charCount(code)
        }
        // Always make progress, even when one glyph is wider than the line.
        if (index == start && start < text.length) {
            index = start + Character.charCount(text.codePointAt(start))
        }
        return text.substring(start, index) to index
    }

    private class Edit(
        val label: String,
        val buffer: StringBuilder,
        val x: Int,
        val y: Int,
        val numeric: Boolean,
        val commit: (String) -> Unit,
    )

    private class Confirm(val text: String, val action: () -> Unit)

    private sealed class SavedAccountRow {
        data class Header(val region: Wire.Region, val active: Boolean) : SavedAccountRow()
        data object Empty : SavedAccountRow()
        data class Account(
            val region: Wire.Region,
            val account: com.wbhub.linux.proto.SavedAccount,
        ) : SavedAccountRow()
    }
}
