// SPDX-License-Identifier: AGPL-3.0-or-later
package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteNameTest {
    private var t = 1_000_000L
    private val name = RouteName { t }
    private fun toWork() { name.sent("Work", false); t += 11_000; name.active() }

    @Test fun `a place sent from here names the route once it guides`() {
        name.sent("Work", false)
        assertEquals("", name.shown())
        assertEquals("Work", name.starting())
        t += 11_000; name.active()
        assertEquals("Work", name.shown())
        assertEquals("", name.starting())
        assertFalse(name.old)
    }

    @Test fun `it comes back after a rest, as the last one chosen, also in a new process`() {
        toWork(); name.away(); t += 30 * 60_000; name.active()
        assertEquals("Work", name.shown())
        assertTrue(name.old)
        val (place, since, searched) = name.saved()
        val later = RouteName { t }.apply { restore(place, since, searched); active() }
        assertEquals("Work", later.shown())
        assertTrue(later.old)
    }

    @Test fun `chosen before connecting`() {
        toWork(); name.stopped(); t += 60_000
        name.sentAlone("Home"); t += 4 * 60_000; name.away(); name.active()
        assertEquals("Home", name.shown())
        assertTrue(name.old)
    }

    @Test fun `not on the next day`() {
        toWork(); name.away(); t += 24 * 3_600_000L; name.active()
        assertEquals("", name.shown())
    }

    @Test fun `a route chosen in Google Maps has no name`() {
        toWork(); name.stopped()
        assertEquals("", name.shown())
        t += 7_000; name.active()
        assertEquals("", name.shown())
    }

    @Test fun `the same route goes on after a blink`() {
        toWork(); t += 20_000; name.stopped(); t += 350; name.active()
        assertEquals("Work", name.shown())
    }

    @Test fun `sent but not started, then another one much later`() {
        name.sent("Work", false); t += 40_000; name.active()
        assertEquals("", name.shown())
    }

    @Test fun `a search names the route by what was typed`() {
        name.sent("Work", false); name.search("7-11", false)
        assertEquals("", name.starting())
        t += 60_000; name.active()
        assertEquals("7-11", name.shown())
        assertTrue(name.searched)
        toWork()
        assertFalse(name.searched)
    }

    @Test fun `a search keeps the old name until the old route ends`() {
        toWork(); name.search("7-11", true); t += 5_000; name.active()
        assertEquals("Work", name.shown())
        assertFalse(name.searched)
        t += 5_000; name.stopped(); t += 7_000; name.active()
        assertEquals("7-11", name.shown())
    }

    @Test fun `a search without a choice names nothing`() {
        name.search("7-11", false); name.forgetSearch(); t += 60_000; name.active()
        assertEquals("", name.shown())
    }

    @Test fun `no name while the old route goes on, or after cancelling`() {
        toWork(); name.sent("Home", true); name.active()
        assertEquals("", name.shown())
        toWork(); name.forget()
        assertEquals("", name.shown())
    }
}
