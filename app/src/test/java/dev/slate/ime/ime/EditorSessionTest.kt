package dev.slate.ime.ime

import dev.slate.ime.engine.WordCandidate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorSessionTest {
    private class MemoryEditor : EditorPort {
        var text = ""
        private var composingLength = 0
        var finishes = 0
        override fun beforeCursor(length: Int) = text.takeLast(length)
        override fun finishComposition() { finishes++; composingLength = 0 }
        override fun moveCursor(direction: Int) = Unit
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
    private var renders = 0
    private val session = EditorSession(port, InputLanguage.CHINESE, { raw ->
        val rows = when (raw) {
            "ni" -> listOf(WordCandidate("你", 2), WordCandidate("泥", 2))
            "ma" -> listOf(WordCandidate("吗", 2))
            "nijintianzenmeyang" -> listOf(WordCandidate("你今天怎么样", raw.length),
                WordCandidate("你今天", "nijintian".length))
            "zenmeyang" -> listOf(WordCandidate("怎么样", raw.length))
            else -> emptyList()
        }
        Choices(rows, raw, raw)
    }, { if (it.endsWith("你")) listOf("好", "今天") else emptyList() }, { display = it; renders++ })
    private val hello = Choices.words(listOf("你好", "拟好"), "nihao")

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
        session.choose("你好", display)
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

    @Test fun secondCandidateCommitsAndClearsRawAndSpan() = runBlocking {
        for (letter in "ni") session.tap(letter.toString())
        assertEquals(2, renders)
        session.choose("泥", display)
        assertEquals("泥", port.text)
        assertEquals("", session.rawPinyin)
        assertEquals(1, port.finishes)
        assertEquals(Choices(), display)
    }

    @Test fun prefixChoiceCommitsOnlyItsConsumedRange() = runBlocking {
        for (letter in "nijintianzenmeyang") session.tap(letter.toString())
        session.choose("你今天", display)
        assertEquals("你今天zenmeyang", port.text)
        assertEquals("zenmeyang", session.rawPinyin)
        assertEquals(listOf("怎么样"), display.words)
        session.choose("怎么样", display)
        assertEquals("你今天怎么样", port.text)
        assertEquals("", session.rawPinyin)
        assertEquals(Choices(), display)
    }

    @Test fun enterCommitsLiteralAndOnlyTheNextEnterPerformsAnAction() = runBlocking {
        for (letter in "ni") session.tap(letter.toString())
        session.tap("ENTER")
        assertEquals("ni", port.text)
        assertEquals("", session.rawPinyin)
        assertEquals(Choices(), display)
        assertEquals(1, port.finishes)
        session.tap("ENTER")
        assertEquals("ni\n", port.text)
    }

    @Test fun predictionsReplaceTheConvertedStripAndCanBeCommitted() = runBlocking {
        session.tap("n"); session.tap("i"); session.tap("SPACE")
        assertTrue(display.prediction)
        assertEquals(listOf("好", "今天"), display.words)
        session.choose("今天", display)
        assertEquals("你今天", port.text)
        assertEquals("", session.rawPinyin)
        session.tap("n"); session.tap("i"); session.tap("SPACE")
        session.startSwipe()
        assertEquals(Choices(), display)
    }

    @Test fun twoCompleteSwipesKeepBothWordsAndUndoOnlyTheSecond() = runBlocking {
        session.swipe { Choices.words(listOf("你今天")) }
        session.swipe { Choices.words(listOf("怎么样", "怎样")) }
        assertEquals("你今天怎么样", port.text)
        session.choose("怎样", display)
        assertEquals("你今天怎样", port.text)
        session.tap("BACKSPACE")
        assertEquals("你今天", port.text)
        assertEquals(listOf("怎么样", "怎样"), display.words)
    }

    @Test fun englishGlidesSeparateWordsAndAttachPunctuation() = runBlocking {
        session.changeLanguage(InputLanguage.ENGLISH)
        session.swipe { Choices.words(listOf("Hello")) }
        session.tap(",")
        session.swipe { Choices.words(listOf("world", "word")) }
        session.choose("world", display)
        session.tap("!")
        assertEquals("Hello, world!", port.text)
        session.tap("H"); session.tap("i")
        assertEquals("Hello, world! Hi", port.text)
    }

    @Test fun explicitSeparatorIsOnlyInsertedIntoAnActiveChineseReading() = runBlocking {
        session.tap("SEPARATOR")
        assertEquals("", port.text)
        session.tap("x"); session.tap("i")
        session.tap("SEPARATOR"); session.tap("SEPARATOR")
        session.tap("a"); session.tap("n")
        assertEquals("xi'an", session.rawPinyin)
        session.tap("ENTER")
        assertEquals("xi'an", port.text)
    }

    @Test fun coldLookupDoesNotBlockFastTypingAndSpaceUsesOnlyTheLatestQuery() = runBlocking {
        val oldStarted = CompletableDeferred<Unit>()
        val oldRelease = CompletableDeferred<Unit>()
        val latestStarted = CompletableDeferred<Unit>()
        val latestRelease = CompletableDeferred<Unit>()
        val rendered = mutableListOf<Choices>()
        val started = mutableListOf<String>()
        val raw = "nijintianzenmeyang"
        val typing = EditorSession(port, InputLanguage.CHINESE, { query ->
            started.add(query)
            when (query) {
                "n" -> {
                    oldStarted.complete(Unit)
                    // Simulate CPU work that has already begun and cannot stop immediately.
                    withContext(NonCancellable) { oldRelease.await() }
                }
                raw -> { latestStarted.complete(Unit); latestRelease.await() }
            }
            Choices(listOf(WordCandidate(if (query == raw) "你今天怎么样" else "旧", query.length)), query, query)
        }, { emptyList() }, rendered::add, this)
        try {
            withTimeout(3000) {
                typing.tap("n")
                oldStarted.await()
                for (key in raw.drop(1)) typing.tap(key.toString())
                assertEquals(raw, port.text)
                latestStarted.await()
                val space = launch { typing.tap("SPACE") }
                yield()
                assertFalse(space.isCompleted)
                assertEquals(raw, port.text)
                latestRelease.complete(Unit)
                space.join()
                assertEquals("你今天怎么样", port.text)
                assertEquals(Choices(), rendered.last())
                typing.swipe { Choices.words(listOf("明天")) }
                val second = Choices.words(listOf("见", "件"))
                typing.swipe { second }
                oldRelease.complete(Unit)
                yield()
                assertEquals(listOf("n", raw), started)
                assertEquals(listOf(raw), rendered.map { it.query }.filter { it.isNotEmpty() })
                assertEquals(second, rendered.last())
                assertEquals("你今天怎么样明天见", port.text)
                typing.tap("BACKSPACE")
                assertEquals("你今天怎么样明天", port.text)
            }
        } finally {
            oldRelease.complete(Unit)
            latestRelease.complete(Unit)
        }
    }

    @Test fun predictionAndBackspaceEachReplaceTheStripInOnePublication() = runBlocking {
        val release = Channel<Unit>(Channel.UNLIMITED)
        val rendered = mutableListOf<Choices>()
        val typing = EditorSession(port, InputLanguage.CHINESE, { raw ->
            release.receive()
            val word = if (raw == "ni") "你" else "嗯"
            Choices(listOf(WordCandidate(word, raw.length)), raw, raw)
        }, { listOf("今天") }, rendered::add, this)
        typing.swipe { hello }
        typing.choose("你好", rendered.last())
        val prediction = rendered.last()
        assertTrue(prediction.prediction)
        val beforeTyping = rendered.size

        typing.tap("n")
        yield()
        typing.choose("今天", prediction)
        assertEquals("你好n", port.text)
        assertEquals(beforeTyping, rendered.size)
        release.send(Unit); yield()
        assertEquals(listOf("n"), rendered.drop(beforeTyping).map { it.query })

        typing.tap("i")
        release.send(Unit); yield()
        val longer = rendered.last()
        assertEquals("ni", longer.query)
        val beforeBackspace = rendered.size
        typing.tap("BACKSPACE")
        yield()
        typing.choose("你", longer)
        assertEquals("你好n", port.text)
        assertEquals(beforeBackspace, rendered.size)
        release.send(Unit); yield()
        assertEquals(listOf("n"), rendered.drop(beforeBackspace).map { it.query })
    }

    @Test fun backspaceAndLiteralEnterRunWhileCandidateWorkIsBlocked() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val began = CompletableDeferred<Unit>()
        val results = mutableListOf<Choices>()
        val typing = EditorSession(port, InputLanguage.CHINESE, { raw ->
            began.complete(Unit)
            withContext(NonCancellable) { release.await() }
            Choices(listOf(WordCandidate("旧", raw.length)), raw, raw)
        }, { emptyList() }, results::add, this)
        try {
            withTimeout(3000) {
                typing.tap("n"); typing.tap("i"); began.await()
                typing.tap("h"); typing.tap("BACKSPACE")
                assertEquals("ni", port.text)
                typing.tap("ENTER")
                assertEquals("ni", port.text)
                assertEquals("", typing.rawPinyin)
                typing.tap("ENTER")
                assertEquals("ni\n", port.text)
            }
        } finally { release.complete(Unit) }
        yield()
        assertTrue(results.all { it.items.isEmpty() })
    }

    @Test fun selectingVisiblePrefixKeepsNewerLettersAndDropsItsObsoleteQuery() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val inFlight = CompletableDeferred<Unit>()
        val log = mutableListOf<Choices>()
        val typing = EditorSession(port, InputLanguage.CHINESE, { query ->
            if (query == "nihao") {
                inFlight.complete(Unit)
                withContext(NonCancellable) { release.await() }
            }
            val word = mapOf("ni" to "你", "hao" to "好")[query] ?: "旧"
            Choices(listOf(WordCandidate(word, query.length)), query, query)
        }, { emptyList() }, log::add, this)
        try {
            withTimeout(3000) {
                typing.tap("n"); typing.tap("i"); yield()
                val prefix = log.last()
                for (key in "hao") typing.tap(key.toString())
                inFlight.await()
                typing.choose("你", prefix)
                assertEquals("你hao", port.text)
                typing.tap("SPACE")
                assertEquals("你好", port.text)
            }
        } finally { release.complete(Unit) }
        yield()
        assertFalse(log.any { it.query == "nihao" })
    }

    @Test fun stoppedSessionCannotPublishAfterEditorSwitch() = runBlocking {
        val child = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val release = CompletableDeferred<Unit>()
        val began = CompletableDeferred<Unit>()
        val results = mutableListOf<Choices>()
        val typing = EditorSession(port, InputLanguage.CHINESE, { raw ->
            began.complete(Unit)
            withContext(NonCancellable) { release.await() }
            Choices(listOf(WordCandidate("旧", raw.length)), raw, raw)
        }, { emptyList() }, results::add, child)
        try {
            withTimeout(3000) { typing.tap("n"); began.await() }
        } finally {
            child.cancel()
            release.complete(Unit)
        }
        child.coroutineContext[Job]!!.join()
        assertTrue(results.isEmpty())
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
        val typing = EditorSession(reentrant, InputLanguage.CHINESE, {
            Choices(if (it == "nihao") listOf(WordCandidate("你好", it.length)) else emptyList(), it, it)
        }, { emptyList() }, { display = it })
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
        val plain = EditorSession(port, InputLanguage.DIRECT, { error("plain input looked up") },
            { error("plain field predicted") }, {})
        plain.tap("n")
        plain.swipe { error("plain input decoded") }
        plain.tap("1")
        assertEquals("n1", port.text)
    }
}
