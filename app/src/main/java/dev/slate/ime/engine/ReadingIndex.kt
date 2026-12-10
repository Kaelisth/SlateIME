package dev.slate.ime.engine

import kotlin.math.ln

/** The same syllable trie accepts full, abbreviated and partially typed readings. */
internal class ReadingIndex(lexicon: Lexicon) {
    internal data class Hit(val word: String, val end: Int, val score: Double, val abbreviated: Boolean)
    internal data class Matches(val edges: List<Hit>, val completions: List<Hit>)

    private class Rated(val word: String, val score: Double, val length: Int)
    private class Node(val syllable: String) {
        val branches = mutableMapOf<Char, MutableList<Node>>()
        val terms = mutableListOf<Rated>()
        val descendants = mutableListOf<Rated>()

        fun child(part: String): Node {
            val branch = branches.getOrPut(part.first()) { mutableListOf() }
            return branch.firstOrNull { it.syllable == part } ?: Node(part).also(branch::add)
        }
    }

    private val root = Node("")

    init {
        val max = ln(lexicon.highestFrequency.toDouble())
        for (entry in lexicon.entries.values.flatten().sortedByDescending { it.frequency }) {
            val rated = Rated(entry.word, 0.57 * (ln(entry.frequency.toDouble()) - max), entry.syllables.size)
            var node = root
            for (part in entry.syllables) {
                if (node !== root && node.descendants.size < 16) node.descendants.add(rated)
                node = node.child(part)
            }
            node.terms.add(rated)
        }
    }

    fun matches(raw: String, start: Int, shortcuts: Boolean, complete: Boolean, locked: IntArray?): Matches {
        val edges = mutableListOf<Hit>()
        val extras = mutableListOf<Hit>()

        fun visit(node: Node, at: Int, depth: Int, cost: Double, abbreviated: Boolean) {
            for (entry in node.terms) edges.add(Hit(entry.word, at, entry.score - cost, abbreviated))
            if (at == raw.length) {
                if (complete && (depth > 1 || !abbreviated || raw.length == 1)) {
                    for (entry in node.descendants) {
                        extras.add(Hit(entry.word, at, entry.score - cost - .7 * (entry.length - depth), abbreviated))
                    }
                }
                return
            }

            val branch = node.branches[raw[at]] ?: return
            fun step(child: Node, count: Int, penalty: Double) {
                var end = at + count
                if (end < raw.length && raw[end] == '\'') end++
                visit(child, end, depth + 1, cost + penalty, abbreviated || penalty > 0)
            }
            for (child in branch) {
                val syllable = child.syllable
                val end = locked?.get(at) ?: 0
                if (end > at) {
                    if (syllable.length == end - at && raw.startsWith(syllable, at)) step(child, syllable.length, 0.0)
                    continue
                }
                if (raw.startsWith(syllable, at)) step(child, syllable.length, 0.0)
                if (shortcuts && syllable.length > 1 && syllable[0] !in "aeiouv") {
                    step(child, 1, 1.25)
                    if (syllable.length > 2 && syllable[1] == 'h' && at + 1 < raw.length && raw[at + 1] == 'h') {
                        step(child, 2, 1.0)
                    }
                }
                val remaining = raw.length - at
                if (complete && remaining < syllable.length && raw.regionMatches(at, syllable, 0, remaining)) {
                    val penalty = cost + .85 + .22 * (syllable.length - remaining)
                    for (entry in child.terms.take(8)) {
                        extras.add(Hit(entry.word, raw.length, entry.score - penalty, abbreviated))
                    }
                    for (entry in child.descendants) {
                        extras.add(Hit(entry.word, raw.length,
                            entry.score - penalty - .7 * (entry.length - depth - 1), abbreviated))
                    }
                }
            }
        }
        visit(root, start, 0, 0.0, false)
        return Matches(edges, extras)
    }
}
