package dev.slate.ime.ui

import android.content.Context
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeProvider
import dev.slate.ime.decoder.Vec2
import dev.slate.ime.input.TouchStateMachine
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt

class KeyboardView(context: Context) : ViewGroup(context) {
    var onTap: (String) -> Unit = {}
    var onSwipe: (List<Vec2>) -> Unit = {}
    var onGeometry: (Map<Char, Vec2>) -> Unit = {}
        set(value) {
            field = value
            if (centers.isNotEmpty()) value(centers)
        }
    var glideEnabled = true
        set(value) {
            if (field != value) stopGesture()
            field = value
        }
    var previewEnabled = true
    var enterLabel = "回车"
        set(value) { field = value; invalidate() }

    private val density = resources.displayMetrics.density
    private var theme = GlassTheme.resolve(context)
    private val painter = GlassSurfacePainter(context)
    private val trail = SwipeTrailView(context)
    private val touch = TouchStateMachine()
    private var symbols = false
    private var geometry = KeyboardLayout(emptyList())
    private var centers: Map<Char, Vec2> = emptyMap()
    private var faces: Array<RectF> = emptyArray()
    private val labels = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val actions = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val erase = Path()
    private var baseline = 0f
    private var actionBaseline = 0f
    private var pressed = -1
    private var springKey = -1
    private var springTime = 0L
    private var activePointer = -1
    private var touchX = 0f
    private var touchY = 0f
    private var samples = 0
    private val traceX = FloatArray(512)
    private val traceY = FloatArray(512)
    private val traceTime = LongArray(512)
    private val exploration = KeyboardAccessibility(this, { geometry }, { activate(it) }, { enterLabel })
    private val tick = KeyHaptics(context)
    private val previewRect = RectF()
    private val previewLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private var previewBase = 0f
    private val localPosition = IntArray(2)
    private val rootPosition = IntArray(2)
    private var previewHost: View? = null
    private val preview = object : Drawable() {
        override fun draw(canvas: Canvas) {
            val key = geometry.keys.getOrNull(pressed) ?: return
            painter.drawLens(canvas, previewRect, LensKind.PREVIEW)
            canvas.drawText(key.label, previewRect.centerX(), previewRect.centerY() + previewBase, previewLabel)
        }
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Inherited Android Drawable API")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    init {
        setWillNotDraw(false)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        addView(trail)
        applyTheme(theme)
    }

    fun applyTheme(theme: GlassTheme) {
        this.theme = theme
        painter.applyTheme(theme)
        trail.applyTheme(theme)
        labels.color = theme.text
        actions.color = theme.text
        previewLabel.color = theme.text
        if (theme.opaque) springKey = -1
        preview.invalidateSelf()
        invalidate()
    }

    fun setSymbols(enabled: Boolean) {
        if (symbols == enabled) return
        stopGesture()
        symbols = enabled
        rebuild()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val compact = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val wantedHeight = (if (compact) 160f else 224f) * density
        val w = resolveSize(resources.displayMetrics.widthPixels, widthMeasureSpec)
        val h = resolveSize(wantedHeight.roundToInt(), heightMeasureSpec)
        setMeasuredDimension(w, h)
        trail.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        stopGesture()
        painter.resize(w, h)
        rebuild()
        centers = KeyboardLayout.create(w, h, density, false).keys.asSequence()
            .filter { it.token.length == 1 }.associate { it.token[0] to it.center }
        if (centers.isNotEmpty()) onGeometry(centers)
    }

