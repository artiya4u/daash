// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

/**
 * Which of the incoming frames to draw so they average [fps]. Works from a deadline that moves by a whole interval, not
 * from the time since the last frame: Android Auto sends one every 33 ms, so "at least 42 ms since the last" let
 * through every second one, and 24 fps was really 16.
 */
class FramePacer(fps: Int) {
    @Volatile private var intervalMs = 1000.0 / fps
    @Volatile private var due = 0.0

    /** A faster rate starts at once, not after the wait of the slower one. */
    fun setRate(fps: Int) {
        val every = 1000.0 / fps
        if (every < intervalMs) due = 0.0
        intervalMs = every
    }

    /** True when the frame at [nowMs] is one to draw. A frame a little early counts: arrivals are not exact. */
    fun take(nowMs: Long): Boolean {
        val every = intervalMs
        if (nowMs + every / 4 < due) return false
        due = if (nowMs - due > every) nowMs + every else due + every
        return true
    }
}
