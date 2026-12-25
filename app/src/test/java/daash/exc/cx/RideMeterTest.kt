package daash.exc.cx

import org.junit.Assert.assertEquals
import org.junit.Test

class RideMeterTest {
    private fun RideMeter.ride(from: Long, seconds: Int, speed: Float): Long {
        for (i in 1..seconds) add(from + i * 1000L, 1000, speed, speed)
        return from + seconds * 1000L
    }

    @Test fun sumsTheRide() {
        val m = RideMeter()
        var t = m.ride(0, 600, 20f)
        assertEquals(12_000.0, m.meters, 1.0); assertEquals(600_000, m.movingMs); assertEquals(20f, m.maxMs)
        t = m.ride(t, 60, 0.2f)                       // a red light: nothing changes
        assertEquals(12_000.0, m.meters, 1.0); assertEquals(600_000, m.sinceBreakMs)
        t = m.ride(t, 60, 10f); assertEquals(660_000, m.sinceBreakMs)
        t = m.ride(t + 5 * 60_000, 60, 10f)           // back from a coffee: the day goes on, the break counts
        assertEquals(60_000, m.sinceBreakMs); assertEquals(720_000, m.movingMs); assertEquals(13_200.0, m.meters, 1.0)
    }

    @Test fun ignoresJumpsAndGaps() {
        val m = RideMeter(); m.ride(0, 10, 10f)
        m.add(11_000, 1000, 5_000f, 10f); m.add(60_000, 49_000, 900f, 10f)
        assertEquals(100.0, m.meters, 0.1); assertEquals(10f, m.maxMs)
    }
}
