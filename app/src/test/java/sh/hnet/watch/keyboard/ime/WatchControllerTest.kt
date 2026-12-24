package sh.hnet.watch.keyboard.ime

import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.keyboard.ime.Around
import sh.hnet.keyboard.ime.TextTarget
import sh.hnet.keyboard.input.ShiftMode
import sh.hnet.keyboard.layout.LayoutParser
import sh.hnet.keyboard.learn.UserWords
import sh.hnet.watch.keyboard.round.Bean
import sh.hnet.watch.keyboard.round.Role
import sh.hnet.watch.keyboard.settings.Options

/** The watch keyboard's rules against a field of its own (the review's scenarios, 15 Dec 2026). */
class WatchControllerTest {
    /** A text field: the app's side of the input connection. */
    private class FakeField : TextTarget {
        val state = FieldText().apply { replace("", 0, 0) }

        /** The field's longest length, as an app's filter holds it. */
        var longest = Int.MAX_VALUE

        override fun before(length: Int): CharSequence = state.before(length)
        override fun after(length: Int): CharSequence = state.text.substring(state.cursor)
        override fun around(length: Int): Around? = null
        override fun commit(text: String) = state.commit(text)
        override fun compose(text: String) {
            if (text.length <= longest) state.compose(text)
        }
        override fun finishComposing() = state.finishComposing()
        override fun composeRegion(start: Int, end: Int) = state.composeRegion(start, end)
        override fun deleteBefore(length: Int) = state.deleteBefore(length)
        override fun key(code: Int, meta: Int) = Unit
        override fun keyChars(text: String) = state.commit(text)
        override fun enter() = Unit
        override fun action(id: Int) = Unit
        override fun menu(id: Int) = Unit
        override fun select(start: Int, end: Int) = state.select(start, end, -1, -1)
        override fun batch(block: () -> Unit) = block()
    }

    private var time = 1_000L
    private val field = FakeField()
    private var taps = 0
    private val host = object : ControllerHost {
        override fun keyTap() {
            taps++
        }
        override fun cursorStep() = Unit
        override fun hide() = Unit
        override fun saveTextLayout(layout: TextLayout) = Unit
        override fun showsPasswords() = false
        override fun schedule(time: Long?) = Unit
        override fun fetchText(): FieldText = FieldText().apply { replace(field.state.text, field.state.selectionStart, field.state.selectionEnd) }
    }
    private val controller = WatchController(
        target = field,
        host = host,
        locale = Locale.forLanguageTag("pl"),
        qwertySpec = LayoutParser.parse(File("src/main/assets/layouts/qwerty_pl.json").readText()),
        options = Options(),
        systemLanguage = "pl",
        decimalSeparator = ",",
        clock = { time },
    )
    private var finger = 0L

    private fun tapAt(x: Float, y: Float) {
        val id = ++finger
        controller.down(id, x, y, time)
        time += 50
        controller.up(id, time)
        time += 50
    }

    private fun key(text: String) = controller.panel.keys.first { it.box.key.text == text }

    private fun tapKey(text: String) = key(text).box.visual.let { tapAt(it.centerX, it.centerY) }

    private fun tapRole(role: Role) {
        val key = controller.panel.keys.first { it.role == role }
        val shape = key.shape
        if (shape is Bean) Bean.point(shape.radius, shape.middle).let { (x, y) -> tapAt(x, y) } else key.box.visual.let { tapAt(it.centerX, it.centerY) }
    }

    @Test
    fun `a variant from the hold panel joins the word being typed (review 1)`() {
        controller.start(TEXT, 0, null, restarting = false)
        tapKey("m")
        tapKey("o")
        // Hold z, lift without moving: the panel stays; then a tap on ż
        val z = key("z").box.visual
        val id = ++finger
        controller.down(id, z.centerX, z.centerY - 10f, time)
        time += 450
        controller.tick(time)
        controller.move(id, z.centerX + 0.5f, z.centerY - 10f, time)
        controller.up(id, time)
        val hold = controller.hold
        assertNotNull("the panel stays open for a tap", hold)
        val cell = hold!!.boxes[hold.cells.indexOf("ż")]
        tapAt(cell.centerX, cell.centerY)
        tapKey("e")
        assertEquals("może", field.state.text)
    }

