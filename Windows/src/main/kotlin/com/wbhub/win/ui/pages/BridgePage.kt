package com.wbhub.win.ui.pages

import com.wbhub.win.App
import com.wbhub.win.bridge.BridgeStatus
import com.wbhub.win.proto.HubModel
import com.wbhub.win.ui.Card
import com.wbhub.win.ui.Chip
import com.wbhub.win.ui.FieldBox
import com.wbhub.win.ui.FlatButton
import com.wbhub.win.ui.KeyValueRow
import com.wbhub.win.ui.LinkButton
import com.wbhub.win.ui.Page
import com.wbhub.win.ui.SettingRow
import com.wbhub.win.ui.TextLine
import com.wbhub.win.ui.Toggle
import com.wbhub.win.ui.Ui
import com.wbhub.win.ui.copyToClipboard
import com.wbhub.win.ui.hint
import com.wbhub.win.ui.label
import com.wbhub.win.ui.rule
import com.wbhub.win.ui.scroll
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * The endpoint page: whether it is running, where it is, and what it serves.
 *
 * Everything a client needs is on one screen — the base URL, the key, and the
 * model names — because the whole point of the program is to be configured once
 * and then forgotten.
 */
class BridgePage(app: App) : Page(app, "API 平台", "本机转发端点：把 WorkBuddy 账号接到任意 OpenAI 兼容客户端") {

