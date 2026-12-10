package dev.slate.ime.decoder

import dev.slate.ime.engine.Lexicon
import dev.slate.ime.engine.LocalPinyinEngine
import dev.slate.ime.ui.KeyboardLayout
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipePinyinDecoderTest {
    private val words = listOf("nihao", "zhongguo", "xiexie", "meiyou", "keyi")

    private fun keyboard(width: Int = 1080, height: Int = 680): Map<Char, Vec2> =
        KeyboardLayout.create(width, height, density = 2.75f, symbols = false).keys
            .filter { it.token.length == 1 && it.token[0] in 'a'..'z' }
            .associate { it.token[0] to it.center }

    private fun trace(spelling: String, keys: Map<Char, Vec2>, seed: Int): List<Vec2> {
        val random = Random(seed)
        val rowPitch = keys.getValue('a').y - keys.getValue('q').y
        fun noise(radius: Float) = (random.nextFloat() * 2 - 1f) * radius
        fun between(a: Vec2, b: Vec2, t: Float) = Vec2(a.x + t * (b.x - a.x), a.y + t * (b.y - a.y))
        val knots = spelling.map {
            val key = keys.getValue(it)
            Vec2(key.x + noise(0.022f), key.y + noise(0.22f * rowPitch))
        }
        val corners = mutableListOf(knots.first())
        for (i in 1 until knots.lastIndex) {
            corners += between(knots[i], knots[i - 1], 0.10f)
            corners += between(knots[i], knots[i + 1], 0.10f)
        }
        corners.add(knots.last())
        val points = mutableListOf(corners.first())
        for ((from, to) in corners.zipWithNext()) {
            val steps = random.nextInt(3, 12)
            for (i in 1..steps) {
                val p = between(from, to, i.toFloat() / steps)
                points.add(Vec2(p.x + noise(0.0015f), p.y + noise(0.015f * rowPitch)))
            }
        }
        return points
    }

    @Test fun shippedLexiconCoversEverydayPhrasesAndSingleSyllables() {
        assertTrue(assetLexicon.syllableFrequencies.size > 400)
        val words = assetLexicon.entries.values.flatten().map { it.word }.toSet()
        assertTrue(words.count { it.codePointCount(0, it.length) in 2..4 } >= 1500)
        for ((spelling, word) in mapOf(
            "nihao" to "你好", "zhongguo" to "中国", "xiexie" to "谢谢",
            "meiyou" to "没有", "keyi" to "可以", "shurufa" to "输入法"
        )) {
            assertTrue("$spelling / $word", assetLexicon.entries[spelling].orEmpty().any { it.word == word })
        }
    }

    @Test fun cleanKeyCentersSelectTheExpectedChineseWord() {
        val keys = keyboard()
        val decoder = SwipePinyinDecoder(assetLexicon, keys)
        val engine = LocalPinyinEngine(assetLexicon)
        for ((spelling, word) in words.zip(listOf("你好", "中国", "谢谢", "没有", "可以"))) {
            val candidates = decoder.decode(spelling.map(keys::getValue))
            assertEquals(spelling, word, engine.candidates(candidates).first())
        }
    }

    @Test fun noisyRoundedPathsStayInTopThreeAcrossLayouts() {
        for ((width, height) in listOf(1080 to 680, 2200 to 380)) {
            val keys = keyboard(width, height)
            val decoder = SwipePinyinDecoder(assetLexicon, keys)
            for (word in words) {
                repeat(24) { seed ->
                    val top = decoder.decode(trace(word, keys, seed)).take(3).map { it.pinyin }
                    assertTrue("width=$width, height=$height, word=$word, seed=$seed, top=$top", word in top)
                }
            }
        }
    }

    @Test fun fullLexiconDecodeHasMillisecondLatency() {
        val keys = keyboard()
        val decoder = SwipePinyinDecoder(assetLexicon, keys)
        val paths = words.mapIndexed { index, word -> trace(word, keys, index) }
        repeat(30) { decoder.decode(paths[it % paths.size]) }
        val nanos = LongArray(100) { index ->
            val start = System.nanoTime()
            decoder.decode(paths[index % paths.size])
            System.nanoTime() - start
        }
        nanos.sort()
        println("Swipe decode, ${assetLexicon.entries.size} spellings: median=${nanos[50] / 1e6} ms, p95=${nanos[94] / 1e6} ms")
        assertTrue("p95 ${nanos[94]} ns", nanos[94] < 40_000_000L)
    }

    @Test fun emptyPathAndInvalidCoordinatesAreIgnored() {
        val decoder = SwipePinyinDecoder(assetLexicon, keyboard())
        assertTrue(decoder.decode(emptyList()).isEmpty())
        assertTrue(decoder.decode(listOf(Vec2(Float.NaN, 0f))).isEmpty())
    }

    @Test fun stationarySingleLetterTemplateRemainsFinite() {
        val keys = keyboard()
        val decoder = SwipePinyinDecoder(assetLexicon, keys)
        val results = decoder.decode(List(4) { keys.getValue('a') })
        assertEquals("a", results.first().pinyin)
        assertTrue(results.all { it.score.isFinite() && it.score in 0f..1f })
    }

    private companion object {
        val assetLexicon: Lexicon by lazy {
            val path = "src/main/assets/pinyin_lexicon.tsv"
            val file = listOf(File(path), File("app", path)).first { it.isFile }
            Lexicon.read(file.bufferedReader())
        }
    }
}
