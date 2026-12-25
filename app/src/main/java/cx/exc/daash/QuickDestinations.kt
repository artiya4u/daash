// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.app.Activity
import android.content.Context
import android.location.Location
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The tiles under the search box: petrol, Home and Work (the first two [SavedPlaces] slots, shared with the
 * handlebar-button actions). Routes open in Google Maps.
 */
object QuickDestinations {
    fun render(activity: Activity, row: LinearLayout, petrol: () -> Unit, navigate: (destination: String, name: String) -> Unit) {
        fun again() = render(activity, row, petrol, navigate)
        val gap = (8 * activity.resources.displayMetrics.density).toInt()
        row.removeAllViews()
        fun tile(icon: Int, name: String, sub: String, edit: (() -> Unit)? = null, go: () -> Unit) {
            val v = activity.layoutInflater.inflate(R.layout.tile_destination, row, false)
            v.findViewById<ImageView>(R.id.tile_icon).setImageResource(icon)
            v.findViewById<TextView>(R.id.tile_name).text = name
            v.findViewById<TextView>(R.id.tile_sub).text = sub
            v.findViewById<View>(R.id.tile).setOnClickListener { go() }
            if (edit != null) v.findViewById<MaterialButton>(R.id.tile_edit).apply {
                iconOnly(R.drawable.ic_edit, activity.getString(R.string.dest_set_title, name))
                iconSize = gap * 2
                setOnClickListener { edit() }
                visibility = View.VISIBLE
            }
            (v.layoutParams as LinearLayout.LayoutParams).marginStart = if (row.childCount == 0) 0 else gap
            row.addView(v)
        }
        if (Places.available(activity)) tile(R.drawable.ic_droplet, activity.getString(R.string.petrol_chip), activity.getString(R.string.petrol_sub)) { petrol() }
        for ((slot, icon, nameRes) in listOf(
            Triple(0, R.drawable.ic_home, R.string.dest_home), Triple(1, R.drawable.ic_briefcase, R.string.dest_work),
        )) {
            val set = SavedPlaces.isSet(activity, slot)
            // The same places as the handlebar buttons', where they can have another name.
            val name = SavedPlaces.name(activity, slot).takeIf { it.isNotBlank() && set } ?: activity.getString(nameRes)
            fun change() = if (PickPlaceActivity.available(activity)) PickPlaceActivity.start(activity, slot, name) else editPlace(activity, slot, name) { again() }
            if (set) tile(icon, name, about(activity, slot), ::change) { navigate(SavedPlaces.destination(activity, slot), name) }
            else tile(icon, name, activity.getString(R.string.dest_add)) { change() }
        }
    }

    /** How far a place from the map is, as the crow flies; for one that was typed, what was typed. */
    private fun about(ctx: Context, slot: Int): String {
        val at = SavedPlaces.at(ctx, slot).split(",").mapNotNull { it.toDoubleOrNull() }
        if (at.size != 2) return SavedPlaces.query(ctx, slot)
        val here = RideExtras.lastLocation(ctx, 60 * 60_000L) ?: return ctx.getString(R.string.dest_saved)
        val m = FloatArray(1).also { Location.distanceBetween(here.latitude, here.longitude, at[0], at[1], it) }[0].toInt()
        return Parking.distanceText(m)
    }

    /** Without a map: set or change Home / Work as an address or place name, whatever Maps understands. */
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
