package dev.slate.ime.input

import kotlin.math.abs

data class TouchBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom
    fun near(x: Float, y: Float, margin: Float) =
        x >= left - margin && x < right + margin && y >= top - margin && y < bottom + margin
}

class TouchStateMachine {
    enum class State { IDLE, PRESSED, FLICK, SWIPING, CURSOR, HELD, REPEATING }
    enum class Result { NONE, TAP, SWIPE, SECONDARY, DELETE }

    var state = State.IDLE
        private set
    var pointer = -1
        private set
    private var bounds: TouchBounds? = null
    private var startX = 0f
    private var startY = 0f
    private var keyWidth = 1f
    private var cursorX = 0f
    private var canGlide = false
    private var hasSecondary = false
    private var cursorKey = false
    private var repeatKey = false
    private var crossedLetter = false

    fun press(x: Float, y: Float, bounds: TouchBounds, glide: Boolean = true, id: Int = 0,
              secondary: Boolean = false, space: Boolean = false, delete: Boolean = false,
              unit: Float = bounds.width) {
        startX = x
        startY = y
        cursorX = x
        this.bounds = bounds
        keyWidth = unit.coerceAtLeast(1f)
        canGlide = glide
        hasSecondary = secondary
        cursorKey = space
        repeatKey = delete
        crossedLetter = false
        pointer = id
        state = State.PRESSED
    }

    fun canRollTo(id: Int): Boolean = id != pointer &&
        (state == State.PRESSED || state == State.HELD || state == State.REPEATING || state == State.IDLE)

    /** True only on transition to glide. Crossing a second letter disambiguates a vertical trace from a flick. */
    fun move(x: Float, y: Float, otherLetter: Boolean = false): Boolean {
        val area = bounds ?: return false
        if (state == State.REPEATING && !area.near(x, y, .35f * keyWidth)) cancel()
        if (state != State.PRESSED && state != State.FLICK) return false
        crossedLetter = crossedLetter || otherLetter
        val dx = x - startX
        val dy = y - startY
        if (cursorKey && abs(dx) >= .35f * keyWidth && abs(dx) > abs(dy) * 1.2f) {
            state = State.CURSOR
            return false
        }
        if (hasSecondary && !crossedLetter && -dy >= .35f * keyWidth && -dy > abs(dx) * 1.35f) {
            state = State.FLICK
            return false
        }
        state = State.PRESSED
        if (!canGlide) {
            if (!area.near(x, y, .35f * keyWidth)) cancel()
            return false
        }
        val threshold = .55f * keyWidth
        if (!crossedLetter && area.contains(x, y) && dx * dx + dy * dy <= threshold * threshold) return false
        state = State.SWIPING
        return true
    }

    fun cursorSteps(x: Float): Int {
        if (state != State.CURSOR) return 0
        val step = (.35f * keyWidth).coerceAtLeast(1f)
        val count = ((x - cursorX) / step).toInt()
        cursorX += count * step
        return count
    }

    fun hold(): Result {
        if (repeatKey && state == State.REPEATING) return Result.DELETE
        if (state != State.PRESSED) return Result.NONE
        if (repeatKey) {
            state = State.REPEATING
            return Result.DELETE
        }
        if (hasSecondary && !crossedLetter) {
            state = State.HELD
            return Result.SECONDARY
        }
        return Result.NONE
    }

    fun release(x: Float, y: Float, otherLetter: Boolean = false): Result {
        move(x, y, otherLetter)
        val result = when (state) {
            State.PRESSED -> Result.TAP
            State.SWIPING -> Result.SWIPE
            State.FLICK -> Result.SECONDARY
            else -> Result.NONE
        }
        cancel()
        return result
    }

    fun cancel() {
        state = State.IDLE
        bounds = null
        pointer = -1
    }

    companion object {
        const val ALTERNATE_MS = 300L
        const val REPEAT_START_MS = 410L
        const val REPEAT_MS = 65L
    }
}
