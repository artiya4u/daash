// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package cx.exc.daash

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Joins the bike's hotspot using WifiNetworkSpecifier (no system Wi-Fi config required).
 *
 * The system shows a dialog asking the user to accept the network. After acceptance, the
 * resulting Network object is process-bound so our TCP sockets and mDNS lookups go through
 * the bike's interface (which has no internet — that's fine). Once the SSID has been approved,
 * Android re-satisfies the request without prompting again, so re-joins are silent.
 *
 * ## Auto-rejoin on loss (bike power-cycle)
 * A [WifiNetworkSpecifier] request is *terminal* on loss: when the bike is switched off its hotspot
 * disappears and the framework won't re-satisfy the old request on its own. So if the network drops
 * while a session is still active, we re-issue the request (with backoff) until the bike's AP comes
 * back. The FIRST acquisition drives the normal start-up; every subsequent one is a re-acquire that
 * restarts the bike link on the fresh network via [BikeLink.onWifiReacquired] (fresh IP + rebound
 * server sockets + fresh probe). Without this, stopping and restarting the bike left the app probing
 * a dead interface and needed several manual Stop→Connect cycles to recover.
 */
object BikeWifi {
    private var cm: ConnectivityManager? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var request: (() -> NetworkRequest)? = null

    /** The channel each bike was last on, in MHz. */
    private fun channels(ctx: Context) = ctx.applicationContext.getSharedPreferences("bike_wifi", Context.MODE_PRIVATE)
    private fun channelKey(ssid: String) = "mhz_" + ssid.hashCode().toString(16)
    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null

    var currentNetwork: Network? = null
        private set

    @Volatile private var active = false
    /** Trying to get onto the bike's Wi-Fi. */
    val looking: Boolean get() = active && currentNetwork == null
    @Volatile private var firstDelivered = false
    private var rejoinAttempts = 0
    /** When the bike's Wi-Fi was last lost (or the join started); 0 while we're on it. */
    @Volatile private var downSince = 0L

    /**
     * Called (main thread) when the bike hasn't been seen for [GIVE_UP_AFTER_MS]: the rider switched
     * it off and walked away. Set by the app to stop everything; without it we just stop rejoining.
     * Before (≤ v2 test builds) we retried forever: 494 joins in one night with the bike off.
     */
    @Volatile var onGiveUp: ((Context) -> Unit)? = null
    const val GIVE_UP_AFTER_MS = 20 * 60_000L
    private var ssid: String = ""
    private var onAvailableCb: ((Network) -> Unit)? = null
    private var onLostCb: (() -> Unit)? = null
    private var logCb: ((String) -> Unit)? = null

    // Watch for the bike's AP until the rider taps Stop (leave()): a stopped bike may be off for a
    // while, and re-issuing the (approved, silent) request is cheap. Backoff grows then caps so we
    // don't hammer the framework while parked.
    //
    // The FIRST re-request after a drop is near-instant: at home the phone races to re-join a saved
    // network the moment the bike's AP blips, and if we don't re-grab the bike AP fast the dash's
    // EasyConn times out ("device is not on the network") and needs a manual restart. Grabbing it back
    // immediately keeps us on the bike's network long enough for the dash to reconnect on its own.
    private const val REJOIN_FAST_MS = 300L
    private const val REJOIN_EAGER_MS = 500L
    private const val REJOIN_BASE_MS = 2500L
    private const val REJOIN_MAX_MS = 15000L
    /** After a failed *first* join (picker canceled / timed out), wait before re-prompting. */
    private const val FIRST_JOIN_RETRY_MS = 4_000L
    /**
     * Must be passed to [ConnectivityManager.requestNetwork]. Without a timeout the request can
     * wait forever after the bike AP dies — none of onAvailable/onLost/onUnavailable fire — so
     * ignition-cycle reconnect stalls until the rider toggles something. open-cflink hit 7+ min
     * hangs without this.
     *
     * First acquisition needs a long window: Android shows a "choose a device" dialog and if we
     * time out while it's open the system says "The app canceled the request to choose a device."
     * Silent re-joins (already approved) can stay short.
     */
    private const val FIRST_JOIN_TIMEOUT_MS = 90_000
    private const val REJOIN_TIMEOUT_MS = 12_000
    private const val STUCK_AFTER = 3
    @Volatile private var requestedAt = 0L
    private var quickFailures = 0

