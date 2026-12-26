package cx.exc.daash

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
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
    private fun withDash(mem: ByteArray?, perLoop: Int = 5, test: (BikeCluster.Session) -> Unit) {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                try {
                    server.accept().use { s ->
                        val out = s.getOutputStream()
                        fun say(t: String) { out.write(t.toByteArray()); out.flush() }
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
                        while (true) {
                            val cmd = line() ?: break
                            say("$cmd\r\n")
                            Thread.sleep(50)                                   // the echo arrives well before the output
                            if (cmd.contains("while ")) {
                                say("__DAASH_B__\r\n")
                                if (mem != null) repeat(perLoop) {
                                    val block = ByteArray(BikeCluster.BLOCK)
                                    mem.copyInto(block, BikeCluster.FRAME_AT)
                                    say(Base64.getMimeEncoder().encodeToString(block) + "\r\n@\r\n")
                                }
                                say("-@\r\n")
                            } else for (part in cmd.split("; ")) when {
                                part.startsWith("echo ") -> say(part.removePrefix("echo ").replace("\"", "") + "\r\n")
                                part == "pidof Launcher" -> say("412\r\n")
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
}
