package sh.hnet.watch.keyboard.ime

import org.junit.Assert.assertEquals
import org.junit.Test

class FieldTextTest {
    @Test
    fun `composing replaces the last composing word and commit ends it`() {
        val text = FieldText()
        text.replace("Ala ", 4, 4)
        text.compose("m")
        text.compose("ma")
        assertEquals("Ala ma", text.text)
        assertEquals(4, text.composingStart)
        text.commit("ma ")
        assertEquals("Ala ma ", text.text)
        assertEquals(7, text.cursor)
        assertEquals(-1, text.composingStart)
    }

    @Test
    fun `delete before the cursor and a region made composing`() {
        val text = FieldText()
        text.replace("kot pies", 3, 3)
        text.deleteBefore(1)
        assertEquals("ko pies", text.text)
        assertEquals(2, text.cursor)
        text.composeRegion(3, 7)
        text.commit("kot")
        assertEquals("ko kot", text.text)
        assertEquals(6, text.cursor)
    }

    @Test
    fun `a selection is replaced`() {
        val text = FieldText()
        text.replace("abcdef", 1, 4)
        text.commit("X")
        assertEquals("aXef", text.text)
        assertEquals(2, text.cursor)
        assertEquals("aX", text.before(10))
    }
}
