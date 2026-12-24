// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package daash.exc.cx

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import com.google.android.material.button.MaterialButton

/** Copyright, license, credits, and project links. */
class AboutActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_about)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.about_root)) { v, insets ->
            val b = insets.getInsets(SafeInsets.BARS)
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        findViewById<TextView>(R.id.about_brand).showBrand()
        findViewById<TextView>(R.id.about_version).text =
            "Version ${BuildConfig.VERSION_NAME}  ·  build ${BuildConfig.VERSION_CODE}"

        findViewById<MaterialButton>(R.id.btn_about_update).setOnClickListener { checkUpdate() }
        findViewById<MaterialButton>(R.id.btn_about_logs).setOnClickListener { LogsActivity.start(this) }
        findViewById<MaterialButton>(R.id.btn_about_website).setOnClickListener {
            openUrl(URL_WEBSITE)
        }
        findViewById<MaterialButton>(R.id.btn_thanks_github).setOnClickListener { openUrl(URL_UPSTREAM) }
        findViewById<MaterialButton>(R.id.btn_thanks_discord).setOnClickListener { openUrl(URL_DISCORD) }
        findViewById<MaterialButton>(R.id.btn_thanks_kofi).apply {
            setOnClickListener { openUrl(URL_KOFI) }
        }
        findViewById<MaterialButton>(R.id.btn_about_github).setOnClickListener {
            openUrl(URL_GITHUB)
        }
        findViewById<MaterialButton>(R.id.btn_about_discord).setOnClickListener {
            openUrl(URL_ISSUES)
        }
        findViewById<MaterialButton>(R.id.btn_thanks_kofi).icon(R.drawable.ic_heart)
        findViewById<MaterialButton>(R.id.btn_about_license).setOnClickListener {
            openUrl(URL_NOTICE)
        }
        findViewById<MaterialButton>(R.id.btn_about_done).setOnClickListener { finish() }
    }

    private fun checkUpdate() {
        Toast.makeText(this, R.string.main_checking_update, Toast.LENGTH_SHORT).show()
        Thread {
            val release = UpdateChecker.check(this, manual = true)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (release == null) Toast.makeText(this, R.string.main_up_to_date, Toast.LENGTH_SHORT).show()
                else ReleaseNotes.show(this, release)
            }
        }.start()
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "Couldn't open the link", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val URL_WEBSITE = "https://alexandru.rocks"
        // DAASH, and the original OpenCfMoto it comes from.
        private const val URL_GITHUB = "https://github.com/artiya4u/daash"
        private const val URL_ISSUES = "https://github.com/artiya4u/daash/issues"
        private const val URL_UPSTREAM = "https://github.com/zanderp/open-cfmoto"
        private const val URL_DISCORD = "https://discord.gg/KNTjJhmFZ6"
        private const val URL_KOFI = "https://ko-fi.com/alexandrupopa"
        private const val URL_NOTICE =
            "https://github.com/artiya4u/daash/blob/main/NOTICE"

        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, AboutActivity::class.java))
        }
    }
}
