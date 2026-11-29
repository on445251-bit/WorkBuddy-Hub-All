package com.wbhub.win.ui

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Insets
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.RoundRectangle2D
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollBar
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities
import javax.swing.border.AbstractBorder
import javax.swing.plaf.basic.BasicScrollBarUI

/** Copies text to the clipboard, which is how every address on these pages travels. */
fun copyToClipboard(text: String) {
    runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }
}

/** A vertical stack that lays children out top to bottom at their preferred height. */
fun vstack(gap: Int = 0): JPanel = JPanel().apply {
    layout = BoxLayout(this, BoxLayout.Y_AXIS)
    isOpaque = false
    alignmentX = Component.LEFT_ALIGNMENT
    if (gap > 0) border = BorderFactory.createEmptyBorder()
    putClientProperty("gap", gap)
}

/** A horizontal stack, vertically centred, with a fixed gap between children. */
fun hstack(gap: Int = 8): JPanel = JPanel().apply {
    layout = BoxLayout(this, BoxLayout.X_AXIS)
    isOpaque = false
    alignmentX = Component.LEFT_ALIGNMENT
    border = BorderFactory.createEmptyBorder()
    putClientProperty("gap", gap)
}

/**
 * Adds a component to a vertical stack with the given spacing above it.
 *
 * BoxLayout has no gap concept, so the gap is expressed as a rigid area; doing
 * it here keeps every screen from repeating the same three lines.
 */
fun JPanel.add(child: Component, gap: Int = 0): JPanel {
    if (gap > 0 && componentCount > 0) add(Box.createVerticalStrut(gap))
    if (child is JComponent) child.alignmentX = Component.LEFT_ALIGNMENT
    add(child)
    return this
}

fun JPanel.row(child: Component, gap: Int = 0): JPanel {
    if (gap > 0 && componentCount > 0) add(Box.createHorizontalStrut(gap))
    add(child)
    return this
}

fun label(text: String, font: java.awt.Font = Ui.body(), color: Color = Ui.text): JLabel =
    JLabel(text).apply {
        this.font = font
        foreground = color
        alignmentX = Component.LEFT_ALIGNMENT
    }

/** A card: the white rounded surface every group of settings sits on. */
class Card(
    title: String? = null,
    subtitle: String? = null,
    private val radius: Int = 12,
) : JPanel() {

    /** Where rows go. Transparent, so the card's own fill shows through. */
    val body: JPanel = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
        border = BorderFactory.createEmptyBorder(PAD, PAD, PAD, PAD)
        alignmentX = Component.LEFT_ALIGNMENT
    }

    private val header: JPanel? = if (title == null) null else JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
        border = BorderFactory.createEmptyBorder(PAD, PAD, 0, PAD)
        add(label(title, Ui.heading()))
        if (subtitle != null) {
            add(Box.createVerticalStrut(4))
            add(label(subtitle, Ui.small(), Ui.textMuted))
        }
    }

    init {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
        header?.let { add(it) }
        add(body)
    }

    /** Adds a row to the card body and returns the card, so calls can chain. */
    fun row(component: Component, gap: Int = 0): Card {
        if (gap > 0 && body.componentCount > 0) body.add(Box.createVerticalStrut(gap))
        if (component is JComponent) component.alignmentX = Component.LEFT_ALIGNMENT
        body.add(component)
        return this
    }

    override fun paintComponent(g: Graphics) {
        Ui.fillRoundWithBorder(g, 0, 0, width, height, radius, Ui.card, Ui.border)
        super.paintComponent(g)
    }

    companion object {
        const val PAD = 18
    }
}

/**
 * A filled button.
 *
 * Swing's own button paints a bevel that does not belong on a flat surface, so
 * the whole thing is drawn here: one rounded rectangle, a hover shade, and a
 * disabled state that reads as unavailable rather than as a different colour.
 */
