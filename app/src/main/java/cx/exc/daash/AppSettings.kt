// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package cx.exc.daash

import android.content.Context
import androidx.annotation.StringRes

/**
 * Small on/off app preferences (kept apart from the video-tuning [VideoPrefs]).
 *
 *  - [autoConnect]  — on launch, if a bike is paired and its Wi-Fi is in range, start connecting
 *    automatically instead of waiting for a tap. Default on; the rider can turn it off.
 *  - [autoRecovery] — the watchdog ([AndroidAutoService]) restarts the bike link if projection
 *    stalls or the dash drops, without a manual Stop/Start. Default on.
 *  - [forceNonTouch] — never advertise a touchscreen to Android Auto (focus/knob UI). Use when
 *    handlebar buttons do nothing because a touch profile was selected for a non-touch dash.
 *  - [forceTouch] — always advertise a touchscreen to Android Auto (touch UI). Use on bikes that
 *    default to focus/knob (e.g. 1000 MT‑X) when the rider wants panel touch. Mutually exclusive
 *    with [forceNonTouch].
 */
object AppSettings {
    private const val PREFS = "opencfmoto_bike"
    private const val KEY_AUTO_CONNECT = "auto_connect"
    private const val KEY_AUTO_RECOVERY = "auto_recovery"
    private const val KEY_LOG_TRIPS = "log_trips"
    private const val KEY_FORCE_NON_TOUCH = "force_non_touch"
    private const val KEY_FORCE_TOUCH = "force_touch"
    private const val KEY_INCLUDE_SECRETS = "include_secrets_in_logs"
    private const val KEY_TRANSPORT = "wifi_transport"
    private const val KEY_EXTERNAL_CONTROL = "external_control"
    private const val KEY_BT_TRIGGER_MAC = "bt_trigger_mac"
    private const val KEY_BT_TRIGGER_NAME = "bt_trigger_name"

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun autoConnect(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_AUTO_CONNECT, true)
    fun setAutoConnect(ctx: Context, on: Boolean) =
        prefs(ctx).edit().putBoolean(KEY_AUTO_CONNECT, on).apply()

