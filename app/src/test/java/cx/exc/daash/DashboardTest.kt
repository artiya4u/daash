package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DashboardTest {
    private val files by lazy { File("src/main/assets/${DashDesign.FOLDER}/${DashDesign.DEFAULT}.rsdash").inputStream().use { DashDesign.unzip(it) } }

    @Test fun bundledDesignIsValidAndComplete() {
        val pack = DashPack.parse(String(files.getValue(DashPack.MANIFEST)))
        assertEquals("terminal", pack.id)
        assertTrue(pack.day != null)
        assertEquals(emptySet<String>(), pack.images - files.keys)
    }

    @Test fun averageNeedsSomeMovement() {
        assertNull(Dashboard.averageKmh(10.0, 1_000))
        assertEquals(60.0, Dashboard.averageKmh(1_000.0, 60_000)!!, 0.001)
    }

    @Test fun standstillJitterIsZero() {
        assertEquals(0.0, Dashboard.cleanSpeed(1.4), 0.0)
        assertEquals(42.0, Dashboard.cleanSpeed(42.0), 0.0)
    }

    private fun design(id: String): DashPack.Pack {
        val f = listOf("src/main/assets", "app/src/main/assets").map { java.io.File(it, "dashpacks/$id.rsdash") }.first { it.exists() }
        return DashPack.parse(String(f.inputStream().use { DashDesign.unzip(it) }.getValue(DashPack.MANIFEST), Charsets.UTF_8))
    }

    @Test fun redrawsOnlyWhenSomethingVisibleChanges() {
        fun sig(id: String, d: Dashboard.Data) = DashPackRenderer.signature(design(id).layers(false), d, 180, 9_000)
        for (id in listOf("terminal", "speed", "route", "tour", "classic", "photo")) {
            assertNotEquals(id, sig(id, Dashboard.Data(speedKmh = 50.0)), sig(id, Dashboard.Data(speedKmh = 51.0)))
            assertNotEquals(id, sig(id, Dashboard.Data(speedKmh = 0.0)), sig(id, Dashboard.Data()))
            assertNotEquals(id, sig(id, Dashboard.Data(clockMs = 0)), sig(id, Dashboard.Data(clockMs = 60_000)))
            // What no design shows doesn't redraw it.
            assertEquals(id, sig(id, Dashboard.Data(headingDeg = 10.0, gpsM = 4, altitudeM = 300.0)), sig(id, Dashboard.Data(headingDeg = 90.0, gpsM = 9, altitudeM = 310.0)))
        }
        assertNotEquals(sig("terminal", Dashboard.Data(rpm = 5200.0)), sig("terminal", Dashboard.Data(rpm = 5300.0)))
        assertEquals("Tour has no revs", sig("tour", Dashboard.Data(rpm = 5200.0)), sig("tour", Dashboard.Data(rpm = 6000.0)))
        assertNotEquals(sig("route", Dashboard.Data(nextTurn = 1, nextTurnM = 300, road = "A")), sig("route", Dashboard.Data(nextTurn = 1, nextTurnM = 300, road = "B")))
        // Terminal has the next turn on its top line, and the phone's battery beside the tyres.
        assertNotEquals(sig("terminal", Dashboard.Data()), sig("terminal", Dashboard.Data(nextTurn = 1, nextTurnM = 300)))
        assertNotEquals(sig("terminal", Dashboard.Data(nextTurn = 1, nextTurnM = 300, road = "A")), sig("terminal", Dashboard.Data(nextTurn = 1, nextTurnM = 300, road = "B")))
        assertNotEquals(sig("terminal", Dashboard.Data(phoneBatteryPct = 76)), sig("terminal", Dashboard.Data(phoneBatteryPct = 75)))
        assertNotEquals(sig("terminal", Dashboard.Data(phoneBatteryPct = 12)), sig("terminal", Dashboard.Data(phoneBatteryPct = 12, phoneLow = true)))
        // The bike's warning alone changes a tyre's colour.
        assertNotEquals(sig("terminal", Dashboard.Data(tpmsFrontPsi = 30.0)), sig("terminal", Dashboard.Data(tpmsFrontPsi = 30.0, tpmsFrontWarn = true)))
    }

    @Test fun everyDesignShowsTheGearOfABikeThatHasThem() {
        for (id in listOf("terminal", "speed", "route", "tour", "classic", "photo")) for (day in listOf(false, true)) for (turn in listOf(null, 1)) {
            fun sig(gear: Int?) = DashPackRenderer.signature(design(id).layers(day), Dashboard.Data(gear = gear, nextTurn = turn, nextTurnM = turn?.let { 300 }), 180, 9_000)
            assertEquals("$id: none, N, 1 and 2 all differ", 4, listOf(null, 0, 1, 2).map { sig(it) }.toSet().size)
        }
        assertEquals("N", DashPack.format("gear", 0.0, 0, 1.0, ""))
        assertEquals("3", DashPack.format("gear_nav", 3.0, 0, 1.0, ""))
        assertEquals("", DashPack.format("gear", null, 0, 1.0, ""))
        assertNull("only with a route", DashPackRenderer.value(Dashboard.Data(gear = 3), "gear_nav"))
    }

    @Test fun revsAndSpeedChangeColourCloseToTheBikesLimit() {
        fun v(d: Dashboard.Data, bind: String) = DashPackRenderer.value(d, bind, 180, 9_000)   // a 368G's gauges
        fun rpm(n: Double) = Dashboard.Data(rpm = n).let { listOf(v(it, "rpm_high"), v(it, "rpm_top")) }
        fun speed(n: Double) = Dashboard.Data(speedKmh = n).let { listOf(v(it, "speed_high"), v(it, "speed_top")) }
        assertEquals(listOf(null, null), rpm(7_490.0)); assertEquals(listOf(7_500.0, null), rpm(7_500.0))
        assertEquals(listOf(8_240.0, null), rpm(8_240.0)); assertEquals(listOf(null, 8_250.0), rpm(8_250.0))
        assertEquals(listOf(null, null), speed(149.0)); assertEquals(listOf(150.0, null), speed(150.0)); assertEquals(listOf(null, 165.0), speed(165.0))
        assertEquals(listOf(null, null, null, null), listOf("rpm_high", "rpm_top", "speed_high", "speed_top").map { v(Dashboard.Data(), it) })
    }

    @Test fun aHotEngineIsOrangeAndThenRed() {
        fun of(c: Double?, warn: Boolean = false) = Dashboard.Data(coolant = c, coolantWarn = warn).let { listOf(DashPackRenderer.value(it, "coolant_high"), DashPackRenderer.value(it, "coolant_top")) }
        assertEquals(listOf(null, null), of(98.0)); assertEquals(listOf(105.0, null), of(105.0)); assertEquals(listOf(null, 110.0), of(110.0))
        assertEquals("the bike says so", listOf(null, 102.0), of(102.0, warn = true))
        assertEquals("over a cold engine it can't be that", listOf(null, null), of(38.0, warn = true))
        assertEquals(listOf(null, null), of(null, warn = true))
    }

    @Test fun comesBackOnceWhenGuidanceStarts() {
        var now = 1_000L
        val aside = Dashboard.Aside { now }
        assertEquals("nobody asked for a route", false, aside.back())
        aside.step(); now += 10_000
        assertTrue(aside.waiting); assertTrue(aside.back()); assertEquals("once", false, aside.back())
        aside.step(); aside.cancel()
        assertEquals("the rider chose something meanwhile", false, aside.back())
        aside.step(); now += 61_000
        assertEquals("too late: Android Auto stays", false, aside.back())
    }

    @Test fun revsHoldStillWhileIdling() {
        var shown: Double? = null
        val seen = listOf(1670.0, 1680.0, 1660.0, 1690.0, 1655.0, 1676.0).map { shown = Dashboard.steadyRpm(shown, it); shown }.toSet()
        assertEquals(1, seen.size)
        assertEquals(1800.0, Dashboard.steadyRpm(shown, 1810.0)!!, 0.0)
        assertEquals(0.0, Dashboard.steadyRpm(1650.0, 0.0)!!, 0.0)
        assertNull(Dashboard.steadyRpm(1650.0, null))
    }

    @Test fun sunsetIsRightWithinMinutes() {
        fun near(expected: Int, got: Int?) = assertTrue("$got", got != null && kotlin.math.abs(got - expected) <= 4)
        near(17 * 60 + 54, Dashboard.sunMinutes(18.79, 98.98, 359, 7 * 60))    // Chiang Mai, 25 December
        near(21 * 60 + 21, Dashboard.sunMinutes(51.5, -0.13, 172, 60))         // London, 21 June
        assertNull(Dashboard.sunMinutes(70.0, 25.0, 172, 180))                 // North Cape, 21 June: it doesn't set
    }

    @Test fun timesShowAsHoursAndMinutes() {
        assertEquals("01:23", DashPack.format("ride_min", 83.0, 0, 1.0, "--"))
        assertEquals("--", DashPack.format("sunset", null, 0, 1.0, "--"))
        assertEquals("45", DashPack.format("rain_min", 45.0, 0, 1.0, "--"))
    }

    @Test fun fillsTheScreenWhenTheShapeIsClose() {
        val zontes368 = DashFit(1280, 528, 334f)
        assertEquals(0f, zontes368.dx, 0.5f); assertEquals(0f, zontes368.dy, 0.5f)
        assertEquals(1f, zontes368.kx / zontes368.ky, 0.03f)
        val zontes125 = DashFit(800, 416, 416f)      // its own strip covers the bottom: nothing changes there
        assertEquals(1f, zontes125.kx, 0.001f); assertEquals(1f, zontes125.ky, 0.001f)
        for ((w, h) in listOf(800 to 480, 800 to 400, 800 to 384, 1024 to 425, 720 to 712, 800 to 951)) {
            val f = DashFit(w, h, 334f)
            assertTrue("$w×$h", f.dx >= -0.01f && f.dy >= -0.01f && minOf(f.dx, f.dy) < 0.5f)
            assertTrue("$w×$h", maxOf(f.kx / f.ky, f.ky / f.kx) <= DashFit.STRETCH + 0.001f)
        }
    }

    @Test fun terminalReadingsEndAboveItsDecoration() =
        assertEquals(334f, DashPack.parse(String(files.getValue(DashPack.MANIFEST))).content, 0f)

    @Test fun everyDesignIsValidAndComplete() {
        val all = File("src/main/assets/${DashDesign.FOLDER}").listFiles()!!.filter { it.extension == "rsdash" }
        assertEquals(setOf("terminal", "speed", "route", "tour", "classic", "photo"), all.map { it.nameWithoutExtension }.toSet())
        for (f in all) {
            val z = f.inputStream().use { DashDesign.unzip(it) }
            val pack = DashPack.parse(String(z.getValue(DashPack.MANIFEST)))
            assertEquals(f.nameWithoutExtension, pack.id)
            assertEquals(f.name, emptySet<String>(), pack.images - z.keys)
            assertEquals(f.name, 334f, pack.content, 0f)
        }
    }

    @Test fun turnsHaveTheUnitAndTheArrowTheyNeed() {
        fun v(d: Dashboard.Data, bind: String) = DashPackRenderer.value(d, bind)
        val near = Dashboard.Data(nextTurn = NextTurn.Kind.RIGHT.ordinal, nextTurnM = 347)
        assertEquals(340.0, v(near, "turn_m")!!, 0.0); assertEquals(null, v(near, "turn_km")); assertEquals(2.0, v(near, "turn_near")!!, 0.0)
        val far = Dashboard.Data(nextTurn = NextTurn.Kind.RIGHT.ordinal, nextTurnM = 12_400)
        assertEquals(null, v(far, "turn_m")); assertEquals(12.4, v(far, "turn_km")!!, 0.0); assertEquals(null, v(far, "turn_near")); assertEquals(2.0, v(far, "turn")!!, 0.0)
        // Eight pictures, one per kind: the nth is the one on top.
        for (k in NextTurn.Kind.entries.drop(1)) assertEquals(k.ordinal, DashPack.litCount(DashPack.fraction(k.ordinal.toDouble(), 0.0, 8.0), 8))
        assertEquals(9, NextTurn.Kind.entries.size)
    }

    @Test fun daylightRunsOutAtSunset() {
        val rise = Dashboard.sunMinutes(18.79, 98.98, 359, 7 * 60, rise = true)!!   // Chiang Mai, 25 December
        assertTrue("$rise", kotlin.math.abs(rise - (6 * 60 + 52)) <= 3)
        assertEquals(328, Dashboard.daylight(rise, 1082, 754)); assertEquals(0, Dashboard.daylight(rise, 1082, 1082))
        for (dark in listOf(1083, 1439, 0, 60, rise - 1)) assertNull("$dark", Dashboard.daylight(rise, 1082, dark))
    }

    /** Read from the font files themselves (cmap format 4 and hmtx): a figure must not move as its digits change. */
    @Test fun dashFontsHaveFixedWidthDigits() {
        for (name in listOf("share_tech_mono", "barlow_condensed_bold")) {
            val b = java.nio.ByteBuffer.wrap(File("src/main/res/font/$name.ttf").readBytes())
            fun u16(at: Int) = b.getShort(at).toInt() and 0xFFFF
            val table = (0 until u16(4)).associate { i -> String(b.array(), 12 + i * 16, 4) to b.getInt(12 + i * 16 + 8) }
            val cmap = table.getValue("cmap")
            val sub = (0 until u16(cmap + 2)).map { cmap + b.getInt(cmap + 4 + it * 8 + 4) }.first { u16(it) == 4 }
            val segs = u16(sub + 6) / 2
            fun glyph(c: Int): Int {
                val s = (0 until segs).first { u16(sub + 14 + it * 2) >= c }
                val start = u16(sub + 16 + segs * 2 + s * 2); val delta = u16(sub + 16 + segs * 4 + s * 2)
                val at = sub + 16 + segs * 6 + s * 2; val range = u16(at)
                return if (range == 0) (c + delta) and 0xFFFF else (u16(at + range + (c - start) * 2) + delta) and 0xFFFF
            }
            val metrics = u16(table.getValue("hhea") + 34)
            val widths = ('0'..'9').map { u16(table.getValue("hmtx") + minOf(glyph(it.code), metrics - 1) * 4) }.toSet()
            assertEquals("$name: $widths", 1, widths.size)
        }
    }

    @Test fun colourOnlyWhenSomethingNeedsDoing() {
        fun v(d: Dashboard.Data, bind: String) = DashPackRenderer.value(d, bind)
        val fine = Dashboard.Data(volt = 12.9, phoneBatteryPct = 76, rideMin = 72, daylightMin = 328)
        for (b in listOf("volt_red", "volt_yellow", "phone_low", "bike_low", "alert", "break_due", "daylight_low", "turn_soon", "speed_nav", "clock_nav")) assertEquals(b, null, v(fine, b))
        assertEquals(12.9, v(fine, "volt_green")!!, 0.0)
        val bad = Dashboard.Data(volt = 11.4, phoneBatteryPct = 9, phoneLow = true, rideMin = 104, daylightMin = 38, nextTurn = 1, nextTurnM = 420, speedKmh = 50.0)
        assertEquals(2.0, v(bad, "alert")!!, 0.0); assertEquals(9.0, v(bad, "phone_low")!!, 0.0); assertEquals(104.0, v(bad, "break_due")!!, 0.0)
        assertEquals(38.0, v(bad, "daylight_low")!!, 0.0); assertEquals(420.0, v(bad, "turn_soon")!!, 0.0); assertEquals(50.0, v(bad, "speed_nav")!!, 0.0)
        // Every voltage has exactly one colour.
        // The time in digits, only while a rev counter has the clock's place.
        assertEquals(null, v(Dashboard.Data(clockMs = 0), "clock_revs"))
        assertEquals(v(Dashboard.Data(clockMs = 0), "clock"), v(Dashboard.Data(clockMs = 0, rpm = 0.0), "clock_revs"))
        // Fuel economy the other way round: 6.2 L/100 km is 16.1 km/L.
        assertEquals(16.13, v(Dashboard.Data(econL100 = 6.2), "econ_kml")!!, 0.01)
        assertEquals(null, v(Dashboard.Data(econL100 = 0.0), "econ_kml"))
        assertEquals(null, v(Dashboard.Data(), "econ_kml"))
        // Riding, it is the instant one, or nothing: never the average in its place.
        assertEquals(19.6, v(Dashboard.Data(econL100 = 6.2, econNowL100 = 5.1, bikeRiding = true), "econ_kml")!!, 0.01)
        assertEquals(16.13, v(Dashboard.Data(econL100 = 6.2, econNowL100 = 5.1), "econ_kml")!!, 0.01)
        assertEquals(null, v(Dashboard.Data(econL100 = 6.2, bikeRiding = true), "econ_kml"))
        assertEquals(99.9, v(Dashboard.Data(econNowL100 = 0.1, bikeRiding = true), "econ_kml")!!, 0.0)
        // A tyre the bike warns about, each on its own, whatever the pressure.
        val warned = Dashboard.Data(tpmsFrontPsi = 20.0, tpmsRearPsi = 36.0, tpmsRearWarn = true)
        assertEquals(null, v(warned, "tpms_front_low"))
        assertEquals(36.0, v(warned, "tpms_rear_low")!!, 0.0)
        assertEquals(null, v(Dashboard.Data(), "tpms_front_low"))
        assertEquals("no pressure to colour", null, v(Dashboard.Data(tpmsRearWarn = true), "tpms_rear_low"))
        for (i in 90..160) assertEquals("${i / 10.0} V", 1, listOf("volt_red", "volt_yellow", "volt_green").count { v(Dashboard.Data(volt = i / 10.0), it) != null })
    }

    @Test fun aDayIsAllItsRides() {
        val day = Dashboard.Sums(40_000.0, 3_600_000, 30f) + Dashboard.Sums(20_000.0, 1_800_000, 36f) + Dashboard.Sums()
        assertEquals(60_000.0, day.meters, 0.0); assertEquals(40.0, Dashboard.averageKmh(day.meters, day.movingMs)!!, 0.01); assertEquals(36f, day.maxMs)
    }
}
