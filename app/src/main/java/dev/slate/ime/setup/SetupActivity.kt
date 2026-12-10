package dev.slate.ime.setup

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import dev.slate.ime.R
import dev.slate.ime.ime.SwipeImeService
import dev.slate.ime.ui.CandidateBarView
import dev.slate.ime.ui.GlassTheme
import dev.slate.ime.ui.KeyboardView
import kotlin.math.roundToInt

class SetupActivity : Activity() {
    private val ink get() = getColor(R.color.setup_ink)
    private val muted get() = getColor(R.color.setup_muted)
    private val line get() = getColor(R.color.setup_line)
    private val field get() = getColor(R.color.setup_field)

    private lateinit var enableAction: Button
    private lateinit var selectAction: Button
    private lateinit var lightOption: RadioButton
    private lateinit var darkOption: RadioButton
    private lateinit var previewSection: LinearLayout
    private lateinit var previewFrame: FrameLayout
    private lateinit var previewKeys: KeyboardView
    private lateinit var previewBar: CandidateBarView
    private var previewDark = false

    private val settingsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refreshSteps()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        previewDark = savedInstanceState?.getBoolean("previewDark") ?: GlassTheme.resolve(this).dark
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(getColor(R.color.setup_paper))
        }
        val body = object : LinearLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = minOf(MeasureSpec.getSize(widthMeasureSpec), dp(600))
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(dp(20), dp(24), dp(20), dp(24))
            isFocusableInTouchMode = true
        }
        val page = FrameLayout(this)
        page.addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
        scroll.addView(page)
        setContentView(scroll)
        val heading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, dp(40), dp(40))
        heading.addView(label(getString(R.string.app_name), 28, medium = true),
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(12) })
        body.addView(heading)
        body.addView(rule(), params(top = 20, height = 1))
        enableAction = addStep(body, "01", "启用输入法") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        selectAction = addStep(body, "02", "选择输入法") {
            getSystemService(InputMethodManager::class.java).showInputMethodPicker()
        }

        previewSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(previewSection, params(top = 24))
        previewSection.addView(label("主题预览", 17, medium = true))
        val options = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        lightOption = themeOption("浅色")
        darkOption = themeOption("深色")
        options.background = shape(field, 8, line)
        options.setPadding(dp(4), dp(4), dp(4), dp(4))
        options.addView(lightOption, RadioGroup.LayoutParams(0, WRAP_CONTENT, 1f))
        options.addView(darkOption, RadioGroup.LayoutParams(0, WRAP_CONTENT, 1f))
        previewSection.addView(options, params(top = 8))
        previewSection.addView(buildPreview(), params(top = 8))
        options.check(if (previewDark) darkOption.id else lightOption.id)
        options.setOnCheckedChangeListener { _, checked ->
            previewDark = checked == darkOption.id
            refreshPreview()
        }
        refreshPreview()

        val typingLabel = label("本地试打", 17, medium = true)
        body.addView(typingLabel, params(top = 24))
        val typingField = EditText(this).apply {
            id = R.id.slate_test_input
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_FULLSCREEN
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            hint = "在这里点按或滑行输入"
            textSize = 17f
            gravity = Gravity.TOP or Gravity.START
            minLines = 2
            maxLines = 5
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setTextColor(ink)
            setHintTextColor(muted)
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(field, 8, ink))
                addState(intArrayOf(), shape(field, 8, line))
            }
        }
        typingLabel.labelFor = typingField.id
        body.addView(typingField, params(top = 8))
        configureWindow(scroll)
        refreshSteps()
    }

    private fun addStep(body: LinearLayout, number: String, title: String, action: () -> Unit): Button {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
        }
        row.addView(label(number, 13, color = muted).apply { typeface = Typeface.MONOSPACE },
            LinearLayout.LayoutParams(dp(36), WRAP_CONTENT))
        row.addView(label(title, 16), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val button = Button(this).apply {
            isAllCaps = false
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textSize = 14f
            minWidth = dp(64)
            minimumHeight = dp(48)
            setTextColor(ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(muted, ink)
            ))
            setPadding(dp(8), dp(4), dp(8), dp(4))
            stateListAnimator = null
            background = touchSurface()
            setOnClickListener { action() }
        }
        row.addView(button, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        body.addView(row)
        body.addView(rule(), params(height = 1))
        return button
    }

    private fun themeOption(title: String) = RadioButton(this).apply {
        id = View.generateViewId()
        text = title
        textSize = 14f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        buttonDrawable = null
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        setPadding(dp(8), dp(4), dp(8), dp(4))
    }

    private fun buildPreview(): FrameLayout {
        previewFrame = object : FrameLayout(this) {
            override fun onInterceptTouchEvent(ev: MotionEvent) = true
        }.apply {
            clipToOutline = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        previewBar = CandidateBarView(this).apply {
            isEnabled = false
            setCandidates(listOf("是", "时", "事", "十"), "shi")
        }
        previewKeys = KeyboardView(this).apply { isEnabled = false }
        val sampleHeight = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 36f, resources.displayMetrics)
        inner.addView(previewBar, LinearLayout.LayoutParams(MATCH_PARENT, dp(24) + sampleHeight.roundToInt()))
        inner.addView(previewKeys, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        previewFrame.addView(inner)
        return previewFrame
    }

    private fun refreshPreview() {
        val theme = GlassTheme.resolve(this, previewDark)
        previewFrame.background = shape(theme.panel, 8)
        previewBar.applyTheme(theme)
        previewKeys.applyTheme(theme)
        for (button in listOf(lightOption, darkOption)) {
            button.background = if (button.isChecked) shape(ink, 4) else touchSurface()
            button.setTextColor(if (button.isChecked) field else muted)
        }
    }

    private fun refreshSteps() {
        val inputMethods = getSystemService(InputMethodManager::class.java)
        val service = ComponentName(this, SwipeImeService::class.java)
        val enabled = inputMethods.enabledInputMethodList.any { it.component == service }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val selected = current != null && ComponentName.unflattenFromString(current) == service
        enableAction.text = if (enabled) "已启用" else "去启用"
        selectAction.text = when {
            selected -> "已选择"
            enabled -> "去选择"
            else -> "待启用"
        }
        selectAction.isEnabled = enabled
        enableAction.contentDescription = "启用输入法，" + enableAction.text
        selectAction.contentDescription = "选择输入法，" + selectAction.text
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, settingsObserver
        )
        refreshSteps()
        refreshPreview()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::selectAction.isInitialized) refreshSteps()
    }

    override fun onStop() {
        contentResolver.unregisterContentObserver(settingsObserver)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("previewDark", previewDark)
    }

    @Suppress("DEPRECATION")
    private fun configureWindow(root: View) {
        val light = resources.getBoolean(R.bool.setup_light_bars)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
            root.setOnApplyWindowInsetsListener { view, insets ->
                val padding = insets.getInsets(WindowInsets.Type.systemBars() or
                    WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                val typing = insets.isVisible(WindowInsets.Type.ime())
                applySafeArea(view, padding.left, padding.top, padding.right, padding.bottom, typing)
                insets
            }
        } else {
            val decor = window.decorView
            if (light) decor.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            val visible = Rect()
            val origin = IntArray(2)
            // Older decor fits the status bar, navigation bar and cutout. Only pad the
            // part of the content that still overlaps the IME after the framework lays out.
            root.viewTreeObserver.addOnGlobalLayoutListener {
                decor.getWindowVisibleDisplayFrame(visible)
                decor.getLocationOnScreen(origin)
                val typing = origin[1] + decor.height - visible.bottom > dp(100)
                root.getLocationOnScreen(origin)
                val overlap = (origin[1] + root.height - visible.bottom).coerceAtLeast(0)
                applySafeArea(root, 0, 0, 0, overlap, typing)
            }
        }
        root.requestApplyInsets()
    }

    private fun applySafeArea(view: View, left: Int, top: Int, right: Int, bottom: Int, typing: Boolean) {
        val visibility = if (typing) View.GONE else View.VISIBLE
        val raised = typing && (previewSection.visibility != visibility || bottom > view.paddingBottom)
        if (previewSection.visibility != visibility) previewSection.visibility = visibility
        if (view.paddingLeft != left || view.paddingTop != top || view.paddingRight != right ||
            view.paddingBottom != bottom
        ) {
            view.setPadding(left, top, right, bottom)
        }
        if (raised) view.post {
            (view.findFocus() as? EditText)?.let { input ->
                input.requestRectangleOnScreen(Rect(0, 0, input.width, input.height), true)
            }
        }
    }

    private fun label(value: String, size: Int, medium: Boolean = false, color: Int = ink) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    private fun rule() = View(this).apply { setBackgroundColor(line) }
    private fun params(top: Int = 0, height: Int = WRAP_CONTENT) =
        LinearLayout.LayoutParams(MATCH_PARENT, height).apply { topMargin = dp(top) }

    private fun touchSurface() = RippleDrawable(
        ColorStateList.valueOf(Color.argb(28, Color.red(ink), Color.green(ink), Color.blue(ink))),
        null, shape(Color.WHITE, 4)
    )

    private fun shape(fill: Int, radius: Int, border: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (border != null) setStroke(1, border)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
