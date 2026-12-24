package sh.hnet.watch.keyboard.ime

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import kotlin.math.floor
import kotlin.math.hypot
import sh.hnet.keyboard.dictionary.BinaryDictionary
import sh.hnet.keyboard.ime.TextTarget
import sh.hnet.keyboard.input.Action
import sh.hnet.keyboard.input.Field
import sh.hnet.keyboard.input.Keypad
import sh.hnet.keyboard.input.Privacy
import sh.hnet.keyboard.input.Shift
import sh.hnet.keyboard.input.ShiftMode
import sh.hnet.keyboard.input.TextRules
import sh.hnet.keyboard.input.TouchConfig
import sh.hnet.keyboard.input.TouchEffect
import sh.hnet.keyboard.input.TouchHost
import sh.hnet.keyboard.input.TouchMachine
import sh.hnet.keyboard.layout.Box
import sh.hnet.keyboard.layout.Casing
import sh.hnet.keyboard.layout.KeyBox
import sh.hnet.keyboard.layout.KeyKind
import sh.hnet.keyboard.layout.LayoutSpec
import sh.hnet.keyboard.layout.PopupLayout
import sh.hnet.keyboard.learn.UserWords
import sh.hnet.watch.keyboard.round.RoundKey
import sh.hnet.watch.keyboard.round.RoundLayouts
import sh.hnet.watch.keyboard.round.RoundPanel
import sh.hnet.watch.keyboard.round.Role
import sh.hnet.watch.keyboard.settings.Options
import sh.hnet.watch.keyboard.t9.T9Cycles
import sh.hnet.watch.keyboard.t9.T9Kind
import sh.hnet.watch.keyboard.t9.T9Machine

/** The layout for text fields (SPEC §8: the option, and the switch on the symbols page). */
enum class TextLayout { QWERTY, T9 }

/** The keys shown for a field (SPEC §4.1). */
enum class Mode { QWERTY, T9, NUMBER }

/** What the keyboard asks of its service. */
interface ControllerHost {
    /** A key went down (SPEC §6: the keyboard tap, under the key vibration option and the system's touch feedback). */
    fun keyTap()

    /** The trackpad moved the cursor one step (addendum 1 §5.1). */
    fun cursorStep()

    /** Closes the keyboard (the action without an action of its own, SPEC §4.7). */
    fun hide()

    /** The switch chose another layout for text (remembered, SPEC §4.2). */
    fun saveTextLayout(layout: TextLayout)

    /** Android's "Show passwords" (`TEXT_SHOW_PASSWORD`): the last character shows for a moment (SPEC §4.5). */
    fun showsPasswords(): Boolean

    /** The next time [WatchController.tick] has work; null: none. */
    fun schedule(time: Long?)

    /** The app's text again, after a change it reported (SPEC §5): the whole text, its selection, null when it doesn't give it. */
    fun fetchText(): FieldText?
}

/** The hold panel (SPEC §3.5): a held key's characters or a word's candidates, in the letters' place. */
data class Hold(val cells: List<String>, val boxes: List<Box>, val words: Boolean, val selected: Int?, val finger: Long?, val originX: Float, val originY: Float, val free: Boolean)

/** A word underlined in the preview until the next key (SPEC §3.2; owner's D5): a gesture's or a correction's, with its candidates; [typed] the word a correction replaced. */
data class Marked(val start: Int, val end: Int, val candidates: List<String>, val gesture: Boolean, val typed: String? = null)

/** A correction space or punctuation made (D5): Delete right after brings the typed word back. */
data class Undo(val original: String, val corrected: String, val separator: String)

/** What the preview draws (SPEC §3.1, §3.5): the text as shown (masked, with a pending T9 character), the cursor, the underlined range. */
data class Preview(
    val display: String,
    val cursor: Int,
    val underline: IntRange?,
    val hint: String?,
    val password: Boolean,
    val shown: Boolean,
)

/**
 * The watch keyboard's state and rules (SPEC §3–§6, addendum 1 §5): which keys show, the touch machine of the phone keyboard over them, T9's cycles, the word being typed with its correction, gestures, the hold panel, the trackpad, and the preview. Coordinates in dp on the 208 dp circle; times in uptime milliseconds. Compose state, so the UI follows it.
 */