    /** v2.2: after 20 min without the bike, keep waiting for its Wi-Fi in low-power mode. */
    fun waitForBike(ctx: Context): Boolean = prefs(ctx).getBoolean("wait_for_bike", true)
    fun setWaitForBike(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("wait_for_bike", on).apply()

    /**
     * Android Auto stops drawing while our dashboard is on the dash; guidance goes on. On a 368G it halved what the phone
     * uses, about 1390 to 680 mW. If a session ends right after, it is turned off ([cx.exc.daash.aa.PictureFocus.endedSession]).
     */
    fun pausePicture(ctx: Context): Boolean = prefs(ctx).getBoolean("pause_aa_picture", true)
    fun setPausePicture(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("pause_aa_picture", on).apply()

    fun autoRecovery(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_AUTO_RECOVERY, true)
    fun setAutoRecovery(ctx: Context, on: Boolean) =
        prefs(ctx).edit().putBoolean(KEY_AUTO_RECOVERY, on).apply()

    fun logTrips(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_LOG_TRIPS, true)
    fun setLogTrips(ctx: Context, on: Boolean) =
        prefs(ctx).edit().putBoolean(KEY_LOG_TRIPS, on).apply()

    fun forceNonTouch(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_FORCE_NON_TOUCH, false)
    fun setForceNonTouch(ctx: Context, on: Boolean) {
        val e = prefs(ctx).edit().putBoolean(KEY_FORCE_NON_TOUCH, on)
        if (on) e.putBoolean(KEY_FORCE_TOUCH, false)
        e.apply()
        BikeProfileHolder.forceNonTouch = on
        if (on) BikeProfileHolder.forceTouch = false
    }

    fun forceTouch(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_FORCE_TOUCH, false)
    fun setForceTouch(ctx: Context, on: Boolean) {
        val e = prefs(ctx).edit().putBoolean(KEY_FORCE_TOUCH, on)
        if (on) e.putBoolean(KEY_FORCE_NON_TOUCH, false)
        e.apply()
        BikeProfileHolder.forceTouch = on
        if (on) BikeProfileHolder.forceNonTouch = false
    }

    /**
     * Off: a handlebar press is never a long press, however long it takes. For handlebars whose every press is slow.
     * Kept where older versions had it.
     */
    fun longPresses(ctx: Context): Boolean = timing(ctx).getBoolean("holds_enabled", true)
    fun setLongPresses(ctx: Context, on: Boolean) = timing(ctx).edit().putBoolean("holds_enabled", on).apply()
    private fun timing(ctx: Context) = ctx.applicationContext.getSharedPreferences("opencfmoto_btn_timing", Context.MODE_PRIVATE)

    /** When true, Share Logs / LogBus keep Wi‑Fi passwords and serials. Default off. */
    fun includeSecretsInLogs(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_INCLUDE_SECRETS, false)
    fun setIncludeSecretsInLogs(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_INCLUDE_SECRETS, on).apply()
        LogBus.includeSecrets = on
    }

    fun transport(ctx: Context): WifiTransport =
        WifiTransport.byId(prefs(ctx).getString(KEY_TRANSPORT, null))
    fun setTransport(ctx: Context, t: WifiTransport) =
        prefs(ctx).edit().putString(KEY_TRANSPORT, t.id).apply()

    /** v2.3 · Obey cx.exc.daash.action.* broadcasts (Key Mapper / Tasker) while projecting. */
    fun externalControl(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_EXTERNAL_CONTROL, false)
    fun setExternalControl(ctx: Context, on: Boolean) =
        prefs(ctx).edit().putBoolean(KEY_EXTERNAL_CONTROL, on).apply()

    /** Sync holder flags from prefs (call on process start / before connect). */
    /**
     * Bonded Bluetooth device that starts Connect when it ACL-connects. Null / blank = off.
     */
    fun btTriggerMac(ctx: Context): String? =
        prefs(ctx).getString(KEY_BT_TRIGGER_MAC, null)?.takeIf { it.isNotBlank() }

    fun btTriggerName(ctx: Context): String? =
        prefs(ctx).getString(KEY_BT_TRIGGER_NAME, null)?.takeIf { it.isNotBlank() }

    /** True once the rider picked the trigger (or "none") themselves. */
    fun btTriggerChosen(ctx: Context): Boolean = prefs(ctx).getBoolean("bt_trigger_chosen", false)
    fun setBtTriggerChosen(ctx: Context) { prefs(ctx).edit().putBoolean("bt_trigger_chosen", true).apply() }

    fun setBtTrigger(ctx: Context, mac: String?, name: String?) {
        prefs(ctx).edit()
            .putString(KEY_BT_TRIGGER_MAC, mac?.ifBlank { null })
            .putString(KEY_BT_TRIGGER_NAME, name?.ifBlank { null })
            .apply()
    }

    fun applyToHolder(ctx: Context) {
        BikeProfileHolder.forceNonTouch = forceNonTouch(ctx)
        BikeProfileHolder.forceTouch = forceTouch(ctx)
        LogBus.includeSecrets = includeSecretsInLogs(ctx)
        ProfilePrefs.applyToHolder(ctx)
        ButtonMap.ensureDefaultsMigrated(ctx)
        ScreenMargins.load(ctx)
    }
}

/** How to join the bike Wi‑Fi. [AUTO] prefers AP when the QR advertises it, else P2P. */
enum class WifiTransport(val id: String, @StringRes private val labelRes: Int) {
    AUTO("auto", R.string.transport_auto),
    AP("ap", R.string.transport_ap),
    P2P("p2p", R.string.transport_p2p);

    val label get() = str(labelRes)

    companion object {
        fun byId(id: String?): WifiTransport =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}
