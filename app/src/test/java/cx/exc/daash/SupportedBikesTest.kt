package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SupportedBikesTest {
    private val all = SupportedBikes.parse(File("src/main/assets/${SupportedBikes.ASSET}").readText())
    private fun find(q: String) = all.filter { it.matches(q) }.map { "${it.brand} ${it.model}" }

    @Test fun listIsComplete() {
        assertTrue(all.size > 60)
        assertEquals("no model twice", all.size, all.map { it.brand + it.model }.toSet().size)
        // Every model the app can set up by name is in the list, and works.
        for (m in BikePicker.Model.entries.filter { it.dashKey != null }) assertEquals(m.label, SupportedBikes.State.WORKS, all.single { "${it.brand} ${it.model}" == m.label }.state)
    }

    @Test fun findsHoweverItIsWritten() {
        assertEquals(listOf("Zontes 368G"), find("368g"))
        assertEquals(listOf("Zontes 368G"), find(" ZONTES 368 G "))
        assertEquals(listOf("Zontes 368G", "Zontes 368K", "Zontes 368E"), find("zontes 368"))
        assertEquals(3, find("xcape").size); assertEquals(3, find("X-Cape").size); assertEquals(3, find("x cape").size)
        assertEquals(listOf("QJ Motor SRK 800 RR"), find("srk800"))
        assertEquals(listOf("CFMOTO 1000 MT-X"), find("1000mtx"))
        assertEquals(emptyList<String>(), find("vespa"))
        assertEquals(all.size, find("").size)
    }
}
