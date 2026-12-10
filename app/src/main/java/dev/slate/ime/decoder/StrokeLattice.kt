package dev.slate.ime.decoder

import kotlin.math.ceil
import kotlin.math.sqrt

/** Ordered places on the stroke at which a key could have been intended. */
internal class StrokeLattice(vertices: List<Vec2>, keys: Map<Char, Vec2>) {
    class Contact(val sample: Int, val letter: Char, val error: Float)
    class Edge(val target: Int, val cost: Float)

    private val samples: List<Vec2>
    private val step: Float
    private val landmarks: FloatArray
    val contacts: List<Contact>
    val edges: Array<List<Edge>>
    val scoreScale: Float get() = (step * samples.lastIndex / 3.1f + 1f).coerceAtLeast(2f)
    val lastSample: Int get() = samples.lastIndex

    init {
        val arc = FloatArray(vertices.size)
        for (i in 1 until vertices.size) arc[i] = arc[i - 1] + distance(vertices[i], vertices[i - 1])
        val length = arc.last()
        val intervals = ceil(length / 0.19f).toInt().coerceIn(1, 1600)
        step = (length / intervals).coerceAtLeast(0.0001f)
        var segment = 1
        samples = List(intervals + 1) { i ->
            val position = i * step
            while (segment < vertices.lastIndex && arc[segment] < position) segment++
            val start = (segment - 1).coerceAtMost(vertices.lastIndex)
            val end = segment.coerceAtMost(vertices.lastIndex)
            val delta = arc[end] - arc[start]
            val t = if (delta > 0f) ((position - arc[start]) / delta).coerceIn(0f, 1f) else 0f
            interpolate(vertices[start], vertices[end], t)
        }
        landmarks = findLandmarks(vertices, arc)
        contacts = findContacts(keys)
        edges = Array(contacts.size) { outgoing(it) }
    }

    private fun findLandmarks(vertices: List<Vec2>, arc: FloatArray): FloatArray {
        val marks = FloatArray(samples.size)
        val look = (0.76f / step).toInt().coerceAtLeast(1)
        val bend = FloatArray(samples.size)
        for (i in look until samples.size - look) {
            val before = samples[i - look]
            val point = samples[i]
            val after = samples[i + look]
            val dot = (point.x - before.x) * (after.x - point.x) + (point.y - before.y) * (after.y - point.y)
            val norm = (distance(before, point) * distance(point, after)).coerceAtLeast(0.001f)
            bend[i] = (1f - dot / norm).coerceIn(0f, 2f)
        }
        for (i in look until samples.size - look) {
            val strength = bend[i]
            if (strength < 0.13f) continue
            var peak = true
            for (j in i - look..i + look) {
                if (bend[j] > strength || (j < i && bend[j] == strength)) { peak = false; break }
            }
            if (peak) marks[i] = 0.62f * strength
        }
        val sparse = (1 until arc.size).count { arc[it] - arc[it - 1] > 0.66f } > arc.size * 0.55f
        for (i in 1 until vertices.lastIndex) {
            val left = arc[i] - arc[i - 1]
            val right = arc[i + 1] - arc[i]
            val elapsed = vertices[i + 1].timeMillis - vertices[i - 1].timeMillis
            // Sparse center events and pauses carry information even along a straight row.
            val deliberate = (sparse && left > 0.66f && right > 0.66f) ||
                (elapsed in 45L..1200L && left + right < 0.32f) ||
                (left < 0.003f && right < 0.003f)
            if (deliberate) {
                val index = (arc[i] / step + 0.5f).toInt().coerceIn(0, marks.lastIndex)
                marks[index] = maxOf(marks[index], 0.9f)
            }
        }
        return marks
    }

    private fun findContacts(keys: Map<Char, Vec2>): List<Contact> {
        val result = mutableListOf<Contact>()
        for ((letter, key) in keys) {
            val squared = FloatArray(samples.size) { squaredDistance(samples[it], key) }
            fun add(i: Int, radius: Float) {
                if (squared[i] <= radius * radius) result.add(Contact(i, letter, squared[i]))
            }
            add(0, 1.48f)
            for (i in 1 until samples.lastIndex) {
                if (squared[i] <= squared[i - 1] && squared[i] < squared[i + 1]) add(i, 0.90f)
            }
            add(samples.lastIndex, 1.48f)
        }
        return result.sortedWith(compareBy<Contact> { it.sample }.thenBy { it.letter })
    }

    private fun outgoing(source: Int): List<Edge> {
        val result = mutableListOf<Edge>()
        val from = contacts[source]
        for (j in source + 1 until contacts.size) {
            val to = contacts[j]
            val span = (to.sample - from.sample) * step
            if (span > 11.8f) break
            if (span < 0.46f || from.letter == to.letter && span < 1.25f) continue
            val a = samples[from.sample]
            val b = samples[to.sample]
            val detour = (span - distance(a, b)).coerceAtLeast(0f)
            if (detour > 1.22f + span * 0.055f) continue
            var meanSquared = 0f
            for (k in 1..4) {
                val t = k / 5f
                val index = from.sample + ((to.sample - from.sample) * t + 0.5f).toInt()
                val dx = a.x + t * (b.x - a.x) - samples[index].x
                val dy = a.y + t * (b.y - a.y) - samples[index].y
                meanSquared += dx * dx + dy * dy
            }
            meanSquared /= 4
            if (meanSquared > 0.66f) continue
            var skipped = 0f
            val margin = (0.46f / step).toInt().coerceAtLeast(1)
            for (k in from.sample + margin..to.sample - margin) skipped += landmarks[k]
            val cost = 0.23f + 1.25f * to.error + 1.80f * meanSquared + 1.15f * detour + skipped
            result.add(Edge(j, cost))
        }
        return result
    }

    private fun interpolate(a: Vec2, b: Vec2, t: Float) = Vec2(a.x + t * (b.x - a.x), a.y + t * (b.y - a.y))
    private fun squaredDistance(a: Vec2, b: Vec2): Float {
        val x = a.x - b.x
        val y = a.y - b.y
        return x * x + y * y
    }
    private fun distance(a: Vec2, b: Vec2) = sqrt(squaredDistance(a, b))
}
