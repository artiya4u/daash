// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.doOnLayout
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors

/** Choose what the dashboard looks like. Each design is drawn here by the same code that draws it on the dash. */
class DesignActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private val cards = LinkedHashMap<String, View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setScreen(R.layout.activity_design, getString(R.string.design_title))
        val list = findViewById<LinearLayout>(R.id.design_list)
        // Empty, in the shape of the pictures, so nothing moves when they come in.
        val blank = Bitmap.createBitmap(W / 80, H / 80, Bitmap.Config.ARGB_8888)
        for (id in DashDesign.ids(this)) {
            val card = LayoutInflater.from(this).inflate(R.layout.row_design, list, false)
            DashDesign.purpose(id).let { if (it != 0) card.findViewById<TextView>(R.id.design_for).setText(it) }
            card.findViewById<ImageView>(R.id.design_picture).setImageBitmap(blank)
            card.setOnClickListener {
                Dashboard.changeDesign(this, id)
                if (id == DashDesign.ROUTE) askForTurns()
                showChosen()
                // Without a picture yet it is a stand-in: go on and choose one.
                if (id == DashPhoto.ID && !DashPhoto.exists(this)) PhotoActivity.start(this)
            }
            if (id == DashPhoto.ID) card.findViewById<View>(R.id.design_photo).run {
                visibility = View.VISIBLE
                setOnClickListener { PhotoActivity.start(this@DesignActivity) }
            }
            list.addView(card)
            cards[id] = card
            draw(id)
        }
        showChosen()
    }

    private fun draw(id: String) = cards.getValue(id).findViewById<View>(R.id.design_picture).doOnLayout { draw(id, it.width) }

    private fun draw(id: String, width: Int) {
        val card = cards.getValue(id)
        if (isDestroyed) return
        io.execute {
            val (name, picture) = try { preview(this, id, width) } catch (e: Exception) { LogBus.log("[DASHBOARD] no preview of $id: $e"); return@execute }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                card.findViewById<TextView>(R.id.design_name).text = name
                card.findViewById<ImageView>(R.id.design_picture).setImageBitmap(picture)
            }
        }
    }

    private var photoDrawn = -1
    override fun onResume() {
        super.onResume()
        val now = DashPhoto.version(this)
        val card = cards[DashPhoto.ID] ?: return
        (card.findViewById<View>(R.id.design_photo) as TextView).setText(if (DashPhoto.exists(this)) R.string.photo_change else R.string.photo_pick)
        if (photoDrawn >= 0 && photoDrawn != now) draw(DashPhoto.ID)
        photoDrawn = now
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
            // Keeps its place, or the text would wrap differently on the one just picked.
            card.findViewById<View>(R.id.design_chosen).visibility = if (id == chosen) View.VISIBLE else View.INVISIBLE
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

        /**
         * Name in the rider's language, and the design with invented readings. [width]: of the view it is for, as a stretched
         * picture isn't sharp. Slow: not on the main thread.
         */
        internal fun preview(ctx: Context, id: String, width: Int): Pair<String, Bitmap> {
            val design = DashDesign.load(ctx, id)
            val name = design.pack.displayName(ctx.resources.configuration.locales[0].language)
            return name to Dashboard.Renderer(ctx.applicationContext, design).example(width.coerceAtLeast(W / 4), (width.coerceAtLeast(W / 4) * H + W / 2) / W)
        }
    }
}
