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
    val action: Boolean = false
)

class KeyboardLayout(val keys: List<KeyGeometry>) {
    fun hit(x: Float, y: Float): Int {
        for (i in keys.indices) if (keys[i].bounds.contains(x, y)) return i
        return -1
    }

    companion object {
        const val MODE = "MODE"
        const val SPACE = "SPACE"
        const val BACKSPACE = "BACKSPACE"
        const val ENTER = "ENTER"

        fun create(width: Int, height: Int, density: Float, symbols: Boolean): KeyboardLayout {
            if (width <= 0 || height <= 0) return KeyboardLayout(emptyList())
            val outer = min(density * 4f, width * .02f)
            val unit = (width - outer * 2f) / 10f
            val top = min(density * 4f, height * .02f)
            val rowHeight = (height - top * 2f) / 4f
            val insetX = min(density * 2f, unit * .1f)
            val insetY = min(density * 4f, rowHeight * .12f)
            val keys = ArrayList<KeyGeometry>(30)
            fun add(token: String, label: String, row: Int, start: Float, units: Float, action: Boolean = false) {
                val x = outer + start * unit
                val y = top + row * rowHeight
                val right = x + units * unit
                val bottom = y + rowHeight
                keys.add(KeyGeometry(token, label, TouchBounds(x, y, right, bottom),
                    TouchBounds(x + insetX, y + insetY, right - insetX, bottom - insetY),
                    Vec2((x + right) / (2f * width), (y + bottom) / (2f * height)), action))
            }
            val rows = if (symbols) arrayOf("1234567890", "@#¥%*-+()", "，。？！/:.")
                       else arrayOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
            for ((row, letters) in rows.withIndex()) {
                val offset = (10 - letters.length) * .5f
                for ((index, letter) in letters.withIndex()) {
                    val token = letter.toString()
                    add(token, token, row, offset + index, 1f)
                }
            }
            add(MODE, if (symbols) "ABC" else "123", 3, 0f, 1.75f, true)
            add(SPACE, "空格", 3, 1.75f, 4.5f)
            add(BACKSPACE, "退格", 3, 6.25f, 1.75f, true)
            add(ENTER, "回车", 3, 8f, 2f, true)
            return KeyboardLayout(keys)
        }
    }
}
