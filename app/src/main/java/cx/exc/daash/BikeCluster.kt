// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket

/**
 * The Zontes 368G's own cluster readings — revs, coolant, battery, odometer, trip, fuel, fuel economy
 * and tyre pressures — read live from the dash head unit over Wi-Fi, the same Wi-Fi the app already
 * uses to project to the dash. The app has no engine adapter (OBD), so without this they stay empty
 * ([Dashboard.Data]).
 *
 * How it reads them (368G "kunos" head unit, a small Linux box; docs/RE-ZONTES-LAUNCHER.md):
 *  - The bike's controller sends the dash's own `Launcher` app a frame about ten times a
 *    second, and Launcher receives it into a fixed place in its memory. We open a telnet shell to the
 *    head unit (its gateway on the bike Wi-Fi), find the Launcher process, and read that frame out of
 *    `/proc/<pid>/mem`. The frame has a checksum, so one caught half-written, or a different firmware,
 *    is recognised and dropped. It is always metric and it arrives whatever the dash has on screen;
 *    Launcher's decoded copy follows its unit setting and is only updated when it draws.
 *
 * READ ONLY by design: the only shell commands it ever sends are `pidof` and a `dd … | base64` of
 * that frame. It writes nothing, changes nothing, and installs nothing on the dash. The address
 * belongs to one 368G firmware build, so this is gated to the 368 screen setup and simply backs off
 * (leaving the fields empty) on any other dash or when telnet isn't open.
 */
object BikeCluster {
    private const val PORT = 23
    private const val FRESH_MS = 6_000L
    private const val POLL_MS = 300L
    private const val RETRY_MS = 1_000L
    /** After repeated failures, slow right down instead of hammering the head unit. */
    private const val BACKOFF_MS = 15_000L
    /** This many bad frames in a row isn't bad timing: the frame isn't there. */
    private const val MAX_BAD_FRAMES = 20

    /** Launcher's `Update_pro_receive_buf`. */
    private const val FRAME_VA = 0x07eac1a8L
    /** Its longest telemetry frame; the frame gives its own length. */
    internal const val FRAME_LEN = 114
    /** Where the last field we read (coolant) ends. */
    private const val LAST_FIELD_END = 0x67

    private const val KPA_TO_PSI = 0.1450377

    private fun log(s: String) = LogBus.log("[CLUSTER] $s")

    data class Snapshot(
        val rpm: Double?, val coolantC: Double?, val volts: Double?,
        val odoKm: Double?, val tripKm: Double?, val fuelBars: Int?,
        val econL100: Double?, val tpmsFrontPsi: Double?, val tpmsRearPsi: Double?,
        val tpmsFrontTempC: Double?, val tpmsRearTempC: Double?, val engineOn: Boolean?,
        val atMs: Long = System.currentTimeMillis(),
    )

    @Volatile private var now: Snapshot? = null
    @Volatile private var thread: Thread? = null

    /** The latest readings for the dashboard, or null without a recent one. */
    fun fresh(): Snapshot? = now?.takeIf { System.currentTimeMillis() - it.atMs in 0..FRESH_MS }

    // ── pure parsing (unit-tested)

    /** The readings in one controller frame (big-endian). Null unless it is a whole telemetry frame with
     *  a good checksum, so the dash never shows garbage. */
    internal fun parse(b: ByteArray): Snapshot? {
        if (b.size < FRAME_LEN) return null
        fun u8(o: Int) = b[o].toInt() and 0xFF
        fun u16(o: Int) = (u8(o) shl 8) or u8(o + 1)
        fun u24(o: Int) = (u8(o) shl 16) or u16(o + 1)

        if (u8(0) != 0x55 || u8(1) != 0xAE || u8(2) != 0 || u8(3) != 0x21) return null
        val end = u8(5) + 8                                              // 112 on the 368G
        if (end !in LAST_FIELD_END..FRAME_LEN || u8(0x0B) > 0x43) return null   // 0x44 = the QR/keyless frame
        if (((8 until end).sumOf { u8(it) } and 0xFF) != u8(7)) return null

        val rpm = u16(0x16).takeIf { it <= 20_000 }?.toDouble()
        // Two bits of state per tyre: 1 and 2 are a working sensor, 0 is none and 3 still pairing.
        fun tyre(shift: Int, kpaAt: Int) =
            if ((u8(0x3B) shr shift) and 3 in 1..2) u16(kpaAt).takeIf { it in 1..600 }?.let { round1(it * KPA_TO_PSI) } else null
        fun tyreTemp(psi: Double?, at: Int) = if (psi == null) null else u8(at).takeIf { it != 0xFF }?.let { it - 50.0 }
        val front = tyre(0, 0x3C)
        val rear = tyre(4, 0x3E)
        return Snapshot(
            rpm = rpm,
            coolantC = u16(0x65).takeIf { it != 0 && it != 0xFFFF }?.let { round1(it / 10.0 - 273.0) },
            volts = u8(0x1E).takeIf { it != 0 && it != 0xFF }?.let { round1(it / 10.0 + 0.2) },
            odoKm = u24(0x11).takeIf { it != 0xFFFFFF }?.let { (it / 10).toDouble() },   // whole km, like the dash
            tripKm = u24(0x18).takeIf { it != 0xFFFFFF }?.let { it / 10.0 },
            fuelBars = u8(0x1B).takeIf { it <= 8 },
            econL100 = u16(0x33).takeIf { it != 0 && it < 0xFFFE }?.let { it / 10.0 },   // the average, not the instant one
            tpmsFrontPsi = front, tpmsRearPsi = rear,
            tpmsFrontTempC = tyreTemp(front, 0x48), tpmsRearTempC = tyreTemp(rear, 0x49),
            engineOn = rpm?.let { it > 0 },
        )
    }

