package dev.slate.ime.input

data class TouchBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom
}

class TouchStateMachine {
    enum class State { IDLE, PRESSED, SWIPING }
    enum class Result { NONE, TAP, SWIPE }

    var state = State.IDLE
        private set
    private var initialBounds: TouchBounds? = null
    private var startX = 0f
    private var startY = 0f
    private var thresholdSquared = 0f
    private var canGlide = false

    fun press(x: Float, y: Float, bounds: TouchBounds, glide: Boolean = true) {
        startX = x
        startY = y
        initialBounds = bounds
        val threshold = 0.55f * bounds.width
        thresholdSquared = threshold * threshold
        canGlide = glide
        state = State.PRESSED
    }

    /** True for the single transition that begins a trace. */
    fun move(x: Float, y: Float): Boolean {
        val bounds = initialBounds ?: return false
        if (state != State.PRESSED) return false
        val dx = x - startX
        val dy = y - startY
        if (!canGlide) {
            if (!bounds.contains(x, y)) cancel()
            return false
        }
        if (bounds.contains(x, y) && dx * dx + dy * dy <= thresholdSquared) return false
        state = State.SWIPING
        return true
    }

    fun release(x: Float, y: Float): Result {
        move(x, y)
        val result = when (state) {
            State.IDLE -> Result.NONE
            State.PRESSED -> Result.TAP
            State.SWIPING -> Result.SWIPE
        }
        cancel()
        return result
    }

    fun cancel() {
        state = State.IDLE
        initialBounds = null
    }
}
