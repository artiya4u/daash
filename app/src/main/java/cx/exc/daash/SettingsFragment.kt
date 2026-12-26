// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.widget.Toast
import androidx.fragment.app.Fragment

/** The Settings tab: what can be changed, with its current value. Each row opens its page ([SettingsPageActivity]). */
class SettingsFragment : Fragment(R.layout.fragment_settings) {

    /** Drawn again on every return, so the values are always the current ones. */
    override fun onResume() {
        super.onResume()
        draw()
    }

    private fun draw() {
        val act = requireActivity()
        fun open(page: SettingsPage): () -> Unit = { SettingsPageActivity.start(act, page) }
        val ready = SetupHelper.isAndroidAutoInstalled(act) && SetupHelper.permissionsGranted(act)
        SettingsList(requireView().findViewById(R.id.settings_list)).run {
            clear()
            if (!ready) group {
                row(R.drawable.ic_alert_triangle, R.string.setup_guide, getString(R.string.setup_start_missing), R.color.status_busy) { OnboardingActivity.start(act, again = true) }
            }
            group(R.string.set_bike) {
                row(R.drawable.ic_motorbike, R.string.settings_bikes, BikeMemory.lastBikeName(act) ?: getString(R.string.main_no_bike_paired_yet)) { GarageActivity.start(act) }
                row(R.drawable.ic_wifi, R.string.setup_sec_connection, getString(if (AppSettings.autoConnect(act)) R.string.setup_connection_auto else R.string.setup_connection_manual), open = open(SettingsPage.CONNECTION))
                row(R.drawable.ic_sliders, R.string.setup_handlebar, getString(if (ButtonMode.isControlAa(act)) R.string.set_handlebar_aa else R.string.set_handlebar_music), open = open(SettingsPage.HANDLEBAR))
            }
            group(R.string.tab_dash) {
                row(R.drawable.ic_crosshair, R.string.fit_title, getString(R.string.set_adjust_sub)) { ScreenFitActivity.start(act) }
                val qualities = listOf(R.string.setup_smoother, R.string.setup_balanced, R.string.setup_sharper)   // as in VideoQuality
                choice(R.drawable.ic_dash, R.string.setup_video_quality, qualities.map(::getString), VideoPrefs.get(act).ordinal) {
                    VideoPrefs.set(act, VideoQuality.entries[it])
                    SettingsPageActivity.nextConnect(act)
                    draw()
                }
                choice(R.drawable.ic_battery_charging, R.string.setup_battery_power,
                    PowerMode.entries.map { getString(it.labelRes) }, VideoPrefs.power(act).ordinal) {
                    val mode = PowerMode.entries[it]
                    VideoPrefs.setPower(act, mode)
                    AaVideoBridge.pipeline?.setFrameCap(mode.fps)   // live, if connected
                    draw()
                }
                choice(R.drawable.ic_moon, R.string.controls_map_theme, MapTheme.entries.map { getString(it.labelRes) }, NightPrefs.theme(act).ordinal) {
                    NightPrefs.setTheme(act, MapTheme.entries[it])
                    AaVideoBridge.nightSink?.invoke(NightPrefs.isNightNow(act))   // live, if connected
                    draw()
                }
            }
            group(R.string.tab_ride) {
                row(R.drawable.ic_map, R.string.extras_section, getString(R.string.setup_ride_sub), open = open(SettingsPage.RIDES))
                row(R.drawable.ic_volume, R.string.speed_volume_title, getString(SettingsPageActivity.volumeLabel(act)), open = open(SettingsPage.VOLUME))
            }
            group(R.string.set_help) {
                if (ready) row(R.drawable.ic_check_circle, R.string.setup_guide, getString(R.string.setup_start_ready)) { OnboardingActivity.start(act, again = true) }
                row(R.drawable.ic_search, R.string.setup_supported_bikes, getString(R.string.set_bikes_sub), open = open(SettingsPage.BIKES))
                val tags = listOf(null) + Language.NAMES.keys
                choice(R.drawable.ic_globe, R.string.set_language, listOf(getString(R.string.set_language_phone)) + Language.NAMES.values, tags.indexOf(Language.chosen(act)).coerceAtLeast(0)) {
                    Language.choose(act, tags[it])   // draws the whole screen again
                }
                choice(R.drawable.ic_smartphone, R.string.set_app_theme, AppTheme.entries.map { getString(it.label) }, AppTheme.chosen(act).ordinal) {
                    AppTheme.choose(act, AppTheme.entries[it])
                    if (!(act as MainActivity).followColours(chose = true)) Toast.makeText(act, R.string.theme_later, Toast.LENGTH_LONG).show()
                    draw()
                }
                row(R.drawable.ic_settings, R.string.setup_advanced, getString(R.string.setup_advanced_sub), open = open(SettingsPage.ADVANCED))
                row(R.drawable.ic_info, R.string.help_about, getString(R.string.setup_about_sub)) { AboutActivity.start(act) }
            }
        }
    }
}
