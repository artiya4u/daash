// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package daash.exc.cx

import android.content.Context

/** Records the ride while Android Auto is on the dash, if saving rides is on in Settings. */
object TripAutoLog {

    /** Start or stop recording to match the connection. Safe to call often. */
    fun sync(context: Context) {
        val app = context.applicationContext
        if (!AppSettings.logTrips(app)) {
            val rec = TripLogger.current
            if (rec != null && rec.recording) rec.stopAndSave()
            return
        }
        val shouldRecord = ConnectionState.phase == Phase.STREAMING
        val rec = TripLogger.get(app)
        if (shouldRecord) {
            if (!rec.recording && rec.start()) LogBus.log("[trip] auto-logging this ride")
        } else if (rec.recording) {
            rec.stopAndSave()
        }
    }
}
