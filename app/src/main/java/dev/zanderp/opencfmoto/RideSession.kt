// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package dev.zanderp.opencfmoto

import android.content.Context
import android.os.SystemClock

/** When a ride starts and ends, from the connection to the dash; [RideExtras.onSession] acts on it. */
object RideSession {
    private const val END_AFTER_DROP_MS = 45_000L
    @Volatile private var active = false
    private var reconnectingSince = 0L

    /** Called from the AA service ticks and its teardown. */
    fun sync(context: Context) {
        val phase = ConnectionState.phase
        // A short drop mid-ride (clock resync, Wi-Fi hiccup) keeps the session; switching the bike off
        // does not: the app then waits for the bike indefinitely, and the ride must still end here
        // (parking spot). Before, only the Stop button ended it.
        val now = SystemClock.elapsedRealtime()
        if (phase == Phase.RECONNECTING) {
            if (reconnectingSince == 0L) reconnectingSince = now
        } else {
            reconnectingSince = 0L
        }
        val dropTooLong = phase == Phase.WAITING_FOR_BIKE ||
            (reconnectingSince > 0L && now - reconnectingSince > END_AFTER_DROP_MS)
        val nowActive = phase == Phase.STREAMING || (active && phase.busy && !dropTooLong)
        if (nowActive == active) return
        active = nowActive
        if (!nowActive) NextTurn.clear()
        LogBus.log("[RIDE] session ${if (nowActive) "start" else "stop"}")
        RideExtras.onSession(context.applicationContext, nowActive)
    }
}