    fun join(
        context: Context,
        ssid: String,
        psk: String,
        onAvailable: (Network) -> Unit,
        onLost: () -> Unit,
        log: (String) -> Unit,
        /** Also probe for the SSID by name (Wi‑Fi Direct dashes whose network rarely shows in scans). */
        hidden: Boolean = false,
    ) {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        // Tear down any previous session's callback first.
        handler.removeCallbacksAndMessages(null)
        callback?.let { try { cm.unregisterNetworkCallback(it) } catch (_: Exception) {} }

        this.appContext = context.applicationContext
        this.cm = cm
        this.ssid = ssid
        this.onAvailableCb = onAvailable
        this.onLostCb = onLost
        this.logCb = log
        this.active = true
        this.firstDelivered = false
        this.rejoinAttempts = 0
        this.quickFailures = 0
        this.downSince = android.os.SystemClock.elapsedRealtime()

        // Built for each try: the bike's channel is known after the first.
        request = {
            val specifier = WifiNetworkSpecifier.Builder()
                .setSsid(ssid)
                .apply {
                    // No password = an open network (a Wi‑Fi Direct dash's group seen open in the scan).
                    if (psk.isNotEmpty()) setWpa2Passphrase(psk)
                    if (hidden) setIsHiddenSsid(true)
                    // Looked at first, before all the others: that is much quicker.
                    val mhz = channels(context).getInt(channelKey(ssid), 0)
                    if (mhz > 0 && android.os.Build.VERSION.SDK_INT >= 34) setPreferredChannelsFrequenciesMhz(intArrayOf(mhz))
                }
                .build()
            NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifier)
                .build()
        }

        log("requesting Wi-Fi join: $ssid …${if (hidden) " (also probing for it by name)" else ""}")
        // First join of a session: Android may show "<app> wants to connect to <bike>". Say so in
        // our own words first — the most common failure was riders not tapping Connect there.
        val app = context.applicationContext
        handler.post {
            try {
                android.widget.Toast.makeText(app, app.getString(R.string.wifi_picker_hint, ssid), android.widget.Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
            }
        }
        // Allowed before: Android has no question to put on the screen that a new request would take away.
        allowed = BikeMemory.winningTransport(context, ssid) == "AP"
        question = WifiAsk.Question()
        requests = 0
        wouldShow = inFront
        registerCallback()
        lookForBike()
    }

    // ── finding it. Android looks at the bike's channel (0.1 s), then everywhere (5 s), and then rests for the remainder of a
    // request, even if the bike's Wi-Fi comes on just then. A new request starts it looking again.

    private var allowed = false
    /** Android can forget that it was allowed, and doesn't tell: these are the signs that its question is on the screen. */
    private var question = WifiAsk.Question()
    private var requests = 0
    @Volatile private var inFront = false
    /** The first request was made with the app in front: had Android a question, it would have covered it (see [onAppPaused]). */
    private var wouldShow = false

    /** The app went behind something. */
    fun onAppPaused() {
        inFront = false
        if (looking && question.paused(requests, SystemClock.elapsedRealtime() - requestedAt, allowed || firstDelivered))
            logCb?.invoke("[wifi] Android seems to be asking about the bike — leaving its question up")
    }

    /** In front again: the question was answered, or it was something else. Not joining a little later: look on as before. */
    fun onAppResumed() {
        inFront = true
        if (!looking || !question.up) return
        val cb = callback ?: return
        handler.postDelayed({
            val wm = appContext?.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (callback === cb && looking && wm != null && !joiningBike(wm) && !seenSince(wm, requestedAt)) {
                question = WifiAsk.Question()
                registerCallback()
            }
        }, 3_000L)
    }

    private fun seenSince(wm: WifiManager, ms: Long): Boolean = try {
        wm.scanResults.any { it.SSID.equals(ssid, ignoreCase = true) && it.timestamp > ms * 1000L }
    } catch (_: Exception) { false }

