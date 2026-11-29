package com.wbhub.win.ui

import com.wbhub.win.App
import com.wbhub.win.bridge.BridgeStatus
import com.wbhub.win.ui.pages.BridgePage
import com.wbhub.win.ui.pages.CallsPage
import com.wbhub.win.ui.pages.ChatPage
import com.wbhub.win.ui.pages.CredentialPage
import com.wbhub.win.ui.pages.RewardsPage
import com.wbhub.win.ui.pages.SettingsPage
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.WindowConstants

/** One screen in the window; every page is rebuilt from [App]'s state. */
abstract class Page(val app: App, val title: String, val subtitle: String) : JPanel(BorderLayout()) {

    /** The page's own scroller, so it can be scrolled back to the top when shown. */
    private var scroller: JScrollPane? = null

    init {
        isOpaque = false
        border = BorderFactory.createEmptyBorder(20, 24, 8, 24)
    }

    /** Wraps the page content in the shared scroller and remembers it. */
    protected fun body(content: JComponent): JScrollPane {
        val pane = scroll(content)
        scroller = pane
        return pane
    }

    /** Puts the page back at its top; called when it is opened. */
    fun resetScroll() {
        scroller?.viewport?.viewPosition = java.awt.Point(0, 0)
    }

    /** Re-reads the state and repaints what changed. */
    abstract fun refresh()

    /** Called when the page becomes visible, so it can start its own refresh. */
    open fun onShow() = Unit

    protected fun header(): JPanel = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
        border = BorderFactory.createEmptyBorder(0, 0, 14, 0)
        add(label(title, Ui.title(), Ui.text))
        add(Box.createVerticalStrut(4))
        add(label(subtitle, Ui.small(), Ui.textMuted))
    }
}

/**
 * The main window: a navigation rail on the left, one page at a time on the
 * right, and a status line underneath.
 *
 * There is no menu bar and no toolbar. The rail is the whole navigation because
 * there are six screens, and a menu bar would only repeat them one level up.
 */
class MainFrame(private val app: App) : JFrame("WorkBuddy Hub") {

    private val pages = linkedMapOf<NavItem, Page>()
    private val container = JPanel(BorderLayout()).apply { isOpaque = false }
    private val statusText = label("就绪", Ui.small(), Ui.textMuted)
    private val counters = label("", Ui.small(), Ui.textMuted)
    private var current: NavItem = NavItem.BRIDGE
    private val rail = Rail { item -> show(item) }

    /** Set while the window is being hidden to the tray, so closing does not exit. */
    private var exiting = false

    init {
        defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        contentPane = JPanel(BorderLayout()).apply {
            background = Ui.window
            add(rail, BorderLayout.WEST)
            add(container, BorderLayout.CENTER)
            add(statusBar(), BorderLayout.SOUTH)
        }
        // Sized against the screen rather than to a fixed pixel count: Windows
        // reports a scaled desktop, and a window taller than the space available
        // would open with its own status line cut off.
        val available = availableLogicalSize()
        val width = minOf(1060, available.width - 60).coerceAtLeast(760)
        val height = minOf(740, available.height - 70).coerceAtLeast(520)
        minimumSize = Dimension(minOf(900, width), minOf(560, height))
        setSize(width, height)
        setLocationRelativeTo(null)

        pages[NavItem.BRIDGE] = BridgePage(app)
        pages[NavItem.CREDENTIAL] = CredentialPage(app)
        pages[NavItem.CALLS] = CallsPage(app)
        pages[NavItem.REWARDS] = RewardsPage(app)
        pages[NavItem.CHAT] = ChatPage(app)
        pages[NavItem.SETTINGS] = SettingsPage(app)

        app.observe { refreshAll() }
        addWindowListener(object : WindowAdapter() {
            override fun windowClosing(e: WindowEvent) {
                if (app.settings.closeToTray && !exiting) {
                    isVisible = false
                } else {
                    exit()
                }
            }
        })

        show(NavItem.BRIDGE)

        // The counters come from the bridge's own atomics rather than from the
        // page state, so they are polled instead of being pushed on every call.
        javax.swing.Timer(1000) { tick() }.start()


    }

    /** The desktop in logical pixels, which is what setSize expects under scaling. */
    private fun availableLogicalSize(): Dimension {
        val screen = java.awt.Toolkit.getDefaultToolkit().screenSize
        val scale = graphicsConfiguration.defaultTransform.scaleX.takeIf { it > 0 } ?: 1.0
        return Dimension((screen.width / scale).toInt(), (screen.height / scale).toInt())
    }

