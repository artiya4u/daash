// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.appcompat.content.res.AppCompatResources
import com.google.android.material.button.MaterialButton

// Every picture next to a text in the app is a Feather icon (res/drawable/ic_*, scripts/feather_icons.py), in the
// colour of that text: never an emoji, which each phone draws its own way.

private fun TextView.iconDrawable(@DrawableRes res: Int, sizePx: Int): Drawable? =
    AppCompatResources.getDrawable(context, res)?.mutate()?.apply {
        setTintList(textColors)
        setBounds(0, 0, sizePx, sizePx)
    }

/** Icon before (or, with [end], after) the text, sized to it; 0 = none. Call it again if the text colour changes. */
internal fun TextView.icon(@DrawableRes res: Int, end: Boolean = false) {
    val size = (textSize * 1.25f).toInt()
    val gap = (8 * resources.displayMetrics.density).toInt()
    if (this is MaterialButton) {
        iconSize = size
        iconPadding = gap
        iconTint = textColors
        iconGravity = if (end) MaterialButton.ICON_GRAVITY_TEXT_END else MaterialButton.ICON_GRAVITY_TEXT_START
        if (res == 0) icon = null else setIconResource(res)
        return
    }
    val d = if (res == 0) null else iconDrawable(res, size)
    compoundDrawablePadding = if (d == null) 0 else gap
    setCompoundDrawablesRelative(if (end) null else d, null, if (end) d else null, null)
}

/** A button that is only an icon; [label] is what the screen reader says. */
internal fun MaterialButton.iconOnly(@DrawableRes res: Int, label: CharSequence = text) {
    val said = label.toString()
    text = ""
    contentDescription = said
    setPadding(0, paddingTop, 0, paddingBottom)
    iconSize = (22 * resources.displayMetrics.density).toInt()
    iconPadding = 0
    iconTint = textColors
    iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
    setIconResource(res)
}

/** An [ImageView] with a tinted icon; [circle] draws a plain disc of that colour behind it. */
internal fun iconView(ctx: Context, @DrawableRes res: Int, color: Int, circle: Int? = null) = ImageView(ctx).apply {
    setImageResource(res)
    imageTintList = ColorStateList.valueOf(color)
    scaleType = ImageView.ScaleType.FIT_CENTER
    background = circle?.let { GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(it) } } ?: ColorDrawable(0)
}

/** The logo: DAASH, with the AA (Android Auto) in the accent colour. */
internal fun TextView.showBrand(accent: Int = context.getColor(R.color.accent)) {
    val name = context.getString(R.string.app_name)
    val at = name.indexOf("AA")
    text = SpannableString(name).apply {
        setSpan(ForegroundColorSpan(accent), at, at + 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** Behind a row that can be tapped: Material's ripple. */
internal fun Context.pressed(): Int = android.util.TypedValue().also { theme.resolveAttribute(androidx.appcompat.R.attr.selectableItemBackground, it, true) }.resourceId
