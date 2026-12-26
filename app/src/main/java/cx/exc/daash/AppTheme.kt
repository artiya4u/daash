// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate

/** The app's own screens, light or dark: as the phone, or always one of them. The dash has its own ([MapTheme]). */
enum class AppTheme(@StringRes val label: Int, private val mode: Int) {
    PHONE(R.string.theme_phone, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT(R.string.theme_light, AppCompatDelegate.MODE_NIGHT_NO),
    DARK(R.string.theme_dark, AppCompatDelegate.MODE_NIGHT_YES);

    companion object {
        private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("app_theme", Context.MODE_PRIVATE)

        fun chosen(ctx: Context): AppTheme = prefs(ctx).getString("theme", null).let { saved -> entries.firstOrNull { it.name == saved } ?: PHONE }

        fun choose(ctx: Context, theme: AppTheme) {
            prefs(ctx).edit().putString("theme", theme.name).apply()
            apply(ctx)
        }

        /** As the app starts, and when it is changed: open screens are drawn again, but for the main one, which waits ([MainActivity.followColours]). */
        fun apply(ctx: Context) = AppCompatDelegate.setDefaultNightMode(chosen(ctx).mode)

        /** What a screen made now would be. */
        fun dark(ctx: Context): Boolean = when (chosen(ctx)) {
            LIGHT -> false
            DARK -> true
            PHONE -> Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        }
    }
}
