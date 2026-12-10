package dev.slate.ime.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.util.LongSparseArray
import kotlin.math.min
import kotlin.math.roundToInt

class GlassSurfacePainter(context: Context, private val candidateOnly: Boolean = false) {
    private val density = context.resources.displayMetrics.density
    private val corner = 8f * density
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val seam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val feedback = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val depth = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bloom = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glaze = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scale = Matrix()
    private val stops = floatArrayOf(0f, .55f, 1f)
    private val rimColors = IntArray(3)
    private val brushes = LongSparseArray<Brushes>()
    private var activeBrushes: Brushes? = null
    private var theme = GlassTheme.resolve(context)
    private val optics = arrayOfNulls<LiquidGlassShader>(LensKind.entries.size)
    private var shaderAttempted = false
    private var width = 0
    private var height = 0

    init {
        applyTheme(theme)
    }

    fun applyTheme(theme: GlassTheme) {
        this.theme = theme
        brushes.clear()
        activeBrushes = null
        seam.shader = null
        if (theme.opaque) {
            seam.color = theme.hairline
            feedback.color = theme.text
            return
        }
        rimColors[0] = theme.rimLight
        rimColors[1] = theme.hairline
        rimColors[2] = theme.rimDark
        seam.color = Color.WHITE
        depth.color = theme.shadow
        bloom.shader = RadialGradient(
            0f, 0f, 44f * density, theme.touchSheen, Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        if (Build.VERSION.SDK_INT >= 33) {
            if (!shaderAttempted) prepareShaders()
            for (lens in optics) lens?.applyTheme(theme)
        }
    }

    fun resize(width: Int, height: Int) {
        if (this.width == width && this.height == height) return
        this.width = width
        this.height = height
        brushes.clear()
        activeBrushes = null
    }

    fun drawKey(canvas: Canvas, rect: RectF, action: Boolean = false, enter: Boolean = false) {
        val fill = when {
            enter -> theme.accent
            action -> theme.actionKey
            else -> theme.key
        }
        canvas.save()
        canvas.translate(rect.left, rect.top)
        card(canvas, rect.width(), rect.height(), corner, fill, true)
        canvas.restore()
    }

    fun drawLens(
        canvas: Canvas, rect: RectF, kind: LensKind,
        touchX: Float = rect.centerX(), touchY: Float = rect.centerY()
    ) {
        val w = rect.width()
        val h = rect.height()
        if (w <= 1f || h <= 1f) return
        val radius = min(if (kind == LensKind.CANDIDATE) h * .5f else corner, min(w, h) * .5f)
        canvas.save()
        canvas.translate(rect.left, rect.top)
        if (theme.opaque) {
            if (kind == LensKind.PRESS) {
                val inset = .5f * feedback.strokeWidth
                canvas.drawRoundRect(inset, inset, w - inset, h - inset, radius, radius, feedback)
            } else {
                card(canvas, w, h, radius, theme.key, false)
            }
        } else {
            val applied = Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated &&
                drawOptics(canvas, w, h, radius, kind)
            if (kind == LensKind.PRESS) {
                val x = (touchX - rect.left).coerceIn(0f, w)
                val y = (touchY - rect.top).coerceIn(0f, h)
                canvas.translate(x, y)
                canvas.drawRoundRect(-x, -y, w - x, h - y, radius, radius, bloom)
            } else if (!applied) {
                card(canvas, w, h, radius, theme.key, true)
                canvas.drawRoundRect(0f, 0f, w, h, radius, radius, glaze)
            }
        }
        canvas.restore()
    }

    @android.annotation.TargetApi(33)
    private fun drawOptics(canvas: Canvas, w: Float, h: Float, radius: Float, kind: LensKind): Boolean {
        val lens = optics[kind.ordinal] ?: return false
        return try {
            lens.draw(canvas, w, h, radius)
            true
        } catch (_: RuntimeException) {
            // Continue with canvas when a vendor renderer rejects the local effect.
            optics[kind.ordinal] = null
            false
        }
    }

    @android.annotation.TargetApi(33)
    private fun prepareShaders() {
        shaderAttempted = true
        for (kind in LensKind.entries) {
            if ((kind == LensKind.CANDIDATE) == candidateOnly) {
                optics[kind.ordinal] = try {
                    LiquidGlassShader(kind)
                } catch (_: RuntimeException) {
                    null
                }
            }
        }
    }

    private class Brushes(val rim: LinearGradient, val sheen: LinearGradient)

    private fun useBrushes(w: Float, h: Float) {
        val key = (w.roundToInt().toLong() shl 32) or h.roundToInt().toLong()
        var pair = brushes[key]
        if (pair == null) {
            val rim = LinearGradient(0f, 0f, 1f, 1f, rimColors, stops, Shader.TileMode.CLAMP)
            val sheen = LinearGradient(0f, 0f, .25f, .7f, theme.faceSheen, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            scale.setScale(w, h)
            rim.setLocalMatrix(scale)
            sheen.setLocalMatrix(scale)
            pair = Brushes(rim, sheen)
            brushes.put(key, pair)
        }
        if (pair !== activeBrushes) {
            activeBrushes = pair
            seam.shader = pair.rim
            glaze.shader = pair.sheen
        }
    }

    private fun card(canvas: Canvas, w: Float, h: Float, radius: Float, color: Int, shadow: Boolean) {
        if (!theme.opaque) {
            useBrushes(w, h)
            if (shadow) canvas.drawRoundRect(0f, 1f, w, h + 1f, radius, radius, depth)
        }
        body.color = color
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, body)
        canvas.drawRoundRect(.5f, .5f, w - .5f, h - .5f, radius, radius, seam)
    }
}
