// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package dev.zanderp.opencfmoto

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Help on the main screen: install guide, share logs, what's new, report a problem. */
object HelpMenu {
    const val GUIDE_URL = "https://github.com/artiya4u/daash#readme"

    /**
     * Fixing things first; [appItems] (updates,
     * logs, about…) go under "App and updates".
     */
    fun show(
        activity: Activity,
        appItems: List<MoreSheet.Item>,
    ) {
        pick(activity, R.string.help_title, buildList {
            add(MoreSheet.Item(R.drawable.ic_book_open, activity.getString(R.string.help_guide), action = { openGuide(activity) }))
            add(MoreSheet.Item(R.drawable.ic_upload, activity.getString(R.string.help_share_logs), action = { LogShare.share(activity) }))
            add(MoreSheet.Item(R.drawable.ic_alert_circle, activity.getString(R.string.help_report), action = { LogShare.report(activity) }))
            add(MoreSheet.Item(R.drawable.ic_info, activity.getString(R.string.help_interfaces), action = { showInterfacesTip(activity) }))
            add(MoreSheet.Item(R.drawable.ic_more_horizontal, activity.getString(R.string.help_more)) {
                pick(activity, R.string.help_more, appItems)
            })
        })
    }

    private fun pick(activity: Activity, title: Int, items: List<MoreSheet.Item>) =
        MoreSheet.show(activity, items, activity.getString(title))

    fun openGuide(ctx: Context) = openUrl(ctx, GUIDE_URL)

    /** v2.3 · Riders found the link survives switching the dash to screen 1/2 (19 Oct). */
    fun showInterfacesTip(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.help_interfaces_title)
            .setMessage(R.string.help_interfaces_body)
            .setPositiveButton(R.string.whats_new_ok, null)
            .show()
    }

    fun openUrl(ctx: Context, url: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(ctx, R.string.open_failed, Toast.LENGTH_SHORT).show()
        }
    }
}
