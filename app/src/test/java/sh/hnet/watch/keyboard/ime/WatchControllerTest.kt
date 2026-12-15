package sh.hnet.watch.keyboard.ime

import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.keyboard.ime.Around
import sh.hnet.keyboard.ime.TextTarget
import sh.hnet.keyboard.input.ShiftMode
import sh.hnet.keyboard.layout.LayoutParser
import sh.hnet.watch.keyboard.round.Bean
import sh.hnet.watch.keyboard.round.Role

/** The watch keyboard's rules against a field of its own (the review's scenarios, 15 Dec 2026). */
class WatchControllerTest {
    /** A text field: the app's side of the input connection. */
    private class FakeField : TextTarget {
        val state = FieldText().apply { replace("", 0, 0) }

        override fun before(length: Int): CharSequence = state.before(length)
        override fun after(length: Int): CharSequence = state.text.substring(state.cursor)
        override fun around(length: Int): Around? = null
        override fun commit(text: String) = state.commit(text)
        override fun compose(text: String) = state.compose(text)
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
    private val host = object : ControllerHost {
        override fun keyTap() = Unit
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
        textLayout = TextLayout.QWERTY,
        polish = true,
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
            override fun correct(typed: String, previous: List<String>, context: String?) = Correction(if (typed == "teh") "the" else null, listOf("ten"))
            override fun glide(points: List<Pair<Float, Float>>, previous: List<String>, context: String?) = emptyList<String>()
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

    private companion object {
        /** TYPE_CLASS_TEXT, and with TYPE_TEXT_VARIATION_PASSWORD. */
        const val TEXT = 0x1
        const val PASSWORD = 0x81
    }
}
