// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Battery voltage of the bike, read from its keyless box (Zontes "PKE 3.0") over Bluetooth LE: the same figure the
 * official Zontes Smart app shows.
 *  - The box advertises; its scan record, as hex, contains the bike's PKE code.
 *  - Nordic UART service 6E400001: write 6E400002, notify 6E400003. ASCII frames `*…#`.
 *  - `*BT,<pke>,10,008#` → `*AT,…,…,008,<challenge>,<volts×10>…#`
 *
 * Voltage polling itself is read-only: [frame] builds only the `008` query. Optional BYOK remote commands live in
 * [PkeRemote] and share this module's serialized BLE link so polling and emergency commands never contend.
 */
@SuppressLint("MissingPermission")
object PkeBattery {
    private val UART_SERVICE: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    private val UART_RX: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E") // phone → box
    private val UART_TX: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E") // box → phone
    private val CCC: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private const val PREFS = "pke_box"
    private const val KEY_CODE = "code"
    private const val KEY_MAC = "mac"
    private const val KEY_VOLTS = "volts"
    private const val KEY_AT = "at"

    data class Reading(val volts: Float, val atMs: Long)

    enum class Failure { NO_CODE, NO_PERMISSION, BLUETOOTH_OFF, NOT_FOUND, NO_LINK, NO_ANSWER }

    class Result(val reading: Reading?, val failure: Failure?)

    private fun log(s: String) = LogBus.log("[PKE] $s")

    // ── pure bits (unit-tested)

    /** Digits only; the code Zontes Smart shows under "vehicle management" (15 digits on the 125X). */
    internal fun cleanCode(raw: String?): String = raw.orEmpty().filter { it.isDigit() }

    /** The only thing this app ever asks the box. */
    internal fun frame(pke: String): ByteArray = "*BT,$pke,10,008#".toByteArray(Charsets.US_ASCII)

    /** Hex of the advertisement contains the PKE code; or the box is named "PKE-<last 4>". */
    internal fun matches(scanRecord: ByteArray?, name: String?, pke: String): Boolean {
        if (pke.length < 8) return false
        if (scanRecord != null && scanRecord.joinToString("") { "%02x".format(it) }.contains(pke)) return true
        val n = name.orEmpty().uppercase()
        return n.contains(pke) || n == "PKE-" + pke.takeLast(4)
    }

    /** Voltage from a `008` reply (`*AT,a,b,008,<challenge>,<volts×10>…#`), sanity-checked. */
    internal fun voltsFrom(reply: String): Float? {
        val p = reply.trim().removeSuffix("#").split(",")
        if (p.firstOrNull() != "*AT") return null
        val i = p.indexOf("008").takeIf { it >= 1 } ?: return null
        val v = p.getOrNull(i + 2)?.trim()?.toFloatOrNull() ?: return null
        return (v / 10f).takeIf { it in 5f..20f }
    }

    /** Frames as they appear in the log: PKE code down to its last 4 digits, challenge and auth token hidden. */
    internal fun masked(text: String, pke: String): String {
        var t = if (pke.length >= 8) text.replace(pke, "…" + pke.takeLast(4)) else text
        val suffix = if (t.endsWith("#")) "#" else ""
        val p = t.removeSuffix("#").split(",").toMutableList()
        val i008 = p.indexOf("008")
        if (p.firstOrNull() == "*AT" && i008 >= 1 && p.size > i008 + 1) {
            p[i008 + 1] = "••••"
            return p.joinToString(",") + suffix
        }
        val i001 = p.indexOf("001")
        if (p.firstOrNull() == "*BT" && i001 >= 1 && p.size > i001 + 2) {
            p[i001 + 2] = "••••"
            return p.joinToString(",") + suffix
        }
        return t
    }

    // ── storage

    // Each bike has its own code. [raw] is the bike's pairing code ([SavedBike.raw]); without it, the bike in use.

    internal fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    internal fun key(base: String, raw: String?) = base + "#" + (raw?.let { BikeScope.idFor(it) } ?: "")

