package dev.slate.ime.ime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorSessionTest {
    private class MemoryEditor : EditorPort {
        var text = ""
        private var composingLength = 0
        override fun compose(text: String): Boolean {
            this.text = this.text.dropLast(composingLength) + text
            composingLength = text.length
            return true
        }
        override fun commit(text: String): Boolean {
            compose(text)
            composingLength = 0
            return true
        }
        override fun replaceSuffix(previous: String, replacement: String): Boolean {
            if (!text.endsWith(previous)) return false
            text = text.dropLast(previous.length) + replacement
            return true
        }
        override fun deleteCharacter() {
            if (text.isNotEmpty()) text = text.substring(0, text.offsetByCodePoints(text.length, -1))
        }
        override fun enter() { commit("\n") }
    }

    private val port = MemoryEditor()
    private var display = Choices()
    private val session = EditorSession(port, true, { raw ->
        when (raw) {
            "ni" -> listOf("你", "泥")
            "ma" -> listOf("吗")
            else -> emptyList()
        }
    }, { display = it })
    private val hello = Choices(listOf("你好", "拟好"), "nihao")

    @Test fun alternatingTapSwipeTapPreservesBothBoundaries() = runBlocking {
        session.tap("n")
        session.tap("i")
        session.swipe { hello }
        session.tap("m")
        session.tap("a")
        session.tap("SPACE")
        assertEquals("你你好吗", port.text)
        assertEquals(0, session.lastCommittedSwipeLength)
    }

    @Test fun alternativeReplacesWholeSwipeAndUndoRestoresItsCandidates() = runBlocking {
        port.commit("在")
        session.swipe { hello }
        session.choose("拟好", display)
        assertEquals("在拟好", port.text)
        assertEquals(2, session.lastCommittedSwipeLength)
        session.tap("BACKSPACE")
        assertEquals("在", port.text)
        assertEquals(hello, display)
        session.choose("你好", display)
        assertEquals("在你好", port.text)
        session.tap("BACKSPACE")
        session.tap("BACKSPACE")
        assertEquals("", port.text)
        assertEquals(Choices(), display)
    }

    @Test fun cursorOrHostEditCannotDeleteAnUnrelatedWord() = runBlocking {
        session.swipe { hello }
        port.text = "这里🚗"
        session.tap("BACKSPACE")
        assertEquals("这里", port.text)
        assertEquals(0, session.lastCommittedSwipeLength)
    }

    @Test fun delayedCandidateClickCannotAlterNewComposition() = runBlocking {
        session.swipe { hello }
        val old = display
        session.tap("n")
        session.choose("拟好", old)
        assertEquals("你好n", port.text)
        session.tap("BACKSPACE")
        assertEquals("你好", port.text)
    }

    @Test fun selectionTrackerAcceptsBatchedRepliesAndDetectsManualMoves() {
        val cursor = CursorTracker(4, 6)
        cursor.write(1, true) { true }
        cursor.write(2, true) { true }
        cursor.write(1, false) { true }
        cursor.write(2, false) { true }
        assertTrue(cursor.accepts(6, 6))
        assertTrue(cursor.accepts(7, 7))
        assertFalse(cursor.accepts(1, 1))
        assertFalse(cursor.accepts(5, 7))
    }

    @Test fun sameProcessComposingAndCommitCanCallBackBeforeReturning() = runBlocking {
        val tracker = CursorTracker(0, 0)
        val reentrant = object : EditorPort by port {
            override fun compose(text: String): Boolean = tracker.write(text.length, true) {
                port.compose(text)
                assertTrue(tracker.accepts(port.text.length, port.text.length, 0, port.text.length))
                true
            }
            override fun commit(text: String): Boolean = tracker.write(text.length, false) {
                port.commit(text)
                assertTrue(tracker.accepts(port.text.length, port.text.length))
                true
            }
        }
        val typing = EditorSession(reentrant, true, { if (it == "nihao") listOf("你好") else emptyList() },
            { display = it })
        for (key in "nihao") typing.tap(key.toString())
        assertEquals("nihao", display.spelling)
        assertEquals(listOf("你好"), display.words)
        typing.tap("SPACE")
        assertEquals("你好", port.text)
        assertFalse(tracker.accepts(1, 1))
        assertTrue(tracker.replaceSuffix(2, 0) { tracker.accepts(0, 0) })
    }

    @Test fun rejectedEditsRestoreThePreviousCaretAndComposingAnchor() {
        val cursor = CursorTracker(7, 7)
        assertTrue(cursor.write(2, true) { cursor.accepts(9, 9, 7, 9) })
        assertFalse(cursor.write(4, false) { false })
        assertFalse(cursor.accepts(11, 11))
        assertTrue(cursor.write(3, true) { cursor.accepts(10, 10, 7, 10) })
        assertFalse(cursor.replaceSuffix(3, 0) { false })
        assertFalse(cursor.accepts(7, 7))
        assertTrue(cursor.accepts(10, 10))
    }

    @Test fun coalescedChineseCommitDiscardsOldPinyinCaretPositions() {
        val cursor = CursorTracker(0, 0)
        for (length in 1..5) cursor.write(length, true) { true }
        cursor.write(2, false) { true }
        assertTrue(cursor.accepts(2, 2, -1, -1))
        assertFalse(cursor.accepts(4, 4, -1, -1))
    }

    @Test fun initiallyUnknownSelectionLearnsTheReportedComposingRange() {
        val cursor = CursorTracker(-1, -1)
        assertTrue(cursor.write(1, true) { cursor.accepts(9, 9, 8, 9) })
        assertTrue(cursor.write(2, true) { cursor.accepts(10, 10, 8, 10) })
        assertFalse(cursor.accepts(8, 8))
    }

    @Test fun passwordFieldSkipsDecodingAndComposition() = runBlocking {
        val plain = EditorSession(port, false, { error("plain input looked up") }, {})
        plain.tap("n")
        plain.swipe { error("plain input decoded") }
        plain.tap("1")
        assertEquals("n1", port.text)
    }
}