    /** Opens one page by name; used by the tray menu and the snapshot flag. */
    fun open(item: NavItem) = show(item)

    /** Brings the window back, which is what the tray icon and a second launch do. */
    fun reveal() {
        isVisible = true
        state = NORMAL.toInt()
        toFront()
        requestFocus()
    }

    /** Leaves the program, stopping the endpoint first so the port is released. */
    fun exit() {
        if (exiting) return
        exiting = true
        com.wbhub.win.Lifecycle.exited = true
        runCatching { app.shutdown() }
        runCatching { dispose() }
        System.exit(0)
    }

    private fun statusBar(): JPanel = JPanel(BorderLayout()).apply {
        isOpaque = false
        border = BorderFactory.createEmptyBorder(0, 24, 10, 24)
        add(statusText, BorderLayout.WEST)
        add(counters, BorderLayout.EAST)
    }

    private fun show(item: NavItem) {
        current = item
        rail.select(item)
        val page = pages.getValue(item)
        container.removeAll()
        container.add(page, BorderLayout.CENTER)
        container.revalidate()
        container.repaint()
        page.onShow()
        page.refresh()
        // Opening a page should show its beginning, not wherever the previous
        // visit left the viewport or wherever focus happened to land.
        javax.swing.SwingUtilities.invokeLater { page.resetScroll() }
    }

    private fun refreshAll() {
        pages[current]?.refresh()
        rail.repaint()
    }

    private fun tick() {
        val running = app.running
        rail.setRunning(running)
        val text = app.status.ifBlank { if (running) "服务运行中 · 端口 ${app.boundPort}" else "服务未启动" }
        if (statusText.text != text) statusText.text = text
        val count = BridgeStatus.requestCount.get()
        val remote = BridgeStatus.remoteCount.get()
        val summary = if (running) "请求 $count · 远程 $remote" else ""
        if (counters.text != summary) counters.text = summary
        pages[current]?.let { page -> if (page is ChatPage) page.tick() }
    }
}

/** The navigation destinations, in the order they are shown. */
enum class NavItem(val label: String) {
    BRIDGE("API 平台"),
    CREDENTIAL("凭证"),
    CALLS("调用记录"),
    REWARDS("积分"),
    CHAT("测试"),
    SETTINGS("设置"),
}

/**
 * The dark navigation rail.
 *
 * Each entry draws its own glyph rather than loading an icon set: six small
 * shapes are cheaper than a dependency, and they inherit the rail's colours so
 * a selected row can tint its icon along with its text.
 */
private class Rail(private val onSelect: (NavItem) -> Unit) : JPanel() {

    private var selected: NavItem = NavItem.BRIDGE
    private var running = false
    private val rows = linkedMapOf<NavItem, Row>()

