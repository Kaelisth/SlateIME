package dev.slate.ime.engine

import dev.slate.ime.decoder.PinyinCandidate
import kotlin.math.ln

class LocalPinyinEngine(private val lexicon: Lexicon) : PinyinEngine {
    private val syllables = lexicon.syllableFrequencies
    private val longestSyllable = syllables.keys.maxOfOrNull { it.length } ?: 0
    private val maxLogFrequency = ln(lexicon.highestFrequency.toDouble())

    override fun candidates(pinyin: List<PinyinCandidate>): List<String> {
        val results = mutableMapOf<String, Double>()
        for ((spelling, confidence) in pinyin) {
            if (spelling.isEmpty() || !confidence.isFinite() || confidence <= 0f) continue
            val pathScore = ln(confidence.coerceAtMost(1f).toDouble())
            val direct = lexicon.entries[spelling]
            if (direct != null) {
                for (entry in direct) {
                    val score = pathScore + lexicalWeight(entry.frequency)
                    results[entry.word] = maxOf(score, results[entry.word] ?: Double.NEGATIVE_INFINITY)
                }
            } else {
                val parts = segment(spelling) ?: continue
                val (word, weight) = compose(parts)
                results[word] = maxOf(pathScore + weight, results[word] ?: Double.NEGATIVE_INFINITY)
            }
        }
        return results.entries.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }
            .thenBy { it.key }).take(12).map { it.key }
    }

    /** Viterbi over legal syllables. A split incurs a cost so a strong full reading wins ties. */
    fun segment(pinyin: String): List<String>? {
        if (pinyin.isEmpty() || pinyin.any { it !in 'a'..'z' }) return null
        val scores = DoubleArray(pinyin.length + 1) { Double.NEGATIVE_INFINITY }
        val previous = IntArray(scores.size)
        scores[0] = 0.0
        for (start in pinyin.indices) {
            if (!scores[start].isFinite()) continue
            for (end in start + 1..minOf(pinyin.length, start + longestSyllable)) {
                val frequency = syllables[pinyin.substring(start, end)] ?: continue
                val score = scores[start] + lexicalWeight(frequency) - 0.50
                if (score > scores[end]) {
                    scores[end] = score
                    previous[end] = start
                }
            }
        }
        if (!scores.last().isFinite()) return null
        var end = pinyin.length
        val parts = mutableListOf<String>()
        while (end > 0) {
            val start = previous[end]
            parts.add(pinyin.substring(start, end))
            end = start
        }
        parts.reverse()
        return parts
    }

    private fun compose(parts: List<String>): Pair<String, Double> {
        val scores = DoubleArray(parts.size + 1) { Double.NEGATIVE_INFINITY }
        val previous = IntArray(scores.size)
        val chosen = arrayOfNulls<String>(scores.size)
        scores[0] = 0.0
        for (start in parts.indices) {
            val spelling = StringBuilder()
            for (i in start until parts.size) {
                spelling.append(parts[i])
                if (spelling.length > lexicon.longestSpelling) break
                val entry = lexicon.entries[spelling.toString()]?.firstOrNull() ?: continue
                val score = scores[start] + lexicalWeight(entry.frequency) - 0.45
                if (score > scores[i + 1]) {
                    scores[i + 1] = score
                    previous[i + 1] = start
                    chosen[i + 1] = entry.word
                }
            }
        }
        var end = parts.size
        val words = mutableListOf<String>()
        while (end > 0) {
            words.add(checkNotNull(chosen[end]))
            end = previous[end]
        }
        return words.asReversed().joinToString("") to scores.last()
    }

    private fun lexicalWeight(frequency: Int) = 0.045 * (ln(frequency.toDouble()) - maxLogFrequency)
}
