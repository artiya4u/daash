// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import kotlin.math.abs

/**
 * What the phone's battery gives during a ride, for the log: an average every five minutes, with what was going on, so
 * two rides or two settings can be compared. Nothing while charging. Sampled by the service's own five-second tick.
 */
object PowerLog {
    /** Averages while [what] stays the same. */
    internal class Average(private val everyMs: Long = 5 * 60_000L, private val leastMs: Long = 60_000L) {
        private var what = ""
        private var since = 0L
        private var sum = 0.0
        private var n = 0

        /** A line to log, or null. [mw] null (charging, or not known) ends the stretch. */
        fun add(nowMs: Long, mw: Double?, now: String): String? {
            var line: String? = null
            if (n > 0 && (mw == null || now != what || nowMs - since >= everyMs)) {
                if (nowMs - since >= leastMs) line = "%.0f mW on average over %.0f min: %s".format(java.util.Locale.US, sum / n, (nowMs - since) / 60_000.0, what)
                n = 0
            }
            if (mw == null) return line
            if (n == 0) { since = nowMs; sum = 0.0; what = now }
            sum += mw; n++
            return line
        }
    }

    private val average = Average()

    fun tick(ctx: Context) {
        val b = try { ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Exception) { null } ?: return
        val streaming = ConnectionState.phase == Phase.STREAMING
        val mw = if (!streaming || b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) null
        else milliwatts(ctx.getSystemService(BatteryManager::class.java)?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW), b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0))
        val screen = if (ctx.getSystemService(PowerManager::class.java)?.isInteractive == true) "on" else "off"
        val showing = if (Dashboard.shown) "dashboard ${DashDesign.chosen(ctx)}, Android Auto ${if (!AaVideoBridge.aaSessionLive) "not connected" else if (AaVideoBridge.picturePaused) "paused" else "drawing"}" else "Android Auto"
        average.add(SystemClock.elapsedRealtime(), mw, "$showing, power mode ${VideoPrefs.power(ctx).name.lowercase()}, phone screen $screen")?.let { LogBus.log("[POWER] $it") }
    }

    /** The service is stopping: what there is of the last stretch. */
    fun flush() { average.add(SystemClock.elapsedRealtime(), null, "")?.let { LogBus.log("[POWER] $it") } }

    /** Phones disagree on the sign, and some give mA instead of µA. */
    internal fun milliwatts(current: Long?, millivolts: Int): Double? {
        if (current == null || current == 0L || current == Long.MIN_VALUE || current == Int.MIN_VALUE.toLong() || millivolts <= 0) return null
        val ma = abs(current).let { if (it < 10_000) it.toDouble() else it / 1000.0 }
        return ma * millivolts / 1000
    }
}