    @Test
    fun `letters stay when the app reports them late (review)`() {
        controller.start(TEXT, 0, null, restarting = false)
        tapKey("m")
        // The app was busy: its report comes after the second the keyboard waits
        time += 1500
        controller.appChanged(1, 1, 0, 1)
        tapKey("o")
        assertEquals("mo", field.state.text)
        time += 1500
        controller.appChanged(2, 2, 1, 2)
        tapRole(Role.SPACE)
        assertEquals("mo ", field.state.text)
    }

    @Test
    fun `a word half typed stays when its field starts again (review)`() {
        controller.start(TEXT, 0, null, restarting = false)
        tapKey("m")
        tapKey("o")
        controller.start(TEXT, 0, null, restarting = true)
        tapKey("c")
        assertEquals("moc", field.state.text)
    }

    @Test
    fun `the preview shows what the field took, not what it refused (review)`() {
        controller.start(TEXT, 0, null, restarting = false)
        field.longest = 2
        tapKey("m")
        tapKey("o")
        tapKey("c")
        assertEquals("moc", controller.preview.display)
        time += 1000
        controller.tick(time)
        assertEquals("mo", controller.preview.display)
        assertEquals(2, controller.preview.cursor)
    }

    @Test
    fun `Shift once gives one capital in a password, in T9 (review 2)`() {
        controller.start(PASSWORD, 0, null, restarting = false)
        assertEquals(Mode.T9, controller.mode)
        tapRole(Role.SHIFT)
        assertEquals(ShiftMode.ONCE, controller.shiftMode)
        tapKey("2")
        tapKey("3")
        tapKey("3")
        tapKey("4")
        time += 1000
        controller.tick(time)
        assertEquals("Aeg", field.state.text)
        assertEquals(ShiftMode.OFF, controller.shiftMode)
    }

    @Test
    fun `Delete right after a correction brings the word and its space back (review 6)`() {
        controller.words = object : Words {
            override val glideReady = false
            override val language = "pl"
            override fun correct(typed: String, previous: List<String>, context: String?, personal: Boolean) = Correction(if (typed == "teh") "the" else null, listOf("ten"))
            override fun glide(points: List<Pair<Float, Float>>, previous: List<String>, context: String?, personal: Boolean) = emptyList<String>()
            override fun isDictionaryWord(word: String) = word in listOf("the", "ten")
        }
        controller.start(TEXT, 0, null, restarting = false)
        "teh".forEach { tapKey(it.toString()) }
        tapRole(Role.SPACE)
        assertEquals("the ", field.state.text)
        tapRole(Role.DELETE)
        assertEquals("teh ", field.state.text)
    }

    @Test
    fun `a second finger on the trackpad leaves no key stuck (review 4)`() {
        controller.start(TEXT, 0, null, restarting = false)
        val space = controller.panel.keys.first { it.role == Role.SPACE }.shape as Bean
        val (x, y) = Bean.point(space.radius, space.middle)
        val held = ++finger
        controller.down(held, x, y, time)
        time += 450
        controller.tick(time)
        assertTrue(controller.trackpad)
        tapAt(100f, 100f)
        controller.up(held, time)
        controller.back()
        assertFalse(controller.trackpad)
        tapKey("a")
        assertEquals("a", field.state.text)
    }

    /** "teh" corrected to "the"; the dictionary's words. */
    private val dictionary = object : Words {
        override val glideReady = false
        override val language = "pl"
        override fun correct(typed: String, previous: List<String>, context: String?, personal: Boolean) = Correction(if (typed == "teh") "the" else null, listOf("ten"))
        override fun glide(points: List<Pair<Float, Float>>, previous: List<String>, context: String?, personal: Boolean) = emptyList<String>()
        override fun isDictionaryWord(word: String) = word.lowercase() in listOf("the", "ten", "ok")
    }

    private val learned = UserWords()

    private fun learning() {
        controller.words = dictionary
        controller.learned = learned
    }

