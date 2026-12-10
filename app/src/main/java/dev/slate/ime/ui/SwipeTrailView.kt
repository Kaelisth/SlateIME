package dev.slate.ime.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import kotlin.math.max
import kotlin.math.min

class SwipeTrailView(context: Context) : View(context) {
    companion object {
        private const val CAPACITY = 48
        private const val WINDOW_MS = 168L
        private const val FADE_MS = 160L
    }
    private val xs = FloatArray(CAPACITY)
    private val ys = FloatArray(CAPACITY)
    private val times = LongArray(CAPACITY)
    private var start = 0
    private var count = 0
    private var released = -1L
    private var enabledTrail = true
    private var color = Color.WHITE
    private val density = resources.displayMetrics.density
    private val path = Path()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
    }

    fun applyTheme(theme: GlassTheme) {
        enabledTrail = !theme.opaque
        color = theme.trail
        clear()
    }

    fun clear() {
        start = 0
        count = 0
        released = -1L
        invalidate()
    }

    fun push(x: Float, y: Float, time: Long) {
        if (!enabledTrail) return
        if (count == CAPACITY) {
            start = (start + 1) % CAPACITY
            count--
        }
        val index = (start + count) % CAPACITY
        xs[index] = x
        ys[index] = y
        times[index] = time
        count++
        invalidate()
    }

    fun release(time: Long) {
        if (count == 0) return
        released = time
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        if (count == 0) return
        val now = SystemClock.uptimeMillis()
        val cut = (if (released >= 0L) released else now) - WINDOW_MS
        while (count > 0 && times[start] < cut) {
            start = (start + 1) % CAPACITY
            count--
        }
        if (count == 0) return
        val opacity = if (released < 0L) 1f else 1f - ((now - released) / FADE_MS.toFloat()).coerceIn(0f, 1f)
        if (opacity == 0f) {
            count = 0
            return
        }
        var fromX = xs[start]
        var fromY = ys[start]
        ink.color = color
        ink.style = Paint.Style.STROKE
        for (i in 1 until count) {
            val a = (start + i - 1) % CAPACITY
            val b = (a + 1) % CAPACITY
            val endX = if (i == count - 1) xs[b] else (xs[a] + xs[b]) * .5f
            val endY = if (i == count - 1) ys[b] else (ys[a] + ys[b]) * .5f
            val progress = i.toFloat() / max(1, count - 1)
            ink.strokeWidth = density * (.8f + 3.2f * progress)
            ink.alpha = (Color.alpha(color) * opacity * progress).toInt()
            path.rewind()
            path.moveTo(fromX, fromY)
            path.quadTo(xs[a], ys[a], endX, endY)
            canvas.drawPath(path, ink)
            fromX = endX
            fromY = endY
        }
        val last = (start + count - 1) % CAPACITY
        ink.style = Paint.Style.FILL
        val freshness = min(1f, ((times[last] - cut) / 48f).coerceAtLeast(0f))
        ink.alpha = (Color.alpha(color) * opacity * freshness).toInt()
        canvas.drawCircle(xs[last], ys[last], 2f * density, ink)
        postInvalidateOnAnimation()
    }
}
