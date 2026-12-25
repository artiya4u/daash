// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.LayoutRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch

enum class SettingsPage(@StringRes val title: Int, @LayoutRes val layout: Int) {
    CONNECTION(R.string.setup_sec_connection, R.layout.page_connection),
    HANDLEBAR(R.string.setup_handlebar, R.layout.page_handlebar),
    PICTURE(R.string.setup_screen_display, R.layout.page_picture),
    BATTERY(R.string.setup_battery_power, R.layout.page_battery),
    RIDES(R.string.extras_section, R.layout.page_rides),
    VOLUME(R.string.speed_volume_title, R.layout.page_volume),
    BIKES(R.string.setup_supported_bikes, R.layout.page_bikes),
    ADVANCED(R.string.setup_advanced, R.layout.page_list),
    COMPAT(R.string.setup_sec_compat, R.layout.page_compat),
    CLOCK(R.string.setup_sec_clock, R.layout.page_clock),
    WIFI(R.string.setup_wi_fi_logs, R.layout.page_wifi),
}

/** One page of Settings. Everything saves as it is changed. */
class SettingsPageActivity : AppCompatActivity() {
    private lateinit var page: SettingsPage

    /** Each puts one saved value on the screen; all run after any change and on every return. */
    private val shown = ArrayList<() -> Unit>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = SettingsPage.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_PAGE) } ?: return finish()
        setScreen(page.layout, getString(page.title))
        when (page) {
            SettingsPage.CONNECTION -> connection()
            SettingsPage.HANDLEBAR -> handlebar()
            SettingsPage.PICTURE -> picture()
            SettingsPage.BATTERY -> battery()
            SettingsPage.RIDES -> rides()
            SettingsPage.VOLUME -> volume()
            SettingsPage.ADVANCED -> advanced()
            SettingsPage.COMPAT -> compat()
            SettingsPage.CLOCK -> clock()
            SettingsPage.WIFI -> wifi()
            SettingsPage.BIKES -> bikes()
        }
    }

    override fun onResume() {
        super.onResume()
        show()
    }

    private fun show() = shown.forEach { it() }

    // ── building blocks

    private fun text(id: Int, value: () -> CharSequence) { shown += { findViewById<TextView>(id).text = value() } }

    private fun button(id: Int, tap: () -> Unit) = findViewById<MaterialButton>(id).setOnClickListener { tap(); show() }

    /** Buttons of which one is chosen. */
    private fun <T> choice(get: () -> T, set: (T) -> Unit, vararg options: Pair<Int, T>) {
        for ((id, value) in options) button(id) { set(value) }
        shown += {
            for ((id, value) in options) findViewById<MaterialButton>(id).run {
                val on = value == get()
                backgroundTintList = ColorStateList.valueOf(getColor(if (on) R.color.accent_fill else R.color.surface_high))
                setTextColor(getColor(if (on) R.color.on_accent else R.color.text_primary))
                isSelected = on   // read out by TalkBack
            }
        }
    }

    private fun switch(id: Int, get: () -> Boolean, set: (Boolean) -> Unit) {
        val sw = findViewById<MaterialSwitch>(id)
        sw.isSaveEnabled = false   // the saved value is the setting's, not the view's
        shown += { if (sw.isChecked != get()) sw.isChecked = get() }
        sw.setOnCheckedChangeListener { _, on -> if (on != get()) { set(on); show() } }
    }

    /** For what only changes with a new connection: worth saying only while there is one. */
    private fun nextConnect() {
        if (AaVideoBridge.pipeline != null) Toast.makeText(this, R.string.setup_applies_next, Toast.LENGTH_SHORT).show()
    }

    // ── pages

    private fun connection() {
        switch(R.id.switch_autoconnect, { AppSettings.autoConnect(this) }) { AppSettings.setAutoConnect(this, it) }
        switch(R.id.switch_wait_for_bike, { AppSettings.waitForBike(this) }) {
            AppSettings.setWaitForBike(this, it)
            if (!it) BikeWatchService.stop(this)
        }
        switch(R.id.switch_recovery, { AppSettings.autoRecovery(this) }) { AppSettings.setAutoRecovery(this, it) }
        button(R.id.btn_bt_trigger) { pickBtTrigger() }
        text(R.id.btn_bt_trigger) {
            AppSettings.btTriggerName(this)?.let { getString(R.string.setup_bt_trigger_set, it) } ?: getString(R.string.setup_bt_trigger_none)
        }
        button(R.id.resume_perm_btn) { requestOverlayPermission() }
        shown += {
            val ok = SetupHelper.canAutoResume(this)
            findViewById<MaterialButton>(R.id.resume_perm_btn).run {
                setText(if (ok) R.string.setup_seamless_resume_enabled else R.string.setup_enable_seamless_resume)
                isEnabled = !ok
                icon(if (ok) R.drawable.ic_check else 0)
            }
        }
        switch(R.id.switch_connect_sound, { ConnectSound.enabled(this) }) {
            ConnectSound.setEnabled(this, it)
            if (it) ConnectSound.preview(this)
        }
        shown += { findViewById<View>(R.id.btn_connect_sound_style).isEnabled = ConnectSound.enabled(this) }
        // Which chime: each choice plays as you pick it.
        findViewById<MaterialButton>(R.id.btn_connect_sound_style).apply {
            fun label() { text = getString(R.string.sound_style_button, getString(ConnectSound.style(this@SettingsPageActivity).labelRes)) }
            label()
            setOnClickListener {
                val styles = ConnectSound.Style.values()
                var picked = styles.indexOf(ConnectSound.style(this@SettingsPageActivity))
                MaterialAlertDialogBuilder(this@SettingsPageActivity)
                    .setTitle(R.string.sound_style_title)
                    .setSingleChoiceItems(styles.map { getString(it.labelRes) }.toTypedArray(), picked) { _, i ->
                        picked = i
                        ConnectSound.preview(this@SettingsPageActivity, styles[i])
                    }
                    .setPositiveButton(android.R.string.ok) { _, _ -> ConnectSound.setStyle(this@SettingsPageActivity, styles[picked]); label() }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun handlebar() {
        switch(R.id.switch_control_aa, { ButtonMode.isControlAa(this) }) {
            ButtonMode.set(this, it)
            MediaButtonBridge.instance?.setCaptureActive(it)   // live, if connected
            LogBus.log("→ handlebar buttons ${if (it) "control Android Auto" else "control media"}")
            // The assistant needs the microphone.
            if (it && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 71)
        }
        // A touch dash has no cursor for the buttons to move. The bike connected now knows best, else the last one.
        AppSettings.applyToHolder(this)
        val touch = if (BikeProfileHolder.active !== BikeProfiles.legacy) {
            BikeProfileHolder.advertisesScreenTouch.also { DashMemory.setLastDashTouch(this, it) }
        } else DashMemory.lastDashTouch(this)
        if (touch == true) findViewById<View>(R.id.tv_touch_hint).visibility = View.VISIBLE
        button(R.id.btn_customize) { startActivity(Intent(this, ButtonMappingActivity::class.java)) }
        text(R.id.bt_status) { BluetoothHelper.status(this).describe(this) }
        button(R.id.bt_settings_btn) { BluetoothHelper.openBluetoothSettings(this) }

        text(R.id.dbltap_desc) { getString(ButtonTimingPrefs.doubleTap(this).labelRes) }
        choice({ ButtonTimingPrefs.doubleTap(this) }, { ButtonTimingPrefs.setDoubleTap(this, it) },
            R.id.dbltap_fast to DoubleTapDelay.FAST, R.id.dbltap_normal to DoubleTapDelay.NORMAL,
            R.id.dbltap_slow to DoubleTapDelay.SLOW, R.id.dbltap_very_slow to DoubleTapDelay.VERY_SLOW)
        switch(R.id.switch_holds, { ButtonTimingPrefs.holdsEnabled(this) }) { ButtonTimingPrefs.setHoldsEnabled(this, it) }
        text(R.id.holds_desc) { getString(if (ButtonTimingPrefs.holdsEnabled(this)) R.string.setup_on_press_and_hold_can_fire_hold_gestures else R.string.setup_holds_off_desc) }
        text(R.id.hold_desc) { getString(if (ButtonTimingPrefs.holdsEnabled(this)) ButtonTimingPrefs.longPress(this).labelRes else R.string.pref_hold_ignored) }
        choice({ ButtonTimingPrefs.longPress(this) }, { ButtonTimingPrefs.setLongPress(this, it) },
            R.id.hold_short to LongPressDelay.SHORT, R.id.hold_normal to LongPressDelay.NORMAL, R.id.hold_long to LongPressDelay.LONG)
    }

    private fun picture() {
        text(R.id.quality_desc) { getString(VideoPrefs.get(this).labelRes) }
        choice({ VideoPrefs.get(this) }, { VideoPrefs.set(this, it); nextConnect() },
            R.id.quality_smooth to VideoQuality.SMOOTH, R.id.quality_balanced to VideoQuality.BALANCED, R.id.quality_sharp to VideoQuality.SHARP)
        text(R.id.theme_desc) { getString(NightPrefs.theme(this).labelRes) }
        choice({ NightPrefs.theme(this) }, { NightPrefs.setTheme(this, it); AaVideoBridge.nightSink?.invoke(NightPrefs.isNightNow(this)) },
            R.id.theme_auto to MapTheme.AUTO, R.id.theme_day to MapTheme.DAY, R.id.theme_night to MapTheme.NIGHT)
    }

    private fun battery() {
        text(R.id.power_desc) { getString(VideoPrefs.power(this).descRes) }
        choice({ VideoPrefs.power(this) }, { VideoPrefs.setPower(this, it); AaVideoBridge.pipeline?.setFrameCap(it.fps) },
            R.id.power_smooth to PowerMode.SMOOTH, R.id.power_balanced to PowerMode.BALANCED,
            R.id.power_saver to PowerMode.SAVER, R.id.power_lowest to PowerMode.LOWEST)
    }

    private fun rides() {
        switch(R.id.switch_log_trips, { AppSettings.logTrips(this) }) { AppSettings.setLogTrips(this, it) }
        switch(R.id.switch_parking, { RideExtras.parking(this) }) { RideExtras.setParking(this, it) }
        switch(R.id.switch_turns, { NextTurn.enabled }) { NextTurn.setEnabled(this, it); if (it) nextConnect() }
    }

    private fun volume() {
        choice({ SpeedVolumePrefs.level(this) }, { SpeedVolumePrefs.setLevel(this, it); SpeedVolume.sync(this); LogBus.log("→ speed volume: ${it.id}") },
            R.id.spdvol_off to SpeedVolumeLevel.OFF, R.id.spdvol_low to SpeedVolumeLevel.LOW,
            R.id.spdvol_medium to SpeedVolumeLevel.MEDIUM, R.id.spdvol_high to SpeedVolumeLevel.HIGH)
        text(R.id.spdvol_status) { SpeedVolume.status(this) }
        shown += { findViewById<View>(R.id.spdvol_status).visibility = if (SpeedVolumePrefs.level(this) == SpeedVolumeLevel.OFF) View.GONE else View.VISIBLE }
        switch(R.id.spdvol_custom_switch, { SpeedVolumePrefs.customEnabled(this) }) { SpeedVolumePrefs.setCustomEnabled(this, it) }
        shown += { setCurveEnabled(SpeedVolumePrefs.customEnabled(this)) }
        val start = findViewById<SeekBar>(R.id.spdvol_start_seek)
        val step = findViewById<SeekBar>(R.id.spdvol_step_seek)
        val max = findViewById<SeekBar>(R.id.spdvol_max_seek)
        start.progress = SpeedVolumePrefs.customStart(this) / 5
        step.progress = SpeedVolumePrefs.customPerStep(this) / 5
        max.progress = SpeedVolumePrefs.customMax(this)
        renderCurveLabels()
        val moved = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                SpeedVolumePrefs.setCustom(this@SettingsPageActivity, start.progress * 5, step.progress * 5, max.progress)
                renderCurveLabels()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        }
        for (s in listOf(start, step, max)) s.setOnSeekBarChangeListener(moved)
    }

    private fun setCurveEnabled(on: Boolean) {
        for (id in listOf(R.id.spdvol_start_seek, R.id.spdvol_step_seek, R.id.spdvol_max_seek)) {
            findViewById<SeekBar>(id).isEnabled = on
        }
        for (id in listOf(R.id.spdvol_start_label, R.id.spdvol_step_label, R.id.spdvol_max_label)) {
            findViewById<View>(id).alpha = if (on) 1f else 0.5f
        }
    }

    private fun renderCurveLabels() {
        findViewById<TextView>(R.id.spdvol_start_label).text =
            getString(R.string.speed_volume_start_label, SpeedVolumePrefs.customStart(this))
        findViewById<TextView>(R.id.spdvol_step_label).text =
            getString(R.string.speed_volume_step_label, SpeedVolumePrefs.customPerStep(this))
        findViewById<TextView>(R.id.spdvol_max_label).text =
            getString(R.string.speed_volume_max_label, SpeedVolumePrefs.customMax(this))
    }

    private fun bikes() {
        val all = SupportedBikes.parse(assets.open(SupportedBikes.ASSET).bufferedReader().use { it.readText() })
        val search = findViewById<EditText>(R.id.bikes_search)
        val clear = findViewById<MaterialButton>(R.id.bikes_clear)
        val list = SettingsList(findViewById(R.id.settings_list))
        fun list() {
            val query = search.text.toString()
            val found = all.filter { it.matches(query) }
            clear.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
            findViewById<TextView>(R.id.bikes_note).text =
                if (found.isEmpty()) getString(R.string.bikes_none, query.trim()) else getString(R.string.bikes_note)
            list.clear()
            for ((brand, bikes) in found.groupBy { it.brand }) list.group(brand) {
                for (b in bikes) fact(b.model, getString(b.state.label), b.state.color)
            }
            findViewById<View>(R.id.bikes_scroll).scrollTo(0, 0)
        }
        search.doAfterTextChanged { list() }
        clear.iconOnly(R.drawable.ic_x, getString(R.string.bikes_clear))
        clear.setOnClickListener { search.text.clear() }
        findViewById<View>(R.id.bikes_tell).setOnClickListener { AboutActivity.openIssues(this) }
        list()
    }

    private fun advanced() {
        shown += {
            SettingsList(findViewById(R.id.settings_list)).run {
                clear()
                fun open(p: SettingsPage): () -> Unit = { start(this@SettingsPageActivity, p) }
                group {
                    row(R.drawable.ic_monitor, SettingsPage.COMPAT.title, getString(R.string.setup_bike_profile) + ": " + ProfilePrefs.get(this@SettingsPageActivity).shortLabel, open = open(SettingsPage.COMPAT))
                    row(R.drawable.ic_clock, SettingsPage.CLOCK.title, getString(R.string.setup_clock_sub), open = open(SettingsPage.CLOCK))
                    row(R.drawable.ic_wifi, SettingsPage.WIFI.title, AppSettings.transport(this@SettingsPageActivity).label, open = open(SettingsPage.WIFI))
                }
            }
        }
    }

    private fun compat() {
        text(R.id.profile_desc) { ProfilePrefs.get(this).let { "${it.shortLabel} — ${getString(it.detailRes)}" } }
        choice({ ProfilePrefs.get(this) }, { ProfilePrefs.set(this, it); nextConnect() },
            R.id.profile_auto to ProfileOverride.AUTO, R.id.profile_legacy to ProfileOverride.LEGACY, R.id.profile_nk800 to ProfileOverride.NK800,
            R.id.profile_800mt to ProfileOverride.CFDL26_LAND, R.id.profile_1000mtx to ProfileOverride.CFDL26_PORT,
            R.id.profile_nk_adv to ProfileOverride.NK_ADV, R.id.profile_clc450 to ProfileOverride.CLC450)
        text(R.id.res_desc) { getString(VideoPrefs.resolution(this).labelRes) }
        choice({ VideoPrefs.resolution(this) }, { VideoPrefs.setResolution(this, it); nextConnect() },
            R.id.res_auto to ResolutionMode.AUTO, R.id.res_land_sd to ResolutionMode.LANDSCAPE_SD, R.id.res_land_hd to ResolutionMode.LANDSCAPE_HD,
            R.id.res_port_sd to ResolutionMode.PORTRAIT_SD, R.id.res_port_hd to ResolutionMode.PORTRAIT_HD)
        text(R.id.dpi_desc) { VideoPrefs.dpiOverride(this)?.let { getString(R.string.setup_aa_dpi) + ": $it" } ?: getString(R.string.setup_aa_dpi_desc) }
        choice<Int?>({ VideoPrefs.dpiOverride(this) }, { VideoPrefs.setDpiOverride(this, it); nextConnect() },
            R.id.dpi_auto to null, R.id.dpi_160 to 160, R.id.dpi_180 to 180, R.id.dpi_240 to 240, R.id.dpi_320 to 320)
        text(R.id.mirror_orient_desc) { getString(R.string.setup_mirror_orientation_desc) + "\n" + getString(VideoPrefs.mirrorOrientation(this).labelRes) }
        choice({ VideoPrefs.mirrorOrientation(this) }, { VideoPrefs.setMirrorOrientation(this, it); nextConnect() },
            R.id.mirror_orient_dash to MirrorOrientation.MATCH_DASH, R.id.mirror_orient_follow to MirrorOrientation.FOLLOW,
            R.id.mirror_orient_land to MirrorOrientation.LANDSCAPE, R.id.mirror_orient_port to MirrorOrientation.PORTRAIT)
        // Each turns the other off.
        switch(R.id.switch_nontouch, { AppSettings.forceNonTouch(this) }) { AppSettings.setForceNonTouch(this, it); nextConnect() }
        switch(R.id.switch_forcetouch, { AppSettings.forceTouch(this) }) { AppSettings.setForceTouch(this, it); nextConnect() }
    }

    private fun clock() {
        choice({ AppSettings.clockResyncMode(this) }, { AppSettings.setClockResyncMode(this, it); LogBus.log("→ clock resync ${it.id}") },
            R.id.clockresync_smart to ClockResyncMode.SMART, R.id.clockresync_once to ClockResyncMode.ONCE, R.id.clockresync_off to ClockResyncMode.OFF)
        switch(R.id.switch_keep_wifi, { AppSettings.keepWifiAfterDisconnect(this) }) { AppSettings.setKeepWifiAfterDisconnect(this, it) }
        switch(R.id.switch_bt_clock, { AppSettings.bluetoothClockSync(this) }) { AppSettings.setBluetoothClockSync(this, it) }
    }

    private fun wifi() {
        text(R.id.transport_desc) { AppSettings.transport(this).label }
        choice({ AppSettings.transport(this) }, { AppSettings.setTransport(this, it); nextConnect() },
            R.id.transport_auto to WifiTransport.AUTO, R.id.transport_ap to WifiTransport.AP, R.id.transport_p2p to WifiTransport.P2P)
        switch(R.id.switch_secrets, { AppSettings.includeSecretsInLogs(this) }) { AppSettings.setIncludeSecretsInLogs(this, it) }
        text(R.id.secrets_desc) { getString(if (AppSettings.includeSecretsInLogs(this)) R.string.setup_secrets_on_desc else R.string.setup_off_passwords_and_serials_are_redacted_recommend) }
    }

    // ── dialogs

    private fun pickBtTrigger() {
        val bonded = BluetoothHelper.bondedDevices(this)
        val labels = mutableListOf(getString(R.string.setup_bt_trigger_none))
        val macs = mutableListOf<String?>(null)
        val names = mutableListOf<String?>(null)
        for ((mac, name) in bonded) {
            labels.add("$name ($mac)")
            macs.add(mac)
            names.add(name)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.setup_bt_trigger_pick)
            .setItems(labels.toTypedArray()) { _, which ->
                AppSettings.setBtTrigger(this, macs[which], names[which])
                AppSettings.setBtTriggerChosen(this)   // a deliberate "none" is respected (no auto-adopt)
                show()
                val toast = if (macs[which] == null) getString(R.string.setup_bt_trigger_none)
                else getString(R.string.setup_bt_trigger_set, names[which])
                Toast.makeText(this, toast, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Deep-link to the "Display over other apps" screen for this app (overlay = seamless auto-resume). */
    private fun requestOverlayPermission() {
        if (SetupHelper.canAutoResume(this)) return
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.fromParts("package", packageName, null)))
            Toast.makeText(this, getString(R.string.setup_overlay_for_seamless_resume),
                Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (_: Exception) {
                Toast.makeText(this, getString(R.string.setup_overlay_permission_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        private const val EXTRA_PAGE = "page"

        fun start(ctx: Context, page: SettingsPage) =
            ctx.startActivity(Intent(ctx, SettingsPageActivity::class.java).putExtra(EXTRA_PAGE, page.name))

        @StringRes fun volumeLabel(ctx: Context): Int = when (SpeedVolumePrefs.level(ctx)) {
            SpeedVolumeLevel.LOW -> R.string.speed_volume_low
            SpeedVolumeLevel.MEDIUM -> R.string.speed_volume_medium
            SpeedVolumeLevel.HIGH -> R.string.speed_volume_high
            else -> R.string.speed_volume_off
        }
    }
}