    private fun rebuild() {
        geometry = KeyboardLayout.create(width, height, density, symbols)
        faces = Array(geometry.keys.size) { i ->
            val r = geometry.keys[i].face
            RectF(r.left, r.top, r.right, r.bottom)
        }
        val first = faces.firstOrNull() ?: return
        labels.textSize = min(22f * density, min(first.width() * .74f, first.height() * .64f))
        actions.textSize = min(15f * density, first.height() * .5f)
        previewLabel.textSize = labels.textSize * 1.2f
        baseline = -(labels.ascent() + labels.descent()) * .5f
        actionBaseline = -(actions.ascent() + actions.descent()) * .5f
        previewBase = -(previewLabel.ascent() + previewLabel.descent()) * .5f
        val d = min(density, first.height() / 20f)
        erase.rewind()
        erase.moveTo(-9f * d, 0f)
        erase.lineTo(-4f * d, -6f * d)
        erase.lineTo(9f * d, -6f * d)
        erase.lineTo(9f * d, 6f * d)
        erase.lineTo(-4f * d, 6f * d)
        erase.close()
        erase.moveTo(-1f * d, -2.5f * d)
        erase.lineTo(4f * d, 2.5f * d)
        erase.moveTo(4f * d, -2.5f * d)
        erase.lineTo(-1f * d, 2.5f * d)
        exploration.reset()
        invalidate()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        trail.layout(0, 0, r - l, b - t)
    }

    override fun onDraw(canvas: Canvas) {
        val elapsed = SystemClock.uptimeMillis() - springTime
        if (elapsed >= 208L) springKey = -1
        for (i in geometry.keys.indices) {
            val key = geometry.keys[i]
            val rect = faces[i]
            val down = i == pressed && touch.state == TouchStateMachine.State.PRESSED
            val bouncing = i == springKey
            val transform = (down || bouncing) && !theme.opaque
            if (transform) {
                val scale = if (down) .96f else (1.0 - .04 * exp(-elapsed / 49.0) * cos(elapsed / 30.0)).toFloat()
                canvas.save()
                canvas.scale(scale, scale, rect.centerX(), rect.centerY())
            }
            val enter = key.token == KeyboardLayout.ENTER
            painter.drawKey(canvas, rect, key.action, enter)
            if (down) painter.drawLens(canvas, rect, LensKind.PRESS, touchX, touchY)
            if (key.token == KeyboardLayout.BACKSPACE) {
                glyph.color = theme.text
                canvas.save()
                canvas.translate(rect.centerX(), rect.centerY())
                canvas.drawPath(erase, glyph)
                canvas.restore()
            } else {
                val isTextKey = key.token.length == 1
                val paint = if (isTextKey) labels else actions
                paint.color = if (enter) theme.onAccent else theme.text
                val label = if (enter) enterLabel else key.label
                canvas.drawText(label, rect.centerX(), rect.centerY() + if (isTextKey) baseline else actionBaseline, paint)
            }
            if (transform) canvas.restore()
            if (i == exploration.focusedKey) {
                glyph.color = theme.text
                canvas.drawRoundRect(rect, 8f * density, 8f * density, glyph)
            }
        }
        if (springKey >= 0) postInvalidateOnAnimation()
    }

    private fun showPreview() {
        val key = geometry.keys[pressed]
        if (!previewEnabled || key.token.length != 1) return
        val host = rootView
        getLocationInWindow(localPosition)
        host.getLocationInWindow(rootPosition)
        val ox = localPosition[0] - rootPosition[0]
        val oy = localPosition[1] - rootPosition[1]
        val face = faces[pressed]
        val w = min(host.width.toFloat(), min(56f * density, face.width() * 1.48f))
        val h = min(host.height.toFloat(), min(44f * density, face.height() * 1.1f))
        val x = (ox + face.centerX() - w * .5f).coerceIn(0f, (host.width - w).coerceAtLeast(0f))
        val y = (oy + face.top - h - 2f * density).coerceAtLeast(0f)
        previewRect.set(x, y, x + w, y + h)
        preview.setBounds(x.toInt(), y.toInt(), (x + w + 1).toInt(), (y + h + 1).toInt())
        previewHost = host
        host.overlay.add(preview)
    }

