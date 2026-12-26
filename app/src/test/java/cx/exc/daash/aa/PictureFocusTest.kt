package cx.exc.daash.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureFocusTest {
    private var now = 100_000L
    private val sent = ArrayList<Boolean>()
    private val focus = PictureFocus({ now }) { sent += it }

    @Test fun takesItAwayOnceAndGivesItBackOnce() {
        assertFalse(focus.resume())
        focus.pause(); focus.pause()
        assertTrue(focus.paused)
        assertTrue(focus.resume()); assertFalse(focus.resume())
        assertEquals(listOf(false, true), sent)
    }

    @Test fun anAnswerIsNotTheRiderLeaving() {
        assertTrue("never paused", focus.isExit())
        focus.pause(); now += 500
        assertFalse(focus.isExit())
        now += 10_000
        assertTrue("much later it is", focus.isExit())
    }

    @Test fun androidAutoMayTakeItBackItself() {
        focus.pause(); focus.granted()
        assertFalse(focus.paused)
        assertFalse(focus.resume())
        assertEquals(listOf(false), sent)
    }

    @Test fun silenceIsOnlyALostConnectionWhenThereShouldBeAPicture() {
        var paused = false; var pings = 0
        val s = Silence({ paused }) { pings++ }
        assertEquals(15_000, s.timeoutMs())
        assertTrue("as always", s.lost())
        // The ride of 26 December: paused while a read of 15 s was already waiting.
        assertEquals(15_000, s.timeoutMs()); paused = true
        assertFalse(s.lost()); assertEquals(1, pings)
        for (i in 1..100) { s.heard(); assertEquals(5_000, s.timeoutMs()); assertFalse("answered $i", s.lost()) }
        s.heard(); paused = false
        assertFalse("drawing again, but this read began while paused", s.lost())
    }

    @Test fun noAnswersMeansLost() {
        val s = Silence({ true }) {}
        repeat(4) { s.timeoutMs(); assertFalse(s.lost()) }
        assertTrue(s.lost())
    }

    @Test fun knowsWhenItEndedTheSession() {
        assertFalse(focus.endedSession())
        focus.pause(); now += 5_000
        assertTrue(focus.endedSession())
        now += 120_000
        assertFalse(focus.endedSession())
    }
}
