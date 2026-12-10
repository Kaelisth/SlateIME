package dev.slate.ime.engine

import dev.slate.ime.decoder.PinyinCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPinyinEngineTest {
    private val lexicon = Lexicon.read(listOf(
        "ni 你 900", "ni 妮 50", "ni 你 100", "hao 好 800", "nihao 你好 1600",
        "wo 我 1000", "men 们 700", "women 我们 1800", "de 的 1500",
        "xian 先 800", "xi 西 600", "an 安 660", "xian 西安 700",
        "shi 市 100", "shi 是 2000", "shi 时 1200"
    ).joinToString("\n") { it.replace(' ', '\t') }.reader())
    private val engine = LocalPinyinEngine(lexicon)
    private fun lookup(spelling: String) = engine.candidates(listOf(PinyinCandidate(spelling, 1f)))

    @Test fun singleSyllableHomophonesUseFrequencyAndDeduplicate() {
        assertEquals(listOf("是", "时", "市"), lookup("shi"))
        assertEquals(listOf("你", "妮"), lookup("ni"))
        assertEquals(listOf("先", "西安"), lookup("xian"))
    }

    @Test fun syllableBoundariesAreLegalAndUnknownSuffixIsRejected() {
        assertEquals(listOf("ni", "hao"), engine.segment("nihao"))
        assertEquals(listOf("xian"), engine.segment("xian"))
        assertEquals(listOf("你好"), lookup("nihao"))
        assertNull(engine.segment("nihaoq"))
        assertTrue(lookup("nihaoq").isEmpty())
        assertTrue(lookup("").isEmpty())
    }

    @Test fun unlistedCombinationReusesMultiSyllableWords() {
        assertEquals(listOf("wo", "men", "de"), engine.segment("womende"))
        assertEquals(listOf("我们的"), lookup("womende"))
        assertEquals(listOf("你好我"), lookup("nihaowo"))
    }

    @Test fun confidenceAndFrequencyOrderTopKWithoutDuplicates() {
        val result = engine.candidates(listOf(
            PinyinCandidate("ni", 0.6f), PinyinCandidate("nihao", 0.98f),
            PinyinCandidate("nihao", 0.7f), PinyinCandidate("shi", Float.NaN)
        ))
        assertEquals(listOf("你好", "你", "妮"), result)
    }
}
