// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.util.LruCache
import android.view.View
import kotlin.math.cos
import kotlin.math.max

/** The shape of a ride, small, in the colours of its speed ([SpeedScale]): no map, so it needs neither the network nor a key. */
class RouteView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    /** [xy]: x, y, x, y… in a square of side 1, and [colors] of each; empty for a ride without positions. */
    class Shape(val xy: FloatArray, val colors: IntArray)

    var shape = Shape(FloatArray(0), IntArray(0))
        set(v) { field = v; invalidate() }

    /** Instead of a map, in a build without a key for one: the whole width, on the page itself. */
    fun showLarge(points: List<TrackPoint>) {
        large = true
        line.strokeWidth = 5 * dp
        shape = Shape(shapeOf(points, LARGE_POINTS), colorsOf(points, LARGE_POINTS))
    }
    private var large = false

    private val dp = resources.displayMetrics.density
    private val ground = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.surface_high) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3 * dp; strokeCap = Paint.Cap.ROUND
    }
    private val end = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.text_primary) }

    override fun onDraw(c: Canvas) {
        if (!large) c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 12 * dp, 12 * dp, ground)
        val xy = shape.xy
        if (xy.size < 4) return
        val pad = (if (large) 32 else 10) * dp
        val side = minOf(width, height) - 2 * pad
        c.translate((width - side) / 2 - pad, (height - side) / 2 - pad)
        for (i in 2 until xy.size step 2) {
            line.color = shape.colors[i / 2]
            c.drawLine(pad + xy[i - 2] * side, pad + xy[i - 1] * side, pad + xy[i] * side, pad + xy[i + 1] * side, line)
        }
        c.drawCircle(pad + xy[xy.size - 2] * side, pad + xy[xy.size - 1] * side, (if (large) 7f else 3.5f) * dp, end)   // where it ended
    }

    companion object {
        private const val POINTS = 80
        private const val LARGE_POINTS = 1_500
        private val cache = LruCache<String, Shape>(100)

        fun cached(id: String): Shape? = cache.get(id)

        /** Reads the ride, so not on the main thread. */
        fun load(ctx: Context, id: String): Shape =
            cache.get(id) ?: TripStore.get(ctx, id)?.points.orEmpty().let { Shape(shapeOf(it), colorsOf(it)) }.also { cache.put(id, it) }

        /** The points that are drawn: the same for the line and its colours. */
        private fun drawn(points: List<TrackPoint>, most: Int): List<Int> {
            val step = max(1, points.size / most)
            return points.indices.filter { it % step == 0 || it == points.lastIndex }
        }

        private fun colorsOf(points: List<TrackPoint>, most: Int = POINTS): IntArray = SpeedScale(points).let { s -> drawn(points, most).map { s.color(it) }.toIntArray() }

        /** North up, centred, as big as fits, and with at most about [most] points. */
        internal fun shapeOf(points: List<TrackPoint>, most: Int = POINTS): FloatArray {
            if (points.size < 2) return FloatArray(0)
            val some = drawn(points, most).map { points[it] }
            val shrink = cos(Math.toRadians(some.sumOf { it.lat } / some.size))   // a degree of longitude is shorter away from the equator
            val x = some.map { it.lon * shrink }; val y = some.map { -it.lat }
            val w = x.max() - x.min(); val h = y.max() - y.min()
            val side = max(w, h)
            if (side < 1e-6) return FloatArray(0)
            return FloatArray(some.size * 2) { i ->
                val k = i / 2
                (if (i % 2 == 0) (x[k] - x.min() + (side - w) / 2) / side else (y[k] - y.min() + (side - h) / 2) / side).toFloat()
            }
        }
    }
}
