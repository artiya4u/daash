// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.button.MaterialButton

/** Fills [into] with groups of rows: icon, title, current value, and an arrow: to the side for a page, down for a menu. */
internal class SettingsList(private val into: LinearLayout) {
    private val ctx = into.context
    private lateinit var card: LinearLayout
    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun clear() = into.removeAllViews()

    fun group(@StringRes title: Int = 0, rows: SettingsList.() -> Unit): Unit =
        group(if (title == 0) "" else ctx.getString(title), rows = rows)

    /** [note] goes at the end of the title's line, or a cross that does [close]. */
    fun group(title: String, note: String = "", close: (() -> Unit)? = null, rows: SettingsList.() -> Unit) {
        if (title.isNotEmpty()) into.addView(LinearLayout(ctx).apply {
            addView(heading(title).apply { isAccessibilityHeading = true }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (note.isNotEmpty()) addView(heading(note))
            if (close != null) {
                gravity = Gravity.CENTER_VERTICAL
                addView(MaterialButton(ctx, null, com.google.android.material.R.attr.materialIconButtonStyle).apply {
                    iconOnly(R.drawable.ic_x, ctx.getString(R.string.list_close))
                    setOnClickListener { close() }
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
            }
        }, margins(top = if (close == null) 20 else 8))   // the cross brings its own space
        card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_stat_tile)
            clipToOutline = true
        }
        into.addView(card, margins(top = if (close == null) 10 else 0))
        rows()
    }

    fun row(@DrawableRes icon: Int, @StringRes title: Int, value: CharSequence, @ColorRes tint: Int = R.color.accent, open: () -> Unit) =
        row(icon, ctx.getString(title), value, tint) { open() }

    /** A row whose options float over it when it is tapped. */
    fun choice(@DrawableRes icon: Int, @StringRes title: Int, options: List<CharSequence>, current: Int, pick: (Int) -> Unit) =
        row(icon, ctx.getString(title), options[current], arrow = R.drawable.ic_chevron_down) { ChoiceMenu.show(it, options, current, pick) }

    fun row(@DrawableRes icon: Int, title: String, value: CharSequence, @ColorRes tint: Int = R.color.accent, @DrawableRes arrow: Int = R.drawable.ic_chevron_right, open: (View) -> Unit) {
        line(54)
        card.addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(16), dp(10), dp(12), dp(10))
            setBackgroundResource(R.drawable.press_flat)
            addView(iconView(ctx, icon, ctx.getColor(tint)), LinearLayout.LayoutParams(dp(22), dp(22)))
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, 16f, R.color.text_primary))
                if (value.isNotBlank()) addView(text(value, 14f, R.color.text_secondary))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(16); marginEnd = dp(8) })
            addView(iconView(ctx, arrow, ctx.getColor(R.color.text_secondary)), LinearLayout.LayoutParams(dp(20), dp(20)))
            setOnClickListener { open(it) }
        }, margins())
    }

    /** A row that only says something: [name], and what about it at the end. */
    fun fact(name: String, value: String, @ColorRes color: Int) {
        line(16)
        card.addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(text(name, 16f, R.color.text_primary), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
            addView(text(value, 14f, color))
            isFocusable = true   // read out as one: "368G, Works"
            contentDescription = "$name, $value"
        }, margins())
    }

    /** A row with only a sentence. */
    fun note(message: String) {
        line(16)
        card.addView(text(message, 14f, R.color.text_secondary).apply { maxLines = 4; setPadding(dp(16), dp(14), dp(16), dp(14)) }, margins())
    }

    /** Anything else, as a row. */
    fun add(row: View, lineStart: Int = 16) {
        line(lineStart)
        card.addView(row, margins())
    }

    private fun heading(s: String) = text(s, 14f, R.color.text_secondary).apply { typeface = semibold() }

    private fun line(start: Int) {
        if (card.childCount > 0) card.addView(
            View(ctx).apply { setBackgroundColor(ctx.getColor(R.color.outline)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(start) },
        )
    }

    private fun text(s: CharSequence, size: Float, color: Int) = TextView(ctx).apply {
        text = s
        textSize = size
        setTextColor(ctx.getColor(color))
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun semibold(): Typeface? = ResourcesCompat.getFont(ctx, R.font.aun_sans_semibold)
    private fun margins(top: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }
}
