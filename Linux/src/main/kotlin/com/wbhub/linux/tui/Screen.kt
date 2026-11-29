package com.wbhub.linux.tui

/**
 * A cell grid that is written to once per frame and diffed against the last.
 *
 * Drawing into a buffer rather than emitting escape codes as each widget is
 * laid out has two effects that matter here: a widget never has to know where
 * it sits on the screen, and the bytes sent to the terminal are proportional to
 * what changed rather than to the size of the screen.
 *
 * Colours are 256-colour palette indices, and anything that has to read well on
 * both a light and a dark terminal — borders, selection — uses an attribute
 * (dim, reverse) instead of a fixed colour.
 */
class Screen(var rows: Int, var cols: Int) {

    private var texts = Array(rows * cols) { " " }
    private var styles = Array(rows * cols) { Style.DEFAULT }
    private var last = Array(rows) { "" }
    private var lastCursor = ""

    /** Where the caret sits, when a text field has focus. */
    var cursorX: Int = 0
    var cursorY: Int = 0
    var cursorVisible: Boolean = false

    fun resize(newRows: Int, newCols: Int) {
        if (newRows == rows && newCols == cols) return
        rows = newRows
        cols = newCols
        texts = Array(rows * cols) { " " }
        styles = Array(rows * cols) { Style.DEFAULT }
        last = Array(rows) { "" }
        lastCursor = ""
    }

    fun clear() {
        for (i in texts.indices) {
            texts[i] = " "
            styles[i] = Style.DEFAULT
        }
        cursorVisible = false
    }

    private fun index(x: Int, y: Int): Int = y * cols + x

    private fun inside(x: Int, y: Int): Boolean = x >= 0 && y >= 0 && x < cols && y < rows

    /**
     * Writes [text] at a position, advancing by its display width.
     *
     * A double-width character occupies two cells: the character itself and a
     * continuation marker. Without the marker the grid and the terminal would
     * disagree about where the next column starts, and everything to the right
     * of a Chinese label would be one column off.
     */
    fun put(x: Int, y: Int, text: String, style: Style = Style.DEFAULT) {
        if (y < 0 || y >= rows) return
        var column = x
        var i = 0
        while (i < text.length) {
            val code = text.codePointAt(i)
            val chars = Character.charCount(code)
            val width = charWidth(code)
            i += chars
            if (width == 0) continue
            if (column + width > cols) break
            if (column >= 0) {
                val at = index(column, y)
                texts[at] = String(Character.toChars(code))
                styles[at] = style
                if (width == 2) {
                    val next = index(column + 1, y)
                    texts[next] = CONTINUATION
                    styles[next] = style
                }
            }
            column += width
        }
    }

    /** Writes [text] clipped to [width] columns. */
    fun text(x: Int, y: Int, text: String, style: Style = Style.DEFAULT, width: Int = cols - x) {
        if (width <= 0) return
        put(x, y, truncate(text, width), style)
    }

    /** Writes [text] right-aligned inside [width] columns. */
    fun right(x: Int, y: Int, text: String, style: Style = Style.DEFAULT, width: Int) {
        val clipped = truncate(text, width)
        put(x + width - displayWidth(clipped), y, clipped, style)
    }

    /** Writes [text] centred inside [width] columns. */
    fun center(x: Int, y: Int, text: String, style: Style = Style.DEFAULT, width: Int) {
        val clipped = truncate(text, width)
        val pad = (width - displayWidth(clipped)) / 2
        put(x + pad.coerceAtLeast(0), y, clipped, style)
    }

    fun fill(x: Int, y: Int, w: Int, h: Int, ch: String = " ", style: Style = Style.DEFAULT) {
        for (row in y until y + h) {
            for (column in x until x + w) {
                if (inside(column, row)) put(column, row, ch, style)
            }
        }
    }

    /**
     * Draws a rounded box with an optional title in its top border.
     *
     * The border is dim rather than a fixed grey: dim follows the terminal's
     * own foreground, so the box reads correctly on both a light and a dark
     * theme without a setting to choose between them.
     */
    fun box(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        style: Style = Style.BORDER,
        title: String = "",
        titleStyle: Style = Style.BORDER_TITLE,
    ) {
        if (w < 2 || h < 2) return
        val right = x + w - 1
        val bottom = y + h - 1
        put(x, y, "┌", style)
        put(right, y, "┐", style)
        put(x, bottom, "└", style)
        put(right, bottom, "┘", style)
        for (column in x + 1 until right) {
            put(column, y, "─", style)
            put(column, bottom, "─", style)
        }
        for (row in y + 1 until bottom) {
            put(x, row, "│", style)
            put(right, row, "│", style)
        }
        if (title.isNotEmpty() && w > 4) {
            val room = w - 4
            val label = truncate(title, room)
            put(x + 2, y, " $label ", titleStyle)
        }
    }

    fun hline(x: Int, y: Int, w: Int, style: Style = Style.BORDER) {
        for (column in x until x + w) put(column, y, "─", style)
    }