    fun code(ctx: Context, raw: String? = BikeMemory.lastRaw(ctx)): String {
        val p = prefs(ctx)
        // The first version had one code for every bike: it belongs to the bike in use.
        p.getString(KEY_CODE, null)?.let { old ->
            val inUse = BikeMemory.lastRaw(ctx) ?: return@let
            p.edit().remove(KEY_CODE).remove(KEY_MAC).remove(KEY_AT).remove(KEY_VOLTS).putString(key(KEY_CODE, inUse), old).apply()
        }
        return p.getString(key(KEY_CODE, raw), "").orEmpty()
    }

    /** An empty [code] removes it, with everything read with it. */
    fun setCode(ctx: Context, code: String, raw: String? = BikeMemory.lastRaw(ctx)) {
        val c = cleanCode(code)
        if (c == code(ctx, raw)) return
        val e = prefs(ctx).edit().remove(key(KEY_MAC, raw)).remove(key(KEY_AT, raw)).remove(key(KEY_VOLTS, raw))
        if (c.isEmpty()) e.remove(key(KEY_CODE, raw)) else e.putString(key(KEY_CODE, raw), c)
        e.apply()
        if (raw == BikeMemory.lastRaw(ctx)) forgetReading()
    }

    fun last(ctx: Context, raw: String? = BikeMemory.lastRaw(ctx)): Reading? {
        val p = prefs(ctx)
        val at = p.getLong(key(KEY_AT, raw), 0L).takeIf { it > 0 } ?: return null
        val v = p.getFloat(key(KEY_VOLTS, raw), -1f).takeIf { it > 0 } ?: return null
        return Reading(v, at)
    }

    /** Another bike, or another code: what the dashboard was showing isn't this one's. */
    fun forgetReading() { now = null }

    // ── while the dashboard is up

    private const val EVERY_S = 30L
    /** After a few misses in a row the bike is likely out of reach, or another app is holding the box. */
    private const val EVERY_AFTER_MISSES_S = 180L
    private const val FRESH_MS = 2 * 60_000L

    private var poll: ScheduledThreadPoolExecutor? = null
    @Volatile private var now: Reading? = null
    /** Lowest and highest of this ride: they start again after [NEW_RIDE_MS] without a reading. */
    @Volatile private var low = 0f
    @Volatile private var high = 0f
    private const val NEW_RIDE_MS = 30 * 60_000L

    /** Volts for the dashboard; null without a recent reading. */
    fun freshVolts(): Double? = now?.takeIf { System.currentTimeMillis() - it.atMs in 0..FRESH_MS }?.volts?.let { Math.round(it * 10) / 10.0 }

    fun lowest(): Double = Math.round(low * 10) / 10.0
    fun highest(): Double = Math.round(high * 10) / 10.0

    /** Read every [EVERY_S] seconds until [stopPolling]. Does nothing without a code. */
    @Synchronized
    fun startPolling(ctx: Context) {
        if (poll != null || code(ctx).length < 8) return
        val app = ctx.applicationContext
        val ex = ScheduledThreadPoolExecutor(1) { Thread(it, "pke-battery").apply { isDaemon = true } }
        ex.executeExistingDelayedTasksAfterShutdownPolicy = false
        poll = ex
        var misses = 0
        lateinit var turn: Runnable
        turn = Runnable {
            // Connecting to the bike goes first: don't compete with it for the radio.
            // And a bike that gives its own voltage makes this scan and connection pointless.
            if (!ConnectionState.phase.busy && BikeCluster.fresh()?.volts == null) {
                val ok = try { read(app).reading != null } catch (e: Exception) { log("read failed: $e"); false }
                misses = if (ok) 0 else misses + 1
            }
            try { ex.schedule(turn, if (misses >= 3) EVERY_AFTER_MISSES_S else EVERY_S, TimeUnit.SECONDS) } catch (_: RejectedExecutionException) {}
        }
        // A bike that may give its own voltage gets the time to.
        ex.schedule(turn, if (BikeCluster.hasReadings(app)) 25 else 5, TimeUnit.SECONDS)
    }

    /** No interrupt: a read in progress ends by itself and closes its connection. */
    @Synchronized
    fun stopPolling() { poll?.shutdown(); poll = null }

    // ── the read (blocking: call it off the main thread)

    private val oneAtATime = Any()

