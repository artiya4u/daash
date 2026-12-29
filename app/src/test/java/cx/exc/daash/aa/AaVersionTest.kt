// SPDX-License-Identifier: AGPL-3.0-or-later
package cx.exc.daash.aa

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AaVersionTest {
    @Test fun `asks for the newer one, and for the old one after a no`() {
        val v = AaVersion()
        assertEquals(7, v.minor)
        assertTrue(v.answered(7, 0))
        assertFalse(v.answered(7, 0xFFFF))
        assertEquals(2, v.minor)
        assertTrue(v.answered(2, 0xFFFF))      // nothing older to ask for
    }

    @Test fun `two connections in a row without a picture bring the old one back`() {
        val v = AaVersion()
        fun connection(works: Boolean) { val asked = v.begin(); if (works) v.works(); v.ended(asked) }
        connection(false)
        assertEquals(7, v.minor)
        connection(true)
        connection(false)
        assertEquals(7, v.minor)
        connection(false)
        assertEquals(2, v.minor)
        connection(true)
    }

    @Test fun `the messages`() {
        assertArrayEquals(byteArrayOf(0, 3, 0, 6, 0, 1, 0, 1, 0, 2), Messages.versionRequest(2))
        assertArrayEquals(byteArrayOf(0, 3, 0, 6, 0, 1, 0, 1, 0, 7), Messages.versionRequest(7))
        assertEquals(0, AaVersion.status(byteArrayOf(0, 3, 0, 8, 0, 2, 0, 1, 0, 7, 0, 0), 12))
        assertEquals(0xFFFF, AaVersion.status(byteArrayOf(0, 3, 0, 8, 0, 2, 0, 1, 0, 7, -1, -1), 12))
        assertEquals(0, AaVersion.status(ByteArray(10), 10))
    }
}
