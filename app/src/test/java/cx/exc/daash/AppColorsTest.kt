package cx.exc.daash

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** The app is read outdoors: its colours keep WCAG AA contrast. */
class AppColorsTest {
    private fun colours(folder: String) = Regex("""<color name="(\w+)">#([0-9A-F]{6})</color>""").findAll(File("src/main/res/$folder/colors.xml").readText())
        .associate { it.groupValues[1] to it.groupValues[2].toInt(16) }
    private var c = colours("values")

    @Test fun theNightHasThemAll() = org.junit.Assert.assertEquals(colours("values").keys - "frame", colours("values-night").keys)
    @Test fun readableByDay() {
        c = colours("values"); readable()
        // In the sun: more than the usual least.
        for (ground in listOf("bg", "surface", "surface_high")) for (t in listOf("text_secondary", "accent", "status_live", "status_busy", "status_error")) check(t, ground, 6.5)
    }
    @Test fun readableByNight() { c = colours("values-night"); readable() }

    private fun light(c: Int): Double {
        fun ch(shift: Int) = ((c shr shift and 0xFF) / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
    }

    private fun check(a: String, b: String, least: Double) {
        val x = light(c.getValue(a)); val y = light(c.getValue(b))
        val r = (max(x, y) + 0.05) / (min(x, y) + 0.05)
        assertTrue("$a on $b is %.2f, needs $least".format(r), r >= least)
    }

    private fun readable() {
        for (ground in listOf("bg", "surface", "surface_high", "accent_soft")) {
            check("text_primary", ground, 7.0); check("text_secondary", ground, 4.5); check("accent", ground, 4.5)
        }
        for (s in listOf("status_live", "status_busy", "status_error")) { check(s, "surface", 4.5); check(s, "surface_high", 4.5) }
        check("on_accent", "accent_fill", 4.5); check("on_accent_line", "accent", 4.5)
        check("status_live", "live_soft", 4.5)
        check("control_outline", "surface", 3.0); check("control_outline", "bg", 3.0); check("status_idle", "surface", 3.0)
    }
}
