package dev.slate.ime.decoder

/** Position relative to the keyboard's content bounds, with optional monotonic event time. */
data class Vec2(val x: Float, val y: Float, val timeMillis: Long = 0L)

data class PinyinCandidate(val pinyin: String, val score: Float)

fun interface SwipeDecoder {
    fun decode(path: List<Vec2>): List<PinyinCandidate>
}
