package dev.slate.ime.decoder

/** Position relative to the keyboard's content bounds. */
data class Vec2(val x: Float, val y: Float)

data class PinyinCandidate(val pinyin: String, val score: Float)

fun interface SwipeDecoder {
    fun decode(path: List<Vec2>): List<PinyinCandidate>
}
