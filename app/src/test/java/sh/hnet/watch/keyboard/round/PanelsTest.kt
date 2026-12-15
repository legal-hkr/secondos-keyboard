package sh.hnet.watch.keyboard.round

import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.keyboard.layout.Box
import sh.hnet.keyboard.layout.LayoutParser
import sh.hnet.watch.keyboard.t9.T9Cycles
import sh.hnet.watch.keyboard.t9.T9Kind

class PanelsTest {
    private val polish = LayoutParser.parse(File("src/main/assets/layouts/qwerty_pl.json").readText())

    @Test
    fun `QWERTY's top row fills its chord and its rows sit where the SPEC says (§3_2)`() {
        val panel = RoundLayouts.qwerty(polish, false, Locale.forLanguageTag("pl"))
        val letters = panel.keys.filter { it.role == Role.LETTER }
        assertEquals(26, letters.size)
        val top = letters.filter { it.box.visual.top == 54f }
        assertEquals(10, top.size)
        assertEquals(176.2f, top.last().box.visual.right - top.first().box.visual.left, 0.01f)
        assertEquals(setOf(54f, 87f, 120f), letters.map { it.box.visual.top }.toSet())
    }

    @Test
    fun `holding a gives its Polish variant, holding q its digit`() {
        val panel = RoundLayouts.qwerty(polish, false, Locale.forLanguageTag("pl"))
        val a = panel.keys.first { it.box.key.text == "a" }
        assertEquals("a", a.cells.first())
        assertTrue("ą" in a.cells)
        val q = panel.keys.first { it.box.key.text == "q" }
        assertTrue("1" in q.cells)
    }

    @Test
    fun `beans are hit along their arcs only`() {
        val panel = RoundLayouts.t9(T9Cycles(T9Kind.TEXT, true), false, Locale.US)
        // The middle of the right bezel: Delete; the middle of the left one: Shift
        assertEquals(Role.DELETE, panel.hit(CENTER + 90f, CENTER)?.role)
        assertEquals(Role.SHIFT, panel.hit(CENTER - 90f, CENTER)?.role)
        val (x, y) = Bean.point(88f, 56f)
        assertEquals(Role.TRACKPAD, panel.hit(x, y)?.role)
        // The centre is key 5, not a bean
        assertEquals(Role.T9, panel.hit(CENTER, CENTER)?.role)
        assertFalse(panel.onGrid(CENTER + 90f, CENTER))
    }

    @Test
    fun `the hold panel's cells fit their area, seven as four and three`() {
        val area = Box(30f, 51f, 178f, 155f)
        val cells = RoundLayouts.panelCells(7, area, 68f, columns = 5)
        assertEquals(7, cells.size)
        assertEquals(4, cells.count { it.top == cells.first().top })
        assertTrue(cells.all { it.left >= area.left && it.right <= area.right && it.top >= area.top && it.bottom <= area.bottom })
        val words = RoundLayouts.panelCells(4, Box(16f, 54f, 192f, 150f), 80f, columns = 2)
        assertEquals(80f, words.first().width, 0.01f)
        assertEquals(46f, words.first().height, 0.01f)
    }
}
