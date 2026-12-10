package dev.slate.ime.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

class CandidateBarView(context: Context) : LinearLayout(context) {
    var onChoose: (String) -> Unit = {}
    var onExpanded: (Boolean) -> Unit = {}
    var isExpanded = false
        private set

    private val density = resources.displayMetrics.density
    private var theme = GlassTheme.resolve(context)
    private val painter = GlassSurfacePainter(context, candidateOnly = true)
    private var candidates: List<String> = emptyList()

    private val source = TextView(context).apply {
        textSize = 12f
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(8), 0, dp(8), 0)
        visibility = GONE
    }
    private val scroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
    }
    private val words = object : LinearLayout(context) {
        private val lensBounds = RectF()

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            painter.resize(w, h)
        }

        override fun dispatchDraw(canvas: Canvas) {
            val first = getChildAt(0)
            if (first != null && first.visibility == VISIBLE) {
                // A single-line TextView scrolls its own canvas. The capsule follows its actual row bounds.
                val inset = if (first.height >= dp(40)) dp(4) else dp(1)
                lensBounds.set(
                    (first.left + dp(2)).toFloat(), (first.top + inset).toFloat(),
                    (first.right - dp(2)).toFloat(), (first.bottom - inset).toFloat()
                )
                painter.drawLens(canvas, lensBounds, LensKind.CANDIDATE)
            }
            super.dispatchDraw(canvas)
        }
    }
    private var boundCount = 0
    private fun rowBatchSize(): Int {
        val viewport = scroll.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        return 3 * (viewport / dp(52).coerceAtLeast(1) + 1)
    }

    private fun bindRow(from: Int, end: Int) {
        for (i in from until end) {
            val choice = if (i < words.childCount) words.getChildAt(i) as Choice
            else Choice(context, gridCell = false).also {
                words.addView(it, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
            }
            choice.visibility = VISIBLE
            choice.bind(candidates[i], i == 0)
        }
        boundCount = end
    }

    private val extendRow = Runnable {
        if (!isExpanded && scroll.width > 0 && words.width - scroll.scrollX <= scroll.width * 2) {
            bindRow(boundCount, minOf(candidates.size, boundCount + rowBatchSize()))
        }
    }

    private val stackedSpelling = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
    private val stackedWords = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
    private val inlineSpelling = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
    private val inlineWords = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
    private val strip = object : LinearLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val inline = isExpanded || source.visibility == VISIBLE &&
                MeasureSpec.getSize(heightMeasureSpec) < source.lineHeight * 2.6f + dp(12)
            val axis = if (inline) HORIZONTAL else VERTICAL
            if (axis != orientation) {
                orientation = axis
                source.layoutParams = if (inline) inlineSpelling else stackedSpelling
                scroll.layoutParams = if (inline) inlineWords else stackedWords
            }
            val limit = if (inline && !isExpanded) MeasureSpec.getSize(widthMeasureSpec) / 3 else Int.MAX_VALUE
            if (source.maxWidth != limit) source.maxWidth = limit
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
    private val toggle = ExpandButton(context)
    private val header = LinearLayout(context)
    private val headerSize = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    private val adapter = object : BaseAdapter() {
        override fun getCount() = candidates.size
        override fun getItem(position: Int) = candidates[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val choice = convertView as? Choice ?: Choice(context, gridCell = true)
            choice.bind(getItem(position), position == 0)
            return choice
        }
    }
    private val grid = GridView(context).apply {
        numColumns = GridView.AUTO_FIT
        stretchMode = GridView.STRETCH_COLUMN_WIDTH
        columnWidth = dp(96)
        overScrollMode = OVER_SCROLL_NEVER
        selector = ColorDrawable(Color.TRANSPARENT)
        visibility = GONE
        adapter = this@CandidateBarView.adapter
    }

    init {
        orientation = VERTICAL
        setPadding(dp(8), dp(4), dp(8), 0)
        strip.orientation = VERTICAL
        strip.addView(source, stackedSpelling)
        scroll.setOnScrollChangeListener { _, x, _, previous, _ ->
            if (x > previous && boundCount < candidates.size && words.width - x <= scroll.width * 2) {
                removeCallbacks(extendRow)
                postOnAnimation(extendRow)
            }
        }
        scroll.addView(words, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        strip.addView(scroll, stackedWords)
        header.addView(strip, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        header.addView(toggle, LayoutParams(dp(48), LayoutParams.MATCH_PARENT))
        addView(header, headerSize)
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        applyTheme(theme)
    }

    fun applyTheme(theme: GlassTheme) {
        this.theme = theme
        painter.applyTheme(theme)
        source.setTextColor(theme.secondaryText)
        words.invalidate()
        toggle.invalidate()
        for (i in 0 until words.childCount) (words.getChildAt(i) as Choice).restyle()
        adapter.notifyDataSetChanged()
    }

    fun setCandidates(items: List<String>, spelling: String, prediction: Boolean = false) {
        val label = if (prediction && items.isNotEmpty()) "联想" else spelling
        val changed = candidates != items || source.text.toString() != label
        if (!changed) return
        removeCallbacks(extendRow)
        candidates = items
        source.text = label
        source.contentDescription = when {
            label.isEmpty() -> null
            prediction -> "联想候选"
            else -> "拼音 $spelling"
        }
        source.visibility = if (label.isEmpty()) GONE else VISIBLE
        // Populate a few viewports immediately. Flinging extends the native row before it reaches the end.
        bindRow(0, minOf(items.size, rowBatchSize()))
        for (i in boundCount until words.childCount) words.getChildAt(i).visibility = GONE
        toggle.visibility = if (items.isEmpty()) GONE else VISIBLE
        if (items.isEmpty()) collapse()
        adapter.notifyDataSetChanged()
        grid.setSelection(0)
        scroll.scrollTo(0, 0)
        words.invalidate()
    }

    fun collapse() = setExpanded(false)

    private fun setExpanded(value: Boolean) {
        if (value == isExpanded || value && candidates.isEmpty()) return
        isExpanded = value
        headerSize.height = if (value) dp(44) else LayoutParams.MATCH_PARENT
        header.layoutParams = headerSize
        scroll.visibility = if (value) GONE else VISIBLE
        grid.visibility = if (value) VISIBLE else GONE
        toggle.contentDescription = if (value) "收起候选" else "展开候选"
        toggle.invalidate()
        if (value) grid.setSelection(0)
        onExpanded(value)
    }

    private fun dp(value: Int) = (value * density).roundToInt()

    private inner class ExpandButton(context: Context) : View(context) {
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val chevron = Path().apply {
            moveTo(-6f * density, -2.5f * density)
            lineTo(0f, 3f * density)
            lineTo(6f * density, -2.5f * density)
        }

        init {
            contentDescription = "展开候选"
            visibility = GONE
            isFocusable = true
            setOnClickListener { setExpanded(!isExpanded) }
        }

        override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"

        override fun onDraw(canvas: Canvas) {
            ink.color = if (isPressed || isFocused) theme.text else theme.secondaryText
            canvas.save()
            canvas.translate(width * 0.5f, height * 0.5f)
            if (isExpanded) canvas.rotate(180f)
            canvas.drawPath(chevron, ink)
            canvas.restore()
        }
    }

    private inner class Choice(context: Context, gridCell: Boolean) : TextView(context) {
        private var word = ""
        private var leading = false
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density
        }

        init {
            textSize = 17f
            gravity = Gravity.CENTER
            includeFontPadding = false
            if (gridCell) {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                minHeight = dp(48)
            } else {
                isSingleLine = true
                minWidth = dp(52)
            }
            val padding = if (gridCell) dp(4) else dp(12)
            setPadding(padding, 0, padding, 0)
            isFocusable = true
            defaultFocusHighlightEnabled = false
            setOnClickListener {
                onChoose(word)
                collapse()
            }
        }

        fun bind(word: String, leading: Boolean) {
            if (this.word == word && this.leading == leading) return
            this.word = word
            this.leading = leading
            text = word
            contentDescription = if (leading) "首选，$word" else word
            restyle()
        }

        fun restyle() {
            typeface = if (leading) MEDIUM else Typeface.DEFAULT
            setTextColor(if (leading) theme.accent else theme.text)
            ring.color = theme.text
            invalidate()
        }

        override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"

        override fun onDraw(canvas: Canvas) {
            if (isFocused || isPressed) {
                val inset = 2f * density
                val radius = 8f * density
                canvas.save()
                canvas.translate(scrollX.toFloat(), scrollY.toFloat())
                canvas.drawRoundRect(inset, inset, width - inset, height - inset, radius, radius, ring)
                canvas.restore()
            }
            super.onDraw(canvas)
        }
    }

    private companion object {
        val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
}
