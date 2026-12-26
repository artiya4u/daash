// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot

/**
 * A saved ride as directions in Google Maps: a link, so it needs no key and costs nothing. Google finds the way between
 * the stops by itself, so these are the points that hold the ride to its shape. From where the rider is, by way of its start.
 */
internal object RideAgain {
    /** As many stops as a Google Maps link takes, besides the end. */
    const val STOPS = 9
    /** Nearer to the way than this, another stop adds nothing. */
    private const val CLOSE_M = 60.0
    /** This near its start, there is no need to go there first. */
    private const val THERE_M = 200.0

    /** Null for a ride without positions. [here] is where the rider is, if known. */
    fun link(points: List<TrackPoint>, here: Pair<Double, Double>? = null): String? {
        if (points.size < 2) return null
        val there = here != null && meters(here.first, here.second, points.first().lat, points.first().lon) < THERE_M
        fun TrackPoint.text() = String.format(Locale.US, "%.6f,%.6f", lat, lon)
        val stops = stops(points, if (there) STOPS else STOPS - 1).map { points[it].text() }
        val by = if (there) stops else listOf(points.first().text()) + stops
        return "https://www.google.com/maps/dir/?api=1&destination=${points.last().text()}" +
            (if (by.isEmpty()) "" else "&waypoints=" + by.joinToString("%7C")) + "&travelmode=driving"
    }

    /** Up to [most] of [points] between the first and the last, in order: each time the one farthest from the way so far. */
    fun stops(points: List<TrackPoint>, most: Int): List<Int> {
        val shrink = cos(Math.toRadians(points.first().lat))
        val x = DoubleArray(points.size) { points[it].lon * shrink * DEGREE_M }
        val y = DoubleArray(points.size) { points[it].lat * DEGREE_M }
        val chosen = sortedSetOf(0, points.lastIndex)
        while (chosen.size < most + 2) {
            var far = CLOSE_M; var at = -1
            chosen.zipWithNext { a, b ->
                val dx = x[b] - x[a]; val dy = y[b] - y[a]; val length2 = dx * dx + dy * dy
                for (i in a + 1 until b) {
                    val t = if (length2 == 0.0) 0.0 else (((x[i] - x[a]) * dx + (y[i] - y[a]) * dy) / length2).coerceIn(0.0, 1.0)
                    val d = hypot(x[i] - x[a] - t * dx, y[i] - y[a] - t * dy)
                    if (d > far) { far = d; at = i }
                }
            }
            if (at < 0) break
            chosen += at
        }
        return chosen.filter { it != 0 && it != points.lastIndex }
    }

    private const val DEGREE_M = 111_320.0
    private fun meters(lat1: Double, lon1: Double, lat2: Double, lon2: Double) =
        hypot((lat2 - lat1) * DEGREE_M, (lon2 - lon1) * DEGREE_M * cos(Math.toRadians(lat1)))
}
