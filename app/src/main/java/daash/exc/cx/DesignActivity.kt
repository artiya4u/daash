// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package daash.exc.cx

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import com.google.android.material.button.MaterialButton
import java.util.concurrent.Executors

/** Choose what the dashboard looks like. Each design is drawn here by the same code that draws it on the dash. */
class DesignActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private val cards = LinkedHashMap<String, View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_design)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.design_root)) { v, insets ->
            val b = insets.getInsets(SafeInsets.BARS)
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        findViewById<MaterialButton>(R.id.design_back).apply {
            iconOnly(R.drawable.ic_arrow_left, getString(R.string.controls_back))
            setOnClickListener { finish() }
        }
        val list = findViewById<LinearLayout>(R.id.design_list)
        for (id in DashDesign.ids(this)) {
            val card = LayoutInflater.from(this).inflate(R.layout.row_design, list, false)
            DashDesign.purpose(id).let { if (it != 0) card.findViewById<TextView>(R.id.design_for).setText(it) }
            card.setOnClickListener {
                Dashboard.changeDesign(this, id)
                if (id == DashDesign.ROUTE) askForTurns()
                showChosen()
            }
            list.addView(card)
            cards[id] = card
            io.execute {
                val (name, picture) = try { preview(this, id) } catch (e: Exception) { LogBus.log("[DASHBOARD] no preview of $id: $e"); return@execute }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    card.findViewById<TextView>(R.id.design_name).text = name
                    card.findViewById<ImageView>(R.id.design_picture).setImageBitmap(picture)
                }
            }
        }
        showChosen()
    }

    /** The turns come with Android Auto's connection, only when asked for as it starts. */
    private fun askForTurns() {
        if (NextTurn.enabled) return
        NextTurn.setEnabled(this, true)
        if (AaVideoBridge.pipeline != null) android.widget.Toast.makeText(this, R.string.design_route_reconnect, android.widget.Toast.LENGTH_LONG).show()
    }

    private fun showChosen() {
        val chosen = DashDesign.chosen(this)
        for ((id, card) in cards) {
            card.isSelected = id == chosen
            card.findViewById<View>(R.id.design_chosen).visibility = if (id == chosen) View.VISIBLE else View.GONE
        }
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val W = 960
        private const val H = 400

        fun start(ctx: Context) = ctx.startActivity(Intent(ctx, DesignActivity::class.java))

        /** Name in the rider's language, and the design with invented readings. Slow: not on the main thread. */
        internal fun preview(ctx: Context, id: String): Pair<String, Bitmap> {
            val design = DashDesign.load(ctx, id)
            val name = design.pack.displayName(ctx.resources.configuration.locales[0].language)
            return name to Dashboard.Renderer(ctx.applicationContext, design).example(W, H)
        }
    }
}
