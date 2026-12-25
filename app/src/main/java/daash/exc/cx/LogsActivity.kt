// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package daash.exc.cx

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** The app's log, live: what to look at (or share) when something doesn't connect. */
class LogsActivity : AppCompatActivity() {
    private lateinit var log: TextView
    private lateinit var scroll: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setScreen(R.layout.activity_logs, getString(R.string.main_logs), R.id.btn_share_log, R.id.btn_clear)
        log = findViewById(R.id.log_view)
        scroll = findViewById(R.id.log_scroll)
        findViewById<View>(R.id.btn_share_log).setOnClickListener { LogShare.share(this) }
        findViewById<View>(R.id.btn_clear).setOnClickListener {
            LogBus.clear()
            CrashGuard.clearSession(this)
            log.text = ""
            LogBus.logSessionBanner()
        }
    }

    override fun onStart() {
        super.onStart()
        log.text = LogBus.snapshot()
        toEnd()
        LogBus.listener = { line -> runOnUiThread { log.append("$line\n"); toEnd() } }
    }

    override fun onStop() {
        LogBus.listener = null
        super.onStop()
    }

    private fun toEnd() = scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }

    companion object {
        fun start(activity: Activity) = activity.startActivity(Intent(activity, LogsActivity::class.java))
    }
}
