// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.util.LruCache
import android.view.View
import kotlin.math.cos
import kotlin.math.max

/** The shape of a ride, small: no map, so it needs neither the network nor a key. */
class RouteView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    /** x, y, x, y… in a square of side 1; empty for a ride without positions. */
    var shape: FloatArray = FloatArray(0)
        set(v) { field = v; invalidate() }

    private val dp = resources.displayMetrics.density
    private val ground = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.surface_high) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.accent); style = Paint.Style.STROKE; strokeWidth = 2.5f * dp
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val end = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.text_primary) }
    private val path = Path()

    override fun onDraw(c: Canvas) {
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 12 * dp, 12 * dp, ground)
        if (shape.size < 4) return
        val pad = 10 * dp
        val side = width - 2 * pad
        path.rewind()
        for (i in shape.indices step 2) {
            val x = pad + shape[i] * side; val y = pad + shape[i + 1] * side
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        c.drawPath(path, line)
        c.drawCircle(pad + shape[shape.size - 2] * side, pad + shape[shape.size - 1] * side, 3.5f * dp, end)   // where it ended
    }

    companion object {
        private const val POINTS = 80
        private val cache = LruCache<String, FloatArray>(100)

        fun cached(id: String): FloatArray? = cache.get(id)

        /** Reads the ride, so not on the main thread. */
        fun load(ctx: Context, id: String): FloatArray =
            cache.get(id) ?: shapeOf(TripStore.get(ctx, id)?.points.orEmpty()).also { cache.put(id, it) }

        /** North up, centred, as big as fits, and with at most about [POINTS] points. */
        internal fun shapeOf(points: List<TrackPoint>): FloatArray {
            if (points.size < 2) return FloatArray(0)
            val step = max(1, points.size / POINTS)
            val some = points.filterIndexed { i, _ -> i % step == 0 || i == points.lastIndex }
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
