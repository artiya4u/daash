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
 * The own cluster readings of the Zontes 368 and 703 ranges (made on a 368G) — revs, coolant, battery, odometer, trip, fuel, fuel economy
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
 * READ ONLY by design: the only shell commands it ever sends are `pidof`, a loop of `dd … | base64`
 * of that frame, which ends by itself within seconds (we then start it again), and, when the frame isn't where it
 * should be, `head` of Launcher's memory map and `dd … | gzip | base64` of its ELF symbol table ([LauncherElf]) or
 * writable memory ([Search]) to look for it.
 * It writes nothing, changes nothing, and installs nothing on the dash. The address belongs to one 368G firmware
 * build. This is only asked of those bikes ([hasReadings]) and simply backs off (leaving the fields empty) on any other dash or
 * when telnet isn't open.
 */
object BikeCluster {
    private const val PORT = 23
    private const val FRESH_MS = 6_000L
    /** How often to read. [pauseUs] is the dash's own wait; reading takes it about 20 ms more. [readings]: in one go; then the pace is looked at again. */
    internal enum class Pace(val pauseUs: Int, val readings: Int) {
        /** Revs or a gear on show: five a second, as often as they are drawn. */
        REVS(180_000, 50),
        /** For a design without revs: nothing else changes that fast. */
        SLOW(480_000, 10),
        /** Standing still, engine off or idling. */
        RESTING(980_000, 1),
    }
    private const val REST_AFTER_MS = 10_000L
    private const val IDLE_RPM = 2_500.0
    private const val RETRY_MS = 1_000L
    /** After repeated failures, slow right down instead of hammering the head unit. */
    private const val BACKOFF_MS = 15_000L
    /** Before the first good frame on a connection, switch to ELF lookup quickly (~1–2.5 s) instead of leaving gauges blank. */
    internal const val INITIAL_BAD_FRAMES = 5
    /** Once linked, require many bad frames in a row before searching again so brief glitches don't interrupt. */
    internal const val MAX_BAD_FRAMES = 50
    internal fun badFrameLimit(linked: Boolean): Int = if (linked) MAX_BAD_FRAMES else INITIAL_BAD_FRAMES

    /** Launcher's `Update_pro_receive_buf`, in the firmware of December 2026. */
    internal const val FRAME_VA = 0x07eac1a8L
    /** Symbol name of the receive buffer inside Launcher's ELF symbol table. */
    internal const val FRAME_SYMBOL = "Update_pro_receive_buf"
    /** Its longest telemetry frame; the frame gives its own length. */
    internal const val FRAME_LEN = 114
    /** Where the frame is, and a block size for which one block holds all of it: one read on the dash, so rarely half-written. */
    internal data class Spot(val va: Long) {
        val block: Int = (FRAME_LEN..4096).first { va % it <= it - FRAME_LEN }
        val at: Int = (va % block).toInt()
        val skip: Long = va / block
    }

    /** Where the last field we read (coolant) ends. */
    private const val LAST_FIELD_END = 0x67

    private const val KPA_TO_PSI = 0.1450377

    const val COOLANT_HOT = "coolant hot"
    /**
     * The bike's own warning lights: where each is (docs/RE-ZONTES-LAUNCHER.md, 3.3). Check engine and ABS were seen to come on with
     * the ignition, and check engine to go out with the engine running, as they should. The others are only known from the dash's
     * program: the log tells when they change, before a design shows them.
     */
    private val LIGHTS = listOf(
        Triple("service due", 0x1F, 0x01), Triple("battery low", 0x1F, 0x02), Triple("ABS", 0x1F, 0x04), Triple("check engine", 0x1F, 0x80),
        Triple("TCS off", 0x3A, 0x08), Triple("TCS", 0x59, 0x80), Triple(COOLANT_HOT, 0x59, 0x08), Triple("key battery low", 0x56, 0x80),
    )

    private fun log(s: String) = LogBus.log("[CLUSTER] $s")

