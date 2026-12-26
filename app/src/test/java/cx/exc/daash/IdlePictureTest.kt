package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IdlePictureTest {
    @Test fun onlyTheBikeItWasTriedOnAndOnlyIfItWaits() {
        assertEquals(3_000L, BikeProfileHolder.idlePictureFor("21334", 9))
        assertNull(BikeProfileHolder.idlePictureFor("21334", 5))
        assertNull("doesn't say", BikeProfileHolder.idlePictureFor("21334", 0))
        assertNull("same kind of screen, another maker", BikeProfileHolder.idlePictureFor("66660742", 9))
        assertNull(BikeProfileHolder.idlePictureFor("21340", 9))
    }

    @Test fun silenceMeansNoDash() {
        var now = 1_000L
        val w = VideoPipeline.Watch { now }
        assertTrue("one is expected at first", w.on)
        repeat(20) { now += 1_500; assertEquals("asks and asks", false, w.ask()) }
        now += 4_900; assertTrue("a slow answer", w.on)
        now += 200; assertEquals("gone", false, w.on)
        now += 60_000; assertEquals("back: it needs a whole picture", true, w.ask())
        assertTrue(w.on); assertEquals(false, w.ask())
    }

    @Test fun theEncoderOnlyBacksTheCompositorUp() {
        assertEquals("others as always", 900_000L, VideoPipeline.idleRepeatUs(null))
        val ms = VideoPipeline.idleRepeatUs(3_000L) / 1_000
        assertTrue("$ms: after the compositor's 3 to 3.5 s, well before the dash's 9", ms in 3_600..4_500)
    }
}
