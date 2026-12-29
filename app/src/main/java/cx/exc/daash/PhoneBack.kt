// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * After a destination was chosen in the app, Google Maps is on the phone. With Android Auto on, that is where it
 * counts down and guides, so the app comes back to the front, and Google Maps goes on behind it. Android only allows that with "Display over other apps", and Xiaomi with one
 * more permission: the first is asked for before the first place, the other when the rider has come back by hand. Each once.
 */
internal object PhoneBack {
    private const val PREFS = "phone_back"
    private const val KEY_ON = "on"
    private const val KEY_ASKED = "asked"
    private const val KEY_ASKED_XIAOMI = "asked_xiaomi"
    private const val MAX_MS = 60_000L
    /** Google Maps has the place by then. It counts down on Android Auto, not on the phone, and goes on in the background. */
    private const val SENT_MS = 4_000L
    /** To search, choose and set off. */
    private const val SEARCH_MS = 5 * 60_000L
    private const val RESULTS_AFTER_MS = 2_000L
    private const val RESULTS_MS = 2 * 60_000L
    /** A moment after the dashboard is back on the bike. */
    private const val AFTER_GUIDANCE_MS = 1_500L
    /** When nothing will tell: "Next turn" is off. */
    private const val BLIND_MS = 12_000L
    /** The old route didn't end ([NavLauncher]): the new one won't say when it is on. */
    private const val REROUTED_MS = 5_000L

