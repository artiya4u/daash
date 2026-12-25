package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteViewTest {
    private fun p(lat: Double, lon: Double) = TrackPoint(lat, lon, 0, 0f)

    @Test fun fitsAndPointsNorth() {
        val s = RouteView.shapeOf(listOf(p(0.0, 0.0), p(2.0, 1.0)))   // north-east: twice as far north as east
        assertEquals(0.25f, s[0], 0.01f); assertEquals(1f, s[1], 0.01f); assertEquals(0.75f, s[2], 0.01f); assertEquals(0f, s[3], 0.01f)
    }

    @Test fun shortAndKeepsTheEnd() {
        val s = RouteView.shapeOf((0..10_000).map { p(it / 1e4, 0.0) })
        assertTrue("${s.size}", s.size <= 170); assertEquals(0f, s.last(), 1e-6f); assertTrue(s.all { it in 0f..1f })
    }

    @Test fun nothingToDraw() {
        assertEquals(0, RouteView.shapeOf(emptyList()).size); assertEquals(0, RouteView.shapeOf(listOf(p(1.0, 1.0), p(1.0, 1.0))).size)
    }

    @Test fun time() {
        assertEquals(0 to 5, Trip.hoursAndMinutes(5 * 60_000L)); assertEquals(1 to 5, Trip.hoursAndMinutes(65 * 60_000L)); assertEquals(0 to 0, Trip.hoursAndMinutes(20_000))
    }
}
