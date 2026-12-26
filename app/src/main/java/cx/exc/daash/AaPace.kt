// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock

/**
 * How many of Android Auto's pictures a second are worth sending to the dash just now, never more than the rider's
 * [PowerMode]. A map at a red light hardly moves; near a turn or under a finger it matters.
 */
object AaPace {
    private const val STOPPED_FPS = 4
    private const val CRUISING_FPS = 10
    private const val SAVING_FPS = 10
    private const val BOOST_MS = 5_000L
    private const val TURN_M = 300
    private const val LOW_BATTERY_PCT = 25
    private const val LOOK_EVERY_MS = 30_000L

    @Volatile private var boostUntil = 0L
    @Volatile private var lookedAt = 0L
    /** The phone is saving power, or is running out and isn't charging. */
    @Volatile var saving = false
        private set

    /** The rider touched the dash or pressed a button: what they did should show at once. */
    fun boost() { boostUntil = SystemClock.elapsedRealtime() + BOOST_MS }

    /** From the service's own tick. */
    fun tick(ctx: Context) {
        val now = SystemClock.elapsedRealtime()
        if (lookedAt != 0L && now - lookedAt < LOOK_EVERY_MS) return
        lookedAt = now
        val b = try { ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Exception) { null }
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 0) ?: 0
        val low = scale > 0 && b!!.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0 && b.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / scale < LOW_BATTERY_PCT
        val on = low || ctx.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        if (on != saving) { saving = on; LogBus.log("[POWER] phone ${if (on) "low or saving power: at most $SAVING_FPS pictures a second" else "fine again"}") }
    }

    fun now(most: Int): Int =
        cap(most, TripLogger.current?.freshSpeedKmh, NextTurn.meters(), SystemClock.elapsedRealtime() < boostUntil, saving)

    /** [most] is what the power mode, the dash and the phone's heat allow; [speedKmh] null when it isn't known. */
    internal fun cap(most: Int, speedKmh: Int?, turnM: Int?, boosted: Boolean, saving: Boolean): Int {
        val top = if (saving) minOf(most, SAVING_FPS) else most
        return when {
            boosted || speedKmh == null -> top
            speedKmh <= 1 -> minOf(top, STOPPED_FPS)
            turnM != null && turnM <= TURN_M -> top
            most >= PowerMode.SMOOTH.fps -> top        // the rider asked for smooth, and pays for it only while moving
            else -> minOf(top, CRUISING_FPS)
        }
    }
}
