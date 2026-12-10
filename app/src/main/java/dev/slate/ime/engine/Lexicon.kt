package dev.slate.ime.engine

import java.io.Reader

data class Lexeme(val word: String, val frequency: Int)

class Lexicon private constructor(val entries: Map<String, List<Lexeme>>) {
    // Single-character readings also form the legal syllable inventory.
    val syllableFrequencies: Map<String, Int> = entries.mapNotNull { (pinyin, readings) ->
        readings.firstOrNull { it.word.codePointCount(0, it.word.length) == 1 }
            ?.let { pinyin to it.frequency }
    }.toMap()

    internal val longestSpelling = entries.keys.maxOf { it.length }
    internal val highestFrequency = entries.values.maxOf { it.first().frequency }

    companion object {
        fun read(reader: Reader): Lexicon {
            val groups = mutableMapOf<String, MutableMap<String, Int>>()
            reader.buffered().useLines { lines ->
                lines.forEachIndexed { index, line ->
                    if (line.isBlank() || line.startsWith('#')) return@forEachIndexed
                    val fields = line.split('\t')
                    require(fields.size == 3) { "Invalid TSV row ${index + 1}" }
                    val (pinyin, word, rawFrequency) = fields
                    val frequency = rawFrequency.toIntOrNull()
                    require(pinyin.isNotEmpty() && pinyin.all { it in 'a'..'z' } &&
                        word.isNotBlank() && frequency != null && frequency > 0
                    ) { "Invalid lexicon entry at row ${index + 1}" }
                    val readings = groups.getOrPut(pinyin) { mutableMapOf() }
                    readings[word] = maxOf(frequency, readings[word] ?: 0)
                }
            }
            require(groups.isNotEmpty()) { "Empty lexicon" }
            return Lexicon(groups.mapValues { (_, readings) ->
                readings.map { (word, frequency) -> Lexeme(word, frequency) }
                    .sortedWith(compareByDescending<Lexeme> { it.frequency }.thenBy { it.word })
            })
        }
    }
}
