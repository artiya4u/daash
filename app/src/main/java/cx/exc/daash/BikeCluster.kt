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
 * The Zontes 368G's own cluster readings — revs, odometer, trip, fuel, fuel economy and tyre
 * pressures — read live from the dash head unit over Wi-Fi, the same Wi-Fi the app already uses to
 * project to the dash. These are the figures the dash itself shows; the app has no engine adapter
 * (OBD), so without this they stay empty ([Dashboard.Data]). Battery voltage still comes from the
 * keyless box ([PkeBattery]); this never touches it.
 *
 * How it reads them (368G "kunos" head unit, a small Linux box):
 *  - The dash's own `Launcher` app holds every live value in one block of its memory. We open a
 *    telnet shell to the head unit (its gateway on the bike Wi-Fi), find the Launcher process, and
 *    read that block out of `/proc/<pid>/mem`, then pull the numbers from known offsets.
 *
 * READ ONLY by design: the only shell commands it ever sends are `pidof` and a `dd … | base64` of
 * one memory block. It writes nothing, changes nothing, and installs nothing on the dash. The
 * offsets belong to one 368G firmware build, so this is gated to the 368 screen setup and simply
 * backs off (leaving the fields empty) on any other dash or when telnet isn't open.
 */
object BikeCluster {
    private const val PORT = 23
    private const val FRESH_MS = 6_000L
    private const val POLL_MS = 750L
    /** After repeated failures, slow right down instead of hammering the head unit. */
    private const val BACKOFF_MS = 15_000L

    // The Launcher struct block. A 16 KiB dump that starts at DUMP_PAGE; each field's index into it
    // is (its address − PAGE), which — for this build — lands on the right byte. Validated against
    // the dash's own display (battery to 0.1 V, trip, odo, TPMS, fuel economy all exact).
    private const val PAGE = 0x07ea8000L
    private const val DUMP_PAGE = 0x07ea9000L
    private const val DUMP_PAGES = 4
    private const val DUMP_LEN = DUMP_PAGES * 4096

    private fun off(va: Long) = (va - PAGE).toInt()
    private val O_ODO = off(0x07ea8cd4L)
    private val O_RPM = off(0x07ea8ce8L)
    private val O_TRIP = off(0x07ea8d00L)     // ×0.1 km
    private val O_FUEL = off(0x07ea8d0cL)     // out of 8
    private val O_TF = off(0x07ea8da4L)       // front tyre, kPa
    private val O_TR = off(0x07ea8da8L)       // rear tyre, kPa
    private val O_TFT = off(0x07ea8db4L)      // front tyre temp, °C + 50
    private val O_TRT = off(0x07ea8db8L)      // rear tyre temp, °C + 50
    private val O_EFLAG = off(0x07ea8dfcL)    // 0 = engine running
    private val O_CONS = off(0x07eab1dcL)     // fuel economy, ×0.1 L/100 km

    private const val KPA_TO_PSI = 0.1450377

    private fun log(s: String) = LogBus.log("[CLUSTER] $s")

    data class Snapshot(
        val rpm: Double?, val odoKm: Double?, val tripKm: Double?, val fuelBars: Int?,
        val econL100: Double?, val tpmsFrontPsi: Double?, val tpmsRearPsi: Double?,
        val tpmsFrontTempC: Double?, val tpmsRearTempC: Double?, val engineOn: Boolean?,
        val atMs: Long = System.currentTimeMillis(),
    )

    @Volatile private var now: Snapshot? = null
    @Volatile private var thread: Thread? = null

    /** The latest readings for the dashboard, or null without a recent one. */
    fun fresh(): Snapshot? = now?.takeIf { System.currentTimeMillis() - it.atMs in 0..FRESH_MS }

    // ── pure parsing (unit-tested)