    data class Snapshot(
        val rpm: Double?, val coolantC: Double?, val volts: Double?,
        /** The bike's own speed: here only to tell riding from standing, as the dash does. */
        val speedKmh: Int?,
        val odoKm: Double?, val tripKm: Double?, val fuelBars: Int?,
        /** Average, and right now. */
        val econL100: Double?, val econNowL100: Double?, val tpmsFrontPsi: Double?, val tpmsRearPsi: Double?,
        val tpmsFrontTempC: Double?, val tpmsRearTempC: Double?,
        /** The bike's own tyre warnings: when its dash paints that wheel red. */
        val tpmsFrontWarn: Boolean, val tpmsRearWarn: Boolean,
        val engineOn: Boolean?,
        /** 0 is neutral. Null on a scooter: with no gearbox its controller sends 0, which is also its "don't know". */
        val gear: Int? = null,
        /** The bike's own warning lights that are on ([LIGHTS]). */
        val lights: Set<String> = emptySet(),
        val atMs: Long = System.currentTimeMillis(),
    )

    /** Coarse link state for the phone UI (quietly shown on the connected status line). */
    enum class Status { IDLE, LINKING, SEARCHING, LIVE, UNAVAILABLE }

    @Volatile var status: Status = Status.IDLE
        private set
    @Volatile var statusListener: ((Status) -> Unit)? = null

    /**
     * Update [status] under the same lock as [startPolling]/[stopPolling] so a stopping reader thread
     * can never overwrite [Status.IDLE] after [stopPolling] returns.
     */
    private fun setStatus(next: Status) {
        val listener = synchronized(this) {
            if (!running() || status == next) return
            status = next
            statusListener
        }
        listener?.invoke(next)
    }

    @Volatile private var now: Snapshot? = null
    @Volatile private var thread: Thread? = null
    @Volatile private var fast = true

    /** The bike has stood still for a while: nothing on it changes quickly. */
    @Volatile var resting = false
        private set

