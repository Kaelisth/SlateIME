package dev.slate.ime.decoder

import kotlin.math.exp
import kotlin.math.ln

/**
 * Compose any number of lexicon syllables on a contact lattice. Only terminal
 * syllables at the very last contact can become a candidate.
 */
internal class SyllableBeam(
    private val keys: Map<Char, Vec2>,
    syllableFrequencies: Map<String, Int>,
    private val wordFrequencies: Map<String, Int>
) {
    private class Prefix(val letters: String) {
        val next = arrayOfNulls<Prefix>(26)
        var terminalCost = Float.NaN
    }

    private class State(val before: String, val open: Prefix, val cost: Float) {
        fun spelling() = if (before.isEmpty()) open.letters else "$before'${open.letters}"
    }

    private class Beam {
        val states = ArrayList<State>(WIDTH + 1)
        fun offer(before: String, open: Prefix, cost: Float) {
            if (states.size == WIDTH && states.last().cost <= cost) return
            // Retain alternative open syllables at this contact before spending the beam
            // on many earlier boundaries that now have exactly the same continuations.
            var same = 0
            for (i in states.indices) {
                if (states[i].open === open && states[i].before != before) {
                    same++
                    if (same == 4) {
                        if (states[i].cost <= cost) return
                        states.removeAt(i)
                        break
                    }
                }
            }
            var place = 0
            while (place < states.size && states[place].cost <= cost) {
                if (states[place].open === open && states[place].before == before) return
                place++
            }
            for (i in place until states.size) {
                if (states[i].open === open && states[i].before == before) {
                    states.removeAt(i)
                    break
                }
            }
            states.add(place, State(before, open, cost))
            if (states.size > WIDTH) states.removeAt(WIDTH)
        }
    }

    private val root = Prefix("")
    private val maxFrequency = (wordFrequencies.values.maxOrNull() ?: 1).coerceAtLeast(1)

    init {
        val maxSyllable = (syllableFrequencies.values.maxOrNull() ?: 1).coerceAtLeast(1)
        for ((text, frequency) in syllableFrequencies) {
            if (text.isEmpty() || text.any { it !in keys } || frequency <= 0) continue
            var current = root
            for (letter in text) {
                val index = letter - 'a'
                val child = current.next[index] ?: Prefix(current.letters + letter).also { current.next[index] = it }
                current = child
            }
            current.terminalCost = 0.53f + 0.12f * ln(maxSyllable.toFloat() / frequency)
        }
    }

    fun decode(path: List<Vec2>): List<PinyinCandidate> {
        val lattice = StrokeLattice(path, keys)
        val beams = Array(lattice.contacts.size) { Beam() }
        val finished = mutableMapOf<String, Float>()
        for ((i, contact) in lattice.contacts.withIndex()) {
            val letter = contact.letter - 'a'
            if (contact.sample == 0) root.next[letter]?.let { beams[i].offer("", it, 2f * contact.error) }
            for (state in beams[i].states) {
                val terminal = state.open.terminalCost.isFinite()
                val closed = if (terminal) state.spelling() else ""
                val closingCost = if (terminal) closeCost(state) else 0f
                if (contact.sample == lattice.lastSample) {
                    if (terminal && state.before.isNotEmpty()) {
                        val confidence = exp(-1.65f * (state.cost + closingCost).coerceAtLeast(0f) /
                            lattice.scoreScale)
                        finished[closed] = maxOf(confidence, finished[closed] ?: 0f)
                    }
                    continue
                }
                for (edge in lattice.edges[i]) {
                    val next = lattice.contacts[edge.target].letter - 'a'
                    val target = beams[edge.target]
                    val cost = state.cost + edge.cost
                    state.open.next[next]?.let { target.offer(state.before, it, cost) }
                    if (!terminal) continue
                    root.next[next]?.let { target.offer(closed, it, cost + closingCost) }
                    // Doubled letters across a boundary can occupy one physical key contact.
                    root.next[letter]?.next?.get(next)?.let {
                        target.offer(closed, it, cost + closingCost + 0.65f)
                    }
                }
            }
        }
        return finished.entries.sortedByDescending { it.value }.take(8).map { PinyinCandidate(it.key, it.value) }
    }

    private fun closeCost(state: State): Float {
        if (state.before.isEmpty()) return state.open.terminalCost
        var end = state.before.length
        var spelling = state.open.letters
        var bonus = 0f
        // A known two-to-four-syllable suffix informs ambiguous, almost straight gestures.
        repeat(3) {
            if (end > 0) {
                val split = state.before.lastIndexOf('\'', end - 1)
                spelling = state.before.substring(split + 1, end) + "'" + spelling
                val frequency = wordFrequencies[spelling]
                if (frequency != null) {
                    val strength = 1f - 0.09f * ln(maxFrequency.toFloat() / frequency)
                    bonus = maxOf(bonus, 0.84f * strength.coerceIn(0.15f, 1f))
                }
                end = split
            }
        }
        return state.open.terminalCost - bonus
    }

    private companion object {
        const val WIDTH = 32
    }
}