    fun read(ctx: Context, raw: String? = BikeMemory.lastRaw(ctx)): Result {
        val (r, fail) = withLink(ctx, raw, "reading the battery from the keyless box (read only)") { pke, link ->
            val reply = ask(link, pke, 6_000) ?: return@withLink null
            val volts = voltsFrom(reply) ?: return@withLink null
            recordVolts(ctx, raw, volts)
        }
        return when {
            fail != null -> Result(null, fail)
            r == null -> Result(null, Failure.NO_ANSWER)
            else -> Result(r, null)
        }
    }

    /** Record a fresh battery voltage reading obtained from any `008` reply. */
    internal fun recordVolts(ctx: Context, raw: String?, volts: Float): Reading {
        val r = Reading(volts, System.currentTimeMillis())
        prefs(ctx).edit().putLong(key(KEY_AT, raw), r.atMs).putFloat(key(KEY_VOLTS, raw), r.volts).apply()
        if (raw == BikeMemory.lastRaw(ctx)) {
            val newRide = now?.let { r.atMs - it.atMs > NEW_RIDE_MS } ?: true
            low = if (newRide) volts else minOf(low, volts)
            high = if (newRide) volts else maxOf(high, volts)
            now = r
        }
        log("battery ${"%.1f".format(volts)} V")
        return r
    }

