// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

/** How the dash clock is kept right. Process-wide copy of [AppSettings], so [PxcHandshake] can read it without a Context. */
object ClockLab {
    @Volatile var bluetooth: Boolean = false
    /** Stay associated after Stop — some dashes drop the clock when SoftAP/P2P dies. */
    @Volatile var keepWifi: Boolean = false
    /** Zontes (21340) clock resync policy — see [ClockResyncMode]. */
    @Volatile var resyncMode: ClockResyncMode = ClockResyncMode.SMART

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
        val bt = if (bluetooth) "on" else "off"
        val kw = if (keepWifi) "on" else "off"
        return "[CLOCK] bt=$bt keepWifi=$kw channel=$ch"
    }
}

/**
 * Zontes (channel 21340) clock resync: drop + re-probe the PXC link so the dash asks QUERY_TIME again.
 *  - [SMART]: only when the dash asked for the time late (≥ [PxcHandshake.SLOW_QUERY_TIME_MS] after
 *    picking CAR_CTRL) — in the field every failed sync was a late ask and every early one was fine —
 *    and retry up to [PxcHandshake.MAX_RESYNCS_PER_BOOT] times per dash boot.
 *  - [ONCE]: always once, on the first session of each dash boot.
 *  - [OFF]: never.
 */
enum class ClockResyncMode(val id: String) {
    SMART("smart"),
    ONCE("once"),
    OFF("off"),
    ;

    companion object {
        fun byId(id: String?): ClockResyncMode = entries.firstOrNull { it.id == id } ?: SMART
    }
}
