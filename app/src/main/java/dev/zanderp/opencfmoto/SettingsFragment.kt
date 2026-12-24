// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.fragment.app.Fragment
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import java.io.File

/**
 * Settings tab. First the checklist of what Android Auto on the dash needs (install, permissions, head-unit mode),
 * then everything adjustable, in sections that open on tap. Status is re-read in [onResume], so coming back from a
 * permission prompt or the Play Store ticks the steps.
 */
class SettingsFragment : Fragment(R.layout.fragment_settings) {
    private val act get() = requireActivity()
    private fun <T : View> findViewById(id: Int): T = requireView().findViewById(id)

    private lateinit var step1Title: TextView
    private lateinit var step1Btn: MaterialButton
    private lateinit var step2Title: TextView
    private lateinit var step2Btn: MaterialButton
    private lateinit var qualityDesc: TextView
    private lateinit var fitDesc: TextView
    private lateinit var mirrorOrientDesc: TextView
    private lateinit var powerDesc: TextView
    private lateinit var resDesc: TextView
    private lateinit var dpiDesc: TextView
    private lateinit var themeDesc: TextView
    private lateinit var dblTapDesc: TextView
    private lateinit var holdsDesc: TextView
    private lateinit var holdDesc: TextView
    private lateinit var profileDesc: TextView
    private lateinit var btStatus: TextView
    private lateinit var resumeBtn: MaterialButton

    private val importSettingsLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        importSettingsFromUri(uri)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        switchSync.clear()
        sections.clear()
        step1Title = findViewById(R.id.step1_title)
        step1Btn = findViewById(R.id.step1_btn)
        step2Title = findViewById(R.id.step2_title)
        step2Btn = findViewById(R.id.step2_btn)
        qualityDesc = findViewById(R.id.quality_desc)
        fitDesc = findViewById(R.id.fit_desc)
        mirrorOrientDesc = findViewById(R.id.mirror_orient_desc)
        powerDesc = findViewById(R.id.power_desc)
        resDesc = findViewById(R.id.res_desc)
        dpiDesc = findViewById(R.id.dpi_desc)
        themeDesc = findViewById(R.id.theme_desc)
        dblTapDesc = findViewById(R.id.dbltap_desc)
        holdsDesc = findViewById(R.id.holds_desc)
        holdDesc = findViewById(R.id.hold_desc)
        profileDesc = findViewById(R.id.profile_desc)
        btStatus = findViewById(R.id.bt_status)
        resumeBtn = findViewById(R.id.resume_perm_btn)

        step1Btn.setOnClickListener { openAndroidAuto() }
        step2Btn.setOnClickListener { requestMissingPermissions() }
        findViewById<MaterialButton>(R.id.step2_settings_btn).setOnClickListener { openAppSettings() }
        findViewById<MaterialButton>(R.id.step3_btn).setOnClickListener { openAndroidAutoSettings() }

        setupSections()
        bindSwitch(R.id.switch_autoconnect, { AppSettings.autoConnect(act) }) { AppSettings.setAutoConnect(act, it) }
        bindSwitch(R.id.switch_recovery, { AppSettings.autoRecovery(act) }) { AppSettings.setAutoRecovery(act, it) }
        bindSwitch(R.id.switch_log_trips, { AppSettings.logTrips(act) }) { AppSettings.setLogTrips(act, it) }
        bindSwitch(R.id.switch_parking, { RideExtras.parking(act) }) { RideExtras.setParking(act, it) }
        bindSwitch(R.id.switch_rain, { RideExtras.rain(act) }) { RideExtras.setRain(act, it) }
        bindSwitch(R.id.switch_turns, { NextTurn.enabled }) { NextTurn.setEnabled(act, it); if (it) toastNextConnect() }
        bindSwitch(R.id.switch_holds, { ButtonTimingPrefs.holdsEnabled(act) }) { ButtonTimingPrefs.setHoldsEnabled(act, it) }
        bindSwitch(R.id.switch_keep_wifi, { AppSettings.keepWifiAfterDisconnect(act) }) { AppSettings.setKeepWifiAfterDisconnect(act, it) }
        bindSwitch(R.id.switch_bt_clock, { AppSettings.bluetoothClockSync(act) }) { AppSettings.setBluetoothClockSync(act, it) }
        bindSwitch(R.id.switch_nontouch, { AppSettings.forceNonTouch(act) }) { AppSettings.setForceNonTouch(act, it); toastNextConnect() }
        bindSwitch(R.id.switch_forcetouch, { AppSettings.forceTouch(act) }) { AppSettings.setForceTouch(act, it); toastNextConnect() }
        bindSwitch(R.id.switch_secrets, { AppSettings.includeSecretsInLogs(act) }) { setSecrets(it) }

