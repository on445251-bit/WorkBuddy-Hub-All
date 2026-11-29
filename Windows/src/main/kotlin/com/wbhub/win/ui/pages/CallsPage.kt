package com.wbhub.win.ui.pages

import com.wbhub.win.App
import com.wbhub.win.bridge.CallRecord
import com.wbhub.win.bridge.CallTotals
import com.wbhub.win.ui.Card
import com.wbhub.win.ui.FieldBox
import com.wbhub.win.ui.FlatButton
import com.wbhub.win.ui.Page
import com.wbhub.win.ui.SettingRow
import com.wbhub.win.ui.Ui
import com.wbhub.win.ui.hint
import com.wbhub.win.ui.label
import com.wbhub.win.ui.rule
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Rectangle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.Scrollable

/**
 * The call history: what the endpoint has served, and what it cost.
 *
 * The totals are per account because accounts are separate pools of credit: a
 * combined figure answers neither "how much has this one used" nor "which one is
 * nearly spent", which are the two questions worth asking here.
 */
class CallsPage(app: App) : Page(app, "调用记录", "每次调用的模型、Tokens 与积分消耗，来自上游自己的用量回执") {

    private val tiles = JPanel(FlowLayout(FlowLayout.LEFT, 12, 0)).apply {
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
    }
    private val accountsHost = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
    }
    private val list = RecordList()
    private val summary = label("", Ui.small(), Ui.textMuted)
    private val limitField: FieldBox = FieldBox(app.settings.callLogLimit.toString()) { value ->
        val parsed = value.trim().toIntOrNull()
        if (parsed == null || parsed < 100 || parsed > 100_000) {
            limitField.text = app.settings.callLogLimit.toString()
            return@FieldBox
        }
        app.settings.callLogLimit = parsed
        app.trimCalls()
        refresh()
    }

    init {
        add(header(), BorderLayout.NORTH)
        val content = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = BorderFactory.createEmptyBorder(0, 0, 24, 4)
        }
        content.add(statsCard())
        content.add(Box.createVerticalStrut(14))
        content.add(recordsCard())
        content.add(Box.createVerticalStrut(14))
        content.add(settingsCard())
        content.add(Box.createVerticalGlue())
        add(body(content), BorderLayout.CENTER)
    }

    private fun statsCard(): Card {
        val card = Card("累计统计", "与下方列表的条数上限无关，清空列表不会清掉这里")
        card.row(tiles)
        card.row(Box.createVerticalStrut(12))
        card.row(rule())
        card.row(Box.createVerticalStrut(10))
        card.row(accountsHost)
        return card
    }

    private fun recordsCard(): Card {
        val card = Card("最近调用")
        val head = JPanel(BorderLayout()).apply {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
            add(summary, BorderLayout.WEST)
            add(
                JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0)).apply {
                    isOpaque = false
                    add(FlatButton("清空记录", FlatButton.Kind.GHOST) { app.clearCalls(); refresh() })
                    add(FlatButton("清空统计", FlatButton.Kind.GHOST) { app.clearTotals(); refresh() })
                },
                BorderLayout.EAST,
            )
            maximumSize = Dimension(Int.MAX_VALUE, 30)
        }
        card.row(head)
        card.row(Box.createVerticalStrut(8))
        card.row(list.header())
        card.row(list)
        return card
    }

    private fun settingsCard(): Card {
        val card = Card("记录设置")
        card.row(
            SettingRow(
                "保留条数",
                "100–100000；调小后立即裁剪",
                limitField,
            ),
        )
        card.row(hint("记录只写在本机，内容是一个时间戳、模型名和几个计数。"))
        return card
    }

    override fun refresh() {
        val totals = app.totals()
        tiles.removeAll()
        tiles.add(tile("调用", totals.total.calls.toString()))
        tiles.add(tile("失败", totals.total.failures.toString()))
        tiles.add(tile("Tokens", formatCount(totals.total.totalTokens)))
        tiles.add(tile("积分", formatCredits(totals.total.credits)))

        accountsHost.removeAll()
        val accounts = app.accounts(app.activeRegion())
        val labelOf = accounts.associate { it.id to it.label }
        val byAccount = totals.byAccount.filterValues {
            it.calls > 0 || it.failures > 0 || it.totalTokens > 0
        }
        if (byAccount.isEmpty()) {
            accountsHost.add(hint("还没有调用"))
        } else {
            byAccount.forEach { (id, figures) ->
                val name = labelOf[id] ?: if (id.isBlank()) "未标记账号" else id
                accountsHost.add(accountLine(name, figures))
            }
        }

        val records = app.loadCalls()
        list.setRecords(records)
        summary.text = if (records.isEmpty()) {
            "还没有记录"
        } else {
            "${records.size} 条 · ${formatBytes(app.logBytes())}"
        }
        if (!limitField.hasFocus()) limitField.text = app.settings.callLogLimit.toString()
        revalidate()
        repaint()
    }

    private fun tile(name: String, value: String): JPanel = object : JPanel() {
        init {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = BorderFactory.createEmptyBorder(10, 14, 10, 18)
            preferredSize = Dimension(130, 62)
            add(label(name, Ui.small(), Ui.textMuted))
            add(Box.createVerticalStrut(4))
            add(label(value, Ui.font(17, true), Ui.text))
        }

        override fun paintComponent(g: Graphics) {
            Ui.fillRoundWithBorder(g, 0, 0, width, height, 10, Ui.cardMuted, Ui.border)
            super.paintComponent(g)
        }
    }

    private fun accountLine(name: String, figures: CallTotals): JPanel = JPanel(BorderLayout()).apply {
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
        border = BorderFactory.createEmptyBorder(5, 0, 5, 0)
        maximumSize = Dimension(Int.MAX_VALUE, 28)
        add(label(name, Ui.body(), Ui.text), BorderLayout.WEST)
        val detail = "${figures.calls} 次 · ${formatCount(figures.totalTokens)} tokens · ${formatCredits(figures.credits)} 积分"
        add(label(detail, Ui.small(), Ui.textMuted), BorderLayout.EAST)
    }

    private fun formatCount(value: Long): String = when {
        value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
        value >= 1_000 -> String.format(Locale.US, "%.1fK", value / 1_000.0)
        else -> value.toString()
    }

    private fun formatCredits(value: Double): String =
        if (value <= 0) "0" else String.format(Locale.US, "%.2f", value)

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

