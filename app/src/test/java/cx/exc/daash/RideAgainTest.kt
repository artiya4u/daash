package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class RideAgainTest {
    private fun ride(vararg p: Pair<Double, Double>) = p.map { TrackPoint(it.first, it.second, 0, 10f) }
    /** [n] points on the way from one corner to the next. */
    private fun along(vararg corners: Pair<Double, Double>, n: Int = 50) = ride(*(corners.toList().zipWithNext().flatMap { (a, b) ->
        (0 until n).map { a.first + (b.first - a.first) * it / n to a.second + (b.second - a.second) * it / n }
    } + corners.last()).toTypedArray())

    @Test fun aStraightRoadNeedsNoStops() = assertEquals(emptyList<Int>(), RideAgain.stops(along(13.7 to 100.5, 13.8 to 100.5), 9))

    @Test fun theCornersAreTheStops() {
        val r = along(13.70 to 100.50, 13.75 to 100.50, 13.75 to 100.56, 13.80 to 100.56)
        assertEquals(listOf(50, 100), RideAgain.stops(r, 9))
    }

    /** Back where it began, there and back on one road, and with more bends than stops. */
    @Test fun loopsAndBends() {
        val loop = (0..200).map { val a = it * Math.PI / 100; TrackPoint(13.7 + sin(a) * .03, 100.5 + cos(a) * .03, 0, 10f) }
        val stops = RideAgain.stops(loop, 9)
        assertEquals(9, stops.size); assertEquals(stops.sorted(), stops)
        assertTrue("all the way round", stops.first() < 40 && stops.last() > 160)
        assertEquals("the far end", listOf(50), RideAgain.stops(along(13.7 to 100.5, 13.8 to 100.5, 13.7 to 100.5), 9))
    }

    @Test fun theLink() {
        val r = along(13.70 to 100.50, 13.75 to 100.50, 13.75 to 100.56)
        val end = "https://www.google.com/maps/dir/?api=1&destination=13.750000,100.560000"
        assertEquals("$end&waypoints=13.700000,100.500000%7C13.750000,100.500000&travelmode=driving", RideAgain.link(r))
        assertEquals("already at its start", "$end&waypoints=13.750000,100.500000&travelmode=driving", RideAgain.link(r, 13.7005 to 100.5))
        assertNull(RideAgain.link(emptyList())); assertNull(RideAgain.link(r.take(1)))
        val wild = (0..400).map { TrackPoint(13.7 + it * .001, 100.5 + sin(it / 5.0) * .02, 0, 10f) }
        for (here in listOf(null, 13.7 to 100.5)) assertEquals(9, RideAgain.link(wild, here)!!.substringAfter("waypoints=").substringBefore('&').split("%7C").size)
    }
}
