// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package daash.exc.cx

import android.content.Context
import org.osmdroid.config.Configuration
import java.io.File

/** OpenStreetMap tiles for the saved-rides map: downloaded as you look around, and kept for 90 days. */
object MapTiles {

    fun configure(context: Context) {
        val app = context.applicationContext
        val base = File(app.filesDir, "osmdroid")
        val cache = File(base, "tiles")
        base.mkdirs()
        cache.mkdirs()
        val cfg = Configuration.getInstance()
        // OSM tile policy requires an identifying User-Agent (the osmdroid default is blocked).
        cfg.userAgentValue = AppHttp.USER_AGENT
        cfg.osmdroidBasePath = base
        cfg.osmdroidTileCache = cache
        cfg.expirationOverrideDuration = 90L * 24 * 60 * 60 * 1000
        cfg.tileDownloadThreads = 2
        // Interactive tile cache ceiling before osmdroid trims oldest tiles.
        cfg.tileFileSystemCacheMaxBytes = 512L * 1024 * 1024
    }
}