class WatchController(
    private val target: TextTarget,
    private val host: ControllerHost,
    val locale: Locale,
    private val qwertySpec: LayoutSpec,
    /** The options until the keyboard's own are read (SPEC §8). */
    options: Options,
    /** The system's language ("pl", "en"): "Polskie litery" in T9 follow it unless chosen (SPEC §8). */
    private val systemLanguage: String,
    /** The locale's decimal separator (SPEC §3.4). */
    private val decimalSeparator: String,
    /** Uptime in milliseconds, the touch events' clock. */
    private val clock: () -> Long = { android.os.SystemClock.uptimeMillis() },
    /** The time of day in milliseconds, when a learned word was last used. */
    private val wallClock: () -> Long = System::currentTimeMillis,
) {
    var words: Words? = null

    /** The learned words, once read (owner's D6); null: nothing is learned or offered. */
    var learned: UserWords? = null

    /** The options of the open field, and those for the next one: a change shows at the next opening (SPEC §8). */
    private var current = options
    private var next = options
    private var optionsRead = false

    /** The layout for text (SPEC §8, the switch on the symbols page). */
    var textLayout: TextLayout = options.textLayout
        private set

    var field: Field by mutableStateOf(Field.DEFAULT)
        private set
    var mode: Mode by mutableStateOf(Mode.QWERTY)
        private set
    var symbols: Boolean by mutableStateOf(false)
        private set
    var panel: RoundPanel by mutableStateOf(RoundLayouts.qwerty(qwertySpec, false, locale))
        private set
    var shiftMode: ShiftMode by mutableStateOf(ShiftMode.OFF)
        private set
    var pressed: Set<Int> by mutableStateOf(emptySet())
        private set
    var hold: Hold? by mutableStateOf(null)
        private set
    var trackpad: Boolean by mutableStateOf(false)
        private set
    var trail: List<Pair<Float, Float>> by mutableStateOf(emptyList())
        private set
    var preview: Preview by mutableStateOf(Preview("", 0, null, null, password = false, shown = false))
        private set

    /** The pending T9 character's whole cycle, for its bean at the top (owner, in place of SPEC §3.5 `CycleArc`): the cycle and where in it. */
    var cycle: Pair<List<String>, Int>? by mutableStateOf(null)
        private set
    var passwordShown: Boolean by mutableStateOf(false)
        private set

    private val text = FieldText()
    private val shift = Shift()
    private val t9 = T9Machine()
    private var hint: String? = null

    /** A password field switched to QWERTY: until the field closes (SPEC §4.2). */
    private var passwordQwerty = false

    /** The word being typed by taps (the field's composing text). */
    private var word = ""

    /** After a gesture a space is owed before the next word, not before punctuation (the phone keyboard's rule, SPEC §3.2). */
    private var spaceOwed = false
    private var marked: Marked? = null
    private var undo: Undo? = null

    /** A word kept as typed: its use counts once the next word shows it stayed (the phone keyboard's rule, SPEC §7). */
    private var pendingUse: String? = null

    /** Words put back after their correction or picked as typed in this field: not corrected again in it (the phone keyboard's rule). */
    private val rejected = HashSet<String>()

    /** Where the word being typed in T9 began: only a word the keyboard typed from its start is learned (review: not the app's text or a word's part). */
    private var t9WordStart: Int? = null

    /** The last confirmed password character shows until then (SPEC §4.5). */
    private var revealAt = -1
    private var revealUntil = 0L

    /** Which finger holds which key, for the hold panel the touch machine opens on a long press. */
    private val fingers = HashMap<Int, Long>()

    /** The fingers the touch machine follows, and where every finger is (dp). */
    private val machineFingers = HashSet<Long>()
    private val positions = HashMap<Long, Pair<Float, Float>>()

    /** Where the keyboard's own edits leave the cursor, with their time: the app's reports of them are known (SPEC §5). */
    private val expected = ArrayDeque<Pair<Int, Long>>()

    /** A field is being typed into (between start and finish). */
    private var active = false

    /** The trackpad's finger, where it came down and the steps it took (addendum 1 §5.1). */
    private var padFinger: Long? = null
    private var padMoved = 0f
    private var padSteps = 0

    private val machine = TouchMachine(object : TouchHost {
        override fun hit(x: Float, y: Float): KeyBox? = panel.hit(x, y)?.box

        override fun popup(box: KeyBox): PopupLayout? {
            val key = panel.key(box.key.id) ?: return null
            if (key.cells.isEmpty()) return null
            // The touch machine only needs to know a panel opened: the watch's hold panel takes the finger over (SPEC §3.2)
            return PopupLayout(box.key.popup, box.visual, listOf(listOf(box.visual)))
        }
    }, config(glide = false))

    // ------------------------------------------------------------------ the field

    /** A field starts (or the same one restarts): [inputType] and [imeOptions] from its `EditorInfo`, [hint] its hint. */
    fun start(inputType: Int, imeOptions: Int, hint: String?, restarting: Boolean) {
        // A restart may change the field's type (an app's "show password") or its text (setText): read it again; only the keys the user chose stay
        field = Field.of(inputType, imeOptions)
        this.hint = hint
        if (!restarting) {
            passwordQwerty = false
            symbols = false
        }
        useCurrent(next)
        rejected.clear()
        pendingUse = null
        t9WordStart = null
        passwordShown = field.visiblePassword
        shift.reset()
        t9.drop()
        cycle = null
        // The same field again with a word half typed: the word stays as it is, the next letter would take its place otherwise (review)
        if (word.isNotEmpty()) target.finishComposing()
        word = ""
        spaceOwed = false
        marked = null
        undo = null
        revealAt = -1
        trackpad = false
        closeHold()
        expected.clear()
        text.clear()
        host.fetchText()?.let { copy(it) }
        active = true
        rebuild()
        updateCaps()
        refresh()
    }

    /**
     * The options as stored (SPEC §8): for the next field. The first ones read may answer after a field opened: they apply to it at once (nothing was chosen in it by others yet).
     */
    fun useOptions(options: Options) {
        next = options
        if (optionsRead) return
        optionsRead = true
        if (active) {
            useCurrent(options)
            rebuild()
            updateCaps()
            refresh()
        }
    }

    private fun useCurrent(options: Options) {
        current = options
        textLayout = options.textLayout
    }

    /** The field closed: a pending T9 character is typed (it was typed, SPEC §11), every gesture dropped, nothing of a password kept (SPEC §2.6). */
    fun finish() {
        cancelTouches()
        t9.confirm()?.let { if (field.raw) target.keyChars(it) else commit(it) }
        cycle = null
        if (word.isNotEmpty()) target.finishComposing()
        word = ""
        pendingUse = null
        t9WordStart = null
        active = false
        trackpad = false
        closeHold()
        clearMarks()
        passwordShown = false
        revealAt = -1
        expected.clear()
        text.clear()
        hint = null
        refresh()
    }

    /**
     * The app reported its selection (`onUpdateSelection`). A report of one of the keyboard's own edits ([expected], the phone keyboard's way) changes nothing, a late one included; when the last one is in, the app's text is read again to stay true. Any other report is the app's own change: its text read again, the word being typed left as it is.
     */
    fun appChanged(selectionStart: Int, selectionEnd: Int, composingStart: Int, composingEnd: Int) {
        // After the field closed the keyboard keeps nothing (a password's text, SPEC §2.6)
        if (!active) return
        val time = now()
        expected.removeAll { time - it.second > EXPECTED_MS }
        val ours = expected.indexOfFirst { it.first == selectionEnd }.takeIf { selectionStart == selectionEnd }
        if (ours != null && ours >= 0) {
            repeat(ours + 1) { expected.removeFirst() }
            if (expected.isNotEmpty()) return
            // The keyboard's edits are all in: the app's text as it is now, the composing word as the keyboard keeps it
            val fetched = host.fetchText()
            if (fetched != null) {
                text.replace(fetched.text, fetched.selectionStart, fetched.selectionEnd, if (word.isNotEmpty()) composingStart else -1, if (word.isNotEmpty()) composingEnd else -1)
            }
        } else {
            expected.clear()
            val fetched = host.fetchText()
            if (fetched != null) {
                text.replace(fetched.text, selectionStart, selectionEnd, composingStart, composingEnd)
            } else {
                text.select(selectionStart, selectionEnd, composingStart, composingEnd)
            }
            leaveWord()
            t9.confirm()?.let { typeConfirmed(it, time) }
            updateCaps()
        }
        refresh()
    }

    /** The app moved the cursor or changed the text itself: the word being typed stays as it is, the marks and the owed space go. */
    private fun leaveWord() {
        if (word.isNotEmpty()) {
            word = ""
            // In the app too: left composing there, the next letter or space would replace it (review: a report later than [EXPECTED_MS] took the letters typed before it)
            finishComposing()
        }
        clearMarks()
        spaceOwed = false
        t9WordStart = null
    }

    /** When the app has had its time to report the keyboard's last edit; null: nothing is awaited. */
    private fun silentAt(): Long? = expected.lastOrNull()?.let { it.second + EXPECTED_MS }

    /** An app reports nothing where nothing changed: a field that refused what was typed (its longest length reached). Its text read again, so the preview shows what the field holds (review). */
    private fun readRefused() {
        expected.clear()
        val fetched = host.fetchText() ?: return
        if (fetched.text == text.text && fetched.selectionStart == text.selectionStart && fetched.selectionEnd == text.selectionEnd) return
        text.replace(fetched.text, fetched.selectionStart, fetched.selectionEnd)
        leaveWord()
        updateCaps()
    }

    private fun copy(from: FieldText) {
        text.replace(from.text, from.selectionStart, from.selectionEnd, from.composingStart, from.composingEnd)
    }

    // ------------------------------------------------------------------ touches

    /** A key of the grid or the trackpad is under ([x], [y]): a swipe from there is typing, not Back (owner's D2; addendum 1 §6). */
    fun startsOnKeys(x: Float, y: Float): Boolean {
        val hold = hold
        return when {
            trackpad -> x >= RoundLayouts.TRACKPAD_AREA.left
            // With the panel open only its cells are keys: a swipe from elsewhere is Back, which closes it (SPEC §6)
            hold != null -> hold.boxes.any { it.contains(x, y) }
            else -> panel.onGrid(x, y)
        }
    }

    fun down(id: Long, x: Float, y: Float, time: Long) {
        positions[id] = x to y
        when {
            // While the finger that held space moves the cursor, other fingers wait (review: a second one left the machine's pointer behind)
            trackpad && padFromMachine -> Unit
            trackpad -> padDown(id, x, y)
            hold != null -> holdDown(id, x, y)
            else -> {
                machineFingers += id
                apply(machine.down(id, x, y, time), id)
            }
        }
        after()
    }

    fun move(id: Long, x: Float, y: Float, time: Long) {
        positions[id] = x to y
        val hold = hold
        when {
            id in machineFingers -> apply(machine.move(id, x, y, time), id)
            hold != null && hold.finger == id -> holdMove(id, x, y)
            trackpad && padFinger == id -> padMove(x)
        }
        after()
    }

    fun up(id: Long, time: Long) {
        positions.remove(id)
        val hold = hold
        when {
            id in machineFingers -> {
                machineFingers -= id
                apply(machine.up(id, time), id)
            }
            hold != null && hold.finger == id -> holdUp()
            trackpad && padFinger == id -> padUp()
            trackpad -> padBeanUp(id)
        }
        after()
    }

    /** Every touch dropped: the swipe for Back took the finger (D2), or the field went away. */
    fun cancelTouches() {
        machineFingers.clear()
        positions.clear()
        apply(machine.cancel(), null)
        padFinger = null
        padFromMachine = false
        padBean = null
        pressed = emptySet()
        trail = emptyList()
        after()
    }

    /** The long presses, repeats, T9's confirmation, the password's reveal and an edit the app said nothing of, due by [time]. */
    fun tick(time: Long) {
        apply(machine.tick(time), null)
        val deadline = t9.deadline()
        if (deadline != null && deadline <= time) {
            t9.confirm()?.let { typeConfirmed(it, time) }
        }
        if (revealAt >= 0 && revealUntil <= time) revealAt = -1
        silentAt()?.let { if (it <= time) readRefused() }
        refresh()
        after()
    }

    /** Back (a swipe or the key): a panel or the trackpad closes first; true when it did (SPEC §6, addendum 1 §5.1). */
    fun back(): Boolean {
        if (hold != null) {
            closeHold()
            return true
        }
        if (trackpad) {
            exitTrackpad()
            return true
        }
        return false
    }

    private fun after() {
        val times = listOfNotNull(machine.nextDeadline(), t9.deadline(), revealUntil.takeIf { revealAt >= 0 }, silentAt())
        host.schedule(times.minOrNull())
    }

    private fun apply(effects: List<TouchEffect>, finger: Long?) {
        for (effect in effects) {
            when (effect) {
                is TouchEffect.Pressed -> {
                    pressed = pressed + effect.box.key.id
                    if (finger != null) fingers[effect.box.key.id] = finger
                    keyTap()
                }
                is TouchEffect.Released -> pressed = pressed - effect.box.key.id
                is TouchEffect.Type -> panel.key(effect.box.key.id)?.let { typed(it, effect.text, effect.box) }
                is TouchEffect.Tap -> panel.key(effect.box.key.id)?.let(::tapped)
                is TouchEffect.ShiftDown -> {
                    shift.down()
                    updateShift()
                }
                is TouchEffect.ShiftUp -> {
                    shift.up(effect.time)
                    updateShift()
                }
                TouchEffect.ShiftCanceled -> {
                    shift.cancelHold()
                    updateShift()
                }
                is TouchEffect.PopupOpened -> panel.key(effect.box.key.id)?.let { openHold(it, fingers[it.id]) }
                is TouchEffect.Repeat -> delete(effect.word)
                TouchEffect.TrackpadStarted -> {
                    val held = finger ?: fingers.entries.firstOrNull { panel.key(it.key)?.role in PAD_KEYS }?.value
                    enterTrackpad()
                    // The finger that held space moves the cursor at once (addendum 1 §3.2); the touch machine keeps it to its lift
                    padFinger = held
                    padFromMachine = true
                }
                is TouchEffect.TrackpadMoved -> padBy(effect.dx)
                TouchEffect.TrackpadEnded -> {
                    padFinger = null
                    padFromMachine = false
                }
                is TouchEffect.GlideStarted -> {
                    if (effect.fromShift) shift.usedWhileHeld()
                    trail = effect.points
                }
                is TouchEffect.GlideMoved -> trail = trail + (effect.x to effect.y)
                is TouchEffect.GlideEnded -> {
                    trail = emptyList()
                    glided(effect.points)
                }
                TouchEffect.GlideCanceled -> trail = emptyList()
                else -> Unit
            }
        }
    }

    // ------------------------------------------------------------------ typing

    private fun typed(key: RoundKey, text: String, box: KeyBox) {
        when (key.role) {
            Role.LETTER -> {
                val cased = if (box.key.cased) Casing.apply(text, shift.upper, locale) else text
                typeLetter(cased)
            }
            Role.T9, Role.SYMBOL_GROUP, Role.ZERO -> t9Tap(key, now())
            else -> typeOther(text)
        }
    }

    private fun tapped(key: RoundKey) {
        when (key.role) {
            Role.SPACE -> space()
            Role.DELETE -> delete(false)
            Role.SYMBOLS -> showSymbols(true)
            Role.LETTERS -> showSymbols(false)
            Role.SWITCH -> switchLayout()
            Role.TRACKPAD -> enterTrackpad()
            else -> Unit
        }
    }

    /** A letter from QWERTY or the hold panel, as it is to be typed. */
    private fun typeLetter(letter: String) {
        val confirmed = t9.confirm()
        if (confirmed != null) commit(confirmed)
        clearMarks()
        if (field.raw) {
            target.keyChars(letter)
            typedOne()
            return
        }
        if (spaceOwed) {
            commit(" ")
            spaceOwed = false
        }
        if (field.composes && TextRules.isWordChar(letter.first())) {
            word += letter
            compose(word)
        } else {
            endWord(null, correct = false)
            commit(letter)
            reveal(now())
        }
        typedOne()
        updateCaps()
        refresh()
    }

    /** Punctuation, a digit, a symbol: it ends the word being typed, punctuation with its correction (D5). */
    private fun typeOther(value: String) {
        clearMarks()
        if (field.raw) {
            target.keyChars(value)
            return
        }
        val first = value.first()
        if (spaceOwed) {
            if (first.isLetterOrDigit()) commit(" ")
            spaceOwed = false
        }
        if (word.isNotEmpty()) {
            endWord(value, correct = value.length == 1 && value[0] in SENTENCE_PUNCTUATION)
        } else {
            commit(value)
            reveal(now())
        }
        typedOne()
        updateCaps()
        refresh()
    }

    /** Words are corrected and spaced as words: not in e-mail and web addresses (the phone keyboard's rule). */
    private val corrects: Boolean get() = this.field.composes && !this.field.url && !this.field.email

    /** A character was typed: Shift's Once is used up, and the keys show it at once, in every field (review: Shift stayed lit in a password). */
    private fun typedOne() {
        shift.typed()
        updateShift()
    }

    /** In a password, the character just typed shows a moment (SPEC §4.5), PINs too. */
    private fun reveal(time: Long) {
        if (!field.password || !host.showsPasswords()) return
        revealAt = text.cursor - 1
        revealUntil = time + REVEAL_MS
    }

    private fun space() {
        val confirmed = t9.confirm()
        if (confirmed != null) commit(confirmed)
        clearMarks()
        spaceOwed = false
        if (field.raw) {
            target.keyChars(" ")
            return
        }
        if (word.isNotEmpty()) {
            endWord(" ", correct = true)
        } else {
            t9WordEnds()
            commit(" ")
        }
        updateCaps()
        refresh()
    }

    /**
     * The word being typed ends with [separator] (null: nothing typed after it). With [correct], the engine's correction goes in when it is confident (D5): underlined, its candidates a tap away, Delete brings the typed word back.
     */
    private fun endWord(separator: String?, correct: Boolean) {
        if (word.isEmpty()) {
            separator?.let(::commit)
            return
        }
        val typed = word
        val before = beforeWord()
        // The word before this one stayed: its use counts (the phone keyboard's rule)
        confirmUse(before)
        // Autocorrect off (the option): a tapped word stays as typed, gestures unchanged
        val correction = if (correct && corrects && current.autocorrect && typed.lowercase(locale) !in rejected) words?.correct(typed, previousWords(), contextWord(), personal) else null
        word = ""
        val corrected = correction?.word?.takeIf { it != typed }
        if (corrected != null) {
            commit(corrected)
            val start = text.cursor - corrected.length
            separator?.let(::commit)
            val candidates = (listOf(typed) + correction.alternatives).filter { it != corrected }.distinct().take(WORD_CELLS)
            marked = Marked(start, start + corrected.length, candidates, gesture = false, typed = typed)
            undo = Undo(typed, corrected, separator.orEmpty())
            used(corrected)
        } else {
            finishComposing()
            separator?.let(::commit)
            // Kept as typed: a use once the next word shows it stayed
            pendingUse = learnable(typed, before)
        }
    }

    private fun delete(wholeWord: Boolean) {
        if (t9.drop()) {
            cycle = null
            refresh()
            return
        }
        if (field.raw) {
            target.key(KeyEvent.KEYCODE_DEL)
            return
        }
        val undo = undo
        val marked = marked
        when {
            // Right after a correction: the typed word back (D5)
            undo != null && revertable(undo) -> {
                // The phone keyboard's revert: the word and its separator as typed, learned at once and not corrected again in this field
                val replaced = undo.corrected + undo.separator
                val before = textBefore(CONTEXT)?.removeSuffix(replaced)
                target.batch {
                    deleteBefore(replaced.length)
                    commit(undo.original + undo.separator)
                }
                clearMarks()
                rejected += undo.original.lowercase(locale)
                learnNow(undo.original, before)
            }
            // Right after a gesture: its whole word (SPEC §3.2)
            marked != null && marked.gesture && text.cursor == marked.end -> {
                deleteBefore(marked.end - marked.start)
                clearMarks()
                spaceOwed = false
            }
            word.isNotEmpty() -> {
                word = if (wholeWord) "" else word.dropLast(TextRules.lastGraphemeLength(word))
                compose(word)
                if (word.isEmpty()) {
                    finishComposing()
                }
            }
            text.selectionStart != text.selectionEnd -> commit("")
            else -> {
                clearMarks()
                spaceOwed = false
                val before = if (text.known) text.before(BEFORE) else target.before(BEFORE)?.toString()
                val length = when {
                    before == null -> 0
                    wholeWord -> TextRules.lastWordLength(before).takeIf { it > 0 } ?: TextRules.lastGraphemeLength(before)
                    else -> TextRules.lastGraphemeLength(before)
                }
                if (length > 0) deleteBefore(length) else target.key(KeyEvent.KEYCODE_DEL)
            }
        }
        updateCaps()
        refresh()
    }

    /** The correction and its separator are still right before the cursor (the phone keyboard checks the same). */
    private fun revertable(undo: Undo): Boolean {
        val replaced = undo.corrected + undo.separator
        val before = if (text.known) text.before(replaced.length) else target.before(replaced.length)?.toString()
        return before == replaced
    }

    private fun glided(points: List<Pair<Float, Float>>) {
        val words = words ?: return
        val found = words.glide(points, previousWords(), contextWord(), personal)
        if (found.isEmpty()) return
        clearMarks()
        endWord(null, correct = false)
        val first = found.first()
        val chosen = when {
            shift.mode == ShiftMode.LOCKED -> first.uppercase(locale)
            shift.upper -> first.replaceFirstChar { it.titlecase(locale) }
            else -> first
        }
        val before = if (text.known) text.before(1) else target.before(1)?.toString().orEmpty()
        val gap = spaceOwed || (before.isNotEmpty() && !before.last().isWhitespace() && before.last() !in OPENERS)
        commit(if (gap) " $chosen" else chosen)
        // A new word: the one before it stayed, with the space just put after it (review)
        confirmUse(textBefore(CONTEXT)?.dropLast(chosen.length).orEmpty())
        marked = Marked(text.cursor - chosen.length, text.cursor, found.drop(1).take(WORD_CELLS), gesture = true)
        // A gesture gives the dictionary's or the learned words: a learned one's use counts once it stayed
        pendingUse = first.takeIf { isLearned(it) }
        // Not in addresses (the phone keyboard's rule): the space after a word would break one
        spaceOwed = corrects
        typedOne()
        updateCaps()
        refresh()
    }

    // ------------------------------------------------------------------ T9

    private fun t9Tap(key: RoundKey, time: Long) {
        clearMarks()
        // Another key's or a timed-out character first: typing it may turn Shift off and change the keys' case (review)
        val pending = t9.pending
        if (pending != null && (pending.id != key.id || time - pending.time >= T9Machine.TIMEOUT_MS)) {
            t9.confirm()?.let { typeConfirmed(it, time) }
        }
        val fresh = panel.key(key.id) ?: key
        val cycle = fresh.cells.ifEmpty { listOf(fresh.box.key.text) }
        val confirmed = t9.tap(fresh.id, cycle, time)
        if (confirmed.isNotEmpty()) typeConfirmed(confirmed, time)
        this.cycle = t9.pending?.let { it.cycle to it.index }
        refresh()
    }

    /** T9's confirmed characters typed: Shift used up, the password's last character shown a moment (SPEC §4.5). */
    private fun typeConfirmed(value: String, time: Long) {
        when {
            field.raw -> target.keyChars(value)
            // A word typed on QWERTY ends here, with this character after it (owner's test: ")" from the symbols took "HKr"'s place)
            word.isNotEmpty() -> endWord(value, correct = corrects && value.length == 1 && value[0] in SENTENCE_PUNCTUATION)
            else -> {
                if (TextRules.isWordChar(value.first())) t9WordBegins() else t9WordEnds()
                commit(value)
            }
        }
        reveal(time)
        if (value.any { it.isLetter() }) typedOne()
        cycle = t9.pending?.let { it.cycle to it.index }
        updateCaps()
        refresh()
    }

    // ------------------------------------------------------------------ the hold panel

    private fun openHold(key: RoundKey, finger: Long?) {
        // The touch machine lets the finger go: the panel follows it from here (SPEC §3.2)
        machineFingers.clear()
        apply(machine.cancel(), null)
        val area = if (mode == Mode.QWERTY && !symbols) RoundLayouts.QWERTY_PANEL_AREA else RoundLayouts.T9_PANEL_AREA
        val boxes = RoundLayouts.panelCells(key.cells.size, area, CHAR_CELL_W, columns = CHAR_COLUMNS)
        // The dead zone from where the finger is, not the key's centre (review)
        val (x, y) = finger?.let { positions[it] } ?: (key.box.visual.centerX to key.box.visual.centerY)
        holdKey = key
        hold = Hold(key.cells, boxes, words = false, selected = null, finger = finger, originX = x, originY = y, free = false)
    }

    /** The candidates of the underlined word in the panel (SPEC §3.2). */
    fun tapMarked() {
        val marked = marked ?: return
        if (marked.candidates.isEmpty()) return
        val boxes = RoundLayouts.panelCells(marked.candidates.size, RoundLayouts.QWERTY_PANEL_AREA, WORD_CELL_W, columns = WORD_COLUMNS)
        holdKey = null
        hold = Hold(marked.candidates, boxes, words = true, selected = null, finger = null, originX = 0f, originY = 0f, free = true)
    }

    private var holdKey: RoundKey? = null

    private fun holdDown(id: Long, x: Float, y: Float) {
        val hold = hold ?: return
        val cell = hold.boxes.indexOfFirst { it.contains(x, y) }
        if (cell < 0) {
            closeHold()
            return
        }
        this.hold = hold.copy(finger = id, selected = cell, free = true, originX = x, originY = y)
        keyTap()
    }

    private fun holdMove(id: Long, x: Float, y: Float) {
        val hold = hold ?: return
        if (hold.finger != id) return
        val free = hold.free || hypot(x - hold.originX, y - hold.originY) > DEAD_ZONE
        val cell = if (free) hold.boxes.indexOfFirst { it.contains(x, y) }.takeIf { it >= 0 } else null
        if (cell != hold.selected || free != hold.free) this.hold = hold.copy(selected = cell, free = free)
    }

    private fun holdUp() {
        val hold = hold ?: return
        val cell = hold.selected
        if (hold.free && cell != null) {
            val key = holdKey
            closeHold()
            choose(hold, cell, key)
        } else {
            // Released without a choice: the panel stays for a tap (SPEC §3.2)
            this.hold = hold.copy(finger = null, selected = null)
        }
    }

    private fun choose(hold: Hold, cell: Int, key: RoundKey?) {
        val choice = hold.cells[cell]
        if (hold.words) {
            replaceMarked(choice)
            return
        }
        when (key?.role) {
            Role.LETTER -> typeLetter(choice)
            else -> {
                // T9 and the symbols: the pending character first, then the chosen one at once (SPEC §4.3)
                t9.confirm()?.let { typeConfirmed(it, now()) }
                cycle = null
                if (key?.role == Role.ZERO && choice == " ") space() else typeConfirmed(choice, now())
            }
        }
    }

    private fun closeHold() {
        hold = null
        holdKey = null
    }

    private fun replaceMarked(choice: String) {
        val marked = marked ?: return
        val old = text.text.substring(marked.start.coerceAtMost(text.text.length), marked.end.coerceAtMost(text.text.length))
        val cursor = text.cursor
        val shift = choice.length - (marked.end - marked.start)
        target.batch {
            text.composeRegion(marked.start, marked.end)
            target.composeRegion(marked.start, marked.end)
            expect()
            commit(choice)
            // The cursor where it was, after the separator (review: it stayed after the word)
            if (cursor >= marked.end) select(cursor + shift)
        }
        this.marked = Marked(marked.start, marked.end + shift, (marked.candidates - choice + old).distinct().take(WORD_CELLS), marked.gesture, marked.typed)
        undo = null
        if (choice == marked.typed) {
            // The word as typed picked back (D5): learned at once, not corrected again in this field (the phone keyboard's rule)
            rejected += choice.lowercase(locale)
            learnNow(choice, text.text.substring(0, marked.start.coerceAtMost(text.text.length)).takeLast(CONTEXT))
        } else {
            used(choice)
        }
        if (pendingUse.equals(old, ignoreCase = true)) pendingUse = null
        refresh()
    }

    // ------------------------------------------------------------------ the trackpad (addendum 1 §5.1)

    private var padBean: Long? = null

    /** The trackpad's finger is the touch machine's (space held, addendum 1 §3.2). */
    private var padFromMachine = false

    private fun enterTrackpad() {
        t9.confirm()?.let { typeConfirmed(it, now()) }
        cycle = null
        closeHold()
        endWord(null, correct = false)
        clearMarks()
        trackpad = true
        padFinger = null
        padFromMachine = false
        padMoved = 0f
        padSteps = 0
        rebuild()
        refresh()
    }

    private fun exitTrackpad() {
        trackpad = false
        padFinger = null
        padFromMachine = false
        padBean = null
        rebuild()
    }

    private fun padDown(id: Long, x: Float, y: Float) {
        if (RoundLayouts.TRACKPAD_BEAN.hits(x, y, RoundPanel.BEAN_MARGIN)) {
            padBean = id
            keyTap()
            return
        }
        padFinger = id
        padMoved = 0f
        padSteps = 0
        padStartX = x
    }

    private var padStartX = 0f

    private fun padMove(x: Float) {
        padMoved = x - padStartX
        steps()
    }

    private fun padBy(dx: Float) {
        padMoved += dx
        steps()
    }

    /** One character per 12 dp from where the finger came down, no remainder carried (addendum 1 §5.1). */
    private fun steps() {
        val total = floor(padMoved / PAD_STEP).toInt()
        val delta = total - padSteps
        if (delta == 0) return
        padSteps = total
        moveCursor(delta)
    }

    private fun padUp() {
        padFinger = null
    }

    private fun padBeanUp(id: Long) {
        if (padBean == id) {
            padBean = null
            exitTrackpad()
        }
    }

    private fun moveCursor(delta: Int) {
        if (!text.known) {
            val code = if (delta > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            repeat(kotlin.math.abs(delta)) {
                target.key(code)
                host.cursorStep()
            }
            return
        }
        var position = text.cursor
        val step = if (delta > 0) 1 else -1
        repeat(kotlin.math.abs(delta)) {
            val next = TextRules.moveByGraphemes(text.text, position, step)
            if (next == position) return@repeat
            position = next
            host.cursorStep()
        }
        if (position != text.cursor) select(position)
    }

    // ------------------------------------------------------------------ the preview and the rest

    /** A tap in the preview at [offset] of the shown text: the cursor there (SPEC §5), or the underlined word's candidates. */
    fun tapPreview(offset: Int) {
        val marked = marked
        val position = fieldOffset(offset)
        if (marked != null && position in marked.start..marked.end && hold == null) {
            tapMarked()
            return
        }
        closeHold()
        t9.confirm()?.let { typeConfirmed(it, now()) }
        cycle = null
        endWord(null, correct = false)
        clearMarks()
        spaceOwed = false
        select(position.coerceIn(0, text.text.length))
        updateCaps()
        refresh()
    }

    fun toggleShown() {
        passwordShown = !passwordShown
        refresh()
    }

    /** The action button (SPEC §4.7): the field's action, or the keyboard closes. */
    fun action() {
        t9.confirm()?.let { typeConfirmed(it, now()) }
        cycle = null
        endWord(null, correct = false)
        t9WordEnds()
        // The message sent, the field done: its last word stays, a use at once (the phone keyboard's rule for Enter; review)
        confirmUse(textBefore(CONTEXT).orEmpty(), ended = true)
        clearMarks()
        closeHold()
        if (field.action == Action.ENTER) host.hide() else target.action(field.editorAction)
        refresh()
    }

    /** The action button's icon's meaning (SPEC §4.7). */
    val actionKind: Action get() = this.field.action

    private fun showSymbols(on: Boolean) {
        t9.confirm()?.let { typeConfirmed(it, now()) }
        cycle = null
        closeHold()
        symbols = on
        rebuild()
    }

    /** The switch on the symbols page (SPEC §4.2): the other layout; remembered for text, a password's until it closes. */
    private fun switchLayout() {
        if (field.password || field.email || field.url) {
            passwordQwerty = !passwordQwerty
        } else {
            textLayout = if (textLayout == TextLayout.QWERTY) TextLayout.T9 else TextLayout.QWERTY
            // The next field opens with it, before the store answers
            next = next.copy(textLayout = textLayout)
            host.saveTextLayout(textLayout)
        }
        endWord(null, correct = false)
        symbols = false
        rebuild()
    }

    /** The layout the switch on the symbols page offers (SPEC §4.2: it shows the other one). */
    val switchesTo: Mode get() = if (mode == Mode.QWERTY) Mode.T9 else Mode.QWERTY

    private fun rebuild() {
        mode = when {
            field.keypad != Keypad.LETTERS -> Mode.NUMBER
            field.password || field.email || field.url -> if (passwordQwerty) Mode.QWERTY else Mode.T9
            else -> if (textLayout == TextLayout.T9) Mode.T9 else Mode.QWERTY
        }
        val upper = shift.upper
        panel = when {
            trackpad -> RoundLayouts.trackpad()
            // A PIN field: no trackpad bean (addendum 2 §3.4)
            mode == Mode.NUMBER -> RoundLayouts.number(numberLeft(), pad = !field.password)
            symbols -> RoundLayouts.symbols()
            mode == Mode.T9 -> RoundLayouts.t9(T9Cycles(t9Kind(), current.polishLetters(systemLanguage)), upper, locale)
            else -> RoundLayouts.qwerty(qwertySpec, upper, locale)
        }
        machine.config = config(glide = current.gestures && mode == Mode.QWERTY && !symbols && field.composes && words?.glideReady == true)
        shiftMode = shift.mode
        builtUpper = upper
    }

    /** The keys were built in capitals. */
    private var builtUpper = false

    private fun t9Kind() = when {
        field.email -> T9Kind.EMAIL
        field.url -> T9Kind.URL
        else -> T9Kind.TEXT
    }

    /** The number pad's left bean (SPEC §3.4): the separator for decimals, `-` for signed numbers, `+` for phone numbers. */
    private fun numberLeft(): String? = when {
        // A PIN field has nothing on the left bezel (addendum 2 §3.4)
        field.password -> null
        field.keypad == Keypad.PHONE -> "+"
        field.decimal -> decimalSeparator
        field.signed -> "-"
        else -> null
    }

    private fun updateShift() {
        shiftMode = shift.mode
        if (shift.upper != builtUpper) rebuild()
    }

    /** Automatic capitals where the field asks for them (SPEC §4.4), never in passwords and addresses. */
    private fun updateCaps() {
        if (field.password || field.email || field.url || mode == Mode.NUMBER) return
        val before = if (text.known) text.before(BEFORE) else target.before(BEFORE)?.toString()
        shift.automatic(TextRules.capitalize(before, field, current.capitals))
        updateShift()
    }

    /** A key went down: its vibration, where "Key vibration" is on (SPEC §8). */
    private fun keyTap() {
        if (current.keyVibration) host.keyTap()
    }

    // ------------------------------------------------------------------ learning (owner's D6, SPEC §7: the phone keyboard's rules)

    /** The learned words are used and learned here: a text field that composes, not a password, an address or a field that asks for no learning. */
    private val personal: Boolean
        get() = learned != null && words != null && active && this.field.composes && this.field.privacy == Privacy.NONE && !this.field.url && !this.field.email

    private fun isLearned(word: String): Boolean {
        val language = words?.language ?: return false
        return personal && learned?.isLearned(word, language) == true
    }

    /** [word] as the learned words keep it, where it can be learned: not the dictionary's, a capital only where it is the word's own (not the sentence's start; [before] is the text before it); null otherwise. */
    private fun learnable(word: String, before: String?): String? {
        val words = words ?: return null
        if (!personal || word.none(Char::isLetter) || word.codePointCount(0, word.length) > BinaryDictionary.MAX_WORD_LENGTH) return null
        if (words.isDictionaryWord(word)) return null
        val sentenceStart = TextRules.capitalize(before, field.copy(capWords = false, capCharacters = false), true)
        val capitalOnly = word.first().isUpperCase() && word.drop(1).none { it.isUpperCase() }
        return if (sentenceStart && capitalOnly) word.lowercase(locale) else word
    }

    /** [word] learned at once: put back after its correction, or picked as typed (D5). */
    private fun learnNow(word: String, before: String?) {
        val language = words?.language ?: return
        learnable(word, before)?.let { learned?.learn(it, language, wallClock()) }
    }

    /** A learned word put in by a correction or picked from the candidates: a use, so it stays and rises. */
    private fun used(word: String) {
        val language = words?.language ?: return
        if (isLearned(word)) learned?.use(word, language, wallClock())
    }

    /** A new word starts after [before]: the word kept as typed before it counts as used when it is still there, followed by a space or punctuation; [ended]: the text ends here (an action), the word may end it. */
    private fun confirmUse(before: String, ended: Boolean = false) {
        val pending = pendingUse ?: return
        pendingUse = null
        val language = words?.language ?: return
        if (!personal) return
        val after = if (ended) "[^\\p{L}\\p{N}]*$" else "[^\\p{L}\\p{N}]+$"
        val kept = Regex("(^|[^\\p{L}\\p{N}'’])" + Regex.escape(pending) + after, RegexOption.IGNORE_CASE).containsMatchIn(before)
        if (kept) learned?.use(pending, language, wallClock())
    }

    /** A word character typed in T9: a word begins where nothing of a word is before it. */
    private fun t9WordBegins() {
        if (mode != Mode.T9 || !text.known) {
            t9WordStart = null
            return
        }
        val before = text.before(1)
        if (before.isEmpty() || !TextRules.isWordChar(before.last())) t9WordStart = text.cursor
    }

    /**
     * In T9 a word ends with the space or punctuation typed after it, or the action (owner's D12): kept as typed, it is learned as QWERTY's are. Only a word the keyboard typed whole from its start ([t9WordStart]), with no word going on after the cursor.
     */
    private fun t9WordEnds() {
        val start = t9WordStart
        t9WordStart = null
        if (start == null || mode != Mode.T9 || t9Kind() != T9Kind.TEXT || !personal || !text.known) return
        val before = text.before(CONTEXT)
        val typed = TextRules.lastWord(before)
        if (typed.isEmpty() || text.cursor - typed.length != start) return
        if (text.text.getOrNull(text.cursor)?.let(TextRules::isWordChar) == true) return
        val textBefore = before.dropLast(typed.length)
        confirmUse(textBefore)
        pendingUse = learnable(typed, textBefore)
    }

    /** The text before the cursor: the keyboard's copy, else the app's. */
    private fun textBefore(length: Int): String? = if (text.known) text.before(length) else target.before(length)?.toString()

    private fun clearMarks() {
        marked = null
        undo = null
    }

    private fun commit(value: String) {
        text.commit(value)
        target.commit(value)
        expect()
    }

    private fun deleteBefore(length: Int) {
        text.deleteBefore(length)
        target.deleteBefore(length)
        expect()
    }

    private fun select(position: Int) {
        // The cursor moved: a T9 word goes on from elsewhere, not learned
        t9WordStart = null
        text.select(position, position, -1, -1)
        target.select(position, position)
        expect()
    }

    private fun compose(value: String) {
        text.compose(value)
        target.compose(value)
        expect()
    }

    private fun finishComposing() {
        text.finishComposing()
        target.finishComposing()
        expect()
    }

    /** The app will report the cursor where the keyboard's edit left it. */
    private fun expect() {
        expected.addLast(text.cursor to now())
        while (expected.size > EXPECTED_MAX) expected.removeFirst()
    }

    /** The completed words of the sentence before the cursor, the last one last, and the word right before it (only spaces between): the engine's context. */
    private fun previousWords(): List<String> {
        val before = beforeWord()
        val sentence = before.substring(before.indexOfLast { it in SENTENCE_PUNCTUATION } + 1)
        return sentence.split(' ', '\n').filter { it.isNotBlank() && it.any(Char::isLetter) }
    }

    private fun contextWord(): String? {
        val before = beforeWord()
        val trimmed = before.trimEnd(' ')
        if (trimmed.length == before.length) return null
        return TextRules.lastWord(trimmed).takeIf { it.isNotEmpty() }
    }

    /** The text before the cursor without the word being typed. */
    private fun beforeWord(): String {
        val before = if (text.known) text.before(CONTEXT) else target.before(CONTEXT)?.toString().orEmpty()
        return if (word.isNotEmpty() && before.endsWith(word)) before.dropLast(word.length) else before
    }

    /** The field's position of [offset] in the shown text (the pending T9 character is shown, not typed). */
    private fun fieldOffset(offset: Int): Int {
        val pending = t9.pending?.text ?: return offset
        val cursor = text.cursor
        return when {
            offset <= cursor -> offset
            offset >= cursor + pending.length -> offset - pending.length
            else -> cursor
        }
    }

    private fun refresh() {
        val masked = field.password && !passwordShown
        val base = if (masked) {
            buildString {
                text.text.forEachIndexed { index, c -> append(if (index == revealAt) c else MASK) }
            }
        } else {
            text.text
        }
        val cursor = text.cursor.coerceIn(0, base.length)
        val pending = t9.pending?.text
        val marked = marked
        preview = if (pending != null) {
            Preview(base.substring(0, cursor) + pending + base.substring(cursor), cursor + pending.length, cursor until cursor + pending.length, hint, field.password, passwordShown)
        } else {
            val underline = marked?.let { it.start.coerceAtMost(base.length) until it.end.coerceAtMost(base.length) }
            Preview(base, cursor, underline, hint, field.password, passwordShown)
        }
        cycle = t9.pending?.let { it.cycle to it.index }
    }

    private fun config(glide: Boolean) = TouchConfig(
        longPressMs = LONG_PRESS_MS,
        // Space never turns into the trackpad by moving: only by holding (addendum 1 §3.2), so a swipe from it can be Back (D2)
        slop = Float.MAX_VALUE,
        deadZone = DEAD_ZONE,
        slideThreshold = SLIDE_THRESHOLD,
        cancelBelow = 0f,
        glide = glide,
    )

    /** The words of the panel and the gesture lexicon became ready (built in the background). */
    fun wordsChanged() {
        rebuild()
    }

    private fun now(): Long = clock()

    private companion object {
        const val LONG_PRESS_MS = 400L
        const val DEAD_ZONE = 8f

        /** Half a letter's pitch: a press that moves this far is a gesture (the phone keyboard's rule, SPEC §3.2). */
        const val SLIDE_THRESHOLD = 8.9f
        const val PAD_STEP = 12f
        const val REVEAL_MS = 1500L

        /** The keyboard's own edits are reported within this (the phone keyboard's 1 s). */
        const val EXPECTED_MS = 1000L
        const val EXPECTED_MAX = 32
        const val CHAR_CELL_W = 68f
        const val WORD_CELL_W = 80f
        const val WORD_CELLS = 4
        const val CHAR_COLUMNS = 5
        const val WORD_COLUMNS = 2
        const val BEFORE = 64
        const val CONTEXT = 120
        const val MASK = '•'
        const val SENTENCE_PUNCTUATION = ".,?!;:"
        const val OPENERS = "([{„\"'“‚«"
        /** Holding space enters the trackpad in QWERTY (addendum 1 §3.2); not T9's 0, whose trackpad has its bean (owner). */
        val PAD_KEYS = setOf(Role.SPACE)
    }
}
