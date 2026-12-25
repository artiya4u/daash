// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes

/**
 * What Android Auto's own menus say on this phone, in its language, so the steps name exactly what the rider will see.
 * In [text]: %1$s is Version, %2$s Developer settings, %3$s Unknown sources, %4$s Start and %5$s Stop head unit server.
 */
internal object AaMenu {
    private val names = listOf(
        "settings_about_version" to "Version",
        "menu_action_developer_settings" to "Developer settings",
        "allow_unknown_sources" to "Unknown sources",
        "menu_action_developer_head_unit_network_server" to "Start head unit server",
        "menu_action_developer_head_unit_network_server_stop" to "Stop head unit server",
    )

    fun text(ctx: Context, @StringRes id: Int): String = ctx.getString(id, *words(ctx))

    private fun words(ctx: Context): Array<String> {
        val menus = try {
            // The phone's language, not DAASH's: that is the one Android Auto uses.
            val phone = Configuration().apply { setLocales(Resources.getSystem().configuration.locales) }
            ctx.createPackageContext(SetupHelper.GEARHEAD_PACKAGE, 0).createConfigurationContext(phone).resources
        } catch (_: Exception) { null }
        return names.map { (key, english) ->
            try { menus?.getString(menus.getIdentifier(key, "string", SetupHelper.GEARHEAD_PACKAGE)) } catch (_: Exception) { null } ?: english
        }.toTypedArray()
    }
}