    private fun typeWord(word: String) {
        word.forEach { tapKey(it.lowercaseChar().toString()) }
        tapRole(Role.SPACE)
    }

    @Test
    fun `a word kept as typed is learned on its second kept use, without the sentence's capital`() {
        learning()
        controller.start(TEXT or CAP_SENTENCES, 0, null, restarting = false)
        typeWord("hnet")
        typeWord("hnet")
        assertFalse("one kept use so far", learned.isLearned("hnet", "pl"))
        typeWord("ok")
        assertEquals("Hnet hnet ok ", field.state.text)
        assertTrue(learned.isLearned("hnet", "pl"))
        assertEquals("hnet", learned.learned("pl").single().word)
    }

    @Test
    fun `a corrected word is not learned`() {
        learning()
        controller.start(TEXT, 0, null, restarting = false)
        repeat(3) { typeWord("teh") }
        assertFalse(learned.isLearned("teh", "pl"))
    }

    @Test
    fun `Delete after a correction learns the word at once and leaves it uncorrected in the field`() {
        learning()
        controller.start(TEXT, 0, null, restarting = false)
        typeWord("ok")
        typeWord("teh")
        tapRole(Role.DELETE)
        assertTrue(learned.isLearned("teh", "pl"))
        typeWord("teh")
        assertEquals("ok teh teh ", field.state.text)
    }

    @Test
    fun `nothing is learned in a field that asks for no learning`() {
        learning()
        controller.start(TEXT, NO_LEARNING, null, restarting = false)
        repeat(3) { typeWord("hnet") }
        assertFalse(learned.isLearned("hnet", "pl"))
        assertTrue(learned.all().isEmpty())
    }

    @Test
    fun `a word typed in T9 is learned as QWERTY's are (D12)`() {
        learning()
        controller.useOptions(Options(textLayout = TextLayout.T9))
        controller.start(TEXT, 0, null, restarting = false)
        assertEquals(Mode.T9, controller.mode)
        repeat(3) {
            // h n e t: 44 66 33 8, then 0 for the space
            listOf("4", "4", "6", "6", "3", "3", "8").forEach(::tapKey)
            tapRole(Role.ZERO)
            time += 1000
            controller.tick(time)
        }
        assertEquals("hnet hnet hnet ", field.state.text)
        assertTrue(learned.isLearned("hnet", "pl"))
    }

    @Test
    fun `T9 learns no word it didn't type from its start (review)`() {
        learning()
        controller.useOptions(Options(textLayout = TextLayout.T9))
        // The cursor inside the app's word: "Spotk|anie"; a space, then "ok" (the next word would count "Spotk" as kept)
        field.state.replace("Spotkanie", 5, 5)
        controller.start(TEXT, 0, null, restarting = false)
        tapRole(Role.ZERO)
        time += 1000
        controller.tick(time)
        listOf("6", "6", "6", "5", "5").forEach(::tapKey)
        tapRole(Role.ZERO)
        time += 1000
        controller.tick(time)
        assertEquals("Spotk ok anie", field.state.text)
        assertTrue(learned.all().isEmpty())
    }

    @Test
    fun `the last word before Send counts at once (review)`() {
        learning()
        repeat(2) {
            field.state.replace("", 0, 0)
            controller.start(TEXT, SEND, null, restarting = false)
            "hnet".forEach { tapKey(it.toString()) }
            controller.action()
            controller.finish()
        }
        assertTrue(learned.isLearned("hnet", "pl"))
    }

    @Test
    fun `the typed word picked from the candidates is learned at once (D5)`() {
        learning()
        controller.start(TEXT, 0, null, restarting = false)
        typeWord("teh")
        assertEquals("the ", field.state.text)
        controller.tapMarked()
        val hold = controller.hold!!
        val cell = hold.boxes[hold.cells.indexOf("teh")]
        tapAt(cell.centerX, cell.centerY)
        assertEquals("teh ", field.state.text)
        assertTrue(learned.isLearned("teh", "pl"))
    }

    @Test
    fun `capitals off, no capital at the start of a sentence`() {
        controller.useOptions(Options(capitals = false))
        controller.start(TEXT or CAP_SENTENCES, 0, null, restarting = false)
        assertEquals(ShiftMode.OFF, controller.shiftMode)
    }

