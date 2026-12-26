// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton

/** Every saved ride by month, newest first, each month with its totals. The Ride tab shows only the last few. */
class RidesActivity : AppCompatActivity() {
    /** A month's heading, or a ride. */
    private class Line(val month: String, val totals: String, val ride: Trip?)

    private var lines: List<Line> = emptyList()
    private var loadGen = 0

    private val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = lines.size
        override fun getItemViewType(position: Int) = if (lines[position].ride == null) 0 else 1
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = object : RecyclerView.ViewHolder(
            if (viewType == 1) RideRow.create(parent) else layoutInflater.inflate(R.layout.row_month, parent, false),
        ) {}
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val line = lines[position]
            if (line.ride != null) return RideRow.bind(holder.itemView, line.ride)
            holder.itemView.findViewById<TextView>(R.id.month_name).text = line.month
            holder.itemView.findViewById<TextView>(R.id.month_totals).text = line.totals
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setScreen(R.layout.activity_rides, getString(R.string.ride_mine), R.id.rides_map)
        findViewById<RecyclerView>(R.id.rides_all).let {
            it.layoutManager = LinearLayoutManager(this)
            it.adapter = adapter
        }
        findViewById<MaterialButton>(R.id.rides_map).run {
            visibility = if (Places.hasKey(context)) View.VISIBLE else View.GONE
            iconOnly(R.drawable.ic_map, getString(R.string.all_rides_title))
            setOnClickListener { TripMapActivity.startAll(context) }
        }
    }

    /** Read again on every return: one may have been deleted on its own screen. The list keeps its place. */
    override fun onResume() {
        super.onResume()
        val gen = ++loadGen
        Thread({
            val all = try { TripStore.summaries(applicationContext).sortedByDescending { it.start } } catch (_: Exception) { emptyList() }
            val new = all.groupBy { it.monthText() }.flatMap { (month, rides) -> listOf(Line(month, RideRow.numbers(rides), null)) + rides.map { Line(month, "", it) } }
            runOnUiThread {
                if (isDestroyed || gen != loadGen) return@runOnUiThread
                lines = new
                adapter.notifyDataSetChanged()
                findViewById<View>(R.id.rides_none).visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
            }
        }, "rides").start()
    }

    companion object {
        fun start(ctx: Context) = ctx.startActivity(Intent(ctx, RidesActivity::class.java))
    }
}