/**
 * The record table, painted rather than composed of components.
 *
 * A few hundred rows of labels would make the page slow to open and slow to
 * scroll; one painted surface with a fixed row height does neither, and the
 * column widths are the only layout decision it needs.
 */
private class RecordList : JPanel(), Scrollable {

    private var records: List<CallRecord> = emptyList()
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())

    private val colTime = 96
    private val colStatus = 46
    private val colTokens = 96
    private val colCredits = 62
    private val colSource = 66

    init {
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
        border = BorderFactory.createEmptyBorder(0, 0, 0, 0)
    }

    fun header(): JComponent = object : JPanel() {
        init {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
            preferredSize = Dimension(0, 22)
            maximumSize = Dimension(Int.MAX_VALUE, 22)
        }

        override fun paintComponent(g: Graphics) {
            val g2 = Ui.prepare(g)
            g2.font = Ui.small()
            g2.color = Ui.textFaint
            var x = 4
            listOf("时间", "模型", "状态", "Tokens", "积分", "来源").forEachIndexed { index, text ->
                g2.drawString(text, x, 15)
                x += when (index) {
                    0 -> colTime
                    1 -> modelWidth(g2)
                    2 -> colStatus
                    3 -> colTokens
                    4 -> colCredits
                    else -> 0
                }
            }
            g2.dispose()
        }
    }

    fun setRecords(value: List<CallRecord>) {
        // Newest first: the last thing that happened is what a reader wants.
        records = value.asReversed()
        revalidate()
        repaint()
    }

    private fun modelWidth(g: java.awt.Graphics2D): Int = 160

    override fun paintComponent(g: Graphics) {
        val g2 = Ui.prepare(g)
        g2.font = Ui.body()
        val rowHeight = ROW
        val visible = g2.clipBounds
        val first = (visible.y / rowHeight).coerceAtLeast(0)
        val last = ((visible.y + visible.height) / rowHeight + 1).coerceAtMost(records.size)
        for (index in first until last) {
            val record = records[index]
            val y = index * rowHeight
            if (index % 2 == 1) {
                g2.color = Ui.cardMuted
                g2.fillRect(0, y, width, rowHeight)
            }
            val baseline = y + rowHeight / 2 + g2.fontMetrics.ascent / 2 - 1
            var x = 4
            g2.font = Ui.small()
            g2.color = Ui.textMuted
            g2.drawString(stamp.format(Date(record.timestamp)), x, baseline)
            x += colTime

            g2.font = Ui.mono(12)
            g2.color = Ui.text
            val modelText = Ui.ellipsize(g2, record.model.ifBlank { "—" }, g2.font, modelWidth(g2) - 10)
            g2.drawString(modelText, x, baseline)
            x += modelWidth(g2)

            g2.font = Ui.small()
            g2.color = if (record.outcome == CallRecord.Outcome.OK) Ui.success else Ui.danger
            g2.drawString(if (record.outcome == CallRecord.Outcome.OK) "成功" else "失败", x, baseline)
            x += colStatus

            g2.font = Ui.mono(11)
            g2.color = Ui.textMuted
            val tokens = if (record.totalTokens > 0) "${record.promptTokens}/${record.completionTokens}" else "—"
            g2.drawString(tokens, x, baseline)
            x += colTokens

            // A single short call costs far less than one credit, so rounding to
            // two decimals would print a flat zero and read as free. Three
            // decimals, and an explicit "below that" for the rest, keeps the
            // column honest about a cost that is real but tiny. A failed call
            // spent nothing, so it says so rather than repeating its model's
            // rate.
            val credits = when {
                record.outcome != CallRecord.Outcome.OK -> "—"
                record.credits > 0 -> String.format(Locale.US, "%.3f", record.credits)
                record.multiplier > 0 -> "<0.001"
                else -> "—"
            }
            g2.drawString(credits, x, baseline)
            x += colCredits

            g2.font = Ui.small()
            g2.color = Ui.textMuted
            g2.drawString(if (record.isRemote) record.sourceIp.ifBlank { "远程" } else record.source.label, x, baseline)
        }
        g2.dispose()
    }

    override fun getPreferredSize(): Dimension = Dimension(0, maxOf(records.size, 1) * ROW)

    override fun getPreferredScrollableViewportSize(): Dimension = Dimension(0, 300)

    override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int = ROW

    override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int =
        (visibleRect.height / ROW) * ROW

    override fun getScrollableTracksViewportWidth(): Boolean = true

    override fun getScrollableTracksViewportHeight(): Boolean = false

    companion object {
        const val ROW = 30
    }
}
