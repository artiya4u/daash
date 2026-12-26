// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.widget.LinearLayout
import android.text.style.RelativeSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.Spanned
import android.text.SpannableString
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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

    /** One row: what it is, the one chosen, and the others in a menu that floats over it. [options] by name; a second line explains. */
    private fun <T> choice(id: Int, title: Int, options: List<Pair<CharSequence, T>>, get: () -> T, set: (T) -> Unit) {
        val row = findViewById<LinearLayout>(id)
        fun line(size: Float, color: Int) = TextView(this).apply { textSize = size; setTextColor(getColor(color)) }
        val value = line(14f, R.color.text_secondary)
        val px = resources.displayMetrics.density
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(line(16f, R.color.text_primary).apply { setText(title) })
            addView(value)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(iconView(this, R.drawable.ic_chevron_down, getColor(R.color.text_secondary)), LinearLayout.LayoutParams((20 * px).toInt(), (20 * px).toInt()))
        fun current() = options.indexOfFirst { it.second == get() }.coerceAtLeast(0)
        row.setOnClickListener { ChoiceMenu.show(row, options.map { it.first }, current()) { set(options[it].second); show() } }
        shown += { value.text = options[current()].first.lines().joinToString(" · ") }
    }

    /** A name with what it means under it. */
    private fun explained(name: String, about: String) = SpannableString("$name\n$about").apply {
        setSpan(RelativeSizeSpan(0.85f), name.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(ForegroundColorSpan(getColor(R.color.text_secondary)), name.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun switch(id: Int, get: () -> Boolean, set: (Boolean) -> Unit) {
        val sw = findViewById<MaterialSwitch>(id)
        sw.isSaveEnabled = false   // the saved value is the setting's, not the view's
        shown += { if (sw.isChecked != get()) sw.isChecked = get() }
        sw.setOnCheckedChangeListener { _, on -> if (on != get()) { set(on); show() } }
    }

    private fun nextConnect() = nextConnect(this)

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

        choice(R.id.pick_double_tap, R.string.setup_double_tap_delay, DoubleTapDelay.entries.map { getString(it.labelRes) to it },
            { ButtonTimingPrefs.doubleTap(this) }) { ButtonTimingPrefs.setDoubleTap(this, it) }
        switch(R.id.switch_holds, { ButtonTimingPrefs.holdsEnabled(this) }) { ButtonTimingPrefs.setHoldsEnabled(this, it) }
        text(R.id.holds_desc) { getString(if (ButtonTimingPrefs.holdsEnabled(this)) R.string.setup_on_press_and_hold_can_fire_hold_gestures else R.string.setup_holds_off_desc) }
        choice(R.id.pick_hold, R.string.setup_hold_delay, LongPressDelay.entries.map { getString(it.labelRes) to it },
            { ButtonTimingPrefs.longPress(this) }) { ButtonTimingPrefs.setLongPress(this, it) }
        shown += {
            findViewById<View>(R.id.pick_hold).run { isEnabled = ButtonTimingPrefs.holdsEnabled(context); alpha = if (isEnabled) 1f else 0.5f }
        }
    }

    private fun rides() {
        switch(R.id.switch_log_trips, { AppSettings.logTrips(this) }) { AppSettings.setLogTrips(this, it) }
        switch(R.id.switch_parking, { RideExtras.parking(this) }) { RideExtras.setParking(this, it) }
        switch(R.id.switch_turns, { NextTurn.enabled }) { NextTurn.setEnabled(this, it); if (it) nextConnect() }
    }

    private fun volume() {
        choice(R.id.pick_volume, R.string.speed_volume_level, SpeedVolumeLevel.entries.map { getString(it.labelRes) to it },
            { SpeedVolumePrefs.level(this) }) { SpeedVolumePrefs.setLevel(this, it); SpeedVolume.sync(this); LogBus.log("→ speed volume: ${it.id}") }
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
                    row(R.drawable.ic_dash, SettingsPage.COMPAT.title, getString(R.string.setup_bike_profile) + ": " + ProfilePrefs.get(this@SettingsPageActivity).shortLabel, open = open(SettingsPage.COMPAT))
                    row(R.drawable.ic_clock, SettingsPage.CLOCK.title, getString(R.string.setup_clock_sub), open = open(SettingsPage.CLOCK))
                    row(R.drawable.ic_wifi, SettingsPage.WIFI.title, AppSettings.transport(this@SettingsPageActivity).label, open = open(SettingsPage.WIFI))
                }
            }
        }
    }

    private fun compat() {
        choice(R.id.pick_profile, R.string.setup_bike_profile, ProfileOverride.entries.map { explained(it.shortLabel, getString(it.detailRes)) to it },
            { ProfilePrefs.get(this) }) { ProfilePrefs.set(this, it); nextConnect() }
        choice(R.id.pick_resolution, R.string.setup_resolution_orientation, ResolutionMode.entries.map { getString(it.labelRes) to it },
            { VideoPrefs.resolution(this) }) { VideoPrefs.setResolution(this, it); nextConnect() }
        choice(R.id.pick_dpi, R.string.setup_aa_dpi, listOf<Int?>(null, 160, 180, 240, 320).map { (it?.toString() ?: getString(R.string.setup_aa_dpi_auto)) to it },
            { VideoPrefs.dpiOverride(this) }) { VideoPrefs.setDpiOverride(this, it); nextConnect() }
        choice(R.id.pick_mirror, R.string.setup_mirror_orientation, MirrorOrientation.entries.map { getString(it.labelRes) to it },
            { VideoPrefs.mirrorOrientation(this) }) { VideoPrefs.setMirrorOrientation(this, it); nextConnect() }
        // Each turns the other off.
        switch(R.id.switch_nontouch, { AppSettings.forceNonTouch(this) }) { AppSettings.setForceNonTouch(this, it); nextConnect() }
        switch(R.id.switch_forcetouch, { AppSettings.forceTouch(this) }) { AppSettings.setForceTouch(this, it); nextConnect() }
        // At once, if the dashboard is up.
        switch(R.id.switch_pause_picture, { AppSettings.pausePicture(this) }) {
            AppSettings.setPausePicture(this, it)
            if (it) AaVideoBridge.onVideoHidden?.invoke() else if (AaVideoBridge.picturePaused) AaVideoBridge.resumePicture?.invoke()
        }
    }

    private fun clock() {
        choice(R.id.pick_resync, R.string.setup_clock_resync, listOf(
            getString(R.string.setup_clock_resync_smart) to ClockResyncMode.SMART, getString(R.string.setup_clock_resync_once) to ClockResyncMode.ONCE,
            getString(R.string.res_off) to ClockResyncMode.OFF,
        ), { AppSettings.clockResyncMode(this) }) { AppSettings.setClockResyncMode(this, it); LogBus.log("→ clock resync ${it.id}") }
        switch(R.id.switch_keep_wifi, { AppSettings.keepWifiAfterDisconnect(this) }) { AppSettings.setKeepWifiAfterDisconnect(this, it) }
        switch(R.id.switch_bt_clock, { AppSettings.bluetoothClockSync(this) }) { AppSettings.setBluetoothClockSync(this, it) }
    }

    private fun wifi() {
        choice(R.id.pick_transport, R.string.setup_wi_fi_transport, WifiTransport.entries.map { it.label to it },
            { AppSettings.transport(this) }) { AppSettings.setTransport(this, it); nextConnect() }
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

        /** For what only changes with a new connection: worth saying only while there is one. */
        internal fun nextConnect(ctx: Context) {
            if (AaVideoBridge.pipeline != null) Toast.makeText(ctx, R.string.setup_applies_next, Toast.LENGTH_SHORT).show()
        }

        @StringRes fun volumeLabel(ctx: Context): Int = when (SpeedVolumePrefs.level(ctx)) {
            SpeedVolumeLevel.LOW -> R.string.speed_volume_low
            SpeedVolumeLevel.MEDIUM -> R.string.speed_volume_medium
            SpeedVolumeLevel.HIGH -> R.string.speed_volume_high
            else -> R.string.speed_volume_off
        }
    }
}
