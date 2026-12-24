// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package dev.zanderp.opencfmoto

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/** A sheet with one full-width row per action, each with its icon and what it does ("More", Help, the parked bike). */
object MoreSheet {
    class Item(
        @DrawableRes val icon: Int,
        val title: String,
        val sub: String = "",
        val enabled: Boolean = true,
        val action: () -> Unit,
    )

    fun show(activity: Activity, items: List<Item>, title: String? = null) {
        if (activity.isFinishing || activity.isDestroyed) return
        val dp = activity.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val dialog = BottomSheetDialog(activity)
        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(12), 0, px(12))
        }
        val ripple = android.util.TypedValue().also {
            activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        }.resourceId
        if (title != null) list.addView(TextView(activity).apply {
            text = title
            textSize = 20f
            typeface = androidx.core.content.res.ResourcesCompat.getFont(activity, R.font.aun_sans_bold)
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
            setPadding(px(22), px(8), px(22), px(8))
        })
        for (item in items) {
            val texts = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(activity).apply {
                    text = item.title
                    textSize = 16f
                    setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
                })
                if (item.sub.isNotBlank()) addView(TextView(activity).apply {
                    text = item.sub
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
                })
            }
            val row = LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(60)
                setPadding(px(22), px(8), px(22), px(8))
                setBackgroundResource(ripple)
                addView(iconView(activity, item.icon, ContextCompat.getColor(activity, R.color.accent)).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(px(24), px(24)).apply { marginEnd = px(20) })
                addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                isEnabled = item.enabled
                alpha = if (item.enabled) 1f else 0.4f
                if (item.enabled) setOnClickListener { dialog.dismiss(); item.action() }
            }
            list.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        dialog.setContentView(NestedScrollView(activity).apply { addView(list) })
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        dialog.show()
    }
}
