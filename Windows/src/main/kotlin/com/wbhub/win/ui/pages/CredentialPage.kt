package com.wbhub.win.ui.pages

import com.wbhub.win.App
import com.wbhub.win.LoginState
import com.wbhub.win.proto.SavedAccount
import com.wbhub.win.proto.Wire
import com.wbhub.win.ui.Card
import com.wbhub.win.ui.Chip
import com.wbhub.win.ui.FlatButton
import com.wbhub.win.ui.LinkButton
import com.wbhub.win.ui.Page
import com.wbhub.win.ui.Ui
import com.wbhub.win.ui.copyToClipboard
import com.wbhub.win.ui.hint
import com.wbhub.win.ui.label
import com.wbhub.win.ui.rule
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JPanel

/**
 * The account page: which build is in use, which accounts are stored, and how to
 * add another.
 *
 * The two builds are separate account systems with separate hosts, so they are
 * kept apart rather than merged into one list: switching between them is a
 * one-click action that needs no re-login, because each keeps its own token.
 */
class CredentialPage(app: App) : Page(app, "凭证", "走官方 CLI 的 OAuth 流程取凭证；登录一次即可长期使用") {

    private val realmCn = FlatButton("国内版") { app.switchRegion(Wire.Region.CN) }
    private val realmGlobal = FlatButton("国际版", FlatButton.Kind.GHOST) { app.switchRegion(Wire.Region.GLOBAL) }
    private val stateChip = Chip("未登录", Ui.textMuted, Ui.cardMuted)
    private val accountName = label("—", Ui.font(16, true), Ui.text)
    private val accountMeta = label("", Ui.small(), Ui.textMuted)
    private val loginHint = label("", Ui.small(), Ui.accent)
    private val loginButton = FlatButton("登录") { app.login(app.activeRegion()) }
    private val signOutButton = FlatButton("退出登录", FlatButton.Kind.GHOST) { app.signOut(app.activeRegion()) }
    private val accountHost = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
    }

    init {
        add(header(), BorderLayout.NORTH)
        val content = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = BorderFactory.createEmptyBorder(0, 0, 24, 4)
        }
        content.add(realmCard())
        content.add(Box.createVerticalStrut(14))
        content.add(currentCard())
        content.add(Box.createVerticalStrut(14))
        content.add(accountsCard())
        content.add(Box.createVerticalStrut(14))
        content.add(aboutCard())
        content.add(Box.createVerticalGlue())
        add(body(content), BorderLayout.CENTER)
    }

    private fun realmCard(): Card {
        val card = Card("账号版本", "两个版本是独立的账号体系，可以各登录一个并随时切换")
        card.row(
            JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
                isOpaque = false
                alignmentX = Component.LEFT_ALIGNMENT
                add(realmCn)
                add(realmGlobal)
            },
        )
        card.row(hint("切换只改变用哪个账号转发，不需要重新登录。"))
        return card
    }

    private fun currentCard(): Card {
        val card = Card("当前账号")
        val top = JPanel(FlowLayout(FlowLayout.LEFT, 10, 0)).apply {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
            add(stateChip)
            add(loginButton)
            add(signOutButton)
        }
        card.row(top)
        card.row(Box.createVerticalStrut(14))
        card.row(accountName)
        card.row(Box.createVerticalStrut(4))
        card.row(accountMeta)
        card.row(Box.createVerticalStrut(6))
        card.row(loginHint)
        return card
    }

    private fun accountsCard(): Card {
        val card = Card("已保存的账号", "同一个版本可以存多个，转发时用选中的那个")
        card.row(accountHost)
        return card
    }

    private fun aboutCard(): Card {
        val card = Card("关于登录")
        card.row(hint("登录在浏览器里完成，凭证保存在 %APPDATA%\\WorkBuddyHub 下，只用于本机转发。"))
        card.row(hint("Token 会在过期前自动刷新；刷新失败时仍用旧 Token 直到真的过期。"))
        card.row(hint("国际版账号可能需要先在官方客户端完成试用激活，否则上游会拒绝计费类请求。"))
        return card
    }

    override fun refresh() {
        val region = app.activeRegion()
        val isCn = region == Wire.Region.CN
        realmCn.kind = if (isCn) FlatButton.Kind.PRIMARY else FlatButton.Kind.GHOST
        realmGlobal.kind = if (isCn) FlatButton.Kind.GHOST else FlatButton.Kind.PRIMARY

        val account = app.activeAccount()
        val credential = app.credential()
        if (account == null) {
            stateChip.text = "未登录"
            stateChip.color = Ui.textMuted
            accountName.text = "尚未登录${app.regionLabel(region)}账号"
            accountMeta.text = "登录后这里显示昵称、有效期与账号标识"
            signOutButton.isVisible = false
            loginButton.text = if (app.loading == com.wbhub.win.Loading.LOGIN) "登录中…" else "登录"
        } else {
            stateChip.text = "已登录"
            stateChip.color = Ui.success
            accountName.text = account.label
            accountMeta.text = buildString {
                append("有效期：")
                append(app.expiryText(account))
                if (account.uid.isNotBlank()) append("   ·   UID：${account.uid}")
                if (!account.enterpriseId.isNullOrBlank()) append("   ·   企业：${account.enterpriseId}")
            }
            signOutButton.isVisible = true
            loginButton.text = "重新登录"
        }
        stateChip.revalidate()

        when (val state = app.login) {
            is LoginState.Waiting -> {
                loginHint.text = "已在浏览器打开登录页；完成后这里会自动保存凭证"
                loginHint.foreground = Ui.accent
            }
            is LoginState.Failed -> {
                loginHint.text = "登录失败：${state.message}"
                loginHint.foreground = Ui.danger
            }
            LoginState.Idle -> {
                if (credential == null) {
                    loginHint.text = "点登录后会在浏览器里完成授权"
                    loginHint.foreground = Ui.textMuted
                } else {
                    loginHint.text = ""
                }
            }
        }
        renderAccounts(region, account?.id)
        revalidate()
        repaint()
    }

    private fun renderAccounts(region: Wire.Region, activeId: String?) {
        accountHost.removeAll()
        val accounts = app.accounts(region)
        if (accounts.isEmpty()) {
            accountHost.add(hint("${app.regionLabel(region)}还没有账号"))
        } else {
            accounts.forEachIndexed { index, saved ->
                if (index > 0) accountHost.add(rule())
                accountHost.add(accountRow(saved, saved.id == activeId))
            }
        }
        accountHost.revalidate()
        accountHost.repaint()
    }

    private fun accountRow(saved: SavedAccount, active: Boolean): JPanel = object : JPanel(BorderLayout()) {
        init {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
            border = BorderFactory.createEmptyBorder(9, 0, 9, 0)
            maximumSize = Dimension(Int.MAX_VALUE, 46)

            val left = JPanel().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                isOpaque = false
                add(
                    JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
                        isOpaque = false
                        alignmentX = Component.LEFT_ALIGNMENT
                        add(label(saved.label, Ui.body(), Ui.text))
                        if (active) add(Chip("使用中", Ui.accent, Ui.accentSoft))
                    },
                )
                add(label("UID ${saved.uid.ifBlank { "—" }}  ·  ${app.expiryText(saved)}", Ui.small(), Ui.textMuted))
            }
            add(left, BorderLayout.WEST)

            val actions = JPanel(FlowLayout(FlowLayout.RIGHT, 4, 0)).apply {
                isOpaque = false
                if (!active) {
                    add(LinkButton("使用") { app.switchAccount(saved.id) })
                }
                add(LinkButton("删除") { app.deleteAccount(saved.id) })
            }
            add(actions, BorderLayout.EAST)
        }
    }
}
