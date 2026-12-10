package dev.slate.ime.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

class CandidateBarView(context: Context) : LinearLayout(context) {
    var onChoose: (String) -> Unit = {}
    private val density = resources.displayMetrics.density
    private var theme = GlassTheme.resolve(context)
    private val painter = GlassSurfacePainter(context, candidateOnly = true)
    private val source = TextView(context).apply {
        textSize = 12f
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(8), 0, dp(8), 0)
        visibility = View.GONE
    }
    private val scroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        isFillViewport = false
        overScrollMode = OVER_SCROLL_NEVER
        isHorizontalFadingEdgeEnabled = false
    }
    private val words = object : LinearLayout(context) {
        private val lensBounds = RectF()

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            painter.resize(w, h)
        }

        override fun dispatchDraw(canvas: Canvas) {
            val first = getChildAt(0)
            if (first != null && first.visibility == View.VISIBLE) {
                // Use the row coordinate system. A centered single-line TextView scrolls its own canvas.
                val insetY = if (first.height >= dp(40)) dp(4) else dp(1)
                lensBounds.set(
                    (first.left + dp(2)).toFloat(), (first.top + insetY).toFloat(),
                    (first.right - dp(2)).toFloat(), (first.bottom - insetY).toFloat()
                )
                painter.drawLens(canvas, lensBounds, LensKind.CANDIDATE)
            }
            super.dispatchDraw(canvas)
        }
    }

    private val stackedSpelling = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
    private val stackedWords = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
    private val inlineSpelling = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
    private val inlineWords = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)

    init {
        orientation = VERTICAL
        setPadding(dp(8), dp(4), dp(8), 0)
        addView(source, stackedSpelling)
        scroll.addView(words, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        addView(scroll, stackedWords)
        applyTheme(theme)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = MeasureSpec.getSize(heightMeasureSpec)
        // Keep a full line for candidates on a short landscape keyboard or at large font scales.
        val inline = source.visibility == View.VISIBLE &&
            MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED &&
            height < source.lineHeight * 2.6f + dp(12)
        val axis = if (inline) HORIZONTAL else VERTICAL
        if (axis != orientation) {
            orientation = axis
            source.layoutParams = if (inline) inlineSpelling else stackedSpelling
            scroll.layoutParams = if (inline) inlineWords else stackedWords
        }
        val widthLimit = if (inline) MeasureSpec.getSize(widthMeasureSpec) / 3 else Int.MAX_VALUE
        if (source.maxWidth != widthLimit) source.maxWidth = widthLimit
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun applyTheme(theme: GlassTheme) {
        this.theme = theme
        painter.applyTheme(theme)
        source.setTextColor(theme.secondaryText)
        words.invalidate()
        for (i in 0 until words.childCount) (words.getChildAt(i) as Choice).restyle()
    }

    fun setCandidates(items: List<String>, spelling: String) {
        source.text = spelling
        source.contentDescription = if (spelling.isEmpty()) null else "拼音 $spelling"
        source.visibility = if (spelling.isEmpty()) View.GONE else View.VISIBLE
        for (i in items.indices) {
            val choice = if (i < words.childCount) {
                words.getChildAt(i) as Choice
            } else {
                Choice(context, i == 0).also {
                    words.addView(it, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
                }
            }
            choice.visibility = View.VISIBLE
            choice.text = items[i]
            choice.contentDescription = if (i == 0) "首选，${items[i]}" else items[i]
        }
        for (i in items.size until words.childCount) words.getChildAt(i).visibility = View.GONE
        words.invalidate()
        scroll.scrollTo(0, 0)
    }

    private fun dp(value: Int) = (value * density).roundToInt()

    private inner class Choice(context: Context, private val leading: Boolean) : TextView(context) {
        private val bounds = RectF()
        private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = resources.displayMetrics.density
        }

        init {
            textSize = 17f
            typeface = if (leading) MEDIUM else Typeface.DEFAULT
            gravity = Gravity.CENTER
            includeFontPadding = false
            isSingleLine = true
            setPadding(dp(12), 0, dp(12), 0)
            minWidth = dp(52)
            isFocusable = true
            defaultFocusHighlightEnabled = false
            setOnClickListener { onChoose(text.toString()) }
            restyle()
        }

        fun restyle() {
            setTextColor(if (leading) theme.accent else theme.text)
            focusPaint.color = theme.text
            invalidate()
        }

        override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            // Keep compact landscape candidates tall enough for the type.
            val insetY = if (h >= dp(40)) dp(4) else dp(1)
            bounds.set(dp(2).toFloat(), insetY.toFloat(), (w - dp(2)).toFloat(), (h - insetY).toFloat())
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            if (isFocused || isPressed) {
                val radius = bounds.height() * 0.5f
                canvas.save()
                canvas.translate(scrollX.toFloat(), scrollY.toFloat())
                canvas.drawRoundRect(bounds, radius, radius, focusPaint)
                canvas.restore()
            }
            super.onDraw(canvas)
        }
    }

    private companion object {
        val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
}
