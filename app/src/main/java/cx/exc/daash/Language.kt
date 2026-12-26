// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

/**
 * The app's language: the phone's, or one chosen in Settings. From Android 13 the system keeps the choice (it is also in
 * the phone's own settings) and applies it everywhere. Before that, AppCompat does it for the screens and [applyOld] for
 * the rest: notifications, and texts from code without a screen.
 */
internal object Language {
    /** Those in res/values-*, each in its own language; also in xml/locales_config. */
    val NAMES = linkedMapOf("en" to "English", "th" to "ไทย")

    private const val PREFS = "app_language"
    private const val KEY = "tag"
    private val old = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The one chosen, or null for the phone's. */
    fun chosen(ctx: Context): String? =
        if (old) prefs(ctx).getString(KEY, null)
        else ctx.getSystemService(LocaleManager::class.java).applicationLocales.let { if (it.isEmpty) null else it[0].language }

    /** A language the app no longer has was chosen (Spanish, Catalan and Italian, until December 2026): the phone's again. */
    fun forgetGone(ctx: Context) {
        val was = try { chosen(ctx) } catch (_: Exception) { null } ?: return
        if (was !in NAMES) choose(ctx, null)
    }

    /** The open screens are drawn again in it. */
    fun choose(ctx: Context, tag: String?) {
        if (old) {
            prefs(ctx).edit().putString(KEY, tag).apply()
            applyOld(ctx.applicationContext as Application)
        } else {
            ctx.getSystemService(LocaleManager::class.java).applicationLocales = if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        }
    }

    /** What the phone itself is in, whatever was chosen here. */
    fun ofPhone(ctx: Context): LocaleList =
        if (old) Resources.getSystem().configuration.locales else ctx.getSystemService(LocaleManager::class.java).systemLocales

    /** As the app starts, and when the phone's settings change, which puts its own language back. */
    fun applyOld(app: Application) {
        if (!old) return
        val tag = chosen(app)
        AppCompatDelegate.setApplicationLocales(if (tag == null) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag))
        val locales = if (tag == null) ofPhone(app) else LocaleList(Locale.forLanguageTag(tag))
        LocaleList.setDefault(locales)
        // Services and receivers share these resources with the application.
        @Suppress("DEPRECATION")
        app.resources.updateConfiguration(Configuration(app.resources.configuration).apply { setLocales(locales) }, app.resources.displayMetrics)
    }
}
