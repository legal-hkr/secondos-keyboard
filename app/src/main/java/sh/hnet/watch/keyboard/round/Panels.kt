package sh.hnet.watch.keyboard.round

import java.util.Locale
import kotlin.math.PI
import sh.hnet.keyboard.layout.Box
import sh.hnet.keyboard.layout.Casing
import sh.hnet.keyboard.layout.Key
import sh.hnet.keyboard.layout.KeyBox
import sh.hnet.keyboard.layout.KeyKind
import sh.hnet.keyboard.layout.LayoutSpec
import sh.hnet.keyboard.layout.Popup
import sh.hnet.keyboard.layout.PopupCell
import sh.hnet.watch.keyboard.t9.T9Cycles

/** What a key of the round keyboard is for (SPEC §3). */
enum class Role { LETTER, T9, SYMBOL_GROUP, DIGIT, SHIFT, DELETE, SYMBOLS, LETTERS, SWITCH, SPACE, ZERO, PUNCTUATION, SEPARATOR, TRACKPAD }

/** What a key shows: a label, a T9 key's digit over its letters, or an icon (by its role and state, drawn by the UI). */
sealed interface Face {
    data class Label(val text: String) : Face

    data class Stacked(val top: String, val bottom: String) : Face

    data object Icon : Face
}

/**
 * One key of the round keyboard: the key the touch machine knows ([box]: its touch cell and drawn rectangle), its [shape] on the circle and its [face]. [cells] are what holding it offers in the hold panel (SPEC §3.2, §4.3), the key's own character first.
 */
data class RoundKey(val box: KeyBox, val shape: Shape, val role: Role, val face: Face, val cells: List<String> = emptyList()) {
    val id: Int get() = box.key.id
}

/** The keys shown now: [grid] the keys inside the circle (a swipe starting on one is typing, not Back: owner's D2), and the beans along the bezel. */
class RoundPanel(val keys: List<RoundKey>) {
    private val beans = keys.filter { it.shape is Bean }
    private val grid = keys.filter { it.shape is Pill }

    /** The key under ([x], [y]): the beans first (with a margin), then the grid's touch cells. */
    fun hit(x: Float, y: Float): RoundKey? =
        beans.firstOrNull { it.shape.hits(x, y, BEAN_MARGIN) } ?: grid.firstOrNull { it.box.touch.contains(x, y) }

    /** A touch at ([x], [y]) starts on a key of the grid. */
    fun onGrid(x: Float, y: Float): Boolean = grid.any { it.box.touch.contains(x, y) }

    fun key(id: Int): RoundKey? = keys.firstOrNull { it.id == id }

    companion object {
        const val BEAN_MARGIN = 3f
    }
}

/**
 * The round keyboard's layouts with the SPEC's geometry (SPEC §3.2–§3.4, §4.2; addendum 1 §3.3, §3.4): QWERTY for text, T9 for passwords and addresses, the symbols page shared by both, the number pad. Pure; dp on the 208 dp circle.
 */
object RoundLayouts {
    // QWERTY (SPEC §3.2)
    private const val LETTER_W = 16f
    private const val LETTER_H = 30f
    private const val LETTER_GAP = 1.8f
    private const val WIDE_W = 24f
    private val ROWS_Y = floatArrayOf(54f, 87f, 120f)
    private const val BEAN_RADIUS = 88f
    private const val BEAN_THICKNESS = 22f
    private val BOTTOM = Bean(BEAN_RADIUS, BEAN_THICKNESS, 0f, 0f)

    // T9, the symbols page and the number pad (SPEC §3.3, §3.4)
    private const val T9_W = 44f
    private const val T9_H = 32f
    private val T9_X = floatArrayOf(34f, 82f, 130f)
    private val T9_Y = floatArrayOf(51f, 87f, 123f)
    private const val ZERO_Y = 159f
    private val LEFT_BEAN = Bean(90f, 22f, 162f, 198f)
    private val RIGHT_BEAN = Bean(90f, 22f, -18f, 18f)
    private val SYMBOLS_BEAN = Bean(88f, 22f, 112f, 136f)

    /** The trackpad's bean (addendum 1 §3.3), lower right, mirroring `?123`. */
    val TRACKPAD_BEAN = Bean(88f, 22f, 44f, 68f)

