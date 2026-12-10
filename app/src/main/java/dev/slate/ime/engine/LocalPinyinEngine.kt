package dev.slate.ime.engine

import dev.slate.ime.decoder.PinyinCandidate
import kotlin.math.ln

class LocalPinyinEngine(
    lexicon: Lexicon,
    private val pairs: PhrasePairs = PhrasePairs.EMPTY
) : PinyinEngine {
    private val index = ReadingIndex(lexicon)
    private val syllables = lexicon.syllableFrequencies
    private val longestSyllable = syllables.keys.maxOfOrNull(String::length) ?: 0
    private val logMax = ln(lexicon.highestFrequency.toDouble())

    private data class Path(val text: String, val score: Double, val terms: Int, val supportedJoins: Int, val lastLength: Int)
    private data class Option(val choice: WordCandidate, val score: Double)

    override fun predict(context: String): List<String> = pairs.predict(context)

    override fun lookup(raw: String): List<WordCandidate> {
        val input = normalize(raw) ?: return emptyList()
        if (input.length <= RICH_SEARCH_LIMIT) return lookupWindow(input)
        val sentence = longSentence(input, shortcuts = false) ?: longSentence(input, shortcuts = true)
            ?: return lookupWindow(input.take(RICH_SEARCH_LIMIT))
        val head = sentence.prefixes.lastOrNull { it.consumed <= RICH_SEARCH_LIMIT }?.consumed
            ?: index.matches(input, 0, shortcuts = false, complete = false, locked = explicitSyllables(input))
                .edges.asSequence().map { it.end }.filter { it <= RICH_SEARCH_LIMIT }.maxOrNull()
        val alternatives = head?.let { lookupWindow(input.substring(0, it)) }.orEmpty()
        return (listOf(sentence.result.choice) + sentence.prefixes.asReversed() + alternatives).distinctBy { it.text }
    }

    private fun lookupWindow(window: String): List<WordCandidate> {
        val lattice = search(window, typed = true)
        val full = lattice.full()
        val extra = lattice.completions.sortedByDescending(Option::score)
        val leading = if (lattice.direct.isEmpty()) ranked(full + extra) else full
        val prefixes = lattice.prefixes(leading.firstOrNull()?.choice?.text)
        val result = linkedMapOf<String, WordCandidate>()
        fun add(options: List<Option>) {
            for ((choice, _) in options) {
                val old = result[choice.text]
                if (old == null || (old.consumed < window.length && choice.consumed == window.length)) {
                    result[choice.text] = choice
                }
            }
        }
        // Reserve visible slots for an early commit, even when an exact spelling has many homophones.
        add(leading.take(5))
        add(extra.take(2))
        add(prefixes.take(5))
        add(full)
        add(extra.take(20))
        add(prefixes)
        val visible = result.values.take(64).toMutableList()
        val included = visible.mapTo(mutableSetOf()) { it.text }
        for (term in full) if (included.add(term.choice.text)) visible.add(term.choice)
        return visible
    }

    override fun candidates(pinyin: List<PinyinCandidate>): List<String> {
        val merged = mutableMapOf<String, Double>()
        for ((raw, confidence) in pinyin) {
            val spelling = normalize(raw) ?: continue
            if (!confidence.isFinite() || confidence <= 0) continue
            val geometry = ln(confidence.coerceAtMost(1f).toDouble())
            // A swipe always commits a complete decoding and never consumes a typed prefix.
            val options = if (spelling.length <= RICH_SEARCH_LIMIT) search(spelling, typed = false).full()
            else listOfNotNull(longSentence(spelling, shortcuts = false)?.result)
            for (option in options) {
                val lexical = (.045 / .57) * (option.score + 1.65)
                merged.merge(option.choice.text, geometry + lexical, ::maxOf)
            }
        }
        return merged.entries.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }
            .thenBy { it.key }).map { it.key }
    }

    private data class Sentence(val result: Option, val prefixes: List<WordCandidate>)

    // Beyond the interactive N-best window, carry only the winning predecessor at each offset.
    // Prefixes and the entire output are materialized once, after reaching the final raw letter.
    private fun longSentence(raw: String, shortcuts: Boolean): Sentence? {
        val previous = IntArray(raw.length + 1)
        val chosen = arrayOfNulls<String>(previous.size)
        val history = arrayOfNulls<String>(previous.size)
        val scores = DoubleArray(previous.size) { Double.NEGATIVE_INFINITY }
        val locked = explicitSyllables(raw)
        scores[0] = 0.0
        history[0] = ""
        for (start in raw.indices) {
            val context = history[start] ?: continue
            for (edge in index.matches(raw, start, shortcuts, complete = false, locked).edges) {
                val pair = pairs.weight(context, edge.word)
                val score = scores[start] + edge.score - 1.65 + pairScore(pair)
                if (score <= scores[edge.end]) continue
                scores[edge.end] = score
                previous[edge.end] = start
                chosen[edge.end] = edge.word
                history[edge.end] = pairs.extendHistory(context, edge.word)
            }
            history[start] = null
        }
        if (chosen.last() == null) return null

        val ends = ArrayList<Int>()
        var at = raw.length
        while (at > 0) {
            ends.add(at)
            at = previous[at]
        }
        val prefixes = mutableListOf<WordCandidate>()
        val text = buildString {
            for (i in ends.indices.reversed()) {
                val end = ends[i]
                append(checkNotNull(chosen[end]))
                if (prefixes.size < 3 && end < raw.length) prefixes.add(WordCandidate(toString(), end))
            }
        }
        return Sentence(Option(WordCandidate(text, raw.length), scores.last()), prefixes)
    }

    private fun pairScore(frequency: Int) = if (frequency > 0) .19 * ln(1.0 + frequency) else 0.0

    private inner class Lattice(val raw: String) {
        val beams = Array(raw.length + 1) { mutableListOf<Path>() }
        val direct = mutableListOf<Option>()
        val completions = mutableListOf<Option>()
        val first = mutableListOf<Option>()

        fun full(): List<Option> {
            val options = direct.toMutableList()
            val final = beams.last()
            val best = final.firstOrNull()?.score ?: Double.NEGATIVE_INFINITY
            for ((i, path) in final.withIndex()) {
                if (path.terms < 2 || path.score < best - 2.0) continue
                // Keep the best unseen sentence. Alternative joins need contextual evidence:
                // unigram frequency alone would suggest substitutions such as 泥今天怎么样.
                if ((i > 0 || direct.isNotEmpty()) && path.supportedJoins < path.terms - 1) continue
                options.add(Option(WordCandidate(path.text, raw.length), path.score))
            }
            return ranked(options)
        }

        fun prefixes(leadingText: String?): List<Option> {
            val target = leadingText ?: beams.reversed().firstNotNullOfOrNull { it.firstOrNull()?.text }
                ?: return emptyList()
            val cuts = mutableListOf<Option>()
            for (end in raw.length - 1 downTo 1) {
                val path = beams[end].firstOrNull { it.text.length < target.length && target.startsWith(it.text) }
                    ?: continue
                if (path.terms == 1 || path.lastLength > 1 || path.supportedJoins > 0) {
                    cuts.add(Option(WordCandidate(path.text, end), path.score))
                }
            }
            // Only offer homophones at a boundary belonging to the leading interpretation.
            // Cutting ni'hao after ha would display 你哈 and leave an unrelated final o.
            val boundaries = cuts.mapTo(mutableSetOf()) { it.choice.consumed }
            return (cuts + ranked(first.filter { it.choice.consumed in boundaries })).distinctBy { it.choice.text }
        }
    }

    private fun ranked(options: List<Option>): List<Option> =
        options.sortedWith(compareByDescending<Option> { it.score }.thenBy { it.choice.text }).distinctBy { it.choice.text }

    private fun search(raw: String, typed: Boolean): Lattice {
        val lattice = Lattice(raw)
        lattice.beams[0].add(Path("", 0.0, 0, 0, 0))
        val fullReading = typed && raw.length > 1 && segment(raw) != null
        val locked = explicitSyllables(raw)
        for (at in raw.indices) {
            val from = lattice.beams[at]
            if (from.isEmpty() || raw[at] == '\'') continue
            val matches = index.matches(raw, at, shortcuts = typed, complete = typed && at == 0, locked = locked)
            // An intact reading may also spell an abbreviation (ban → 班 or b'an → 保安).
            // Do not assemble a long sequence of single initials when the actual syllables already parse.
            val edges = if (!fullReading) matches.edges else matches.edges.mapNotNull { hit ->
                when {
                    !hit.abbreviated -> hit
                    hit.word.codePointCount(0, hit.word.length) == 1 -> null
                    else -> hit.copy(score = hit.score - 2.0)
                }
            }
            if (at == 0) {
                for (edge in edges) {
                    val option = Option(WordCandidate(edge.word, edge.end), edge.score - 1.65)
                    if (edge.end == raw.length) lattice.direct.add(option)
                    else lattice.first.add(option)
                }
                for (edge in matches.completions) {
                    lattice.completions.add(Option(WordCandidate(edge.word, raw.length), edge.score - 1.65))
                }
            }
            for ((end, group) in edges.groupBy { it.end }) {
                val bestEdges = group.sortedByDescending { it.score }.distinctBy { it.word }.take(BEAM)
                val bucket = lattice.beams[end]
                for (path in from) for (edge in bestEdges) {
                    val frequency = if (path.terms == 0) 0 else pairs.weight(path.text, edge.word)
                    val context = pairScore(frequency)
                    val score = path.score + edge.score - 1.65 + context
                    val text = path.text + edge.word
                    val existing = bucket.indexOfFirst { it.text == text }
                    if (existing >= 0 && bucket[existing].score >= score) continue
                    if (existing >= 0) bucket.removeAt(existing)
                    if (bucket.size >= BEAM && score <= bucket.last().score) continue
                    val insert = bucket.indexOfFirst { it.score < score }.let { if (it < 0) bucket.size else it }
                    val supported = path.supportedJoins + (if (frequency > 0) 1 else 0)
                    bucket.add(insert, Path(text, score, path.terms + 1, supported, edge.word.length))
                    if (bucket.size > BEAM) bucket.removeAt(bucket.lastIndex)
                }
            }
        }
        return lattice
    }

    // A legal unit explicitly delimited by the writer is atomic, including for partial commits.
    private fun explicitSyllables(raw: String): IntArray? {
        if ('\'' !in raw) return null
        val ends = IntArray(raw.length)
        var start = 0
        for (part in raw.split('\'')) {
            if (part in syllables) ends[start] = start + part.length
            start += part.length + 1
        }
        return ends
    }

    /** Syllable-only Viterbi. An apostrophe must be a boundary on every path. */
    fun segment(pinyin: String): List<String>? {
        val raw = normalize(pinyin) ?: return null
        val scores = DoubleArray(raw.length + 1) { Double.NEGATIVE_INFINITY }
        val previous = IntArray(scores.size)
        val chosen = arrayOfNulls<String>(scores.size)
        scores[0] = 0.0
        for (start in raw.indices) {
            if (!scores[start].isFinite()) continue
            for (stop in start + 1..minOf(raw.length, start + longestSyllable)) {
                val part = raw.substring(start, stop)
                val f = syllables[part] ?: continue
                val end = if (stop < raw.length && raw[stop] == '\'') stop + 1 else stop
                val score = scores[start] + .045 * (ln(f.toDouble()) - logMax) - .5
                if (score > scores[end]) {
                    scores[end] = score
                    previous[end] = start
                    chosen[end] = part
                }
            }
        }
        if (!scores.last().isFinite()) return null
        val parts = mutableListOf<String>()
        var end = raw.length
        while (end > 0) {
            parts.add(checkNotNull(chosen[end]))
            end = previous[end]
        }
        return parts.asReversed()
    }

    override fun displaySpelling(raw: String): String {
        val segmented = segment(raw)?.joinToString("'") ?: return raw
        return if (raw.endsWith('\'') || raw.endsWith('’')) "$segmented'" else segmented
    }

    private fun normalize(raw: String): String? {
        if (raw.isEmpty()) return null
        val value = raw.lowercase(java.util.Locale.ROOT).replace('’', '\'').replace('ü', 'v')
        return value.takeIf { it[0] != '\'' && "''" !in it && it.all { c -> c in 'a'..'z' || c == '\'' } }
    }

    private companion object {
        const val BEAM = 8
        const val RICH_SEARCH_LIMIT = 256
    }
}