    /** While [cb]'s request is on: asks anew every [WifiAsk.EVERY_MS], unless the phone is joining already. */
    private fun keepAsking(cb: ConnectivityManager.NetworkCallback) {
        val ctx = appContext ?: return
        val wm = ctx.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        fun check() {
            // Refused: scheduleRejoin waits until the bike is seen, and asks then.
            if (callback !== cb || !looking || refusedAt > 0L) return
            val now = SystemClock.elapsedRealtime()
            if (question.up || !WifiAsk.anew(allowed || firstDelivered || wouldShow, now - downSince)) return
            val joining = joiningBike(wm)
            val seen = seenSince(wm, requestedAt)
            if (question.look(seen, joining, now)) {
                logCb?.invoke("[wifi] the bike is there but isn't joined: Android may be asking — leaving its question up")
                // This request may end too soon for an answer: one that lasts, and is not asked anew.
                if (firstDelivered) registerCallback()
                return
            }
            if (joining || seen) handler.postDelayed(::check, 500L) else registerCallback()
        }
        handler.postDelayed(::check, WifiAsk.EVERY_MS)
    }

    /** Until the first join: tells the rider that it looks by itself, and notes in the log when the bike's Wi-Fi shows up. */
    private fun lookForBike() {
        val ctx = appContext ?: return
        val wm = ctx.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        val startUs = SystemClock.elapsedRealtime() * 1000L
        var second = 0
        var seen = false
        fun tick() {
            if (!active || firstDelivered || second > 90) return
            try {
                if (!seen) wm.scanResults.firstOrNull { it.SSID.equals(ssid, ignoreCase = true) && it.timestamp > startUs }?.let {
                    seen = true
                    logCb?.invoke("[wifi] the bike's Wi-Fi is on the air, seen after ${second}s (${it.frequency}MHz, ${it.level}dBm)")
                }
                val accept = ctx.getString(R.string.conn_detail_wifi_picker)
                val plain = ConnectionState.detail.isBlank() || ConnectionState.detail == BikeMemory.lastBikeName(ctx) || ConnectionState.detail == accept
                val looks = ctx.getString(R.string.conn_wifi_looking)
                if (question.up) {
                    // What to do about it, in place of "it joins by itself".
                    if (ConnectionState.phase.busy && ConnectionState.detail != accept) ConnectionState.set(ConnectionState.phase, accept)
                } else if (allowed && ConnectionState.phase.busy) {
                    if (second >= 30 && !seen && (plain || ConnectionState.detail == looks)) {
                        ConnectionState.set(ConnectionState.phase, ctx.getString(R.string.conn_detail_bike_wifi_not_found))
                    } else if (second in 3 until 30 && plain) ConnectionState.set(ConnectionState.phase, looks)
                }
            } catch (e: Exception) {
                logCb?.invoke("[wifi] can't look for the bike: ${e.javaClass.simpleName}")
                return
            }
            second++
            handler.postDelayed(::tick, 1_000L)
        }
        handler.post(::tick)
    }

    /** The phone is on its way into some Wi-Fi, or on the bike's: asking again would cancel that. */
    @Suppress("DEPRECATION")
    private fun joiningBike(wm: WifiManager): Boolean {
        val info = wm.connectionInfo ?: return false
        return info.ssid?.trim('"').equals(ssid, ignoreCase = true) || info.supplicantState in JOINING
    }
    private val JOINING = setOf(
        android.net.wifi.SupplicantState.AUTHENTICATING, android.net.wifi.SupplicantState.ASSOCIATING, android.net.wifi.SupplicantState.ASSOCIATED,
        android.net.wifi.SupplicantState.FOUR_WAY_HANDSHAKE, android.net.wifi.SupplicantState.GROUP_HANDSHAKE,
    )

    /**
     * Mode switches (AA↔Map↔Mirror) must keep bike Wi‑Fi and only rebuild PXC.
     * If we're already process-bound to [ssid], fire [onAvailable] immediately — do not
     * unregister/re-request (that added multi-second stalls and "already running" races).
     */
    fun reuseOrJoin(
        context: Context,
        ssid: String,
        psk: String,
        onAvailable: (Network) -> Unit,
        onLost: () -> Unit,
        log: (String) -> Unit,
        hidden: Boolean = false,
    ) {
        val net = currentNetwork
        if (active && net != null && this.ssid.equals(ssid, ignoreCase = true)) {
            this.onAvailableCb = onAvailable
            this.onLostCb = onLost
            this.logCb = log
            log("Wi-Fi already joined: $ssid — skipping re-join (mode switch)")
            onAvailable(net)
            return
        }
        join(context, ssid, psk, onAvailable, onLost, log, hidden)
    }