    /** Tells [resting] from the readings: at once off again when it moves or revs. */
    internal class Rest {
        private var since = 0L
        fun of(s: Snapshot, nowMs: Long = s.atMs): Boolean {
            // With a gearbox, standing still with the engine on is when the gear matters: N, or first to ride off.
            val still = s.speedKmh == 0 && (s.rpm ?: 0.0) < IDLE_RPM && (s.gear == null || s.engineOn != true)
            if (!still) since = 0L else if (since == 0L) since = nowMs
            return still && nowMs - since >= REST_AFTER_MS
        }
    }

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
        fun econ(at: Int) = u16(at).takeIf { it != 0 && it < 0xFFFE }?.let { it / 10.0 }
        val front = tyre(0, 0x3C)
        val rear = tyre(4, 0x3E)
        return Snapshot(
            rpm = rpm,
            coolantC = u16(0x65).takeIf { it != 0 && it != 0xFFFF }?.let { round1(it / 10.0 - 273.0) },
            volts = u8(0x1E).takeIf { it != 0 && it != 0xFF }?.let { round1(it / 10.0 + 0.2) },
            speedKmh = u16(0x0F).takeIf { it <= 299 },
            odoKm = u24(0x11).takeIf { it != 0xFFFFFF }?.let { (it / 10).toDouble() },   // whole km, like the dash
            tripKm = u24(0x18).takeIf { it != 0xFFFFFF }?.let { it / 10.0 },
            fuelBars = u8(0x1B).takeIf { it <= 8 },
            econL100 = econ(0x33),
            econNowL100 = econ(0x35),
            tpmsFrontPsi = front, tpmsRearPsi = rear,
            tpmsFrontTempC = tyreTemp(front, 0x48), tpmsRearTempC = tyreTemp(rear, 0x49),
            // Three reasons for each tyre, which the dash doesn't tell apart (Launcher's UISport::Tire).
            tpmsFrontWarn = u8(0x4E) and 0x29 != 0, tpmsRearWarn = u8(0x4E) and 0x52 != 0,
            engineOn = rpm?.let { it > 0 },
            gear = u8(0x15).takeIf { it in 1..7 }?.let { it - 1 },
            lights = LIGHTS.filter { (_, at, bit) -> u8(at) and bit != 0 }.mapTo(LinkedHashSet()) { it.first },
        )
    }

    private fun round1(v: Double) = Math.round(v * 10) / 10.0

    // ── polling (while the dashboard is up on a 368 dash)

    /** Read from the head unit until [stopPolling]. Stops an active reader if this bike has no readings. */
    fun startPolling(ctx: Context, fast: Boolean) {
        this.fast = fast                 // a running one takes it up within seconds
        if (!hasReadings(ctx)) {
            stopPolling()
            return
        }
        val listener = synchronized(this) {
            if (thread != null) return
            val app = ctx.applicationContext
            val notify = if (status == Status.LINKING) null else {
                status = Status.LINKING
                statusListener
            }
            val t = Thread({ run(app) }, "bike-cluster").apply { isDaemon = true }
            thread = t
            t.start()
            notify
        }
        listener?.invoke(Status.LINKING)
    }

    fun stopPolling() {
        val listener = synchronized(this) {
            thread?.interrupt()
            thread = null
            hangUp()
            now = null
            resting = false
            if (status == Status.IDLE) null else {
                status = Status.IDLE
                statusListener
            }
        }
        listener?.invoke(Status.IDLE)
    }

    @Volatile private var active: Session? = null

    private fun drop(s: Session) {
        synchronized(this) { if (active === s) active = null }
        s.close()
    }

    /** An interrupt doesn't end a read on a socket: closing it does. Not from here, as this may be the main thread. */
    private fun hangUp() {
        val s = active ?: return
        active = null
        Thread({ s.close() }, "bike-cluster-close").start()
    }

    private fun running() = thread === Thread.currentThread() && !Thread.currentThread().isInterrupted

    /** The bike gives a gear right now. */
    fun hasGear(): Boolean = fresh()?.gear != null

    private fun pace(): Pace = if (resting) Pace.RESTING else if (fast || hasGear()) Pace.REVS else Pace.SLOW

    private fun run(app: Context) {
        var fails = 0
        var linked = false
        val rate = Rate()
        val rest = Rest()
        resting = false
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val vaPrefKey = vaKey(BikeMemory.lastRaw(app))
        val initialVa = when {
            prefs.contains(vaPrefKey) -> prefs.getLong(vaPrefKey, FRAME_VA)
            prefs.contains(KEY_VA) -> prefs.getLong(KEY_VA, FRAME_VA)
            else -> FRAME_VA
        }
        var spot = Spot(initialVa)
        var search = false
        while (running()) {
            val session = connect(app)
            if (session == null) {
                if (BikeWifi.currentNetwork == null) {
                    linked = false
                    setStatus(Status.LINKING)
                } else if (++fails >= 3) {
                    linked = false
                    setStatus(Status.UNAVAILABLE)
                }
                // The bike's Wi-Fi coming back is worth noticing sooner than a dash that doesn't answer.
                if (running()) sleepQuiet(if (BikeWifi.currentNetwork == null) 3_000L else BACKOFF_MS)
                continue
            }
            var good = false
            try {
                if (search) {
                    search = false
                    setStatus(Status.SEARCHING)
                    log("looking for the readings elsewhere in Launcher")
                    when (val outcome = session.locate(currentVa = spot.va)) {
                        is LocateResult.Found -> {
                            if (!running()) break
                            log("found at 0x${outcome.va.toString(16)} (${outcome.source})")
                            spot = Spot(outcome.va)
                            prefs.edit().putLong(vaPrefKey, outcome.va).apply()
                            setStatus(Status.LINKING)
                        }
                        is LocateResult.Unchanged -> {
                            if (!running()) break
                            log("still at 0x${outcome.va.toString(16)} (${outcome.source}): the dash's own controller may be silent")
                            linked = false
                            setStatus(Status.UNAVAILABLE)
                        }
                        LocateResult.NotFound -> {
                            if (!running()) break
                            log("not found: the dash's own controller may be silent")
                            linked = false
                            setStatus(Status.UNAVAILABLE)
                        }
                    }
                }
                session.spot = spot
                var bad = 0
                var lights: Set<String>? = null
                var geared = false
                while (running()) {
                    session.pace = pace()
                    val frame = session.nextFrame()
                    if (frame == null) { if (running()) log("the dash stopped answering"); break }
                    val s = parse(frame)
                    rate.count(frame, s != null)?.let { log(it) }
                    if (s != null) {
                        if (!running()) break
                        if (!linked) log("linked to the dash — reading its readings")
                        linked = true
                        setStatus(Status.LIVE)
                        now = s
                        if (s.lights != lights) {
                            lights = s.lights
                            log("the bike's lights: ${s.lights.joinToString().ifEmpty { "none" }} (coolant ${s.coolantC ?: "?"} °C, ${s.volts ?: "?"} V, engine ${if (s.engineOn == true) "on" else "off"})")
                        }
                        if (!geared && s.gear != null) {
                            geared = true
                            log("this bike tells its gear (now ${if (s.gear == 0) "N" else s.gear})")
                        }
                        resting = rest.of(s)
                        good = true
                        bad = 0
                    } else if (++bad >= badFrameLimit(linked)) {
                        log("no readings where this dash should have them — other firmware?")
                        if (canSearchNow(vaPrefKey, android.os.SystemClock.elapsedRealtime())) {
                            search = true
                        } else {
                            linked = false
                            setStatus(Status.UNAVAILABLE)
                        }
                        break
                    }
                }
            } catch (e: Exception) {
                if (running()) log("read stopped: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                drop(session)
            }
            if (!search) {
                fails = if (good) 0 else fails + 1
                if (!good && (fails >= 3 || status == Status.SEARCHING)) {
                    linked = false
                    setStatus(Status.UNAVAILABLE)
                }
                if (running()) sleepQuiet(if (fails >= 3) BACKOFF_MS else RETRY_MS)
            }
        }
    }

    private const val PREFS = "bike_cluster"
    private const val KEY_VA = "frame_va"
    /** Per-bike cached VA key (matching [BikePicker] / [BikeScale]) so switching bikes doesn't force a re-search. */
    internal fun vaKey(raw: String?): String =
        if (raw.isNullOrEmpty()) KEY_VA else "${KEY_VA}_${raw.hashCode().toString(16)}"

    /** Clear a removed bike's cached frame address and search cooldown. */
    fun forget(ctx: Context, raw: String) {
        val key = vaKey(raw)
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(key).apply()
        synchronized(searchedAtByBike) { searchedAtByBike.remove(key) }
    }

    /** Looking costs the dash little, but not finding it (its controller asleep) shouldn't mean looking all the time. */
    internal const val SEARCH_EVERY_MS = 600_000L
    /** Persists per bike across dashboard toggles so switching AA ↔ Dashboard doesn't reset the 10-minute cooldown. */
    private val searchedAtByBike = HashMap<String, Long>()

    internal fun canSearchNow(bikeKey: String, nowMs: Long): Boolean = synchronized(searchedAtByBike) {
        val last = searchedAtByBike[bikeKey]
        if (last == null || nowMs - last > SEARCH_EVERY_MS) {
            searchedAtByBike[bikeKey] = nowMs
            true
        } else false
    }

    internal fun resetSearchCooldownForTest() = synchronized(searchedAtByBike) { searchedAtByBike.clear() }

    internal sealed class LocateResult {
        data class Found(val va: Long, val source: String) : LocateResult()
        data class Unchanged(val va: Long, val source: String) : LocateResult()
        object NotFound : LocateResult()
    }

    /**
     * Finds the frame in another firmware, where its address differs. It is a variable of Launcher's own, so only those
     * are looked through. Pure parts, unit-tested; [Session.find] does the reading.
     */
    internal object Search {
        const val PAGE = 4096L
        private const val MAX_BYTES = 4L shl 20

        /** Launcher's variables in the first lines of its /proc/…/maps: its writable part and what follows directly (.bss). */
        fun regions(maps: String): List<LongRange> {
            val out = ArrayList<LongRange>()
            var end = -1L
            for (line in maps.lines()) {
                val m = Regex("^([0-9a-f]+)-([0-9a-f]+) (\\S+) \\S+ \\S+ \\S+ *(.*)$").find(line.trim()) ?: continue
                val from = m.groupValues[1].toLong(16); val to = m.groupValues[2].toLong(16)
                val path = m.groupValues[4]
                val own = path.substringAfterLast('/') == "Launcher" || from == end && (path.isEmpty() || path == "[heap]")
                if (!own || !m.groupValues[3].startsWith("rw")) continue
                end = to
                if (to > from) out += from until minOf(to, from + MAX_BYTES)
            }
            return out
        }

        /**
         * Where [now] holds a whole frame that isn't the one [before] had there. The controller sends ten a second and
         * something in them always changes, so one that stays the same is an old copy, and would freeze the dashboard.
         */
        fun live(before: ByteArray, now: ByteArray): Int? {
            for (i in 0..minOf(before.size, now.size) - FRAME_LEN) {
                if (now[i] != 0x55.toByte() || now[i + 1] != 0xAE.toByte()) continue
                val f = now.copyOfRange(i, i + FRAME_LEN)
                if (parse(f) != null && !f.contentEquals(before.copyOfRange(i, i + FRAME_LEN))) return i
            }
            return null
        }
    }

    /** How fast readings really come, for the log: after ten seconds, then every minute. */
    internal class Rate(private var since: Long = System.currentTimeMillis()) {
        private var good = 0
        private var bad = 0
        private var changed = 0
        private var last: ByteArray? = null
        private var every = 10_000L

        fun count(frame: ByteArray, ok: Boolean, nowMs: Long = System.currentTimeMillis()): String? {
            if (!ok) bad++ else {
                good++
                if (!frame.contentEquals(last)) changed++
                last = frame
            }
            val ms = nowMs - since
            if (ms < every) return null
            fun perS(n: Int) = Math.round(n * 10_000.0 / ms) / 10.0
            val line = "${perS(good)} readings a second (${perS(changed)} with something new), $bad dropped"
            since = nowMs; good = 0; bad = 0; changed = 0; every = 60_000L
            return line
        }
    }

    private fun sleepQuiet(ms: Long) { try { Thread.sleep(ms) } catch (e: InterruptedException) { Thread.currentThread().interrupt() } }

    internal fun hasReadings(ctx: Context): Boolean = try {
        hasReadings(BikePicker.selected(ctx), BikeMemory.lastBikeName(ctx), BikeMemory.lastQr(ctx)?.modelId)
    } catch (_: Exception) { false }

    /**
     * The 368 and 703 ranges. The 703F's and 703T's dashes give the 368's id and the 703RR's has the 703's screen; nobody
     * has checked their readings yet. The model the rider picked decides, or the bike's name; one that names no model goes
     * by its QR code.
     */
    internal fun hasReadings(picked: BikePicker.Model?, name: String?, modelId: String?): Boolean {
        // Strip raw Wi-Fi SSID hex IDs (e.g. "ZT_a0b12345c6d7") so digits inside a MAC don't look like a model number.
        val cleanName = name.orEmpty().replace(RAW_SSID_HEX, "")
        return when {
            picked?.dashKey == "368" || WITH_READINGS.containsMatchIn(cleanName) -> true
            picked != null && picked.dashKey != null || Regex("[0-9]{3}").containsMatchIn(cleanName) -> false
            else -> modelId?.trim() == PxcHandshake.ZONTES_368_CHANNEL
        }
    }
    private val WITH_READINGS = Regex("368|703")
    private val RAW_SSID_HEX = Regex("\\b(?:ZT_)?[0-9a-fA-F]{6,}(?:_\\d+)?\\b", RegexOption.IGNORE_CASE)

    // ── the telnet session

    private fun connect(app: Context): Session? {
        // Pin only our own socket to the bike Wi-Fi via its socketFactory; never touch the process-wide
        // binding — Android Auto relies on 127.0.0.1, and rebinding the process would break its video.
        // Only ever the bike's own network: without it the phone's gateway is somebody's router, not a dash.
        val net = BikeWifi.currentNetwork ?: return null
        val host = resolveGateway(app, net) ?: run { log("no bike gateway yet"); return null }
        val sock = net.socketFactory.createSocket()
        var mine: Session? = null
        try {
            sock.connect(InetSocketAddress(host, PORT), 4000)
            sock.soTimeout = 6000
            val s = Session(sock)
            mine = s
            // With [stopPolling]'s own lock: it either sees this one to hang up on, or we see that it is over.
            val on = synchronized(this) { running().also { if (it) active = s } }
            if (!on) { s.close(); return null }
            if (!s.login()) { drop(s); if (running()) log("telnet login didn't open a shell on ${host.hostAddress}"); return null }
            val pid = s.pid() ?: run { drop(s); if (running()) log("no Launcher process on the dash"); return null }
            s.pid = pid
            return s
        } catch (e: Exception) {
            mine?.let { drop(it) }   // only this one: another thread may be on the next already
            try { sock.close() } catch (_: IOException) {}
            if (running()) log("couldn't reach the dash at ${host.hostAddress}:$PORT (${e.javaClass.simpleName})")
            return null
        }
    }

    /** The bike's gateway on its Wi-Fi: the default-route gateway, else the ".1" of our subnet
     *  (the Wi-Fi Direct group-owner convention). Mirrors [EasyConnProber]'s resolver. */
    private fun resolveGateway(app: Context, network: Network): Inet4Address? {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val lp = cm.getLinkProperties(network) ?: return null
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
    /** Neither is in base64's alphabet on its own: after each reading, and before the last [SEP]. */
    private const val SEP = '@'
    private const val LOOP_OVER = "-"

    /** A telnet shell on the head unit. Handles option negotiation, logs in as root (the 368G dash's
     *  shell is passwordless; if it ever asks for a password we give up rather than guess), then reads
     *  the frames as the dash's shell sends them, one after the other. */
    internal class Session(private val sock: Socket) {
        private val out: OutputStream = sock.getOutputStream()
        private val inp: InputStream = sock.getInputStream().buffered()
        var pid: String = ""
        /** Taken up with the dash's next loop. How a loop is stopped from outside differs between shells, so they are short. */
        var pace: Pace = Pace.REVS
        var spot = Spot(FRAME_VA)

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

        private var streaming = false

        /** The next reading, as the dash sends it: a frame, or empty bytes if it came through broken. Null if
         *  the shell or Launcher went away. */
        fun nextFrame(): ByteArray? {
            if (pid.isEmpty()) return null
            var started = false
            while (true) {
                if (!streaming) {
                    if (started) return null           // it ended without one reading: Launcher is gone
                    if (!startStream()) return null
                    streaming = true
                    started = true
                }
                val piece = readPiece() ?: return null
                if (piece == LOOP_OVER) { streaming = false; continue }
                if (piece.isEmpty()) return null       // nothing could be read
                val block = try { java.util.Base64.getMimeDecoder().decode(piece) } catch (_: IllegalArgumentException) { return ByteArray(0) }
                return if (block.size < spot.at + FRAME_LEN) ByteArray(0) else block.copyOfRange(spot.at, spot.at + FRAME_LEN)
            }
        }

        /** Start the dash's loop: each reading in base64, then [SEP]; [LOOP_OVER] once it is done. */
        private fun startStream(): Boolean {
            drain()
            // Not every busybox has usleep, or a sleep that takes fractions.
            val us = pace.pauseUs
            val pause = "usleep $us 2>/dev/null || sleep ${us / 1e6} 2>/dev/null || sleep 1"
            send("echo $TYPE_BEGIN; n=0; while [ \$n -lt ${pace.readings} ] && [ -d /proc/$pid ]; do " +
                "dd if=/proc/$pid/mem bs=${spot.block} skip=${spot.skip} count=1 2>/dev/null | base64; echo $SEP; " +
                "n=\$((n+1)); $pause; done; echo $LOOP_OVER$SEP\r\n")
            // Stops right after the marker, so what follows is the first reading.
            return expect(listOf(BEGIN), 8000).also { drain() }
        }

        /** The frame's address, looked for; null if there is none. Not while the readings are coming. */
        fun find(currentVa: Long? = null): Long? = when (val r = locate(currentVa)) {
            is LocateResult.Found -> r.va
            is LocateResult.Unchanged -> r.va
            LocateResult.NotFound -> null
        }

        /**
         * Locate the frame's address: first from Launcher's own ELF symbol table ([LauncherElf], fast and works even
         * when the controller is silent). If ELF confirms the symbol is still at [currentVa], skip the heavy memory
         * scan (the controller is almost certainly just quiet). Only fall back to scanning writable memory ([Search])
         * when ELF cannot resolve [FRAME_SYMBOL] (e.g., stripped or renamed binary).
         */
        internal fun locate(currentVa: Long? = null): LocateResult {
            val maps = run("head -n 12 /proc/$pid/maps")
            LauncherElf.findSymbol(listOf(FRAME_SYMBOL), maps = maps) { off, len -> readExe(off, len) }
                ?.takeIf { it.va > 0L }
                ?.let {
                    val src = "${it.name} via ${it.source}"
                    return if (it.va == currentVa) LocateResult.Unchanged(it.va, src) else LocateResult.Found(it.va, src)
                }

            val regions = Search.regions(maps ?: return LocateResult.NotFound)
            val before = HashMap<LongRange, ByteArray>()
            repeat(5) { n ->
                if (n > 0) try { Thread.sleep(500) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); return LocateResult.NotFound }
                for (r in regions) {
                    val now = dump(r) ?: continue
                    before.put(r, now)?.let { old -> Search.live(old, now)?.let { return LocateResult.Found(r.first + it, "memory scan") } }
                }
            }
            return LocateResult.NotFound
        }

        private fun readExe(offset: Long, length: Int): ByteArray? {
            if (offset < 0 || length <= 0 || offset > Long.MAX_VALUE - length) return null
            val page = Search.PAGE
            val startPage = offset / page
            val endPage = (offset + length - 1) / page
            val raw = dumpFile("/proc/$pid/exe", startPage, endPage - startPage + 1) ?: return null
            val inPage = (offset - startPage * page).toInt()
            if (inPage >= raw.size) return null
            return raw.copyOfRange(inPage, minOf(inPage + length, raw.size))
        }

        private fun dump(r: LongRange): ByteArray? =
            dumpFile("/proc/$pid/mem", r.first / Search.PAGE, (r.last + 1 - r.first) / Search.PAGE)

        private fun dumpFile(path: String, skipPages: Long, countPages: Long): ByteArray? {
            if (skipPages < 0 || countPages <= 0) return null
            drain()
            send("echo $TYPE_BEGIN; dd if=$path bs=${Search.PAGE} skip=$skipPages " +
                "count=$countPages 2>/dev/null | gzip | base64; echo $SEP\r\n")
            if (!expect(listOf(BEGIN), 8000)) return null
            drain()
            room = 8 shl 20
            return try {
                java.util.zip.GZIPInputStream(java.util.Base64.getMimeDecoder().decode(readPiece() ?: return null).inputStream()).use { it.readBytes() }
            } catch (_: IOException) { null } catch (_: IllegalArgumentException) { null } finally { room = ROOM }
        }

        /** What comes before the next [SEP]; null if nothing does for a while, or the shell went away. */
        private fun readPiece(): String? {
            try {
                while (acc.isEmpty() || acc.last() != SEP) if (!pump()) return null
            } catch (_: java.net.SocketTimeoutException) { return null }
            return acc.substring(0, acc.length - 1).trim().also { drain() }
        }

        /** What [cmd] prints; null if the shell went away. */
        private fun run(cmd: String): String? {
            drain()
            send("echo $TYPE_BEGIN; $cmd; echo $TYPE_END\r\n")
            return readUntil(END, 8000)?.substringAfter(BEGIN, "")?.substringBefore(END)?.trim()
        }

        /** Waits as [nextFrame] does. */
        internal fun waitForTest() { readPiece() }

        fun close() {
            try { send("\u0003exit\r\n") /* Ctrl-C ends the loop */ } catch (_: Exception) {}
            try { sock.close() } catch (_: IOException) {}
        }

        // ── low-level telnet I/O (strips IAC option negotiation, refusing every option)

        private val acc = StringBuilder()
        private val ROOM = 65_536
        private var room = ROOM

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
                if (acc.length > room) acc.delete(0, acc.length - room / 2)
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
