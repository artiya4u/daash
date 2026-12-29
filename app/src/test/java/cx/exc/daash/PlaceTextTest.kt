// SPDX-License-Identifier: AGPL-3.0-or-later
package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceTextTest {
    @Test fun `a location code is not for the rider`() {
        assertTrue(PlaceText.hasCode("74JC+P7W, Chiang Khruea"))
        assertEquals("Chiang Khruea", PlaceText.withoutCode("74JC+P7W, Chiang Khruea"))
        assertEquals("เชียงเครือ", PlaceText.withoutCode("74JC+P7W เชียงเครือ"))
        assertEquals("", PlaceText.withoutCode("7P5774JC+P7W"))
    }

    @Test fun `other addresses stay as they are`() {
        for (s in listOf("12/3 Nittayo Rd, Mueang", "Café 5+5 Shop", "7-Eleven", "C++ Meetup")) {
            assertFalse(s, PlaceText.hasCode(s))
            assertEquals(s, PlaceText.withoutCode(s))
        }
    }

    @Test fun `the name is the first text that is neither the code nor the area`() {
        assertEquals("7-Eleven", PlaceText.name(listOf("", "74JC+P7W, Chiang Khruea", "Chiang Khruea", "7-Eleven"), "74JC+P7W, Chiang Khruea"))
        assertEquals("", PlaceText.name(listOf("", "74JC+P7W"), "74JC+P7W, Chiang Khruea"))
    }
}