open class FlatButton(
    text: String,
    initialKind: Kind = Kind.PRIMARY,
    private val onClick: () -> Unit,
) : JButton(text) {

    enum class Kind { PRIMARY, GHOST, DANGER, QUIET }

    /** Which fill the button draws; changing it repaints without a rebuild. */
    var kind: Kind = initialKind
        set(value) {
            field = value
            repaint()
        }

    var busy: Boolean = false
        set(value) {
            field = value
            isEnabled = !value && enabledFlag
            repaint()
        }

    private var enabledFlag = true

    init {
        font = Ui.body()
        isRolloverEnabled = true
        isFocusPainted = false
        isBorderPainted = false
        isContentAreaFilled = false
        isOpaque = false
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        border = BorderFactory.createEmptyBorder(8, 14, 8, 14)
        addActionListener { if (!busy) onClick() }
        model.addChangeListener { repaint() }
    }

    override fun setEnabled(value: Boolean) {
        enabledFlag = value
        super.setEnabled(value && !busy)
        repaint()
    }

    override fun getPreferredSize(): Dimension {
        val base = super.getPreferredSize()
        return Dimension(base.width + 4, base.height + 2)
    }

    override fun paintComponent(g: Graphics) {
        val g2 = Ui.prepare(g)
        val hovered = model.isRollover && isEnabled
        val r = 8
        when (kind) {
            Kind.PRIMARY -> {
                g2.color = when {
                    !isEnabled -> Color(0xC7, 0xD2, 0xFE)
                    hovered -> Ui.accentHover
                    else -> Ui.accent
                }
                g2.fill(RoundRectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat(), r * 2f, r * 2f))
                g2.color = Color.WHITE
            }
            Kind.DANGER -> {
                g2.color = if (hovered) Color(0xB9, 0x1C, 0x1C) else Ui.danger
                g2.fill(RoundRectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat(), r * 2f, r * 2f))
                g2.color = Color.WHITE
            }
            Kind.GHOST, Kind.QUIET -> {
                if (kind == Kind.GHOST) {
                    g2.color = if (hovered) Ui.cardMuted else Ui.card
                    g2.fill(RoundRectangle2D.Float(0.5f, 0.5f, width - 1f, height - 1f, r * 2f, r * 2f))
                    g2.color = if (hovered) Color(0xD1, 0xD5, 0xDB) else Ui.border
                    g2.stroke = BasicStroke(1f)
                    g2.draw(RoundRectangle2D.Float(0.5f, 0.5f, width - 1f, height - 1f, r * 2f, r * 2f))
                } else if (hovered) {
                    g2.color = Ui.cardMuted
                    g2.fill(RoundRectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat(), r * 2f, r * 2f))
                }
                g2.color = when {
                    !isEnabled -> Ui.textFaint
                    kind == Kind.QUIET -> Ui.textMuted
                    else -> Ui.text
                }
            }
        }
        g2.font = font
        val metrics = g2.fontMetrics
        val text = if (busy) "$text…" else text
        val x = (width - metrics.stringWidth(text)) / 2
        val y = (height - metrics.height) / 2 + metrics.ascent
        g2.drawString(text, x, y)
        g2.dispose()
    }
}

/** A link-shaped button for actions that sit inside a line of text. */
class LinkButton(text: String, onClick: () -> Unit) : JButton(text) {
    init {
        font = Ui.small()
        foreground = Ui.accent
        isFocusPainted = false
        isBorderPainted = false
        isContentAreaFilled = false
        isOpaque = false
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        border = BorderFactory.createEmptyBorder(2, 2, 2, 2)
        addActionListener { onClick() }
    }
}

/**
 * A toggle switch.
 *
 * The knob slides rather than jumps, because a control that moves is read as a
 * state change even when the eye is not on it. The animation is driven by a
 * Swing timer so it cannot block the event thread.
 */
class Toggle(initial: Boolean, private val onChange: (Boolean) -> Unit) : JComponent() {

    var checked: Boolean = initial
        private set

    private var progress: Float = if (initial) 1f else 0f
    private var animator: javax.swing.Timer? = null

    init {
        preferredSize = Dimension(42, 24)
        minimumSize = preferredSize
        maximumSize = preferredSize
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addMouseListener(object : MouseAdapter() {
            override fun mouseReleased(e: MouseEvent) {
                if (!isEnabled) return
                checked = !checked
                animate()
                onChange(checked)
            }
        })
    }

    fun setChecked(value: Boolean) {
        if (checked == value) return
        checked = value
        animate()
    }

    private fun animate() {
        animator?.stop()
        val target = if (checked) 1f else 0f
        animator = javax.swing.Timer(12) { event ->
            progress += (target - progress) * 0.35f
            if (kotlin.math.abs(target - progress) < 0.02f) {
                progress = target
                (event.source as javax.swing.Timer).stop()
            }
            repaint()
        }.also { it.start() }
    }

    override fun paintComponent(g: Graphics) {
        val g2 = Ui.prepare(g)
        val h = 24
        val w = 42
        val y = (height - h) / 2
        val off = Color(0xD1, 0xD5, 0xDB)
        val on = Ui.accent
        val track = blend(off, on, progress)
        g2.color = if (isEnabled) track else Color(0xE5, 0xE7, 0xEB)
        g2.fill(RoundRectangle2D.Float(0f, y.toFloat(), w.toFloat(), h.toFloat(), h.toFloat(), h.toFloat()))
        val knob = 18
        val travel = w - knob - 6
        val x = 3 + travel * progress
        g2.color = Color.WHITE
        g2.fill(RoundRectangle2D.Float(x, y + 3f, knob.toFloat(), knob.toFloat(), knob.toFloat(), knob.toFloat()))
        g2.dispose()
    }