    private fun registerCallback() {
        val cm = cm ?: return
        val req = request?.invoke() ?: return
        callback?.let { try { cm.unregisterNetworkCallback(it) } catch (_: Exception) {} }

        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                currentNetwork = network
                AndroidAutoService.onBikeWifiChanged()
                // Do not bindProcessToNetwork here. Binding the process to the bike AP removes
                // the 127.0.0.1 route (AaReceiver.connectLoopback). That dropped AA ~500ms after
                // a successful handshake on DIRECT-go-CFMOTO / 800NK before video went steady.
                // [BikeLink] / [EasyConnProber] call [rebindProcessToBike] when PXC actually starts.
                AppHttp.ensureCellularUplink()
                rejoinAttempts = 0
                downSince = 0L
                question = WifiAsk.Question()
                logLinkOnce(network)
                appContext?.let { c ->   // found: no longer looking
                    if (intArrayOf(R.string.conn_wifi_looking, R.string.conn_detail_bike_wifi_not_found, R.string.conn_detail_wifi_picker).any { c.getString(it) == ConnectionState.detail }) ConnectionState.set(ConnectionState.phase, BikeMemory.lastBikeName(c).orEmpty())
                }
                if (!firstDelivered) {
                    firstDelivered = true
                    logCb?.invoke("Wi-Fi joined: $ssid (network=$network, bind deferred until AA video)")
                    onAvailableCb?.invoke(network)
                } else {
                    logCb?.invoke("Wi-Fi re-acquired: $ssid — restarting bike link on fresh network")
                    BikeLink.onWifiReacquired(network)
                }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                // Band/RSSI logged once per join from onAvailable path via logLinkOnce.
            }

            override fun onLost(network: Network) {
                logCb?.invoke("Wi-Fi lost: $network")
                if (downSince == 0L) downSince = android.os.SystemClock.elapsedRealtime()
                refusedAt = 0L
                currentNetwork = null
                AndroidAutoService.onBikeWifiChanged()   // it couldn't be found again with the locks held
                linkLogged = false
                // Drop the process bind immediately. Leaving it pinned to a dead Network causes
                // ENONET on loopback binds (AA :5288) and probes until the rider taps Stop.
                unbindProcess()
                onLostCb?.invoke()
                if (active) scheduleRejoin()
            }

