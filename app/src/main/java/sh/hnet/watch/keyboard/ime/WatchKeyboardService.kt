package sh.hnet.watch.keyboard.ime

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.keyboard.dictionary.BundledDictionaries
import sh.hnet.keyboard.ime.Editor
import sh.hnet.keyboard.layout.LayoutStore
import sh.hnet.keyboard.suggest.Proximity
import sh.hnet.keyboard.suggest.Source
import sh.hnet.watch.keyboard.KeyboardApplication
import sh.hnet.watch.keyboard.round.Role
import sh.hnet.watch.keyboard.round.RoundLayouts
import sh.hnet.watch.keyboard.settings.Options
import sh.hnet.watch.keyboard.ui.KeyboardScreen
import sh.hnet.watch.keyboard.ui.PreviewMemo
import sh.hnet.watch.keyboard.ui.KeyboardTheme

/**
 * The watch's input method (SPEC §1, §6): full screen, its own preview instead of Android's extracted text view, Compose inside the service, the phone keyboard's engine for corrections and gestures (built in the background, SPEC §7).
 */
class WatchKeyboardService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    private lateinit var controller: WatchController
    private val app get() = application as KeyboardApplication

    /** The options as last read (SPEC §8): gesture typing decides whether the lexicon is built. */
    private var options = Options()
    private var inputView: View? = null
    private var words: SuggesterWords? = null
    private var preparing = false

    /** The system's language the keyboard works in (owner's D11), and what was started for it. */
    private var systemLocale: Locale? = null
    private var languageJob: Job? = null

    /** Changes with every field, so the screen starts over (its swipe, its scroll). */
    private val session = mutableIntStateOf(0)
    private val memo = PreviewMemo()

    private val handler = Handler(Looper.getMainLooper())
    private val tick = Runnable { controller.tick(SystemClock.uptimeMillis()) }

    private val host = object : ControllerHost {
        override fun keyTap() {
            // Android's own key vibration (the system's touch feedback setting decides too); the controller asks only with "Key vibration" on (SPEC §8)
            inputView?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }

        override fun cursorStep() {
            inputView?.performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE)
        }

        override fun hide() = requestHideSelf(0)

        override fun saveTextLayout(layout: TextLayout) {
            lifecycleScope.launch { app.options.setTextLayout(layout) }
        }

        // Android's "Show passwords" (SPEC §4.5): deprecated in later Android versions, which keep it per user elsewhere; on Android 11 (the watch) this is the only way to read it
        @Suppress("DEPRECATION")
        override fun showsPasswords(): Boolean = Settings.System.getInt(contentResolver, Settings.System.TEXT_SHOW_PASSWORD, 1) == 1

        override fun schedule(time: Long?) {
            handler.removeCallbacks(tick)
            if (time != null) handler.postAtTime(tick, time)
        }

        override fun fetchText(): FieldText? {
            val connection = currentInputConnection ?: return null
            val request = ExtractedTextRequest().apply {
                hintMaxChars = MAX_CHARS
                hintMaxLines = MAX_LINES
            }
            val extracted = connection.getExtractedText(request, 0) ?: return null
            // A text cut at its start can't be placed: the keyboard's own copy instead (SPEC §5)
            if (extracted.startOffset != 0 || extracted.text == null) return null
            return FieldText().apply { replace(extracted.text.toString(), extracted.selectionStart, extracted.selectionEnd) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        useSystemLanguage()
    }

    /** Android rebuilds the keyboard's window and starts the open field again after this: with the controller of the new language. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        if (Locale.getDefault() != systemLocale) useSystemLanguage()
        super.onConfigurationChanged(newConfig)
    }

    /** The controller and its engine for the system's language: at the start, and anew when the language changes (review: it was read once, and the dictionary, the letters and the separator stayed in the old one). */
    private fun useSystemLanguage() {
        languageJob?.cancel()
        // What was typed with the keys of the old language stays typed
        if (::controller.isInitialized) controller.finish()
        // One being built is given back once it is done (prepareGlides)
        if (!preparing) words?.release()
        words = null
        systemLocale = Locale.getDefault()
        val language = SuggesterWords.language(Locale.getDefault())
        val locale = if (language == "pl") Locale.forLanguageTag("pl") else Locale.US
        val store = LayoutStore { name -> assets.open("layouts/$name").bufferedReader().use { it.readText() } }
        val entry = store.index.languages.first { it.tag == language }
        val layout = store.layout(entry.layouts.first())
        controller = WatchController(
            target = Editor(this),
            host = host,
            locale = locale,
            qwertySpec = layout,
            options = options,
            systemLanguage = language,
            decimalSeparator = DecimalFormatSymbols.getInstance(Locale.getDefault()).decimalSeparator.toString(),
        )
        // The learned words (owner's D6): learned and offered once read; a file that can't be read is never written over
        readLearned()
        val dictionaryFile = entry.dictionary
        languageJob = lifecycleScope.launch {
            launch {
                app.options.options.collect { read ->
                    options = read
                    controller.useOptions(read)
                    // Gesture typing turned on or off: the lexicon built or given back (review: it was built before the options were read)
                    prepareGlides()
                }
            }
            // The engine: the dictionary of the system's language, mapped from the APK, then the gesture lexicon (SPEC §7, D3)
            val built = withContext(Dispatchers.Default) {
                val dictionary = dictionaryFile?.let { BundledDictionaries(assets).open(it) } ?: return@withContext null
                val letters = RoundLayouts.qwerty(layout, false, locale).keys.filter { it.role == Role.LETTER }.map { it.box }
                SuggesterWords(Source(language, dictionary, Proximity.of(layout)), locale, letters, app.userWords)
            } ?: return@launch
            words = built
            controller.words = built
            prepareGlides()
        }
    }

    /** The gesture lexicon built in the background (SPEC §7) where gesture typing is on; gestures start once it is ready. */
    private fun prepareGlides() {
        val words = words ?: return
        if (!options.gestures) {
            // Gesture typing off: the lexicon's memory is given back
            if (words.glideReady) {
                words.release()
                controller.wordsChanged()
            }
            return
        }
        if (words.glideReady || preparing) return
        preparing = true
        lifecycleScope.launch {
            withContext(Dispatchers.Default) { words.prepare() }
            preparing = false
            // The language changed while it was being built: given back, and the new language's built
            if (words !== this@WatchKeyboardService.words) {
                words.release()
                prepareGlides()
                return@launch
            }
            // Turned off while it was being built
            if (!options.gestures) words.release()
            controller.wordsChanged()
        }
    }

    /** The learned words (owner's D6): learned and offered once read; a file that couldn't be read is tried again at the next field (the phone keyboard's way) and never written over. */
    private fun readLearned() {
        if (controller.learned != null) return
        app.readLearned { read -> if (read) controller.learned = app.userWords }
    }

    override fun onCreateInputView(): View {
        window.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }
        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@WatchKeyboardService)
            setViewTreeSavedStateRegistryOwner(this@WatchKeyboardService)
            setContent {
                KeyboardTheme {
                    KeyboardScreen(controller, memo, session.intValue, onBack = { requestHideSelf(0) })
                }
            }
        }
        inputView = view
        return view
    }

    /** Full screen always (SPEC §6): the keyboard draws its own preview of the field. */
    override fun onEvaluateFullscreenMode(): Boolean = true

    /** No extracted text view of Android's: the keyboard's preview takes its place (SPEC §6). */
    override fun onCreateExtractTextView(): View? = null

    override fun onUpdateExtractingVisibility(ei: EditorInfo?) {
        setExtractViewShown(false)
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        session.intValue++
        readLearned()
        controller.start(info.inputType, info.imeOptions, info.hintText?.toString(), restarting)
        prepareGlides()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        controller.finish()
        app.saveLearned()
        memo.clear()
        handler.removeCallbacks(tick)
        super.onFinishInputView(finishingInput)
    }

    /** Every showing starts with the keys in place (a Back swipe left them slid out). */
    override fun onWindowShown() {
        super.onWindowShown()
        session.intValue++
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        controller.appChanged(newSelStart, newSelEnd, candidatesStart, candidatesEnd)
    }

    /** Back: a panel or the trackpad closes first (SPEC §6, addendum 1 §5.1), else the keyboard. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && isInputViewShown && controller.back()) return true
        return super.onKeyDown(keyCode, event)
    }

    /** Under memory pressure the gesture lexicon goes; the next field builds it again (SPEC §7, D3). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // The bound keyboard rarely gets the background levels: Android 11's "running critical" is the one it does get (deprecated in later versions, which no longer send it; the watch runs 11)
        @Suppress("DEPRECATION")
        val critical = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        if ((critical || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) && !isInputViewShown) {
            words?.release()
            controller.wordsChanged()
        }
    }

    override fun onDestroy() {
        app.saveLearned()
        handler.removeCallbacks(tick)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    private companion object {
        const val MAX_CHARS = 10_000
        const val MAX_LINES = 10
    }
}
