// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.annotation.LayoutRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton

/** Shows [content] under the header every screen shares: back arrow, [title], and the buttons of [content] with [actions] ids. */
internal fun AppCompatActivity.setScreen(content: View, title: CharSequence, vararg actions: Int) {
    enableEdgeToEdge()
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(getColor(R.color.bg))
    }
    layoutInflater.inflate(R.layout.view_header, root, true)
    root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
        val b = insets.getInsets(SafeInsets.BARS or WindowInsetsCompat.Type.ime())   // above the keyboard too
        v.setPadding(b.left, b.top, b.right, b.bottom)
        insets
    }
    setContentView(root)
    root.findViewById<TextView>(R.id.screen_title).text = title
    root.findViewById<MaterialButton>(R.id.screen_back).apply {
        iconOnly(R.drawable.ic_arrow_left, getString(R.string.controls_back))
        setOnClickListener { onBackPressedDispatcher.onBackPressed() }
    }
    val bar = root.findViewById<LinearLayout>(R.id.screen_actions)
    for (id in actions) root.findViewById<View>(id).let { b ->
        val size = b.layoutParams
        (b.parent as ViewGroup).removeView(b)
        bar.addView(b, LinearLayout.LayoutParams(size.width, size.height))
    }
}

internal fun AppCompatActivity.setScreen(@LayoutRes content: Int, title: CharSequence, vararg actions: Int) =
    setScreen(layoutInflater.inflate(content, LinearLayout(this), false), title, *actions)
