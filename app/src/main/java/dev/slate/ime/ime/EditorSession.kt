package dev.slate.ime.ime

import dev.slate.ime.engine.WordCandidate

/** Positions and consumed prefixes use the editor's UTF-16 convention. */
internal interface EditorPort {
    fun compose(text: String): Boolean
    fun commit(text: String): Boolean
    fun finishComposition()
    fun replaceSuffix(previous: String, replacement: String): Boolean
    fun beforeCursor(length: Int): String
    fun deleteCharacter()
    fun moveCursor(direction: Int)
    fun enter()
}

internal enum class InputLanguage { CHINESE, ENGLISH, DIRECT }

internal data class Choices(
    val items: List<WordCandidate> = emptyList(),
    val spelling: String = "",
    val query: String = "",
    val prediction: Boolean = false
) {
    val words = items.map { it.text }

    companion object {
        fun words(words: List<String>, spelling: String = "", prediction: Boolean = false) =
            Choices(words.map { WordCandidate(it, 0) }, spelling, prediction = prediction)
    }
}

internal class EditorSession(
    private val editor: EditorPort,
    private var language: InputLanguage,
    private val lookup: suspend (String) -> Choices,
    private val predict: suspend (String) -> List<String>,
    private val render: (Choices) -> Unit
) {
    var rawPinyin = ""
        private set
    private var choices = Choices()
    private data class Stroke(
        val word: String, val prefix: String, val options: Choices, val composing: Boolean
    ) {
        val inserted get() = prefix + word
    }
    private var stroke: Stroke? = null
    private var undone: Stroke? = null
    val lastCommittedSwipeLength: Int get() = stroke?.inserted?.length ?: 0
    private var contextTail = ""
    private var autoSpace = false

    suspend fun changeLanguage(next: InputLanguage) {
        if (language == next) return
        if (!finishPending()) return
        language = next
        contextTail = ""
        autoSpace = false
        display(Choices())
    }

    fun startSwipe() {
        if (choices.prediction) display(Choices())
    }

    suspend fun tap(key: String) {
        when (key) {
            "BACKSPACE" -> backspace()
            "SPACE" -> when {
                rawPinyin.isNotEmpty() -> selectTyped(choices.items.firstOrNull() ?: WordCandidate(rawPinyin, rawPinyin.length))
                stroke?.composing == true && language == InputLanguage.CHINESE -> {
                    if (confirmStroke()) showPredictions()
                }
                else -> insertLiteral(" ")
            }
            "ENTER" -> {
                if (rawPinyin.isNotEmpty()) {
                    if (editor.commit(rawPinyin)) {
                        rawPinyin = ""
                        editor.finishComposition()
                    } else return
                } else if (stroke?.composing == true) {
                    if (!confirmStroke()) return
                } else {
                    editor.enter()
                }
                abandonUndo()
                autoSpace = false
                contextTail = ""
                display(Choices())
            }
            "SEPARATOR" -> if (rawPinyin.isNotEmpty() && !rawPinyin.endsWith('\'')) setRaw(rawPinyin + "'")
            "CURSOR_LEFT", "CURSOR_RIGHT" -> {
                if (!finishPending()) return
                editor.moveCursor(if (key == "CURSOR_LEFT") -1 else 1)
                contextTail = ""
                autoSpace = false
                display(Choices())
            }
            else -> if (language == InputLanguage.CHINESE && key.length == 1 && key[0] in 'a'..'z') {
                if (!finishPreviousStroke()) return
                setRaw(rawPinyin + key)
            } else insertLiteral(key)
        }
    }

    /** Keep the first swipe result in the host composing span. Alternatives can replace it with
     * commitText even in editors that do not support setting an arbitrary composing region. */
    suspend fun swipe(decode: suspend () -> Choices) {
        if (language == InputLanguage.DIRECT) return
        startSwipe()
        val found = decode()
        val first = found.words.firstOrNull() ?: return
        if (!finishPending()) return
        val prefix = if (language == InputLanguage.ENGLISH && needsWordSpace()) " " else ""
        val inserted = prefix + first
        val composing = editor.compose(inserted)
        if (!composing && !editor.commit(inserted)) return
        stroke = Stroke(first, prefix, found, composing)
        autoSpace = language == InputLanguage.ENGLISH
        display(found)
    }

    suspend fun choose(word: String, shown: Choices) {
        val selected = shown.items.firstOrNull { it.text == word } ?: return
        if (shown != choices) {
            // A new letter may already be queued when the user taps the still-visible strip.
            if (shown.query.isEmpty() || !rawPinyin.startsWith(shown.query)) return
            selectTyped(selected)
            return
        }
        when {
            rawPinyin.isNotEmpty() -> selectTyped(selected)
            shown.prediction -> {
                abandonUndo()
                if (editor.commit(word)) {
                    editor.finishComposition()
                    remember(word)
                    showPredictions()
                }
            }
            else -> {
                val previous = stroke ?: undone ?: return
                val replacement = previous.prefix + word
                val ok = when {
                    undone != null || previous.composing -> editor.commit(replacement)
                    previous.word == word -> true
                    else -> editor.replaceSuffix(previous.inserted, replacement)
                }
                if (!ok) return
                editor.finishComposition()
                undone = null
                stroke = previous.copy(word = word, composing = false)
                autoSpace = language == InputLanguage.ENGLISH
                remember(word)
                showPredictions()
            }
        }
    }

    private suspend fun selectTyped(selected: WordCandidate) {
        if (selected.consumed !in 1..rawPinyin.length) return
        val rest = rawPinyin.drop(selected.consumed).trimStart('\'')
        if (!editor.commit(selected.text)) return
        editor.finishComposition()
        rawPinyin = ""
        remember(selected.text)
        if (rest.isEmpty()) showPredictions() else setRaw(rest)
    }

    private suspend fun setRaw(value: String) {
        if (!editor.compose(value)) return
        rawPinyin = value
        if (value.isEmpty()) {
            editor.finishComposition()
            display(Choices())
        } else {
            display(lookup(value))
        }
    }

    private suspend fun backspace() {
        if (rawPinyin.isNotEmpty()) {
            setRaw(rawPinyin.dropLast(1))
            return
        }
        val previous = stroke
        if (previous != null) {
            val ok = if (previous.composing) editor.commit("") else editor.replaceSuffix(previous.inserted, "")
            if (ok) {
                editor.finishComposition()
                stroke = null
                undone = previous
                if (!previous.composing) contextTail = contextTail.removeSuffix(previous.word)
                autoSpace = false
                display(previous.options)
                return
            }
        }
        abandonUndo()
        autoSpace = false
        contextTail = ""
        editor.deleteCharacter()
        display(Choices())
    }

    private fun needsWordSpace(): Boolean {
        val last = editor.beforeCursor(1).lastOrNull() ?: return autoSpace
        return last.isLetterOrDigit() || last in ".,!?;:)]"
    }

    private fun insertLiteral(key: String) {
        if (!finishPending()) return
        val separate = language == InputLanguage.ENGLISH && autoSpace &&
            key.firstOrNull()?.isLetterOrDigit() == true
        if (editor.commit((if (separate) " " else "") + key)) {
            autoSpace = language == InputLanguage.ENGLISH && key in listOf(".", ",", "!", "?", ";", ":")
        }
        contextTail = ""
        display(Choices())
    }

    private fun confirmStroke(): Boolean {
        val previous = stroke ?: return true
        if (!previous.composing) return true
        if (!editor.commit(previous.inserted)) return false
        editor.finishComposition()
        stroke = previous.copy(composing = false)
        remember(previous.word)
        return true
    }

    private fun finishPreviousStroke(): Boolean {
        if (!confirmStroke()) return false
        abandonUndo()
        return true
    }

    private fun finishPending(): Boolean {
        if (rawPinyin.isNotEmpty()) {
            // Switching mode or starting another word confirms the entire existing buffer.
            val text = choices.items.firstOrNull { it.consumed == rawPinyin.length }?.text ?: rawPinyin
            if (!editor.commit(text)) return false
            editor.finishComposition()
            rawPinyin = ""
            remember(text)
        }
        return finishPreviousStroke()
    }

    private fun abandonUndo() {
        stroke = null
        undone = null
    }

    private fun remember(word: String) { contextTail = (contextTail + word).takeLast(16) }

    private suspend fun showPredictions() {
        val next = if (language == InputLanguage.CHINESE) predict(contextTail) else emptyList()
        display(if (next.isEmpty()) Choices() else Choices.words(next, prediction = true))
    }

    private fun display(next: Choices) {
        choices = next
        render(next)
    }
}