    private fun blend(from: Color, to: Color, t: Float): Color = Color(
        (from.red + (to.red - from.red) * t).toInt(),
        (from.green + (to.green - from.green) * t).toInt(),
        (from.blue + (to.blue - from.blue) * t).toInt(),
    )
}

/** A rounded single-line text field, drawn to match the rest of the surface. */
class FieldBox(initial: String = "", private val onCommit: ((String) -> Unit)? = null) : JTextField(initial) {

    init {
        font = Ui.mono(12)
        foreground = Ui.text
        background = Ui.cardMuted
        isOpaque = false
        border = RoundedBorder()
        caretColor = Ui.accent
        addActionListener { onCommit?.invoke(text) }
        addFocusListener(object : java.awt.event.FocusAdapter() {
            override fun focusLost(e: java.awt.event.FocusEvent) {
                onCommit?.invoke(text)
            }
        })
    }

    /** A border that paints a rounded outline instead of Swing's default rectangle. */
    private class RoundedBorder : AbstractBorder() {
        override fun getBorderInsets(c: Component): Insets = Insets(7, 10, 7, 10)
        override fun paintBorder(c: Component, g: Graphics, x: Int, y: Int, width: Int, height: Int) {
            val g2 = Ui.prepare(g)
            g2.color = if (c.hasFocus()) Ui.accent else Ui.border
            g2.stroke = BasicStroke(if (c.hasFocus()) 1.6f else 1f)
            g2.draw(RoundRectangle2D.Float(x + 0.5f, y + 0.5f, width - 1f, height - 1f, 16f, 16f))
            g2.dispose()
        }
    }
}

/** A small pill of text, used for states that need to be read at a glance. */
class Chip(text: String, color: Color = Ui.accent, private val soft: Color = Ui.accentSoft) : JComponent() {

    var text: String = text
        set(value) {
            field = value
            revalidate()
            repaint()
        }

    var color: Color = color
        set(value) {
            field = value
            repaint()
        }

    init {
        font = Ui.small()
        isOpaque = false
    }

    override fun getPreferredSize(): Dimension {
        val metrics = getFontMetrics(font)
        return Dimension(metrics.stringWidth(text) + 18, 22)
    }

    override fun getMaximumSize(): Dimension = preferredSize

    override fun paintComponent(g: Graphics) {
        val g2 = Ui.prepare(g)
        g2.color = soft
        g2.fill(RoundRectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat(), height.toFloat(), height.toFloat()))
        g2.font = font
        g2.color = color
        val metrics = g2.fontMetrics
        g2.drawString(text, (width - metrics.stringWidth(text)) / 2, (height - metrics.height) / 2 + metrics.ascent)
        g2.dispose()
    }
}

/** One label/value pair, with an optional copy affordance. */
class KeyValueRow(
    labelText: String,
    value: String,
    copyable: Boolean = false,
    monospace: Boolean = true,
) : JPanel() {

    private val valueLabel = TextLine(value, if (monospace) Ui.mono(12) else Ui.body(), Ui.text)

    init {
        layout = BoxLayout(this, BoxLayout.X_AXIS)
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
        val left = label(labelText, Ui.small(), Ui.textMuted).apply {
            preferredSize = Dimension(96, 20)
            minimumSize = Dimension(96, 20)
            maximumSize = Dimension(96, 20)
        }
        add(left)
        add(valueLabel)
        add(Box.createHorizontalGlue())
        if (copyable) {
            add(LinkButton("复制") { copyToClipboard(value) })
        }
    }

    fun setValue(text: String) {
        valueLabel.text = text
    }
}

/**
 * One line of text that paints itself.
 *
 * A JLabel asks Swing for its preferred width once per layout pass, and a value
 * that changes afterwards can end up drawn into the width the old text needed —
 * which shows up as a truncated address. This reports its width from the text it
 * is holding at layout time, so the two cannot disagree.
 */
class TextLine(
    text: String,
    private val font: java.awt.Font = Ui.body(),
    private val color: Color = Ui.text,
) : JComponent() {

    var text: String = text
        set(value) {
            if (field == value) return
            field = value
            revalidate()
            repaint()
        }

    init {
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
    }

    override fun getPreferredSize(): Dimension {
        val metrics = getFontMetrics(font)
        return Dimension(metrics.stringWidth(text) + 2, metrics.height)
    }

    override fun getMaximumSize(): Dimension = Dimension(Int.MAX_VALUE, preferredSize.height)

    override fun paintComponent(g: Graphics) {
        val g2 = Ui.prepare(g)
        g2.font = font
        g2.color = color
        val metrics = g2.fontMetrics
        g2.drawString(text, 0, (height - metrics.height) / 2 + metrics.ascent)
        g2.dispose()
    }
}