    /** Builds the escape stream for one row, ending with a reset and a clear-to-EOL. */
    private fun renderRow(y: Int): String {
        val sb = StringBuilder()
        var current: Style? = null
        for (x in 0 until cols) {
            val at = index(x, y)
            val cell = texts[at]
            if (cell == CONTINUATION) continue
            val style = styles[at]
            if (style != current) {
                sb.append(style.escape())
                current = style
            }
            sb.append(cell)
        }
        sb.append("\u001b[0m\u001b[K")
        return sb.toString()
    }

    /**
     * Sends only the rows that changed.
     *
     * A frame that changes one counter therefore costs one line, not the whole
     * screen — which is what keeps this usable over a slow SSH link. The cursor
     * is diffed the same way, so a frame with nothing to say writes nothing at
     * all.
     */
    fun flush(write: (String) -> Unit) {
        val sb = StringBuilder()
        for (y in 0 until rows) {
            val line = renderRow(y)
            if (line != last[y]) {
                sb.append("\u001b[").append(y + 1).append(";1H").append(line)
                last[y] = line
            }
        }
        val cursor = if (cursorVisible) {
            "\u001b[${cursorY + 1};${cursorX + 1}H\u001b[?25h"
        } else {
            "\u001b[?25l"
        }
        if (cursor != lastCursor) {
            sb.append(cursor)
            lastCursor = cursor
        }
        if (sb.isNotEmpty()) write(sb.toString())
    }

    /** Forces the next flush to repaint everything, after a resize or a resume. */
    fun invalidate() {
        last = Array(rows) { "" }
        lastCursor = ""
    }

    companion object {
        /** Marks the second cell of a double-width character. */
        private const val CONTINUATION = "\u0000"

        /**
         * Display width of one code point.
         *
         * This is the East Asian Width rule reduced to the ranges that actually
         * occur: a terminal renders a CJK character two columns wide, and a
         * layout that assumed one would misalign every label in this interface.
         */
        fun charWidth(code: Int): Int = when {
            code == 0 -> 0
            code < 32 || code == 0x7F -> 0
            code in 0x0300..0x036F -> 0
            code in 0x1100..0x115F -> 2
            code in 0x2E80..0x303E -> 2
            code in 0x3041..0x33FF -> 2
            code in 0x3400..0x4DBF -> 2
            code in 0x4E00..0x9FFF -> 2
            code in 0xA000..0xA4CF -> 2
            code in 0xAC00..0xD7A3 -> 2
            code in 0xF900..0xFAFF -> 2
            code in 0xFE30..0xFE6F -> 2
            code in 0xFF00..0xFF60 -> 2
            code in 0xFFE0..0xFFE6 -> 2
            code in 0x1F300..0x1F64F -> 2
            code in 0x1F900..0x1F9FF -> 2
            code in 0x20000..0x3FFFD -> 2
            else -> 1
        }

        fun displayWidth(text: String): Int {
            var total = 0
            var i = 0
            while (i < text.length) {
                val code = text.codePointAt(i)
                total += charWidth(code)
                i += Character.charCount(code)
            }
            return total
        }

        /** Cuts [text] to at most [width] columns, marking the cut with an ellipsis. */
        fun truncate(text: String, width: Int): String {
            if (width <= 0) return ""
            if (displayWidth(text) <= width) return text
            val sb = StringBuilder()
            var used = 0
            var i = 0
            while (i < text.length) {
                val code = text.codePointAt(i)
                val w = charWidth(code)
                if (used + w > width - 1) break
                sb.appendCodePoint(code)
                used += w
                i += Character.charCount(code)
            }
            return sb.append('…').toString()
        }

        /** Pads [text] on the right to exactly [width] columns. */
        fun pad(text: String, width: Int): String {
            val clipped = truncate(text, width)
            val gap = width - displayWidth(clipped)
            return if (gap <= 0) clipped else clipped + " ".repeat(gap)
        }
    }
}

/** One cell's appearance. */
data class Style(
    val fg: Int = -1,
    val bg: Int = -1,
    val bold: Boolean = false,
    val dim: Boolean = false,
    val reverse: Boolean = false,
    val underline: Boolean = false,
) {
    private var cached: String? = null

    /** The SGR sequence that selects this style, built once per instance. */
    fun escape(): String {
        cached?.let { return it }
        val sb = StringBuilder("\u001b[0")
        if (fg >= 0) sb.append(";38;5;").append(fg)
        if (bg >= 0) sb.append(";48;5;").append(bg)
        if (bold) sb.append(";1")
        if (dim) sb.append(";2")
        if (underline) sb.append(";4")
        if (reverse) sb.append(";7")
        sb.append('m')
        val text = sb.toString()
        cached = text
        return text
    }

    companion object {
        val DEFAULT = Style()
        val DIM = Style(dim = true)
        val BOLD = Style(bold = true)
        val BORDER = Style(dim = true)
        val BORDER_TITLE = Style(bold = true)

        /** Accent for the active tab and for values worth noticing. */
        val ACCENT = Style(fg = 39, bold = true)
        val OK = Style(fg = 35)
        val WARN = Style(fg = 214)
        val ERR = Style(fg = 203)

        /** Selection bar: reverse video reads correctly on any background. */
        val SELECTED = Style(reverse = true)
        val SELECTED_BOLD = Style(reverse = true, bold = true)
    }
}