    /**
     * Open a serialized Nordic UART GATT link to the bike's PKE box, run [block], and close the link.
     * Shared by battery polling and [PkeRemote] so the two never compete for the same BLE peripheral.
     */
    internal fun <T> withLink(
        ctx: Context,
        raw: String?,
        reason: String,
        block: (pke: String, link: Link) -> T,
    ): Pair<T?, Failure?> = synchronized(oneAtATime) {
        val pke = code(ctx, raw)
        if (pke.length < 8) return@synchronized null to Failure.NO_CODE
        if (Build.VERSION.SDK_INT >= 31 && listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
                .any { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }) {
            return@synchronized null to Failure.NO_PERMISSION
        }
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) return@synchronized null to Failure.BLUETOOTH_OFF
        log("$reason for PKE …${pke.takeLast(4)}")
        val prefs = prefs(ctx)
        val known = prefs.getString(key(KEY_MAC, raw), null)?.let { runCatching { adapter.getRemoteDevice(it) }.getOrNull() }
        var link = known?.let { open(ctx, it, pke, 8_000) }
        if (link == null) {
            val dev = scan(ctx, pke) ?: return@synchronized null to Failure.NOT_FOUND
            prefs.edit().putString(key(KEY_MAC, raw), dev.address).apply()
            link = open(ctx, dev, pke, 12_000) ?: return@synchronized null to Failure.NO_LINK
        }
        try {
            block(pke, link) to null
        } finally {
            runCatching { link.gatt.disconnect() }; runCatching { link.gatt.close() }
        }
    }

    internal class Link(
        val gatt: BluetoothGatt,
        val rx: BluetoothGattCharacteristic,
        val replies: LinkedBlockingQueue<String>,
        val maxPayload: Int,
        val writeDone: LinkedBlockingQueue<Int>,
    )

    /** Write one ASCII frame to the PKE box, chunking to the negotiated BLE MTU if needed (always masked before logging). */
    internal fun writeFrame(link: Link, bytes: ByteArray, pke: String): Boolean {
        val chunkSize = link.maxPayload.coerceAtLeast(20)
        var offset = 0
        var ok = true
        while (offset < bytes.size) {
            val end = minOf(offset + chunkSize, bytes.size)
            val part = if (offset == 0 && end == bytes.size) bytes else bytes.copyOfRange(offset, end)
            link.writeDone.clear()
            ok = if (Build.VERSION.SDK_INT >= 33) {
                link.gatt.writeCharacteristic(link.rx, part, writeType(link.rx)) == 0
            } else {
                @Suppress("DEPRECATION") run { link.rx.writeType = writeType(link.rx); link.rx.value = part; link.gatt.writeCharacteristic(link.rx) }
            }
            if (!ok) break
            if (end < bytes.size) {
                val status = link.writeDone.poll(2, TimeUnit.SECONDS)
                if (status != BluetoothGatt.GATT_SUCCESS) { ok = false; break }
            }
            offset = end
        }
        log("→ ${masked(String(bytes, Charsets.US_ASCII), pke)}${if (ok) "" else " (write refused)"}")
        return ok
    }

    /** Sends the `008` query and waits for its reply (other frames are logged and skipped). */
    internal fun ask(link: Link, pke: String, timeoutMs: Long): String? {
        link.replies.clear()
        writeFrame(link, frame(pke), pke)
        val until = System.currentTimeMillis() + timeoutMs
        while (true) {
            val left = until - System.currentTimeMillis()
            if (left <= 0) { log("no answer"); return null }
            val r = link.replies.poll(left, TimeUnit.MILLISECONDS) ?: continue
            if ("008" in r.trim().removeSuffix("#").split(",")) return r
        }
    }

    private fun writeType(c: BluetoothGattCharacteristic) =
        if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE

    private fun scan(ctx: Context, pke: String): BluetoothDevice? {
        val scanner = ctx.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner ?: return null
        var found: BluetoothDevice? = null
        var seen = 0
        var uart = 0
        val latch = CountDownLatch(1)
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                seen++
                val name = r.scanRecord?.deviceName ?: runCatching { r.device.name }.getOrNull()
                if (r.scanRecord?.serviceUuids?.any { it.uuid == UART_SERVICE } == true) uart++
                if (found == null && matches(r.scanRecord?.bytes, name, pke)) {
                    found = r.device
                    log("found the box (${r.rssi} dBm)")
                    latch.countDown()
                }
            }
        }
        log("scanning Bluetooth LE for the keyless box (12 s)…")
        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
            latch.await(12, TimeUnit.SECONDS)
        } catch (e: Exception) { log("scan failed: $e") } finally { runCatching { scanner.stopScan(cb) } }
        if (found == null) log("box not found ($seen BLE adverts seen, $uart with the Nordic UART service). Too far, or the official app holding it?")
        return found
    }

    private fun open(ctx: Context, dev: BluetoothDevice, pke: String, timeoutMs: Long): Link? {
        val ready = CountDownLatch(1)
        val replies = LinkedBlockingQueue<String>()
        val writeDone = LinkedBlockingQueue<Int>()
        val text = StringBuilder()
        var maxPayload = 20
        var link: Link? = null
        var fail: String? = null
        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    if (!g.requestMtu(185)) g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED && link == null) {
                    fail = "disconnected (status=$status)"; ready.countDown()
                }
            }
            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS && mtu > 23) maxPayload = (mtu - 3).coerceAtLeast(20)
                g.discoverServices()
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val svc = g.getService(UART_SERVICE)
                val rx = svc?.getCharacteristic(UART_RX)
                val tx = svc?.getCharacteristic(UART_TX)
                if (rx == null || tx == null) { fail = "no Nordic UART service"; ready.countDown(); return }
                g.setCharacteristicNotification(tx, true)
                val d = tx.getDescriptor(CCC)
                if (d == null) { link = Link(g, rx, replies, maxPayload, writeDone); ready.countDown(); return }
                if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                else @Suppress("DEPRECATION") run { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) }
                link = Link(g, rx, replies, maxPayload, writeDone)
            }
            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { ready.countDown() }
            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                writeDone.offer(status)
            }
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = got(value)
            @Deprecated("pre-33")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION") got(c.value ?: return)
            }
            private fun got(value: ByteArray) {
                synchronized(text) {
                    text.append(String(value, Charsets.US_ASCII))
                    while (true) {
                        val start = text.indexOf("*")
                        val end = text.indexOf("#", maxOf(start, 0))
                        if (start < 0 || end < 0) break
                        val f = text.substring(start, end + 1)
                        text.delete(0, end + 1)
                        log("← ${masked(f, pke)}")
                        replies.put(f)
                    }
                    if (text.length > 512) text.setLength(0)
                }
            }
        }
        val g = runCatching { dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE) }.getOrNull() ?: return null
        if (!ready.await(timeoutMs, TimeUnit.MILLISECONDS)) fail = fail ?: "timeout"
        val l = link
        if (l == null) {
            log("no link to the box: $fail")
            runCatching { g.disconnect() }; runCatching { g.close() }
            return null
        }
        return l
    }
}
