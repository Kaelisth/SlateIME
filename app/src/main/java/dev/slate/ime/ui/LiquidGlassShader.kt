package dev.slate.ime.ui

import android.annotation.TargetApi
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import kotlin.math.ceil

enum class LensKind { CANDIDATE, PREVIEW, PRESS }

/** One small RenderNode supplies the IME's own material pixels to the effect. */
@TargetApi(Build.VERSION_CODES.TIRAMISU)
internal class LiquidGlassShader(kind: LensKind) {
    private val shader = RuntimeShader(PROGRAM)
    private val node = RenderNode("Slate glass").apply {
        alpha = when (kind) {
            LensKind.CANDIDATE -> .90f
            LensKind.PREVIEW -> .96f
            LensKind.PRESS -> .10f
        }
        setClipToBounds(true)
    }
    private val sourcePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stops = floatArrayOf(0f, .43f, 1f)
    private val colors = IntArray(3)
    private var width = 0f
    private var height = 0f
    private var radius = 0f
    private var dirty = true

    fun applyTheme(theme: GlassTheme) {
        colors[0] = theme.lensTop
        colors[1] = theme.lensBody
        colors[2] = theme.lensFoot
        shader.setColorUniform("rimLight", theme.rimLight)
        shader.setColorUniform("rimShadow", theme.rimDark)
        dirty = true
    }

    fun draw(canvas: Canvas, w: Float, h: Float, r: Float) {
        if (dirty || width != w || height != h || radius != r || !node.hasDisplayList()) {
            width = w
            height = h
            radius = r
            val pw = ceil(w).toInt().coerceAtLeast(1)
            val ph = ceil(h).toInt().coerceAtLeast(1)
            node.setPosition(0, 0, pw, ph)
            sourcePaint.shader = LinearGradient(0f, 0f, .35f * w, h, colors, stops, Shader.TileMode.CLAMP)
            val recording = node.beginRecording(pw, ph)
            recording.drawRect(0f, 0f, pw.toFloat(), ph.toFloat(), sourcePaint)
            node.endRecording()
            shader.setFloatUniform("extent", w, h)
            shader.setFloatUniform("radius", r)
            // RenderEffect snapshots the uniforms. Only a geometry or palette change needs a new effect.
            node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
            dirty = false
        }
        canvas.drawRenderNode(node)
    }

    private companion object {
        const val PROGRAM = """
            uniform shader content;
            uniform float2 extent;
            uniform float radius;
            layout(color) uniform half4 rimLight;
            layout(color) uniform half4 rimShadow;

            half4 main(float2 p) {
                float2 size = max(extent, float2(1.0));
                float2 c = p - 0.5 * size;
                float2 q = abs(c) - (0.5 * size - radius);
                float2 outside = max(q, float2(0.0));
                float len = length(outside);
                float d = len + min(max(q.x, q.y), 0.0) - radius;
                float2 axis = q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0);
                float2 normal = sign(c) * (len > 0.001 ? outside / max(len, 0.001) : axis);

                float rim = 1.0 - smoothstep(0.0, clamp(radius, 1.0, 6.0), max(-d, 0.0));
                float2 bent = p - normal * 1.75 * rim;
                float2 split = normal * 0.19 * rim;
                float2 lo = float2(0.5);
                float2 hi = size - lo;
                half4 mid = content.eval(clamp(bent, lo, hi));
                half3 rgb = half3(content.eval(clamp(bent + split, lo, hi)).r, mid.g,
                                  content.eval(clamp(bent - split, lo, hi)).b);
                rgb /= max(mid.a, 0.001);
                float light = dot(normal, float2(-0.6, -0.8));
                float edge = 1.0 - smoothstep(0.15, 1.25, abs(d + 0.55));
                rgb = mix(rgb, rimLight.rgb, rimLight.a * (edge * max(light, 0.0) + 0.055 * rim * rim));
                rgb = mix(rgb, rimShadow.rgb, rimShadow.a * edge * max(-light, 0.0));
                half alpha = mid.a * (1.0 - smoothstep(-0.5, 0.5, d));
                return half4(clamp(rgb, 0.0, 1.0) * alpha, alpha);
            }
        """
    }
}
