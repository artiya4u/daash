// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package cx.exc.daash

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import cx.exc.daash.aa.AaReceiver

/**
 * Foreground service that hosts the Android Auto receiver end-to-end (M4):
 *   VideoPipeline (H.264 encoder, external-source mode) + AaReceiver (loopback AAP receiver).
 *
 * Running as a foreground service with a partial wake lock keeps the whole decode→encode→PXC
 * chain alive while the phone is backgrounded or the screen is locked. The encoder's input
 * Surface is published to [AaVideoBridge] so [EasyConnProber] streams the re-encoded Android
 * Auto video to the bike dash.
 */
class AndroidAutoService : Service() {

    private var pipeline: VideoPipeline? = null
    private var receiver: AaReceiver? = null
    private var mediaButtons: MediaButtonBridge? = null
    private var wakeLock: PowerManager.WakeLock? = null
    // Wi-Fi locks that keep the bike link fast for the whole streaming session (see [acquireWifiLocks]).
    // Two are held on purpose: LOW_LATENCY only engages while the app is foreground AND the screen is
    // on, but riders are told to ride with the screen OFF — so HIGH_PERF (which holds regardless of
    // screen state) is the workhorse that keeps Wi-Fi out of power-save while pocketed, and LOW_LATENCY
    // adds extra latency reduction when the Dash view is open / riding screen-on.
    private var wifiLockLowLatency: WifiManager.WifiLock? = null
    private var wifiLockHighPerf: WifiManager.WifiLock? = null
    private val watchdogHandler = Handler(Looper.getMainLooper())
    private var lastRecoveryAt = 0L

    // Adaptive video tuning (PowerMode.SMOOTH): thermal + link-driven bitrate/fps, run each watchdog tick.
    private val adaptive by lazy { AdaptiveVideoController(applicationContext, LogBus::log) }

    // Hybrid reconnect supervisor state (see tickReconnectSupervisor / parkAa / doResume).
    @Volatile private var aaParked = false          // AA torn down to save battery while bike is gone
    @Volatile private var sawStream = false         // we reached STREAMING at least once this session
    @Volatile private var resumeSteadyReached = false
    private var wifiDownSince = 0L
    private var watchdogStarted = false
    private var lastTickAt = 0L

