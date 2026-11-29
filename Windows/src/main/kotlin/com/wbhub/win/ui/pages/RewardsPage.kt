package com.wbhub.win.ui.pages

import com.wbhub.win.App
import com.wbhub.win.Loading
import com.wbhub.win.proto.Wire
import com.wbhub.win.ui.Card
import com.wbhub.win.ui.FlatButton
import com.wbhub.win.ui.Page
import com.wbhub.win.ui.Ui
import com.wbhub.win.ui.hint
import com.wbhub.win.ui.label
import com.wbhub.win.ui.rule
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.util.Locale
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JPanel

/**
 * The rewards page: daily check-in, the bonus routines, and the credit balance.
 *
 * Each routine has its own button rather than riding along with the check-in.
 * They hit different endpoints, one of them only works between 23:00 and 08:00,
 * and a failure in one should not make the check-in look unsuccessful.
 */
class RewardsPage(app: App) : Page(app, "积分", "签到、连登奖励与余额；这些接口只在国区账号上存在") {

    private val checkinButton = FlatButton("签到领积分") { app.checkin(all = false) }
    private val checkinAllButton = FlatButton("全部账号签到", FlatButton.Kind.GHOST) { app.checkin(all = true) }
    private val balanceTotal = label("—", Ui.font(22, true), Ui.accent)
    private val balanceHost = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
    }
    private val resultHost = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
    }
    private val resultTitle = label("", Ui.small(), Ui.textMuted)

    private val streakButton = FlatButton("连登管家", FlatButton.Kind.GHOST) { app.runStreakBonus() }
    private val activityButton = FlatButton("活跃上报", FlatButton.Kind.GHOST) { app.runActivityReport() }
    private val travelButton = FlatButton("猫猫旅行", FlatButton.Kind.GHOST) { app.runTravel() }
    private val nightButton = FlatButton("夜猫子", FlatButton.Kind.GHOST) { app.runNightOwl() }

    init {
        add(header(), BorderLayout.NORTH)
        val content = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = BorderFactory.createEmptyBorder(0, 0, 24, 4)
        }
        content.add(checkinCard())
        content.add(Box.createVerticalStrut(14))
        content.add(routinesCard())
        content.add(Box.createVerticalStrut(14))
        content.add(balanceCard())
        content.add(Box.createVerticalStrut(14))
        content.add(resultCard())
        content.add(Box.createVerticalGlue())
        add(body(content), BorderLayout.CENTER)
    }

    private fun checkinCard(): Card {
        val card = Card("每日签到", "签到会给当天计一次活跃，连登奖励从第二天开始累加")
        card.row(
            JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
                isOpaque = false
                alignmentX = Component.LEFT_ALIGNMENT
                add(checkinButton)
                add(checkinAllButton)
            },
        )
        return card
    }

    private fun routinesCard(): Card {
        val card = Card("自动任务", "每个按钮独立执行，都对当前版本的所有账号生效")
        card.row(routineRow(streakButton, "兑换已解锁档位 + 抽奖 + 补签"))
        card.row(rule())
        card.row(routineRow(activityButton, "点亮今日连登"))
        card.row(rule())
        card.row(routineRow(travelButton, "领养 / 派出 / 领取奖励"))
        card.row(rule())
        card.row(routineRow(nightButton, "23:00–08:00 时段有效"))
        return card
    }

    private fun routineRow(button: FlatButton, hintText: String): JPanel = JPanel(BorderLayout()).apply {
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
        border = BorderFactory.createEmptyBorder(6, 0, 6, 0)
        maximumSize = Dimension(Int.MAX_VALUE, 46)
        add(
            JPanel().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                isOpaque = false
                add(button)
            },
            BorderLayout.WEST,
        )
        add(label(hintText, Ui.small(), Ui.textMuted), BorderLayout.EAST)
    }

    private fun balanceCard(): Card {
        val card = Card("余额", "按账号的套餐分别列出，合计是可用积分的总和")
        val head = JPanel(BorderLayout()).apply {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
            add(balanceTotal, BorderLayout.WEST)
            add(
                FlatButton("刷新", FlatButton.Kind.GHOST) { app.refreshBalance() },
                BorderLayout.EAST,
            )
            maximumSize = Dimension(Int.MAX_VALUE, 40)
        }
        card.row(head)
        card.row(Box.createVerticalStrut(10))
        card.row(balanceHost)
        return card
    }

    private fun resultCard(): Card {
        val card = Card("执行结果")
        card.row(resultTitle)
        card.row(Box.createVerticalStrut(6))
        card.row(resultHost)
        return card
    }

    override fun refresh() {
        val busy = app.loading
        checkinButton.busy = busy == Loading.CHECKIN
        streakButton.busy = busy == Loading.STREAK
        activityButton.busy = busy == Loading.ACTIVITY
        travelButton.busy = busy == Loading.TRAVEL
        nightButton.busy = busy == Loading.NIGHT

        val cn = app.activeRegion() == Wire.Region.CN
        val enabled = cn && app.credential() != null
        listOf(checkinButton, checkinAllButton, streakButton, activityButton, travelButton, nightButton)
            .forEach { it.isEnabled = enabled }
        if (!cn) {
            checkinButton.text = "仅国区账号可用"
        } else {
            checkinButton.text = "签到领积分"
        }

        val balance = app.balance
        if (balance == null) {
            balanceTotal.text = "—"
            balanceHost.removeAll()
            balanceHost.add(hint("点刷新查询余额"))
        } else if (balance.unlimited) {
            balanceTotal.text = "不限量"
            balanceHost.removeAll()
            balanceHost.add(hint("企业额度未设上限"))
        } else {
            balanceTotal.text = String.format(Locale.US, "%.0f", balance.total)
            balanceHost.removeAll()
            if (balance.accounts.isEmpty()) {
                balanceHost.add(hint("暂无套餐数据"))
            } else {
                balance.accounts.forEach { account ->
                    balanceHost.add(
                        JPanel(BorderLayout()).apply {
                            isOpaque = false
                            alignmentX = Component.LEFT_ALIGNMENT
                            border = BorderFactory.createEmptyBorder(4, 0, 4, 0)
                            maximumSize = Dimension(Int.MAX_VALUE, 26)
                            add(label(account.name, Ui.body(), Ui.text), BorderLayout.WEST)
                            add(
                                label(
                                    String.format(Locale.US, "%.0f / %.0f", account.remain, account.size),
                                    Ui.mono(12),
                                    Ui.textMuted,
                                ),
                                BorderLayout.EAST,
                            )
                        },
                    )
                }
            }
            if (balance.cycleEnd.isNotBlank()) {
                balanceHost.add(hint("周期截止：${balance.cycleEnd}"))
            }
        }

        resultTitle.text = app.checkinMessage.ifBlank { "还没有执行过" }
        resultHost.removeAll()
        val items = app.checkinItems
        if (items.isEmpty()) {
            resultHost.add(hint("签到或自动任务的结果会显示在这里"))
        } else {
            items.forEachIndexed { index, item ->
                if (index > 0) resultHost.add(rule())
                resultHost.add(itemRow(item.label, item.ok, item.message))
            }
        }
        revalidate()
        repaint()
    }

    private fun itemRow(name: String, ok: Boolean, message: String): JPanel = JPanel(BorderLayout()).apply {
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
        border = BorderFactory.createEmptyBorder(7, 0, 7, 0)
        val head = JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
            isOpaque = false
            add(label(name, Ui.body(), Ui.text))
            add(label(if (ok) "成功" else "失败", Ui.small(), if (ok) Ui.success else Ui.danger))
        }
        add(head, BorderLayout.NORTH)
        add(label("<html><body style='width:520px'>${message.replace("\n", "<br>")}</body></html>", Ui.small(), Ui.textMuted), BorderLayout.CENTER)
    }
}
