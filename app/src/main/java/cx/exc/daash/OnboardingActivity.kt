// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.google.android.material.button.MaterialButton

/**
 * First run, one thing per page: what the app needs, the permissions, preparing Android Auto, pairing the bike.
 * Each page shows what is already done and re-reads it on resume, so coming back from Android's own screens ticks
 * the steps. It can be left at any point ("Skip"), and opened again from Settings.
 */
class OnboardingActivity : AppCompatActivity() {
    private enum class Page { WELCOME, ACCESS, ANDROID_AUTO, PAIR, READY }

    private class Access(
        @DrawableRes val icon: Int, @StringRes val title: Int, @StringRes val why: Int,
        val permissions: List<String>, val optional: Boolean = false,
    )

    private var page = Page.WELCOME
    private var openedAndroidAuto = false
    /** Android no longer shows its own question: only the app's settings page can turn it on. */
    private var accessDenied = false
    private val again get() = intent.getBooleanExtra(EXTRA_AGAIN, false)

    private val accessLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        rememberAsked()
        accessDenied = missing(required = true).any { !ActivityCompat.shouldShowRequestPermissionRationale(this, it) }
        if (missing(required = true).isEmpty()) go(Page.ANDROID_AUTO) else render()
    }

    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val raw = result.data?.getStringExtra(QrScanActivity.RESULT_QR)
        if (result.resultCode != RESULT_OK || raw == null) return@registerForActivityResult
        val qr = QrData.parse(raw)
        if (qr == null) {
            Toast.makeText(this, QrData.parseFailureHint(raw) ?: getString(R.string.main_invalid_qr), Toast.LENGTH_LONG).show()
            return@registerForActivityResult
        }
        BikeMemory.save(this, raw, qr)
        // Which bike is it? Names it, and applies the picture settings known to work.
        BikePicker.maybeAsk(this, raw) { go(Page.READY) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_onboarding)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.ob_root)) { v, insets ->
            val b = insets.getInsets(SafeInsets.BARS)
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        page = Page.entries[savedInstanceState?.getInt(STATE_PAGE) ?: if (again) Page.ACCESS.ordinal else 0]
        openedAndroidAuto = savedInstanceState?.getBoolean(STATE_OPENED_AA) ?: false
        accessDenied = savedInstanceState?.getBoolean(STATE_DENIED) ?: false

        findViewById<MaterialButton>(R.id.ob_back).apply {
            iconOnly(R.drawable.ic_arrow_left, getString(R.string.controls_back))
            setOnClickListener { back() }
        }
        findViewById<View>(R.id.ob_skip).setOnClickListener { finishGuide() }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = back()
        })
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_PAGE, page.ordinal)
        outState.putBoolean(STATE_OPENED_AA, openedAndroidAuto)
        outState.putBoolean(STATE_DENIED, accessDenied)
    }

    private fun back() {
        val first = if (again) Page.ACCESS else Page.WELCOME
        when {
            page.ordinal > first.ordinal -> go(Page.entries[page.ordinal - 1])
            again -> finish()
            else -> finishAffinity()   // out of the app, not into a home screen that isn't set up
        }
    }

    private fun go(to: Page) {
        page = to
        render()
        findViewById<ScrollView>(R.id.ob_scroll).scrollTo(0, 0)
        findViewById<View>(R.id.ob_content).apply {
            alpha = 0f
            animate().alpha(1f).setDuration(180).start()
        }
        findViewById<View>(R.id.ob_title).sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    /** Leave the guide, finished or not; [connect] goes straight on to connecting to the bike. */
    private fun finishGuide(connect: Boolean = false) {
        SetupHelper.markSeen(this)
        if (connect) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.EXTRA_WIDGET_CONNECT, true),
            )
        } else {
            MainActivity.holdAutoConnect()   // chose not to connect now: don't do it behind their back
        }
        finish()
    }

    // ── pages

    private fun render() {
        val first = if (again) Page.ACCESS else Page.WELCOME
        findViewById<View>(R.id.ob_back).visibility = if (page != first || again) View.VISIBLE else View.INVISIBLE
        findViewById<View>(R.id.ob_skip).visibility = if (page == Page.WELCOME || page == Page.READY) View.INVISIBLE else View.VISIBLE
        renderProgress()
        findViewById<LinearLayout>(R.id.ob_rows).removeAllViews()
        findViewById<View>(R.id.ob_note).visibility = View.GONE
        when (page) {
            Page.WELCOME -> welcome()
            Page.ACCESS -> access()
            Page.ANDROID_AUTO -> androidAuto()
            Page.PAIR -> pair()
            Page.READY -> ready()
        }
    }

    private fun welcome() {
        findViewById<ImageView>(R.id.ob_icon).apply {
            imageTintList = null
            background = null
            setPadding(0, 0, 0, 0)
            setImageResource(R.mipmap.ic_launcher)
        }
        findViewById<TextView>(R.id.ob_title).showBrand()
        findViewById<TextView>(R.id.ob_body).setText(R.string.ob_welcome_body)
        row(R.drawable.ic_smartphone, R.string.ob_need_phone, R.string.ob_need_phone_sub)
        row(R.drawable.ic_monitor, R.string.ob_need_dash, R.string.ob_need_dash_sub)
        row(R.drawable.ic_motorbike, R.string.ob_need_bike, R.string.ob_need_bike_sub)
        buttons(getString(R.string.ob_start), { go(Page.ACCESS) })
    }

    private fun access() {
        header(R.drawable.ic_check_circle, R.string.ob_access_title, R.string.ob_access_body)
        for (a in accesses()) {
            val sub = getString(a.why).let { if (a.optional) getString(R.string.ob_optional, it) else it }
            row(a.icon, getString(a.title), sub, done = a.permissions.all(::granted))
        }
        when {
            missing(required = true).isEmpty() -> buttons(getString(R.string.ob_continue), { go(Page.ANDROID_AUTO) })
            accessDenied -> {
                note(R.string.ob_access_denied)
                buttons(getString(R.string.ob_app_settings), ::openAppSettings, getString(R.string.ob_not_now), { go(Page.ANDROID_AUTO) })
            }
            else -> buttons(
                getString(R.string.ob_allow), { accessLauncher.launch(missing(required = false).toTypedArray()) },
                getString(R.string.ob_not_now), { go(Page.ANDROID_AUTO) },
            )
        }
    }

    private fun androidAuto() {
        if (!SetupHelper.isAndroidAutoInstalled(this)) {
            header(R.drawable.ic_download, R.string.ob_aa_title, R.string.ob_aa_missing)
            buttons(getString(R.string.setup_install_android_auto), ::installAndroidAuto, getString(R.string.ob_not_now), { go(Page.PAIR) })
            return
        }
        if (!needsHeadUnitServer() || HeadUnitServer.probe(this) == true) {
            header(R.drawable.ic_check_circle, R.string.ob_aa_ready_title, R.string.ob_aa_ready)
            buttons(getString(R.string.ob_continue), { go(Page.PAIR) })
            return
        }
        header(R.drawable.ic_settings, R.string.ob_aa_title, R.string.ob_aa_body)
        step(1, R.string.ob_aa_open, R.string.ob_aa_open_sub)
        step(2, R.string.ob_aa_version, R.string.ob_aa_version_sub)
        step(3, R.string.ob_aa_server, R.string.ob_aa_server_sub)
        note(R.string.ob_aa_sources, R.color.text_secondary)   // only if it comes to that
        val open = { openedAndroidAuto = true; HeadUnitServer.openSettings(this); render() }
        if (!openedAndroidAuto) {
            buttons(getString(R.string.ob_aa_button), open, getString(R.string.ob_not_now), { go(Page.PAIR) })
        } else {
            buttons(getString(R.string.ob_aa_did_it), { go(Page.PAIR) }, getString(R.string.ob_aa_button_again), open)
        }
    }

    private fun pair() {
        val bike = BikeMemory.lastBikeName(this)
        if (bike != null) {
            header(R.drawable.ic_check, R.string.ob_pair_title, 0)
            findViewById<TextView>(R.id.ob_body).text = getString(R.string.ob_pair_done, bike)
            buttons(getString(R.string.ob_continue), { go(Page.READY) }, getString(R.string.ob_pair_another), ::scan)
            return
        }
        header(R.drawable.ic_maximize, R.string.ob_pair_title, R.string.ob_pair_body)
        step(1, R.string.ob_pair_on, R.string.ob_pair_on_sub)
        step(2, R.string.ob_pair_screen, R.string.ob_pair_screen_sub)
        step(3, R.string.ob_pair_scan, R.string.ob_pair_scan_sub)
        buttons(getString(R.string.ob_pair_button), ::scan, getString(R.string.ob_pair_later), { go(Page.READY) })
    }

    private fun ready() {
        val bike = BikeMemory.lastBikeName(this)
        val phoneReady = missing(required = true).isEmpty() && SetupHelper.isAndroidAutoInstalled(this)
        when {
            !phoneReady -> header(R.drawable.ic_alert_triangle, R.string.ob_almost_title, R.string.ob_almost_body)
            bike == null -> header(R.drawable.ic_check, R.string.ob_almost_title, R.string.ob_ready_no_bike)
            else -> {
                header(R.drawable.ic_check, R.string.ob_ready_title, 0)
                findViewById<TextView>(R.id.ob_body).text = getString(R.string.ob_ready_bike, bike)
            }
        }
        row(R.drawable.ic_power, R.string.ob_tip_connect, R.string.ob_tip_connect_sub)
        row(R.drawable.ic_monitor, R.string.ob_tip_dash, R.string.ob_tip_dash_sub)
        row(R.drawable.ic_battery_charging, R.string.ob_tip_battery, R.string.ob_tip_battery_sub)
        // With something still missing, Connect would only stop and ask for it.
        if (phoneReady && bike != null) buttons(getString(R.string.ob_connect), { finishGuide(connect = true) }, getString(R.string.ob_look_around), { finishGuide() })
        else buttons(getString(R.string.ob_open_app), { finishGuide() })
    }

    // ── what each page is made of

    private fun header(@DrawableRes icon: Int, @StringRes title: Int, @StringRes body: Int) {
        val pad = (14 * resources.displayMetrics.density).toInt()
        findViewById<ImageView>(R.id.ob_icon).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(getColor(R.color.accent))
            setBackgroundResource(R.drawable.bg_step)
            setPadding(pad, pad, pad, pad)
        }
        findViewById<TextView>(R.id.ob_title).setText(title)
        if (body != 0) findViewById<TextView>(R.id.ob_body).setText(body)
    }

    private fun row(@DrawableRes icon: Int, title: String, sub: String, done: Boolean = false, number: Int = 0) {
        val list = findViewById<LinearLayout>(R.id.ob_rows)
        val v = LayoutInflater.from(this).inflate(R.layout.row_onboarding, list, false)
        if (icon != 0) v.findViewById<ImageView>(R.id.row_icon).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(getColor(R.color.accent))
        }
        if (number > 0) v.findViewById<TextView>(R.id.row_number).text = number.toString()
        v.findViewById<TextView>(R.id.row_title).text = title
        v.findViewById<TextView>(R.id.row_sub).text = sub
        v.findViewById<View>(R.id.row_done).visibility = if (done) View.VISIBLE else View.INVISIBLE
        list.addView(v)
    }

    private fun row(@DrawableRes icon: Int, @StringRes title: Int, @StringRes sub: Int) = row(icon, getString(title), getString(sub))

    private fun step(number: Int, @StringRes title: Int, @StringRes sub: Int, done: Boolean = false) =
        row(0, AaMenu.text(this, title), AaMenu.text(this, sub), done, number)

    private fun note(@StringRes text: Int, @ColorRes color: Int = R.color.status_busy) = findViewById<TextView>(R.id.ob_note).run {
        this.text = AaMenu.text(this@OnboardingActivity, text)
        setTextColor(getColor(color))
        visibility = View.VISIBLE
    }

    private fun buttons(primary: String, onPrimary: () -> Unit, secondary: String? = null, onSecondary: () -> Unit = {}) {
        findViewById<MaterialButton>(R.id.ob_primary).apply { text = primary; setOnClickListener { onPrimary() } }
        findViewById<MaterialButton>(R.id.ob_secondary).apply {
            visibility = if (secondary == null) View.INVISIBLE else View.VISIBLE
            text = secondary
            setOnClickListener { onSecondary() }
        }
    }

    /** One bar per page after the welcome, filled up to this one. */
    private fun renderProgress() {
        val bar = findViewById<LinearLayout>(R.id.ob_progress)
        val pages = Page.entries.drop(1)
        bar.visibility = if (page == Page.WELCOME) View.INVISIBLE else View.VISIBLE
        bar.contentDescription = getString(R.string.ob_progress, page.ordinal, pages.size)
        bar.removeAllViews()
        for (p in pages) bar.addView(
            View(this).apply { setBackgroundColor(getColor(if (p.ordinal <= page.ordinal) R.color.accent else R.color.surface_high)) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = (4 * resources.displayMetrics.density).toInt() },
        )
    }

    // ── permissions

    private fun accesses(): List<Access> = buildList {
        add(Access(R.drawable.ic_camera, R.string.ob_camera, R.string.ob_camera_why, listOf(Manifest.permission.CAMERA)))
        add(Access(R.drawable.ic_map_pin, R.string.ob_location, R.string.ob_location_why, listOf(Manifest.permission.ACCESS_FINE_LOCATION)))
        val nearby = buildList {
            if (Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_CONNECT); add(Manifest.permission.BLUETOOTH_SCAN) }
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
            if (Build.VERSION.SDK_INT >= 37) add("android.permission.ACCESS_LOCAL_NETWORK")
        }
        if (nearby.isNotEmpty()) add(Access(R.drawable.ic_bluetooth, R.string.ob_nearby, R.string.ob_nearby_why, nearby))
        if (Build.VERSION.SDK_INT >= 33) {
            add(Access(R.drawable.ic_bell, R.string.ob_notifications, R.string.ob_notifications_why, listOf(Manifest.permission.POST_NOTIFICATIONS)))
        }
        add(Access(R.drawable.ic_mic, R.string.ob_mic, R.string.ob_mic_why, listOf(Manifest.permission.RECORD_AUDIO), optional = true))
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun missing(required: Boolean): List<String> {
        val list = accesses().filter { !required || !it.optional }.flatMap { it.permissions }.filterNot(::granted)
        // Android 12+ only offers "Precise" when the approximate location is asked for along with it.
        return if (!required && Manifest.permission.ACCESS_FINE_LOCATION in list) list + Manifest.permission.ACCESS_COARSE_LOCATION else list
    }

    /** So Connect doesn't ask again for what was just answered here (same keys as MainActivity). */
    private fun rememberAsked() {
        val e = getSharedPreferences(MainActivity.PREFS_PERMS, MODE_PRIVATE).edit()
            .putBoolean(MainActivity.KEY_BT_ASKED, true).putBoolean(MainActivity.KEY_MIC_ASKED, true)
        if (!granted(Manifest.permission.RECORD_AUDIO)) e.putLong(MainActivity.KEY_MIC_DECLINED, System.currentTimeMillis())
        e.apply()
    }

    private fun openAppSettings() = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    // ── Android Auto and the bike

    /** From 17.4 Android Auto only connects while its head unit server is on; before, the switch isn't there. */
    private fun needsHeadUnitServer(): Boolean {
        val v = try { packageManager.getPackageInfo(SetupHelper.GEARHEAD_PACKAGE, 0).versionName } catch (_: Exception) { null }
        return needsHeadUnitServer(v)
    }

    private fun installAndroidAuto() {
        val id = SetupHelper.GEARHEAD_PACKAGE
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$id"))) } catch (_: Exception) {
            open(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$id")))
        }
    }

    private fun scan() = scanLauncher.launch(Intent(this, QrScanActivity::class.java))

    private fun open(intent: Intent) {
        try { startActivity(intent) } catch (_: Exception) { Toast.makeText(this, R.string.open_failed, Toast.LENGTH_SHORT).show() }
    }

    companion object {
        private const val EXTRA_AGAIN = "again"
        private const val STATE_PAGE = "page"
        private const val STATE_OPENED_AA = "opened_aa"
        private const val STATE_DENIED = "denied"

        /** [again]: from Settings, so without the welcome, and going back returns there. */
        fun start(ctx: Context, again: Boolean) =
            ctx.startActivity(Intent(ctx, OnboardingActivity::class.java).putExtra(EXTRA_AGAIN, again))

        /** Unknown versions get the step: better one too many than a bike that never connects. */
        internal fun needsHeadUnitServer(version: String?): Boolean {
            val n = version?.split('.', '-')?.mapNotNull { it.toIntOrNull() } ?: return true
            if (n.size < 2) return true
            return n[0] > 17 || (n[0] == 17 && n[1] >= 4)
        }
    }
}
