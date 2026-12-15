package sh.hnet.watch.keyboard.ime

/**
 * The field's text as the preview shows it (SPEC §5): the app's own text when it gives it, and the keyboard's own edits applied at once, so typing never waits for the app's report (and, where the app gives no text, what the keyboard typed since it opened). [composingStart]..[composingEnd] is the word being typed, −1 when none. Pure.
 */
class FieldText {
    var text: String = ""
        private set
    var selectionStart = 0
        private set
    var selectionEnd = 0
        private set
    var composingStart = -1
        private set
    var composingEnd = -1
        private set

    /** The app said what its text is: false while only the keyboard's own copy is known (SPEC §5). */
    var known = false
        private set

    val cursor: Int get() = selectionEnd

    /** The app's whole text and selection ([composing] its composing span, −1 when none). */
    fun replace(text: String, selectionStart: Int, selectionEnd: Int, composingStart: Int = -1, composingEnd: Int = -1) {
        this.text = text
        this.selectionStart = selectionStart.coerceIn(0, text.length)
        this.selectionEnd = selectionEnd.coerceIn(0, text.length)
        setComposing(composingStart, composingEnd)
        known = true
    }

    /** The app moved the selection or the composing span (its report after any change). */
    fun select(start: Int, end: Int, composingStart: Int = this.composingStart, composingEnd: Int = this.composingEnd) {
        selectionStart = start.coerceIn(0, text.length)
        selectionEnd = end.coerceIn(0, text.length)
        setComposing(composingStart, composingEnd)
    }

    /** [value] in place of the composing word, or of the selection; the cursor after it, nothing composing. */
    fun commit(value: String) {
        val (start, end) = replacedRange()
        text = text.substring(0, start) + value + text.substring(end)
        selectionStart = start + value.length
        selectionEnd = selectionStart
        composingStart = -1
        composingEnd = -1
    }

    /** [value] as the composing word, in place of the last one (or of the selection). */
    fun compose(value: String) {
        val (start, end) = replacedRange()
        text = text.substring(0, start) + value + text.substring(end)
        composingStart = start
        composingEnd = start + value.length
        selectionStart = composingEnd
        selectionEnd = composingEnd
    }

    fun finishComposing() {
        composingStart = -1
        composingEnd = -1
    }

    /** The text from [start] to [end] made the composing word. */
    fun composeRegion(start: Int, end: Int) {
        setComposing(start, end)
    }

    /** [length] characters before the cursor removed. */
    fun deleteBefore(length: Int) {
        val end = selectionStart
        val start = (end - length).coerceAtLeast(0)
        text = text.substring(0, start) + text.substring(end)
        selectionStart = start
        selectionEnd = start + (selectionEnd - end).coerceAtLeast(0)
        composingStart = -1
        composingEnd = -1
    }

    /** The text before the cursor, up to [length] characters. */
    fun before(length: Int): String = text.substring((selectionStart - length).coerceAtLeast(0), selectionStart)

    /** A new field: nothing known. */
    fun clear() {
        text = ""
        selectionStart = 0
        selectionEnd = 0
        composingStart = -1
        composingEnd = -1
        known = false
    }

    private fun replacedRange(): Pair<Int, Int> =
        if (composingStart in 0..composingEnd && composingEnd <= text.length) composingStart to composingEnd else selectionStart to selectionEnd

    private fun setComposing(start: Int, end: Int) {
        if (start in 0..end && end <= text.length && start != end) {
            composingStart = start
            composingEnd = end
        } else {
            composingStart = -1
            composingEnd = -1
        }
    }
}