    /** The space for one character of a T9 cycle along its bean (owner, 15 Dec 2026), from centre to centre: the current one's 18 dp circle reaches 1 dp into its neighbours' cells, clear of their characters. */
    const val CYCLE_CELL = 16f

    /** The cycle's bean against the top edge (owner's test: with the other beans' radius it left a gap and covered more of the preview): 2 dp from the edge, as Wear's `TimeText`. */
    private const val CYCLE_RADIUS = CENTER - 2f - BEAN_THICKNESS / 2

    /**
     * The bean of a T9 key's cycle of [count] characters (owner, 15 Dec 2026, in place of SPEC §3.5's `CycleArc`): along the top edge, as thick as the other beans, centred above the preview, a [CYCLE_CELL] for each character between its caps' centres. It may cover the preview's top while the cycle lasts (owner).
     */
    fun cycleBean(count: Int): Bean {
        val length = (count - 1).coerceAtLeast(0) * CYCLE_CELL + BEAN_THICKNESS
        val half = (length / 2 / CYCLE_RADIUS * 180f / PI).toFloat()
        return Bean(CYCLE_RADIUS, BEAN_THICKNESS, -90f - half, -90f + half)
    }

    /** The trackpad's surface (addendum 1 §3.5). */
    val TRACKPAD_AREA = Box(30f, 54f, 178f, 156f)

    /** The hold panel's area over the letters (SPEC §3.5). */
    val QWERTY_PANEL_AREA = Box(16f, 54f, 192f, 150f)
    val T9_PANEL_AREA = Box(30f, 51f, 178f, 155f)

    /** The symbols page's groups (SPEC §4.2), each typed by taps as a T9 key. */
    val SYMBOL_GROUPS = listOf("123", "456", "7890", ".,?!", "'\"-_", "@#/:", ";()&", "+=*%", "$€<>")

    private val TOP_ROW_DIGITS = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
    private const val DIGIT_PLACE = "{digit}"

    /** QWERTY from the phone keyboard's layout file [spec] (its letters and their held variants), in capitals while [upper]. */
    fun qwerty(spec: LayoutSpec, upper: Boolean, locale: Locale): RoundPanel {
        val keys = ArrayList<RoundKey>()
        var id = 0
        spec.rows.take(3).forEachIndexed { rowIndex, row ->
            val widths = row.map { if (it.kind == KeyKind.CHAR) LETTER_W else WIDE_W }
            val total = widths.sum() + LETTER_GAP * (row.size - 1)
            var x = CENTER - total / 2
            val top = ROWS_Y[rowIndex]
            row.forEachIndexed { column, spec ->
                val width = widths[column]
                val visual = Box(x, top, x + width, top + LETTER_H)
                // The gaps shared between neighbours; the row's ends reach a little further out
                val touch = Box(
                    visual.left - if (column == 0) EDGE_REACH else LETTER_GAP / 2,
                    visual.top - ROW_GAP / 2,
                    visual.right + if (column == row.lastIndex) EDGE_REACH else LETTER_GAP / 2,
                    visual.bottom + ROW_GAP / 2,
                )
                keys += when (spec.kind) {
                    KeyKind.SHIFT -> RoundKey(KeyBox(Key(id++, KeyKind.SHIFT), touch, visual), Pill(visual), Role.SHIFT, Face.Icon)
                    KeyKind.DELETE -> RoundKey(KeyBox(Key(id++, KeyKind.DELETE, repeats = true), touch, visual), Pill(visual), Role.DELETE, Face.Icon)
                    else -> {
                        // The top row's digits on its long press, as the phone keyboard places them without its number row: where the layout says ("{digit}" after ę and ó in Polish), else first
                        val digit = if (rowIndex == 0) TOP_ROW_DIGITS.getOrNull(column) else null
                        val variants = when {
                            digit == null -> spec.popup - DIGIT_PLACE
                            DIGIT_PLACE in spec.popup -> spec.popup.map { if (it == DIGIT_PLACE) digit else it }
                            else -> listOf(digit) + spec.popup
                        }
                        val cells = (listOf(spec.text) + variants).distinct().take(PANEL_MAX).map { Casing.apply(it, upper, locale) }
                        val popup = if (cells.size > 1) Popup(listOf(cells.map { PopupCell(it) })) else Popup(emptyList())
                        val label = Casing.apply(spec.label, upper, locale)
                        RoundKey(KeyBox(Key(id++, KeyKind.CHAR, spec.text, label, popup = popup, cased = true), touch, visual), Pill(visual), Role.LETTER, Face.Label(label), cells.takeIf { it.size > 1 }.orEmpty())
                    }
                }
                x += width + LETTER_GAP
            }
        }
        // The bottom bezel (SPEC §3.2): ?123 26°, comma 14°, space 36°, period 14°, 3° apart, from 139.5° to 40.5°
        keys += bean(id++, KeyKind.SYMBOLS, BOTTOM.copy(start = 113.5f, end = 139.5f), Role.SYMBOLS, Face.Label("?123"))
        keys += bean(id++, KeyKind.CHAR, BOTTOM.copy(start = 96.5f, end = 110.5f), Role.PUNCTUATION, Face.Label(","), text = ",")
        keys += bean(id++, KeyKind.SPACE, BOTTOM.copy(start = 57.5f, end = 93.5f), Role.SPACE, Face.Icon)
        keys += bean(id, KeyKind.CHAR, BOTTOM.copy(start = 40.5f, end = 54.5f), Role.PUNCTUATION, Face.Label("."), text = ".")
        return RoundPanel(keys)
    }

