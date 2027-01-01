package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.io.File

class BikeScaleTest {
    private fun of(vararg names: String?) = BikeScale.of(*names)

    @Test fun eachModel() {
        for (m in listOf("125X", "125V", "125D", "125E", "125M", "150X", "150V")) assertEquals(m, BikeScale.ZONTES_125, of("Zontes $m"))
        for (m in listOf("350D", "350E", "368G", "368K", "368E", "368")) assertEquals(m, BikeScale.ZONTES_350_SCOOTER, of("Zontes $m"))
        assertEquals(BikeScale.ZONTES_350, of("Zontes T350X"))
        assertEquals(BikeScale.ZONTES_703F, of("Zontes 703F"))
        assertEquals(BikeScale.ZONTES_703T, of("Zontes 703T"))
        assertEquals(BikeScale.ZONTES_703RR, of("Zontes 703 RR"))
    }

    @Test fun howeverItIsWritten() {
        assertEquals(BikeScale.ZONTES_350_SCOOTER, of("my 368g"))
        assertEquals(BikeScale.ZONTES_125, of("ZT125-X"))
        assertEquals(BikeScale.ZONTES_703RR, of("ZT703-RR"))
        assertEquals(BikeScale.ZONTES_350, of("ZT350-T"))
    }

    @Test fun thePickedModelBeforeTheName() {
        assertEquals(BikeScale.ZONTES_350_SCOOTER, of("Zontes 368G", "Zontes 125X"))
        assertEquals(BikeScale.ZONTES_125, of("", "Betty", "Zontes 125X"))
    }

    @Test fun otherBikesKeepTheWideScale() {
        for (n in listOf(null, "", "Betty", "CFMOTO 450MT", "Voge 350", "KTM 125 Duke")) assertEquals(n, BikeScale.OTHER, of(n))
    }

    @Test fun whatTheRiderTypes() {
        assertEquals(200, BikeScale.typed(" 200 ", BikeScale.SPEEDS).getOrThrow())
        assertEquals("empty is automatic", null, BikeScale.typed("", BikeScale.SPEEDS).getOrThrow())
        for (bad in listOf("0", "20", "999", "abc", "-90")) assertEquals(bad, true, BikeScale.typed(bad, BikeScale.SPEEDS).isFailure)
        assertEquals(true, BikeScale.typed("900", BikeScale.REVS).isFailure)
        for (m in BikeScale.values()) assertEquals(m.name, true, m.speedMax in BikeScale.SPEEDS && m.rpmMax in BikeScale.REVS)
    }

    @Test fun everySupportedZontesHasOne() {
        val file = listOf("src/main/assets", "app/src/main/assets").map { File(it, SupportedBikes.ASSET) }.first { it.exists() }
        val zontes = SupportedBikes.parse(file.readText()).filter { it.brand == "Zontes" }
        assertNotEquals(0, zontes.size)
        for (b in zontes) assertNotEquals(b.model, BikeScale.OTHER, of("${b.brand} ${b.model}"))
    }

    @Test fun previewsShowAGearOnlyForTheModelsThatGiveIt() {
        for (n in listOf("Zontes 703F", "Zontes 703T", "Zontes 703RR")) assertEquals(n, true, BikeScale.of(n).givesGear)
        for (n in listOf("Zontes 368G", "Zontes T350X", "Zontes 125X", "CFMOTO 450MT")) assertEquals(n, false, BikeScale.of(n).givesGear)
        assertEquals(null, Dashboard.example().gear)
        assertEquals(3, Dashboard.example(gear = true).gear)
    }
}