    init {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        background = Ui.rail
        isOpaque = true
        preferredSize = Dimension(208, 0)
        border = BorderFactory.createEmptyBorder(20, 12, 16, 12)

        add(Box.createVerticalStrut(BRAND_HEIGHT))
        add(Box.createVerticalStrut(14))
        NavItem.entries.forEach { item ->
            val row = Row(item) { onSelect(item) }
            rows[item] = row
            add(row)
            add(Box.createVerticalStrut(2))
        }
        add(Box.createVerticalGlue())
        add(footer())
    }

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val g2 = Ui.prepare(g)
        g2.font = Ui.font(15, true)
        g2.color = Color.WHITE
        g2.drawString("WorkBuddy Hub", 20, 34)
        g2.font = Ui.small()
        g2.color = Ui.onRailMuted
        g2.drawString("本机 OpenAI 兼容端点", 20, 52)
        g2.dispose()
    }

    fun select(item: NavItem) {
        selected = item
        rows.forEach { (key, row) -> row.selected = key == item }
        repaint()
    }

    fun setRunning(value: Boolean) {
        if (running == value) return
        running = value
        repaint()
    }

    private fun footer(): JPanel = object : JPanel(BorderLayout()) {
        init {
            isOpaque = false
            border = BorderFactory.createEmptyBorder(6, 8, 0, 8)
            add(label("仅本机使用 · MIT", Ui.small(), Ui.onRailMuted), BorderLayout.WEST)
        }

        override fun paintComponent(g: Graphics) {
            val g2 = Ui.prepare(g)
            g2.color = if (running) Ui.success else Ui.textFaint
            g2.fillOval(0, height / 2 - 3, 6, 6)
            g2.dispose()
            super.paintComponent(g)
        }
    }

    /** One navigation row. */
    private inner class Row(private val item: NavItem, private val onClick: () -> Unit) : JPanel() {

        var selected: Boolean = false
            set(value) {
                field = value
                repaint()
            }

        private var hovered = false

        init {
            layout = BorderLayout()
            isOpaque = false
            preferredSize = Dimension(184, 38)
            maximumSize = Dimension(184, 38)
            minimumSize = Dimension(184, 38)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            addMouseListener(object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) {
                    hovered = true
                    repaint()
                }

                override fun mouseExited(e: MouseEvent) {
                    hovered = false
                    repaint()
                }

                override fun mouseReleased(e: MouseEvent) = onClick()
            })
        }

        override fun paintComponent(g: Graphics) {
            val g2 = Ui.prepare(g)
            if (selected || hovered) {
                g2.color = if (selected) Ui.railSelected else Ui.railHover
                g2.fill(java.awt.geom.RoundRectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat(), 18f, 18f))
            }
            if (selected) {
                g2.color = Ui.accent
                g2.fill(java.awt.geom.RoundRectangle2D.Float(0f, 9f, 3f, height - 18f, 3f, 3f))
            }
            val tint = if (selected) Color.WHITE else Ui.onRailMuted
            g2.color = tint
            g2.stroke = BasicStroke(1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            drawGlyph(g2, item, 18, height / 2, tint)
            g2.font = Ui.body()
            g2.color = if (selected) Color.WHITE else Ui.onRail
            val metrics = g2.fontMetrics
            g2.drawString(item.label, 42, (height - metrics.height) / 2 + metrics.ascent)
            g2.dispose()
        }
    }

    private companion object {
        /** Space the rail reserves for the heading it paints itself. */
        const val BRAND_HEIGHT = 62

        /** Draws a 16px glyph centred on (cx, cy) for [item]. */
        fun drawGlyph(g: Graphics2D, item: NavItem, cx: Int, cy: Int, color: Color) {
            val left = cx - 8
            val top = cy - 8
            g.color = color
            when (item) {
                // A hub: one node feeding two.
                NavItem.BRIDGE -> {
                    g.drawOval(left + 1, cy - 3, 6, 6)
                    g.drawLine(left + 8, cy, left + 12, cy - 5)
                    g.drawLine(left + 8, cy, left + 12, cy + 5)
                    g.fillOval(left + 12, cy - 7, 4, 4)
                    g.fillOval(left + 12, cy + 3, 4, 4)
                }
                // A key.
                NavItem.CREDENTIAL -> {
                    g.drawOval(left + 1, cy - 6, 9, 9)
                    g.drawLine(left + 9, cy - 1, left + 15, cy + 5)
                    g.drawLine(left + 12, cy + 2, left + 14, cy)
                }
                // A receipt.
                NavItem.CALLS -> {
                    g.drawRoundRect(left + 2, top + 1, 11, 14, 3, 3)
                    g.drawLine(left + 5, top + 6, left + 10, top + 6)
                    g.drawLine(left + 5, top + 10, left + 10, top + 10)
                }
                // A gift.
                NavItem.REWARDS -> {
                    g.drawRoundRect(left + 1, cy - 2, 14, 9, 2, 2)
                    g.drawLine(left + 8, cy - 2, left + 8, cy + 7)
                    g.drawLine(left + 4, cy - 5, left + 8, cy - 2)
                    g.drawLine(left + 12, cy - 5, left + 8, cy - 2)
                }
                // A prompt caret.
                NavItem.CHAT -> {
                    g.drawRoundRect(left + 1, top + 2, 14, 11, 3, 3)
                    g.drawLine(left + 5, top + 6, left + 8, top + 8)
                    g.drawLine(left + 5, top + 10, left + 8, top + 8)
                }
                // Sliders.
                NavItem.SETTINGS -> {
                    g.drawLine(left + 1, top + 4, left + 15, top + 4)
                    g.drawLine(left + 1, top + 11, left + 15, top + 11)
                    g.fillOval(left + 4, top + 2, 5, 5)
                    g.fillOval(left + 9, top + 9, 5, 5)
                }
            }
        }
    }
}