    /** T9 (SPEC §3.3): [cycles] by the field, in capitals while [upper]. */
    fun t9(cycles: T9Cycles, upper: Boolean, locale: Locale): RoundPanel {
        val keys = ArrayList<RoundKey>()
        for (index in 0 until 9) {
            val digit = (index + 1).toString()
            val cycle = cycles.forKey(digit).map { Casing.apply(it, upper, locale) }
            val letters = Casing.apply(cycles.label(digit), upper, locale)
            keys += grid(index, digit, KeyKind.CHAR, Role.T9, Face.Stacked(digit, letters), cycle)
        }
        // 0 as the other T9 keys (owner, 15 Dec 2026, over addendum 1 §5.1's holding 0): its cycle by taps, holding opens its panel; the trackpad has its bean beside it
        val zeroCells = cycles.forKey("0")
        val zeroPopup = if (zeroCells.size > 1) Popup(listOf(zeroCells.map { PopupCell(it) })) else Popup(emptyList())
        keys += RoundKey(
            KeyBox(Key(9, KeyKind.CHAR, "0", popup = zeroPopup), touchOf(zeroBox()), zeroBox()),
            Pill(zeroBox()),
            Role.ZERO,
            if (cycles.zeroSpace) Face.Stacked("0", "") else Face.Label("0"),
            zeroCells,
        )
        keys += bean(10, KeyKind.SHIFT, LEFT_BEAN, Role.SHIFT, Face.Icon)
        keys += bean(11, KeyKind.DELETE, RIGHT_BEAN, Role.DELETE, Face.Icon, repeats = true)
        keys += bean(12, KeyKind.SYMBOLS, SYMBOLS_BEAN, Role.SYMBOLS, Face.Label("?123"))
        keys += bean(13, KeyKind.EDIT, TRACKPAD_BEAN, Role.TRACKPAD, Face.Icon, text = TRACKPAD)
        return RoundPanel(keys)
    }

    /** The symbols page (SPEC §4.2), shared by QWERTY and T9: the groups, Delete, and along the bottom bezel `abc`, the layout switch and space. */
    fun symbols(): RoundPanel {
        val keys = ArrayList<RoundKey>()
        SYMBOL_GROUPS.forEachIndexed { index, group ->
            val cells = group.codePoints().toArray().map { String(Character.toChars(it)) }
            keys += grid(index, group, KeyKind.CHAR, Role.SYMBOL_GROUP, Face.Label(group), cells)
        }
        keys += bean(9, KeyKind.DELETE, RIGHT_BEAN, Role.DELETE, Face.Icon, repeats = true)
        val bottom = Bean(88f, 22f, 0f, 0f)
        keys += bean(10, KeyKind.LETTERS, bottom.copy(start = 106f, end = 130f), Role.LETTERS, Face.Label("abc"))
        keys += bean(11, KeyKind.EDIT, bottom.copy(start = 87f, end = 103f), Role.SWITCH, Face.Icon, text = SWITCH)
        keys += bean(12, KeyKind.SPACE, bottom.copy(start = 50f, end = 84f), Role.SPACE, Face.Icon)
        return RoundPanel(keys)
    }

