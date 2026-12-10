package dev.slate.ime.ui

enum class KeyboardPanel { LETTERS, NUMBERS, SYMBOLS }
enum class LetterCase { LOWER, INITIAL, CAPS }

enum class SymbolCategory(val title: String, val symbols: List<String>) {
    COMMON("常用", listOf("，", "。", "？", "！", "、", "：", "；", "…", "“", "”", "（", "）", "《", "》", "——", "·", "@", "#", "¥", "%", "+", "-", "/", "&")),
    CHINESE("中文标点", listOf("，", "。", "、", "；", "：", "？", "！", "……", "“", "”", "‘", "’", "（", "）", "《", "》", "〈", "〉", "【", "】", "『", "』", "「", "」", "—", "——", "·", "～", "〔", "〕", "﹏", "‧")),
    ENGLISH("英文符号", (33..126).map(Int::toChar).filterNot(Char::isLetterOrDigit).map(Char::toString)),
    MATH("数学运算", listOf("+", "−", "×", "÷", "=", "≠", "≈", "±", "<", ">", "≤", "≥", "√", "∛", "∞", "π", "%", "‰", "°", "∠", "∑", "∏", "∫", "∆", "∈", "∉", "∩", "∪", "∝", "∵", "∴", "⊥", "²", "³", "½", "¼")),
    BRACKETS("括号序号", listOf("(", ")", "[", "]", "{", "}", "（", "）", "【", "】", "〔", "〕", "〈", "〉", "《", "》", "①", "②", "③", "④", "⑤", "⑥", "⑦", "⑧", "⑨", "⑩", "Ⅰ", "Ⅱ", "Ⅲ", "Ⅳ", "Ⅴ", "Ⅵ", "⑴", "⑵", "⑶", "⑷"));

    val pages get() = (symbols.size + PAGE_SIZE - 1) / PAGE_SIZE
    companion object { const val PAGE_SIZE = 24 }
}

class KeyboardPanels(chinese: Boolean = true) {
    var chinese = chinese
        private set
    var panel = KeyboardPanel.LETTERS
        private set
    var letterCase = LetterCase.LOWER
        private set
    var category = SymbolCategory.COMMON
        private set
    var page = 0
        private set
    var locked = false
        private set
    private var symbolOrigin = KeyboardPanel.LETTERS
    private var shiftTap = -1000L

    fun setChinese(enabled: Boolean) {
        chinese = enabled
        letterCase = LetterCase.LOWER
        shiftTap = -1000L
    }

    fun setNumbers(enabled: Boolean) {
        panel = if (enabled) KeyboardPanel.NUMBERS else KeyboardPanel.LETTERS
        letterCase = LetterCase.LOWER
        shiftTap = -1000L
    }

    fun navigate(token: String, time: Long): Boolean {
        when (token) {
            KeyboardLayout.NUMBERS -> setNumbers(true)
            KeyboardLayout.SYMBOLS -> {
                if (panel != KeyboardPanel.SYMBOLS) symbolOrigin = panel
                panel = KeyboardPanel.SYMBOLS
            }
            KeyboardLayout.RETURN -> panel = if (panel == KeyboardPanel.SYMBOLS) symbolOrigin else KeyboardPanel.LETTERS
            KeyboardLayout.SHIFT -> {
                letterCase = when {
                    letterCase == LetterCase.CAPS -> LetterCase.LOWER
                    letterCase == LetterCase.INITIAL && time - shiftTap in 0..350 -> LetterCase.CAPS
                    letterCase == LetterCase.INITIAL -> LetterCase.LOWER
                    else -> LetterCase.INITIAL
                }
                shiftTap = time
            }
            KeyboardLayout.LOCK -> locked = !locked
            KeyboardLayout.PAGE -> page = (page + 1) % category.pages
            else -> {
                val selected = SymbolCategory.entries.firstOrNull { it.name == token } ?: return false
                category = selected
                page = 0
            }
        }
        return true
    }

    fun toggleCaps() {
        letterCase = if (letterCase == LetterCase.CAPS) LetterCase.LOWER else LetterCase.CAPS
    }

    fun afterText(letter: Boolean): Boolean {
        if (panel == KeyboardPanel.SYMBOLS && !locked) {
            panel = symbolOrigin
            return true
        }
        if (letter && !chinese && letterCase == LetterCase.INITIAL) {
            letterCase = LetterCase.LOWER
            return true
        }
        return false
    }
}
