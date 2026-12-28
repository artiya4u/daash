// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package cx.exc.daash

/** Runtime state for automatic Zontes dash-clock resync, shared between [PxcHandshake] and the UI. */
object ClockLab {
    /** elapsedRealtime deadline while a dash-clock resync is pending or reconnecting (UI hint). */
    @Volatile var resyncBusyUntil: Long = 0L
    fun resyncInProgress(): Boolean = android.os.SystemClock.elapsedRealtime() < resyncBusyUntil

    /** v2.3 · The automatic resyncs ran out this dash boot: the clock may be wrong — offer the button. */
    @Volatile var resyncGaveUp: Boolean = false

    /**
     * The dash joins the phone's hotspot (Carbit QR action=128, Zontes 125M). Set from the QR on
     * every connect; on channel 21322 it turns on the Zontes clock fix ([PxcHandshake.clockFixDash]).
     */
    @Volatile var phoneHotspotDash: Boolean = false

    fun banner(channel: String?): String {
        val ch = channel?.trim().orEmpty().ifEmpty { "-" }
        return "[CLOCK] channel=$ch"
    }
}