            override fun onUnavailable() {
                val tookMs = android.os.SystemClock.elapsedRealtime() - requestedAt
                logCb?.invoke("Wi-Fi join unavailable after ${tookMs / 1000}s (bike off, out of range, declined, or no answer) — will retry")
                refusedAt = if ((allowed || firstDelivered) && !question.up && WifiAsk.refused(tookMs)) SystemClock.elapsedRealtime() else 0L
                if (!firstDelivered) try {
                    val ctx = appContext
                    val inRange = if (ctx != null) isSsidInRange(ctx, ssid) else null
                    when {
                        ctx == null -> {}
                        inRange == false -> {
                            logCb?.invoke("[WIFI] bike Wi‑Fi $ssid not in a fresh scan — bike off / dash not on the phone screen?")
                            ConnectionState.set(Phase.ERROR, ctx.getString(R.string.conn_detail_bike_wifi_not_found))
                        }
                        // The whole wait went by: Android's own question was left open.
                        tookMs > FIRST_JOIN_TIMEOUT_MS * 2 / 3 -> ConnectionState.set(Phase.ERROR, ctx.getString(R.string.conn_detail_wifi_picker))
                        // It is there but doesn't let the phone in (25 Dec 2026: a phone whose Wi‑Fi was stuck until restarted).
                        // Only when a scan really saw the bike: "unknown" (null) is most often a bike that is off or far away.
                        ++quickFailures >= STUCK_AFTER -> {
                            logCb?.invoke("[WIFI] $quickFailures failures in a row, bike's Wi‑Fi ${if (inRange == true) "in range" else "not seen"}")
                            val advice = if (inRange == true) R.string.conn_wifi_stuck else R.string.conn_detail_bike_wifi_not_found
                            ConnectionState.set(Phase.JOINING_WIFI, ctx.getString(advice))
                        }
                    }
                } catch (_: Exception) {
                }
                // Join timed out with no live Network — make sure we aren't still pinned to a
                // previous dead bike AP (resume / auto-connect path).
                if (currentNetwork == null) unbindProcess()
                if (active) scheduleRejoin()
            }
        }
        callback = cb
        // Timeout is mandatory — see FIRST_JOIN_TIMEOUT_MS / REJOIN_TIMEOUT_MS.
        val timeoutMs = if (firstDelivered && !question.up) REJOIN_TIMEOUT_MS else FIRST_JOIN_TIMEOUT_MS
        if (!firstDelivered && !allowed) {
            logCb?.invoke(
                "→ approve the phone's Wi‑Fi / device picker if it appears " +
                    "(do not leave it open past ${FIRST_JOIN_TIMEOUT_MS / 1000}s)",
            )
        }
        requestedAt = android.os.SystemClock.elapsedRealtime()
        refusedAt = 0L
        requests++
        cm.requestNetwork(req, cb, timeoutMs)
        keepAsking(cb)
    }

    @Volatile private var linkLogged = false

    private fun logLinkOnce(network: Network) {
        if (linkLogged) return
        val cm = this.cm ?: return
        try {
            val caps = cm.getNetworkCapabilities(network) ?: return
            val info = caps.transportInfo as? android.net.wifi.WifiInfo ?: return
            linkLogged = true
            val mhz = info.frequency
            if (mhz > 0) appContext?.let { channels(it).edit().putInt(channelKey(ssid), mhz).apply() }
            val band = if (mhz in 2400..2500) "2.4GHz — SHARED WITH BLUETOOTH" else "${mhz / 1000}GHz"
            logCb?.invoke(
                "[wifi] link: ${mhz}MHz ($band), rssi=${info.rssi}dBm, " +
                    "tx=${info.txLinkSpeedMbps}Mbps, rx=${info.rxLinkSpeedMbps}Mbps",
            )
        } catch (_: Exception) {
        }
    }

    /** When Android last tried a bike that wasn't there any more; 0 if it didn't. */
    private var refusedAt = 0L

    private fun scheduleRejoin() {
        if (!active) return
        val down = downSince
        if (down > 0L && android.os.SystemClock.elapsedRealtime() - down > GIVE_UP_AFTER_MS) {
            giveUp()
            return
        }
        rejoinAttempts++
        // Before the first successful join, never use the near-instant retry — that cancels the
        // system device picker mid-tap ("app canceled the request to choose a device").
        // After firstDelivered, first attempt is near-instant to beat home-Wi‑Fi / dash timeout.
        val delay = when {
            !firstDelivered || question.up -> FIRST_JOIN_RETRY_MS
            rejoinAttempts <= 1 -> REJOIN_FAST_MS
            // Just switched off, at a light or for fuel: nearly always looking, so it is back soon after the bike is.
            down > 0L && SystemClock.elapsedRealtime() - down < WifiAsk.EAGER_FOR_MS -> REJOIN_EAGER_MS
            else -> minOf(REJOIN_BASE_MS * (rejoinAttempts - 1), REJOIN_MAX_MS)
        }
        val refused = refusedAt
        val wm = if (refused > 0L) appContext?.getSystemService(Context.WIFI_SERVICE) as? WifiManager else null
        if (wm != null) {
            logCb?.invoke("[wifi] the bike didn't answer — asking again once it is seen")
            var scanned = 0L
            fun wait() {
                if (!active || refusedAt != refused) return
                val now = SystemClock.elapsedRealtime()
                if (!WifiAsk.hold(now - refused, seenSince(wm, refused))) return askAgain()
                if (now - scanned >= WifiAsk.SCAN_EVERY_MS) {
                    scanned = now
                    @Suppress("DEPRECATION") try { wm.startScan() } catch (_: Exception) {}
                }
                handler.postDelayed(::wait, REJOIN_EAGER_MS)
            }
            handler.postDelayed(::wait, delay)
        } else handler.postDelayed(::askAgain, delay)
    }

    private fun askAgain() {
        if (!active) return
        logCb?.invoke("re-requesting bike Wi-Fi (attempt $rejoinAttempts) …")
        // Don't stomp the WAITING_FOR_BIKE state the service sets once AA is parked.
        if (ConnectionState.phase != Phase.WAITING_FOR_BIKE) {
            // Before the first join nothing was lost: it is still connecting, and any advice stays up.
            if (!firstDelivered) ConnectionState.set(Phase.JOINING_WIFI, ConnectionState.detail)
            else ConnectionState.set(Phase.RECONNECTING, str(R.string.conn_waiting_wifi))
        }
        registerCallback()
    }

    private fun giveUp() {
        val ctx = appContext ?: return
        logCb?.invoke(
            "[WIFI] bike not seen for ${GIVE_UP_AFTER_MS / 60_000} min ($rejoinAttempts tries) — " +
                "stopping to save battery; tap Connect when you're back on the bike",
        )
        val hook = onGiveUp
        if (hook != null) {
            handler.post { try { hook(ctx) } catch (_: Exception) {} }
        } else {
            leave(ctx) { logCb?.invoke(it) }
            ConnectionState.set(Phase.STOPPED, "")
        }
    }

    /**
     * Best-effort "is the bike's hotspot nearby?" check for auto-connect. Deliberately biased toward
     * `null` ("unknown → try anyway"): a false "not in range" is worse than a wasted connect attempt.
     *  - `true`  : the SSID is in a fresh Wi-Fi scan (or we're already on it) → connect.
     *  - `false` : we have FRESH scan results and the SSID is not among them → the bike really is away.
     *  - `null`  : we can't be sure (Wi-Fi off, no location permission, empty/stale scan cache) →
     *              the caller should attempt anyway.
     *
     * Reads cached scan results and only trusts "absent" when at least one result is recent (Android
     * throttles active scans, so a stale cache must not be read as "bike gone"). Also fires a
     * best-effort [WifiManager.startScan] to refresh the cache for the next check.
     */
    fun isSsidInRange(context: Context, ssid: String, refresh: Boolean = true): Boolean? {
        if (ssid.isBlank()) return null
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return null
        if (!wm.isWifiEnabled) return null
        val fine = context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!fine) return null

        // Already associated with the bike's AP counts as in range.
        val connected = wm.connectionInfo?.ssid?.trim('"')
        if (connected != null && connected.equals(ssid, ignoreCase = true)) return true

        val results = try { wm.scanResults } catch (_: SecurityException) { null } ?: return null
        // Refresh for next time (throttled/deprecated — failures are fine).
