package cx.exc.daash

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread

class BikeClusterTest {
    // Frames read from a real 368G (tyre sensor IDs zeroed, checksum redone): ignition on, then idling.
    private val engineOff = hex(
        "55ae0021006889bfaa550000631f0200000514be040000000000450601007b840d1500100c07ea0c1914092f00000100" +
            "3a0014003e0000000123012200c600cb00000000000000004c4c000000001c0a08ff07902c66020000208000ffff0128" +
            "00440800fe0bf4ffff00000c010204000000",
    )
    private val idling = hex(
        "55ae002100688903aa550000631f0200000514be0400068600004506010081040d1500100c07ea0c19140c3a00000100" +
            "3a0014003e0000000123002200c600cb00000000000000004c4c000000001c0408ff07902c66020000208000ffff0128" +
            "00440000fe0c26ffff00000c010204000000",
    )

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** [idling] with some bytes changed, and the checksum made right again. */
    private fun frame(vararg set: Pair<Int, Int>): ByteArray {
        val b = idling.copyOf()
        for ((o, v) in set) b[o] = v.toByte()
        b[7] = (8 until b[5] + 8).sumOf { b[it].toInt() and 0xFF }.toByte()
        return b
    }

    @Test fun readsARealFrame() {
        val s = BikeCluster.parse(idling)!!
        assertEquals(1670.0, s.rpm!!, 0.0)
        assertTrue(s.engineOn!!)
        assertEquals(38.0, s.coolantC!!, 0.01)
        assertEquals(13.1, s.volts!!, 0.01)
        assertEquals(33299.0, s.odoKm!!, 0.0)
        assertEquals(6.9, s.tripKm!!, 0.001)
        assertEquals(6, s.fuelBars)
        assertEquals(6.2, s.econL100!!, 0.001)
        assertEquals(28.7, s.tpmsFrontPsi!!, 0.05)
        assertEquals(29.4, s.tpmsRearPsi!!, 0.05)
        assertEquals(26.0, s.tpmsFrontTempC!!, 0.0)
        assertEquals(26.0, s.tpmsRearTempC!!, 0.0)
    }

    @Test fun engineOff() {
        val s = BikeCluster.parse(engineOff)!!
        assertEquals(0.0, s.rpm!!, 0.0)
        assertFalse(s.engineOn!!)
        assertEquals(12.5, s.volts!!, 0.01)
    }

    @Test fun averageEconomyIsNotMixedWithTheInstantOne() {
        val s = BikeCluster.parse(frame(0x35 to 0, 0x36 to 51))!!
        assertEquals(6.2, s.econL100!!, 0.001)
        assertEquals(5.1, s.econNowL100!!, 0.001)
        assertEquals(0, BikeCluster.parse(idling)!!.speedKmh)
        assertEquals(87, BikeCluster.parse(frame(0x10 to 87))!!.speedKmh)
        assertNull("standing still", BikeCluster.parse(idling)!!.econNowL100)
    }

    @Test fun theBikesOwnTyreWarnings() {
        fun of(b: Int) = BikeCluster.parse(frame(0x4E to b))!!.let { it.tpmsFrontWarn to it.tpmsRearWarn }
        assertEquals("both were soft, and the bike said so", true to true, BikeCluster.parse(idling)!!.let { it.tpmsFrontWarn to it.tpmsRearWarn })
        assertEquals(false to false, of(0))
        for (bit in listOf(0, 3, 5)) assertEquals("bit $bit", true to false, of(1 shl bit))
        for (bit in listOf(1, 4, 6)) assertEquals("bit $bit", false to true, of(1 shl bit))
        assertEquals("the general lamp names no tyre", false to false, of(1 shl 2))
    }

    @Test fun theBikesOwnLights() {
        assertEquals("before the engine runs", setOf("ABS", "check engine"), BikeCluster.parse(engineOff)!!.lights)
        assertEquals("until it rides off", setOf("ABS"), BikeCluster.parse(idling)!!.lights)
        assertEquals(emptySet<String>(), BikeCluster.parse(frame(0x1F to 0))!!.lights)
        assertEquals(setOf(BikeCluster.COOLANT_HOT), BikeCluster.parse(frame(0x1F to 0, 0x59 to 0x28))!!.lights)
        assertEquals("indicators and high beam are no warnings", emptySet<String>(), BikeCluster.parse(frame(0x1F to 0x38))!!.lights)
    }

