// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

/**
 * The rainbow a ride is drawn in: blue is slow and red is fast, for this ride. It goes from [low] to [high] km/h, which
 * leave out the slowest and fastest twentieth, so one stop or one sprint doesn't use up all the colours.
 */
internal class SpeedScale(points: List<TrackPoint>) {
    val low: Int
    val high: Int
    /** Of each point, 0 (slow) to 1 (fast). */
    val fractions: FloatArray

    init {
        // GPS speed trembles: the average of the points around says more.
        val kmh = FloatArray(points.size) { i ->
            var sum = 0f; var n = 0
            for (k in maxOf(0, i - AROUND)..minOf(points.lastIndex, i + AROUND)) { sum += points[k].speedMs * 3.6f; n++ }
            sum / n
        }
        val sorted = kmh.sortedArray()
        fun at(part: Float) = if (sorted.isEmpty()) 0f else sorted[((sorted.size - 1) * part).toInt()]
        val from = at(0.05f)
        val to = at(0.95f)
        // A ride at one steady speed isn't a rainbow.
        val spare = maxOf(0f, LEAST_KMH - (to - from)) / 2
        low = maxOf(0f, from - spare).toInt()
        high = maxOf(to + spare, low + LEAST_KMH).toInt()
        fractions = FloatArray(kmh.size) { ((kmh[it] - low) / (high - low)).coerceIn(0f, 1f) }
    }

    fun color(point: Int): Int = colorOf(fractions[point])

    companion object {
        private const val AROUND = 2
        private const val LEAST_KMH = 20f

        val RAINBOW = intArrayOf(0xFF3B6BFF.toInt(), 0xFF22C7E8.toInt(), 0xFF22C55E.toInt(), 0xFFFACC15.toInt(), 0xFFFB8C2C.toInt(), 0xFFEF4444.toInt())

        fun colorOf(f: Float): Int {
            val x = f.coerceIn(0f, 1f) * (RAINBOW.size - 1)
            val i = x.toInt().coerceAtMost(RAINBOW.size - 2)
            val part = x - i
            fun mix(shift: Int): Int {
                val a = RAINBOW[i] shr shift and 0xFF; val b = RAINBOW[i + 1] shr shift and 0xFF
                return Math.round(a + (b - a) * part) shl shift
            }
            return 0xFF shl 24 or mix(16) or mix(8) or mix(0)
        }
    }
}
