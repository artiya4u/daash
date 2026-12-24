// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package dev.zanderp.opencfmoto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.InputStream
import java.util.zip.ZipInputStream

/** The dash design shipped with the app: the terminal one (source in docs/design/terminal-dash). */
internal object DashDesign {
    const val ASSET = "dashpacks/terminal.rsdash"

    class Loaded(val pack: DashPack.Pack, val bitmaps: Map<String, Bitmap>)

    @Volatile private var loaded: Loaded? = null

    /** Reads it once (about 20 ms); throws if the asset is damaged. */
    @Synchronized
    fun get(ctx: Context): Loaded = loaded ?: run {
        val files = ctx.applicationContext.assets.open(ASSET).use { unzip(it) }
        val pack = DashPack.parse(String(files.getValue(DashPack.MANIFEST), Charsets.UTF_8))
        val pictures = pack.images.associateWith { name ->
            val bytes = files.getValue(name)
            requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) { "$name is not a picture" }
        }
        Loaded(pack, pictures).also { loaded = it }
    }

    fun unzip(input: InputStream): Map<String, ByteArray> {
        val out = HashMap<String, ByteArray>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (!e.isDirectory && DashPack.isAllowedEntry(e.name)) out[e.name] = zip.readBytes()
            }
        }
        return out
    }
}