    /** The number pad (SPEC §3.4): the digits in T9's places, 0 under 8, Delete; on the left bezel [left] (the decimal separator, `-` or `+`) where the field takes it; the trackpad's bean while [pad] (not in PIN fields, addendum 2 §3.4). */
    fun number(left: String?, pad: Boolean = true): RoundPanel {
        val keys = ArrayList<RoundKey>()
        for (index in 0 until 9) {
            val digit = (index + 1).toString()
            keys += grid(index, digit, KeyKind.CHAR, Role.DIGIT, Face.Label(digit))
        }
        keys += RoundKey(KeyBox(Key(9, KeyKind.CHAR, "0"), touchOf(zeroBox()), zeroBox()), Pill(zeroBox()), Role.DIGIT, Face.Label("0"))
        keys += bean(10, KeyKind.DELETE, RIGHT_BEAN, Role.DELETE, Face.Icon, repeats = true)
        if (pad) keys += bean(11, KeyKind.EDIT, TRACKPAD_BEAN, Role.TRACKPAD, Face.Icon, text = TRACKPAD)
        if (left != null) keys += bean(12, KeyKind.CHAR, LEFT_BEAN, Role.SEPARATOR, Face.Label(left), text = left)
        return RoundPanel(keys)
    }

    /** Trackpad mode (addendum 1 §5.1): only the bean, on, to leave it. */
    fun trackpad(): RoundPanel = RoundPanel(listOf(bean(0, KeyKind.EDIT, TRACKPAD_BEAN, Role.TRACKPAD, Face.Icon, text = TRACKPAD)))

    /** The hold panel's cells (SPEC §3.5): at most [columns] a row (characters five, words two), centred in [area], each at most [maxWidth] × 56 dp. */
    fun panelCells(count: Int, area: Box, maxWidth: Float, columns: Int): List<Box> {
        if (count == 0) return emptyList()
        val rows = (count + columns - 1) / columns
        // Rows as even as they can be (7 characters: 4 and 3)
        val perRow = (count + rows - 1) / rows
        val width = minOf(maxWidth, (area.width - PANEL_GAP * (perRow - 1)) / perRow)
        val height = minOf(PANEL_CELL_H, (area.height - PANEL_GAP * (rows - 1)) / rows)
        val top = area.top + (area.height - (rows * height + (rows - 1) * PANEL_GAP)) / 2
        return (0 until count).map { index ->
            val row = index / perRow
            val inRow = if (row == rows - 1) count - row * perRow else perRow
            val column = index - row * perRow
            val left = area.left + (area.width - (inRow * width + (inRow - 1) * PANEL_GAP)) / 2 + column * (width + PANEL_GAP)
            val y = top + row * (height + PANEL_GAP)
            Box(left, y, left + width, y + height)
        }
    }

    private fun grid(index: Int, text: String, kind: KeyKind, role: Role, face: Face, cells: List<String> = emptyList()): RoundKey {
        val visual = Box(T9_X[index % 3], T9_Y[index / 3], T9_X[index % 3] + T9_W, T9_Y[index / 3] + T9_H)
        val popup = if (cells.size > 1) Popup(listOf(cells.map { PopupCell(it) })) else Popup(emptyList())
        return RoundKey(KeyBox(Key(index, kind, text, popup = popup), touchOf(visual), visual), Pill(visual), role, face, cells.takeIf { it.size > 1 }.orEmpty())
    }

    private fun zeroBox() = Box(T9_X[1], ZERO_Y, T9_X[1] + T9_W, ZERO_Y + T9_H)

    private fun touchOf(visual: Box) = Box(visual.left - T9_GAP / 2, visual.top - T9_GAP / 2, visual.right + T9_GAP / 2, visual.bottom + T9_GAP / 2)

    private fun bean(id: Int, kind: KeyKind, shape: Bean, role: Role, face: Face, text: String = "", repeats: Boolean = false): RoundKey =
        RoundKey(KeyBox(Key(id, kind, text, repeats = repeats), shape.bounds, shape.bounds), shape, role, face)

    /** The texts of the beans that act but type nothing (KeyKind.EDIT). */
    const val TRACKPAD = "trackpad"
    const val SWITCH = "switch"

    private const val ROW_GAP = 3f
    private const val EDGE_REACH = 4f
    private const val T9_GAP = 4f
    private const val PANEL_MAX = 10
    private const val PANEL_GAP = 4f
    private const val PANEL_CELL_H = 56f
}