    @Test fun whichBikesHaveReadings() {
        val m = BikePicker.Model::valueOf
        for (k in listOf("Z368G", "Z368K", "Z368E")) assertTrue(k, BikeCluster.hasReadings(m(k), "My scooter", null))
        assertTrue("by name", BikeCluster.hasReadings(m("OTHER"), "Zontes 368D", null))
        assertTrue("renamed, no model picked", BikeCluster.hasReadings(m("OTHER"), "My scooter", "21334"))
        assertTrue("raw SSID hex MAC with 3 digits", BikeCluster.hasReadings(m("OTHER"), "ZT_a0b12345c6d7", "21334"))
        assertFalse("raw SSID hex MAC containing 368 on another bike", BikeCluster.hasReadings(m("OTHER"), "ZT_a1b368cdef01", "21340"))
        assertTrue(BikeCluster.hasReadings(null, null, " 21334 "))
        for (n in listOf("Zontes 703F", "Zontes 703T", "Zontes 703RR", "my 703 f", "703rr")) assertTrue(n, BikeCluster.hasReadings(m("OTHER"), n, "21334"))
        for (k in listOf("Z703F", "Z703T", "Z703RR")) assertTrue(k, BikeCluster.hasReadings(m(k), m(k).label, null))
        for (n in listOf("Zontes T350X", "Zontes 350E")) assertFalse(n, BikeCluster.hasReadings(m("OTHER"), n, "21334"))
        assertFalse(BikeCluster.hasReadings(m("Z125X"), "My scooter", "21334"))
        assertFalse(BikeCluster.hasReadings(m("OTHER"), "My scooter", "21340"))
        assertFalse(BikeCluster.hasReadings(null, null, null))
    }

    @Test fun theGearOnlyFromABikeThatHasThem() {
        fun gear(raw: Int) = BikeCluster.parse(frame(0x15 to raw))!!.gear
        assertNull("the 368G has none", BikeCluster.parse(idling)!!.gear)
        assertEquals("neutral", 0, gear(1))
        assertEquals((1..6).toList(), (2..7).map { gear(it) })
        for (raw in listOf(0, 8, 0xFE, 0xFF)) assertNull("$raw", gear(raw))
    }

    @Test fun aBikeWithGearsOnlyRestsWithItsEngineOff() {
        val rest = BikeCluster.Rest()
        val neutral = BikeCluster.parse(frame(0x15 to 1))!!
        assertFalse(rest.of(neutral, 1_000)); assertFalse(rest.of(neutral, 20_000))
        val off = BikeCluster.parse(frame(0x15 to 1, 0x16 to 0, 0x17 to 0))!!
        assertFalse(rest.of(off, 21_000)); assertTrue(rest.of(off, 31_000))
    }

    @Test fun heatedGripsDontStopTheEngine() {
        assertTrue(BikeCluster.parse(frame(0x62 to 2))!!.engineOn!!)
    }

    @Test fun missingReadingsStayEmpty() {
        val s = BikeCluster.parse(frame(0x1B to 0xFF, 0x33 to 0xFF, 0x34 to 0xFE, 0x3B to 0x20, 0x65 to 0xFF, 0x66 to 0xFF))!!
        assertNull(s.fuelBars)
        assertNull(s.econL100)
        assertNull(s.coolantC)
        // No front sensor: neither its pressure nor its temperature. The rear one still reads.
        assertNull(s.tpmsFrontPsi)
        assertNull(s.tpmsFrontTempC)
        assertNotNull(s.tpmsRearPsi)
    }

    @Test fun rejectsAnythingButAWholeTelemetryFrame() {
        assertNull("half-written", BikeCluster.parse(idling.copyOf().also { it[0x16] = 0x20 }))
        assertNull("the QR/keyless frame", BikeCluster.parse(frame(0x0B to 0x44)))
        assertNull("zeros", BikeCluster.parse(ByteArray(BikeCluster.FRAME_LEN)))
        assertNull("short", BikeCluster.parse(ByteArray(20)))
    }