    private fun round1(v: Double) = Math.round(v * 10) / 10.0

    // ── polling (while the dashboard is up on a 368 dash)

    /** Read from the head unit until [stopPolling]. Does nothing unless this is a 368 dash. */
    @Synchronized
    fun startPolling(ctx: Context) {
        if (thread != null || !is368(ctx)) return
        val app = ctx.applicationContext
        val t = Thread({ run(app) }, "bike-cluster").apply { isDaemon = true }
        thread = t
        t.start()
    }

    @Synchronized
    fun stopPolling() {
        thread?.interrupt()
        thread = null
        now = null
    }

    private fun running() = thread != null && !Thread.currentThread().isInterrupted

    private fun run(app: Context) {
        var fails = 0
        while (running()) {
            val session = connect(app)
            if (session == null) {
                if (running()) sleepQuiet(BACKOFF_MS)
                continue
            }
            var good = false
            try {
                var bad = 0
                while (running()) {
                    val frame = session.readFrame()
                    if (frame == null) { log("the dash stopped answering"); break }
                    val s = parse(frame)
                    if (s != null) {
                        if (!running()) break
                        if (!good) log("linked to the dash — reading its readings")
                        now = s
                        good = true
                        bad = 0
                    } else if (++bad >= MAX_BAD_FRAMES) {
                        log("no readings where this dash should have them — other firmware?")
                        break
                    }
                    sleepQuiet(POLL_MS)
                }
            } catch (e: Exception) {
                log("read stopped: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                session.close()
            }
            fails = if (good) 0 else fails + 1
            if (running()) sleepQuiet(if (fails >= 3) BACKOFF_MS else RETRY_MS)
        }
    }

    private fun sleepQuiet(ms: Long) { try { Thread.sleep(ms) } catch (e: InterruptedException) { Thread.currentThread().interrupt() } }

    internal fun is368(ctx: Context): Boolean = try {
        BikePicker.selected(ctx)?.dashKey == "368" || BikeMemory.lastBikeName(ctx)?.contains("368") == true
    } catch (_: Exception) { false }

    // ── the telnet session

    private fun connect(app: Context): Session? {
        // Pin only our own socket to the bike Wi-Fi via its socketFactory; never touch the process-wide
        // binding — Android Auto relies on 127.0.0.1, and rebinding the process would break its video.
        val net = BikeWifi.currentNetwork
        val host = resolveGateway(app, net) ?: run { log("no bike gateway yet"); return null }
        val sock = (net?.socketFactory?.createSocket() ?: Socket())
        try {
            sock.connect(InetSocketAddress(host, PORT), 4000)
            sock.soTimeout = 6000
            val s = Session(sock)
            if (!s.login()) { s.close(); log("telnet login didn't open a shell on ${host.hostAddress}"); return null }
            val pid = s.pid() ?: run { s.close(); log("no Launcher process on the dash"); return null }
            s.pid = pid
            return s
        } catch (e: Exception) {
            try { sock.close() } catch (_: IOException) {}
            log("couldn't reach the dash at ${host.hostAddress}:$PORT (${e.javaClass.simpleName})")
            return null
        }
    }

    /** The bike's gateway on its Wi-Fi: the default-route gateway, else the ".1" of our subnet
     *  (the Wi-Fi Direct group-owner convention). Mirrors [EasyConnProber]'s resolver. */
    private fun resolveGateway(app: Context, network: Network?): Inet4Address? {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val target = network ?: cm.activeNetwork ?: return null
        val lp = cm.getLinkProperties(target) ?: return null
        for (r in lp.routes) {
            if (r.isDefaultRoute) {
                val gw = r.gateway
                if (gw is Inet4Address && !gw.isAnyLocalAddress) return gw
            }
        }
        for (la in lp.linkAddresses) {
            val a = la.address
            if (a is Inet4Address && !a.isLoopbackAddress && !a.isLinkLocalAddress) {
                dotOne(a, la.prefixLength)?.let { return it }
            }
        }
        return lp.dnsServers.filterIsInstance<Inet4Address>().firstOrNull()
    }

    private fun dotOne(addr: Inet4Address, prefix: Int): Inet4Address? {
        if (prefix !in 1..31) return null
        return try {
            val b = addr.address
            val ip = ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or
                ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)
            val mask = -1 shl (32 - prefix)
            val gw = (ip and mask) or 1
            if (gw == ip) return null
            Inet4Address.getByAddress(byteArrayOf(
                ((gw ushr 24) and 0xFF).toByte(), ((gw ushr 16) and 0xFF).toByte(),
                ((gw ushr 8) and 0xFF).toByte(), (gw and 0xFF).toByte(),
            )) as? Inet4Address
        } catch (_: Exception) { null }
    }

