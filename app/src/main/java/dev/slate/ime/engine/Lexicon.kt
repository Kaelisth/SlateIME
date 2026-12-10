package dev.slate.ime.engine

import java.io.Reader

data class Lexeme(val word: String, val frequency: Int, val syllables: List<String> = emptyList())

class Lexicon private constructor(val entries: Map<String, List<Lexeme>>) {
    val syllableFrequencies: Map<String, Int> = entries.mapNotNull { (spelling, entries) ->
        entries.firstOrNull { it.word.codePointCount(0, it.word.length) == 1 }?.let { spelling to it.frequency }
    }.toMap()
    internal val highestFrequency = entries.values.maxOfOrNull { it.first().frequency } ?: 1

    companion object {
        fun read(reader: Reader): Lexicon {
            val groups = mutableMapOf<String, MutableMap<String, Lexeme>>()
            reader.buffered().useLines { lines ->
                lines.forEach { line ->
                    if (line.isBlank() || line.startsWith('#')) return@forEach
                    val fields = line.split('\t')
                    if (fields.size != 3) return@forEach
                    val (spelling, word, rawFrequency) = fields
                    val parts = spelling.replace('’', '\'').split('\'')
                    val frequency = rawFrequency.toIntOrNull()
                    if (frequency == null || frequency <= 0 || word.isBlank() ||
                        parts.any { s -> s.isEmpty() || s.any { it !in 'a'..'z' } }) return@forEach
                    val readings = groups.getOrPut(parts.joinToString("")) { mutableMapOf() }
                    val old = readings[word]
                    if (old == null || frequency > old.frequency) readings[word] = Lexeme(word, frequency, parts)
                }
            }
            val singles = mutableMapOf<String, MutableSet<String>>()
            for ((spelling, entries) in groups) {
                for (word in entries.keys) if (word.codePointCount(0, word.length) == 1) {
                    singles.getOrPut(spelling) { mutableSetOf() }.add(word)
                }
            }
            val longest = singles.keys.maxOfOrNull(String::length) ?: 0
            return Lexicon(groups.mapValues { (spelling, entries) ->
                entries.values.map { entry ->
                    if (entry.syllables.size > 1 || entry.word.codePointCount(0, entry.word.length) == 1) entry
                    else entry.copy(syllables = inferReading(spelling, entry.word, singles, longest))
                }.sortedWith(compareByDescending<Lexeme> { it.frequency }.thenBy { it.word })
            })
        }

        // Old TSV rows contain no separators. Prefer the reading attested for the character
        // in this position. A missing single-character entry can still use a legal syllable.
        private fun inferReading(
            spelling: String, word: String, singles: Map<String, Set<String>>, longest: Int
        ): List<String> {
            val chars = word.codePoints().toArray()
            if (chars.size > spelling.length) return listOf(spelling)
            data class Match(val value: Int, val parts: List<String>)
            var layer = mapOf(0 to Match(0, emptyList()))
            for (cp in chars) {
                val char = String(Character.toChars(cp))
                val next = mutableMapOf<Int, Match>()
                for ((start, path) in layer) for (end in start + 1..minOf(spelling.length, start + longest)) {
                    val part = spelling.substring(start, end)
                    val readings = singles[part] ?: continue
                    val value = path.value + if (char in readings) 1 else 0
                    if (value > (next[end]?.value ?: -1)) next[end] = Match(value, path.parts + part)
                }
                layer = next
            }
            return layer[spelling.length]?.parts ?: listOf(spelling)
        }
    }
}