    @Test
    fun `an option changed while a field is open applies at the next opening`() {
        controller.useOptions(Options())
        controller.start(TEXT or CAP_SENTENCES, 0, null, restarting = false)
        assertEquals(ShiftMode.ONCE, controller.shiftMode)
        controller.useOptions(Options(capitals = false))
        tapKey("a")
        tapRole(Role.DELETE)
        assertEquals("still on in this field", ShiftMode.ONCE, controller.shiftMode)
        controller.finish()
        controller.start(TEXT or CAP_SENTENCES, 0, null, restarting = false)
        assertEquals(ShiftMode.OFF, controller.shiftMode)
    }

    @Test
    fun `Polish letters off, T9's cycles without them`() {
        controller.useOptions(Options(textLayout = TextLayout.T9, polishLetters = false))
        controller.start(TEXT, 0, null, restarting = false)
        assertEquals(listOf("a", "b", "c", "2"), key("2").cells)
    }

    @Test
    fun `holding T9's 0 opens its panel, not the trackpad`() {
        controller.useOptions(Options(textLayout = TextLayout.T9))
        controller.start(TEXT, 0, null, restarting = false)
        val zero = controller.panel.keys.first { it.role == Role.ZERO }.box.visual
        val id = ++finger
        controller.down(id, zero.centerX, zero.centerY, time)
        time += 450
        controller.tick(time)
        controller.up(id, time)
        assertFalse(controller.trackpad)
        val hold = controller.hold
        assertEquals(listOf(" ", "0"), hold?.cells)
        val cell = hold!!.boxes[hold.cells.indexOf("0")]
        tapAt(cell.centerX, cell.centerY)
        tapRole(Role.ZERO)
        time += 1000
        controller.tick(time)
        assertEquals("0 ", field.state.text)
    }

    @Test
    fun `a PIN field has no trackpad bean and nothing on the left bezel, other number fields do`() {
        controller.start(NUMBER or NUMBER_PASSWORD or NUMBER_SIGNED, 0, null, restarting = false)
        assertFalse(controller.panel.keys.any { it.role == Role.TRACKPAD || it.role == Role.SEPARATOR })
        controller.finish()
        controller.start(NUMBER or NUMBER_SIGNED, 0, null, restarting = false)
        assertTrue(controller.panel.keys.any { it.role == Role.TRACKPAD })
        assertTrue(controller.panel.keys.any { it.role == Role.SEPARATOR })
    }

    @Test
    fun `autocorrect off, a tapped word stays as typed`() {
        learning()
        controller.useOptions(Options(autocorrect = false))
        controller.start(TEXT, 0, null, restarting = false)
        typeWord("teh")
        assertEquals("teh ", field.state.text)
        assertNull("nothing underlined", controller.preview.underline)
    }

    @Test
    fun `key vibration off, no taps asked of the service`() {
        controller.useOptions(Options(keyVibration = false))
        controller.start(TEXT, 0, null, restarting = false)
        tapKey("a")
        assertEquals(0, taps)
        controller.finish()
        controller.useOptions(Options(keyVibration = true))
        controller.start(TEXT, 0, null, restarting = false)
        tapKey("a")
        assertEquals(1, taps)
    }

    private companion object {
        /** TYPE_CLASS_TEXT, and with TYPE_TEXT_VARIATION_PASSWORD. */
        const val TEXT = 0x1
        const val PASSWORD = 0x81

        /** TYPE_CLASS_NUMBER, TYPE_NUMBER_VARIATION_PASSWORD, TYPE_NUMBER_FLAG_SIGNED. */
        const val NUMBER = 0x2
        const val NUMBER_PASSWORD = 0x10
        const val NUMBER_SIGNED = 0x1000

        /** IME_ACTION_SEND. */
        const val SEND = 4

        /** TYPE_TEXT_FLAG_CAP_SENTENCES. */
        const val CAP_SENTENCES = 0x4000

        /** IME_FLAG_NO_PERSONALIZED_LEARNING. */
        const val NO_LEARNING = 0x1000000
    }
}
