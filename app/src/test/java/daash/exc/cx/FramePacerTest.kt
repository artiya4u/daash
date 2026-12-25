package daash.exc.cx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FramePacerTest {
    /** Frames drawn per second out of a minute of 30 fps, each up to [jitter] ms off. */
    private fun drawn(pacer: FramePacer, jitter: Int, from: Int = 0): Double {
        val r = Random(1)
        return (0 until 1800).count { i -> pacer.take(from + i * 1000L / 30 + if (jitter == 0) 0 else r.nextInt(-jitter, jitter + 1)) } / 60.0
    }

    @Test fun everyModeGetsItsRate() {
        for (jitter in listOf(0, 4, 10)) for (fps in listOf(30, 24, 20, 15, 12, 10, 5))
            assertEquals("$fps fps, ±$jitter ms", fps.toDouble(), drawn(FramePacer(fps), jitter), 0.5)
    }

    @Test fun carriesOnAfterAPauseWithoutABurst() {
        val p = FramePacer(10)
        assertTrue(p.take(0)); assertTrue(p.take(60_000)); assertEquals(false, p.take(60_033)); assertTrue(p.take(60_100))
    }

    @Test fun changesRateLive() {
        val p = FramePacer(30); drawn(p, 0)
        p.setRate(5); assertEquals(5.0, drawn(p, 4, from = 60_000), 0.5)
    }
}
