package dev.slate.ime.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import kotlin.math.min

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
        if (theme.opaque) {
            seam.shader = null
            seam.color = theme.hairline
            feedback.color = theme.text
            return
        }
        // Brushes use local pixel coordinates. All keycaps share them without per-key shader matrices.
        val bright = if (theme.dark) 0x53ffffff else 0xcbffffff.toInt()
        val dim = if (theme.dark) 0x75313539 else 0x5353595c
        seam.shader = LinearGradient(
            0f, 0f, 20f * density, 44f * density,
            intArrayOf(bright, theme.hairline, dim), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        seam.color = Color.WHITE
        depth.color = if (theme.dark) 0x44000000 else 0x2321262a
        glaze.shader = LinearGradient(
            0f, 0f, 8f * density, 24f * density,
            if (theme.dark) 0x20ffffff else 0x50ffffff, Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        bloom.shader = RadialGradient(
            0f, 0f, 44f * density,
            if (theme.dark) 0x45ffffff else 0x29ffffff, Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        if (Build.VERSION.SDK_INT >= 33) {
            if (!shaderAttempted) prepareShaders()
            for (lens in optics) lens?.applyTheme(theme)
        }
    }

    fun resize(width: Int, height: Int) {
        this.width = width
        this.height = height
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
        if (w <= 1f || h <= 1f || width <= 0 || height <= 0) return
        val radius = min(if (kind == LensKind.CANDIDATE) h * 0.5f else corner, min(w, h) * 0.5f)
        val x = (touchX - rect.left).coerceIn(0f, w)
        val y = (touchY - rect.top).coerceIn(0f, h)
        canvas.save()
        canvas.translate(rect.left, rect.top)
        val lens = optics[kind.ordinal]
        if (theme.opaque && kind == LensKind.PRESS) {
            val inset = 0.5f * feedback.strokeWidth
            canvas.drawRoundRect(inset, inset, w - inset, h - inset, radius, radius, feedback)
        } else if (theme.opaque) {
            card(canvas, w, h, radius, theme.key, false)
        } else if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated && lens != null) {
            lens.draw(canvas, w, h, radius, x, y)
        } else if (kind == LensKind.PRESS) {
            canvas.translate(x, y)
            canvas.drawRoundRect(-x, -y, w - x, h - y, radius, radius, bloom)
        } else {
            card(canvas, w, h, radius, theme.key, true)
            canvas.drawRoundRect(0f, 0f, w, h, radius, radius, glaze)
        }
        canvas.restore()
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

    private fun card(canvas: Canvas, w: Float, h: Float, radius: Float, color: Int, shadow: Boolean) {
        if (shadow && !theme.opaque) canvas.drawRoundRect(0f, 1f, w, h + 1f, radius, radius, depth)
        body.color = color
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, body)
        canvas.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, radius, radius, seam)
    }
}