    private val main by lazy { Handler(Looper.getMainLooper()) }
    @Volatile private var until = 0L
    @Volatile private var app: Context? = null
    private var inFront = false
    /** Came back by hand, as it couldn't by itself. */
    private var missed = false
    private var blocked = false

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun on(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ON, true)
    fun setOn(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean(KEY_ON, on).apply()
    fun allowed(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

    /** A destination went to Google Maps from [from]. Only from a screen of the app: with the handlebar the phone is in a pocket. */
    fun sent(from: Context) {
        if (!willReturn(from)) return
        app = from.applicationContext
        until = System.nanoTime() / 1_000_000 + MAX_MS
        resultsUntil = 0L
        oldRoute = false
        main.removeCallbacks(back)
        if (AaVideoBridge.aaSessionLive) main.postDelayed(back, SENT_MS)
        else if (NextTurn.guiding || !NextTurn.enabled) main.postDelayed(back, if (NextTurn.guiding) REROUTED_MS else BLIND_MS)
    }

    /**
     * The rider searches in Google Maps, coming from [from]. Only a route that starts brings the phone back: Android Auto also
     * says "guiding" now and then on the old one, and that would take the rider off the search.
     */
    fun searching(from: Context) {
        if (!willReturn(from) || !NextTurn.enabled) return
        app = from.applicationContext
        until = System.nanoTime() / 1_000_000 + SEARCH_MS
        oldRoute = NextTurn.guiding
        resultsUntil = 0L
        main.removeCallbacks(back)
    }
    @Volatile private var oldRoute = false

    /**
     * With Android Auto on, Google Maps shows directions there and leaves the phone empty. So the phone goes on to Android
     * Auto's picture ([HudViewActivity]), to press Start with its buttons. If it can't by itself: once the rider is back in the app.
     */
    fun toDashView(from: Context) {
        if (from !is Activity || !AaVideoBridge.aaSessionLive) return
        app = from.applicationContext
        until = 0L
        main.removeCallbacks(back)
        resultsUntil = System.nanoTime() / 1_000_000 + RESULTS_MS
        Dashboard.stepAsideForSearch(from)
        main.removeCallbacks(openResults)
        main.postDelayed(openResults, RESULTS_AFTER_MS)
    }
    private var resultsUntil = 0L
    private val resultsWait get() = resultsUntil > System.nanoTime() / 1_000_000
    private val openResults = Runnable {
        val ctx = app ?: return@Runnable
        if (resultsWait && allowed(ctx) && !inFront) showResults(ctx)
    }
    private fun showResults(ctx: Context) {
        try { ctx.startActivity(HudViewActivity.results(ctx)) } catch (e: Exception) { LogBus.log("[NAV] can't show the results: ${e.javaClass.simpleName}") }
    }
    /** The results are in front. */
    fun resultsShown() {
        resultsUntil = 0L
        main.removeCallbacks(openResults)
    }

    /** The phone won't stay on Google Maps, if it goes there from [from]: Android Auto guides, also while the bike is still on its way. */
    fun willReturn(from: Context): Boolean = from is Activity && on(from) && AaVideoBridge.pipeline != null

    fun onGuidance() {
        if (!waiting() || oldRoute) return
        main.removeCallbacks(back)
        main.postDelayed(back, AFTER_GUIDANCE_MS)
    }

    /** The old route ended: the new one will say when it is on. */
    fun onGuidanceStopped() { oldRoute = false; if (waiting() && NextTurn.enabled && !AaVideoBridge.aaSessionLive) main.removeCallbacks(back) }

    private fun waiting() = until > System.nanoTime() / 1_000_000

    private val back = Runnable {
        val ctx = app ?: return@Runnable
        if (!waiting() || inFront) { until = 0L; return@Runnable }
        until = 0L
        if (ctx.getSystemService(PowerManager::class.java)?.isInteractive != true) return@Runnable
        if (!allowed(ctx)) { missed = true; return@Runnable }
        try {
            ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        } catch (e: Exception) { LogBus.log("[NAV] can't come back to the front: ${e.javaClass.simpleName}") }
        main.postDelayed({
            blocked = !inFront
            LogBus.log(if (inFront) "[NAV] the app is in front again" else "[NAV] the phone didn't let the app come to the front")
        }, 1_500L)
    }

    /** Any screen of the app is in front: the rider is back already, and may go on to another app from here. */
    fun cameBack() {
        until = 0L
        main.removeCallbacks(back)
    }

    fun paused() { inFront = false }

    /** The place that was tapped, until the rider is back from the settings. */
    private var goOn: (() -> Unit)? = null
    private var goOnUntil = 0L
    private const val GO_ON_MS = 3 * 60_000L

    /**
     * Before the first place goes to Google Maps: asks for the permission to come back. True if it asks; [then] sends the
     * place, once the rider has answered.
     */
    fun askFirst(activity: Activity, then: () -> Unit): Boolean {
        if (!willReturn(activity) || allowed(activity) || prefs(activity).getBoolean(KEY_ASKED, false)) return false
        ask(activity, KEY_ASKED, R.string.back_ask, NavLauncher.overlayPermissionIntent(activity), notNow = then) {
            goOn = then
            goOnUntil = System.nanoTime() / 1_000_000 + GO_ON_MS
        }
        return true
    }

    /** Of the main screen. */
    fun resumed(activity: Activity) {
        inFront = true
        if (resultsWait) { resultsShown(); showResults(activity); return }
        goOn?.let {
            goOn = null
            if (System.nanoTime() / 1_000_000 < goOnUntil) main.post { if (!activity.isDestroyed) it() }
        }
        val p = prefs(activity)
        if (missed && !allowed(activity)) {
            missed = false
            if (!p.getBoolean(KEY_ASKED, false)) ask(activity, KEY_ASKED, R.string.back_ask, NavLauncher.overlayPermissionIntent(activity))
        } else if (blocked) {
            blocked = false
            if (Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true) && !p.getBoolean(KEY_ASKED_XIAOMI, false)) ask(activity, KEY_ASKED_XIAOMI, R.string.back_ask_xiaomi, xiaomi(activity))
        }
    }

    private fun xiaomi(ctx: Context) = Intent("miui.intent.action.APP_PERM_EDITOR")
        .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
        .putExtra("extra_pkgname", ctx.packageName)

    private fun ask(activity: Activity, key: String, text: Int, where: Intent, notNow: () -> Unit = {}, allow: () -> Unit = {}) {
        prefs(activity).edit().putBoolean(key, true).apply()
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.back_title)
            .setMessage(text)
            .setPositiveButton(R.string.back_allow) { _, _ -> allow(); open(activity, where) }
            .setNegativeButton(R.string.back_not_now) { _, _ -> notNow() }
            .show()
    }

    fun open(activity: Activity, where: Intent) {
        try { activity.startActivity(where) } catch (_: Exception) {
            android.widget.Toast.makeText(activity, R.string.setup_overlay_permission_failed, android.widget.Toast.LENGTH_LONG).show()
        }
    }
}
