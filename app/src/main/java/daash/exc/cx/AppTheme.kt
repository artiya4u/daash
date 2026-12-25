// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package daash.exc.cx

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/** Light or dark for the app on the phone. What the dash shows has its own setting ([NightPrefs]). */
enum class AppTheme(val mode: Int) {
    PHONE(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT(AppCompatDelegate.MODE_NIGHT_NO),
    DARK(AppCompatDelegate.MODE_NIGHT_YES);

    companion object {
        private const val PREFS = "app_theme"
        private const val KEY = "theme"

        fun get(ctx: Context): AppTheme {
            val name = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            return entries.firstOrNull { it.name == name } ?: PHONE
        }

        fun set(ctx: Context, theme: AppTheme) {
            ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, theme.name).apply()
            apply(ctx)
        }

        fun apply(ctx: Context) = AppCompatDelegate.setDefaultNightMode(get(ctx).mode)
    }
}
