// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.widget.RemoteViews

/**
 * 1×1 home-screen widget (idea from Luis Gil): one tap starts Connect with the saved bike. The tile is
 * a status ring — grey = ready, accent = connecting, green ✓ = connected.
 * It is drawn as one bitmap (RemoteViews can't animate or draw arcs), redrawn when the phase class
 * changes. The 3 s cancel lock lives on the app's own Connect/Stop button, not here.
 */
class ConnectWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val app = ctx.applicationContext
        Thread({ render(app, mgr, ids, stateOf(ConnectionState.phase)) }, "connect-widget").start()
    }

    private enum class St { READY, CONNECTING, CONNECTED }

    companion object {
        @Volatile private var app: Context? = null
        @Volatile private var lastState: St? = null

        /** Remember the app context and redraw once, so a tile left on "connected" by a dead process refreshes. */
        fun init(ctx: Context) { app = ctx.applicationContext; lastState = null; onPhase(ConnectionState.phase) }

        private fun stateOf(p: Phase) = when {
            p == Phase.STREAMING || p == Phase.MIRRORING -> St.CONNECTED
            p.busy -> St.CONNECTING
            else -> St.READY
        }

        /** Called from [ConnectionState.set]; cheap when the visible state hasn't changed. */
        fun onPhase(p: Phase) {
            val ctx = app ?: return
            val st = stateOf(p)
            if (st == lastState) return
            lastState = st
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, ConnectWidget::class.java))
            if (ids.isEmpty()) return
            Thread({ render(ctx, mgr, ids, st) }, "connect-widget").start()
        }

        private fun render(ctx: Context, mgr: AppWidgetManager, ids: IntArray, st: St) {
            try {
                val bmp = draw(ctx, st)
                val launch = Intent(ctx, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_WIDGET_CONNECT, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                val pi = PendingIntent.getActivity(
                    ctx, 4311, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                for (id in ids) {
                    val v = RemoteViews(ctx.packageName, R.layout.widget_connect)
                    v.setImageViewBitmap(R.id.wc_img, bmp)
                    v.setOnClickPendingIntent(R.id.wc_root, pi)
                    mgr.updateAppWidget(id, v)
                }
            } catch (e: Exception) {
                LogBus.log("[widget] connect widget draw failed: $e")
            }
        }

        private const val SIZE = 320

        private fun draw(ctx: Context, st: St): Bitmap {
            val s = SIZE.toFloat()
            val accent = ctx.getColor(R.color.accent)
            val green = ctx.getColor(R.color.status_live)
            val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val r = s * 0.24f
            val rect = RectF(0f, 0f, s, s)
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

            // Card, with a green tint once connected, and its edge.
            p.color = if (st == St.CONNECTED) ctx.getColor(R.color.live_soft) else ctx.getColor(R.color.surface)
            c.drawRoundRect(rect, r, r, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = s * 0.018f
            p.color = accent
            val inset = p.strokeWidth / 2
            c.drawRoundRect(RectF(inset, inset, s - inset, s - inset), r, r, p)

            val cx = s / 2; val cy = s / 2
            val ringR = s * 0.315f
            p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = s * 0.046f
            val ringBox = RectF(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
            when (st) {
                St.READY -> {
                    p.color = ctx.getColor(R.color.control_outline)
                    c.drawCircle(cx, cy, ringR, p)
                    power(c, p, cx, cy, s, ctx.getColor(R.color.text_primary))
                }
                St.CONNECTING -> {
                    p.color = ctx.getColor(R.color.outline)
                    c.drawCircle(cx, cy, ringR, p)
                    p.color = accent
                    c.drawArc(ringBox, -90f, 260f, false, p)
                    power(c, p, cx, cy, s, accent)
                }
                St.CONNECTED -> {
                    p.color = green
                    c.drawCircle(cx, cy, ringR, p)
                    p.strokeWidth = s * 0.06f
                    p.strokeJoin = Paint.Join.ROUND
                    val path = android.graphics.Path().apply {
                        moveTo(s * 0.333f, s * 0.512f); lineTo(s * 0.452f, s * 0.631f); lineTo(s * 0.667f, s * 0.393f)
                    }
                    c.drawPath(path, p)
                }
            }
            return out
        }

        /** The ⏻ glyph: an open ring with a stroke through the gap. */
        private fun power(c: Canvas, p: Paint, cx: Float, cy: Float, s: Float, color: Int) {
            p.color = color
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = s * 0.04f
            val gr = s * 0.15f
            c.drawArc(RectF(cx - gr, cy - gr * 0.9f, cx + gr, cy + gr * 1.1f), -60f, 300f, false, p)
            c.drawLine(cx, cy - gr * 1.25f, cx, cy - gr * 0.1f, p)
        }
    }
}
