// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.app.Activity
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * One-tap destinations under the search box: petrol, and Home and Work (the first two [SavedPlaces] slots, shared with the
 * handlebar-button actions). Routes open in Google Maps.
 */
object QuickDestinations {
    fun render(activity: Activity, row: LinearLayout, petrol: () -> Unit, navigate: (String) -> Unit) {
        fun again() = render(activity, row, petrol, navigate)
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
        if (Places.available(activity)) chip(R.drawable.ic_droplet, activity.getString(R.string.petrol_chip), petrol)
        for ((slot, icon, nameRes) in listOf(
            Triple(0, R.drawable.ic_home, R.string.dest_home), Triple(1, R.drawable.ic_briefcase, R.string.dest_work),
        )) {
            // The same places as the handlebar buttons', where they can have another name.
            val label = SavedPlaces.name(activity, slot).takeIf { it.isNotBlank() && SavedPlaces.isSet(activity, slot) } ?: activity.getString(nameRes)
            if (SavedPlaces.isSet(activity, slot)) {
                chip(icon, label, { navigate(SavedPlaces.query(activity, slot)) }, { editPlace(activity, slot, label) { again() } })
                val dp = activity.resources.displayMetrics.density
                row.addView(MaterialButton(activity, null, com.google.android.material.R.attr.materialIconButtonStyle).apply {
                    iconOnly(R.drawable.ic_edit, activity.getString(R.string.dest_set_title, label))
                    setOnClickListener { editPlace(activity, slot, label) { again() } }
                }, LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt()).apply { marginEnd = (8 * dp).toInt() })
            } else {
                chip(icon, "$label +", { editPlace(activity, slot, label) { again() } })
            }
        }
    }

    /** Set or change Home / Work: an address or place name, whatever Maps understands. */
    private fun editPlace(activity: Activity, slot: Int, name: String, done: () -> Unit) {
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS
            hint = activity.getString(R.string.dest_address_hint)
            setText(SavedPlaces.query(activity, slot))
        }
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.dest_set_title, name))
            .setView(FrameLayout(activity).apply { setPadding(pad, pad / 2, pad, 0); addView(input) })
            .setPositiveButton(R.string.dest_save) { _, _ ->
                SavedPlaces.set(activity, slot, name, input.text.toString())
                done()
            }
            .setNeutralButton(R.string.dest_clear) { _, _ -> SavedPlaces.set(activity, slot, "", ""); done() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
