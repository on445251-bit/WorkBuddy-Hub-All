package com.wbhub.win.ui

import java.awt.Color
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import javax.swing.BorderFactory
import javax.swing.JComponent

/**
 * The colours, fonts, and paint helpers the whole window is built from.
 *
 * A desktop program has no theme engine to inherit from, so the palette is
 * declared once here: a dark rail for navigation, a light working surface for
 * content, and one accent for anything actionable. Every screen reads these
 * values rather than inventing its own, which is what keeps four pages looking
 * like one program.
 */
object Ui {

    // -- Surfaces ------------------------------------------------------- //
    val window = Color(0xF4, 0xF5, 0xF7)
    val card = Color.WHITE
    val cardMuted = Color(0xF9, 0xFA, 0xFB)
    val border = Color(0xE4, 0xE7, 0xEC)
    val rail = Color(0x14, 0x18, 0x1F)
    val railSelected = Color(0x23, 0x2A, 0x35)
    val railHover = Color(0x1C, 0x22, 0x2B)

    // -- Text ----------------------------------------------------------- //
    val text = Color(0x11, 0x18, 0x27)
    val textMuted = Color(0x6B, 0x72, 0x80)
    val textFaint = Color(0x9C, 0xA3, 0xAF)
    val onRail = Color(0xE5, 0xE7, 0xEB)
    val onRailMuted = Color(0x8A, 0x93, 0xA3)

    // -- Accents -------------------------------------------------------- //
    val accent = Color(0x25, 0x63, 0xEB)
    val accentHover = Color(0x1D, 0x4E, 0xD8)
    val accentSoft = Color(0xEF, 0xF4, 0xFF)
    val success = Color(0x15, 0x9E, 0x5B)
    val successSoft = Color(0xEC, 0xFD, 0xF3)
    val danger = Color(0xDC, 0x26, 0x26)
    val dangerSoft = Color(0xFE, 0xF2, 0xF2)
    val warn = Color(0xB4, 0x53, 0x09)
    val warnSoft = Color(0xFF, 0xF7, 0xED)

    /** Chosen for Windows: the UI font that carries Chinese without substitution. */
    private const val FAMILY = "Microsoft YaHei UI"

    fun font(size: Int, bold: Boolean = false): Font =
        Font(FAMILY, if (bold) Font.BOLD else Font.PLAIN, size)

    /** The font for tokens, keys, and addresses, where columns must line up. */
    fun mono(size: Int, bold: Boolean = false): Font =
        Font("Consolas", if (bold) Font.BOLD else Font.PLAIN, size)

    fun title(): Font = font(19, true)
    fun heading(): Font = font(14, true)
    fun body(): Font = font(12)
    fun small(): Font = font(11)

    /** Turns on the antialiasing every custom paint needs. */
    fun prepare(g: Graphics): Graphics2D {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        return g2
    }

    fun fillRound(g: Graphics, x: Int, y: Int, w: Int, h: Int, radius: Int, color: Color) {
        val g2 = prepare(g)
        g2.color = color
        g2.fill(RoundRectangle2D.Float(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), radius.toFloat() * 2, radius.toFloat() * 2))
        g2.dispose()
    }

    fun strokeRound(g: Graphics, x: Int, y: Int, w: Int, h: Int, radius: Int, color: Color) {
        val g2 = prepare(g)
        g2.color = color
        g2.stroke = java.awt.BasicStroke(1f)
        g2.draw(RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1f, h - 1f, radius.toFloat() * 2, radius.toFloat() * 2))
        g2.dispose()
    }

    fun fillRoundWithBorder(
        g: Graphics,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        radius: Int,
        fill: Color,
        outline: Color,
    ) {
        fillRound(g, x, y, w, h, radius, fill)
        strokeRound(g, x, y, w, h, radius, outline)
    }

    /** A 1px rule, which is what separates rows inside a card. */
    fun divider(g: Graphics, x: Int, y: Int, w: Int) {
        val g2 = prepare(g)
        g2.color = border
        g2.drawLine(x, y, x + w, y)
        g2.dispose()
    }

    /** Removes the default border and background so a panel paints only what it draws. */
    fun bare(component: JComponent) {
        component.isOpaque = false
        component.border = BorderFactory.createEmptyBorder()
    }

    /**
     * A rounded outline for inputs.
     *
     * Swing's own borders are square and 1px hard, which reads as a different
     * era next to the rounded cards; this matches the rest of the surface.
     */
    fun fieldBorder(): javax.swing.border.Border = object : javax.swing.border.AbstractBorder() {
        override fun getBorderInsets(c: java.awt.Component): java.awt.Insets = java.awt.Insets(6, 10, 6, 10)

        override fun paintBorder(c: java.awt.Component, g: Graphics, x: Int, y: Int, width: Int, height: Int) {
            val g2 = prepare(g)
            g2.color = border
            g2.stroke = java.awt.BasicStroke(1f)
            g2.draw(RoundRectangle2D.Float(x + 0.5f, y + 0.5f, width - 1f, height - 1f, 16f, 16f))
            g2.dispose()
        }
    }

    /** Truncates text to fit [width] under [font], appending an ellipsis. */
    fun ellipsize(g: Graphics, text: String, font: Font, width: Int): String {
        val metrics = g.getFontMetrics(font)
        if (metrics.stringWidth(text) <= width) return text
        var end = text.length
        while (end > 1 && metrics.stringWidth(text.substring(0, end) + "…") > width) end--
        return text.substring(0, end) + "…"
    }

    /** Draws text clipped to [width], so a long model name cannot spill over a row. */
    fun drawClipped(g: Graphics, text: String, font: Font, color: Color, x: Int, baseline: Int, width: Int) {
        val g2 = prepare(g)
        g2.font = font
        g2.color = color
        g2.clipRect(x, baseline - g2.fontMetrics.ascent, width, g2.fontMetrics.height)
        g2.drawString(ellipsize(g2, text, font, width), x, baseline)
        g2.dispose()
    }
}