    private val stateChip = Chip("已停止", Ui.textMuted, Ui.cardMuted)
    private val endpointRow = KeyValueRow("Base URL", "", copyable = true)
    private val keyRow = KeyValueRow("API Key", "", copyable = true)
    private val modelsHost = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
    }
    private val modelsCount = label("", Ui.small(), Ui.textMuted)

    /**
     * The model list scrolls inside the card rather than growing the page.
     *
     * A catalogue of forty rows would otherwise push the settings and the client
     * example off the bottom of the window, which are the two things a reader
     * comes here to copy.
     */
    private val modelsScroll = scroll(modelsHost, 220)
    private val portField: FieldBox = FieldBox(app.settings.port.toString()) { value ->
        val port = value.trim().toIntOrNull()
        if (port == null || port !in 1024..65535) {
            portField.text = app.settings.port.toString()
            return@FieldBox
        }
        if (port == app.settings.port) return@FieldBox
        app.settings.port = port
        if (app.running) app.restartBridge()
    }
    private val keyField: FieldBox = FieldBox(app.settings.apiKey) { value ->
        val trimmed = value.trim()
        if (trimmed.isEmpty() || trimmed == app.settings.apiKey) {
            keyField.text = app.settings.apiKey
            return@FieldBox
        }
        app.settings.apiKey = trimmed
        if (app.running) app.restartBridge()
    }
    private val lanKeyField: FieldBox = FieldBox(app.settings.lanKey) { value ->
        app.settings.lanKey = value.trim().ifBlank { "wb-lan" }
    }
    private val lanAddresses = label("", Ui.small(), Ui.textMuted)
    private val startButton = FlatButton("启动服务") { app.startBridge() }
    private val stopButton = FlatButton("停止服务", FlatButton.Kind.GHOST) { app.stopBridge() }

    init {
        add(header(), BorderLayout.NORTH)
        val content = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = BorderFactory.createEmptyBorder(0, 0, 24, 4)
        }
        content.add(statusCard())
        content.add(Box.createVerticalStrut(14))
        content.add(modelsCard())
        content.add(Box.createVerticalStrut(14))
        content.add(settingsCard())
        content.add(Box.createVerticalStrut(14))
        content.add(clientCard())
        content.add(Box.createVerticalGlue())
        add(body(content), BorderLayout.CENTER)
    }

    // ------------------------------------------------------------------ //
    // Cards
    // ------------------------------------------------------------------ //

    private fun statusCard(): Card {
        val card = Card("端点状态", "只监听本机回环地址，每个请求都要带共享密钥")
        val top = JPanel(FlowLayout(FlowLayout.LEFT, 10, 0)).apply {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
            add(stateChip)
            add(startButton)
            add(stopButton)
        }
        card.row(top)
        card.row(Box.createVerticalStrut(14))
        card.row(endpointRow)
        card.row(Box.createVerticalStrut(8))
        card.row(keyRow)
        card.row(Box.createVerticalStrut(8))
        card.row(lanAddresses)
        return card
    }

    private fun modelsCard(): Card {
        val card = Card("模型", "客户端里填这些 id；点一行即可复制")
        val head = JPanel(BorderLayout()).apply {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
            add(modelsCount, BorderLayout.WEST)
            add(
                FlatButton("刷新", FlatButton.Kind.QUIET) { app.refreshModels() },
                BorderLayout.EAST,
            )
            maximumSize = Dimension(Int.MAX_VALUE, 26)
        }
        card.row(head)
        card.row(Box.createVerticalStrut(8))
        card.row(modelsScroll)
        return card
    }

    private fun settingsCard(): Card {
        val card = Card("接入设置", "改动会立即生效；正在运行时将重启监听")
        card.row(SettingRow("端口", "1024–65535，客户端配置需要同步修改", portField))
        card.row(rule())
        card.row(SettingRow("本机密钥", "本机客户端使用；改了要同步改客户端", keyField))
        card.row(rule())
        card.row(
            SettingRow(
                "局域网访问",
                "开启后同一网络下的设备也能连；用单独的密钥",
                Toggle(app.settings.lanEnabled) { value ->
                    app.settings.lanEnabled = value
                    if (app.running) app.restartBridge()
                    refresh()
                },
            ),
        )
        card.row(rule())
        card.row(SettingRow("局域网密钥", "仅在上面的开关打开时生效", lanKeyField))
        card.row(rule())
        card.row(
            SettingRow(
                "HTTPS",
                "在端口 +1 上再开一个 TLS 监听，供只接受 https 的客户端",
                Toggle(app.settings.httpsEnabled) { value ->
                    app.settings.httpsEnabled = value
                    if (app.running) app.restartBridge()
                    refresh()
                },
            ),
        )
        card.row(rule())
        card.row(
            SettingRow(
                "非流式聚合",
                "客户端要单次响应时在此汇总；会让首字节等到生成结束",
                Toggle(app.settings.aggregateNonStream) { value ->
                    app.settings.aggregateNonStream = value
                    if (app.running) app.restartBridge()
                },
            ),
        )
        card.row(rule())
        card.row(
            SettingRow(
                "Anthropic Messages",
                "额外提供 /v1/messages 方言",
                Toggle(app.settings.formatAnthropic) { value ->
                    app.settings.formatAnthropic = value
                    if (app.running) app.restartBridge()
                },
            ),
        )
        card.row(rule())
        card.row(
            SettingRow(
                "OpenAI Responses",
                "额外提供 /v1/responses 方言",
                Toggle(app.settings.formatResponses) { value ->
                    app.settings.formatResponses = value
                    if (app.running) app.restartBridge()
                },
            ),
        )
        card.row(rule())
        card.row(
            SettingRow(
                "改写客户端身份提示",
                "上游会拒绝部分客户端开头的自述，改写后才能真正用起来",
                Toggle(app.settings.disguiseIdentity) { value ->
                    app.settings.disguiseIdentity = value
                    if (app.running) app.restartBridge()
                },
            ),
        )
        card.row(
            SettingRow(
                "记录被拦截的请求",
                "上游拒绝时把该次请求存到数据目录，只保留最近一次，用来查原因",
                Toggle(app.settings.captureBlocked) { value ->
                    app.settings.captureBlocked = value
                },
            ),
        )
        return card
    }

    private fun clientCard(): Card {
        val card = Card("客户端配置示例", "把这一段填进任何支持 OpenAI 协议的客户端")
        val sample = """
            {
              "baseUrl": "http://127.0.0.1:${app.settings.port}/v1",
              "api": "openai-completions",
              "apiKey": "${app.settings.apiKey}",
              "models": [ { "id": "hy3" } ]
            }
        """.trimIndent()
        val area = javax.swing.JTextArea(sample).apply {
            font = Ui.mono(12)
            foreground = Ui.text
            background = Ui.cardMuted
            isEditable = false
            isOpaque = false
            border = BorderFactory.createEmptyBorder(12, 14, 12, 14)
            alignmentX = Component.LEFT_ALIGNMENT
            maximumSize = Dimension(Int.MAX_VALUE, 132)
        }
        val holder = object : JPanel(BorderLayout()) {
            init {
                isOpaque = false
                alignmentX = Component.LEFT_ALIGNMENT
                add(area, BorderLayout.CENTER)
            }

            override fun paintComponent(g: java.awt.Graphics) {
                Ui.fillRoundWithBorder(g, 0, 0, width, height, 8, Ui.cardMuted, Ui.border)
                super.paintComponent(g)
            }
        }
        holder.maximumSize = Dimension(Int.MAX_VALUE, 132)
        card.row(holder)
        card.row(Box.createVerticalStrut(10))
        card.row(
            JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
                isOpaque = false
                alignmentX = Component.LEFT_ALIGNMENT
                add(FlatButton("复制配置", FlatButton.Kind.GHOST) { copyToClipboard(sample) })
                add(
                    FlatButton("导出 CA 证书", FlatButton.Kind.GHOST) {
                        val file = app.exportIssuer()
                        if (file == null) {
                            app.notify?.invoke("没有证书", "先开启 HTTPS 并启动一次服务")
                        } else {
                            copyToClipboard(file.absolutePath)
                            app.notify?.invoke("证书已导出", file.absolutePath)
                        }
                    },
                )
            },
        )
        card.row(hint("HTTPS 监听使用自签 CA；客户端需要信任导出的 wb-tls-ca.cer。"))
        return card
    }

    // ------------------------------------------------------------------ //
    // State
    // ------------------------------------------------------------------ //

    override fun refresh() {
        val running = app.running
        stateChip.text = if (running) "运行中" else "已停止"
        stateChip.color = if (running) Ui.success else Ui.textMuted
        stateChip.revalidate()

        val urls = app.baseUrls()
        endpointRow.setValue(urls.firstOrNull() ?: "http://127.0.0.1:${app.settings.port}/v1")
        keyRow.setValue(app.settings.apiKey)

        val lan = if (app.settings.lanEnabled) {
            val addresses = com.wbhub.win.LanAddresses.current()
            if (addresses.isEmpty()) "局域网：未找到可用地址" else "局域网：${addresses.joinToString("  ")}"
        } else {
            "局域网：未开启"
        }
        lanAddresses.text = lan

        startButton.isVisible = !running
        stopButton.isVisible = running
        if (!portField.hasFocus()) portField.text = app.settings.port.toString()
        if (!keyField.hasFocus()) keyField.text = app.settings.apiKey

        renderModels()
        revalidate()
        repaint()
    }

    private fun renderModels() {
        modelsHost.removeAll()
        val models = app.models
        modelsCount.text = when {
            models.isEmpty() -> "还没有取到模型列表"
            else -> "${models.size} 个可用模型"
        }
        if (models.isEmpty()) {
            modelsHost.add(hint(if (app.credential() == null) "先登录账号，模型列表随账号而来" else "点刷新重新拉取"))
        } else {
            models.take(40).forEachIndexed { index, model ->
                if (index > 0) modelsHost.add(rule())
                modelsHost.add(modelRow(model))
            }
        }
        val rows = if (models.isEmpty()) 1 else minOf(models.size, 40)
        val height = minOf(rows * 40 + 8, 240)
        modelsScroll.preferredSize = Dimension(0, height)
        modelsScroll.maximumSize = Dimension(Int.MAX_VALUE, height)
        modelsScroll.revalidate()
        modelsHost.revalidate()
        modelsHost.repaint()
    }

    private fun modelRow(model: HubModel): JPanel = object : JPanel(BorderLayout()) {
        init {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
            border = BorderFactory.createEmptyBorder(6, 0, 6, 0)
            maximumSize = Dimension(Int.MAX_VALUE, 40)

            val left = JPanel().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                isOpaque = false
                add(TextLine(model.id, Ui.mono(12, true), Ui.text))
                val meta = buildString {
                    if (model.name.isNotBlank() && model.name != model.id) append(model.name)
                    if (model.contextWindow > 0) {
                        if (isNotEmpty()) append("  ·  ")
                        append("上下文 ${model.contextWindow / 1000}K")
                    }
                    if (model.rate.isNotBlank()) {
                        if (isNotEmpty()) append("  ·  ")
                        append(model.rate)
                    }
                }
                if (meta.isNotEmpty()) {
                    add(Box.createVerticalStrut(2))
                    add(TextLine(meta, Ui.small(), Ui.textMuted))
                }
            }
            add(left, BorderLayout.WEST)
            add(LinkButton("复制") { copyToClipboard(model.id) }, BorderLayout.EAST)
        }
    }

}
