package com.wbhub.win.ui.pages

import com.wbhub.win.App
import com.wbhub.win.Log
import com.wbhub.win.ui.Card
import com.wbhub.win.ui.FlatButton
import com.wbhub.win.ui.Page
import com.wbhub.win.ui.Ui
import com.wbhub.win.ui.hint
import com.wbhub.win.ui.label
import com.wbhub.win.ui.onEdt
import com.wbhub.win.ui.scroll
import org.json.JSONObject
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComboBox
import javax.swing.JPanel
import javax.swing.JTextArea

/**
 * A console that calls the local endpoint the way a client would.
 *
 * The Android build had a full agent page with file tools; here the useful part
 * is narrower — proving that the endpoint answers, that the credential resolves,
 * and that the stream arrives — because everything else a user does with this
 * program happens in some other client.
 */
class ChatPage(app: App) : Page(app, "测试", "直接调用本机端点，确认整条链路是通的") {

    private val modelPicker = JComboBox<String>().apply {
        font = Ui.mono(12)
        background = Ui.card
        foreground = Ui.text
        isEditable = false
        isOpaque = false
        border = Ui.fieldBorder()
        maximumSize = Dimension(280, 32)
        preferredSize = Dimension(280, 32)
        alignmentX = Component.LEFT_ALIGNMENT
    }
    private val input = JTextArea(3, 40).apply {
        font = Ui.body()
        foreground = Ui.text
        background = Ui.cardMuted
        caretColor = Ui.accent
        lineWrap = true
        wrapStyleWord = true
        border = BorderFactory.createEmptyBorder(10, 12, 10, 12)
        text = "用一句话介绍你自己。"
    }
    private val output = JTextArea().apply {
        font = Ui.mono(12)
        foreground = Ui.text
        background = Ui.cardMuted
        isEditable = false
        lineWrap = true
        wrapStyleWord = true
        border = BorderFactory.createEmptyBorder(12, 14, 12, 14)
    }
    private val sendButton = FlatButton("发送") { send() }
    private val statusLine = label("", Ui.small(), Ui.textMuted)
    private var streaming = false
    private var ticker: String = ""

