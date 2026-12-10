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

    private fun trace(spelling: String, keys: Map<Char, Vec2>, seed: Int, scatter: Float = 1f, rounding: Float = 0.10f): List<Vec2> {
        val random = Random(seed)
        val rowPitch = keys.getValue('a').y - keys.getValue('q').y
        fun noise(radius: Float) = (random.nextFloat() * 2 - 1f) * radius
        fun between(a: Vec2, b: Vec2, t: Float) = Vec2(a.x + t * (b.x - a.x), a.y + t * (b.y - a.y))
        val knots = spelling.filterNot { it == '\'' }.map {
            val key = keys.getValue(it)
            Vec2(key.x + noise(scatter * 0.022f), key.y + noise(scatter * 0.22f * rowPitch))
        }
        val corners = mutableListOf(knots.first())
        for (i in 1 until knots.lastIndex) {
            corners += between(knots[i], knots[i - 1], rounding)
            corners += between(knots[i], knots[i + 1], rounding)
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

    @Test fun continuousSearchReachesTheLastSyllableOfUnlistedSentences() {
        val keys = keyboard()
        val decoder = SwipePinyinDecoder(assetLexicon, keys)
        val sentences = listOf("ni'jin'tian'zen'me'yang", "wo'ming'tian'qu'xue'xiao",
            "jin'tian'tian'qi'hen'hao", "wo'xiang'he'ka'fei")
        for (sentence in sentences) {
            val letters = sentence.replace("'", "")
            assertTrue("fixture accidentally became a word template: $letters", letters !in assetLexicon.entries)
            val samples = listOf(letters.map(keys::getValue)) +
                (1..3).map { trace(sentence, keys, it, scatter = 0.52f, rounding = 0.07f) }
            for (path in samples) {
                val top = decoder.decode(path).take(3).map { it.pinyin }
                assertTrue("$sentence ($top)", sentence in top)
            }
        }
    }

    @Test fun unseenContinuousGesturesConvertAllTheWayToChinese() {
        val keys = keyboard()
        val decoder = SwipePinyinDecoder(assetLexicon, keys)
        val engine = LocalPinyinEngine(assetLexicon)
        for ((spelling, expected) in mapOf(
            "ni'jin'tian'zen'me'yang" to "你今天怎么样",
            "wo'ming'tian'qu'xue'xiao" to "我明天去学校"
        )) {
            val path = trace(spelling, keys, seed = 1, scatter = 0.52f, rounding = 0.07f)
            assertTrue(expected in engine.candidates(decoder.decode(path)).take(3))
        }
    }

    @Test fun foldbacksAndStraightShortWordsStayDistinct() {
        val keys = keyboard()
        val decoder = SwipePinyinDecoder(assetLexicon, keys)
        for (word in listOf("na", "nan", "ma", "man")) {
            repeat(4) { seed ->
                assertEquals(word, decoder.decode(trace(word, keys, seed, scatter = 0.6f)).first().pinyin)
            }
        }
    }

    @Test fun englishWordsUseTheSameGeometryAndLogFrequencyBreaksTies() {
        val path = "src/main/assets/en_lexicon.tsv"
        val file = listOf(File(path), File("app", path)).first { it.exists() }
        val english = file.readLines().filter { it.isNotBlank() && !it.startsWith('#') }.associate {
            val (word, frequency) = it.split('\t')
            word to frequency.toInt()
        }
        val keys = keyboard()
        val decoder = SwipePinyinDecoder.english(english, keys)
        for (word in listOf("hello", "world")) repeat(8) { seed ->
            assertTrue(word in decoder.decode(trace(word, keys, seed)).take(3).map { it.pinyin })
        }
        val homographs = SwipePinyinDecoder.english(mapOf("fel" to 1, "feel" to 10000), keys)
        assertEquals("feel", homographs.decode("fel".map(keys::getValue)).first().pinyin)
    }

    @Test fun adaptivePruningToleratesAnEndpointOutsideTheFirstRing() {
        val keys = keyboard()
        val decoder = SwipePinyinDecoder.english(mapOf("at" to 8), keys)
        val a = keys.getValue('a')
        val shifted = Vec2(a.x + 1.65f * (keys.getValue('w').x - keys.getValue('q').x), a.y)
        assertEquals("at", decoder.decode(listOf(shifted, keys.getValue('t'))).single().pinyin)
    }

    @Test fun partialGeometryUnsupportedLettersAndApostrophesRemainSafe() {
        val keys = keyboard() - listOf('w', 'q', 'z')
        val words = mapOf("can't" to 12, "n1" to 50, "qué" to 10, "zero" to 20, "'" to 1)
        val decoder = SwipePinyinDecoder.english(words, keys)
        assertEquals(listOf("can't"), decoder.decode("cant".map(keys::getValue)).map { it.pinyin })
        assertTrue(SwipePinyinDecoder(assetLexicon, emptyMap()).decode(listOf(Vec2(0f, 0f))).isEmpty())
        assertTrue(decoder.decode(listOf(Vec2(Float.POSITIVE_INFINITY, 0f))).isEmpty())
    }

    private companion object {
        val assetLexicon: Lexicon by lazy {
            val path = "src/main/assets/pinyin_lexicon.tsv"
            val file = listOf(File(path), File("app", path)).first { it.isFile }
            Lexicon.read(file.bufferedReader())
        }
    }
}
