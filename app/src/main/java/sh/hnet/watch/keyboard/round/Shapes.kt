package sh.hnet.watch.keyboard.round

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import sh.hnet.keyboard.layout.Box

/** The round screen's size and centre, in dp (SPEC §3: 208 dp across). */
const val SCREEN = 208f
const val CENTER = SCREEN / 2

/**
 * A key's shape on the round screen (SPEC §3, §3.5): a fully rounded rectangle in the grid, or a bean along the bezel. Coordinates in dp, y down; angles in degrees from the positive x axis, clockwise (90° is the bottom).
 */
sealed interface Shape {
    /** The rectangle that holds the shape. */
    val bounds: Box

    /** A touch at ([x], [y]) lands on the shape, or within [margin] dp of it. */
    fun hits(x: Float, y: Float, margin: Float): Boolean
}

/** A key of the grid: a rounded rectangle whose radius is half its shorter side (SPEC §2.3). */
data class Pill(override val bounds: Box) : Shape {
    override fun hits(x: Float, y: Float, margin: Float): Boolean =
        x >= bounds.left - margin && x < bounds.right + margin && y >= bounds.top - margin && y < bounds.bottom + margin
}

/**
 * A key along the bezel (`BezelBean`, SPEC §3.5): an arc of [thickness] around the centre line of [radius], stroked with round caps, the whole bean (its caps included) from [start] to [end] degrees ([start] < [end]; both may be negative, the right bezel's −18°–18°). A bean shorter than its caps is a round key (the comma, the period).
 */
data class Bean(val radius: Float, val thickness: Float, val start: Float, val end: Float) : Shape {
    val middle: Float get() = (start + end) / 2

    /** The angle a round cap takes at each end (owner's test: the caps drawn beyond the SPEC's angles made neighbours overlap). */
    private val cap: Float get() = ((thickness / 2) / radius * 180f / PI).toFloat()

    /** The stroked arc between the caps; equal ends: a round key. */
    val arcStart: Float get() = minOf(start + cap, middle)
    val arcEnd: Float get() = maxOf(end - cap, middle)

    override val bounds: Box by lazy {
        // The arc's points every degree, its two edges, and the caps' reach
        val xs = ArrayList<Float>()
        val ys = ArrayList<Float>()
        var angle = arcStart
        while (true) {
            for (r in listOf(radius - thickness / 2, radius + thickness / 2)) {
                val (x, y) = point(r, angle)
                xs += x
                ys += y
            }
            if (angle >= arcEnd) break
            angle = minOf(angle + 1f, arcEnd)
        }
        val reach = thickness / 2
        Box(xs.min() - reach, ys.min() - reach, xs.max() + reach, ys.max() + reach)
    }

    override fun hits(x: Float, y: Float, margin: Float): Boolean {
        val r = hypot(x - CENTER, y - CENTER)
        if (r < radius - thickness / 2 - margin || r > radius + thickness / 2 + margin) return false
        // The margin as an angle at this radius (the caps are within start..end)
        val spare = (margin / radius * 180f / PI).toFloat()
        val angle = angleOf(x, y)
        return listOf(angle - 360f, angle, angle + 360f).any { it >= start - spare && it <= end + spare }
    }

    companion object {
        /** A point at [r] from the centre, at [angle] degrees. */
        fun point(r: Float, angle: Float): Pair<Float, Float> {
            val radians = angle * PI / 180
            return (CENTER + r * cos(radians)).toFloat() to (CENTER + r * sin(radians)).toFloat()
        }

        /** The angle of ([x], [y]) around the centre, −180°–180°. */
        fun angleOf(x: Float, y: Float): Float = (atan2(y - CENTER, x - CENTER) * 180 / PI).toFloat()
    }
}
