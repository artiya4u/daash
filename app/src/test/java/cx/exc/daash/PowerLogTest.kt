package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PowerLogTest {
    @Test fun averagesEveryFiveMinutes() {
        val a = PowerLog.Average()
        for (t in 0 until 300 step 5) assertNull(a.add(t * 1000L, if (t % 10 == 0) 2000.0 else 3000.0, "x"))
        assertEquals("2500 mW on average over 5 min: x", a.add(300_000, 9000.0, "x"))
    }

    @Test fun aChangeStartsAnother() {
        val a = PowerLog.Average()
        for (t in 0..120 step 5) a.add(t * 1000L, 2000.0, "dashboard")
        assertEquals("2000 mW on average over 2 min: dashboard", a.add(125_000, 5000.0, "map"))
        assertNull("too short to mean anything", a.add(130_000, 2000.0, "dashboard"))
    }

    @Test fun theLastStretchCountsToo() {
        val a = PowerLog.Average()
        for (t in 0..180 step 5) a.add(t * 1000L, 2000.0, "x")
        assertEquals("2000 mW on average over 3 min: x", a.add(183_000, null, ""))
    }

    @Test fun nothingWhileCharging() {
        val a = PowerLog.Average()
        for (t in 0..600 step 5) assertNull(a.add(t * 1000L, null, "x"))
    }

    @Test fun readsEveryPhonesUnits() {
        assertEquals(2000.0, PowerLog.milliwatts(-500_000, 4000)!!, 0.1)
        assertEquals(2000.0, PowerLog.milliwatts(500, 4000)!!, 0.1)
        assertNull(PowerLog.milliwatts(Long.MIN_VALUE, 4000)); assertNull(PowerLog.milliwatts(0, 4000)); assertNull(PowerLog.milliwatts(null, 4000))
    }
}
