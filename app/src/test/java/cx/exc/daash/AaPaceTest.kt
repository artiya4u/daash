package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Test

class AaPaceTest {
    private fun cap(most: Int = 15, speed: Int? = 60, turn: Int? = null, boosted: Boolean = false, saving: Boolean = false) =
        AaPace.cap(most, speed, turn, boosted, saving)

    @Test fun followsTheRide() {
        assertEquals("at a red light", 4, cap(speed = 0))
        assertEquals("cruising", 10, cap())
        assertEquals("near a turn", 15, cap(turn = 250))
        assertEquals("a turn far away", 10, cap(turn = 2_000))
        assertEquals("touched while stopped", 15, cap(speed = 0, boosted = true))
        assertEquals("speed not known: as before", 15, cap(speed = null))
    }

    @Test fun neverMoreThanAllowed() {
        for (most in listOf(5, 10, 12, 15, 30)) for (speed in listOf(null, 0, 60)) for (turn in listOf(null, 100)) for (b in listOf(true, false)) for (s in listOf(true, false))
            assert(AaPace.cap(most, speed, turn, b, s) in 1..most)
        assertEquals("low phone battery", 10, cap(turn = 100, saving = true))
    }

    @Test fun smoothStaysSmoothWhileMoving() {
        assertEquals(30, cap(most = 30))
        assertEquals(4, cap(most = 30, speed = 0))
    }
}
