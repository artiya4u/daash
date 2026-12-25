// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat

/** A menu that floats over the page beside what was tapped: a few options, with a tick on the current one, or none at -1. */
internal object ChoiceMenu {
    fun show(anchor: View, options: List<CharSequence>, current: Int, pick: (Int) -> Unit) {
        val ctx = anchor.context
        fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
        val box = ScrollView(ctx).apply {
            setBackgroundResource(R.drawable.bg_menu)
            clipToOutline = true
            addView(list)
        }
        val width = minOf(dp(280), anchor.rootView.width - dp(32))
        val menu = PopupWindow(box, width, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))   // the shadow comes from the box's outline
            elevation = dp(12).toFloat()
        }
        options.forEachIndexed { i, o ->
            val on = i == current
            list.addView(LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                setPadding(dp(20), dp(8), dp(16), dp(8))
                setBackgroundResource(R.drawable.press_menu)
                addView(TextView(ctx).apply {
                    text = o
                    textSize = 16f
                    setTextColor(ctx.getColor(if (on) R.color.accent else R.color.text_primary))
                    if (on) typeface = ResourcesCompat.getFont(ctx, R.font.aun_sans_semibold)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
                addView(iconView(ctx, R.drawable.ic_check, ctx.getColor(R.color.accent)).apply {
                    visibility = if (on) View.VISIBLE else View.INVISIBLE
                }, LinearLayout.LayoutParams(dp(22), dp(22)))
                isSelected = on   // read out by TalkBack
                contentDescription = o
                setOnClickListener { menu.dismiss(); if (!on) pick(i) }
            })
        }
        // Below the row if it fits there, else above it; always inside the screen.
        box.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val at = IntArray(2).also { anchor.getLocationInWindow(it) }
        val bottom = anchor.rootView.height - dp(32)
        val top = dp(48)
        val below = at[1] + anchor.height
        val y = if (below + box.measuredHeight <= bottom) below else at[1] - box.measuredHeight
        menu.showAtLocation(anchor, Gravity.TOP or Gravity.START, at[0] + anchor.width - width, y.coerceIn(top, maxOf(top, bottom - box.measuredHeight)))
    }
}
