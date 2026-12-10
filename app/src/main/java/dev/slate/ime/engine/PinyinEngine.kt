package dev.slate.ime.engine

import dev.slate.ime.decoder.PinyinCandidate
import java.io.Reader

data class WordCandidate(val text: String, val consumed: Int)

/** All entry points run on the IME decoding dispatcher. Consumed counts the raw input, separators included. */
fun interface PinyinEngine {
    fun candidates(pinyin: List<PinyinCandidate>): List<String>
    fun lookup(raw: String): List<WordCandidate> =
        candidates(listOf(PinyinCandidate(raw, 1f))).map { WordCandidate(it, raw.length) }
    fun predict(context: String): List<String> = emptyList()
    fun displaySpelling(raw: String): String = raw
}

class PhrasePairs private constructor(private val followers: Map<String, Map<String, Int>>) {
    private val lengths = followers.keys.map(String::length).distinct().sortedDescending()
    private val common = buildMap<String, Long> {
        for (entries in followers.values) for ((word, frequency) in entries) {
            put(word, (get(word) ?: 0L) + frequency)
        }
    }.entries.sortedByDescending { it.value }.take(10).map { it.key } + listOf("的", "了", "也", "是", "在", "和")

    fun predict(context: String): List<String> {
        if (context.isEmpty() || Character.UnicodeScript.of(context.codePointBefore(context.length)) !=
            Character.UnicodeScript.HAN) return emptyList()
        val words = linkedSetOf<String>()
        for (length in lengths) {
            if (length > context.length) continue
            followers[context.takeLast(length)]?.let { words.addAll(it.keys) }
        }
        for (word in common) {
            if (words.size >= 6) break
            words.add(word)
        }
        return words.take(10)
    }

    internal fun extendHistory(previous: String, word: String): String {
        val limit = lengths.firstOrNull() ?: return ""
        return if (word.length >= limit) word.takeLast(limit) else previous.takeLast(limit - word.length) + word
    }

    internal fun weight(context: String, word: String): Int {
        for (length in lengths) {
            if (length <= context.length) followers[context.takeLast(length)]?.get(word)?.let { return it }
        }
        return 0
    }

    companion object {
        val EMPTY = PhrasePairs(emptyMap())
        fun read(reader: Reader): PhrasePairs {
            val rows = mutableMapOf<String, MutableMap<String, Int>>()
            reader.buffered().useLines { lines ->
                lines.forEach { line ->
                    if (line.isBlank() || line.startsWith('#')) return@forEach
                    val parts = line.split('\t')
                    if (parts.size != 3) return@forEach
                    val frequency = parts[2].toIntOrNull() ?: return@forEach
                    if (frequency <= 0 || parts[0].isBlank() || parts[1].isBlank()) return@forEach
                    val next = rows.getOrPut(parts[0]) { mutableMapOf() }
                    next[parts[1]] = maxOf(frequency, next[parts[1]] ?: 0)
                }
            }
            return PhrasePairs(rows.mapValues { (_, map) ->
                map.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                    .associate { it.key to it.value }
            })
        }
    }
}
