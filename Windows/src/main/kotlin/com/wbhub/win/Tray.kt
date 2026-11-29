package com.wbhub.win

import com.wbhub.win.ui.MainFrame
import com.wbhub.win.ui.Ui
import java.awt.Color
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage

/**
 * The tray icon and its menu.
 *
 * A program that keeps an endpoint answering needs somewhere to live when its
 * window is closed, and the notification area is that place. The menu is the
 * smallest useful set: show the window, start or stop the endpoint, copy the
 * address, quit — the same four things the window's first screen offers.
 */
class Tray(private val app: App, private val frame: MainFrame) {

    private var icon: TrayIcon? = null

    fun install() {
        if (!SystemTray.isSupported()) {
            Log.w("WBHub", "no system tray on this desktop; the window stays open")
            return
        }
        val image = glyph(64)
        val trayIcon = TrayIcon(image, "WorkBuddy Hub")
        trayIcon.isImageAutoSize = true
        trayIcon.addMouseListener(object : MouseAdapter() {
            override fun mouseReleased(e: MouseEvent) {
                if (e.button == MouseEvent.BUTTON1) frame.reveal()
            }
        })
        trayIcon.popupMenu = menu()
        runCatching { SystemTray.getSystemTray().add(trayIcon) }
            .onFailure { Log.w("WBHub", "cannot add the tray icon", it) }
        icon = trayIcon
        frame.iconImage = image

        app.notify = { title, body -> show(title, body) }
    }

    fun remove() {
        icon?.let { runCatching { SystemTray.getSystemTray().remove(it) } }
        icon = null
    }

    private fun menu(): PopupMenu = PopupMenu().apply {
        add(MenuItem("显示主窗口").apply { addActionListener { frame.reveal() } })
        addSeparator()
        add(MenuItem("启动服务").apply { addActionListener { app.startBridge() } })
        add(MenuItem("停止服务").apply { addActionListener { app.stopBridge() } })
        addSeparator()
        add(
            MenuItem("复制 Base URL").apply {
                addActionListener {
                    val url = app.baseUrls().firstOrNull().orEmpty()
                    com.wbhub.win.ui.copyToClipboard(url)
                    show("已复制", url)
                }
            },
        )
        add(MenuItem("打开数据目录").apply { addActionListener { openData() } })
        addSeparator()
        add(MenuItem("退出").apply { addActionListener { frame.exit() } })
    }

    /** Shows a balloon; silently does nothing when the icon could not be installed. */
    fun show(title: String, body: String) {
        val target = icon ?: return
        runCatching { target.displayMessage(title, body, TrayIcon.MessageType.NONE) }
    }

    private fun openData() {
        runCatching { java.awt.Desktop.getDesktop().open(Paths.data) }
    }

    /**
     * Draws the program's mark: an accent square with a hub glyph.
     *
     * Generated rather than shipped as a file so the build has no binary assets
     * and the mark scales to whatever size the notification area asks for.
     */
    private fun glyph(size: Int): BufferedImage {
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.color = Ui.accent
        g.fill(RoundRectangle2D.Float(1f, 1f, size - 2f, size - 2f, size * 0.28f, size * 0.28f))
        g.color = Color.WHITE
        g.stroke = java.awt.BasicStroke(size * 0.075f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
        val cx = size * 0.42f
        val cy = size * 0.5f
        val r = size * 0.10f
        g.drawOval((cx - r).toInt(), (cy - r).toInt(), (r * 2).toInt(), (r * 2).toInt())
        g.drawLine((cx + r).toInt(), cy.toInt(), (size * 0.72f).toInt(), (size * 0.33f).toInt())
        g.drawLine((cx + r).toInt(), cy.toInt(), (size * 0.72f).toInt(), (size * 0.67f).toInt())
        g.fillOval((size * 0.68f).toInt(), (size * 0.26f).toInt(), (size * 0.14f).toInt(), (size * 0.14f).toInt())
        g.fillOval((size * 0.68f).toInt(), (size * 0.60f).toInt(), (size * 0.14f).toInt(), (size * 0.14f).toInt())
        g.dispose()
        return image
    }
}