/** A tinted line of text for a hint that belongs to the row above it. */
fun hint(text: String): JLabel = label(text, Ui.small(), Ui.textMuted).apply {
    border = BorderFactory.createEmptyBorder(4, 0, 0, 0)
}

/**
 * A scroll pane with a thin, self-drawn scrollbar.
 *
 * The platform bar is wide and square, which breaks the rounded surface it sits
 * next to; this one is a rounded thumb on a transparent track.
 */
fun scroll(view: JComponent): JScrollPane {
    val pane = JScrollPane(view)
    pane.border = BorderFactory.createEmptyBorder()
    pane.isOpaque = false
    pane.viewport.isOpaque = false
    pane.horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
    pane.verticalScrollBarPolicy = ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED
    pane.verticalScrollBar.unitIncrement = 22
    pane.verticalScrollBar.preferredSize = Dimension(10, 0)
    pane.verticalScrollBar.setUI(ThinBar())
    return pane
}

/** A scroller with a fixed height, for a list that should not grow the page. */
fun scroll(view: JComponent, height: Int): JScrollPane = scroll(view).apply {
    preferredSize = Dimension(0, height)
    maximumSize = Dimension(Int.MAX_VALUE, height)
    minimumSize = Dimension(0, height)
}

private class ThinBar : BasicScrollBarUI() {
    override fun createDecreaseButton(orientation: Int): JButton = zeroButton()
    override fun createIncreaseButton(orientation: Int): JButton = zeroButton()

    private fun zeroButton(): JButton = JButton().apply {
        preferredSize = Dimension(0, 0)
        minimumSize = Dimension(0, 0)
        maximumSize = Dimension(0, 0)
        isVisible = false
    }

    override fun paintTrack(g: Graphics, c: JComponent, bounds: Rectangle) = Unit

    override fun paintThumb(g: Graphics, c: JComponent, bounds: Rectangle) {
        if (bounds.height <= 0) return
        val g2 = Ui.prepare(g)
        g2.color = Color(0x00, 0x00, 0x00, 0x30)
        g2.fill(RoundRectangle2D.Float(bounds.x + 3f, bounds.y + 2f, 4f, bounds.height - 4f, 4f, 4f))
        g2.dispose()
    }
}

/** Runs [block] on the event thread, whether or not the caller is already on it. */
fun onEdt(block: () -> Unit) {
    if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
}

/** A horizontal rule that spans its parent. */
fun rule(): JComponent = object : JComponent() {
    init {
        isOpaque = false
        preferredSize = Dimension(0, 1)
        minimumSize = Dimension(0, 1)
        maximumSize = Dimension(Int.MAX_VALUE, 1)
    }

    override fun paintComponent(g: Graphics) {
        Ui.divider(g, 0, 0, width)
    }
}

/** A spacer that pushes following rows to the right inside a horizontal stack. */
fun gap(width: Int): Component = Box.createHorizontalStrut(width)

/** A flexible spacer for horizontal stacks. */
fun spacer(): Component = Box.createHorizontalGlue()

/** A row with a label on the left and a control on the right. */
class SettingRow(text: String, hintText: String? = null, control: JComponent) : JPanel() {

    init {
        layout = BoxLayout(this, BoxLayout.X_AXIS)
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
        val textBox = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            add(label(text, Ui.body(), Ui.text))
            if (hintText != null) {
                add(Box.createVerticalStrut(2))
                add(label(hintText, Ui.small(), Ui.textMuted))
            }
        }
        add(textBox)
        add(Box.createHorizontalGlue())
        add(control)
        border = BorderFactory.createEmptyBorder(7, 0, 7, 0)
    }

    override fun getMaximumSize(): Dimension =
        Dimension(Int.MAX_VALUE, preferredSize.height)
}

/** Adds a click listener that also fires on release inside the component. */
fun JComponent.onClick(block: () -> Unit) {
    cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    addMouseListener(object : MouseAdapter() {
        override fun mouseReleased(e: MouseEvent) = block()
    })
}

/** Removes every child from a panel, which is how a page re-renders. */
fun JPanel.clear() {
    removeAll()
    revalidate()
    repaint()
}

/** Keeps a scroll bar's thumb sized to the content rather than the viewport. */
fun JScrollBar.fineTune() {
    unitIncrement = 22
}

/** Aligns a component to fill the width of a vertical BoxLayout. */
fun <T : JComponent> T.fillWidth(): T {
    alignmentX = Component.LEFT_ALIGNMENT
    maximumSize = Dimension(Int.MAX_VALUE, preferredSize.height)
    return this
}

/** A centred placeholder for an empty list. */
fun emptyState(text: String): JComponent = JPanel(FlowLayout(FlowLayout.LEFT, 0, 6)).apply {
    isOpaque = false
    alignmentX = Component.LEFT_ALIGNMENT
    add(label(text, Ui.body(), Ui.textFaint))
}