if (refresh) try { wm.startScan() } catch (_: Exception) {}
        if (results.isEmpty()) return null

        // ScanResult.timestamp is microseconds since boot when the AP was last seen.
        val nowUs = SystemClock.elapsedRealtime() * 1000L
        val fresh = results.filter { it.timestamp > 0 && nowUs - it.timestamp < FRESH_SCAN_US }
        if (fresh.any { it.SSID?.equals(ssid, ignoreCase = true) == true }) return true
        if (results.any { it.SSID?.equals(ssid, ignoreCase = true) == true }) return true
        // Not found: only a confident "no" if we actually have fresh evidence; else unknown.
        return if (fresh.isNotEmpty()) false else null
    }

    private const val FRESH_SCAN_US = 30_000_000L  // 30s

    /**
     * End the session Wi-Fi: full teardown, or [park] (stay associated) when the rider
     * enabled Setup → keep bike Wi-Fi after disconnect.
     */
    fun releaseSession(context: Context, log: (String) -> Unit) {
        if (AppSettings.keepWifiAfterDisconnect(context)) {
            park(context, log)
            BikeWifiP2p.park(log)
        } else {
            leave(context, log)
            BikeWifiP2p.stop(log)
        }
    }

    /**
     * Keep the SoftAP association (callback stays registered) but unbind the process so
     * cellular / maps work. Some dashes forget the clock the moment the group drops.
     */
    fun park(context: Context, log: (String) -> Unit) {
        val cm = this.cm ?: (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
        unbindProcess(cm)
        log("Wi-Fi kept after disconnect (dash clock) — process unbound, SoftAP still associated")
    }

    fun leave(context: Context, log: (String) -> Unit) {
        active = false
        handler.removeCallbacksAndMessages(null)
        val cm = this.cm ?: (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
        callback?.let {
            try { cm.unregisterNetworkCallback(it) } catch (_: Exception) {}
        }
        callback = null
        refusedAt = 0L
        firstDelivered = false
        linkLogged = false
        unbindProcess(cm)
        currentNetwork = null
        log("Wi-Fi released")
    }

    /**
     * Clear process→Network binding so loopback / cellular sockets work again.
     * Safe to call when already unbound. Used after bike Wi‑Fi loss and before AA :5288 bind.
     */
    fun unbindProcess(cmIn: ConnectivityManager? = null, context: Context? = null) {
        val cm = cmIn
            ?: this.cm
            ?: context?.applicationContext
                ?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        try {
            cm.bindProcessToNetwork(null)
        } catch (_: Exception) {
        }
    }

    /**
     * If we aren't on a live bike [Network], ensure the process isn't stuck on a stale bind
     * (ENONET on ServerSocket / localhost). No-op when [currentNetwork] is set.
     */
    fun unbindIfNoBikeNetwork(context: Context) {
        if (currentNetwork != null) return
        unbindProcess(context = context)
    }

    /**
     * Re-assert process→bike-network binding. VPNs (PCAPdroid, commercial clients, Always-on VPN)
     * often steal the default route after we join; without this, outbound probes can leave via the
     * tunnel even though [currentNetwork] is still the bike AP.
     */
    fun rebindProcessToBike(context: Context): Boolean {
        val n = currentNetwork ?: return false
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return try {
            cm.bindProcessToNetwork(n)
            if (maps > 0) { mapHandler.removeCallbacks(backToMap); mapHandler.postDelayed(backToMap, 5_000L) }
            true
        } catch (_: Exception) {
            false
        }
    }

    // ── Google's maps in the app load from inside it, so with the process bound to the bike they would ask the bike, which has
    // no internet. The links to the bike don't need the binding: each of their sockets is on the bike's network by itself.

    @Volatile private var maps = 0
    /** Its own: [join] and [leave] clear the other one. */
    private val mapHandler = Handler(Looper.getMainLooper())
    private var boundBefore = false

    /** A map opens (main thread). Closed again with [mapClosed]. */
    fun mapOpened(context: Context) {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (maps++ == 0) boundBefore = cm.boundNetworkForProcess != null
        if (currentNetwork == null) return
        AppHttp.ensureCellularUplink()
        unbindProcess(cm)
        LogBus.log("[NET] a map is open — loading it over the internet, not the bike's Wi-Fi")
    }

    fun mapClosed(context: Context) {
        maps = (maps - 1).coerceAtLeast(0)
        if (maps == 0 && boundBefore && currentNetwork != null) rebindProcessToBike(context)
    }

    /** A link to the bike being set up binds the process: its listening sockets need that. After it, back to the internet. */
    private val backToMap = Runnable {
        if (maps > 0) { boundBefore = true; unbindProcess() }
    }

    /**
     * True if a **live internet-capable** VPN network is present. Idle/leftover `TRANSPORT_VPN`
     * interfaces (OEM Secure Wi‑Fi stubs, parked clients) used to trip false "VPN blocking" errors
     * whenever a bike probe timed out for any reason — including while Maps was starting.
     *
     * Kill-switches still surface via [isVpnBindBlocked] / [testBikeSocketBind] (EPERM).
     */
    fun isVpnActive(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return try {
            cm.allNetworks.any { n ->
                val caps = cm.getNetworkCapabilities(n) ?: return@any false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
        } catch (_: Exception) {
            false
        }
    }

    /** Short description of VPN networks for Logs (empty when none). */
    fun vpnNetworksSummary(context: Context): String {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return try {
            cm.allNetworks.mapNotNull { n ->
                val caps = cm.getNetworkCapabilities(n) ?: return@mapNotNull null
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@mapNotNull null
                val inet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                val vali = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                "vpn(internet=$inet,validated=$vali)"
            }.joinToString(", ")
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * Always-on VPN with "Block connections without VPN" returns EPERM from
     * [Network.bindSocket] / [Network.getSocketFactory] — the app cannot pin traffic to bike Wi-Fi.
     *
     * Requires a **live internet VPN** ([isVpnActive]): bare EPERM / "Operation not permitted"
     * also shows up when the bike [Network] is stale after Map↔AA toggles or a Wi‑Fi blip, and that
     * must not pop the kill-switch dialog.
     */
    fun isVpnBindBlocked(context: Context, error: Throwable?): Boolean {
        if (error == null || !isVpnActive(context)) return false
        var t: Throwable? = error
        while (t != null) {
            val m = t.message ?: ""
            if (m.contains("EPERM", ignoreCase = true) ||
                m.contains("Operation not permitted", ignoreCase = true)
            ) {
                return true
            }
            t = t.cause
        }
        return false
    }

    /**
     * Quick check: can we create a socket on the bike [Network]? Returns null if OK, else the error.
     * Call after join when a VPN may be in lockdown mode.
     */
    fun testBikeSocketBind(context: Context): Exception? {
        val n = currentNetwork ?: return null
        rebindProcessToBike(context)
        return try {
            n.socketFactory.createSocket().close()
            null
        } catch (e1: Exception) {
            if (isVpnBindBlocked(context, e1)) return e1
            try {
                val s = java.net.Socket()
                n.bindSocket(s)
                s.close()
                null
            } catch (e2: Exception) {
                e2
            }
        }
    }
}

/** When to put the request for the bike's Wi-Fi to Android anew. */
internal object WifiAsk {
    /** Android's look at the bike's channel and then everywhere takes 5 s. */
    const val EVERY_MS = 5_300L

    /**
     * Android goes by scans of up to 30 s ago: a bike that was just switched off is still in them. It then tries it four times, fails
     * at once, and the phone may show "Incorrect Wi-Fi password" for each (27 December 2026: 60 of them, long after Stop).
     */
    const val SCAN_KEPT_MS = 30_000L
    /** Android allows an app four scans in two minutes. */
    const val SCAN_EVERY_MS = 10_000L
    /** A request that ended after [tookMs] was refused: with nobody there Android goes on looking until the time is up. */
    fun refused(tookMs: Long) = tookMs < 3_000L
    /** Not to ask again yet, [sinceMs] after it was refused. */
    fun hold(sinceMs: Long, seenSince: Boolean) = !seenSince && sinceMs < SCAN_KEPT_MS
    /** After that the bike is parked, and it should cost less. */
    const val EAGER_FOR_MS = 5 * 60_000L

    /** Not for a bike that may not be [allowed]: Android may be showing its question. */
    fun anew(allowed: Boolean, lookingForMs: Long): Boolean = allowed && lookingForMs in 0 until EAGER_FOR_MS

    /** Whether Android's "connect to this device?" is on the screen. A new request would take it away before the rider answers. */
    class Question {
        var up = false
            private set
        private var unjoinedSince = 0L

        /**
         * The app was paused [afterMs] after request number [request]. The question opens at once; Android Auto takes 3 s. For a
         * bike that [allowed] before, only after the first: later it is far more likely the rider leaving the app.
         */
        fun paused(request: Int, afterMs: Long, allowed: Boolean): Boolean {
            if (!up && (request == 1 || !allowed) && afterMs in 0..OPENS_WITHIN_MS) { up = true; return true }
            return false
        }

        /** An allowed bike is joined as soon as it is seen. True once, when it has been [seen] a while and isn't being joined. */
        fun look(seen: Boolean, joining: Boolean, nowMs: Long): Boolean {
            if (!seen || joining) { unjoinedSince = 0L; return false }
            if (unjoinedSince == 0L) unjoinedSince = nowMs
            if (up || nowMs - unjoinedSince < UNJOINED_MS) return false
            up = true
            return true
        }

        private companion object {
            const val OPENS_WITHIN_MS = 1_500L
            const val UNJOINED_MS = 2_000L
        }
    }
}