    private fun i32(b: ByteArray, o: Int): Int? {
        if (o < 0 || o + 4 > b.size) return null
        return (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
    }

    /** Pull the readings out of a Launcher memory dump. Returns null if it doesn't look like the
     *  struct at all (wrong firmware / moved block), so the dash never shows garbage. */
    internal fun parse(b: ByteArray): Snapshot? {
        if (b.size < DUMP_LEN) return null
        val rpmRaw = i32(b, O_RPM)
        val odoRaw = i32(b, O_ODO)
        val tripRaw = i32(b, O_TRIP)
        val fuelRaw = i32(b, O_FUEL)
        val consRaw = i32(b, O_CONS)
        val tfRaw = i32(b, O_TF); val trRaw = i32(b, O_TR)
        val tftRaw = i32(b, O_TFT); val trtRaw = i32(b, O_TRT)
        val eflag = i32(b, O_EFLAG)

        val rpm = rpmRaw?.takeIf { it in 0..20_000 }?.toDouble()
        val odo = odoRaw?.takeIf { it in 0..9_999_999 }?.toDouble()
        val trip = tripRaw?.takeIf { it in 0..999_999 }?.let { it / 10.0 }
        val fuel = fuelRaw?.takeIf { it in 0..8 }
        val econ = consRaw?.takeIf { it in 0..9_999 }?.let { it / 10.0 }
        val tf = tfRaw?.takeIf { it in 1..600 }?.let { round1(it * KPA_TO_PSI) }
        val tr = trRaw?.takeIf { it in 1..600 }?.let { round1(it * KPA_TO_PSI) }
        // A tyre's temperature is only meaningful when its pressure reads — otherwise the raw 0 of an
        // absent sensor would show as −50 °C (the field is °C + 50).
        val tft = if (tf != null) tftRaw?.takeIf { it in 1..200 }?.let { (it - 50).toDouble() } else null
        val trt = if (tr != null) trtRaw?.takeIf { it in 1..200 }?.let { (it - 50).toDouble() } else null
        val engineOn = eflag?.let { it == 0 }

        // If nothing passes a sanity check the block isn't what we think it is.
        if (rpm == null && odo == null && trip == null && fuel == null && tf == null) return null
        return Snapshot(rpm, odo, trip, fuel, econ, tf, tr, tft, trt, engineOn)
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
                fails++
                if (running()) sleepQuiet(BACKOFF_MS)
                continue
            }
            try {
                fails = 0
                log("linked to the dash — reading its readings")
                while (running()) {
                    val dump = session.readDump() ?: break
                    parse(dump)?.let { now = it }
                    sleepQuiet(POLL_MS)
                }
            } catch (_: InterruptedException) {
                // stopPolling(): leave quietly.
            } catch (e: Exception) {
                fails++
                log("read stopped: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                session.close()
            }
            if (running()) sleepQuiet(if (fails >= 3) BACKOFF_MS else POLL_MS)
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

    /** A telnet shell on the head unit. Handles option negotiation, logs in as root (the 368G dash's
     *  shell is passwordless; if it ever asks for a password we give up rather than guess), then reads
     *  the memory block each poll. */
    private class Session(private val sock: Socket) {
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

        fun pid(): String? {
            drain()
            send("pidof Launcher\r\n")
            val reply = readUntilPrompt(6000) ?: return null
            return Regex("\\b(\\d{2,6})\\b").find(reply)?.groupValues?.get(1)
        }

        /** One memory block, base64 between our markers, decoded; null if the shell went away. */
        fun readDump(): ByteArray? {
            if (pid.isEmpty()) return null
            drain()
            val skip = DUMP_PAGE / 4096
            send("echo $BEGIN; dd if=/proc/$pid/mem bs=4096 skip=$skip count=$DUMP_PAGES 2>/dev/null | base64; echo $END\r\n")
            val reply = readUntil(END, 8000) ?: return null
            val b64 = reply.substringAfter(BEGIN, "").substringBefore(END, "")
                .lineSequence().map { it.trim() }
                .filter { it.isNotEmpty() && it != BEGIN && !it.contains("echo") && it.all { c -> c.isLetterOrDigit() || c == '+' || c == '/' || c == '=' } }
                .joinToString("")
            if (b64.isEmpty()) return null
            return try { java.util.Base64.getMimeDecoder().decode(b64) } catch (_: Exception) { null }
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

        private fun readUntilPrompt(timeoutMs: Long): String? =
            if (expect(listOf(PROMPT.toString()), timeoutMs)) acc.toString() else null
    }
}
