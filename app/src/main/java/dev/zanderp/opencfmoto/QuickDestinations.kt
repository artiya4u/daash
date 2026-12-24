// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package dev.zanderp.opencfmoto

import android.app.Activity
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * One-tap destinations under the search box: Home and Work (the first two [SavedPlaces] slots, shared with the
 * handlebar-button actions). Routes open in Google Maps.
 */
object QuickDestinations {
    fun render(activity: Activity, row: LinearLayout, navigate: (String) -> Unit) {
        fun again() = render(activity, row, navigate)
        row.removeAllViews()
        fun chip(icon: Int, label: String, onClick: () -> Unit, onLong: (() -> Unit)? = null) {
            val b = MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = label
                isAllCaps = false
                icon(icon)
                setOnClickListener { onClick() }
                onLong?.let { l -> setOnLongClickListener { l(); true } }
            }
            row.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (8 * activity.resources.displayMetrics.density).toInt()
            })
        }
        for ((slot, icon, nameRes) in listOf(
            Triple(0, R.drawable.ic_home, R.string.dest_home), Triple(1, R.drawable.ic_briefcase, R.string.dest_work),
        )) {
            val label = activity.getString(nameRes)
            if (SavedPlaces.isSet(activity, slot)) {
                chip(icon, label, { navigate(SavedPlaces.query(activity, slot)) }, { editPlace(activity, slot, nameRes) { again() } })
            } else {
                chip(icon, "$label +", { editPlace(activity, slot, nameRes) { again() } })
            }
        }
    }

    /** Set or change Home / Work: an address or place name, whatever Maps understands. */
    private fun editPlace(activity: Activity, slot: Int, nameRes: Int, done: () -> Unit) {
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS
            hint = activity.getString(R.string.dest_address_hint)
            setText(SavedPlaces.query(activity, slot))
        }
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.dest_set_title, activity.getString(nameRes)))
            .setView(FrameLayout(activity).apply { setPadding(pad, pad / 2, pad, 0); addView(input) })
            .setPositiveButton(R.string.dest_save) { _, _ ->
                SavedPlaces.set(activity, slot, activity.getString(nameRes), input.text.toString())
                done()
            }
            .setNeutralButton(R.string.dest_clear) { _, _ -> SavedPlaces.set(activity, slot, "", ""); done() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
