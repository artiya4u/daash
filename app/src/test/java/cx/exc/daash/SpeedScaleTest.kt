package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedScaleTest {
    private fun ride(vararg kmh: Float) = SpeedScale(kmh.map { TrackPoint(0.0, 0.0, 0, it / 3.6f) })

    @Test fun fromBlueToRed() {
        assertEquals(SpeedScale.RAINBOW.first(), SpeedScale.colorOf(0f)); assertEquals(SpeedScale.RAINBOW.last(), SpeedScale.colorOf(1f))
        assertEquals(SpeedScale.RAINBOW[2], SpeedScale.colorOf(0.4f))
    }

    @Test fun oneSprintDoesNotUseUpTheColours() {
        val s = ride(*FloatArray(1000) { if (it in 500..504) 160f else 20f + it % 500 / 10f })
        assertTrue("${s.low}–${s.high}", s.low in 18..26 && s.high in 62..70)
        assertEquals(1f, s.fractions[502], 0f)
    }

    @Test fun steadyIsNotARainbow() {
        val s = ride(*FloatArray(100) { 80f + it % 2 })
        assertTrue("${s.low}–${s.high}", s.high - s.low in 19..21)
        assertTrue(s.fractions.max() - s.fractions.min() < 0.1f)
    }

    @Test fun nothing() { assertEquals(0, ride().fractions.size); assertEquals(0, ride(0f, 0f).low); assertTrue(ride(0f, 0f).fractions.all { it == 0f }) }
}
