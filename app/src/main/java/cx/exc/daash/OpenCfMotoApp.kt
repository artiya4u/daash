// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package cx.exc.daash

import android.app.Application

/** Process entry — installs crash capture before any Activity runs. */
class OpenCfMotoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        stringsFrom = this
        Language.forgetGone(this)
        Language.applyOld(this)
        try {
            LogBus.includeSecrets = AppSettings.includeSecretsInLogs(this)
        } catch (_: Exception) {
        }
        CrashGuard.install(this)
        SearchKeyGuard.install(this)
        CrashGuard.hydrateLogBus(this)
        try {
            androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES)
            AppSettings.applyToHolder(this)
            NextTurn.load(this)
            // The rain alert's notification channel, from versions that had it.
            getSystemService(android.app.NotificationManager::class.java)?.deleteNotificationChannel("ride_alerts")
            // Map pictures kept by versions with OpenStreetMap (up to 512 MB).
            java.io.File(filesDir, "osmdroid").let { if (it.exists()) Thread { it.deleteRecursively() }.start() }
            RideStop.install()
        } catch (_: Exception) {
        }
        // After hydrate so Share Logs still show prior crash, then stamp this process build.
        LogBus.logSessionBanner()
        try { LastExit.check(this) } catch (_: Exception) {}
        try { TripRecorder.recoverAtStart(this) } catch (_: Exception) {}
        AppHttp.init(this)
        ConnectSound.init(this)
        ConnectWidget.init(this)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        Language.applyOld(this)
    }
}