    private fun hidePreview() {
        previewHost?.overlay?.remove(preview)
        previewHost = null
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stopGesture()
                pressed = geometry.hit(event.x, event.y)
                if (pressed < 0) return false
                activePointer = event.getPointerId(0)
                touchX = event.x
                touchY = event.y
                val key = geometry.keys[pressed]
                touch.press(touchX, touchY, key.bounds, !symbols && key.token.length == 1 && glideEnabled)
                append(touchX, touchY, event.eventTime)
                tick.play(this)
                showPreview()
                invalidate()
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val pointer = event.findPointerIndex(activePointer)
                if (pointer < 0) return true
                for (i in 0 until event.historySize) {
                    advance(event.getHistoricalX(pointer, i), event.getHistoricalY(pointer, i), event.getHistoricalEventTime(i))
                }
                advance(event.getX(pointer), event.getY(pointer), event.eventTime)
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val result = touch.release(touchX, touchY)
                    if (result == TouchStateMachine.Result.TAP) performClick()
                    finish(result, event.eventTime)
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> stopGesture()
        }
        return true
    }

    private fun append(x: Float, y: Float, time: Long) {
        if (samples > 0 && traceX[samples - 1] == x && traceY[samples - 1] == y) return
        // Compact exceptionally long traces in place, preserving the original start.
        if (samples == traceX.size) {
            for (i in 1 until samples / 2) {
                traceX[i] = traceX[i * 2]
                traceY[i] = traceY[i * 2]
                traceTime[i] = traceTime[i * 2]
            }
            samples /= 2
        }
        traceX[samples] = x
        traceY[samples] = y
        traceTime[samples] = time
        samples++
    }

    private fun advance(x: Float, y: Float, time: Long) {
        touchX = x
        touchY = y
        append(x, y, time)
        if (touch.move(x, y)) {
            hidePreview()
            for (i in 0 until samples) trail.push(traceX[i], traceY[i], traceTime[i])
            invalidate()
        } else when (touch.state) {
            TouchStateMachine.State.SWIPING -> trail.push(x, y, time)
            TouchStateMachine.State.PRESSED -> invalidate()
            TouchStateMachine.State.IDLE -> if (pressed >= 0) {
                pressed = -1
                hidePreview()
                invalidate()
            }
        }
    }

    private fun finish(result: TouchStateMachine.Result, time: Long) {
        val key = pressed
        activePointer = -1
        pressed = -1
        hidePreview()
        when (result) {
            TouchStateMachine.Result.TAP -> {
                springKey = if (theme.opaque) -1 else key
                springTime = SystemClock.uptimeMillis()
                activate(key)
            }
            TouchStateMachine.Result.SWIPE -> {
                tick.play(this)
                trail.release(time)
                val path = ArrayList<Vec2>(samples)
                for (i in 0 until samples) path.add(Vec2(
                    (traceX[i] / width).coerceIn(0f, 1f), (traceY[i] / height).coerceIn(0f, 1f)))
                onSwipe(path)
            }
            TouchStateMachine.Result.NONE -> Unit
        }
        invalidate()
    }

    private fun activate(index: Int) {
        val key = geometry.keys.getOrNull(index) ?: return
        if (key.token == KeyboardLayout.MODE) setSymbols(!symbols) else onTap(key.token)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun stopGesture() {
        touch.cancel()
        activePointer = -1
        pressed = -1
        springKey = -1
        samples = 0
        hidePreview()
        trail.clear()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isEnabled) tick.attach()
    }

    override fun onDetachedFromWindow() {
        tick.detach()
        stopGesture()
        super.onDetachedFromWindow()
    }

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = exploration
    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        exploration.hover(event) || super.dispatchHoverEvent(event)
}

@Suppress("DEPRECATION")
private class KeyHaptics(private val context: Context) {
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31)
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    else context.getSystemService(Vibrator::class.java)

    private val effect = if (Build.VERSION.SDK_INT >= 30 && vibrator != null &&
        vibrator.arePrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)[0]) {
        VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, .42f).compose()
    } else null

    private var allowed = false
    private var observing = false
    private val preference = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = readPreference()
    }

    private fun readPreference() {
        allowed = Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
    }

    fun attach() {
        if (effect == null || observing) return
        context.contentResolver.registerContentObserver(
            Settings.System.getUriFor(Settings.System.HAPTIC_FEEDBACK_ENABLED), false, preference
        )
        observing = true
        readPreference()
    }

    fun detach() {
        if (observing) context.contentResolver.unregisterContentObserver(preference)
        observing = false
    }

    fun play(view: View) {
        if (!view.isHapticFeedbackEnabled) return
        if (effect == null) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        } else if (allowed) {
            vibrator?.vibrate(effect)
        }
    }
}
