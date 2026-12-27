// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package cx.exc.daash

import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.core.view.doOnLayout
import androidx.annotation.StringRes
import androidx.annotation.DrawableRes
import androidx.lifecycle.Lifecycle
import android.widget.LinearLayout
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.radiobutton.MaterialRadioButton
import java.text.SimpleDateFormat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (RemotePad.consume(this, event)) return true
        return super.dispatchKeyEvent(event)
    }

    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private lateinit var statusView: TextView
    private lateinit var statusIcon: android.widget.ImageView
    private lateinit var statusProgress: View
    private lateinit var bikeView: TextView
    private lateinit var connectBtn: Button
    private lateinit var prober: EasyConnProber
    private val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    /** True when the pending QR scan should kick off the Android Auto flow (vs the mirror path). */
    private var pendingAaStart = false
    /** Guards the "close the official CFMoto app" prompt so it shows once per error, not every redraw. */
    private var rivalPromptShown = false
    /** Guards the VPN kill-switch prompt so it shows once per error, not every redraw. */
    private var vpnPromptShown = false

    private val scanLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val raw = result.data?.getStringExtra(QrScanActivity.RESULT_QR)
        if (result.resultCode != RESULT_OK || raw == null) {
            log("QR scan cancelled")
            return@registerForActivityResult
        }
        log("QR code: ${if (LogBus.includeSecrets) raw else LogRedactor.qrShape(raw)}")
        val qr = QrData.parse(raw)
        if (qr == null) {
            val hint = QrData.parseFailureHint(raw)
            log("QR parse FAILED — missing ssid/pwd?" + (hint?.let { " ($it)" } ?: ""))
            Toast.makeText(
                this,
                hint ?: getString(R.string.main_invalid_qr),
                Toast.LENGTH_LONG,
            ).show()
            return@registerForActivityResult
        }
        log(
            "QR parsed: ssid=${qr.ssid} mac=${qr.mac} action=${qr.action} " +
                "(ap=${qr.supportsAp}, p2p=${qr.supportsP2p}, hotspot=${qr.supportsPhoneHotspot}) " +
                "modelId=${qr.modelId} sn=${qr.sn}"
        )
        // Remember this bike so the next ride is a one-tap reconnect (skips the scan entirely).
        BikeMemory.save(this, raw, qr)
        refreshBikeLabel()
        // v2.3: which bike is it? (once per bike; names it and applies known screen setups)
        BikePicker.maybeAsk(this, raw) { refreshBikeLabel() }

        if (pendingAaStart) {
            pendingAaStart = false
            startAaFlow(qr)
        } else {
            // Mirror path (screen projection already armed): connect straight away.
            applyProfile(qr)
            MirrorOrientationLock.apply(this)
            ConnectionState.set(Phase.MIRRORING, BikeMemory.lastBikeName(this) ?: qr.ssid)
            joinWifi(qr, gateOnAaSteady = false)
            // Same as startMirrorLink: single-app capture needs the shared app visible.
            moveTaskToBack(true)
            Toast.makeText(
                this,
                getString(R.string.main_mirror_leave_shared_app),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    /** Pick the bike profile from the QR up front — it drives the Android Auto resolution/orientation,
     *  which must be set before AA starts. CLIENT_INFO refines it later during the PXC handshake. */
    private fun applyProfile(qr: QrData) {
        AppSettings.applyToHolder(this)
        BikeProfileHolder.active = BikeProfiles.selectByQr(qr, this)
        DashMemory.setLastDashTouch(this, BikeProfileHolder.advertisesScreenTouch)
        val userOverride = VideoPrefs.resolutionOverride(this, BikeProfileHolder.active)
        // In AUTO mode, if a previous session revealed this dash is a different orientation than the
        // profile assumes, flip AA to match. Learned from the dash's REQ_CONFIG_CAPTURE (see DashMemory).
        val autoGeo = if (userOverride == null) DashMemory.specFor(this, qr.ssid, BikeProfileHolder.active) else null
        BikeProfileHolder.aaVideoOverride = userOverride ?: autoGeo
        val spec = BikeProfileHolder.aaVideo
        BikeProfileHolder.aaContentMargins = VideoPrefs.aaMarginsFor(this, spec, qr.ssid)
        val aspectMode = VideoPrefs.matchAspectMode(this)
        val aspectNote = BikeProfileHolder.aaContentMargins.let { m ->
            when {
                m.any -> " [match-aspect ${aspectMode.name}: margins ${m.marginW}x${m.marginH}]"
                aspectMode == MatchAspectMode.OFF -> " [match-aspect OFF]"
                VideoPrefs.detectedPanelSize(this) == null -> " [match-aspect: waiting for panel size]"
                else -> " [match-aspect ${aspectMode.name}: margins 0]"
            }
        }
        val note = when {
            userOverride != null -> " (override: ${VideoPrefs.resolution(this).label})"
            autoGeo != null -> " (auto-orientation from last connect)"
            else -> ""
        }
        val touchNote = when {
            BikeProfileHolder.forceNonTouch -> " [Disable touchscreen ON — focus/knob AA]"
            BikeProfileHolder.forceTouch -> " [Force touchscreen ON — touch AA]"
            else -> ""
        }
        val ov = BikeProfileHolder.profileOverride
        val ovNote = if (ov != ProfileOverride.AUTO) " [profile override: ${ov.shortLabel}]" else ""
        log("→ bike profile (QR ssid=${qr.ssid} modelId=${qr.modelId}): ${BikeProfileHolder.active.name} " +
            "→ AA ${spec.width}x${spec.height} @${spec.dpi}dpi$note$touchNote$ovNote$aspectNote")
    }

    /**
     * Stop the current dash projection so the next mode can open a clean PXC session.
     * Keeps bike Wi‑Fi (fast re-probe). Optionally preserves an armed Map session / mirror token.
     */
    private fun tearDownForModeSwitch(clearMirror: Boolean) {
        log("→ mode switch: stop previous projection (keep Wi‑Fi)")
        Dashboard.reset()
        try { AaVideoBridge.onSteadyVideo = null } catch (_: Exception) {}
        AaVideoBridge.pipeline = null
        AaVideoBridge.touchSink = null
        AaVideoBridge.keySink = null
        AaVideoBridge.scrollSink = null
        AaVideoBridge.previewTouchSink = null
        AaVideoBridge.nightSink = null
        try { AndroidAutoService.stop(this) } catch (e: Exception) { log("AA stop: $e") }
        try { BikeLink.prober?.stop() } catch (e: Exception) { log("prober stop: $e") }
        try {
            if (::prober.isInitialized && BikeLink.prober !== prober) prober.stop()
        } catch (_: Exception) {}
        if (clearMirror) {
            ProjectionHolder.projection?.let { try { it.stop() } catch (_: Exception) {} }
            ProjectionHolder.projection = null
            try { ProjectionService.stop(this) } catch (_: Exception) {}
            MirrorOrientationLock.clear(this)
        }
        BikeLink.beginHandoff(this)
    }

    /** Start the Android Auto → bike projection for [qr]. Shared by the one-tap Connect reconnect
     *  and a fresh scan, so both paths behave identically. */
    private fun startAaFlow(qr: QrData) {
        connectStartedAt = android.os.SystemClock.elapsedRealtime()
        try {
            if (!WifiGate.ensureEnabledOrPrompt(this)) {
                pendingAaQr = qr
                return
            }
            // AA Connect needs Nearby + Bluetooth so HUR (START_WIRELESS_PROJECTION) can run when
            // WirelessStartupActivity is a no-op (common on AA 16.4+/17.4+). Mirror/Map unchanged.
            if (!ensureNearbyBtForAaConnect()) {
                pendingAaQr = qr
                return
            }
            if (!ensureMicForAaConnect()) {
                pendingAaQr = qr
                return
            }
            if (!ensureLocalNetworkForConnect()) {
                pendingAaQr = qr
                return
            }
            pendingAaQr = null
            husOpened = false
            HeadUnitServer.forget()
            BikeWatchService.stop(this)
            // Map / Mirror / stale PXC must die first — half-switches leave framesSent=0.
            tearDownForModeSwitch(clearMirror = true)
            applyProfile(qr)
            val bikeName = BikeMemory.lastBikeName(this) ?: qr.ssid
            ConnectionState.set(Phase.STARTING_AA, bikeName)
            log("→ starting Android Auto receiver (loopback self-mode). Ensure Android Auto is installed & set up.")

            // Parallel startup: the two slow steps (AA reaching steady video, and the user accepting the
            // bike Wi-Fi dialog) now overlap. [BikeLink] gates the actual bike probe until BOTH complete,
            // so the bike is never contacted before AA has frames to serve. These callbacks fire against
            // process-global state (applicationContext + BikeLink.prober), NOT this activity: launching
            // Google AA can destroy/recreate MainActivity mid-startup and the hand-off must still finish.
            BikeLink.beginHandoff(this)
            AaVideoBridge.onSteadyVideo = {
                AaVideoBridge.onSteadyVideo = null
                ConnectionState.set(Phase.AA_VIDEO_LIVE)
                LogBus.log("→ Android Auto video is live")
                AndroidAutoService.upgradeForegroundForMicrophone()
                BikeLink.markAaVideoSteady()
            }
            AndroidAutoService.start(this)
            // Trigger Google AA to project from the FOREGROUND activity (background-activity-launch
            // safe on Android 12+/15), after giving the service's :5288 server time to bind.
            // AA 16.4+/17.4+ often need the broadcast fallbacks; retry once if video never arrives
            // (common when the first WirelessStartupReceiver is ignored).
            ui.postDelayed({
                try {
                    cx.exc.daash.aa.AaSelfMode.trigger(this, log = ::log)
                } catch (e: Exception) {
                    log("AA self-mode trigger failed: $e")
                }
            }, 900)
            // Additive retry for AA 16.4+/17.4+ that ignore the first broadcast — skipped if
            // a session is already live (re-firing START_WIRELESS_PROJECTION kills AAP).
            ui.postDelayed({
                if (aaAlreadyLiveOrTerminal()) {
                    if (AaVideoBridge.aaSessionLive || AaVideoBridge.aaDecoding) {
                        log("[AA] skip re-trigger — AA already connected/decoding")
                    }
                    return@postDelayed
                }
                try {
                    log("[AA] no video yet — re-triggering self-mode (AA 16.4+/17.4+ fallbacks)")
                    cx.exc.daash.aa.AaSelfMode.trigger(this, log = ::log)
                } catch (e: Exception) {
                    log("AA self-mode re-trigger failed: $e")
                }
            }, 4_500)
            // Give up the silent black/QR reconnect loop — surface a clear error after several tries.
            ui.postDelayed({
                val p = ConnectionState.phase
                if (p == Phase.IDLE || p == Phase.STOPPED || p == Phase.ERROR ||
                    p == Phase.STREAMING || p == Phase.MIRRORING
                ) return@postDelayed
                if (AaVideoBridge.aaSessionLive || AaVideoBridge.aaDecoding) return@postDelayed
                // Still no AA after retries — stop thrashing (bike SoftAP may already be up).
                log("[AA] Android Auto never attached — stopping silent retry")
                val detail = if (AaVideoBridge.husWedged) {
                    getString(R.string.conn_detail_hus_wedged)
                } else if (AaVideoBridge.aaSessionSeen) {
                    getString(R.string.conn_detail_aa_dropped)
                } else {
                    getString(R.string.conn_detail_aa_not_started)
                }
                ConnectionState.set(Phase.ERROR, detail)
            }, 18_000)
            // Kick off the Wi-Fi join right away, in parallel with AA boot.
            joinWifi(qr, gateOnAaSteady = true)
        } catch (e: Exception) {
            log("Connect failed (app stays open): $e")
            CrashGuard.persistSession(this)
            ConnectionState.set(Phase.ERROR, getString(R.string.conn_detail_connect_failed))
        }
    }

    private fun aaAlreadyLiveOrTerminal(): Boolean {
        val p = ConnectionState.phase
        return AaVideoBridge.aaSessionLive || AaVideoBridge.aaDecoding ||
            p == Phase.AA_VIDEO_LIVE || p == Phase.PXC_CONNECTING || p == Phase.STREAMING ||
            p == Phase.IDLE || p == Phase.STOPPED || p == Phase.ERROR ||
            p == Phase.MIRRORING
    }

    /**
     * Block AA Connect until Nearby (API 31+) is granted and Bluetooth is on — otherwise HUR
     * never runs and Activity/Receiver alone often leave SoftAP up with no AA on the phone.
     */
    private fun ensureNearbyBtForAaConnect(): Boolean {
        if (cx.exc.daash.aa.AaSelfMode.canAttemptHur(this)) return true
        val needNearby = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED
        if (needNearby) {
            ConnectionState.set(Phase.ERROR, getString(R.string.conn_detail_need_nearby))
            val asked = getSharedPreferences(PREFS_PERMS, MODE_PRIVATE).getBoolean(KEY_BT_ASKED, false)
            val canAsk = !asked || ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.BLUETOOTH_CONNECT)
            if (canAsk) {
                // The system dialog alone; Connect carries on by itself once it's granted.
                getSharedPreferences(PREFS_PERMS, MODE_PRIVATE).edit().putBoolean(KEY_BT_ASKED, true).apply()
                log("→ Nearby devices needed for Android Auto — asking")
                ActivityCompat.requestPermissions(
                    this,
                    // Same «Nearby devices» group: ask the Wi‑Fi half too, Wi‑Fi Direct dashes need it.
                    (listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN) +
                        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) listOf(Manifest.permission.NEARBY_WIFI_DEVICES) else emptyList())).toTypedArray(),
                    REQ_BT_FOR_AA,
                )
            } else {
                // Denied for good: Android won't show its dialog again → straight to the app's permissions.
                log("→ Nearby devices denied permanently — offering app settings")
                showNearbyBtForAaDialog(needNearby = true)
            }
            return false
        }
        // Permission fine, Bluetooth off: one tap on Android's own "turn on Bluetooth?" dialog.
        ConnectionState.set(Phase.ERROR, getString(R.string.conn_detail_need_bt_on))
        log("→ Bluetooth is off — asking to turn it on")
        try {
            @Suppress("MissingPermission")
            btEnableLauncher.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } catch (e: Exception) {
            log("Bluetooth enable request failed: $e")
            showNearbyBtForAaDialog(needNearby = false)
        }
        return false
    }

    /** A projection session exists (connected, or reconnecting after the bike's Wi-Fi blipped). */
    internal fun sessionAlive(phase: Phase = ConnectionState.phase) = phase == Phase.STREAMING || phase == Phase.MIRRORING ||
        ((phase == Phase.RECONNECTING || phase == Phase.WAITING_FOR_BIKE) && AndroidAutoService.isRunning)

    /** Connect waiting for Nearby / Bluetooth: resumed as soon as both are OK. */
    private var pendingAaQr: QrData? = null

    private val btEnableLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        if (res.resultCode == RESULT_OK) resumePendingAaConnect("Bluetooth on")
        else log("→ Bluetooth left off — Connect needs it for Android Auto")
    }

    private fun resumePendingAaConnect(why: String) {
        val qr = pendingAaQr ?: return
        if (!cx.exc.daash.aa.AaSelfMode.canAttemptHur(this)) {
            // e.g. permission granted but Bluetooth still off → next step of the same flow
            ensureNearbyBtForAaConnect()
            return
        }
        pendingAaQr = null
        log("→ $why — continuing Connect")
        startAaFlow(qr)
    }

    private var localNetAsked = false

    /**
     * Android 17 · Local network protection: without ACCESS_LOCAL_NETWORK the dash's Wi‑Fi joins
     * fine but every connection to it times out (Galaxy S25 Ultra on Android 17, 20 Oct 2026:
     * "NSD register error: Missing local network permission", :10930 timeouts, port scan empty).
     * It sits in the «Nearby devices» group. Asked at most once per app run; Connect goes on either way.
     */
    private fun ensureLocalNetworkForConnect(): Boolean {
        if (Build.VERSION.SDK_INT < 37) return true
        if (ContextCompat.checkSelfPermission(this, PERM_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) return true
        if (localNetAsked) {
            log("→ local network access NOT allowed — the dash will not answer (Settings → Apps → DAASH → Permissions → Nearby devices)")
            return true
        }
        localNetAsked = true
        log("→ Android 17: local network access needed to talk to the dash — asking")
        ConnectionState.set(Phase.ERROR, getString(R.string.conn_local_network))
        ActivityCompat.requestPermissions(this, arrayOf(PERM_LOCAL_NETWORK), REQ_LOCAL_NET)
        return false
    }

    /** Asked at most once per app run, so Connect never loops on the microphone question. */
    private var micPromptDone = false

    /**
     * Voice (Ok Google, the intercom / watch voice button) goes through our "head unit microphone".
     * Without RECORD_AUDIO Android Auto opens the Assistant, we answer the mic request with an error
     * and it closes after a blip — the v2 bug. "Ask every time" leaves it ungranted, so ask here,
     * explaining which option to pick. Never blocks Connect: any answer carries on.
     * @return true to continue now; false when a dialog is up (Connect resumes after it).
     */
    private fun ensureMicForAaConnect(): Boolean {
        if (micPromptDone) return true
        val mic = Manifest.permission.RECORD_AUDIO
        if (ContextCompat.checkSelfPermission(this, mic) == PackageManager.PERMISSION_GRANTED) return true
        val prefs = getSharedPreferences(PREFS_PERMS, MODE_PRIVATE)
        val declinedAt = prefs.getLong(KEY_MIC_DECLINED, 0L)
        if (System.currentTimeMillis() - declinedAt < 14L * 24 * 3600_000L) return true
        micPromptDone = true
        if (isFinishing || isDestroyed) return true
        val asked = prefs.getBoolean(KEY_MIC_ASKED, false)
        val blocked = asked && !ActivityCompat.shouldShowRequestPermissionRationale(this, mic)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.mic_perm_title)
            .setMessage(R.string.mic_perm_message)
            .setPositiveButton(if (blocked) R.string.mic_perm_settings else R.string.mic_perm_allow) { _, _ ->
                prefs.edit().putBoolean(KEY_MIC_ASKED, true).apply()
                if (blocked) {
                    try {
                        startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", packageName, null)))
                    } catch (_: Exception) {}
                    // Connect carries on from onResume (pendingAaQr) when they come back.
                } else {
                    ActivityCompat.requestPermissions(this, arrayOf(mic), REQ_MIC_FOR_AA)
                }
            }
            .setNegativeButton(R.string.mic_perm_not_now) { _, _ ->
                prefs.edit().putLong(KEY_MIC_DECLINED, System.currentTimeMillis()).apply()
                log("→ microphone not allowed — voice commands won't work while connected")
                resumePendingAaConnect("mic skipped")
            }
            .setCancelable(false)
            .show()
        return false
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC_FOR_AA) {
            val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            log(if (ok) "→ microphone allowed — voice commands will work" else "→ microphone denied — voice commands won't work")
            resumePendingAaConnect("mic answered")
            return
        }
        if (requestCode == REQ_LOCAL_NET) {
            val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            log(if (ok) "→ local network access allowed" else "→ local network access denied — the dash won't answer")
            resumePendingAaConnect("local network answered")
            return
        }
        if (requestCode == REQ_P2P_PERM) {
            val ok = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            val p = pendingP2p; pendingP2p = null
            if (ok && p != null) {
                log("→ Wi‑Fi Direct permission granted — joining the dash")
                joinWifiP2p(p.first, p.second)
            } else if (!ok) {
                log("→ Wi‑Fi Direct permission denied — can't reach a Wi‑Fi Direct dash")
                ConnectionState.set(Phase.ERROR, getString(R.string.conn_p2p_permission))
            }
            return
        }
        if (requestCode == REQ_NEARBY_UPFRONT) {
            log("→ Nearby devices up front: ${if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) "granted" else "not granted (asked again at Connect)"}")
            return
        }
        if (requestCode != REQ_BT_FOR_AA) return
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            resumePendingAaConnect("Nearby devices granted")
        } else if (!ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.BLUETOOTH_CONNECT)) {
            showNearbyBtForAaDialog(needNearby = true)
        } else {
            log("→ Nearby devices denied — Android Auto Connect needs it")
        }
    }

    /**
     * v2.3 · Ask for «Nearby devices» once, on launch, with one line of why — instead of only when
     * Connect is tapped (19 Oct: ~40 riders a week hit the permission error at Connect).
     * @return true when the explanation was shown (so other one-time sheets wait).
     */
    private fun maybeAskNearbyUpfront(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED) return false
        val prefs = getSharedPreferences(PREFS_PERMS, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_BT_ASKED, false) || isFinishing || isDestroyed) return false
        prefs.edit().putBoolean(KEY_BT_ASKED, true).apply()
        log("→ asking for Nearby devices up front (needed to reach the dash)")
        val perms = mutableListOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) perms += Manifest.permission.NEARBY_WIFI_DEVICES
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.nearby_upfront_title)
            .setMessage(R.string.nearby_upfront_body)
            .setPositiveButton(R.string.nearby_upfront_ok) { _, _ ->
                ActivityCompat.requestPermissions(this, perms.toTypedArray(), REQ_NEARBY_UPFRONT)
            }
            .setNegativeButton(R.string.nearby_upfront_later, null)
            .show()
        return true
    }

    /**
     * v2.3 · Xiaomi / Redmi / POCO (HyperOS, MIUI) block a closed app from waking on the dash's
     * Bluetooth unless «Autostart» is on (field log 19 Oct: the trigger never fired after Stop).
     * Once a bike is saved, explain it once and open that screen.
     * @return true when the explanation was shown.
     */
    private fun maybeAskXiaomiAutostart(): Boolean {
        val brand = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        if (!(brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco"))) return false
        if (BikeMemory.lastQr(this) == null || isFinishing || isDestroyed) return false
        val prefs = getSharedPreferences(PREFS_PERMS, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_XIAOMI_AUTOSTART_ASKED, false)) return false
        prefs.edit().putBoolean(KEY_XIAOMI_AUTOSTART_ASKED, true).apply()
        log("→ Xiaomi: explaining Autostart (needed to connect by itself when the bike's Bluetooth comes up)")
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.xiaomi_autostart_title)
            .setMessage(R.string.xiaomi_autostart_body)
            .setPositiveButton(R.string.xiaomi_autostart_open) { _, _ -> openXiaomiAutostart() }
            .setNegativeButton(R.string.nearby_upfront_later, null)
            .show()
        return true
    }

    private fun openXiaomiAutostart() {
        val tries = listOf(
            Intent().setComponent(android.content.ComponentName(
                "com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", packageName, null)),
        )
        for (i in tries) {
            try {
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                log("→ Xiaomi Autostart: opened ${i.component?.className ?: i.action}")
                return
            } catch (e: Exception) {
                log("→ Xiaomi Autostart: ${i.component?.className ?: i.action} failed (${e.javaClass.simpleName})")
            }
        }
    }

    private fun showNearbyBtForAaDialog(needNearby: Boolean) {
        if (isFinishing || isDestroyed) return
        try {
            val msg = if (needNearby) {
                getString(R.string.main_aa_need_nearby_message)
            } else {
                getString(R.string.main_aa_need_bt_on_message)
            }
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.main_aa_need_nearby_title)
                .setMessage(msg)
                .setPositiveButton(R.string.main_aa_need_nearby_settings) { _, _ ->
                    try {
                        if (needNearby) {
                            startActivity(
                                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                    .setData(Uri.fromParts("package", packageName, null)),
                            )
                        } else {
                            startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
                        }
                    } catch (_: Exception) {
                        try {
                            startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
                        } catch (_: Exception) {
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } catch (e: Exception) {
            log("Nearby/BT dialog failed: $e")
        }
    }

    /** After a fatal crash, tell the rider logs survived and keep Share Logs useful. */
    private fun maybeShowCrashRecovery() {
        if (CrashGuard.pendingCrashText(this) == null) return
        try {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.main_crash_title)
                .setMessage(
                    str(R.string.crash_about),
                )
                .setPositiveButton(str(R.string.crash_share)) { _, _ -> LogShare.share(this) }
                .setNegativeButton(str(R.string.later)) { _, _ -> }
                .setNeutralButton(str(R.string.crash_delete)) { _, _ -> CrashGuard.clearCrash(this) }
                .show()
        } catch (e: Exception) {
            log("crash recovery UI failed: $e")
        }
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK || result.data == null) {
            log("screen-capture consent declined")
            MirrorOrientationLock.clear(this)
            return@registerForActivityResult
        }
        // FGS of type mediaProjection must be RUNNING before getMediaProjection() on API 34+.
        // startForegroundService is async, so poll the service's foreground flag (~every 100ms)
        // instead of guessing a fixed delay.
        ProjectionService.start(this)
        val code = result.resultCode
        val data = result.data!!
        val maxTries = 50  // 50 * 100ms = 5s ceiling
        val poll = object : Runnable {
            var tries = 0
            override fun run() {
                if (ProjectionService.isForeground) {
                    try {
                        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        ProjectionHolder.projection = mpm.getMediaProjection(code, data)
                        log("screen-capture armed (FGS up after ${tries * 100}ms) — pick Entire screen or a single app (Android 14+)")
                        MaterialAlertDialogBuilder(this@MainActivity)
                            .setTitle(R.string.main_mirror_ready_title)
                            .setMessage(
                                str(R.string.mirror_about),
                            )
                            .setPositiveButton(str(R.string.continue_)) { _, _ -> startMirrorLink() }
                            .setCancelable(false)
                            .show()
                    } catch (e: Exception) {
                        log("getMediaProjection failed: $e")
                        ProjectionService.stop(this@MainActivity)
                        MirrorOrientationLock.clear(this@MainActivity)
                    }
                } else if (tries++ < maxTries) {
                    ui.postDelayed(this, 100)
                } else {
                    log("foreground service did not start within 5s — aborting mirror")
                    ProjectionService.stop(this@MainActivity)
                    MirrorOrientationLock.clear(this@MainActivity)
                }
            }
        }
        ui.post(poll)
    }

    /** Its colours, before it has any resources: set later, the phone's own come back with the next screen that closes. */
    override fun attachBaseContext(newBase: Context) {
        colours = AppTheme.dark(newBase)
        delegate.localNightMode = if (colours) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        super.attachBaseContext(newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.applyToHolder(this)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val b = insets.getInsets(SafeInsets.BARS)
            v.setPadding(b.left, b.top, b.right, 0)   // the tab bar reaches behind the phone's own
            insets
        }

        statusView = findViewById(R.id.status_view)
        statusIcon = findViewById(R.id.status_icon)
        statusProgress = findViewById(R.id.status_progress)
        bikeView = findViewById(R.id.bike_view)
        connectBtn = findViewById(R.id.btn_connect)

        // Icons are set here rather than in XML: in this AGP/compileSdk setup, library (res-auto)
        // attributes like app:icon don't resolve in layouts, so we assign them programmatically.
        (connectBtn as? MaterialButton)?.setIconResource(R.drawable.ic_power)
        setupTabs(savedInstanceState)
        setupDashTab()

        maybeShowCrashRecovery()
        // Soft dep check after auto-connect has had time to start — never race Connect.
        if (SetupHelper.hasSeen(this)) ui.postDelayed({ DependencyPrompt.showOnLaunchIfNeeded(this) }, 2500)

        // Reflect the coarse connection state in the big status header (so users don't read the log).
        ConnectionState.listener = { phase, detail ->
            runOnUiThread { renderStatus(phase, detail) }
        }
        BikeCluster.statusListener = {
            runOnUiThread { renderStatus(ConnectionState.phase, ConnectionState.detail) }
        }
        renderStatus(ConnectionState.phase, ConnectionState.detail)
        refreshBikeLabel()

        // Reuse the process-global prober if one already exists (e.g. this activity was recreated
        // while the Android Auto receiver kept running in the foreground service). Constructing a
        // fresh one here would orphan the running instance — leaking its sockets/threads and making
        // the Stop button operate on the wrong object. See [BikeLink].
        prober = BikeLink.prober ?: EasyConnProber(applicationContext, LogBus::log).also { BikeLink.prober = it }

        // Android 13+: request notification permission up front so the mediaProjection
        // foreground-service notification can be posted (some setups gate the FGS on it).
        if (SetupHelper.hasSeen(this) && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3,
            )
        }

        // Connect while idle; Stop while busy / projecting (merged former Stop button).
        connectBtn.setOnClickListener {
            val phase = ConnectionState.phase
            if (phase.busy || phase == Phase.STREAMING || phase == Phase.MIRRORING) {
                // Luis Gil: Cancel got hit by accident while putting the phone in a bag. For the first
                // seconds of a connect attempt the button does nothing.
                val since = android.os.SystemClock.elapsedRealtime() - connectStartedAt
                if (phase.busy && since in 0 until CANCEL_LOCK_MS) {
                    log("→ Cancel tap ${since} ms after starting — ignored (lock ${CANCEL_LOCK_MS} ms)")
                    return@setOnClickListener
                }
                stopEverything()
                return@setOnClickListener
            }
            if (mirrorPicked) {
                onMirrorPressed()
                return@setOnClickListener
            }
            if (DependencyPrompt.showForConnect(this, forScan = false)) {
                log("→ Connect blocked — missing dependencies (see dialog)")
                return@setOnClickListener
            }
            val saved = BikeMemory.lastQr(this)
            if (saved != null) {
                log("→ Connect: reusing saved bike '${BikeMemory.lastBikeName(this)}' (no scan needed)")
                PxcHandshake.resetResyncBudget()
                ProjectionHolder.projection = null
                ensureLocationPermission()
                startAaFlow(saved)
            } else {
                log("→ Connect: no saved bike — scan the dash QR.")
                startAaScan()
            }
        }

        log("Ready. Tap Connect to project Android Auto to your dash.")

        try {
            if (SetupHelper.hasSeen(this)) {
                maybeAutoConnect()
                if (!maybeAskNearbyUpfront()) maybeAskXiaomiAutostart()
            }
            maybeResumeFromParked(intent)
            maybeStartFromBtTrigger(intent)
            maybeStartFromWidget(intent)
            maybeShowTab(intent)
        } catch (e: Exception) {
            log("startup failed (UI still up): $e")
            CrashGuard.persistSession(this)
        }
    }

    override fun onPause() {
        BikeWifi.onAppPaused()
        PhoneBack.paused()
        ui.removeCallbacks(husTicker)
        CrashGuard.persistSession(this)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        maybeResumeFromParked(intent)
        maybeStartFromBtTrigger(intent)
        maybeStartFromWidget(intent)
        maybeShowTab(intent)
        if (intent.getBooleanExtra(EXTRA_RECONNECT, false)) {
            intent.removeExtra(EXTRA_RECONNECT)
            log("→ Fit to dash: restarting Android Auto with the new panel shape")
            stopEverything()
            connectBtn.postDelayed({ reconnectSavedBike() }, 2500)
        }
    }

    override fun onResume() {
        super.onResume()
        BikeWifi.onAppResumed()
        PhoneBack.resumed(this)
        followColours()
        // First run: the guide goes first; finishing or skipping it comes back here.
        if (!SetupHelper.hasSeen(this)) {
            OnboardingActivity.start(this, again = false)
            return
        }
        // A connection waiting for a permission, to a bike that has since been removed or switched.
        if (pendingAaQr?.ssid != BikeMemory.lastQr(this)?.ssid) pendingAaQr = null
        // Back from the app's permission page / Bluetooth / Wi‑Fi settings: carry on with Connect.
        if (pendingAaQr != null && cx.exc.daash.aa.AaSelfMode.canAttemptHur(this) &&
            WifiGate.isWifiEnabled(this)
        ) {
            resumePendingAaConnect("permissions OK")
        }
        // The active bike (and its name) may have changed in the Garage — reflect it on the label and
        // the Connect button.
        refreshBikeLabel()
        renderDesign()
        ui.removeCallbacks(husTicker)
        ui.post(husTicker)
        renderStatus(ConnectionState.phase, ConnectionState.detail)
        if (WifiGate.isWifiEnabled(this)) WifiGate.cancelNotification(this)
        // Retry auto-connect on resume: after finishing first-run setup, or once the bike's Wi-Fi
        // comes into range shortly after launch. Guarded so it only ever starts one attempt.
        maybeGoOnAfterServer()
        maybeAutoConnect()
        maybeCheckUpdate()
        maybeResumeFromParked(intent)
    }

    /**
     * Guaranteed, BAL-safe resume after the service parked Android Auto (long bike outage). Re-launching
     * Google AA needs a foreground Activity, so when the rider taps the "Bike reconnected" notification
     * (or just opens the app while parked and the bike looks in range) we finish the resume here — this
     * `startActivity(gearhead)` is allowed because we're in the foreground.
     */
    private fun maybeResumeFromParked(intent: Intent?) {
        val explicit = intent?.getBooleanExtra(AndroidAutoService.EXTRA_RESUME, false) == true
        if (!explicit && !AndroidAutoService.isParked && ConnectionState.phase != Phase.WAITING_FOR_BIKE) return
        val saved = BikeMemory.lastQr(this) ?: return
        // On a plain open (not an explicit tap), only resume when the bike doesn't look clearly absent.
        if (!explicit && BikeWifi.isSsidInRange(this, saved.ssid) == false) return
        intent?.removeExtra(AndroidAutoService.EXTRA_RESUME)
        log("→ Resuming projection to '${BikeMemory.lastBikeName(this)}' from the foreground")
        autoConnectStarted = true
        AndroidAutoService.notifyForegroundResuming()
        ProjectionHolder.projection = null
        ensureLocationPermission()
        startAaFlow(saved)
    }

    /**
     * 1x1 Connect widget. Idle → Connect with the saved bike. Connecting or projecting → nothing (the
     * widget never cancels: a brush must not undo a connect or cut a ride).
     */
    private fun maybeStartFromWidget(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_WIDGET_CONNECT, false) != true) return
        intent.removeExtra(EXTRA_WIDGET_CONNECT)
        if (!SetupHelper.hasSeen(this)) return
        val now = android.os.SystemClock.elapsedRealtime()
        val phase = ConnectionState.phase
        if (phase == Phase.STREAMING || phase == Phase.MIRRORING) {
            log("→ widget tap: already connected — ignored")
            Toast.makeText(this, R.string.widget_connect_already, Toast.LENGTH_SHORT).show()
            return
        }
        if (phase.busy) {
            // Cancelling lives on the app's own button (locked for the first seconds); the widget only
            // brings the app up so a brush can't undo a connect.
            log("→ widget tap while connecting — nothing to do")
            return
        }
        if (AndroidAutoService.isParked) {
            log("→ widget tap: resuming the parked session")
            connectStartedAt = now
            AndroidAutoService.requestResume()
            Toast.makeText(this, R.string.widget_connect_starting, Toast.LENGTH_SHORT).show()
            return
        }
        val saved = BikeMemory.lastQr(this)
        if (saved == null) {
            Toast.makeText(this, R.string.widget_connect_no_bike, Toast.LENGTH_LONG).show()
            return
        }
        log("→ widget tap: starting Connect for '${BikeMemory.lastBikeName(this)}'")
        autoConnectStarted = true
        ProjectionHolder.projection = null
        Toast.makeText(this, R.string.widget_connect_starting, Toast.LENGTH_SHORT).show()
        ensureLocationPermission()
        startAaFlow(saved)
    }

    /** Helmet remote / watch ACL → same one-tap Connect as a saved-QR tap. */
    private fun maybeStartFromBtTrigger(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_BT_TRIGGER, false) != true) return
        intent.removeExtra(EXTRA_BT_TRIGGER)
        BtConnectTrigger.clearNotification(this)
        if (AndroidAutoService.isRunning && !AndroidAutoService.isOrphan) return
        if (ConnectionState.phase.busy ||
            ConnectionState.phase == Phase.STREAMING ||
            ConnectionState.phase == Phase.MIRRORING
        ) return
        val saved = BikeMemory.lastQr(this) ?: return
        log("→ Bluetooth trigger: starting Connect for '${BikeMemory.lastBikeName(this)}'")
        autoConnectStarted = true
        ProjectionHolder.projection = null
        ensureLocationPermission()
        startAaFlow(saved)
    }

    /**
     * Auto-connect on launch: if the rider left the feature on, a bike is paired, Android Auto is
     * installed, nothing is already running, and the bike's Wi-Fi looks in range, kick off the same
     * one-tap Connect flow automatically. Fires at most once per process ([autoConnectStarted]) — but
     * only that success latches it, so a "not in range yet" launch is retried from [onResume] once the
     * bike's Wi-Fi appears. Never interrupts an active session or the setup wizard.
     */
    private fun maybeAutoConnect() {
        if (autoConnectStarted) return
        if (!AppSettings.autoConnect(this)) return
        if (AndroidAutoService.isRunning && !AndroidAutoService.isOrphan) return
        if (ConnectionState.phase.busy ||
            ConnectionState.phase == Phase.STREAMING ||
            ConnectionState.phase == Phase.MIRRORING) return
        val saved = BikeMemory.lastQr(this)
        if (saved == null) {
            logAutoConnectSkipOnce("no bike paired")
            return
        }
        if (!SetupHelper.isAndroidAutoInstalled(this)) {
            logAutoConnectSkipOnce("Android Auto not installed")
            return
        }
        if (!WifiGate.isWifiEnabled(this)) {
            // Don't latch autoConnectStarted — retry once the rider turns Wi‑Fi back on.
            WifiGate.ensureEnabledOrPrompt(this, direct = false)
            logAutoConnectSkipOnce("phone Wi‑Fi is off — turn it on to connect")
            return
        }

        val inRange = BikeWifi.isSsidInRange(this, saved.ssid)
        if (inRange == false) {
            logAutoConnectSkipOnce("'${BikeMemory.lastBikeName(this)}' not in range — will retry when its Wi-Fi appears")
            return
        }

        // Committed to connecting — latch so an activity recreation (Google AA foregrounding) or a
        // later onResume doesn't fire a second attempt. Use the main looper (not the view) so a
        // dependency dialog can't cancel the delayed start with the view.
        autoConnectStarted = true
        val why = if (inRange == true) "Wi-Fi in range" else "range unknown — trying anyway"
        log("→ Auto-connect: '${BikeMemory.lastBikeName(this)}' ($why). Turn it off in Settings → Connection.")
        ProjectionHolder.projection = null   // bike uses the AA pipeline, not mirror
        ensureLocationPermission()
        val activity = this
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try {
                if (activity.isFinishing || activity.isDestroyed) {
                    // Recreated before we fired — let the new instance retry.
                    autoConnectStarted = false
                    return@postDelayed
                }
                if (AndroidAutoService.isOrphan) {
                    log("→ Auto-connect: Android Auto service running with no session (left over) — starting a fresh Connect")
                }
                if ((!AndroidAutoService.isRunning || AndroidAutoService.isOrphan) && !ConnectionState.phase.busy) {
                    activity.startAaFlow(saved)
                }
            } catch (e: Exception) {
                LogBus.log("auto-connect failed (app stays open): $e")
                CrashGuard.persistSession(activity)
                ConnectionState.set(Phase.ERROR, getString(R.string.conn_detail_auto_connect_failed))
            }
        }, 1200)
    }

    /** Log an auto-connect skip reason at most once per process, so onResume retries don't spam. */
    private fun logAutoConnectSkipOnce(reason: String) {
        if (autoConnectSkipLogged) return
        autoConnectSkipLogged = true
        log("→ Auto-connect idle: $reason.")
    }

    /** Whether this screen was made dark. */
    private var colours = false

    /**
     * The phone went dark or light, or the rider [chose] in Settings. This screen is made again for it, but never when
     * that would end a mirrored picture or a connection being started ([onDestroy]); with Android Auto's service running
     * it wouldn't, but only the rider's own choice is worth it then. False if it has to wait: [renderStatus] tries again.
     */
    fun followColours(chose: Boolean = false): Boolean {
        if (AppTheme.dark(this) == colours) return true
        val phase = ConnectionState.phase
        val free = if (AndroidAutoService.isRunning) chose else !phase.busy && !sessionAlive(phase)
        if (free) recreate()
        return free
    }
    private val laterColours = Runnable { if (!isDestroyed) followColours() }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        followColours()
    }

    override fun onDestroy() {
        ConnectionState.listener = null
        BikeCluster.statusListener = null
        // When the Android Auto receiver service is running, the whole AA→bike chain (receiver +
        // encoder in the FGS, plus the Wi-Fi + prober in process globals) must OUTLIVE this activity:
        // launching Google Android Auto can destroy/recreate MainActivity mid-hand-off, and tearing
        // the bike down here is exactly what left the dash on a black screen (the pending
        // onSteadyVideo hand-off was cancelled before it could fire). Only tear down when AA is NOT
        // running — i.e. the mirror path or a genuine exit. Full teardown is the "Stop" button.
        if (!AndroidAutoService.isRunning) {
            AaVideoBridge.onSteadyVideo = null
            prober.stop()
            ProjectionHolder.projection?.let { try { it.stop() } catch (_: Exception) {} }
            ProjectionHolder.projection = null
            ProjectionService.stop(this)
            // NOTE: AndroidAutoService is intentionally NOT stopped here — it is a foreground service
            // meant to keep running when the phone is backgrounded/locked. Use "Stop Android Auto".
            BikeWifi.leave(this, ::log)
            BikeWifiP2p.stop(::log)
        }
        super.onDestroy()
    }

    /** Launch the QR scanner for the Android Auto path (profile is chosen from the scan result). */
    private fun startAaScan() {
        if (DependencyPrompt.showForConnect(this, forScan = true)) {
            log("→ Scan blocked — missing dependencies (see dialog)")
            return
        }
        log("→ Android Auto: scan the bike QR first so we pick the right screen profile.")
        pendingAaStart = true
        ProjectionHolder.projection = null   // bike uses the AA pipeline, not mirror
        ensureLocationPermission()
        try {
            scanLauncher.launch(Intent(this, QrScanActivity::class.java))
        } catch (e: Exception) {
            log("scan launch failed ($e)")
            pendingAaStart = false
        }
    }

    // ---- Visual test: "today" tiles (km, max speed, dash clock) ----

    /** Android Auto head unit server check: on resume (e.g. back from AA settings), then every 15 s. */
    private val husTicker = object : Runnable {
        override fun run() {
            checkHeadUnitServer()
            ui.postDelayed(this, 15_000L)
        }
    }

    private fun checkHeadUnitServer() {
        Thread({
            HeadUnitServer.probe(this)
            runOnUiThread { if (!isFinishing && !isDestroyed) renderHusBanner(ConnectionState.phase) }
        }, "hus-probe").start()
    }

    /**
     * How to get Android Auto going again; the status line above only says what happened. Stays as long as
     * the error does. A server that is off only offers Start in its menu, one that hangs has to be stopped first.
     */
    private fun renderHusBanner(phase: Phase) {
        val banner = findViewById<View?>(R.id.hus_banner) ?: return
        val detail = ConnectionState.detail
        val error = phase == Phase.ERROR
        val restart = error && (detail == getString(R.string.conn_detail_hus_wedged) || detail == getString(R.string.conn_detail_aa_dropped))
        val notStarted = error && detail == getString(R.string.conn_detail_aa_not_started)
        // Without an error, only on a definite "no": while connected we can't look (and it's clearly running).
        val off = HeadUnitServer.lastKnown == false && !sessionAlive(phase) && !AaVideoBridge.aaSessionLive && HeadUnitServer.androidAutoInstalled(this)
        banner.visibility = if (restart || notStarted || off) View.VISIBLE else View.GONE
        if (banner.visibility != View.VISIBLE) return
        findViewById<TextView>(R.id.hus_title).setText(if (restart) R.string.hus_title_restart else R.string.hus_title)
        val steps = findViewById<ViewGroup>(R.id.hus_steps)
        if (steps.tag != restart) {      // not at every redraw
            steps.tag = restart
            steps.removeAllViews()
            husStep(steps, 1, R.string.ob_aa_open, R.string.ob_aa_open_sub)
            if (restart) husStep(steps, 2, R.string.hus_restart, R.string.hus_restart_sub)
            else husStep(steps, 2, R.string.ob_aa_server, R.string.hus_start_sub)
            husStep(steps, 3, R.string.hus_back, R.string.hus_back_sub)
            findViewById<TextView>(R.id.hus_text).text = AaMenu.text(this, R.string.hus_no_menu)
        }
        findViewById<View>(R.id.hus_open).setOnClickListener {
            // Only go on by ourselves with what the rider had started.
            husOpened = phase.busy || phase == Phase.ERROR
            HeadUnitServer.openSettings(this)
        }
    }

    private fun husStep(list: ViewGroup, number: Int, title: Int, sub: Int) {
        val v = layoutInflater.inflate(R.layout.row_onboarding, list, false)
        v.findViewById<TextView>(R.id.row_number).text = number.toString()
        v.findViewById<TextView>(R.id.row_title).text = AaMenu.text(this, title)
        v.findViewById<TextView>(R.id.row_sub).text = AaMenu.text(this, sub)
        v.findViewById<View>(R.id.row_done).visibility = View.GONE
        list.addView(v)
    }

    /**
     * Back from Android Auto's settings. If the server was off we are still trying it, and go on once it runs; a hung
     * one, or one found off long ago, needs a new connection.
     */
    private fun maybeGoOnAfterServer() {
        if (!husOpened) return
        husOpened = false
        val phase = ConnectionState.phase
        if (HeadUnitServer.dialling || AaVideoBridge.aaSessionLive || sessionAlive(phase) || !(phase.busy || phase == Phase.ERROR)) return
        log("→ back from Android Auto's settings: connecting again")
        reconnectSavedBike()
    }

    // ---- v2.2 home (proposal A) ----

    /** The line under the status: which bike, or what to do about it. */
    private fun statusDetail(phase: Phase, detail: String): String {
        val bike = BikeMemory.lastBikeName(this).orEmpty()
        return when {
            phase == Phase.STREAMING || phase == Phase.MIRRORING -> when {
                ClockLab.resyncInProgress() -> getString(R.string.clock_resyncing)
                else -> clusterSuffix()?.let { s -> if (bike.isBlank()) s else "$bike · $s" } ?: bike
            }
            phase == Phase.ERROR || phase == Phase.WAITING_FOR_BIKE -> detail.ifBlank { bike }
            // While connecting the steps say how far it is; only what the rider can do something about goes here.
            phase.busy -> detail.takeIf { d ->
                d.isNotBlank() && intArrayOf(
                    R.string.conn_wifi_stuck, R.string.conn_detail_bike_wifi_not_found, R.string.conn_detail_wifi_picker, R.string.conn_wifi_looking,
                    R.string.conn_detail_dash_no_media_retry, R.string.main_phone_hotspot_status,
                ).any { getString(it) == d }
            } ?: bike
            else -> bikeLabelText()
        }
    }

    /** Quiet live cue for Zontes 368/703 cluster readings while the dashboard is on screen. */
    private fun clusterSuffix(): String? = if (!Dashboard.shown) null else when (BikeCluster.status) {
        BikeCluster.Status.SEARCHING -> getString(R.string.cluster_searching)
        BikeCluster.Status.LIVE -> getString(R.string.cluster_live)
        BikeCluster.Status.UNAVAILABLE -> getString(R.string.cluster_unavailable)
        BikeCluster.Status.IDLE, BikeCluster.Status.LINKING -> null
    }

    /** Android Auto and the bike's Wi‑Fi start together; the dash comes once both are there. */
    private fun renderSteps(phase: Phase) {
        val connecting = phase.busy && phase != Phase.WAITING_FOR_BIKE
        findViewById<View>(R.id.status_steps).visibility = if (connecting) View.VISIBLE else View.GONE
        if (!connecting) return
        val mirror = ProjectionHolder.projection != null
        val aa = mirror || AaVideoBridge.aaDecoding
        val wifi = BikeWifi.currentNetwork != null || BikeWifiP2p.isConnected
        findViewById<View>(R.id.step_aa).visibility = if (mirror) View.GONE else View.VISIBLE
        renderStep(R.id.step_aa, done = aa, current = true)
        renderStep(R.id.step_wifi, done = wifi, current = true)
        renderStep(R.id.step_dash, done = false, current = aa && wifi)
    }

    private fun renderStep(id: Int, done: Boolean, current: Boolean) = findViewById<TextView>(id).run {
        val color = getColor(if (done) R.color.status_live else if (current) R.color.status_busy else R.color.text_secondary)
        val icon = androidx.appcompat.content.res.AppCompatResources.getDrawable(context, if (done) R.drawable.ic_check else R.drawable.ic_status_dot)!!.mutate()
        icon.setTint(color)
        // The same box for both, so the words don't move when a step is done.
        val dp = resources.displayMetrics.density
        val boxed = android.graphics.drawable.InsetDrawable(icon, if (done) 0 else (3 * dp).toInt())
        boxed.setBounds(0, 0, (16 * dp).toInt(), (16 * dp).toInt())
        setCompoundDrawablesRelative(boxed, null, null, null)
        setTextColor(getColor(if (done || current) R.color.text_primary else R.color.text_secondary))
        alpha = if (done || current) 1f else 0.6f
    }

    /** Update the big status header + Connect button label from a [ConnectionState] transition. */
    private fun renderStatus(phase: Phase, detail: String) {
        statusView.setText(phase.labelRes)
        bikeView.text = statusDetail(phase, detail)
        renderSteps(phase)
        val color = when (phase) {
            Phase.STREAMING, Phase.MIRRORING -> ContextCompat.getColor(this, R.color.status_live)
            Phase.ERROR -> ContextCompat.getColor(this, R.color.status_error)
            else -> if (phase.busy) ContextCompat.getColor(this, R.color.status_busy)
                    else ContextCompat.getColor(this, R.color.status_idle)
        }
        statusView.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        statusIcon.setColorFilter(color)
        statusProgress.visibility = if (phase.busy) View.VISIBLE else View.GONE

        // The bike's link ports are held by the official CFMoto app — offer to close it (see
        // EasyConnProber's bind-conflict path). Show once per error so we don't nag on every redraw.
        if (phase == Phase.ERROR && detail.contains("CFMoto app", ignoreCase = true)) {
            if (!rivalPromptShown) { rivalPromptShown = true; promptCloseRival() }
        } else {
            rivalPromptShown = false
        }
        // Only a confirmed kill-switch with a live internet VPN — Map↔AA blips can leave a stale
        // "kill-switch" detail without an actual VPN; don't nag in that case.
        if (phase == Phase.ERROR &&
            detail.contains("kill-switch", ignoreCase = true) &&
            BikeWifi.isVpnActive(this)
        ) {
            if (!vpnPromptShown) { vpnPromptShown = true; promptVpnKillSwitch() }
        } else {
            vpnPromptShown = false
        }
        connectBtn.text = when {
            phase.busy -> getString(R.string.main_stop)
            phase == Phase.STREAMING || phase == Phase.MIRRORING -> getString(R.string.main_stop)
            BikeMemory.hasSaved(this) ->
                getString(R.string.main_connect_to, BikeMemory.lastBikeName(this) ?: "")
            else -> getString(R.string.home_pair_bike)
        }
        (connectBtn as? MaterialButton)?.setIconResource(
            if (phase.busy || phase == Phase.STREAMING || phase == Phase.MIRRORING) {
                R.drawable.ic_stop
            } else if (BikeMemory.hasSaved(this)) {
                R.drawable.ic_power
            } else {
                R.drawable.ic_qr // no bike yet: the button scans the dash QR
            },
        )
        // Stop must not look like Connect: they are in the same place.
        val stop = phase.busy || phase == Phase.STREAMING || phase == Phase.MIRRORING
        (connectBtn as? MaterialButton)?.apply {
            fun tint(id: Int) = android.content.res.ColorStateList.valueOf(getColor(id))
            backgroundTintList = tint(if (stop) R.color.surface_high else R.color.accent_fill)
            setTextColor(getColor(if (stop) R.color.text_primary else R.color.on_accent))
            iconTint = tint(if (stop) R.color.status_error else R.color.on_accent)
            strokeColor = tint(R.color.control_outline)
            strokeWidth = if (stop) resources.displayMetrics.density.toInt() else 0
        }
        updateButtonStates(phase)
        // Not at once: between two connections it is idle for a moment.
        if (AppTheme.dark(this) != colours) { ui.removeCallbacks(laterColours); ui.postDelayed(laterColours, 3_000) }
    }

    /** Enable actions that make sense in the current [phase]. */
    private fun updateButtonStates(phase: Phase) {
        val live = phase == Phase.STREAMING || phase == Phase.MIRRORING
        val busy = phase.busy
        // Connect/Stop always tappable except pure idle race — Stop while busy/live, Connect otherwise.
        connectBtn.isEnabled = true
        applyCancelLockLook()
        renderDashTab()
        // Right under the error, instead of waiting for the 15 s probe, which can't see a hung server at all.
        renderHusBanner(phase)
    }

    private val cancelLockRestore = Runnable { applyCancelLockLook() }

    /** While the Stop tap is ignored (first seconds of a connect), show the button faded so it reads as not pressable. */
    private fun applyCancelLockLook() {
        connectBtn.removeCallbacks(cancelLockRestore)
        val left = CANCEL_LOCK_MS - (android.os.SystemClock.elapsedRealtime() - connectStartedAt)
        if (ConnectionState.phase.busy && left in 1..CANCEL_LOCK_MS) {
            connectBtn.animate().cancel()
            connectBtn.alpha = 0.4f
            connectBtn.postDelayed(cancelLockRestore, left)
        } else if (connectBtn.alpha < 1f) {
            connectBtn.animate().alpha(1f).setDuration(250).start()
        }
    }

    /** Show which bike (if any) is remembered, under the status header. */
    private fun refreshBikeLabel() {
        bikeView.text = bikeLabelText()
    }

    /**
     * The official CFMoto app is holding the mirroring-link ports. Android won't let us silently
     * force-stop another app, so offer a best-effort background kill and a one-tap jump to its
     * App-info screen (guaranteed Force stop), then reconnect.
     */
    private fun promptCloseRival() {
        val installed = RivalClient.isInstalled(this)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.main_rival_title)
            .setMessage(
                str(R.string.rival_about)
            )
            .setPositiveButton(str(R.string.rival_close)) { _, _ ->
                val killed = RivalClient.closeBestEffort(this)
                log(if (killed) "→ asked Android to close the official CFMoto app; retrying…"
                    else "→ couldn't auto-close the official CFMoto app — open its settings to Force stop.")
                connectBtn.postDelayed({ reconnectSavedBike() }, 1500)
            }
            .setNeutralButton(str(R.string.app_settings)) { _, _ ->
                if (!RivalClient.openAppInfo(this)) {
                    Toast.makeText(this, R.string.main_settings_failed, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(str(R.string.not_now), null)
            .setCancelable(true)
            .apply { if (!installed) setMessage(str(R.string.rival_unknown)) }
            .show()
    }

    /**
     * Always-on VPN with connection blocking prevents pinning sockets to bike Wi-Fi (EPERM).
     * Offer a shortcut into system VPN settings; the user must disable the kill-switch or VPN.
     */
    private fun promptVpnKillSwitch() {
        MaterialAlertDialogBuilder(this)
            .setTitle(str(R.string.vpn_title))
            .setMessage(
                str(R.string.vpn_about)
            )
            .setPositiveButton(str(R.string.vpn_settings)) { _, _ ->
                try {
                    startActivity(Intent("android.net.vpn.SETTINGS"))
                } catch (_: Exception) {
                    try {
                        startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
                    } catch (_: Exception) {
                        Toast.makeText(this, str(R.string.vpn_look), Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(str(R.string.not_now), null)
            .setCancelable(true)
            .show()
    }

    /** Re-run the one-tap Connect for the saved bike (used after closing the rival app). */
    private fun reconnectSavedBike() {
        val saved = BikeMemory.lastQr(this) ?: return
        ProjectionHolder.projection = null
        ensureLocationPermission()
        startAaFlow(saved)
    }

    private fun bikeLabelText(): String {
        val name = BikeMemory.lastBikeName(this)
        return if (name != null) getString(R.string.dash_ready_hint)
        else getString(R.string.main_no_bike_paired_yet)
    }

    /**
     * Join the bike Wi-Fi and start the PXC prober.
     *
     * When [gateOnAaSteady] is true (Android Auto path), the prober start is handed to [BikeLink],
     * which waits until AA video is also steady — so this Wi-Fi join can run in parallel with AA
     * boot. When false (mirror path), the prober starts as soon as Wi-Fi is bound.
     *
     * Uses applicationContext + the process-global prober (not this activity) so the hand-off
     * completes even if the activity is destroyed/recreated after it was armed.
     */
    private fun joinWifi(qr: QrData, gateOnAaSteady: Boolean) {
        if (!WifiGate.ensureEnabledOrPrompt(this)) return
        ConnectionState.set(Phase.JOINING_WIFI)
        val transport = AppSettings.transport(this)
        ClockLab.phoneHotspotDash = qr.supportsPhoneHotspot && qr.pwd.isEmpty()
        // Phone-hosts-hotspot (Zontes action=128 / no SoftAP pwd): dash joins the phone.
        if (qr.supportsPhoneHotspot && qr.pwd.isEmpty()) {
            joinPhoneHotspot(qr, gateOnAaSteady)
            return
        }
        // AUTO: P2P when the QR is P2P-only (incl. non-DIRECT SSIDs — join by MAC), or DIRECT-*.
        // SoftAP fallback remains in joinWifiP2p.onFailed for SoftAP-capable units.
        // Never force P2P when the QR is SoftAP-only (action bit3 clear) — Setup→P2P on those
        // bikes only burns 25s then falls back (Benelli TRK / bj* SSIDs in the field).
        val useP2p = when (transport) {
            WifiTransport.P2P -> qr.supportsP2p || !qr.supportsAp
            WifiTransport.AP -> false
            WifiTransport.AUTO ->
                (qr.supportsP2p && !qr.supportsAp) ||
                    (qr.ssid.startsWith("DIRECT-", ignoreCase = true) &&
                        (qr.supportsP2p || !qr.supportsAp))
        }
        // Per-bike memory refines AUTO only (an explicit P2P/AP setting is the rider's call): once a
        // transport has produced a live link for THIS bike, use it and skip the dead path. Some dashes
        // advertise DIRECT-* + SoftAP, so AUTO tries P2P first and burns the whole timeout on every
        // connect even when P2P never forms a group on this phone, while SoftAP connects in seconds.
        val remembered = if (transport == WifiTransport.AUTO) BikeMemory.winningTransport(this, qr.ssid) else null
        val effUseP2p = when {
            remembered == "AP" && qr.supportsAp -> false
            remembered == "P2P" && qr.supportsP2p -> true
            else -> useP2p
        }
        if (remembered != null && effUseP2p != useP2p) {
            log("→ transport memory: '$remembered' connected before for '${qr.ssid}' — using it, skipping the dead path")
        }
        if (transport == WifiTransport.P2P && !useP2p) {
            log(
                "→ Setup Wi‑Fi transport is P2P but QR is SoftAP-only " +
                    "(action=${qr.action} ssid=${qr.ssid}) — joining SoftAP instead",
            )
        }
        if (effUseP2p) {
            val isDirect = qr.ssid.startsWith("DIRECT-", ignoreCase = true)
            // P2P-only QRs with a SoftAP-style SSID and a password burn ~40s on MAC ERROR
            // (Voge-5G / ZT5G…). Prefer SoftAP immediately, MAC or not: the Zontes T350X (QR
            // action=8 + ssid ZT5G… + pwd + mac, 20 Oct 2026) never formed a P2P group, then joined
            // its SoftAP in 3 s.
            if (!isDirect && qr.pwd.isNotEmpty()) {
                log(
                    "→ QR says P2P-only; SSID '${qr.ssid}' is not DIRECT-* and has a password — " +
                        "joining SoftAP first (skip Wi‑Fi Direct)",
                )
            } else {
                if (!isDirect) {
                    log(
                        "→ QR says P2P-only; SSID '${qr.ssid}' is not DIRECT-* — " +
                            "trying Wi‑Fi Direct by MAC (then SoftAP fallback)",
                    )
                }
                joinWifiP2p(qr, gateOnAaSteady)
                return
            }
        }
        // Wi‑Fi Direct dash whose group we join as a normal network (Zontes T350X: QR action=8 with
        // ssid + password). Its network rarely appears in plain scans: probe for it by name and keep
        // Wi‑Fi Direct discovery running alongside (see [P2pWarmUp]).
        val p2pGroupAsAp = qr.supportsP2p && !qr.supportsAp && qr.pwd.isNotEmpty() &&
            !qr.ssid.startsWith("DIRECT-", ignoreCase = true)
        if (p2pGroupAsAp) P2pWarmUp.start(applicationContext, qr, LogBus::log)
        BikeWifi.reuseOrJoin(
            context = applicationContext,
            ssid = qr.ssid,
            psk = qr.pwd,
            hidden = p2pGroupAsAp,
            onAvailable = { network ->
                WifiGate.cancelNotification(applicationContext)
                P2pWarmUp.stop("bike Wi‑Fi joined")
                // SoftAP got Wi-Fi up for this bike → remember it so AUTO skips P2P next time.
                BikeMemory.setWinningTransport(applicationContext, qr.ssid, "AP")
                if (gateOnAaSteady) {
                    LogBus.log("→ bike Wi-Fi bound (waiting for AA video to go steady)")
                    BikeLink.markWifiReady(network)
                } else {
                    // Map / Mirror: no AA gating — rebuild PXC immediately on the bound network.
                    ConnectionState.set(Phase.PXC_CONNECTING)
                    LogBus.log("→ Wi-Fi bound; starting EasyConn PXC flow …")
                    try {
                        (BikeLink.prober ?: prober).start(network ?: BikeWifi.currentNetwork)
                    } catch (e: Exception) {
                        LogBus.log("prober start failed: $e")
                    }
                }
            },
            onLost = { LogBus.log("bike network lost") },
            log = LogBus::log,
        )
    }

    /**
     * Dash is the Wi‑Fi client (Carbit `action=128`). Android cannot create a hotspot with the
     * dash SSID/password for us — show assist dialog, open tether settings, then poll for EasyConn.
     */
    private fun joinPhoneHotspot(qr: QrData, gateOnAaSteady: Boolean) {
        LogBus.log(
            "→ phone-hotspot mode (action=${qr.action} mac=${qr.mac}) — " +
                "assist dialog (app cannot create AP; set dash SSID/pwd in system hotspot)",
        )
        ConnectionState.set(Phase.JOINING_WIFI, getString(R.string.main_phone_hotspot_status))
        // v2.3: do what Carbit Ride does — our own hotspot + its details to the dash over Bluetooth.
        if (CarbitBtNet.findDash(this, qr.mac) != null) {
            Thread({
                val ok = CarbitBtNet.run(applicationContext, qr.mac)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (ok) startPhoneHotspotScan(gateOnAaSteady) else showHotspotAssist(qr, gateOnAaSteady)
                }
            }, "carbit-btnet").start()
            return
        }
        showHotspotAssist(qr, gateOnAaSteady)
    }

    private fun showHotspotAssist(qr: QrData, gateOnAaSteady: Boolean) {
        PhoneHotspotAssist.showSetupDialog(
            activity = this,
            qr = qr,
            onContinue = { startPhoneHotspotScan(gateOnAaSteady) },
            onCancel = {
                ConnectionState.set(Phase.ERROR, getString(R.string.main_phone_hotspot_cancelled))
            },
        )
    }

    /** Poll for tether iface (~45s) then NSD / subnet EasyConn scan. */
    private fun startPhoneHotspotScan(gateOnAaSteady: Boolean) {
        // 125M (18 Oct): the dash told us over BLE that it joined OUR hotspot and gave its address —
        // go straight there. Scanning for a "tether interface" missed the local-only hotspot.
        CarbitBleNet.takeJoined()?.let { (us, dash) ->
            ConnectionState.set(Phase.JOINING_WIFI, getString(R.string.main_phone_hotspot_status))
            Thread({
                try {
                    val bind = java.net.InetAddress.getByName(us) as java.net.Inet4Address
                    val peer = java.net.InetAddress.getByName(dash) as java.net.Inet4Address
                    LogBus.log("[HOTSPOT] dash is on our own hotspot at $dash (we are $us) — no scan needed")
                    hotspotHandOff(bind, peer, gateOnAaSteady)
                } catch (e: Exception) {
                    LogBus.log("[HOTSPOT] direct hand-off failed: $e")
                    runOnUiThread { ConnectionState.set(Phase.ERROR, str(R.string.hotspot_failed)) }
                }
            }, "phone-hotspot-direct").apply { isDaemon = true }.start()
            return
        }
        val creds = PhoneHotspotAssist.loadCreds(this)
        if (creds.ssid.isNotEmpty()) {
            Toast.makeText(
                this,
                getString(R.string.main_phone_hotspot_waiting_named, creds.ssid),
                Toast.LENGTH_LONG,
            ).show()
        } else {
            Toast.makeText(this, R.string.main_phone_hotspot_hint, Toast.LENGTH_LONG).show()
        }
        ConnectionState.set(Phase.JOINING_WIFI, getString(R.string.main_phone_hotspot_status))
        Thread({
            try {
                var subnets = emptyList<PhoneHotspotScan.Subnet>()
                val pollRounds = 30 // ~45s at 1.5s
                for (i in 0 until pollRounds) {
                    if (ConnectionState.phase == Phase.STOPPED) return@Thread
                    subnets = PhoneHotspotAssist.subnets(this)
                    if (subnets.isNotEmpty()) break
                    if (i == 0 || i % 5 == 0) {
                        LogBus.log(
                            "[HOTSPOT] waiting for tether interface… " +
                                "(${i + 1}/$pollRounds) set Android hotspot" +
                                creds.ssid.takeIf { it.isNotEmpty() }?.let { " SSID='$it'" }.orEmpty(),
                        )
                    }
                    try {
                        Thread.sleep(1_500)
                    } catch (_: InterruptedException) {
                        return@Thread
                    }
                }
                if (subnets.isEmpty()) {
                    // What the phone does have, so a log tells "hotspot off" from "hotspot not recognised".
                    LogBus.log("[HOTSPOT] interfaces: " + PhoneHotspotScan.snapshotInterfaces()
                        .filter { it.isUp && !it.isLoopback }
                        .joinToString(" · ") { i -> i.name + " " + i.addresses.filter { it.first is java.net.Inet4Address }.joinToString(",") { "${it.first.hostAddress}/${it.second}" } })
                    LogBus.log(
                        "[HOTSPOT] no tether interface after wait — open hotspot settings " +
                            "and set the dash SSID/password, then Connect again",
                    )
                    runOnUiThread {
                        ConnectionState.set(Phase.ERROR, getString(R.string.main_phone_hotspot_no_iface))
                        MaterialAlertDialogBuilder(this)
                            .setTitle(R.string.main_phone_hotspot_dialog_title)
                            .setMessage(R.string.main_phone_hotspot_no_iface)
                            .setPositiveButton(R.string.main_phone_hotspot_open_settings) { _, _ ->
                                PhoneHotspotAssist.openHotspotSettings(this)
                            }
                            .setNegativeButton(android.R.string.ok, null)
                            .show()
                    }
                    return@Thread
                }
                val subnet = subnets.first()
                LogBus.log(
                    "[HOTSPOT] using ${subnet.interfaceName} " +
                        "${subnet.localAddress.hostAddress}/${subnet.prefixLength}",
                )
                // Prefer NSD first (works when multicast reaches the tether iface).
                val nsd = EasyConnDiscovery.discoverNsd(applicationContext, LogBus::log)
                val peer = nsd?.host
                    ?: PhoneHotspotScan.findEasyConnPeer(subnet, LogBus::log)
                if (peer == null) {
                    runOnUiThread {
                        ConnectionState.set(Phase.ERROR, getString(R.string.main_phone_hotspot_no_peer))
                        Toast.makeText(
                            this,
                            getString(R.string.main_phone_hotspot_no_peer),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                    return@Thread
                }
                hotspotHandOff(subnet.localAddress, peer, gateOnAaSteady)
            } catch (e: Exception) {
                LogBus.log("[HOTSPOT] failed: $e")
                runOnUiThread {
                    ConnectionState.set(Phase.ERROR, str(R.string.hotspot_not_found))
                }
            }
        }, "phone-hotspot-scan").apply { isDaemon = true }.start()
    }

    /** Dash found on the phone's hotspot: hand the link to EasyConn (now, or once AA is steady). */
    private fun hotspotHandOff(bindIp: java.net.Inet4Address, peer: java.net.Inet4Address, gateOnAaSteady: Boolean) {
        runOnUiThread {
            WifiGate.cancelNotification(applicationContext)
            if (gateOnAaSteady) {
                LogBus.log(
                    "→ hotspot peer ${peer.hostAddress} (waiting for AA); " +
                        "bind=${bindIp.hostAddress}",
                )
                BikeLink.markP2pReady(bindIp, peer)
            } else {
                ConnectionState.set(Phase.PXC_CONNECTING)
                LogBus.log("→ hotspot peer ${peer.hostAddress}; starting EasyConn PXC …")
                try {
                    (BikeLink.prober ?: prober).start(
                        network = null,
                        gatewayOverride = peer,
                        bindIpOverride = bindIp,
                    )
                } catch (e: Exception) {
                    LogBus.log("prober start failed: $e")
                }
            }
        }
    }

    /** Wi‑Fi Direct Group Owner path (CL‑C450 / some DIRECT- SSIDs / Zontes MAC join). */
    /** A Wi‑Fi Direct join waiting for its permission answer. */
    private var pendingP2p: Pair<QrData, Boolean>? = null

    private fun joinWifiP2p(qr: QrData, gateOnAaSteady: Boolean) {
        if (!WifiGate.ensureEnabledOrPrompt(this)) return
        if (!BikeWifiP2p.hasPermission(this)) {
            // Without it every Wi‑Fi Direct call fails with a bare ERROR (350D, 20 Oct 2026).
            LogBus.log("→ Wi‑Fi Direct needs ${BikeWifiP2p.permissionName().substringAfterLast('.')} — asking")
            pendingP2p = qr to gateOnAaSteady
            ActivityCompat.requestPermissions(this, arrayOf(BikeWifiP2p.permissionName()), REQ_P2P_PERM)
            return
        }
        LogBus.log("→ joining via Wi‑Fi Direct (P2P)")
        // How long to wait for a P2P group before failing over to SoftAP:
        //  - "P2P" remembered  → proven P2P device on this phone; give it the full window.
        //  - SoftAP advertised → a working fallback exists, so bail (12s) when P2P is hopeless
        //    (some phones ERROR on every join attempt in <1s but the group never forms).
        //  - otherwise (P2P-only) → full window; there is nothing to fall back to.
        val known = BikeMemory.winningTransport(this, qr.ssid)
        val p2pTimeout = when {
            known == "P2P" -> BikeWifiP2p.CONNECT_TIMEOUT_MS
            qr.supportsAp && qr.pwd.isNotEmpty() -> 12_000L
            else -> BikeWifiP2p.CONNECT_TIMEOUT_MS
        }
        BikeWifiP2p.connect(
            context = applicationContext,
            qr = qr,
            timeoutMs = p2pTimeout,
            onConnected = { bindIp, gatewayIp ->
                WifiGate.cancelNotification(applicationContext)
                // P2P actually formed a group for this bike → remember it (some DIRECT-* bikes need P2P).
                BikeMemory.setWinningTransport(applicationContext, qr.ssid, "P2P")
                if (gateOnAaSteady) {
                    LogBus.log("→ P2P bound (waiting for AA video); bike=${gatewayIp.hostAddress}")
                    BikeLink.markP2pReady(bindIp, gatewayIp)
                } else {
                    ConnectionState.set(Phase.PXC_CONNECTING)
                    LogBus.log("→ P2P bound; starting EasyConn PXC flow …")
                    try {
                        (BikeLink.prober ?: prober).start(
                            network = null,
                            gatewayOverride = gatewayIp,
                            bindIpOverride = bindIp,
                        )
                    } catch (e: Exception) {
                        LogBus.log("prober start failed: $e")
                    }
                }
            },
            onFailed = { reason ->
                if (qr.pwd.isEmpty() || qr.ssid.startsWith("PHONE-HOTSPOT", ignoreCase = true)) {
                    // v2.3 · Zontes 350D (QR with only mac + name): Wi‑Fi Direct never formed a group.
                    // If the dash's own group shows up in the scan cache (same name, or the QR address
                    // apart from the first octet), join it like a normal network instead: open if it
                    // is open, else with the Carbit default password seen on other Carbit dashes.
                    val seen = P2pWarmUp.matchingScanResults(applicationContext, qr.name ?: qr.ssid, qr.mac)
                    seen.take(3).forEach {
                        @Suppress("DEPRECATION")
                        LogBus.log("[P2P] dash network in the scan cache: '${it.SSID}' ${it.BSSID} ${it.frequency} MHz ${it.level} dBm ${it.capabilities}")
                    }
                    val legacy = seen.firstOrNull()
                    @Suppress("DEPRECATION")
                    val legacySsid = legacy?.SSID?.takeIf { it.isNotBlank() }
                    if (legacy != null && legacySsid != null && !qr.ssid.startsWith("PHONE-HOTSPOT", ignoreCase = true)) {
                        val caps = legacy.capabilities.orEmpty()
                        val open = !caps.contains("WPA") && !caps.contains("SAE") && !caps.contains("WEP") && !caps.contains("PSK")
                        val psk = if (open) "" else CARBIT_DEFAULT_PSK
                        LogBus.log("P2P join failed: $reason — trying the dash's network '$legacySsid' as normal Wi‑Fi (${if (open) "open" else "Carbit default password"})")
                        if (!WifiGate.ensureEnabledOrNotify(applicationContext)) return@connect
                        BikeWifi.join(
                            context = applicationContext,
                            ssid = legacySsid,
                            psk = psk,
                            onAvailable = { network ->
                                WifiGate.cancelNotification(applicationContext)
                                LogBus.log("[P2P] joined the dash's network '$legacySsid' as normal Wi‑Fi")
                                if (gateOnAaSteady) BikeLink.markWifiReady(network)
                                else {
                                    ConnectionState.set(Phase.PXC_CONNECTING)
                                    try { (BikeLink.prober ?: prober).start(network) } catch (e: Exception) { LogBus.log("prober start failed: $e") }
                                }
                            },
                            onLost = { LogBus.log("bike network lost") },
                            log = LogBus::log,
                        )
                        return@connect
                    }
                    if (seen.isEmpty()) LogBus.log("[P2P] no network from the dash in the scan cache (name '${qr.name ?: qr.ssid}', address ${qr.mac})")
                    LogBus.log("P2P join failed: $reason — no SoftAP credentials to fall back to")
                    ConnectionState.set(Phase.ERROR, str(R.string.p2p_failed))
                    return@connect
                }
                LogBus.log("P2P join failed: $reason — falling back to AP join")
                if (!WifiGate.ensureEnabledOrNotify(applicationContext)) return@connect
                BikeWifi.join(
                    context = applicationContext,
                    ssid = qr.ssid,
                    psk = qr.pwd,
                    onAvailable = { network ->
                        WifiGate.cancelNotification(applicationContext)
                        // SoftAP fallback connected → remember AP so AUTO goes straight here next time.
                        BikeMemory.setWinningTransport(applicationContext, qr.ssid, "AP")
                        if (gateOnAaSteady) BikeLink.markWifiReady(network)
                        else {
                            ConnectionState.set(Phase.PXC_CONNECTING)
                            try {
                                (BikeLink.prober ?: prober).start(network)
                            } catch (e: Exception) {
                                LogBus.log("prober start failed: $e")
                            }
                        }
                    },
                    onLost = { LogBus.log("bike network lost") },
                    log = LogBus::log,
                )
            },
            log = LogBus::log,
        )
    }

    private fun ensureLocationPermission() {
        // Some OEMs require fine location to associate via WifiNetworkSpecifier.
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 1,
            )
        }
    }

    /**
     * Look up [dest] (location-biased when possible), then fire Google Maps navigation with
     * lat/lng so Android Auto gets a clean destination instead of an ambiguous free-text query.
     */
    private fun sendDestinationToAndroidAuto(dest: String) {
        Toast.makeText(this, getString(R.string.main_sent_aa, dest), Toast.LENGTH_SHORT).show()
        log("[search] looking the place up…")
        val near = lastKnownLatLon()
        NominatimSearch.searchAsync(
            query = dest,
            nearLat = near?.first,
            nearLon = near?.second,
            onResult = { places ->
                runOnUiThread {
                    val best = places.firstOrNull()
                    if (best != null) {
                        // Prefer the place name (city) so Maps starts guidance to that place;
                        // bare lat/lon with a "(label)" suffix was opening Maps with an empty search.
                        val place = best.name.ifBlank { dest }
                        log("[search] found it")
                        if (!NavLauncher.navigate(this, place, ::log)) {
                            NavLauncher.navigateLatLon(this, best.lat, best.lon, place, ::log)
                        }
                    } else {
                        log("[search] not found — Google Maps gets the text")
                        NavLauncher.navigate(this, dest, ::log)
                    }
                }
            },
            onError = { err ->
                runOnUiThread {
                    log("[search] failed ($err) — Google Maps gets the text")
                    NavLauncher.navigate(this, dest, ::log)
                }
            },
        )
    }

    private fun lastKnownLatLon(): Pair<Double, Double>? {
        return try {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
            ) {
                return null
            }
            val lm = getSystemService(LOCATION_SERVICE) as android.location.LocationManager
            val loc = lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER)
            if (loc != null) loc.latitude to loc.longitude else null
        } catch (_: Exception) {
            null
        }
    }

    private fun stopEverything() {
        log("→ stopping everything (Android Auto + bike)")
        Dashboard.reset()
        try { AaVideoBridge.onSteadyVideo = null } catch (_: Exception) {}
        try { AndroidAutoService.stop(this) } catch (e: Exception) { log("AA stop: $e") }
        try { if (::prober.isInitialized) prober.stop() } catch (e: Exception) { log("prober stop: $e") }
        ProjectionHolder.projection?.let { try { it.stop() } catch (_: Exception) {} }
        ProjectionHolder.projection = null
        try { ProjectionService.stop(this) } catch (e: Exception) { log("projection stop: $e") }
        try { DashClockBle.stop() } catch (_: Exception) {}
        try { BikeWifi.releaseSession(this, ::log) } catch (e: Exception) { log("wifi leave: $e") }
        ConnectionState.set(Phase.STOPPED, "")
    }

    /**
     * Mirror button: if already projecting, arm screen capture and re-link as mirror;
     * otherwise start mirror flow (consent then connect).
     */
    private fun onMirrorPressed() {
        // parsec82 TRK 702 X (2026-07-30): tapping Mirror again while frames were still flowing
        // tore down a live PXC session (freeze → second tap recovery). Ignore duplicate taps
        // when mirroring and we sent a frame recently; allow retry when stalled/frozen.
        val mirroring =
            ConnectionState.phase == Phase.MIRRORING || ConnectionState.phase == Phase.RECONNECTING
        val ms = BikeLink.prober?.msSinceLastFrame() ?: Long.MAX_VALUE
        if (mirroring && ms < 15_000L) {
            log("→ Mirror: already mirroring (last frame ${ms}ms ago) — ignore duplicate tap")
            Toast.makeText(
                this,
                str(R.string.mirror_already),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        log("→ Mirror: cast phone screen to dash")
        pendingAaStart = false
        MirrorOrientationLock.apply(this)
        ensureLocationPermission()
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val intent = if (Build.VERSION.SDK_INT >= 34) {
                mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForUserChoice())
            } else {
                Toast.makeText(
                    this,
                    str(R.string.mirror_whole),
                    Toast.LENGTH_LONG,
                ).show()
                mpm.createScreenCaptureIntent()
            }
            projectionLauncher.launch(intent)
        } catch (e: Exception) {
            log("mirror start failed ($e)")
        }
    }

    private fun maybeCheckUpdate() {
        Thread {
            val release = try {
                UpdateChecker.check(this, manual = false)
            } catch (_: Exception) {
                null
            } ?: return@Thread
            runOnUiThread { if (!isFinishing && !isDestroyed) ReleaseNotes.show(this, release) }
        }.start()
    }

    private fun log(msg: String) = LogBus.log(msg)

    /** After screen-capture consent: connect using saved bike or scan. */
    private fun startMirrorLink() {
        val saved = BikeMemory.lastQr(this)
        if (saved != null) {
            log("→ Mirror: reusing saved bike '${BikeMemory.lastBikeName(this)}'")
            // Drop AA / Map / old PXC; keep the MediaProjection token we just armed.
            tearDownForModeSwitch(clearMirror = false)
            applyProfile(saved)
            MirrorOrientationLock.apply(this)
            ConnectionState.set(Phase.MIRRORING, BikeMemory.lastBikeName(this) ?: saved.ssid)
            joinWifi(saved, gateOnAaSteady = false)
            // Single-app MediaProjection only emits while the shared app is visible. Leaving this
            // Activity on top → capture visible=false → black dash / framesSent=0.
            moveTaskToBack(true)
            Toast.makeText(
                this,
                getString(R.string.main_mirror_leave_shared_app),
                Toast.LENGTH_LONG,
            ).show()
        } else {
            log("→ Mirror: scan the dash QR…")
            scanLauncher.launch(Intent(this, QrScanActivity::class.java))
        }
    }

    // ── tabs

    enum class Tab(@StringRes val title: Int, @DrawableRes val icon: Int, val container: Int) {
        /** Connect, and what the bike's screen shows. */
        DASH(R.string.tab_dash, R.drawable.ic_dash, R.id.tab_dash),
        /** Where to, this ride's numbers, the parked bike, saved rides. */
        RIDE(R.string.tab_ride, R.drawable.ic_navigation, R.id.tab_ride),
        SETTINGS(R.string.tab_settings, R.drawable.ic_settings, R.id.tab_settings),
    }

    private var tab = Tab.DASH
    private val backToDash = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = showTab(Tab.DASH)
    }

    private fun setupTabs(saved: Bundle?) {
        val bar = findViewById<BottomNavigationView>(R.id.tabs)
        for (t in Tab.entries) bar.menu.add(0, t.ordinal + 1, t.ordinal, t.title).setIcon(t.icon)
        bar.setOnItemSelectedListener { item ->
            val to = Tab.entries[item.itemId - 1]
            if (tab != to) showTab(to)
            true
        }
        markTab()
        onBackPressedDispatcher.addCallback(this, backToDash)
        val start = saved?.getInt(STATE_TAB, 0) ?: 0
        if (start != 0) showTab(Tab.entries[start])
    }

    /** The open one, in the bar. A screen reader says it is selected. */
    private fun markTab() {
        findViewById<BottomNavigationView>(R.id.tabs).menu.findItem(tab.ordinal + 1).isChecked = true
    }

    /** The two fragments are created when first opened, and only run (resumed) while they are on screen. */
    fun showTab(to: Tab) {
        tab = to
        markTab()
        val change = supportFragmentManager.beginTransaction()
        for (t in Tab.entries) {
            findViewById<View>(t.container).visibility = if (t == to) View.VISIBLE else View.GONE
            if (t == Tab.DASH) continue
            val f = supportFragmentManager.findFragmentById(t.container)
            if (f != null) change.setMaxLifecycle(f, if (t == to) Lifecycle.State.RESUMED else Lifecycle.State.STARTED)
            else if (t == to) change.add(t.container, if (t == Tab.RIDE) RideFragment() else SettingsFragment())
        }
        change.commitNowAllowingStateLoss()
        backToDash.isEnabled = to != Tab.DASH
        if (to == Tab.DASH) { renderDashTab(); renderDesign() }   // "Light or dark" may have been changed in Settings
    }

    private fun maybeShowTab(intent: Intent?) {
        val name = intent?.getStringExtra(EXTRA_TAB) ?: return
        intent.removeExtra(EXTRA_TAB)
        Tab.entries.firstOrNull { it.name == name }?.let { showTab(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, tab.ordinal)
    }

    // ── Dash tab

    private fun setupDashTab() {
        findViewById<TextView>(R.id.brand_title).showBrand()
        findViewById<TextView>(R.id.hus_title).icon(R.drawable.ic_alert_triangle)
        findViewById<View>(R.id.dash_design).setOnClickListener { DesignActivity.start(this) }
        choice(R.id.show_dashboard, R.drawable.ic_gauge, R.string.dash_dashboard, R.string.dash_dashboard_sub) { showOnDash(dashboard = true) }
        choice(R.id.show_android_auto, R.drawable.ic_navigation, R.string.dash_android_auto, R.string.dash_android_auto_sub) { showOnDash(dashboard = false) }
        choice(R.id.show_mirror, R.drawable.ic_smartphone, R.string.main_mirror, R.string.dash_mirror_sub) { pickMirror() }
        choice(R.id.btn_hud_view, R.drawable.ic_dash, R.string.hud_dash_view) { startActivity(Intent(this, HudViewActivity::class.java)) }
        choice(R.id.btn_controls, R.drawable.ic_sliders, R.string.controls_controls) { startActivity(Intent(this, ControlsActivity::class.java)) }
        choice(R.id.btn_adjust, R.drawable.ic_crosshair, R.string.dash_adjust) { ScreenFitActivity.start(this) }
        choice(R.id.btn_clock, R.drawable.ic_clock, R.string.dash_clock) { setDashClock() }
    }

    /** Fills a row (icon, title, what it is, mark on the chosen one) or, without [sub], a small tile. */
    private fun choice(id: Int, @androidx.annotation.DrawableRes icon: Int, title: Int, sub: Int = 0, action: () -> Unit) {
        val box = findViewById<LinearLayout>(id)
        val dp = resources.displayMetrics.density
        val size = (24 * dp).toInt()
        fun label(text: Int, sp: Float, color: Int, bold: Boolean) = TextView(this).apply {
            setText(text)
            textSize = sp
            setTextColor(getColor(color))
            if (bold) typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.aun_sans_semibold)
        }
        box.addView(iconView(this, icon, getColor(R.color.accent)), LinearLayout.LayoutParams(size, size))
        if (sub == 0) box.addView(label(title, 12f, R.color.text_primary, true).apply {
            maxLines = 2
            gravity = android.view.Gravity.CENTER
            setPadding(0, (6 * dp).toInt(), 0, 0)
        }) else {
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(title, 16f, R.color.text_primary, true))
                addView(label(sub, 14f, R.color.text_secondary, false))
            }
            box.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = (16 * dp).toInt(); marginEnd = (12 * dp).toInt() })
            // Only shows it: the whole row is what is tapped, and what a screen reader reads.
            box.addView(MaterialRadioButton(this).apply {
                tag = MARK
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                minimumWidth = 0; minWidth = 0
            })
        }
        box.setOnClickListener { action() }
    }

    /** The phone mirror is what Connect starts. Not kept: Android asks for permission to show the screen every time. */
    private var mirrorPicked = false

    private fun pickMirror() {
        mirrorPicked = true
        if (sessionAlive()) onMirrorPressed()   // already on the dash: switch now
        renderDashTab()
    }

    /**
     * Dashboard or Android Auto: both run on the same connection, so while it is up this is instant. If the phone
     * mirror is on the dash, it is replaced; if nothing is, the choice waits for Connect.
     */
    private fun showOnDash(dashboard: Boolean) {
        Dashboard.setStartsOnConnect(this, dashboard)
        mirrorPicked = false
        when {
            Dashboard.canSwitch() -> Dashboard.show(this, dashboard)
            ConnectionState.phase == Phase.MIRRORING -> BikeMemory.lastQr(this)?.let { startAaFlow(it) }
        }
        renderDashTab()
    }

    /** The design whose picture is on the Dash tab, with light or dark and the bike's gauges. */
    private var designShown = ""

    /** Once it is known how wide the picture is: another tab may be showing. */
    private fun renderDesign() = findViewById<View>(R.id.design_picture).doOnLayout { renderDesign(it.width) }

    private fun renderDesign(width: Int) {
        if (isDestroyed || width == 0) return
        val id = DashDesign.chosen(this)
        val key = "$width|$id|${DashPhoto.version(this)}|${NightPrefs.isNightNow(this)}|${BikeScale.of(this)}"
        if (key == designShown) return
        designShown = key
        Thread({
            val (name, picture) = try { DesignActivity.preview(this, id, width) } catch (e: Exception) { log("[DASHBOARD] no preview of $id: $e"); return@Thread }
            runOnUiThread {
                if (isDestroyed || key != designShown) return@runOnUiThread
                findViewById<TextView>(R.id.design_name).text = getString(R.string.design_short) + ": " + name
                findViewById<ImageView>(R.id.design_picture).setImageBitmap(picture)
                findViewById<View>(R.id.dash_design).contentDescription = getString(R.string.design_title) + ": " + name
            }
        }, "design-preview").start()
    }

    private fun renderDashTab() {
        val phase = ConnectionState.phase
        val live = sessionAlive(phase)
        findViewById<View>(R.id.live_section).visibility = if (live) View.VISIBLE else View.GONE
        // Android Auto, with or without our dashboard on top, or else the phone's own screen.
        val other = when {
            phase == Phase.MIRRORING -> true
            phase.busy -> ProjectionHolder.projection != null
            else -> !live && mirrorPicked
        }
        val dashboard = if (Dashboard.canSwitch()) Dashboard.shown else Dashboard.startsOnConnect(this)
        select(R.id.show_dashboard, !other && dashboard)
        select(R.id.show_android_auto, !other && !dashboard)
        select(R.id.show_mirror, other)
        findViewById<View>(R.id.dash_design).visibility = if (!other && dashboard) View.VISIBLE else View.GONE
        // The mirror can take over while projecting, but not halfway through connecting.
        val canStart = !phase.busy || live
        findViewById<View>(R.id.show_mirror).apply {
            isEnabled = canStart
            alpha = if (canStart) 1f else 0.4f
        }
    }

    private fun select(id: Int, on: Boolean) {
        val row = findViewById<View>(id)
        row.isSelected = on
        row.findViewWithTag<MaterialRadioButton>(MARK).isChecked = on
    }

    /** Set the dash clock again (one extra resync). */
    private fun setDashClock() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.clock_fix_title)
            .setMessage(R.string.clock_fix_body)
            .setPositiveButton(R.string.clock_fix_ok) { _, _ ->
                val ok = BikeLink.prober?.requestClockResync() == true
                log(if (ok) "→ rider: set the dash clock (manual resync)" else "→ rider: set the dash clock — no live link")
                if (!ok) Toast.makeText(this, R.string.clock_fix_not_connected, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ── called from the other tabs

    /** Go to [dest] (an address or a place name) in Google Maps: on the dash with Android Auto, or else on the phone. */
    fun navigateTo(dest: String, name: String = dest) {
        if (AaVideoBridge.pipeline != null) {
            // A spot picked on the map needs no looking up.
            if (!SPOT.matches(dest)) return sendDestinationToAndroidAuto(dest)
            Toast.makeText(this, getString(R.string.main_sent_aa, name), Toast.LENGTH_SHORT).show()
        }
        if (!NavLauncher.navigate(this, dest, ::log)) Toast.makeText(this, R.string.main_no_google_maps, Toast.LENGTH_SHORT).show()
    }

    companion object {
        /** The rider went to Android Auto's settings to start its server for a connection. Outlives this screen being made again. */
        @Volatile private var husOpened = false

        private const val EXTRA_TAB = "tab"
        private val SPOT = Regex("-?\\d+\\.\\d+,-?\\d+\\.\\d+")
        private const val STATE_TAB = "tab"
        private const val MARK = "mark"

        /** From anywhere: back to the app on [tab]. */
        fun open(ctx: Context, tab: Tab) {
            if (ctx is MainActivity) return ctx.showTab(tab)
            ctx.startActivity(
                Intent(ctx, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(EXTRA_TAB, tab.name),
            )
        }

        const val EXTRA_BT_TRIGGER = "bt_trigger"
        /** Don't connect by itself until the app is next started (the rider left the first-run guide without connecting). */
        internal fun holdAutoConnect() { autoConnectStarted = true }

        const val EXTRA_WIDGET_CONNECT = "widget_connect"
        private const val CANCEL_LOCK_MS = 3_000L
        @Volatile private var connectStartedAt = 0L
        /** From "Fit to dash": restart Android Auto so a new panel shape takes effect. */
        const val EXTRA_RECONNECT = "fit_reconnect"
        private const val REQ_BT_FOR_AA = 4
        private const val REQ_NEARBY_UPFRONT = 7343
        private const val REQ_P2P_PERM = 7344
        /** Group password of the Carbit Wi‑Fi Direct dashes we know (CFMoto 800MT "DIRECT-CF-…" QR). */
        private const val CARBIT_DEFAULT_PSK = "12345678"
        private const val REQ_LOCAL_NET = 7345
        /** Android 17 (API 37); spelled out while compileSdk is older. */
        private const val PERM_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
        private const val KEY_XIAOMI_AUTOSTART_ASKED = "xiaomi_autostart_asked"
        internal const val PREFS_PERMS = "perm_flow"
        internal const val KEY_BT_ASKED = "bt_asked"
        internal const val KEY_MIC_ASKED = "mic_asked"
        internal const val KEY_MIC_DECLINED = "mic_declined_at"
        private const val REQ_MIC_FOR_AA = 7342
        @Volatile private var autoConnectStarted = false
        /** So the "idle/not-in-range" reason is logged once, not on every onResume retry. */
        @Volatile private var autoConnectSkipLogged = false
    }
}
