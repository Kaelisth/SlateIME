package dev.slate.ime.ime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import dev.slate.ime.R
import dev.slate.ime.decoder.SwipeDecoder
import dev.slate.ime.decoder.SwipePinyinDecoder
import dev.slate.ime.decoder.Vec2
import dev.slate.ime.engine.Lexicon
import dev.slate.ime.engine.LocalPinyinEngine
import dev.slate.ime.engine.PhrasePairs
import dev.slate.ime.engine.PinyinEngine
import dev.slate.ime.ui.CandidateBarView
import dev.slate.ime.ui.GlassTheme
import dev.slate.ime.ui.KeyboardView
import dev.slate.ime.ui.LetterCase
import java.util.function.Consumer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class SwipeImeService : InputMethodService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var dictionary: Deferred<Lexicon>
    private lateinit var conversion: Deferred<PinyinEngine>
    private lateinit var englishWords: Deferred<Map<String, Int>>
    private val preferences by lazy { createDeviceProtectedStorageContext().getSharedPreferences("keyboard", MODE_PRIVATE) }
    private var language = InputLanguage.CHINESE
    private var layoutCenters: Map<Char, Vec2> = emptyMap()
    private var geometryDecoder: Deferred<SwipeDecoder>? = null
    private var englishDecoder: Deferred<SwipeDecoder>? = null

    private var panel: LinearLayout? = null
    private var keyboard: KeyboardView? = null
    private var strip: CandidateBarView? = null
    private var shown = Choices()
    private var keys: Channel<suspend EditorSession.() -> Unit>? = null
    private var worker: Job? = null
    private val lookupDispatcher = Dispatchers.Default.limitedParallelism(1)
    private var editor: AndroidEditor? = null
    private val settingsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refreshMaterial()
    }
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshMaterial()
    }
    private val blurListener = Consumer<Boolean> { refreshMaterial() }

    override fun onCreate() {
        setTheme(R.style.SlateImeWindow)
        super.onCreate()
        dictionary = scope.async(Dispatchers.IO) {
            assets.open("pinyin_lexicon.tsv").bufferedReader(Charsets.UTF_8).use(Lexicon::read)
        }
        conversion = scope.async(Dispatchers.Default) {
            val pairs = withContext(Dispatchers.IO) {
                assets.open("next_word_lexicon.tsv").bufferedReader().use(PhrasePairs::read)
            }
            LocalPinyinEngine(dictionary.await(), pairs)
        }
        englishWords = scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
            assets.open("en_lexicon.tsv").bufferedReader().useLines { lines ->
                lines.filter { it.isNotBlank() && !it.startsWith('#') }.associate {
                    val (word, frequency) = it.split('\t')
                    word to frequency.toInt()
                }
            }
        }
        observeMaterialSetting(Settings.Secure.getUriFor("high_text_contrast_enabled"))
        observeMaterialSetting(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE))
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(powerReceiver, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(powerReceiver, filter)
        if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(WindowManager::class.java).addCrossWindowBlurEnabledListener(blurListener)
        }
    }

    private fun observeMaterialSetting(uri: Uri) {
        try {
            contentResolver.registerContentObserver(uri, false, settingsObserver)
        } catch (_: SecurityException) {
            // Restricted OEM settings are re-evaluated when the window becomes visible.
        }
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onCreateInputView(): View {
        val bar = CandidateBarView(this)
        val board = KeyboardView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, candidateHeight()))
            addView(board, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            if (Build.VERSION.SDK_INT >= 30) {
                // Edge-to-edge IME windows can extend under the system navigation buttons.
                setOnApplyWindowInsetsListener { view, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout())
                    view.setPadding(bars.left, 0, bars.right, bars.bottom)
                    insets
                }
            } else if (Build.VERSION.SDK_INT >= 28) {
                setOnApplyWindowInsetsListener { view, insets ->
                    val cutout = insets.displayCutout
                    view.setPadding(cutout?.safeInsetLeft ?: 0, 0, cutout?.safeInsetRight ?: 0, cutout?.safeInsetBottom ?: 0)
                    insets
                }
            }
        }
        strip = bar
        keyboard = board
        panel = body
        bar.onExpanded = { expanded ->
            val size = candidateHeight() + if (expanded) board.height else 0
            bar.layoutParams = bar.layoutParams.apply { height = size }
            board.visibility = if (expanded) View.GONE else View.VISIBLE
        }
        bar.onChoose = { word ->
            val snapshot = shown
            bar.collapse()
            keys?.trySend { choose(word, snapshot) }
        }
        board.onTap = { key ->
            if (key == "LANGUAGE") switchLanguage() else keys?.trySend { tap(key) }
        }
        board.onGeometry = ::prepareTemplates
        board.onSwipeStart = { keys?.trySend { startSwipe() } }
        board.onSwipe = { path ->
            val english = language == InputLanguage.ENGLISH
            val decoder = if (english) englishDecoder else geometryDecoder
            val casing = board.letterCase
            if (decoder != null && language != InputLanguage.DIRECT) keys?.trySend {
                swipe { decode(decoder, path, english, casing) }
            }
        }
        refreshMaterial()
        showChoices(shown)
        return body
    }

    private fun prepareTemplates(centers: Map<Char, Vec2>) {
        if (layoutCenters == centers) return
        geometryDecoder?.cancel()
        englishDecoder?.cancel()
        layoutCenters = centers.toMap()
        val snapshot = layoutCenters
        geometryDecoder = scope.async(Dispatchers.Default) { SwipePinyinDecoder(dictionary.await(), snapshot) }
        englishDecoder = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            SwipePinyinDecoder.english(englishWords.await(), snapshot)
        }
    }

    private suspend fun decode(
        decoder: Deferred<SwipeDecoder>, path: List<Vec2>, english: Boolean, casing: LetterCase
    ): Choices = withContext(Dispatchers.Default) {
        val guesses = try {
            decoder.await().decode(path)
        } catch (cancelled: CancellationException) {
            // A layout replacement can cancel its template job while this editing session is still live.
            currentCoroutineContext().ensureActive()
            return@withContext Choices()
        }
        if (english) {
            val words = guesses.map { guess ->
                when (casing) {
                    LetterCase.LOWER -> guess.pinyin
                    LetterCase.INITIAL -> guess.pinyin.replaceFirstChar { it.uppercaseChar() }
                    LetterCase.CAPS -> guess.pinyin.uppercase()
                }
            }
            Choices.words(words)
        } else {
            val engine = conversion.await()
            val spelling = guesses.firstOrNull()?.pinyin.orEmpty()
            Choices.words(engine.candidates(guesses), engine.displaySpelling(spelling))
        }
    }

    private fun switchLanguage() {
        if (language == InputLanguage.DIRECT) return
        val next = if (language == InputLanguage.CHINESE) InputLanguage.ENGLISH else InputLanguage.CHINESE
        language = next
        preferences.edit().putBoolean("chinese", next == InputLanguage.CHINESE).apply()
        keyboard?.setChinese(next == InputLanguage.CHINESE)
        strip?.collapse()
        keys?.trySend { changeLanguage(next) }
    }

    private fun candidateHeight(): Int {
        val compact = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val height = if (compact) 48 else 64
        return (height * resources.displayMetrics.density).roundToInt()
    }

    private fun refreshMaterial() {
        val body = panel ?: return
        val theme = GlassTheme.resolve(this)
        body.setBackgroundColor(theme.panel)
        keyboard?.applyTheme(theme)
        strip?.applyTheme(theme)
        val imeWindow = window.window ?: return
        if (Build.VERSION.SDK_INT >= 31) {
            val wm = getSystemService(WindowManager::class.java)
            val blur = !theme.opaque && wm.isCrossWindowBlurEnabled
            // Background blur is clipped to the IME window. Blur-behind would soften the entire host.
            imeWindow.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            imeWindow.setBackgroundBlurRadius(if (blur) (20 * resources.displayMetrics.density).roundToInt() else 0)
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val flag = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            imeWindow.insetsController?.setSystemBarsAppearance(if (theme.dark) 0 else flag, flag)
        }
    }

    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        stopSession()
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        language = when {
            !acceptsChinese(info) -> InputLanguage.DIRECT
            preferences.getBoolean("chinese", true) -> InputLanguage.CHINESE
            else -> InputLanguage.ENGLISH
        }
        beginSession(info, info.initialSelStart, info.initialSelEnd)
        keyboard?.setChinese(language == InputLanguage.CHINESE)
        val classType = info.inputType and InputType.TYPE_MASK_CLASS
        keyboard?.setSymbols(classType in setOf(InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_DATETIME, InputType.TYPE_CLASS_PHONE))
        keyboard?.glideEnabled = language != InputLanguage.DIRECT
        keyboard?.previewEnabled = !isPassword(info)
        keyboard?.enterLabel = when (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) {
            0 -> when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_GO -> "前往"
                EditorInfo.IME_ACTION_SEARCH -> "搜索"
                EditorInfo.IME_ACTION_SEND -> "发送"
                EditorInfo.IME_ACTION_NEXT -> "下一项"
                EditorInfo.IME_ACTION_PREVIOUS -> "上一项"
                EditorInfo.IME_ACTION_DONE -> "完成"
                else -> "回车"
            }
            else -> "回车"
        }
        refreshMaterial()
    }

    private fun isPassword(info: EditorInfo): Boolean {
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        return when (info.inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            else -> false
        }
    }

    private fun acceptsChinese(info: EditorInfo): Boolean {
        if (info.inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT || isPassword(info)) return false
        return when (info.inputType and InputType.TYPE_MASK_VARIATION) {
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_URI -> false
            else -> true
        }
    }

    private fun beginSession(info: EditorInfo, start: Int, end: Int) {
        stopSession()
        val connection = currentInputConnection ?: return
        val port = AndroidEditor(connection, info, CursorTracker(start, end))
        editor = port
        val queue = Channel<suspend EditorSession.() -> Unit>(Channel.UNLIMITED)
        keys = queue
        worker = scope.launch {
            val session = EditorSession(port, language, { raw ->
                val engine = conversion.await()
                withContext(lookupDispatcher) {
                    val candidates = engine.lookup(raw)
                    currentCoroutineContext().ensureActive()
                    Choices(candidates, engine.displaySpelling(raw), query = raw)
                }
            }, { context ->
                withContext(Dispatchers.Default) { conversion.await().predict(context) }
            }, { next -> if (editor === port) showChoices(next) }, queryScope = this)
            for (command in queue) session.command()
        }
    }

    private fun stopSession() {
        worker?.cancel()
        keys?.cancel()
        worker = null
        keys = null
        editor?.active = false
        editor = null
        strip?.collapse()
        showChoices(Choices())
    }

    private fun showChoices(next: Choices) {
        shown = next
        strip?.setCandidates(next.words, next.spelling, next.prediction)
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        val port = editor ?: return
        if (port.cursor.accepts(newSelStart, newSelEnd, candidatesStart, candidatesEnd)) return
        val info = currentInputEditorInfo ?: return
        beginSession(info, newSelStart, newSelEnd)
        if (candidatesStart >= 0) currentInputConnection?.finishComposingText()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stopSession()
        super.onFinishInputView(finishingInput)
    }

    override fun onFinishInput() {
        stopSession()
        super.onFinishInput()
    }

    override fun onDestroy() {
        contentResolver.unregisterContentObserver(settingsObserver)
        unregisterReceiver(powerReceiver)
        if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(WindowManager::class.java).removeCrossWindowBlurEnabledListener(blurListener)
        }
        stopSession()
        scope.cancel()
        super.onDestroy()
    }
}