    init {
        add(header(), BorderLayout.NORTH)
        val content = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = BorderFactory.createEmptyBorder(0, 0, 24, 4)
        }
        content.add(promptCard())
        content.add(Box.createVerticalStrut(14))
        content.add(outputCard())
        content.add(Box.createVerticalGlue())
        add(body(content), BorderLayout.CENTER)
    }

    private fun promptCard(): Card {
        val card = Card("提问", "请求发往 http://127.0.0.1:${app.settings.port}/v1/chat/completions")
        card.row(modelPicker)
        card.row(Box.createVerticalStrut(8))
        card.row(
            object : JPanel(BorderLayout()) {
                init {
                    isOpaque = false
                    alignmentX = Component.LEFT_ALIGNMENT
                    add(input, BorderLayout.CENTER)
                    maximumSize = Dimension(Int.MAX_VALUE, 92)
                }

                override fun paintComponent(g: java.awt.Graphics) {
                    Ui.fillRoundWithBorder(g, 0, 0, width, height, 8, Ui.cardMuted, Ui.border)
                    super.paintComponent(g)
                }
            },
        )
        card.row(Box.createVerticalStrut(10))
        card.row(
            JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
                isOpaque = false
                alignmentX = Component.LEFT_ALIGNMENT
                add(sendButton)
                add(FlatButton("清空输出", FlatButton.Kind.GHOST) { output.text = ""; statusLine.text = "" })
                add(statusLine)
            },
        )
        card.row(hint("流式输出会逐块显示；如果这里能收到内容，客户端也能。"))
        return card
    }

    private fun outputCard(): Card {
        val card = Card("输出")
        card.row(
            object : JPanel(BorderLayout()) {
                init {
                    isOpaque = false
                    alignmentX = Component.LEFT_ALIGNMENT
                    preferredSize = Dimension(0, 300)
                    maximumSize = Dimension(Int.MAX_VALUE, 320)
                    add(scroll(output), BorderLayout.CENTER)
                }

                override fun paintComponent(g: java.awt.Graphics) {
                    Ui.fillRoundWithBorder(g, 0, 0, width, height, 8, Ui.cardMuted, Ui.border)
                    super.paintComponent(g)
                }
            },
        )
        return card
    }

    override fun refresh() {
        val ids = app.models.map { it.id }
        val current = modelPicker.selectedItem as? String
        if (modelPicker.itemCount != ids.size || ids.getOrNull(0) != modelPicker.getItemAt(0)) {
            modelPicker.removeAllItems()
            ids.forEach { modelPicker.addItem(it) }
            if (current != null && ids.contains(current)) modelPicker.selectedItem = current
        }
        sendButton.isEnabled = !streaming && !app.models.isEmpty()
        if (app.models.isEmpty()) {
            statusLine.text = "还没有模型，先登录并刷新模型列表"
        } else if (!streaming && statusLine.text.startsWith("还没有模型")) {
            statusLine.text = ""
        }
    }

    /** Called once a second by the window so a long stream still shows progress. */
    fun tick() {
        if (streaming) statusLine.text = ticker
    }

    private fun send() {
        val model = modelPicker.selectedItem as? String ?: return
        val prompt = input.text.trim()
        if (prompt.isEmpty()) return
        if (!app.running) {
            statusLine.text = "服务未启动"
            return
        }
        streaming = true
        sendButton.isEnabled = false
        output.text = ""
        statusLine.text = "请求中…"
        ticker = "请求中…"

        Thread({
            val started = System.currentTimeMillis()
            val body = JSONObject().apply {
                put("model", model)
                put("stream", true)
                put(
                    "messages",
                    org.json.JSONArray().put(
                        JSONObject().put("role", "user").put("content", prompt),
                    ),
                )
            }.toString()
            val url = URL("http://127.0.0.1:${if (app.running) app.boundPort else app.settings.port}/v1/chat/completions")
            var connection: HttpURLConnection? = null
            try {
                connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10_000
                    readTimeout = 180_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer ${app.settings.apiKey}")
                }
                connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
                val code = connection.responseCode
                if (code !in 200..299) {
                    val text = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    onEdt {
                        output.text = "HTTP $code\n$text"
                        statusLine.text = "失败"
                    }
                    return@Thread
                }
                val reader = BufferedReader(InputStreamReader(connection.inputStream, StandardCharsets.UTF_8))
                val answer = StringBuilder()
                var chars = 0
                reader.use { stream ->
                    var line = stream.readLine()
                    while (line != null) {
                        if (line.startsWith("data:")) {
                            val payload = line.removePrefix("data:").trim()
                            if (payload.isNotEmpty() && payload != "[DONE]") {
                                val chunk = runCatching { JSONObject(payload) }.getOrNull()
                                val delta = chunk?.optJSONArray("choices")
                                    ?.optJSONObject(0)
                                    ?.optJSONObject("delta")
                                val piece = delta?.optString("content").orEmpty()
                                if (piece.isNotEmpty()) {
                                    answer.append(piece)
                                    chars += piece.length
                                    val snapshot = answer.toString()
                                    val count = chars
                                    onEdt {
                                        output.text = snapshot
                                        output.caretPosition = output.document.length
                                        ticker = "接收中… $count 字"
                                    }
                                }
                            }
                        }
                        line = stream.readLine()
                    }
                }
                val elapsed = System.currentTimeMillis() - started
                onEdt {
                    if (answer.isEmpty()) output.text = "（上游没有返回内容）"
                    statusLine.text = "完成 · ${answer.length} 字 · ${elapsed} ms"
                }
            } catch (error: Exception) {
                Log.e("WBHub", "test call failed", error)
                onEdt {
                    output.text = "请求失败：${error.message}"
                    statusLine.text = "失败"
                }
            } finally {
                connection?.disconnect()
                onEdt {
                    streaming = false
                    sendButton.isEnabled = true
                }
            }
        }, "wbhub-test").apply { isDaemon = true }.start()
    }
}