    /** The notification asks to unlock the phone ([syncUnlockHint]). */
    private var unlockHint = false
    private val screenWatch = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = syncUnlockHint()
    }
    private var screenWatched = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        active = this
        when (intent?.action) {
            // Notification "Stop" — same full teardown as the main screen's Stop button.
            ACTION_STOP -> {
                LogBus.log("[AA] Stop tapped from notification")
                fullTeardown()
                return START_NOT_STICKY
            }
        }
        // Sticky/null-action restarts (Intent FLAG_FROM_BACKGROUND) must not claim the microphone
        // FGS type — targetSdk 36 throws and AMS crash-loops the service.
        val stickyRestart = intent == null || (flags and START_FLAG_REDELIVERY) != 0 ||
            (intent.flags and Intent.FLAG_FROM_BACKGROUND) != 0
        if (intent == null) {
            // v2.3 (22 Oct 2026 log): after the process died mid-ride, Android restarted this service on
            // its own. The receiver came up and Android Auto went live, but nothing joins the bike from
            // here (that is MainActivity's flow) — and the running service then blocked auto-connect and
            // the Bluetooth trigger ("session already running"). A restart with no session: just go.
            LogBus.log("[AA] restarted by Android after the app closed — no session to resume, stopping (auto-connect / Bluetooth trigger take over)")
            try { tryStartAsForeground(allowMicrophone = false) } catch (_: Exception) {}
            if (active === this) active = null
            stopSelf()
            return START_NOT_STICKY
        }
        if (!tryStartAsForeground(allowMicrophone = !stickyRestart)) {
            return START_NOT_STICKY
        }
        startReceiver()
        startWatchdog()
        isRunning = true
        watchScreen()
        return START_STICKY
    }

    /**
     * Auto-recovery watchdog. Every [WATCHDOG_TICK_MS] it checks the bike link and, if enabled:
     *  - STREAMING but no frames for [STALL_MS] → the dash stopped pulling (half-open link / stall):
     *    force a clean reconnect (drops sockets → the prober re-probes).
     *  - ERROR (reconnect budget spent) → periodically re-arm so a bike back in range re-links itself.
     * A cooldown between actions stops it from thrashing. The rider can disable it in Setup.
     */
    private fun startWatchdog() {
        if (watchdogStarted) return
        watchdogStarted = true
        watchdogHandler.postDelayed(object : Runnable {
            override fun run() {
                if (!isRunning) return
                val now = android.os.SystemClock.elapsedRealtime()
                val gap = now - lastTickAt
                if (lastTickAt > 0L && !aaParked && gap > WATCHDOG_TICK_MS * 3) LogBus.log("[AA] the phone suspended the app for about ${gap / 1000}s")
                lastTickAt = now
                syncUnlockHint()
                try { syncWifiLocks() } catch (_: Exception) {}
                try { tickReconnectSupervisor() } catch (_: Exception) {}
                try { tickWatchdog() } catch (_: Exception) {}
                try { adaptive.onTick(pipeline, linked = ConnectionState.phase !in UNLINKED) } catch (_: Exception) {}
                try { tickTripLogging() } catch (_: Exception) {}
                try { Dashboard.tick(this@AndroidAutoService) } catch (_: Exception) {}
                try { AaPace.tick(this@AndroidAutoService) } catch (_: Exception) {}
                try { PowerLog.tick(this@AndroidAutoService) } catch (_: Exception) {}
                watchdogHandler.postDelayed(this, WATCHDOG_TICK_MS)
            }
        }, WATCHDOG_TICK_MS)
    }

    private fun watchScreen() {
        if (!screenWatched) try {
            registerReceiver(screenWatch, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            })
            screenWatched = true
        } catch (e: Exception) { LogBus.log("[AA] can't follow the screen: ${e.javaClass.simpleName}") }
        syncUnlockHint()
    }

    /**
     * Locked while Android Auto is still starting: some phones suspend the app just then (28 December 2026, a Xiaomi: 87 s, until it was
     * unlocked with the app on the screen). It can't say so any more by then, so it does as soon as the phone is locked. Silently:
     * mostly it goes on by itself.
     */
    private fun syncUnlockHint() {
        val want = receiver != null && !aaParked && !AaVideoBridge.aaDecoding && ConnectionState.phase.busy && locked()
        if (want == unlockHint) return
        updateNotification(getString(if (want) R.string.notif_unlock_title else R.string.notif_aa_title),
            getString(if (want) R.string.notif_unlock else R.string.notif_aa_receiving))
        unlockHint = want
        if (want) LogBus.log("[AA] the phone is locked while Android Auto starts — the notification asks to unlock it")
    }

    private fun locked(): Boolean = try {
        getSystemService(PowerManager::class.java)?.isInteractive == false ||
            getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
    } catch (_: Exception) { false }

    /**
     * Auto-log the ride while AA is streaming (see [TripAutoLog]).
     * A transient RECONNECTING blip with the map still up is left alone so one ride isn't split.
     */
    private fun tickTripLogging() {
        TripAutoLog.sync(this)
        SpeedVolume.sync(this)
        RideSession.sync(this)
        // Save the log to disk every ~30 s while riding: if Android kills the process after the
        // ride (app in the background), the ride's log survives for Share Logs.
        if (++persistTicks % 6 == 0) try { CrashGuard.persistSessionAsync(this) } catch (_: Exception) {}
    }
    private var persistTicks = 0

    private fun tickWatchdog() {
        if (!AppSettings.autoRecovery(this)) return
        val prober = BikeLink.prober ?: return
        if (!prober.isRunning) return
        val now = System.currentTimeMillis()
        when {
            ConnectionState.phase == Phase.STREAMING &&
                prober.msSinceLastFrame() > STALL_MS &&
                now - lastRecoveryAt > ACTION_COOLDOWN_MS -> {
                LogBus.log("[watchdog] streaming stalled (${prober.msSinceLastFrame()}ms, no frames) — recovering")
                lastRecoveryAt = now
                prober.forceReconnect()
            }
            ConnectionState.phase == Phase.ERROR &&
                now - lastRecoveryAt > ERROR_COOLDOWN_MS -> {
                lastRecoveryAt = now
                prober.rearmFromError()
            }
        }
    }

    /**
     * Hybrid reconnect supervisor (the "stop AA + watch for the bike" behaviour).
     *
     * While Wi-Fi is up, brief drops are handled by the fast paths ([EasyConnProber] re-probe and
     * [BikeLink.onWifiReacquired]) — AA stays live for an instant resume. But if the bike's Wi-Fi has
     * been gone for [GRACE_MS] (rider stopped/parked the bike), we **park** AA: tear down the live
     * transcode to save battery/heat and let [BikeWifi] keep watching for the AP. When the AP returns
     * ([BikeWifi] re-acquires the network → [requestResume]) we rebuild AA and reconnect.
     */
    private fun tickReconnectSupervisor() {
        if (ConnectionState.phase == Phase.STREAMING) sawStream = true
        if (!AppSettings.autoRecovery(this)) return
        if (!isRunning || aaParked || !sawStream) return
        // Only park for a real Wi-Fi outage — a dash-only drop with Wi-Fi still up is the prober's job.
        val apConnected = BikeWifi.currentNetwork != null
        val p2pConnected = BikeWifiP2p.isConnected
        // Phone-hotspot dashes (Zontes 125M) are neither on the bike's AP nor on P2P: the dash joins
        // our own hotspot. Frames still reaching the dash mean the link is alive, whatever the
        // transport — without this the 125M was parked 3 min into every ride (20 Oct 2026 log).
        val liveLink = BikeLink.prober?.let { it.isRunning && it.msSinceLastFrame() < LIVE_LINK_MS } == true
        if (!bikeTransportConnected(apConnected, p2pConnected, liveLink)) {
            val now = System.currentTimeMillis()
            if (wifiDownSince == 0L) {
                wifiDownSince = now
                LogBus.log("[AA] bike transport unavailable (ap=$apConnected p2p=$p2pConnected) — starting grace")
            }
            else if (now - wifiDownSince > GRACE_MS) parkAa()
        } else {
            if (wifiDownSince != 0L) {
                LogBus.log("[AA] bike transport recovered (ap=$apConnected p2p=$p2pConnected)")
            }
            wifiDownSince = 0L
        }
    }

    /**
     * Tear AA down after the grace window so a parked/stopped bike doesn't cook the phone. Keeps the
     * foreground service alive (so [BikeWifi]'s network callback keeps watching for the AP) but drops
     * the wake lock so the phone can doze. Resumed by [doResume] when the bike's Wi-Fi comes back.
     */
    /** Stop the AA receiver + transcode (and any futile probing) but keep the service alive. */
    private fun tearDownAaKeepService() {
        AaVideoBridge.onSteadyVideo = null
        try { TripAutoLog.sync(this) } catch (_: Exception) {}
        try { SpeedVolume.sync(this) } catch (_: Exception) {}
        try { RideSession.sync(this) } catch (_: Exception) {}
        try { CrashGuard.persistSessionAsync(this) } catch (_: Exception) {}
        try { BikeLink.prober?.stop() } catch (_: Exception) {}
        try { mediaButtons?.stop() } catch (_: Exception) {}
        mediaButtons = null
        try { ExternalControl.stop(applicationContext) } catch (_: Exception) {}
        try { receiver?.stop() } catch (_: Exception) {}
        receiver = null
        AaVideoBridge.pipeline = null
        try { pipeline?.stop() } catch (_: Exception) {}
        pipeline = null
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        releaseWifiLocks()   // parked: let the radio idle again while we wait for the bike
    }

    private fun parkAa() {
        if (aaParked) return
        aaParked = true
        LogBus.log("[AA] bike Wi-Fi gone > ${GRACE_MS / 1000}s — parking Android Auto to save battery; watching for the bike")
        ConnectionState.set(Phase.WAITING_FOR_BIKE, str(R.string.conn_carries_on))
        tearDownAaKeepService()
        updateNotification(
            str(R.string.notif_waiting_bike),
            str(R.string.notif_paused),
        )
    }

    /**
     * The bike's Wi-Fi is back — rebuild the AA pipeline and reconnect. Re-triggering Google Android
     * Auto uses `startActivity`, which Android 12+ restricts from the background, so this is a
     * best-effort auto-resume; if AA doesn't come up in time we re-park (to keep battery low) and post
     * a tap-to-resume notification — [MainActivity] then finishes from the foreground (BAL-safe).
     */
    private fun doResume() {
        if (!aaParked) return
        aaParked = false
        wifiDownSince = 0L
        resumeSteadyReached = false
        LogBus.log("[AA] bike Wi-Fi back — resuming Android Auto (auto attempt)")
        // Reset the trailing detail (the park set it to "will resume…") back to the bike name so it
        // doesn't linger onto STREAMING as "Connected … — will resume when the bike is back".
        ConnectionState.set(Phase.STARTING_AA, BikeMemory.lastBikeName(applicationContext) ?: "")
        reacquireLocks()
        updateNotification(getString(R.string.notif_aa_title), getString(R.string.notif_aa_reconnecting))

        startReceiver()
        if (receiver == null) { resumeFailedFallback(); return }

        BikeLink.beginHandoff(this)
        AaVideoBridge.onSteadyVideo = {
            AaVideoBridge.onSteadyVideo = null
            resumeSteadyReached = true
            ConnectionState.set(Phase.AA_VIDEO_LIVE)
            LogBus.log("→ Android Auto video is live (resume)")
            BikeLink.markAaVideoSteady()
        }
        BikeLink.markWifiReady(BikeWifi.currentNetwork)
        cx.exc.daash.aa.AaSelfMode.trigger(applicationContext, log = LogBus::log)

        // If AA can't self-start from the background (BAL), retry once then hand off to the foreground.
        watchdogHandler.postDelayed({
            if (!isRunning || aaParked || resumeSteadyReached) return@postDelayed
            LogBus.log("[AA] resume: no AA video yet — re-triggering self-mode once")
            cx.exc.daash.aa.AaSelfMode.trigger(applicationContext, log = LogBus::log)
            watchdogHandler.postDelayed({
                if (!isRunning || aaParked || resumeSteadyReached) return@postDelayed
                resumeFailedFallback()
            }, RESUME_STEADY_TIMEOUT_MS)
        }, RESUME_STEADY_TIMEOUT_MS)
    }

    /** Background AA relaunch was blocked — park again (battery) and prompt the rider to tap to resume. */
    private fun resumeFailedFallback() {
        if (!isRunning || resumeSteadyReached) return
        aaParked = true
        LogBus.log("[AA] background AA relaunch blocked — parking + prompting tap-to-resume")
        ConnectionState.set(Phase.WAITING_FOR_BIKE, str(R.string.conn_tap_carry_on))
        tearDownAaKeepService()
        postResumeFallbackNotification()
    }

    /** (Re)acquire every lock the streaming session needs to stay alive backgrounded / screen-off. */
    private fun reacquireLocks() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OpenCfMoto:AndroidAuto")
                    .apply { setReferenceCounted(false) }
            }
            if (wakeLock?.isHeld != true) wakeLock?.acquire(4 * 60 * 60 * 1000L)
        } catch (_: Exception) {}
        syncWifiLocks()
    }

    /**
     * The Wi-Fi locks only while we are on the bike's Wi-Fi. On any other, such as the one at home, low latency stops Android
     * from scanning, so it could never find the bike (27 December 2026: 64 scans in a row failed, with the bike next to it).
     */
    private fun syncWifiLocks() {
        val live = BikeLink.prober?.let { it.isRunning && it.msSinceLastFrame() < LIVE_LINK_MS } == true
        val p2p = BikeWifiP2p.isConnected
        if (!aaParked && (p2p || !BikeWifi.looking) && bikeTransportConnected(BikeWifi.currentNetwork != null, p2p, live)) acquireWifiLocks()
        else releaseWifiLocks()
    }

    /**
     * Hold Wi-Fi locks so the bike link doesn't drop into power-save mid-ride. A streaming session is
     * real-time video over the bike AP with the phone screen off — exactly when Android would otherwise
     * park the radio between beacons and add latency/jitter. HIGH_PERF keeps Wi-Fi awake regardless of
     * screen state (the screen-off case); LOW_LATENCY additionally cuts latency while foreground +
     * screen-on. Both are safe no-ops when Wi-Fi isn't the active transport. Released on park/stop so a
     * parked bike lets the radio idle again. Only from [syncWifiLocks].
     */
    private fun acquireWifiLocks() {
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            if (wifiLockLowLatency == null) {
                wifiLockLowLatency = wm.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "OpenCfMoto:LowLatency",
                ).apply { setReferenceCounted(false) }
            }
            if (wifiLockHighPerf == null) {
                @Suppress("DEPRECATION") // deprecated but still the reliable screen-off, no-power-save mode
                val mode = WifiManager.WIFI_MODE_FULL_HIGH_PERF
                wifiLockHighPerf = wm.createWifiLock(mode, "OpenCfMoto:HighPerf")
                    .apply { setReferenceCounted(false) }
            }
            var acquired = false
            if (wifiLockLowLatency?.isHeld != true) { wifiLockLowLatency?.acquire(); acquired = true }
            if (wifiLockHighPerf?.isHeld != true) { wifiLockHighPerf?.acquire(); acquired = true }
            if (acquired) LogBus.log("[AA] Wi-Fi locks held (high-perf + low-latency) — keeping the bike link hot")
        } catch (_: Exception) {}
    }

    private fun releaseWifiLocks() {
        if (wifiLockLowLatency?.isHeld == true) LogBus.log("[AA] Wi-Fi locks released — Android can scan again")
        try { if (wifiLockLowLatency?.isHeld == true) wifiLockLowLatency?.release() } catch (_: Exception) {}
        try { if (wifiLockHighPerf?.isHeld == true) wifiLockHighPerf?.release() } catch (_: Exception) {}
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.notif_aa_channel), NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    /** Content intent → open MainActivity; [resume] adds the flag that makes it re-project on open. */
    private fun buildNotification(title: String, text: String, resume: Boolean): Notification {
        val open = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (resume) putExtra(EXTRA_RESUME, true)
        }
        val pi = PendingIntent.getActivity(this, if (resume) 1 else 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stopIntent = Intent(this, AndroidAutoService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(this, 2, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setVisibility(Notification.VISIBILITY_PUBLIC)   // it says nothing private, and is read on a locked phone
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pi)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_stop), getString(R.string.main_stop), stopPi,
                ).build(),
            )
            .build()
    }

    private fun updateNotification(title: String, text: String, resume: Boolean = false) {
        unlockHint = false
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(title, text, resume))
        } catch (_: Exception) {}
    }

    /** Guaranteed BAL-safe resume path: prompt the rider to tap; [MainActivity] then re-projects. */
    private fun postResumeFallbackNotification() {
        LogBus.log("[AA] auto-resume couldn't relaunch Android Auto in the background — prompting to tap")
        val hint = if (!SetupHelper.canAutoResume(this))
            str(R.string.notif_resume_overlay)
        else
            getString(R.string.notif_tap_resume)
        updateNotification(getString(R.string.notif_bike_reconnected), hint, resume = true)
    }

    /**
     * Promote to a typed FGS. Prefer the richest type the process is allowed to claim; never call
     * bare [startForeground] on API 29+ (that inherits all manifest types, including microphone,
     * and crashes sticky restarts when mic isn't eligible).
     *
     * @param allowMicrophone include mic type when RECORD_AUDIO is granted (skip on sticky/bg restart)
     * @return false if every typed attempt failed — caller should [stopSelf] + START_NOT_STICKY
     */
    fun updateForegroundType(allowMicrophone: Boolean = true): Boolean {
        unlockHint = false
        val notification = buildNotification(
            getString(R.string.notif_aa_title),
            getString(R.string.notif_aa_receiving),
            resume = false,
        )
        val hasLocation = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hasMicrophone = allowMicrophone &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification)
            return true
        }

        // Ladder: richest → safest. Each step is try/caught so a mic/location denial can't kill the process.
        val candidates = ArrayList<Int>(3)
        var rich = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (hasLocation) rich = rich or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if (hasMicrophone && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            rich = rich or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        candidates.add(rich)
        if (hasMicrophone && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            var noMic = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (hasLocation) noMic = noMic or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            if (noMic != rich) candidates.add(noMic)
        }
        if (hasLocation) {
            candidates.add(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }
        // Always end with connectedDevice-only.
        if (candidates.last() != ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) {
            candidates.add(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }

        var lastError: Exception? = null
        for (fgType in candidates.distinct()) {
            try {
                startForeground(NOTIF_ID, notification, fgType)
                LogBus.log("[AA] foreground service type updated (fgType=$fgType, mic=$hasMicrophone)")
                return true
            } catch (e: Exception) {
                lastError = e
                LogBus.log("[AA] startForeground($fgType) failed: $e")
            }
        }
        LogBus.log("[AA] startForeground exhausted typed ladder — last: $lastError")
        return false
    }

    /** @return false if FGS promote failed (service should stop, not stick). */
    private fun tryStartAsForeground(allowMicrophone: Boolean): Boolean {
        ensureChannel()
        if (!updateForegroundType(allowMicrophone)) {
            LogBus.log("[AA] cannot start foreground service — stopping (won't sticky-loop)")
            try { stopSelf() } catch (_: Exception) {}
            return false
        }
        reacquireLocks()
        LogBus.log("[AA] foreground service up (wake lock held)")
        return true
    }

    /** Re-promote with mic when the rider/session is clearly foreground-eligible (AA live). */
    fun upgradeForegroundForMicrophone() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        updateForegroundType(allowMicrophone = true)
    }

    private fun startReceiver() {
        if (receiver != null) { LogBus.log("[AA] receiver already started"); return }
        try {
            // Resume/Connect after a park: process may still be pinned to a dead bike Network.
            BikeWifi.unbindIfNoBikeNetwork(applicationContext)
            // Compositor mode: the AA decoder renders into the compositor's input surface; the
            // compositor letterboxes it into the bike's canvas (encoder created later, sized to the
            // bike's REQ_CONFIG_CAPTURE dims — see EasyConnProber / VideoPipeline.configureBikeCanvas).
            val vp = VideoPipeline(applicationContext, 0, 0, LogBus::log, compositor = true)
            vp.start()
            val surface = vp.decoderInputSurface()
            if (surface == null) {
                LogBus.log("[AA] compositor input surface null — cannot start receiver")
                vp.stop()
                stopSelf()
                return
            }
            pipeline = vp
            AaVideoBridge.pipeline = vp
            adaptive.reset()   // fresh session: start adaptation from the user's target
            receiver = AaReceiver(applicationContext, surface, LogBus::log).also {
                it.onSessionEnded = { userExit -> onAaSessionEnded(userExit) }
                it.start()
            }
            // Capture the bike's handlebar buttons (Bluetooth AVRCP) → AA / Map navigation.
            ensureMediaButtons()
        } catch (e: Exception) {
            LogBus.log("[AA] receiver start failed: $e")
            stopSelf()
        }
    }

    /** Keep AVRCP capture alive for AA and for Map (same ButtonMap presets). */
    private fun ensureMediaButtons() {
        if (mediaButtons != null) return
        if (!canCaptureHandlebarButtons()) {
            LogBus.log("[BTN] skipped — Bluetooth off or no Nearby/BLUETOOTH_CONNECT (no focus/volume hijack)")
            return
        }
        mediaButtons = MediaButtonBridge(applicationContext, LogBus::log).also { it.start() }
        try { ExternalControl.start(applicationContext) } catch (e: Exception) { LogBus.log("[EXT] start failed: $e") }
    }

    /** Handlebar bridge needs BT on + CONNECT (API 31+); otherwise it fights phone media for nothing. */
    private fun canCaptureHandlebarButtons(): Boolean {
        if (!BluetoothHelper.hasConnectPermission(applicationContext)) return false
        return try {
            val mgr = getSystemService(BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
            mgr?.adapter?.isEnabled == true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * The Android Auto session ended. If the rider tapped Exit in AA ([userExit]), fully stop
     * projection — otherwise the bike keeps pulling the compositor's last frame and the dash freezes
     * on a stale image while the app still looks "connected". A transient drop is left alone so the
     * receiver can accept a reconnect. Runs on the main thread to avoid tearing down from the AAP
     * poll thread that just fired this callback.
     */
    private fun onAaSessionEnded(userExit: Boolean) {
        if (!userExit) {
            // We closed it ourselves, to save battery: [doResume] starts it when the bike is back.
            if (aaParked) return
            LogBus.log("[AA] session dropped — receiver still listening for reconnect")
            if (BikeLink.takeAaDropRetry()) {
                LogBus.log("[AA] re-triggering self-mode after handshake drop")
                try {
                    cx.exc.daash.aa.AaSelfMode.trigger(this, log = LogBus::log)
                } catch (e: Exception) {
                    LogBus.log("[AA] drop re-trigger failed: $e")
                }
                return
            }
            val n = BikeLink.takeAaLiveDropRetry()
            if (n > 0) {
                LogBus.log("[AA] Android Auto dropped while the dash is linked — bringing it back (try $n/3)")
                watchdogHandler.postDelayed({
                    if (aaParked || ConnectionState.phase == Phase.STOPPED) return@postDelayed
                    try {
                        cx.exc.daash.aa.AaSelfMode.trigger(this, log = LogBus::log)
                    } catch (e: Exception) {
                        LogBus.log("[AA] live re-trigger failed: $e")
                    }
                }, 1500L * n)
            }
            return
        }
        LogBus.log("[AA] user exited Android Auto — stopping projection to the dash")
        watchdogHandler.post { fullTeardown() }
    }

    /**
     * Drop the whole projection: stop the bike link (dash stops pulling the compositor's last frame,
     * so no frozen image), leave the bike Wi-Fi, mark STOPPED, and stop the service (which tears down
     * the receiver, pipeline, and wake lock in [onDestroy]). Mirrors [MainActivity]'s Stop path so the
     * notification Stop action behaves the same. Used by explicit Stop / Connect-Stop / AA-exit /
     * notification ACTION_STOP — not by swiping the app away ([onTaskRemoved] keeps the HUD streaming).
     */
    private fun fullTeardown() {
        AaVideoBridge.onSteadyVideo = null
        try { BikeLink.prober?.stop() } catch (_: Exception) {}
        try { ProjectionHolder.projection?.stop() } catch (_: Exception) {}
        ProjectionHolder.projection = null
        try { ProjectionService.stop(applicationContext) } catch (_: Exception) {}
        try { BikeWifi.releaseSession(applicationContext, LogBus::log) } catch (_: Exception) {}
        ConnectionState.set(Phase.STOPPED, "")
        // Bank the trip; onDestroy syncs again.
        try { TripAutoLog.sync(this) } catch (_: Exception) {}
        try { SpeedVolume.sync(this) } catch (_: Exception) {}
        try { RideSession.sync(this) } catch (_: Exception) {}
        stopSelf()   // onDestroy tears down the receiver, pipeline, and wake lock
    }

    /**
     * App task removed (swipe from recents / leave to launcher). Keep the FGS + wake locks +
     * video pipeline running so the bike HUD map keeps streaming until the rider taps Stop.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        LogBus.log("[AA] app task removed — keeping projection / FGS alive for bike HUD")
        reacquireLocks()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        aaParked = false
        if (active === this) active = null
        if (screenWatched) try { unregisterReceiver(screenWatch) } catch (_: Exception) {}
        screenWatched = false
        watchdogHandler.removeCallbacksAndMessages(null)
        try { PowerLog.flush() } catch (_: Exception) {}
        AaPace.stop()
        try { TripAutoLog.sync(this) } catch (_: Exception) {}
        try { SpeedVolume.sync(this) } catch (_: Exception) {}
        try { RideSession.sync(this) } catch (_: Exception) {}
        try { mediaButtons?.stop() } catch (_: Exception) {}
        mediaButtons = null
        try { receiver?.stop() } catch (_: Exception) {}
        receiver = null
        AaVideoBridge.pipeline = null
        try { pipeline?.stop() } catch (_: Exception) {}
        pipeline = null
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
        releaseWifiLocks()
        wifiLockLowLatency = null
        wifiLockHighPerf = null
        LogBus.log("[AA] foreground service stopped")
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 2
        private const val CHANNEL_ID = "opencfmoto_androidauto"

        // Watchdog cadence / thresholds.
        private const val WATCHDOG_TICK_MS = 5_000L
        private const val STALL_MS = 8_000L            // no frames this long while STREAMING = stalled
        private const val ACTION_COOLDOWN_MS = 20_000L // min gap between forced reconnects
        private val UNLINKED = setOf(Phase.RECONNECTING, Phase.JOINING_WIFI, Phase.ERROR)
        private const val ERROR_COOLDOWN_MS = 20_000L  // min gap between re-arm attempts after ERROR
        private const val GRACE_MS = 180_000L          // SoftAP blinks; 60s was parking mid-ride
        private const val RESUME_STEADY_TIMEOUT_MS = 12_000L // wait for AA video before falling back

        internal fun bikeTransportConnected(apConnected: Boolean, p2pConnected: Boolean, liveLink: Boolean = false): Boolean =
            apConnected || p2pConnected || liveLink

        /** Frames sent to the dash this recently count as a live bike link (see the supervisor). */
        internal const val LIVE_LINK_MS = 15_000L

        /** Intent extra: MainActivity should re-project on open (BAL-safe resume after a park). */
        const val EXTRA_RESUME = "cx.exc.daash.RESUME_PROJECTION"

        @Volatile var isRunning = false
            private set

        // Running instance, so the Wi-Fi layer can ask a parked service to resume without an Intent.
        @Volatile private var active: AndroidAutoService? = null

        /** True while AA is parked (torn down, waiting for the bike's Wi-Fi to return). */
        val isParked: Boolean get() = active?.aaParked == true
        /** The bike's Wi-Fi came or went. */
        fun onBikeWifiChanged() { active?.syncWifiLocks() }

        /**
         * Running, not parked, yet no connect flow behind it (phase IDLE / STOPPED): a left-over service.
         * Auto-connect and the Bluetooth trigger must not treat it as "already connected".
         */
        val isOrphan: Boolean get() = isRunning && !isParked &&
            (ConnectionState.phase == Phase.IDLE || ConnectionState.phase == Phase.STOPPED)

        /** Ask a parked service to rebuild AA and reconnect (called by [BikeWifi] on AP re-acquire). */
        fun requestResume() {
            val svc = active ?: return
            svc.watchdogHandler.post { svc.doResume() }
        }

        /**
         * The foreground ([MainActivity]) is taking over the resume (it will rebuild AA itself), so drop
         * the parked flag and reacquire the locks — otherwise the supervisor/Wi-Fi hooks would fight
         * the foreground path.
         */
        fun notifyForegroundResuming() {
            active?.let { it.aaParked = false; it.wifiDownSince = 0L; it.reacquireLocks() }
        }

        fun updateForegroundType() {
            active?.updateForegroundType(allowMicrophone = true)
        }

        fun upgradeForegroundForMicrophone() {
            active?.upgradeForegroundForMicrophone()
        }

        const val ACTION_STOP = "cx.exc.daash.ACTION_STOP_AA"

        /** A start request younger than this may not have reached startForeground() yet. */
        private const val START_GRACE_MS = 2_500L
        @Volatile private var lastStartRequestMs = 0L
        private var pendingStop: Runnable? = null
        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }   // lazy: unit tests have no looper

        fun start(ctx: Context) {
            // A fresh start cancels any stop that was deferred (e.g. the teardown of a mode switch).
            pendingStop?.let { mainHandler.removeCallbacks(it); pendingStop = null }
            lastStartRequestMs = android.os.SystemClock.elapsedRealtime()
            val i = Intent(ctx, AndroidAutoService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i)
            else ctx.startService(i)
        }

        /**
         * Stopping a service whose startForegroundService() hasn't reached startForeground() yet makes
         * Android kill the whole app (ForegroundServiceDidNotStartInTimeException, seen 21 Oct when the
         * Bluetooth trigger and a stop crossed 100 ms apart). So a stop that arrives right after a start
         * waits until the service has had time to go foreground.
         */
        fun stop(ctx: Context) {
            val app = ctx.applicationContext
            val since = android.os.SystemClock.elapsedRealtime() - lastStartRequestMs
            if (!isRunning && since in 0 until START_GRACE_MS) {
                LogBus.log("[AA] stop requested ${since} ms after start — waiting for the service to go foreground")
                pendingStop?.let { mainHandler.removeCallbacks(it) }
                val r = Runnable {
                    pendingStop = null
                    try { app.stopService(Intent(app, AndroidAutoService::class.java)) } catch (_: Exception) {}
                }
                pendingStop = r
                mainHandler.postDelayed(r, START_GRACE_MS - since + 300)
                return
            }
            app.stopService(Intent(app, AndroidAutoService::class.java))
        }
    }
}
