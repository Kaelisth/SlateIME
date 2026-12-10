package dev.slate.ime.decoder

import dev.slate.ime.engine.Lexicon
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

class SwipePinyinDecoder private constructor(
    words: Map<String, Int>,
    centers: Map<Char, Vec2>,
    syllables: Map<String, Int>,
    segmentedWords: Map<String, Int>
) : SwipeDecoder {
    constructor(lexicon: Lexicon, centers: Map<Char, Vec2>) : this(
        lexicon.entries.mapValues { (_, entries) -> entries.maxOf { it.frequency } },
        centers, lexicon.syllableFrequencies,
        buildMap {
            for (entries in lexicon.entries.values) for (entry in entries) {
                if (entry.syllables.size !in 2..4) continue
                val segmented = entry.syllables.joinToString("'")
                put(segmented, maxOf(get(segmented) ?: 0, entry.frequency))
            }
        }
    )

    private data class Samples(val position: FloatArray, val shape: FloatArray, val length: Float)
    private data class Template(val spelling: String, val samples: Samples, val logPrior: Float, val short: Boolean)

    private val geometry = GlideGeometry(centers)
    private val keys = geometry.keys
    private val buckets = Array(26 * 26) { mutableListOf<Template>() }
    private val continuous = if (syllables.isEmpty()) null else SyllableBeam(keys, syllables, segmentedWords)

    init {
        val usable = words.filter { (spelling, frequency) ->
            frequency > 0 && spelling.any { it in keys } &&
                spelling.all { it in keys || it == '\'' || it == '’' }
        }
        val peak = usable.values.maxOrNull() ?: 1
        for ((spelling, frequency) in usable) {
            val letters = spelling.filter { it in keys }
            val vertices = letters.map { keys.getValue(it) }
            val bucket = (letters.first() - 'a') * 26 + (letters.last() - 'a')
            val prior = ln(peak.toFloat() / frequency).coerceIn(0f, 8f)
            buckets[bucket].add(Template(spelling, resample(vertices), prior, letters.length <= 3))
        }
    }

    override fun decode(path: List<Vec2>): List<PinyinCandidate> {
        if (path.isEmpty() || keys.isEmpty()) return emptyList()
        val vertices = ArrayList<Vec2>(path.size)
        for (point in path) {
            if (point.x !in -0.5f..1.5f || point.y !in -0.5f..1.5f) return emptyList()
            // Preserve tiny and repeated movements for dwell detection in the continuous search.
            vertices.add(geometry.inKeyUnits(point))
        }
        val clean = ArrayList<Vec2>(vertices.size)
        for ((index, point) in vertices.withIndex()) {
            if (clean.isEmpty() || index == vertices.lastIndex || squaredDistance(point, clean.last()) > 0.0036f) clean.add(point)
        }
        val input = resample(clean)
        val nearby = matchTemplates(input, clean.first(), clean.last(), 1.35f)
        val words = if (nearby.size < LIMIT || nearby.first().score < 0.36f) {
            matchTemplates(input, clean.first(), clean.last(), 2f)
        } else nearby
        if (continuous == null || input.length < 3f || (words.firstOrNull()?.score ?: 0f) > 0.66f) return words
        val sequences = continuous.decode(vertices)
        if (sequences.isEmpty()) return words.filter { it.score >= MIN_TEMPLATE_CONFIDENCE }
        // Both searches score the complete stroke. Very weak fits are often unrelated short words.
        val direct = words.filter { it.score >= MIN_TEMPLATE_CONFIDENCE }.associateBy { it.pinyin }
        val ranked = mutableMapOf<String, PinyinCandidate>()
        ranked.putAll(direct)
        for (sequence in sequences) {
            val joined = sequence.pinyin.replace("'", "")
            val whole = direct[joined]
            val spelling = whole?.pinyin ?: sequence.pinyin
            if (sequence.score > (ranked[joined]?.score ?: 0f)) {
                ranked[joined] = PinyinCandidate(spelling, sequence.score)
            }
        }
        return ranked.values.sortedByDescending { it.score }.take(LIMIT)
    }

    private fun matchTemplates(input: Samples, first: Vec2, last: Vec2, radius: Float): List<PinyinCandidate> {
        val starts = neighbors(first, radius)
        val ends = neighbors(last, radius)
        val best = PriorityQueue<PinyinCandidate>(compareBy<PinyinCandidate> { it.score }.thenByDescending { it.pinyin })
        for (start in starts) for (end in ends) {
            for (template in buckets[start * 26 + end]) {
                var error = distance(input, template.samples) + 0.019f * template.logPrior
                if (template.short) {
                    // na stops across the board. nan covers two arcs and doubles back to its start.
                    error += 0.85f * abs(foldback(input) - foldback(template.samples))
                }
                val score = exp(-2.1f * error)
                if (best.size < LIMIT || score > best.element().score) {
                    if (best.size == LIMIT) best.remove()
                    best.add(PinyinCandidate(template.spelling, score))
                }
            }
        }
        return best.sortedWith(compareByDescending<PinyinCandidate> { it.score }.thenBy { it.pinyin })
    }

    private fun foldback(samples: Samples): Float {
        val coordinates = samples.position
        val last = coordinates.size - 2
        val x = coordinates[last] - coordinates[0]
        val y = coordinates[last + 1] - coordinates[1]
        return (samples.length - sqrt(x * x + y * y)).coerceAtLeast(0f) / (samples.length + 0.1f)
    }

    private fun neighbors(point: Vec2, radius: Float): List<Int> =
        keys.filterValues { squaredDistance(point, it) <= radius * radius }.keys.map { it - 'a' }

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

    companion object {
        private const val SAMPLE_COUNT = 32
        private const val LIMIT = 8
        private const val MIN_TEMPLATE_CONFIDENCE = 0.16f

        fun english(words: Map<String, Int>, centers: Map<Char, Vec2>): SwipePinyinDecoder =
            SwipePinyinDecoder(words, centers, emptyMap(), emptyMap())
    }
}