        findViewById<MaterialButton>(R.id.quality_smooth).setOnClickListener { setQuality(VideoQuality.SMOOTH) }
        findViewById<MaterialButton>(R.id.quality_balanced).setOnClickListener { setQuality(VideoQuality.BALANCED) }
        findViewById<MaterialButton>(R.id.quality_sharp).setOnClickListener { setQuality(VideoQuality.SHARP) }
        findViewById<MaterialButton>(R.id.fit_fill).setOnClickListener { setFit(ScreenFit.FILL) }
        findViewById<MaterialButton>(R.id.fit_fit).setOnClickListener { setFit(ScreenFit.FIT) }
        findViewById<MaterialButton>(R.id.fit_stretch).setOnClickListener { setFit(ScreenFit.STRETCH) }
        findViewById<MaterialButton>(R.id.mirror_orient_dash).setOnClickListener {
            setMirrorOrientation(MirrorOrientation.MATCH_DASH)
        }
        findViewById<MaterialButton>(R.id.mirror_orient_follow).setOnClickListener {
            setMirrorOrientation(MirrorOrientation.FOLLOW)
        }
        findViewById<MaterialButton>(R.id.mirror_orient_land).setOnClickListener {
            setMirrorOrientation(MirrorOrientation.LANDSCAPE)
        }
        findViewById<MaterialButton>(R.id.mirror_orient_port).setOnClickListener {
            setMirrorOrientation(MirrorOrientation.PORTRAIT)
        }
        findViewById<MaterialButton>(R.id.power_auto).setOnClickListener { setPower(PowerMode.AUTO) }
        findViewById<MaterialButton>(R.id.power_smooth).setOnClickListener { setPower(PowerMode.SMOOTH) }
        findViewById<MaterialButton>(R.id.power_balanced).setOnClickListener { setPower(PowerMode.BALANCED) }
        findViewById<MaterialButton>(R.id.power_saver).setOnClickListener { setPower(PowerMode.SAVER) }
        findViewById<MaterialButton>(R.id.res_auto).setOnClickListener { setResolution(ResolutionMode.AUTO) }
        findViewById<MaterialButton>(R.id.res_land_sd).setOnClickListener { setResolution(ResolutionMode.LANDSCAPE_SD) }
        findViewById<MaterialButton>(R.id.res_land_hd).setOnClickListener { setResolution(ResolutionMode.LANDSCAPE_HD) }
        findViewById<MaterialButton>(R.id.res_port_sd).setOnClickListener { setResolution(ResolutionMode.PORTRAIT_SD) }
        findViewById<MaterialButton>(R.id.res_port_hd).setOnClickListener { setResolution(ResolutionMode.PORTRAIT_HD) }
        findViewById<MaterialButton>(R.id.dpi_auto).setOnClickListener { setAaDpi(null) }
        findViewById<MaterialButton>(R.id.dpi_160).setOnClickListener { setAaDpi(160) }
        findViewById<MaterialButton>(R.id.dpi_180).setOnClickListener { setAaDpi(180) }
        findViewById<MaterialButton>(R.id.dpi_240).setOnClickListener { setAaDpi(240) }
        findViewById<MaterialButton>(R.id.dpi_320).setOnClickListener { setAaDpi(320) }
        findViewById<MaterialButton>(R.id.btn_bt_trigger).setOnClickListener { pickBtTrigger() }
        findViewById<MaterialSwitch>(R.id.switch_wait_for_bike).apply {
            isChecked = AppSettings.waitForBike(act)
            setOnCheckedChangeListener { _, on ->
                AppSettings.setWaitForBike(act, on)
                if (!on) BikeWatchService.stop(act)
            }
        }
        findViewById<MaterialSwitch>(R.id.switch_connect_sound).apply {
            isChecked = ConnectSound.enabled(act)
            setOnCheckedChangeListener { _, on ->
                ConnectSound.setEnabled(act, on)
                if (on) ConnectSound.preview(act)
                findViewById<android.view.View>(R.id.btn_connect_sound_style)?.isEnabled = on
            }
        }
        // Which chime: each choice plays as you pick it.
        findViewById<MaterialButton>(R.id.btn_connect_sound_style).apply {
            fun label() { text = getString(R.string.sound_style_button, getString(ConnectSound.style(act).labelRes)) }
            label()
            isEnabled = ConnectSound.enabled(act)
            setOnClickListener {
                val styles = ConnectSound.Style.values()
                var picked = styles.indexOf(ConnectSound.style(act))
                MaterialAlertDialogBuilder(act)
                    .setTitle(R.string.sound_style_title)
                    .setSingleChoiceItems(styles.map { getString(it.labelRes) }.toTypedArray(), picked) { _, i ->
                        picked = i
                        ConnectSound.preview(act, styles[i])
                    }
                    .setPositiveButton(android.R.string.ok) { _, _ -> ConnectSound.setStyle(act, styles[picked]); label() }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
        findViewById<MaterialButton>(R.id.theme_auto).setOnClickListener { setMapTheme(MapTheme.AUTO) }
        findViewById<MaterialButton>(R.id.theme_day).setOnClickListener { setMapTheme(MapTheme.DAY) }
        findViewById<MaterialButton>(R.id.theme_night).setOnClickListener { setMapTheme(MapTheme.NIGHT) }
        findViewById<MaterialButton>(R.id.dbltap_fast).setOnClickListener { setDoubleTap(DoubleTapDelay.FAST) }
        findViewById<MaterialButton>(R.id.dbltap_normal).setOnClickListener { setDoubleTap(DoubleTapDelay.NORMAL) }
        findViewById<MaterialButton>(R.id.dbltap_slow).setOnClickListener { setDoubleTap(DoubleTapDelay.SLOW) }
        findViewById<MaterialButton>(R.id.dbltap_very_slow).setOnClickListener {
            setDoubleTap(DoubleTapDelay.VERY_SLOW)
        }
        findViewById<MaterialButton>(R.id.hold_short).setOnClickListener { setLongPress(LongPressDelay.SHORT) }
        findViewById<MaterialButton>(R.id.hold_normal).setOnClickListener { setLongPress(LongPressDelay.NORMAL) }
        findViewById<MaterialButton>(R.id.hold_long).setOnClickListener { setLongPress(LongPressDelay.LONG) }
        findViewById<MaterialButton>(R.id.clockresync_smart).setOnClickListener { setClockResync(ClockResyncMode.SMART) }
        findViewById<MaterialButton>(R.id.clockresync_once).setOnClickListener { setClockResync(ClockResyncMode.ONCE) }
        findViewById<MaterialButton>(R.id.clockresync_off).setOnClickListener { setClockResync(ClockResyncMode.OFF) }
        findViewById<MaterialButton>(R.id.profile_auto).setOnClickListener { setProfileOverride(ProfileOverride.AUTO) }
        findViewById<MaterialButton>(R.id.profile_legacy).setOnClickListener { setProfileOverride(ProfileOverride.LEGACY) }
        findViewById<MaterialButton>(R.id.profile_nk800).setOnClickListener { setProfileOverride(ProfileOverride.NK800) }
        findViewById<MaterialButton>(R.id.profile_800mt).setOnClickListener { setProfileOverride(ProfileOverride.CFDL26_LAND) }
        findViewById<MaterialButton>(R.id.profile_1000mtx).setOnClickListener { setProfileOverride(ProfileOverride.CFDL26_PORT) }
        findViewById<MaterialButton>(R.id.profile_nk_adv).setOnClickListener { setProfileOverride(ProfileOverride.NK_ADV) }
        findViewById<MaterialButton>(R.id.profile_clc450).setOnClickListener { setProfileOverride(ProfileOverride.CLC450) }
        findViewById<MaterialButton>(R.id.btn_screen_margins).setOnClickListener { ScreenMarginsActivity.start(act) }
        findViewById<MaterialButton>(R.id.btn_fit_to_dash).icon(R.drawable.ic_crosshair)
        findViewById<MaterialButton>(R.id.btn_fit_to_dash).setOnClickListener { ScreenFitActivity.start(act) }
        findViewById<MaterialButton>(R.id.btn_custom_resolution).setOnClickListener { CustomResolutionActivity.start(act) }
        findViewById<MaterialButton>(R.id.transport_auto).setOnClickListener { setTransport(WifiTransport.AUTO) }
        findViewById<MaterialButton>(R.id.transport_ap).setOnClickListener { setTransport(WifiTransport.AP) }
        findViewById<MaterialButton>(R.id.transport_p2p).setOnClickListener { setTransport(WifiTransport.P2P) }
        findViewById<MaterialButton>(R.id.settings_share).setOnClickListener { shareSettingsJson() }
        findViewById<MaterialButton>(R.id.settings_import).setOnClickListener {
            importSettingsLauncher.launch(arrayOf("application/json", "text/*", "*/*"))
        }
        findViewById<MaterialButton>(R.id.bt_settings_btn).setOnClickListener { BluetoothHelper.openBluetoothSettings(act) }
        resumeBtn.setOnClickListener { requestOverlayPermission() }

        // First run, or something still missing: start with the checklist open.
        val open = savedInstanceState?.getIntegerArrayList(STATE_OPEN)
        for (s in sections) {
            val show = open?.contains(s.header.id)
                ?: (s.header.id == R.id.sec_start_header && (!SetupHelper.hasSeen(act) || !basicsReady()))
            setOpen(s, show)
        }

        // First run only: on to the Dash tab, to pair the bike.
        findViewById<MaterialButton>(R.id.setup_done_btn).apply {
            visibility = if (SetupHelper.hasSeen(act)) View.GONE else View.VISIBLE
            setOnClickListener { visibility = View.GONE; MainActivity.open(act, MainActivity.Tab.DASH) }
        }
    }

    /** Write the portable settings JSON and open the system share sheet (Discord, Drive, …). */
    private fun shareSettingsJson() {
        try {
            val json = SettingsBackup.exportJson(act)
            val dir = File(act.cacheDir, "settings").apply { mkdirs() }
            val file = File(dir, SettingsBackup.suggestedFileName(act))
            file.writeText(json, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(act, "${act.packageName}.fileprovider", file)
            val profile = ProfilePrefs.get(act).shortLabel
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_SUBJECT, "DAASH settings for $profile")
                putExtra(
                    Intent.EXTRA_TEXT,
                    "Screen, button and Wi‑Fi settings for $profile, without passwords or personal details.\n" +
                        "To use them in DAASH: Settings → Settings backup → Import…",
                )
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = android.content.ClipData.newUri(act.contentResolver, file.name, uri)
            }
            startActivity(Intent.createChooser(send, "Share settings"))
        } catch (e: Exception) {
            Toast.makeText(act, "Couldn't share the settings: $e", Toast.LENGTH_LONG).show()
        }
    }

