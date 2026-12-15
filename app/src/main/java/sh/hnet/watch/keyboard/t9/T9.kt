package sh.hnet.watch.keyboard.t9

/** Which T9 cycles a field gets (SPEC §3.3): text and passwords, an e-mail address, a web address. */
enum class T9Kind { TEXT, EMAIL, URL }

/**
 * The T9 keys' cycles (SPEC §3.3; owner, 15 Dec 2026): base letters first, Polish after (while [polish]), the digit last. Key 1 holds punctuation (the e-mail's and web address's own); 0 is a space then 0, an address's 0 only.
 */
class T9Cycles(val kind: T9Kind, val polish: Boolean) {
    /** 0 types a space first (not in addresses: they have none). */
    val zeroSpace: Boolean get() = kind == T9Kind.TEXT

    fun forKey(digit: String): List<String> = when (digit) {
        "1" -> when (kind) {
            T9Kind.TEXT -> listOf(".", ",", "?", "!", "'", "-", "1")
            T9Kind.EMAIL -> listOf("@", ".", "-", "_", "1")
            T9Kind.URL -> listOf("/", ".", ":", "-", "1")
        }
        "0" -> if (zeroSpace) listOf(" ", "0") else listOf("0")
        else -> {
            val letters = LETTERS.getValue(digit)
            letters.map(Char::toString) + (if (polish) POLISH[digit].orEmpty().map(Char::toString) else emptyList()) + digit
        }
    }

    /** What the key shows under its digit (SPEC §3.3: the base letters, key 1's punctuation). */
    fun label(digit: String): String = when (digit) {
        "1" -> when (kind) {
            T9Kind.TEXT -> ".,?!"
            T9Kind.EMAIL -> "@.-_"
            T9Kind.URL -> "/.:-"
        }
        else -> LETTERS[digit].orEmpty()
    }

    private companion object {
        val LETTERS = mapOf("2" to "abc", "3" to "def", "4" to "ghi", "5" to "jkl", "6" to "mno", "7" to "pqrs", "8" to "tuv", "9" to "wxyz")
        val POLISH = mapOf("2" to "ąć", "3" to "ę", "5" to "ł", "6" to "ńó", "7" to "ś", "9" to "źż")
    }
}

/**
 * Typing by repeated taps (SPEC §4.3): a tap shows a key's first character as pending; each further tap on the same key within [timeoutMs] moves through its cycle and wraps around. The pending character is confirmed by another key, by [timeoutMs] without a tap, or by the keyboard ([confirm]: the cursor moved, the action, a switch of layout). Pure.
 */
class T9Machine(private val timeoutMs: Long = TIMEOUT_MS) {
    /** A character shown but not typed yet: the key's [id], its [cycle] and where in it. */
    data class Pending(val id: Int, val cycle: List<String>, val index: Int, val time: Long) {
        val text: String get() = cycle[index]
    }

    var pending: Pending? = null
        private set

    /**
     * A tap on key [id] whose characters are [cycle] at [time]. Returns what is confirmed and to be typed now: the previous key's pending character, and a key of one character at once (an address's 0).
     */
    fun tap(id: Int, cycle: List<String>, time: Long): String {
        val current = pending
        if (current != null && current.id == id && time - current.time < timeoutMs && current.cycle == cycle) {
            pending = current.copy(index = (current.index + 1) % cycle.size, time = time)
            return ""
        }
        val confirmed = current?.text.orEmpty()
        if (cycle.size <= 1) {
            pending = null
            return confirmed + cycle.firstOrNull().orEmpty()
        }
        pending = Pending(id, cycle, 0, time)
        return confirmed
    }

    /** The pending character confirmed (to be typed); null when there was none. */
    fun confirm(): String? {
        val text = pending?.text
        pending = null
        return text
    }

    /** The pending character dropped, not typed (Delete takes it first, SPEC §4.6). */
    fun drop(): Boolean {
        val had = pending != null
        pending = null
        return had
    }

    /** When the pending character confirms itself, if there is one. */
    fun deadline(): Long? = pending?.let { it.time + timeoutMs }

    companion object {
        const val TIMEOUT_MS = 800L
    }
}
