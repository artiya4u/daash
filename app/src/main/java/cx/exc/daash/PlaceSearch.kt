// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread

/** The list under the Ride tab's search box: Google's suggestions while typing, or the petrol stations around. */
internal class PlaceSearch(
    private val into: LinearLayout,
    /** The list has appeared or gone. */
    private val onShown: (Boolean) -> Unit,
    private val go: (Places.Place) -> Unit,
) {
    private val ctx: Context = into.context
    private val ui = Handler(Looper.getMainLooper())
    private val list = SettingsList(into)
    /** Only the last thing asked for may show its answer. */
    private var asked = 0
    /** Why the last one failed: today's limit. */
    private var usedUp = false
    var showsPetrol = false; private set

    /** Asks once the typing stops for a moment, so a word is one request and not one per letter. */
    fun typed(text: String) {
        val q = text.trim()
        if (q.isEmpty() && showsPetrol) return   // emptying the box is not a reason to take the stations away
        val id = next()
        if (q.length < Places.MIN_LETTERS || !Places.available(ctx)) return clear()
        // Any recent position will do to prefer what is around.
        val near = RideExtras.lastLocation(ctx, 24 * 60 * 60_000L)
        Places.known(q, near)?.let { return suggestions(it) }   // asked a moment ago, such as after deleting a letter
        ui.postDelayed({
            // Said only if it takes a while, and not over the last suggestions.
            ui.postDelayed({ if (id == asked && into.visibility != View.VISIBLE) say("", R.string.search_looking) }, SLOW_MS)
            ask(id, { Places.suggest(ctx, q, near) }) { found ->
                ui.removeCallbacksAndMessages(null)
                when {
                    found == null -> say("", if (usedUp) R.string.search_used_up else R.string.search_failed)
                    else -> suggestions(found)
                }
            }
        }, PAUSE_MS)
    }

    private fun suggestions(found: List<Places.Place>) =
        if (found.isEmpty()) say("", R.string.search_none) else show("", found, R.drawable.ic_map_pin)

    fun petrol() {
        val id = next()
        showsPetrol = true
        val title = ctx.getString(R.string.petrol_title)
        say(title, R.string.petrol_looking)
        Places.locate(ctx) { here ->
            if (id != asked) return@locate
            if (here == null) return@locate say(title, R.string.petrol_no_position)
            ask(id, { Places.petrol(ctx, here) }) { found ->
                when {
                    found == null -> say(title, if (usedUp) R.string.search_used_up else R.string.petrol_failed)
                    found.isEmpty() -> say(title, R.string.petrol_none)
                    else -> show(title, found, R.drawable.ic_droplet)
                }
            }
        }
    }

    fun clear() {
        next()
        list.clear()
        into.visibility = View.GONE
        onShown(false)
    }

    val shown get() = into.visibility == View.VISIBLE

    /** The petrol stations have a cross of their own; suggestions go with the one in the search box. */
    private fun closing(title: String): (() -> Unit)? = if (title.isEmpty()) null else ::clear

    private fun next(): Int {
        ui.removeCallbacksAndMessages(null)
        showsPetrol = false
        return ++asked
    }

    /** [done] gets null if it failed. */
    private fun ask(id: Int, find: () -> List<Places.Place>, done: (List<Places.Place>?) -> Unit) {
        thread(name = "places") {
            var used = false
            val found = try { find() } catch (e: Exception) { LogBus.log("[places] ${e.message}"); used = Places.usedUp(e); null }
            ui.post { if (id == asked) { usedUp = used; done(found) } }
        }
    }

    private fun show(title: String, found: List<Places.Place>, icon: Int) {
        list.clear()
        list.group(title, close = closing(title)) {
            for (p in found) row(icon, p.name, listOfNotNull(p.meters?.let { Parking.distanceText(it) }, p.detail.ifBlank { null }).joinToString(" · ")) { clear(); go(p) }
        }
        // Google's terms: its name with its results, in white, never translated.
        into.addView(TextView(ctx).apply {
            text = "Google Maps"
            textSize = 12f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            setTextColor(ctx.getColor(R.color.text_primary))
            val dp = resources.displayMetrics.density
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), 0, 0)
        })
        into.visibility = View.VISIBLE
        onShown(true)
    }

    private fun say(title: String, message: Int) {
        list.clear()
        list.group(title, close = closing(title)) { note(ctx.getString(message)) }
        into.visibility = View.VISIBLE
        onShown(true)
    }

    private companion object {
        const val PAUSE_MS = 400L
        const val SLOW_MS = 700L
    }
}
