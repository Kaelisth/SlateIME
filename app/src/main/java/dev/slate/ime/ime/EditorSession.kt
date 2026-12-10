package dev.slate.ime.ime

/** Lengths passed to the Android editor are UTF-16 code units. */
internal interface EditorPort {
    fun compose(text: String): Boolean
    fun commit(text: String): Boolean
    fun replaceSuffix(previous: String, replacement: String): Boolean
    fun deleteCharacter()
    fun enter()
}

internal data class Choices(val words: List<String> = emptyList(), val spelling: String = "")

internal class EditorSession(
    private val editor: EditorPort,
    private val chinese: Boolean,
    private val lookup: suspend (String) -> List<String>,
    private val render: (Choices) -> Unit
) {
    private var raw = ""
    private var choices = Choices()
    private var committedSwipe = ""
    var lastCommittedSwipeLength = 0
        private set

    suspend fun tap(key: String) {
        when (key) {
            "BACKSPACE" -> backspace()
            "SPACE" -> {
                if (raw.isNotEmpty()) {
                    acceptTyped()
                } else {
                    clear()
                    editor.commit(" ")
                }
            }
            "ENTER" -> {
                acceptTyped()
                editor.enter()
            }
            else -> {
                if (chinese && key.length == 1 && key[0] in 'a'..'z') {
                    if (raw.length >= 64) acceptTyped()
                    setRaw(raw + key)
                } else {
                    acceptTyped()
                    editor.commit(key)
                }
            }
        }
    }

    suspend fun swipe(decode: suspend () -> Choices) {
        if (!chinese) return
        val found = decode()
        val first = found.words.firstOrNull() ?: return
        acceptTyped()
        if (editor.commit(first)) {
            rememberSwipe(first)
            display(found)
        }
    }

    fun choose(word: String, shown: Choices) {
        // A tap on a strip that has since been replaced belongs to its original gesture.
        if (shown !== choices || word !in choices.words) return
        if (lastCommittedSwipeLength > 0) {
            if (editor.replaceSuffix(committedSwipe, word)) rememberSwipe(word) else clear()
        } else if (editor.commit(word)) {
            if (raw.isNotEmpty()) {
                raw = ""
                clear()
            } else {
                // The candidate strip was restored by a whole-word undo.
                rememberSwipe(word)
            }
        }
    }

    private suspend fun setRaw(value: String) {
        forgetSwipe()
        if (!editor.compose(value)) {
            raw = ""
            display(Choices())
            return
        }
        raw = value
        display(Choices(spelling = value))
        if (value.isNotEmpty()) display(Choices(lookup(value), value))
    }

    private suspend fun backspace() {
        if (raw.isNotEmpty()) {
            setRaw(raw.dropLast(1))
        } else if (lastCommittedSwipeLength > 0 && editor.replaceSuffix(committedSwipe, "")) {
            forgetSwipe()
            // Keep this exact strip so an alternative can be inserted immediately.
            render(choices)
        } else {
            clear()
            editor.deleteCharacter()
        }
    }

    private fun acceptTyped() {
        if (raw.isNotEmpty()) editor.commit(choices.words.firstOrNull() ?: raw)
        raw = ""
        clear()
    }

    private fun rememberSwipe(word: String) {
        committedSwipe = word
        lastCommittedSwipeLength = word.length
    }

    private fun forgetSwipe() {
        committedSwipe = ""
        lastCommittedSwipeLength = 0
    }

    private fun clear() {
        forgetSwipe()
        display(Choices())
    }

    private fun display(next: Choices) {
        choices = next
        render(next)
    }
}
