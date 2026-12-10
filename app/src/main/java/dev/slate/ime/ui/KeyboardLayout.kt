package dev.slate.ime.ui

import dev.slate.ime.decoder.Vec2
import dev.slate.ime.input.TouchBounds
import kotlin.math.min

data class KeyGeometry(
    val token: String,
    val label: String,
    val bounds: TouchBounds,
    val face: TouchBounds,
    val center: Vec2,
    val action: Boolean = false,
    val secondary: String = "",
    val selected: Boolean = false
) {
    val letter get() = token.length == 1 && token[0] in 'a'..'z'
}

class KeyboardLayout(val keys: List<KeyGeometry>) {
    fun hit(x: Float, y: Float): Int {
        for (i in keys.indices) if (keys[i].bounds.contains(x, y)) return i
        return -1
    }

    companion object {
        const val NUMBERS = "NUMBERS"
        const val SYMBOLS = "SYMBOLS"
        const val SHIFT = "SHIFT"
        const val SPACE = "SPACE"
        const val BACKSPACE = "BACKSPACE"
        const val ENTER = "ENTER"
        const val LANGUAGE = "LANGUAGE"
        const val SEPARATOR = "SEPARATOR"
        const val RETURN = "RETURN"
        const val LOCK = "LOCK"
        const val PAGE = "PAGE"

        fun create(width: Int, height: Int, density: Float, symbols: Boolean): KeyboardLayout =
            create(width, height, density, KeyboardPanels().apply { setNumbers(symbols) })

        fun create(width: Int, height: Int, density: Float, panels: KeyboardPanels): KeyboardLayout {
            if (width <= 0 || height <= 0) return KeyboardLayout(emptyList())
            val grid = KeyGrid(width, height, density)
            when (panels.panel) {
                KeyboardPanel.LETTERS -> grid.letters(panels)
                KeyboardPanel.NUMBERS -> grid.numbers()
                KeyboardPanel.SYMBOLS -> grid.symbols(panels)
            }
            return KeyboardLayout(grid.keys)
        }
    }
}

private class KeyGrid(private val width: Int, private val height: Int, density: Float) {
    val keys = ArrayList<KeyGeometry>(36)
    private val outer = min(density * 4f, width * .02f)
    private val top = min(density * 4f, height * .02f)
    private val unit = (width - outer * 2f) / 10f
    private val row = (height - top * 2f) / 4f
    private val insetX = min(density * 2f, unit * .1f)
    private val insetY = min(density * 3f, row * .1f)

    private fun add(token: String, label: String, x: Float, y: Float, w: Float, h: Float = 1f,
                    action: Boolean = false, secondary: String = "", selected: Boolean = false) {
        val l = outer + x * unit
        val t = top + y * row
        val r = outer + (x + w) * unit
        val b = top + (y + h) * row
        keys += KeyGeometry(token, label, TouchBounds(l, t, r, b),
            TouchBounds(l + insetX, t + insetY, r - insetX, b - insetY),
            Vec2((l + r) / (2 * width), (t + b) / (2 * height)), action, secondary, selected)
    }

    fun letters(panels: KeyboardPanels) {
        val rows = arrayOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        val hints = arrayOf("1234567890", "~!@#%“”*?", "()-_:;、")
        for ((y, letters) in rows.withIndex()) {
            val offset = (10 - letters.length) * .5f
            for ((i, ch) in letters.withIndex()) {
                val label = if (panels.chinese || panels.letterCase != LetterCase.LOWER) ch.uppercase() else ch.toString()
                add(ch.toString(), label, offset + i, y.toFloat(), 1f, secondary = hints[y][i].toString())
            }
        }
        if (panels.chinese) add(KeyboardLayout.SEPARATOR, "分词", 0f, 2f, 1.5f, action = true)
        else add(KeyboardLayout.SHIFT, if (panels.letterCase == LetterCase.CAPS) "Caps" else "Shift",
            0f, 2f, 1.5f, action = true, selected = panels.letterCase != LetterCase.LOWER)
        add(KeyboardLayout.BACKSPACE, "退格", 8.5f, 2f, 1.5f, action = true)
        val comma = if (panels.chinese) "，" else ","
        val stop = if (panels.chinese) "。" else "."
        add(KeyboardLayout.SYMBOLS, "符", 0f, 3f, 1.05f, action = true)
        add(KeyboardLayout.NUMBERS, "123", 1.05f, 3f, 1.2f, action = true)
        add(comma, comma, 2.25f, 3f, 1f)
        add(KeyboardLayout.SPACE, "空格", 3.25f, 3f, 2.85f)
        add(stop, stop, 6.1f, 3f, 1f)
        add(KeyboardLayout.LANGUAGE, "中/英", 7.1f, 3f, 1.35f, action = true)
        add(KeyboardLayout.ENTER, "回车", 8.45f, 3f, 1.55f, action = true)
    }

    fun numbers() {
        val shortcuts = arrayOf("+", "−", "/", KeyboardLayout.RETURN)
        val right = arrayOf(KeyboardLayout.BACKSPACE, KeyboardLayout.SYMBOLS, KeyboardLayout.SPACE, KeyboardLayout.ENTER)
        val labels = arrayOf("退格", "符", "空格", "回车")
        val cells = arrayOf("1", "2", "3", "4", "5", "6", "7", "8", "9", ".", "0", "00")
        for (r in 0..3) {
            val shortcut = shortcuts[r]
            add(if (r == 1) "-" else shortcut, if (r == 3) "返回" else shortcut, 0f, r.toFloat(), 1.85f, action = true)
            for (c in 0..2) {
                val value = cells[r * 3 + c]
                add(value, value, 1.85f + 2.1f * c, r.toFloat(), 2.1f)
            }
            add(right[r], labels[r], 8.15f, r.toFloat(), 1.85f, action = true)
        }
    }

    fun symbols(panels: KeyboardPanels) {
        for ((i, item) in SymbolCategory.entries.withIndex()) {
            add(item.name, item.title, i * 2f, 0f, 2f, .66f, true, selected = item == panels.category)
        }
        val values = panels.category.symbols
        val offset = panels.page * SymbolCategory.PAGE_SIZE
        for (i in 0 until min(SymbolCategory.PAGE_SIZE, values.size - offset)) {
            val value = values[offset + i]
            add(value, value, (i % 8) * 1.25f, .66f + (i / 8) * .86f, 1.25f, .86f)
        }
        val y = 3.24f
        add(KeyboardLayout.RETURN, "返回", 0f, y, 2f, .76f, true)
        add(KeyboardLayout.NUMBERS, "123", 2f, y, 1.5f, .76f, true)
        val pages = panels.category.pages
        if (pages > 1) add(KeyboardLayout.PAGE, "${panels.page + 1}/$pages ›", 3.5f, y, 2f, .76f, true)
        val lockX = if (pages > 1) 5.5f else 3.5f
        add(KeyboardLayout.LOCK, if (panels.locked) "已锁定" else "锁定", lockX, y, 8f - lockX, .76f, true, selected = panels.locked)
        add(KeyboardLayout.BACKSPACE, "退格", 8f, y, 2f, .76f, true)
    }
}
