package dev.slate.ime.engine

import dev.slate.ime.decoder.PinyinCandidate
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPinyinEngineTest {
    private val lexicon = Lexicon.read(listOf(
        "ni 你 900", "ni 妮 50", "ni 你 100", "hao 好 800", "nihao 你好 1600",
        "wo 我 1000", "men 们 700", "women 我们 1800", "de 的 1500",
        "xian 先 800", "xi 西 600", "an 安 660", "xian 西安 700",
        "shi 市 100", "shi 是 2000", "shi 时 1200",
        "fan 反 900", "fang 方 600", "gan 感 700", "fan'gan 反感 1300", "fang'an 方案 1000",
        "ban 班 1000", "bao 保 700", "bao'an 保安 1300",
        "qing 清 1200", "qing 情 1100", "li 理 1100", "qing'li 清理 1900"
    ).joinToString("\n") { it.replace(' ', '\t') }.reader())
    private val engine = LocalPinyinEngine(lexicon)
    private fun glide(spelling: String) = engine.candidates(listOf(PinyinCandidate(spelling, 1f)))

    @Test fun singleSyllableHomophonesUseFrequencyAndDeduplicate() {
        assertEquals(listOf("是", "时", "市"), glide("shi"))
        assertEquals(listOf("你", "妮"), glide("ni"))
        assertEquals(listOf("先", "西安"), glide("xian"))
    }

    @Test fun syllableBoundariesAreLegalAndUnknownSwipeSuffixIsRejected() {
        assertEquals(listOf("ni", "hao"), engine.segment("nihao"))
        assertEquals(listOf("xian"), engine.segment("xian"))
        assertEquals("xi'an", engine.displaySpelling("xi'an"))
        assertEquals(listOf("你好"), glide("nihao"))
        assertNull(engine.segment("nihaoq"))
        assertTrue(glide("nihaoq").isEmpty())
        assertTrue(glide("").isEmpty())
    }

    @Test fun explicitBoundariesDisambiguateWordsWithTheSameFlatSpelling() {
        fun words(raw: String) = engine.lookup(raw).map { it.text }
        assertEquals("西安", words("xi'an").first())
        assertFalse("先" in words("xi'an"))
        assertEquals("先", words("xian").first())
        assertTrue("西安" in words("xian"))
        assertEquals("方案", words("fang'an").first())
        assertFalse("反感" in words("fang'an"))
        assertEquals("反感", words("fan'gan").first())
        assertFalse("方案" in words("fan'gan"))
        assertTrue(WordCandidate("西", 3) in engine.lookup("xi'an"))
        assertTrue(setOf("方案", "反感").all { w -> lexicon.entries["fangan"].orEmpty().any { it.word == w } })
    }

    @Test fun unlistedCombinationReusesMultiSyllableWords() {
        assertEquals(listOf("wo", "men", "de"), engine.segment("womende"))
        assertEquals(listOf("我们的"), glide("womende"))
        assertEquals(listOf("你好我"), glide("nihaowo"))
    }

    @Test fun fullWordAndContextSupportedSegmentationBothSurviveExactMatch() {
        val pairs = PhrasePairs.read("情\t理\t1000".reader())
        val converter = LocalPinyinEngine(lexicon, pairs)
        val typed = converter.lookup("qingli")
        assertTrue(WordCandidate("清理", 6) in typed)
        assertTrue(WordCandidate("情理", 6) in typed)
        val swiped = converter.candidates(listOf(PinyinCandidate("qingli", 1f)))
        assertTrue("清理" in swiped && "情理" in swiped)
        assertFalse("清" in swiped)
    }

    @Test fun confidenceAndFrequencyOrderTopKWithoutDuplicates() {
        assertEquals(listOf("你好", "你", "妮"), engine.candidates(listOf(
            PinyinCandidate("ni", 0.6f), PinyinCandidate("nihao", 0.98f),
            PinyinCandidate("nihao", 0.7f), PinyinCandidate("shi", Float.NaN)
        )))
    }

    @Test fun incompleteSyllablesAndAbbreviationsFindWholeWords() {
        for (prefix in listOf("nh", "nih", "niha")) {
            assertEquals(WordCandidate("你好", prefix.length), engine.lookup(prefix).first())
        }
        val ambiguous = engine.lookup("ban")
        assertEquals("班", ambiguous.first().text)
        assertTrue(WordCandidate("保安", 3) in ambiguous)
        val shipped = shippedEngine()
        for ((input, word) in mapOf("zhongg" to "中国", "njtzmy" to "你今天怎么样")) {
            assertEquals(WordCandidate(word, input.length), shipped.lookup(input).first())
        }
    }

    @Test fun sentenceOffersWordPrefixesWithAccurateConsumption() {
        val converter = shippedEngine()
        val input = "nijintianzenmeyang"
        val options = converter.lookup(input)
        assertEquals(WordCandidate("你今天怎么样", input.length), options.first())
        val prefix = options.first { it.text == "你今天" }
        assertEquals("nijintian", input.take(prefix.consumed))
        assertEquals("怎么样", converter.lookup(input.drop(prefix.consumed)).first().text)
        assertTrue(WordCandidate("你", 2) in options)
        assertTrue(options.map { it.text }.distinct().size == options.size)
    }

    @Test fun commonSpellingHasEnoughAlternativesAndAllDirectHomophonesRemainReachable() {
        val converter = shippedEngine()
        for (input in listOf("nihao", "shi", "xiexie")) {
            assertTrue("too few candidates for $input", converter.lookup(input).size >= 10)
        }
        val all = (0 until 90).map { (0x4e00 + it).toChar().toString() }
        val many = Lexicon.read(all.mapIndexed { i, w -> "shi\t$w\t${1000 - i}" }.joinToString("\n").reader())
        assertEquals(all, LocalPinyinEngine(many).lookup("shi").map { it.text })
    }

    @Test fun predictionsPreferLongestContextAndSkipDuplicates() {
        val pairs = PhrasePairs.read("好\t的\t90\n好\t呀\t5\n你好\t呀\t80\n你好\t朋友\t70".reader())
        val converter = LocalPinyinEngine(lexicon, pairs)
        assertEquals(listOf("呀", "朋友", "的"), converter.predict("刚说你好").take(3))
        assertEquals(6, converter.predict("错").size)
        assertTrue(converter.predict("A").isEmpty())
        val shipped = shippedEngine()
        for ((context, expected) in mapOf(
            "你" to listOf("好", "今天", "说", "怎么样", "在", "看"),
            "今天" to listOf("天气", "怎么样", "晚上", "很", "有空"),
            "谢谢" to listOf("你", "大家")
        )) {
            val choices = shipped.predict(context)
            assertTrue("$context → $choices", choices.containsAll(expected))
            assertTrue(choices.size in 6..10)
        }
    }

    @Test fun invalidRowsEmptyInputAndLongSentencesAreHandled() {
        val cleaned = Lexicon.read("bad row\n7\t七\t4\nni\t你\t7\nhao\t好\t-5".reader())
        assertEquals(setOf("ni"), cleaned.entries.keys)
        assertTrue(LocalPinyinEngine(Lexicon.read("".reader())).lookup("ni").isEmpty())
        for (input in listOf("", "a!", "'ni", "xi''an")) assertTrue(engine.lookup(input).isEmpty())
        val long = "nihao".repeat(18)
        assertEquals(WordCandidate("你好".repeat(18), long.length), engine.lookup(long).first())
    }

    @Test fun longSentenceConsumesEveryLetterAndEarlySelectionLeavesDecodableSuffix() {
        // Position 256 is inside a two-syllable word.
        val raw = "nihao".repeat(1000)
        val expected = "你好".repeat(1000)
        val options = engine.lookup(raw)
        assertEquals(WordCandidate(expected, raw.length), options.first())
        val prefix = options.first { it.text == "你好" }
        assertEquals(5, prefix.consumed)
        val remaining = raw.drop(prefix.consumed)
        assertEquals(WordCandidate(expected.removePrefix("你好"), remaining.length), engine.lookup(remaining).first())
        assertEquals(expected, glide(raw).first())
    }

    @Test fun longSentencePreservesExplicitBoundariesAndTheirConsumedOffsets() {
        val raw = List(18) { "xi'an'fang'an'fan'gan" }.joinToString("'")
        val expected = "西安方案反感".repeat(18)
        val options = engine.lookup(raw)
        assertEquals(WordCandidate(expected, raw.length), options.first())
        val firstWord = options.first { it.text == "西安" }
        assertEquals("xi'an'", raw.take(firstWord.consumed))
        assertEquals(expected, firstWord.text + engine.lookup(raw.drop(firstWord.consumed)).first().text)
    }

    @Test fun warmedLookupBudgetIncludesSentenceAndAbbreviatedQueries() {
        val converter = shippedEngine()
        val inputs = listOf("shi", "nih", "nihao", "nijintianzenmeyang", "njtzmy", "zhongg", "fang'an")
        repeat(3) { for (query in inputs) converter.lookup(query) }
        val samples = LongArray(56) { i ->
            val start = System.nanoTime()
            converter.lookup(inputs[i % inputs.size])
            System.nanoTime() - start
        }.sorted()
        val p95 = samples[53] / 1e6
        println("Typed Pinyin, seven queries: median=${samples[28] / 1e6} ms, P95=$p95 ms")
        assertTrue("P95 $p95 ms", p95 < 120)
    }

    private companion object {
        fun asset(file: String): File = sequenceOf(File("src/main/assets", file), File("app/src/main/assets", file))
            .first { it.isFile }
        val installed by lazy { LocalPinyinEngine(Lexicon.read(asset("pinyin_lexicon.tsv").reader()),
            PhrasePairs.read(asset("next_word_lexicon.tsv").reader())) }
        fun shippedEngine() = installed
    }
}
