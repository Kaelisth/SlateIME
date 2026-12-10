package dev.slate.ime.decoder

import kotlin.math.abs

/** Measure each axis independently. OEM layouts may omit a key in compact modes. */
internal class GlideGeometry(centers: Map<Char, Vec2>) {
    private val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val valid = centers.filter { (letter, point) ->
        letter in 'a'..'z' && point.x.isFinite() && point.y.isFinite() && point.x in 0f..1f && point.y in 0f..1f
    }
    private val pitchX = rows.flatMap { row ->
        row.zipWithNext().mapNotNull { (a, b) ->
            val first = valid[a] ?: return@mapNotNull null
            val second = valid[b] ?: return@mapNotNull null
            abs(second.x - first.x).takeIf { it > 0.001f }
        }
    }.sorted().let { it.getOrNull(it.size / 2) ?: 0.1f }
    private val pitchY = rows.map { row -> row.mapNotNull { valid[it]?.y }.sorted().let { it.getOrNull(it.size / 2) } }
        .zipWithNext().mapNotNull { (a, b) -> if (a != null && b != null) abs(b - a).takeIf { it > 0.001f } else null }
        .firstOrNull() ?: 0.25f
    val keys = valid.mapValues { inKeyUnits(it.value) }
    fun inKeyUnits(point: Vec2) = Vec2(point.x / pitchX, point.y / pitchY, point.timeMillis)
}
