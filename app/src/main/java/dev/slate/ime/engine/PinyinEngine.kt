package dev.slate.ime.engine

import dev.slate.ime.decoder.PinyinCandidate

/** Implementations run on the IME's decoding dispatcher. Scores increase with confidence. */
fun interface PinyinEngine {
    fun candidates(pinyin: List<PinyinCandidate>): List<String>
}
