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

    @Test fun knowsWhenItEndedTheSession() {
        assertFalse(focus.endedSession())
        focus.pause(); now += 5_000
        assertTrue(focus.endedSession())
        now += 60_000
        assertFalse(focus.endedSession())
    }
}
