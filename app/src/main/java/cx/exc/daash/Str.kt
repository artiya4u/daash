// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import androidx.annotation.StringRes

/** Set by [OpenCfMotoApp]; null in unit tests. */
@Volatile internal var stringsFrom: Context? = null

/** A text in the rider's language, for code that has no Context at hand. */
internal fun str(@StringRes id: Int, vararg args: Any): String = stringsFrom?.getString(id, *args).orEmpty()