    @Test fun restsOnlyAfterStandingStillForAWhile() {
        val rest = BikeCluster.Rest()
        val idle = BikeCluster.parse(idling)!!
        assertFalse(rest.of(idle, 1_000)); assertFalse(rest.of(idle, 9_000))
        assertTrue(rest.of(idle, 11_000))
        assertFalse("revving", rest.of(BikeCluster.parse(frame(0x16 to 0x13, 0x17 to 0x88))!!, 12_000))
        assertFalse("again from the start", rest.of(idle, 13_000))
        assertTrue(rest.of(idle, 23_000))
        assertFalse("moving", rest.of(BikeCluster.parse(frame(0x10 to 3))!!, 24_000))
    }

    @Test fun logsHowFastReadingsCome() {
        val r = BikeCluster.Rate(since = 0)
        var line: String? = null
        for (i in 1..100) line = r.count(if (i % 2 == 0) idling else engineOff, ok = i % 10 != 0, nowMs = i * 100L)
        // The frames on both sides of a dropped one are the same here, so those nine bring nothing new.
        assertEquals("9.0 readings a second (8.1 with something new), 10 dropped", line)
        assertNull(r.count(idling, true, 11_000))
    }

    /** A dash's telnet: login, then a shell that echoes each command back before running it. */
    private fun withDash(
        mem: ByteArray?,
        perLoop: Int = 5,
        exe: ByteArray? = null,
        mapsText: String? = null,
        memPages: ((Long, Long, Int) -> ByteArray?)? = null,
        test: (BikeCluster.Session) -> Unit,
    ) {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                try {
                    server.accept().use { s ->
                        val out = s.getOutputStream()
                        fun say(t: String) { out.write(t.toByteArray()); out.flush() }
                        fun gzipB64(b: ByteArray): String {
                            val gz = ByteArrayOutputStream()
                            GZIPOutputStream(gz).use { it.write(b) }
                            return Base64.getMimeEncoder().encodeToString(gz.toByteArray())
                        }
                        out.write(byteArrayOf(-1, -3, 1, -1, -5, 1))          // IAC DO ECHO, IAC WILL ECHO
                        say("\r\nkunos login: ")
                        val inp = s.getInputStream()
                        fun line(): String? {
                            val sb = StringBuilder()
                            while (true) {
                                when (val c = inp.read()) {
                                    -1 -> return null
                                    0xFF -> { inp.read(); inp.read() }
                                    '\n'.code -> return sb.toString().trim()
                                    else -> sb.append(c.toChar())
                                }
                            }
                        }
                        if (line() != "root") { say("Password: "); return@use }
                        say("root\r\n# ")
                        var memDumpCall = 0
                        while (true) {
                            val cmd = line() ?: break
                            say("$cmd\r\n")
                            Thread.sleep(50)                                   // the echo arrives well before the output
                            if (cmd.contains("while ")) {
                                say("__DAASH_B__\r\n")
                                if (mem != null) repeat(perLoop) {
                                    val spot = BikeCluster.Spot(BikeCluster.FRAME_VA)
                                    val block = ByteArray(spot.block)
                                    mem.copyInto(block, spot.at)
                                    say(Base64.getMimeEncoder().encodeToString(block) + "\r\n@\r\n")
                                }
                                say("-@\r\n")
                            } else if (cmd.contains("dd if=/proc/")) {
                                val m = Regex("dd if=(\\S+) bs=(\\d+) skip=(\\d+) count=(\\d+)").find(cmd)
                                say("__DAASH_B__\r\n")
                                if (m != null) {
                                    val path = m.groupValues[1]
                                    val bs = m.groupValues[2].toLong()
                                    val skip = m.groupValues[3].toLong()
                                    val count = m.groupValues[4].toLong()
                                    val bytes = when {
                                        path.endsWith("/exe") && exe != null -> {
                                            val from = (skip * bs).toInt().coerceAtMost(exe.size)
                                            val to = ((skip + count) * bs).toInt().coerceAtMost(exe.size)
                                            if (from < to) exe.copyOfRange(from, to) else ByteArray(0)
                                        }
                                        path.endsWith("/mem") && memPages != null -> memPages(skip, count, memDumpCall++) ?: ByteArray(0)
                                        else -> ByteArray(0)
                                    }
                                    say(gzipB64(bytes) + "\r\n@\r\n")
                                } else say("@\r\n")
                            } else for (part in cmd.split("; ")) when {
                                part.startsWith("echo ") -> say(part.removePrefix("echo ").replace("\"", "") + "\r\n")
                                part == "pidof Launcher" -> say("412\r\n")
                                part.startsWith("head -n 12 /proc/") -> say((mapsText ?: "") + "\r\n")
                            }
                            say("# ")
                        }
                    }
                } catch (_: java.io.IOException) {
                }
            }
            Socket(server.inetAddress, server.localPort).use { sock ->
                sock.soTimeout = 2000
                test(BikeCluster.Session(sock))
            }
        }
    }

    @Test fun readsFramesOverTelnet() = withDash(idling) { s ->
        assertTrue(s.login())
        s.pid = s.pid()!!
        assertEquals("412", s.pid)
        // More than one loop of the dash: it is started again when it ends.
        repeat(12) { assertArrayEquals(idling, s.nextFrame()) }
    }

    @Test fun oneBlockHoldsTheWholeFrameWhereverItIs() {
        assertEquals("as read on the bike since December", 133 to 8, BikeCluster.Spot(BikeCluster.FRAME_VA).let { it.block to it.at })
        for (va in 0x07eac100L..0x07eaf100L) BikeCluster.Spot(va).let {
            assertEquals(va, it.skip * it.block + it.at); assertTrue(it.at + BikeCluster.FRAME_LEN <= it.block)
        }
    }

    @Test fun looksOnlyThroughLaunchersOwnVariables() {
        val maps = """
            00400000-07e7d000 r-xp 00000000 b3:06 1021 /usr/bin/Launcher
            07e8d000-07e8f000 rw-p 07a7d000 b3:06 1021 /usr/bin/Launcher
            07e8f000-07eca000 rw-p 00000000 00:00 0
            2a1b0000-2c9d1000 rw-p 00000000 00:00 0 [heap]
            7f8a000000-7f8a021000 rw-p 00000000 00:00 0
            7f9b1c0000-7f9b1c2000 rw-p 00012000 b3:06 88 /usr/lib/libz.so.1"""
        assertEquals(listOf(0x07e8d000L until 0x07e8f000L, 0x07e8f000L until 0x07eca000L), BikeCluster.Search.regions(maps))
        assertTrue(BikeCluster.Search.regions("head: /proc/412/maps: No such file").isEmpty())
    }

    @Test fun findsTheFrameThatIsAliveNotAnOldCopy() {
        fun mem(vararg at: Pair<Int, ByteArray>) = ByteArray(20_000).also { m -> at.forEach { (o, f) -> f.copyInto(m, o) } }
        val old = 500 to engineOff
        assertEquals(12_345, BikeCluster.Search.live(mem(old, 12_345 to idling), mem(old, 12_345 to frame(0x17 to 1))))
        assertNull("nothing changes", BikeCluster.Search.live(mem(old), mem(old)))
        assertNull("half-written", BikeCluster.Search.live(mem(), mem(9 to idling.copyOf().also { it[0x16] = 0x20 })))
        assertEquals("at the very end", 20_000 - 114, BikeCluster.Search.live(mem(), mem(20_000 - 114 to idling)))
    }

    @Test fun closingEndsAReadThatIsWaiting() = withDash(idling, perLoop = 1) { s ->
        assertTrue(s.login())
        // Nothing asked, so nothing comes: the read waits, for 2 s here and 6 in the app.
        val waiting = thread { try { s.waitForTest() } catch (_: java.io.IOException) {} }
        Thread.sleep(200)
        val t = System.currentTimeMillis()
        s.close(); waiting.join(1_500)
        assertFalse(waiting.isAlive)
        assertTrue("${System.currentTimeMillis() - t} ms", System.currentTimeMillis() - t < 1_000)
    }

    @Test fun noFrameWhenLauncherIsGone() = withDash(null) { s ->
        assertTrue(s.login())
        s.pid = s.pid()!!
        assertNull(s.nextFrame())
    }

    /** Minimal ELF64 non-PIE binary exporting [symbol] at [va] via `.dynsym`. */
    private fun minimalElf64(symbol: String, va: Long): ByteArray {
        val img = ByteArray(6 * 4096)
        val bb = ByteBuffer.wrap(img).order(ByteOrder.LITTLE_ENDIAN)
        img[0] = 0x7F; img[1] = 'E'.code.toByte(); img[2] = 'L'.code.toByte(); img[3] = 'F'.code.toByte()
        img[4] = 2; img[5] = 1; img[6] = 1
        bb.putShort(16, 2) // ET_EXEC
        bb.putLong(40, 0x3000) // e_shoff
        bb.putShort(58, 64); bb.putShort(60, 3) // e_shentsize, e_shnum
        // .dynstr at 0x1000
        val nameBytes = symbol.toByteArray(Charsets.ISO_8859_1)
        nameBytes.copyInto(img, 0x1001)
        // .dynsym at 0x2000 (entry 1)
        bb.putInt(0x2018, 1); img[0x2018 + 4] = 0x11; bb.putShort(0x2018 + 6, 1)
        bb.putLong(0x2018 + 8, va); bb.putLong(0x2018 + 16, 264)
        // Section 1: .dynstr, Section 2: .dynsym
        bb.putInt(0x3040 + 4, 3); bb.putLong(0x3040 + 24, 0x1000); bb.putLong(0x3040 + 32, (nameBytes.size + 2).toLong())
        bb.putInt(0x3080 + 4, 11); bb.putLong(0x3080 + 24, 0x2000); bb.putLong(0x3080 + 32, 48); bb.putInt(0x3080 + 40, 1); bb.putLong(0x3080 + 56, 24)
        return img
    }

    @Test fun findsMovedAddressFromLauncherElfOverTelnetEvenWhenSilent() {
        val movedVa = 0x08123450L
        val exe = minimalElf64(BikeCluster.FRAME_SYMBOL, movedVa)
        withDash(mem = null, exe = exe) { s ->
            assertTrue(s.login())
            s.pid = s.pid()!!
            val found = s.locate(currentVa = BikeCluster.FRAME_VA)
            assertEquals(BikeCluster.LocateResult.Found(movedVa, "${BikeCluster.FRAME_SYMBOL} via dynsym"), found)
        }
    }

    @Test fun skipsMemoryScanWhenElfConfirmsKnownAddress() {
        val exe = minimalElf64(BikeCluster.FRAME_SYMBOL, BikeCluster.FRAME_VA)
        val maps = "07e8f000-07e93000 rw-p 00000000 00:00 0 /usr/bin/Launcher"
        var memScanned = false
        withDash(
            mem = null,
            exe = exe,
            mapsText = maps,
            memPages = { _, _, _ -> memScanned = true; ByteArray(0) },
        ) { s ->
            assertTrue(s.login())
            s.pid = s.pid()!!
            val result = s.locate(currentVa = BikeCluster.FRAME_VA)
            assertEquals(BikeCluster.LocateResult.Unchanged(BikeCluster.FRAME_VA, "${BikeCluster.FRAME_SYMBOL} via dynsym"), result)
            assertFalse("must not scan memory when ELF already confirmed the known VA", memScanned)
        }
    }

    @Test fun fallsBackToMemoryScanWhenSymbolMissingFromElf() {
        val exe = minimalElf64("Other_unrelated_symbol", 0x07ea0000L)
        val maps = "07e8f000-07e93000 rw-p 00000000 00:00 0 /usr/bin/Launcher"
        val realOffset = 500
        withDash(
            mem = null,
            exe = exe,
            mapsText = maps,
            memPages = { _, count, call ->
                ByteArray((count * BikeCluster.Search.PAGE).toInt()).also { buf ->
                    val f = if (call == 0) idling else frame(0x17 to 1)
                    f.copyInto(buf, realOffset)
                }
            },
        ) { s ->
            assertTrue(s.login())
            s.pid = s.pid()!!
            val found = s.locate(currentVa = BikeCluster.FRAME_VA)
            assertEquals(BikeCluster.LocateResult.Found(0x07e8f000L + realOffset, "memory scan"), found)
        }
    }

    @Test fun searchesQuicklyBeforeFirstLinkCachesVaPerBikeAndThrottlesPerBike() {
        assertEquals(BikeCluster.INITIAL_BAD_FRAMES, BikeCluster.badFrameLimit(linked = false))
        assertEquals(BikeCluster.MAX_BAD_FRAMES, BikeCluster.badFrameLimit(linked = true))
        assertTrue(BikeCluster.badFrameLimit(linked = false) < BikeCluster.badFrameLimit(linked = true))

        val k368 = BikeCluster.vaKey("qr-zontes-368g")
        val k703 = BikeCluster.vaKey("qr-zontes-703f")
        assertTrue(k368.startsWith("frame_va_"))
        assertTrue(k703.startsWith("frame_va_"))
        assertFalse(k368 == k703)
        assertEquals("frame_va", BikeCluster.vaKey(null))
        assertEquals("frame_va", BikeCluster.vaKey(""))

        BikeCluster.resetSearchCooldownForTest()
        assertTrue(BikeCluster.canSearchNow(k368, 1_000L))
        assertFalse("throttled within 10 min for same bike", BikeCluster.canSearchNow(k368, 1_000L + 60_000L))
        assertTrue("independent cooldown for another bike", BikeCluster.canSearchNow(k703, 1_000L + 60_000L))
        assertTrue("allowed again after 10 min", BikeCluster.canSearchNow(k368, 1_000L + BikeCluster.SEARCH_EVERY_MS + 1L))
    }

    /**
     * Against a real Linux with a telnet login and something called Launcher: `DAASH_DASH=host:port ./gradlew …`, with
     * `DAASH_MOVED=yes` if its frame isn't where the bike has it. Skipped without.
     */
    @Test fun againstARealShell() {
        val (host, port) = System.getenv("DAASH_DASH")?.split(":").also { org.junit.Assume.assumeTrue(it != null) }!!
        val moved = System.getenv("DAASH_MOVED") == "yes"
        fun open(test: (BikeCluster.Session) -> Unit) = Socket(host, port.toInt()).use { sock ->
            sock.soTimeout = 6000
            val s = BikeCluster.Session(sock)
            assertTrue("login", s.login()); s.pid = s.pid()!!
            test(s)
        }
        var spot = BikeCluster.Spot(BikeCluster.FRAME_VA)
        if (moved) open { s ->
            val t = System.currentTimeMillis(); val found = s.find()
            println("found 0x${found?.toString(16)} in ${System.currentTimeMillis() - t} ms")
            assertNotNull(found); assertTrue(found != BikeCluster.FRAME_VA); spot = BikeCluster.Spot(found!!)
        }
        if (moved) open { s -> repeat(10) { assertNull("nothing at the old place", s.nextFrame()?.let { BikeCluster.parse(it) }) } }
        open { s ->
            s.spot = spot
            for (pace in listOf(BikeCluster.Pace.REVS, BikeCluster.Pace.RESTING, BikeCluster.Pace.REVS, BikeCluster.Pace.SLOW, BikeCluster.Pace.RESTING)) {
                // Another pace, the same connection: how long until it is taken up, and how fast it is then.
                s.pace = pace
                val asked = System.currentTimeMillis(); val at = ArrayList<Long>(); var ok = 0; val revs = HashSet<Double>()
                while (System.currentTimeMillis() - asked < 22_000) {
                    val f = s.nextFrame(); assertNotNull("the shell went away", f)
                    at += System.currentTimeMillis(); BikeCluster.parse(f!!)?.let { ok++; revs += it.rpm!! }
                }
                val gaps = at.zipWithNext { a, b -> b - a }; val late = gaps.takeLast(gaps.size / 3)
                println("$pace: ${at.size} in 22 s, $ok good, ${revs.size} different revs, settled at ${late.average().toInt()} ms, longest gap ${gaps.max()} ms")
                assertTrue("$pace $late", late.average() in pace.pauseUs / 1000.0..pace.pauseUs / 1000.0 + 120)
                assertTrue("mostly good: $ok of ${at.size}", ok > at.size * 0.75); assertTrue(revs.size > ok / 2)
            }
        }
    }
}
