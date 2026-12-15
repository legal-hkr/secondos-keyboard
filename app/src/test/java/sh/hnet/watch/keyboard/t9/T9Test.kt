package sh.hnet.watch.keyboard.t9

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class T9Test {
    private val text = T9Cycles(T9Kind.TEXT, polish = true)

    @Test
    fun `cycles put base letters first, Polish after, the digit last (SPEC §3_3)`() {
        assertEquals(listOf("a", "b", "c", "ą", "ć", "2"), text.forKey("2"))
        assertEquals(listOf("w", "x", "y", "z", "ź", "ż", "9"), text.forKey("9"))
        assertEquals(listOf("g", "h", "i", "4"), T9Cycles(T9Kind.TEXT, polish = false).forKey("4"))
        assertEquals(listOf("a", "b", "c", "2"), T9Cycles(T9Kind.TEXT, polish = false).forKey("2"))
    }

    @Test
    fun `addresses have their own key 1 and a 0 without space`() {
        assertEquals(listOf("@", ".", "-", "_", "1"), T9Cycles(T9Kind.EMAIL, true).forKey("1"))
        assertEquals(listOf("/", ".", ":", "-", "1"), T9Cycles(T9Kind.URL, true).forKey("1"))
        assertEquals(listOf("0"), T9Cycles(T9Kind.URL, true).forKey("0"))
        assertEquals(listOf(" ", "0"), text.forKey("0"))
    }

    @Test
    fun `taps on one key move through its cycle and wrap`() {
        val machine = T9Machine()
        val cycle = text.forKey("2")
        assertEquals("", machine.tap(2, cycle, 0))
        assertEquals("a", machine.pending?.text)
        machine.tap(2, cycle, 100)
        machine.tap(2, cycle, 200)
        assertEquals("c", machine.pending?.text)
        // c ą ć 2, and round to a
        repeat(4) { machine.tap(2, cycle, 300L + it * 100) }
        assertEquals("a", machine.pending?.text)
    }

    @Test
    fun `another key or the timeout confirms`() {
        val machine = T9Machine()
        machine.tap(2, text.forKey("2"), 0)
        assertEquals("a", machine.tap(3, text.forKey("3"), 100))
        assertEquals("d", machine.pending?.text)
        // 0.8 s later the same key starts over: the pending character was confirmed by the time
        assertEquals("d", machine.tap(3, text.forKey("3"), 100 + T9Machine.TIMEOUT_MS))
        assertEquals("d", machine.pending?.text)
        assertEquals(100 + 2 * T9Machine.TIMEOUT_MS, machine.deadline())
    }

    @Test
    fun `a key of one character types at once`() {
        val machine = T9Machine()
        machine.tap(2, text.forKey("2"), 0)
        assertEquals("a0", machine.tap(0, listOf("0"), 50))
        assertNull(machine.pending)
        assertEquals("0", machine.tap(0, listOf("0"), 60))
    }

    @Test
    fun `delete drops the pending character`() {
        val machine = T9Machine()
        machine.tap(5, text.forKey("5"), 0)
        assertEquals(true, machine.drop())
        assertNull(machine.confirm())
        assertEquals(false, machine.drop())
    }
}