    private fun importSettingsFromUri(uri: Uri) {
        try {
            val text = act.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            if (text.isNullOrBlank()) {
                Toast.makeText(act, "That file is empty", Toast.LENGTH_SHORT).show()
                return
            }
            val onto = BikeMemory.lastBikeName(act) ?: "the current bike"
            MaterialAlertDialogBuilder(act)
                .setTitle("Import settings?")
                .setMessage(
                    "This replaces the screen, power, handlebar button and Wi‑Fi settings of $onto.\n\n" +
                        "Your map theme, saved places and other personal choices stay as they are."
                )
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Import") { _, _ ->
                    val result = SettingsBackup.importJson(act, text)
                    refreshOptions()
                    Toast.makeText(act, result.message, Toast.LENGTH_LONG).show()
                }
                .show()
        } catch (e: Exception) {
            Toast.makeText(act, "Couldn't import the settings: $e", Toast.LENGTH_LONG).show()
        }
    }

    private fun setQuality(q: VideoQuality) {
        VideoPrefs.set(act, q)
        refreshOptions()
        toast(getString(R.string.setup_toast_video_quality, getString(q.labelRes)))
    }

    private fun setFit(f: ScreenFit) {
        VideoPrefs.setFit(act, f)
        refreshOptions()
        toast(getString(R.string.setup_toast_screen_fit, getString(f.labelRes)))
    }

    private fun setMirrorOrientation(m: MirrorOrientation) {
        VideoPrefs.setMirrorOrientation(act, m)
        refreshOptions()
        toast(getString(R.string.setup_toast_mirror_orient, getString(m.labelRes)))
    }

    private fun setPower(m: PowerMode) {
        VideoPrefs.setPower(act, m)
        refreshOptions()
        toast(getString(R.string.setup_toast_power_mode, getString(m.labelRes)))
    }

    private fun setResolution(m: ResolutionMode) {
        VideoPrefs.setResolution(act, m)
        refreshOptions()
        toast(getString(R.string.setup_toast_resolution, getString(m.labelRes)))
    }

    private fun setAaDpi(dpi: Int?) {
        VideoPrefs.setDpiOverride(act, dpi)
        refreshOptions()
        toast(
            if (dpi == null) getString(R.string.setup_aa_dpi_auto)
            else getString(R.string.setup_aa_dpi) + ": $dpi",
        )
    }

    private fun pickBtTrigger() {
        val bonded = BluetoothHelper.bondedDevices(act)
        val labels = mutableListOf(getString(R.string.setup_bt_trigger_none))
        val macs = mutableListOf<String?>(null)
        val names = mutableListOf<String?>(null)
        for ((mac, name) in bonded) {
            labels.add("$name ($mac)")
            macs.add(mac)
            names.add(name)
        }
        MaterialAlertDialogBuilder(act)
            .setTitle(R.string.setup_bt_trigger_pick)
            .setItems(labels.toTypedArray()) { _, which ->
                AppSettings.setBtTrigger(act, macs[which], names[which])
                AppSettings.setBtTriggerChosen(act)   // a deliberate "none" is respected (no auto-adopt)
                refreshOptions()
                val toast = if (macs[which] == null) getString(R.string.setup_bt_trigger_none)
                else getString(R.string.setup_bt_trigger_set, names[which])
                Toast.makeText(act, toast, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Map day/night applies live (no reconnect needed) — push it to any running AA session. */
    private fun setMapTheme(theme: MapTheme) {
        NightPrefs.setTheme(act, theme)
        AaVideoBridge.nightSink?.invoke(NightPrefs.isNightNow(act))
        refreshOptions()
        Toast.makeText(act, getString(R.string.setup_toast_map_theme, getString(theme.labelRes)), Toast.LENGTH_SHORT).show()
    }

    /** Button timing applies live — the next press uses the new window. */
    private fun setDoubleTap(delay: DoubleTapDelay) {
        ButtonTimingPrefs.setDoubleTap(act, delay)
        refreshOptions()
        Toast.makeText(act, getString(R.string.setup_toast_dbl_tap, getString(delay.labelRes)), Toast.LENGTH_SHORT).show()
    }

    private fun setLongPress(delay: LongPressDelay) {
        ButtonTimingPrefs.setLongPress(act, delay)
        refreshOptions()
        Toast.makeText(act, getString(R.string.setup_toast_hold, getString(delay.labelRes)), Toast.LENGTH_SHORT).show()
    }

    private fun setClockResync(mode: ClockResyncMode) {
        AppSettings.setClockResyncMode(act, mode)
        refreshOptions()
        LogBus.log("→ clock resync ${mode.id}")
        Toast.makeText(act, "Saved", Toast.LENGTH_SHORT).show()
    }

    private fun setProfileOverride(ov: ProfileOverride) {
        ProfilePrefs.set(act, ov)
        refreshOptions()
        toast("Bike profile: ${ov.shortLabel}")
    }

    private fun setTransport(t: WifiTransport) {
        AppSettings.setTransport(act, t)
        refreshOptions()
        toast(getString(R.string.setup_toast_transport, t.label))
    }

    private fun setSecrets(on: Boolean) {
        AppSettings.setIncludeSecretsInLogs(act, on)
        Toast.makeText(
            act,
            if (on) "Shared logs will now include passwords. Don't post them in public"
            else "Passwords are removed from shared logs",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun toastNextConnect() =
        Toast.makeText(act, R.string.setup_applies_next, Toast.LENGTH_SHORT).show()

    private fun toast(msg: String) =
        Toast.makeText(act, msg + "\n" + getString(R.string.setup_applies_next), Toast.LENGTH_SHORT).show()

    // ---- On/off options ----

    private val switchSync = ArrayList<() -> Unit>()

    /** A switch that shows [get] and saves through [set]; [refreshOptions] re-reads it. */
    private fun bindSwitch(id: Int, get: () -> Boolean, set: (Boolean) -> Unit) {
        val sw = findViewById<MaterialSwitch>(id)
        // The saved value comes from prefs, not from the view's own instance state.
        sw.isSaveEnabled = false
        switchSync += { if (sw.isChecked != get()) sw.isChecked = get() }
        sw.isChecked = get()
        sw.setOnCheckedChangeListener { _, on ->
            // Ignore changes that only mirror the saved value (e.g. touch on/off exclude each other).
            if (on != get()) { set(on); refreshOptions() }
        }
    }

    // ---- Folded sections ----

    private class Section(val header: TextView, val body: View, val title: String, val summary: () -> String)
    private val sections = ArrayList<Section>()

    private fun setupSections() {
        fun section(header: Int, body: Int, summary: () -> String) {
            val h = findViewById<TextView>(header)
            val s = Section(h, findViewById(body), h.text.toString(), summary)
            sections += s
            h.setOnClickListener { setOpen(s, s.body.visibility != View.VISIBLE) }
            // TalkBack: announce "expanded / collapsed" and offer the matching action.
            ViewCompat.setAccessibilityDelegate(h, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.isHeading = true
                    info.addAction(
                        if (s.body.visibility == View.VISIBLE) AccessibilityActionCompat.ACTION_COLLAPSE
                        else AccessibilityActionCompat.ACTION_EXPAND,
                    )
                }

                override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                    if (action == AccessibilityNodeInfoCompat.ACTION_EXPAND || action == AccessibilityNodeInfoCompat.ACTION_COLLAPSE) {
                        setOpen(s, action == AccessibilityNodeInfoCompat.ACTION_EXPAND)
                        return true
                    }
                    return super.performAccessibilityAction(host, action, args)
                }
            })
        }
        section(R.id.sec_start_header, R.id.sec_start_body) {
            getString(if (basicsReady()) R.string.setup_start_ready else R.string.setup_start_missing)
        }
        section(R.id.sec_connection_header, R.id.sec_connection_body) {
            getString(if (AppSettings.autoConnect(act)) R.string.setup_connection_auto else R.string.setup_connection_manual)
        }
        section(R.id.sec_screen_header, R.id.sec_screen_body) {
            getString(VideoPrefs.get(act).labelRes) + "\n" + getString(VideoPrefs.fit(act).labelRes)
        }
        section(R.id.sec_power_header, R.id.sec_power_body) { getString(VideoPrefs.power(act).labelRes) }
        section(R.id.sec_ride_header, R.id.sec_ride_body) { getString(R.string.setup_ride_sub) }
        section(R.id.sec_privacy_header, R.id.sec_privacy_body) { getString(R.string.setup_privacy_sub) }
        section(R.id.advanced_header, R.id.advanced_body) { getString(R.string.setup_advanced_sub) }
        section(R.id.sec_compat_header, R.id.sec_compat_body) {
            getString(R.string.setup_bike_profile) + ": " + ProfilePrefs.get(act).shortLabel
        }
        section(R.id.sec_handlebar_header, R.id.sec_handlebar_body) { getString(R.string.setup_handlebar_sub) }
        section(R.id.sec_clock_header, R.id.sec_clock_body) { getString(R.string.setup_clock_sub) }
        section(R.id.sec_wifi_header, R.id.sec_wifi_body) { AppSettings.transport(act).label }
        section(R.id.sec_bikes_header, R.id.sec_bikes_body) { "" }

        fun link(id: Int, icon: Int, title: Int, sub: Int, open: () -> Unit) = findViewById<TextView>(id).let {
            paintHeader(it, getString(title), getString(sub))
            it.setOnClickListener { open() }
            val size = (22 * resources.displayMetrics.density).toInt()
            fun picture(res: Int, color: Int) = androidx.appcompat.content.res.AppCompatResources.getDrawable(act, res)!!.mutate().apply {
                setTint(act.getColor(color)); setBounds(0, 0, size, size)
            }
            it.compoundDrawablePadding = (16 * resources.displayMetrics.density).toInt()
            it.setCompoundDrawablesRelative(picture(icon, R.color.accent), null, picture(R.drawable.ic_chevron_right, R.color.text_secondary), null)
        }
        link(R.id.setup_bikes, R.drawable.ic_navigation, R.string.settings_bikes, R.string.more_garage_sub) { GarageActivity.start(act) }
        link(R.id.setup_controls, R.drawable.ic_sliders, R.string.controls_controls, R.string.more_controls_sub) {
            startActivity(Intent(act, ControlsActivity::class.java))
        }
        link(R.id.setup_help, R.drawable.ic_help_circle, R.string.home_tile_help, R.string.setup_help_sub) { (act as MainActivity).showHelp() }
    }

    private fun basicsReady() =
        SetupHelper.isAndroidAutoInstalled(act) && SetupHelper.permissionsGranted(act)

    private fun setOpen(s: Section, open: Boolean) {
        s.body.visibility = if (open) View.VISIBLE else View.GONE
        paintSection(s)
    }

    private fun paintSection(s: Section) {
        val open = s.body.visibility == View.VISIBLE
        paintHeader(s.header, s.title, if (open) "" else s.summary())
        s.header.setCompoundDrawablesRelativeWithIntrinsicBounds(
            0, 0, if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more, 0,
        )
    }

    /** Title, with a smaller grey line under it. */
    private fun paintHeader(v: TextView, title: String, sub: String) {
        v.text = SpannableStringBuilder(title).apply {
            if (sub.isNotBlank()) {
                append("\n").append(sub)
                val from = title.length + 1
                setSpan(RelativeSizeSpan(0.78f), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(
                    ForegroundColorSpan(ContextCompat.getColor(act, R.color.text_secondary)),
                    from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (view == null) return
        outState.putIntegerArrayList(
            STATE_OPEN,
            ArrayList(sections.filter { it.body.visibility == View.VISIBLE }.map { it.header.id }),
        )
    }

    /** Update every selector's description, switch, section summary + highlight the active segment. */
    private fun refreshOptions() {
        switchSync.forEach { it() }
        sections.forEach { paintSection(it) }
        val quality = VideoPrefs.get(act)
        val fit = VideoPrefs.fit(act)
        val mirrorOrient = VideoPrefs.mirrorOrientation(act)
        val power = VideoPrefs.power(act)
        val res = VideoPrefs.resolution(act)
        val theme = NightPrefs.theme(act)
        val dbl = ButtonTimingPrefs.doubleTap(act)
        val holdsOn = ButtonTimingPrefs.holdsEnabled(act)
        val hold = ButtonTimingPrefs.longPress(act)
        qualityDesc.text = getString(quality.labelRes)
        fitDesc.text = getString(fit.labelRes)
        mirrorOrientDesc.text = getString(R.string.setup_mirror_orientation_desc) +
            "\n" + getString(mirrorOrient.labelRes)
        powerDesc.text = getString(power.labelRes)
        resDesc.text = getString(res.labelRes)
        val dpi = VideoPrefs.dpiOverride(act)
        dpiDesc.text = if (dpi == null) getString(R.string.setup_aa_dpi_desc)
        else getString(R.string.setup_aa_dpi) + ": $dpi"
        val trigName = AppSettings.btTriggerName(act)
        findViewById<MaterialButton>(R.id.btn_bt_trigger).text =
            if (trigName != null) getString(R.string.setup_bt_trigger_set, trigName)
            else getString(R.string.setup_bt_trigger_none)
        themeDesc.text = getString(theme.labelRes)
        dblTapDesc.text = getString(dbl.labelRes)
        holdsDesc.text = if (holdsOn) {
            getString(R.string.setup_on_press_and_hold_can_fire_hold_gestures)
        } else {
            getString(R.string.setup_holds_off_desc)
        }
        holdDesc.text = if (holdsOn) getString(hold.labelRes) else getString(R.string.pref_hold_ignored)
        val pov = ProfilePrefs.get(act)
        profileDesc.text = "${pov.shortLabel} — ${getString(pov.detailRes)}"

        highlight(quality,
            R.id.quality_smooth to VideoQuality.SMOOTH,
            R.id.quality_balanced to VideoQuality.BALANCED,
            R.id.quality_sharp to VideoQuality.SHARP)
        highlight(fit,
            R.id.fit_fill to ScreenFit.FILL,
            R.id.fit_fit to ScreenFit.FIT,
            R.id.fit_stretch to ScreenFit.STRETCH)
        highlight(mirrorOrient,
            R.id.mirror_orient_dash to MirrorOrientation.MATCH_DASH,
            R.id.mirror_orient_follow to MirrorOrientation.FOLLOW,
            R.id.mirror_orient_land to MirrorOrientation.LANDSCAPE,
            R.id.mirror_orient_port to MirrorOrientation.PORTRAIT)
        highlight(power,
            R.id.power_auto to PowerMode.AUTO,
            R.id.power_smooth to PowerMode.SMOOTH,
            R.id.power_balanced to PowerMode.BALANCED,
            R.id.power_saver to PowerMode.SAVER)
        highlight(res,
            R.id.res_auto to ResolutionMode.AUTO,
            R.id.res_land_sd to ResolutionMode.LANDSCAPE_SD,
            R.id.res_land_hd to ResolutionMode.LANDSCAPE_HD,
            R.id.res_port_sd to ResolutionMode.PORTRAIT_SD,
            R.id.res_port_hd to ResolutionMode.PORTRAIT_HD)
        highlight<Int?>(
            dpi,
            R.id.dpi_auto to null,
            R.id.dpi_160 to 160,
            R.id.dpi_180 to 180,
            R.id.dpi_240 to 240,
            R.id.dpi_320 to 320,
        )
        highlight(theme,
            R.id.theme_auto to MapTheme.AUTO,
            R.id.theme_day to MapTheme.DAY,
            R.id.theme_night to MapTheme.NIGHT)
        highlight(dbl,
            R.id.dbltap_fast to DoubleTapDelay.FAST,
            R.id.dbltap_normal to DoubleTapDelay.NORMAL,
            R.id.dbltap_slow to DoubleTapDelay.SLOW,
            R.id.dbltap_very_slow to DoubleTapDelay.VERY_SLOW)
        highlight(hold,
            R.id.hold_short to LongPressDelay.SHORT,
            R.id.hold_normal to LongPressDelay.NORMAL,
            R.id.hold_long to LongPressDelay.LONG)

        highlight(AppSettings.clockResyncMode(act),
            R.id.clockresync_smart to ClockResyncMode.SMART,
            R.id.clockresync_once to ClockResyncMode.ONCE,
            R.id.clockresync_off to ClockResyncMode.OFF)
        highlight(ProfilePrefs.get(act),
            R.id.profile_auto to ProfileOverride.AUTO,
            R.id.profile_legacy to ProfileOverride.LEGACY,
            R.id.profile_nk800 to ProfileOverride.NK800,
            R.id.profile_800mt to ProfileOverride.CFDL26_LAND,
            R.id.profile_1000mtx to ProfileOverride.CFDL26_PORT,
            R.id.profile_nk_adv to ProfileOverride.NK_ADV,
            R.id.profile_clc450 to ProfileOverride.CLC450)
        val transport = AppSettings.transport(act)
        findViewById<android.widget.TextView>(R.id.transport_desc).text = transport.label
        highlight(transport,
            R.id.transport_auto to WifiTransport.AUTO,
            R.id.transport_ap to WifiTransport.AP,
            R.id.transport_p2p to WifiTransport.P2P)
        val secrets = AppSettings.includeSecretsInLogs(act)
        findViewById<android.widget.TextView>(R.id.secrets_desc).text =
            if (secrets) getString(R.string.setup_secrets_on_desc)
            else getString(R.string.setup_off_passwords_and_serials_are_redacted_recommend)
    }

    /** Refresh the Bluetooth pairing status line shown in the helper card. */
    private fun refreshBluetooth() {
        btStatus.text = BluetoothHelper.status(act).describe(act)
    }

    /** Paint the segment matching [selected] in brand color; the rest stay neutral tonal. */
    private fun <T> highlight(selected: T, vararg pairs: Pair<Int, T>) {
        val onColor = ContextCompat.getColor(act, R.color.accent)
        val onText = ContextCompat.getColor(act, R.color.on_accent)
        val offColor = ContextCompat.getColor(act, R.color.surface_high)
        val offText = ContextCompat.getColor(act, R.color.text_primary)
        for ((id, value) in pairs) {
            val btn = findViewById<MaterialButton>(id)
            val on = value == selected
            btn.backgroundTintList = ColorStateList.valueOf(if (on) onColor else offColor)
            btn.setTextColor(if (on) onText else offText)
            btn.isSelected = on // read out by TalkBack
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        refreshOptions()
        refreshBluetooth()
    }

    private fun refresh() {
        val aaOk = SetupHelper.isAndroidAutoInstalled(act)
        step1Title.text = getString(R.string.setup_1_android_auto)
        step1Title.icon(stepIcon(aaOk))
        step1Btn.text = if (aaOk) getString(R.string.setup_open_android_auto) else getString(R.string.setup_install_android_auto)

        val permsOk = SetupHelper.permissionsGranted(act)
        step2Title.text = getString(R.string.setup_2_permissions)
        step2Title.icon(stepIcon(permsOk))
        step2Btn.text = if (permsOk) getString(R.string.setup_all_granted) else getString(R.string.setup_grant_permissions)
        step2Btn.isEnabled = !permsOk

        val resumeOk = SetupHelper.canAutoResume(act)
        resumeBtn.text = if (resumeOk) getString(R.string.setup_seamless_resume_enabled)
            else getString(R.string.setup_enable_seamless_resume)
        resumeBtn.isEnabled = !resumeOk
        (resumeBtn as TextView).icon(if (resumeOk) R.drawable.ic_check else 0)
    }

    /** Deep-link to the "Display over other apps" screen for this app (overlay = seamless auto-resume). */
    private fun requestOverlayPermission() {
        if (SetupHelper.canAutoResume(act)) return
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.fromParts("package", act.packageName, null)))
            Toast.makeText(act, getString(R.string.setup_overlay_for_seamless_resume),
                Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (_: Exception) {
                Toast.makeText(act, getString(R.string.setup_overlay_permission_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun stepIcon(ok: Boolean) = if (ok) R.drawable.ic_check_circle else R.drawable.ic_circle

    private fun requestMissingPermissions() {
        val missing = SetupHelper.missingPermissions(act)
        if (missing.isEmpty()) { refresh(); return }
        permissions.launch(missing.toTypedArray())
    }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh()
        // If anything is still missing after the prompt, the user likely hit "Don't allow" — point
        // them at the system settings where it can still be granted.
        if (!SetupHelper.permissionsGranted(act)) {
            Toast.makeText(act,
                getString(R.string.setup_some_permissions_still_off),
                Toast.LENGTH_LONG).show()
        }
    }

    private fun openAppSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", act.packageName, null)))
        } catch (_: Exception) {
            Toast.makeText(act, getString(R.string.main_settings_failed), Toast.LENGTH_SHORT).show()
        }
    }

    private fun openAndroidAuto() {
        if (SetupHelper.isAndroidAutoInstalled(act)) {
            openAndroidAutoSettings()
            return
        }
        val market = Intent(Intent.ACTION_VIEW,
            Uri.parse("market://details?id=${SetupHelper.GEARHEAD_PACKAGE}"))
        try {
            startActivity(market)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=${SetupHelper.GEARHEAD_PACKAGE}")))
            } catch (_: Exception) {
                Toast.makeText(act, getString(R.string.setup_play_store_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openAndroidAutoSettings() {
        try {
            startActivity(Intent("android.settings.ANDROID_AUTO_SETTINGS")
                .setPackage(SetupHelper.GEARHEAD_PACKAGE))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_MAIN).setClassName(
                    SetupHelper.GEARHEAD_PACKAGE,
                    "com.google.android.projection.gearhead.companion.settings.DefaultSettingsActivity"))
            } catch (_: Exception) {
                Toast.makeText(act, getString(R.string.setup_android_auto_settings_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private companion object { const val STATE_OPEN = "open_sections" }
}
