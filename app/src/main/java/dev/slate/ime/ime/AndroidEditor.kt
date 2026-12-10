package dev.slate.ime.ime

import android.os.SystemClock
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection

/** Selection may arrive inside an InputConnection call, or later as a batched acknowledgement. */
internal class CursorTracker(private var start: Int, private var end: Int) {
    private class Prediction(val caret: Int, val composingStart: Int?)
    private val expected = ArrayDeque<Prediction>()
    private var composingStart: Int? = null

    fun write(length: Int, composing: Boolean, edit: () -> Boolean): Boolean {
        val insertion = composingStart ?: minOf(start, end)
        return predict(
            if (insertion >= 0) insertion + length else null,
            insertion.takeIf { composing && length > 0 && it >= 0 }, edit
        )
    }

    fun finish() { composingStart = null }

    fun move(direction: Int, units: Int, select: (Int) -> Boolean): Boolean {
        if (start < 0 || end < 0) return false
        val target = when {
            start == end -> (start + direction * units).coerceAtLeast(0)
            direction < 0 -> minOf(start, end)
            else -> maxOf(start, end)
        }
        return predict(target, null) { select(target) }
    }

    fun suffixStart(length: Int): Int? = (end - length).takeIf { start == end && it >= 0 }

    fun replaceSuffix(oldLength: Int, newLength: Int, edit: () -> Boolean): Boolean =
        predict(suffixStart(oldLength)?.plus(newLength), null, edit)

    private fun predict(caret: Int?, anchor: Int?, edit: () -> Boolean): Boolean {
        val oldStart = start
        val oldEnd = end
        val oldAnchor = composingStart
        val prediction = caret?.let { Prediction(it, anchor) }
        if (prediction != null) {
            expected.addLast(prediction)
            start = prediction.caret
            end = prediction.caret
        }
        composingStart = anchor
        var applied = false
        try {
            applied = edit()
            return applied
        } finally {
            if (!applied) {
                if (prediction != null) expected.remove(prediction)
                start = oldStart
                end = oldEnd
                composingStart = oldAnchor
            } else if (expected.size > 64) {
                expected.removeFirst()
            }
        }
    }

    fun accepts(newStart: Int, newEnd: Int, candidateStart: Int = -1, candidateEnd: Int = -1): Boolean {
        if (start < 0 || end < 0) {
            start = newStart
            end = newEnd
            composingStart = candidateStart.takeIf { it >= 0 && candidateEnd == newEnd }
            return true
        }
        if (newStart == newEnd) {
            // Converting "nihao" to "你好" revisits caret 2. The composing span identifies which write was seen.
            val anchor = candidateStart.takeIf { it >= 0 && candidateEnd == newEnd }
            val exact = expected.indexOfFirst { it.caret == newEnd && it.composingStart == anchor }
            val index = if (exact >= 0 || candidateStart >= 0) exact else expected.indexOfFirst { it.caret == newEnd }
            if (index >= 0) {
                repeat(index + 1) { expected.removeFirst() }
                return true
            }
        }
        return newStart == start && newEnd == end
    }
}

internal class AndroidEditor(
    private val connection: InputConnection,
    private val info: EditorInfo,
    val cursor: CursorTracker
) : EditorPort {
    var active = true

    override fun compose(text: String): Boolean = active && cursor.write(text.length, text.isNotEmpty()) {
        if (text.isEmpty()) connection.commitText("", 1) else connection.setComposingText(text, 1)
    }

    override fun commit(text: String): Boolean = active && cursor.write(text.length, composing = false) {
        connection.commitText(text, 1)
    }

    override fun replaceSuffix(previous: String, replacement: String): Boolean {
        if (!active || previous.isEmpty() || !connection.getSelectedText(0).isNullOrEmpty()) return false
        if (connection.getTextBeforeCursor(previous.length, 0)?.toString() != previous) return false
        if (replacement.isEmpty()) return active && cursor.replaceSuffix(previous.length, 0) {
            connection.deleteSurroundingText(previous.length, 0)
        }
        val from = cursor.suffixStart(previous.length) ?: return false
        connection.beginBatchEdit()
        try {
            // Mark the checked word first. A rejected replacement leaves its original contents intact.
            if (!active || !connection.setComposingRegion(from, from + previous.length)) return false
            return active && cursor.replaceSuffix(previous.length, replacement.length) {
                connection.commitText(replacement, 1)
            }
        } finally {
            if (active) connection.finishComposingText()
            connection.endBatchEdit()
        }
    }

    override fun finishComposition() {
        if (active) {
            cursor.finish()
            connection.finishComposingText()
        }
    }

    override fun beforeCursor(length: Int): String =
        if (active) connection.getTextBeforeCursor(length, 0)?.toString().orEmpty() else ""

    override fun moveCursor(direction: Int) {
        if (!active) return
        val adjacent = if (direction < 0) connection.getTextBeforeCursor(2, 0)
            else connection.getTextAfterCursor(2, 0)
        val units = if (adjacent.isNullOrEmpty()) 0 else Character.charCount(
            if (direction < 0) Character.codePointBefore(adjacent, adjacent.length)
            else Character.codePointAt(adjacent, 0)
        )
        if (!cursor.move(direction, units) { connection.setSelection(it, it) }) {
            val key = if (direction < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        }
    }

    override fun deleteCharacter() {
        if (!active) return
        if (!connection.getSelectedText(0).isNullOrEmpty()) {
            commit("")
            return
        }
        val before = connection.getTextBeforeCursor(2, 0)
        val units = if (!before.isNullOrEmpty()) {
            Character.charCount(Character.codePointBefore(before, before.length))
        } else 0
        val deleted = cursor.replaceSuffix(units, 0) {
            connection.deleteSurroundingTextInCodePoints(1, 0) ||
                (active && units > 0 && connection.deleteSurroundingText(units, 0))
        }
        if (!deleted && active) {
            val now = SystemClock.uptimeMillis()
            connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL, 0))
            connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL, 0))
        }
    }

    override fun enter() {
        if (!active) return
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0) {
            val action = if (info.actionLabel != null && info.actionId != 0) info.actionId
                else info.imeOptions and EditorInfo.IME_MASK_ACTION
            if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED &&
                connection.performEditorAction(action)) return
        }
        commit("\n")
    }
}
