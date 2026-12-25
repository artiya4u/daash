// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package daash.exc.cx

/**
 * Distance, riding time and top speed for the [Dashboard] when rides aren't being saved ([TripRecorder] has them
 * otherwise). Only sums, in memory: no positions are kept.
 */
internal class RideMeter {
    var meters = 0.0; private set
    var movingMs = 0L; private set
    var maxMs = 0f; private set
    /** Riding time since the last stop of [BREAK_MS]. */
    var sinceBreakMs = 0L; private set
    private var lastMovingAt = 0L

    /** A GPS fix [dtMs] after the one before, [m] metres from it, at [speedMs] m/s. */
    fun add(nowMs: Long, dtMs: Long, m: Float, speedMs: Float) {
        if (speedMs < MOVING_MS) return
        if (lastMovingAt > 0 && nowMs - lastMovingAt > BREAK_MS) sinceBreakMs = 0
        lastMovingAt = nowMs
        // Fixes too far apart, or a jump no bike makes, say nothing about the road between them.
        if (dtMs !in 1..5_000 || m / (dtMs / 1000f) > JUMP_MS) return
        meters += m
        movingMs += dtMs
        sinceBreakMs += dtMs
        if (speedMs > maxMs) maxMs = speedMs
    }

    private companion object {
        // As in TripRecorder.
        const val MOVING_MS = 0.8f
        const val JUMP_MS = 75f
        const val BREAK_MS = 3 * 60_000L
    }
}
