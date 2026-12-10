package dev.slate.ime.decoder

import dev.slate.ime.engine.Lexicon
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

class SwipePinyinDecoder(lexicon: Lexicon, centers: Map<Char, Vec2>) : SwipeDecoder {
    private data class Samples(val position: FloatArray, val shape: FloatArray, val length: Float)
    private data class Template(val spelling: String, val samples: Samples)

    // Express both axes in key pitches, including on wide landscape keyboards.
    private val pitchX = abs(centers.getValue('w').x - centers.getValue('q').x).coerceAtLeast(0.001f)
    private val pitchY = abs(centers.getValue('a').y - centers.getValue('q').y).coerceAtLeast(0.001f)
    private val keys = Array(26) { index -> inKeyUnits(centers.getValue('a' + index)) }
    private val buckets = Array(26 * 26) { mutableListOf<Template>() }

    init {
        for (spelling in lexicon.entries.keys) {
            val vertices = spelling.map { keys[it - 'a'] }
            val bucket = (spelling.first() - 'a') * 26 + (spelling.last() - 'a')
            buckets[bucket].add(Template(spelling, resample(vertices)))
        }
    }

    override fun decode(path: List<Vec2>): List<PinyinCandidate> {
        if (path.isEmpty()) return emptyList()
        val vertices = ArrayList<Vec2>(path.size)
        for ((index, point) in path.withIndex()) {
            if (!point.x.isFinite() || !point.y.isFinite()) return emptyList()
            val next = inKeyUnits(point)
            // Ignore jitter below six percent of a key pitch, retaining both endpoints.
            if (vertices.isEmpty() || index == path.lastIndex || squaredDistance(next, vertices.last()) > 0.0036f) {
                vertices.add(next)
            }
        }
        val input = resample(vertices)
        val starts = neighbors(vertices.first())
        val ends = neighbors(vertices.last())
        val best = PriorityQueue<PinyinCandidate>(compareBy<PinyinCandidate> { it.score }.thenByDescending { it.pinyin })
        for (start in starts) {
            for (end in ends) {
                for ((spelling, samples) in buckets[start * 26 + end]) {
                    val distance = distance(input, samples)
                    val score = exp(-2.1f * distance)
                    if (best.size < LIMIT || score > best.element().score) {
                        if (best.size == LIMIT) best.remove()
                        best.add(PinyinCandidate(spelling, score))
                    }
                }
            }
        }
        return best.sortedWith(compareByDescending<PinyinCandidate> { it.score }.thenBy { it.pinyin })
    }

    private fun inKeyUnits(point: Vec2) = Vec2(point.x / pitchX, point.y / pitchY)

    private fun neighbors(point: Vec2): List<Int> {
        val result = mutableListOf<Int>()
        var nearest = 0
        var nearestSquared = Float.POSITIVE_INFINITY
        for (index in keys.indices) {
            val squared = squaredDistance(point, keys[index])
            if (squared < nearestSquared) {
                nearest = index
                nearestSquared = squared
            }
            if (squared <= 1.35f * 1.35f) result.add(index)
        }
        return result.ifEmpty { listOf(nearest) }
    }

    private fun resample(vertices: List<Vec2>): Samples {
        val arc = FloatArray(vertices.size)
        for (i in 1 until vertices.size) {
            arc[i] = arc[i - 1] + sqrt(squaredDistance(vertices[i], vertices[i - 1]))
        }
        val length = arc.last()
        val position = FloatArray(2 * SAMPLE_COUNT)
        var segment = 1
        var meanX = 0f
        var meanY = 0f
        for (i in 0 until SAMPLE_COUNT) {
            val target = length * (i / (SAMPLE_COUNT - 1f))
            while (segment < vertices.lastIndex && arc[segment] < target) segment++
            val end = segment.coerceAtMost(vertices.lastIndex)
            val start = (end - 1).coerceAtLeast(0)
            val step = arc[end] - arc[start]
            val fraction = if (step > 0f) ((target - arc[start]) / step).coerceIn(0f, 1f) else 0f
            val a = vertices[start]
            val b = vertices[end]
            val x = a.x + fraction * (b.x - a.x)
            val y = a.y + fraction * (b.y - a.y)
            position[2 * i] = x
            position[2 * i + 1] = y
            meanX += x
            meanY += y
        }
        meanX /= SAMPLE_COUNT
        meanY /= SAMPLE_COUNT
        val shape = FloatArray(position.size)
        var energy = 0f
        for (i in 0 until SAMPLE_COUNT) {
            val x = position[2 * i] - meanX
            val y = position[2 * i + 1] - meanY
            shape[2 * i] = x
            shape[2 * i + 1] = y
            energy += x * x + y * y
        }
        // A one-letter spelling has zero extent. Leave its shape centered at zero.
        val scale = sqrt(energy / SAMPLE_COUNT).coerceAtLeast(0.1f)
        for (i in shape.indices) shape[i] /= scale
        return Samples(position, shape, length)
    }

    private fun distance(a: Samples, b: Samples): Float {
        var locationSquared = 0f
        var shapeSquared = 0f
        for (i in a.position.indices) {
            val absolute = a.position[i] - b.position[i]
            val relative = a.shape[i] - b.shape[i]
            locationSquared += absolute * absolute
            shapeSquared += relative * relative
        }
        val last = a.position.size - 2
        val endpoints = (sampleDistance(a.position, b.position, 0) +
            sampleDistance(a.position, b.position, last)) / 2f
        val lengthPenalty = abs(ln((a.length + 1f) / (b.length + 1f)))
        return 0.58f * sqrt(locationSquared / SAMPLE_COUNT) + 0.80f * sqrt(shapeSquared / SAMPLE_COUNT) +
            0.52f * endpoints + 0.22f * lengthPenalty
    }

    private fun sampleDistance(a: FloatArray, b: FloatArray, index: Int): Float {
        val x = a[index] - b[index]
        val y = a[index + 1] - b[index + 1]
        return sqrt(x * x + y * y)
    }

    private fun squaredDistance(a: Vec2, b: Vec2): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        return dx * dx + dy * dy
    }

    private companion object {
        const val SAMPLE_COUNT = 32
        const val LIMIT = 8
    }
}
