package dev.slate.ime.ui

import android.annotation.TargetApi
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build

enum class LensKind { CANDIDATE, PREVIEW, PRESS }

/** The optical field is generated in lens coordinates. Window blur belongs to the compositor. */
@TargetApi(Build.VERSION_CODES.TIRAMISU)
internal class LiquidGlassShader(private val kind: LensKind) {
    private val shader = RuntimeShader(PROGRAM)
    private val paint = Paint().apply { shader = this@LiquidGlassShader.shader }

    private var lastWidth = Float.NaN
    private var lastHeight = Float.NaN
    private var lastRadius = Float.NaN
    private var lastX = Float.NaN
    private var lastY = Float.NaN

    init {
        shader.setFloatUniform("surface", kind.ordinal.toFloat())
        shader.setFloatUniform("contact", 0f, 0f)
    }

    fun applyTheme(theme: GlassTheme) {
        shader.setColorUniform("glassColor", if (theme.dark) 0xff404447.toInt() else 0xfff6f7f7.toInt())
        shader.setFloatUniform("night", if (theme.dark) 1f else 0f)
    }

    fun draw(canvas: Canvas, width: Float, height: Float, radius: Float, x: Float, y: Float) {
        if (width != lastWidth || height != lastHeight) {
            shader.setFloatUniform("extent", width, height)
            lastWidth = width
            lastHeight = height
        }
        if (radius != lastRadius) {
            shader.setFloatUniform("radius", radius)
            lastRadius = radius
        }
        if (kind == LensKind.PRESS && (x != lastX || y != lastY)) {
            shader.setFloatUniform("contact", x, y)
            lastX = x
            lastY = y
        }
        canvas.drawRect(0f, 0f, width, height, paint)
    }

    private companion object {
        const val PROGRAM = """
            uniform float2 extent;
            uniform float2 contact;
            uniform float radius;
            uniform float night;
            uniform float surface;
            layout(color) uniform half4 glassColor;

            float field(float2 p) {
                float2 uv = p / extent;
                float shoulder = 1.0 - smoothstep(0.0, 0.72, 0.22 * uv.x + 0.78 * uv.y);
                float line = 1.0 - smoothstep(0.0, 0.17, abs(uv.y + 0.16 * uv.x - 0.18));
                return 0.032 * shoulder + 0.018 * line;
            }

            half4 main(float2 p) {
                float2 c = p - 0.5 * extent;
                float2 q = abs(c) - (0.5 * extent - radius);
                float2 outside = max(q, float2(0.0));
                float d = length(outside) + min(max(q.x, q.y), 0.0) - radius;
                float2 axis = q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0);
                float2 n = sign(c) * (length(outside) > 0.001
                    ? outside / max(length(outside), 0.001) : axis);

                float rim = 1.0 - smoothstep(0.0, min(6.0, radius), max(-d, 0.0));
                float2 bent = p + n * (1.7 * rim);
                float2 split = n * (0.19 * rim);
                float3 sheen = float3(field(bent + split), field(bent), field(bent - split));
                float edge = 1.0 - smoothstep(0.2, 1.25, abs(d + 0.55));
                float direction = dot(n, float2(-0.60, -0.80));
                float spec = edge * (max(direction, 0.0) * 0.23 + min(direction, 0.0) * 0.13);
                float glint = 1.0 - smoothstep(0.0, max(0.95 * extent.y, 1.0), length(p - contact));
                float press = step(1.5, surface);
                float3 rgb = float3(glassColor.rgb) + sheen - 0.025 + spec + 0.022 * rim * rim;
                rgb += press * glint * (0.14 + 0.08 * night);
                float alpha = mix(0.89 + 0.07 * step(0.5, surface),
                                  0.055 + 0.11 * glint + 0.12 * edge, press);
                alpha *= 1.0 - smoothstep(-0.5, 0.5, d);
                return half4(clamp(rgb, 0.0, 1.0) * alpha, alpha);
            }
        """
    }
}