    private const val PROMPT = '#'
    private const val BEGIN = "__DAASH_B__"
    private const val END = "__DAASH_E__"
    // How the markers are typed. The terminal echoes each command back, so a marker spelled out in it would
    // be found there, before any output; the shell drops the quotes, so only the output has it whole.
    private const val TYPE_BEGIN = "__DAASH_\"\"B__"
    private const val TYPE_END = "__DAASH_\"\"E__"

    /** A telnet shell on the head unit. Handles option negotiation, logs in as root (the 368G dash's
     *  shell is passwordless; if it ever asks for a password we give up rather than guess), then reads
     *  the frame each poll. */
    internal class Session(private val sock: Socket) {
        private val out: OutputStream = sock.getOutputStream()
        private val inp: InputStream = sock.getInputStream()
        var pid: String = ""

        fun login(): Boolean {
            // Land on a shell prompt. Some telnetd drop straight to a shell (no login prompt); others
            // show "login:", which we answer with the user. No password is ever sent: if the dash asks
            // for one, this isn't the open shell we read and we give up rather than guess.
            val first = expectAny(listOf("login:", "ogin:", PROMPT.toString()), 6000) ?: return false
            if (first == PROMPT.toString()) return true
            send("root\r\n")
            val got = expectAny(listOf(PROMPT.toString(), "assword:"), 6000)
            return got == PROMPT.toString()
        }

        fun pid(): String? = run("pidof Launcher")?.let { Regex("\\d+").find(it)?.value }

        /** The frame as it is in Launcher's memory now; null if the shell or Launcher went away. */
        fun readFrame(): ByteArray? {
            if (pid.isEmpty()) return null
            val page = FRAME_VA / 4096
            val at = FRAME_VA % 4096
            val b64 = run("dd if=/proc/$pid/mem bs=4096 skip=$page count=1 2>/dev/null | dd bs=1 skip=$at count=$FRAME_LEN 2>/dev/null | base64")
            if (b64.isNullOrBlank()) return null
            return try { java.util.Base64.getMimeDecoder().decode(b64) } catch (_: IllegalArgumentException) { null }
        }

        /** What [cmd] prints; null if the shell went away. */
        private fun run(cmd: String): String? {
            drain()
            send("echo $TYPE_BEGIN; $cmd; echo $TYPE_END\r\n")
            return readUntil(END, 8000)?.substringAfter(BEGIN, "")?.substringBefore(END)?.trim()
        }

        fun close() {
            try { send("exit\r\n") } catch (_: Exception) {}
            try { sock.close() } catch (_: IOException) {}
        }

        // ── low-level telnet I/O (strips IAC option negotiation, refusing every option)

        private val acc = StringBuilder()

        private fun send(s: String) { out.write(s.toByteArray(Charsets.US_ASCII)); out.flush() }

        /** Read whatever is available (handling IAC) into [acc]; false on end-of-stream. */
        private fun pump(): Boolean {
            val c = inp.read()
            if (c < 0) return false
            if (c == 0xFF) {                       // IAC
                val cmd = inp.read(); if (cmd < 0) return false
                when (cmd) {
                    251, 252 -> { val opt = inp.read(); if (opt < 0) return false; reply(254, opt) } // WILL/WONT → DONT
                    253, 254 -> { val opt = inp.read(); if (opt < 0) return false; reply(252, opt) } // DO/DONT → WONT
                    250 -> { while (true) { val x = inp.read(); if (x < 0) return false; if (x == 0xFF && inp.read() == 240) break } } // SB…SE
                }
            } else {
                acc.append(c.toChar())
                if (acc.length > 65_536) acc.delete(0, acc.length - 32_768)
            }
            return true
        }

        private fun reply(cmd: Int, opt: Int) { out.write(byteArrayOf(0xFF.toByte(), cmd.toByte(), opt.toByte())); out.flush() }

        private fun drain() { acc.setLength(0) }

        private fun expect(tokens: List<String>, timeoutMs: Long): Boolean = expectAny(tokens, timeoutMs) != null

        private fun expectAny(tokens: List<String>, timeoutMs: Long): String? {
            val until = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < until) {
                tokens.firstOrNull { acc.contains(it) }?.let { return it }
                try { if (!pump()) return null } catch (_: java.net.SocketTimeoutException) { }
            }
            return tokens.firstOrNull { acc.contains(it) }
        }

        private fun readUntil(token: String, timeoutMs: Long): String? {
            return if (expect(listOf(token), timeoutMs)) acc.toString() else null
        }
    }
}
