package com.wbhub.win.ui.pages

import com.wbhub.win.App
import com.wbhub.win.Autostart
import com.wbhub.win.Paths
import com.wbhub.win.ui.Card
import com.wbhub.win.ui.FlatButton
import com.wbhub.win.ui.KeyValueRow
import com.wbhub.win.ui.Page
import com.wbhub.win.ui.SettingRow
import com.wbhub.win.ui.Toggle
import com.wbhub.win.ui.Ui
import com.wbhub.win.ui.hint
import com.wbhub.win.ui.rule
import java.awt.BorderLayout
import java.awt.Desktop
import java.awt.FlowLayout
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JPanel

/**
 * The settings page: how the program behaves when it is not being looked at.
 *
 * Everything here is about the program rather than the endpoint, which is why it
 * is separate from the API page: a user configuring a client never needs it.
 */
class SettingsPage(app: App) : Page(app, "设置", "窗口、开机启动与本地文件位置") {

    private val dataRow = KeyValueRow("数据目录", Paths.data.absolutePath, copyable = true, monospace = false)
    private val logRow = KeyValueRow("日志文件", Paths.log.absolutePath, copyable = true, monospace = false)
    private val autostartNote = hint("")

    /**
     * Whether the startup entry is believed to exist.
     *
     * The answer is remembered rather than read back from the registry on every
     * launch: reading it means starting reg.exe, and a program that shells out
     * while opening its window is a program that can hang while opening its
     * window. The toggle writes the entry and records what it did.
     */
    private var autostart = app.settings.startWithWindows

    init {
        add(header(), BorderLayout.NORTH)
        val content = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = BorderFactory.createEmptyBorder(0, 0, 24, 4)
        }
        content.add(windowCard())
        content.add(Box.createVerticalStrut(14))
        content.add(startupCard())
        content.add(Box.createVerticalStrut(14))
        content.add(filesCard())
        content.add(Box.createVerticalStrut(14))
        content.add(aboutCard())
        content.add(Box.createVerticalGlue())
        add(body(content), BorderLayout.CENTER)
    }

    private fun windowCard(): Card {
        val card = Card("窗口")
        card.row(
            SettingRow(
                "关闭窗口时最小化到托盘",
                "关闭后服务继续运行；从托盘菜单可以真正退出",
                Toggle(app.settings.closeToTray) { app.settings.closeToTray = it },
            ),
        )
        return card
    }

    private fun startupCard(): Card {
        val card = Card("启动")
        card.row(
            SettingRow(
                "随 Windows 启动",
                "写入当前用户的启动项，登录后直接进托盘",
                Toggle(app.settings.startWithWindows) { enabled ->
                    val ok = Autostart.apply(enabled)
                    if (ok) {
                        autostart = enabled
                        app.settings.startWithWindows = enabled
                        autostartNote.text = if (enabled) "已加入启动项" else "已从启动项移除"
                    } else {
                        autostart = false
                        app.settings.startWithWindows = false
                        autostartNote.text = "写入启动项失败，可手动添加：${Autostart.command()}"
                    }
                },
            ),
        )
        card.row(rule())
        card.row(
            SettingRow(
                "打开程序时自动启动服务",
                "不必每次手动点启动",
                Toggle(app.settings.autoStartBridge) { app.settings.autoStartBridge = it },
            ),
        )
        card.row(autostartNote)
        return card
    }

    private fun filesCard(): Card {
        val card = Card("本地文件", "凭证、记录与证书都在这一个目录里，删除即等于重置")
        card.row(dataRow)
        card.row(Box.createVerticalStrut(8))
        card.row(logRow)
        card.row(Box.createVerticalStrut(12))
        card.row(
            JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
                isOpaque = false
                alignmentX = java.awt.Component.LEFT_ALIGNMENT
                add(FlatButton("打开数据目录", FlatButton.Kind.GHOST) { open(Paths.data) })
                add(FlatButton("打开日志", FlatButton.Kind.GHOST) { open(Paths.log) })
            },
        )
        return card
    }

    private fun aboutCard(): Card {
        val card = Card("关于")
        card.row(hint("WorkBuddy Hub for Windows · 从 Android 版移植"))
        card.row(hint("本程序只驱动你自己的账号在本机调用，与腾讯、WorkBuddy 无关联。"))
        card.row(hint("转发的是 WorkBuddy 客户端的私有接口，上游改动可能导致失效。"))
        card.row(Box.createVerticalStrut(10))
        card.row(
            JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
                isOpaque = false
                alignmentX = java.awt.Component.LEFT_ALIGNMENT
                add(
                    FlatButton("退出程序", FlatButton.Kind.DANGER) {
                        (javax.swing.SwingUtilities.getWindowAncestor(this) as? com.wbhub.win.ui.MainFrame)?.exit()
                    },
                )
            },
        )
        return card
    }

    private fun open(target: java.io.File) {
        runCatching {
            if (target.isDirectory) {
                Desktop.getDesktop().open(target)
            } else if (target.exists()) {
                Desktop.getDesktop().open(target)
            } else {
                Desktop.getDesktop().open(target.parentFile)
            }
        }
    }

    override fun refresh() {
        if (autostartNote.text.isBlank()) {
            autostartNote.text = if (autostart) "启动项已记录" else "未设置启动项"
        }
        revalidate()
        repaint()
    }
}
