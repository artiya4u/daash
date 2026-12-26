// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * The dash designs shipped with the app: every `.rsdash` in assets/dashpacks, each made to answer one question while
 * riding. Drawn in docs/design/dashes (`node docs/design/build.mjs`).
 */
internal object DashDesign {
    const val FOLDER = "dashpacks"
    const val DEFAULT = "terminal"
    const val ROUTE = "route"
    /** The order of the list; any other goes after these. */
    private val ORDER = listOf(DEFAULT, "speed", ROUTE, "tour", "classic", DashPhoto.ID)

    private const val PREFS = "dash_dashboard"
    private const val KEY_DESIGN = "design"

    /** [photo]: the rider's own picture, in place of the design's background. */
    class Loaded(val pack: DashPack.Pack, val bitmaps: Map<String, Bitmap>, val photo: DashPhoto.Photo? = null)

    @Volatile private var loaded: Pair<String, Loaded>? = null

    fun ids(ctx: Context): List<String> =
        ctx.assets.list(FOLDER).orEmpty().filter { it.endsWith(".rsdash") }.map { it.removeSuffix(".rsdash") }
            .sortedWith(compareBy({ id -> ORDER.indexOf(id).let { if (it < 0) ORDER.size else it } }, { it }))

    /** What it is for, in a line. */
    fun purpose(id: String): Int = when (id) {
        DEFAULT -> R.string.design_terminal_for
        "speed" -> R.string.design_speed_for
        ROUTE -> R.string.design_route_for
        "tour" -> R.string.design_tour_for
        "classic" -> R.string.design_classic_for
        DashPhoto.ID -> R.string.design_photo_for
        else -> 0
    }

    /** Each bike keeps its own. */
    fun chosen(ctx: Context): String {
        val app = ctx.applicationContext
        val id = BikeScope.getString(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE), app, KEY_DESIGN, DEFAULT) ?: DEFAULT
        return if (id in ids(app)) id else DEFAULT
    }

    fun choose(ctx: Context, id: String) {
        val app = ctx.applicationContext
        BikeScope.putString(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE), app, KEY_DESIGN, id)
    }

    /** The chosen design, read once; throws if it is damaged. */
    @Synchronized
    fun get(ctx: Context): Loaded {
        val id = chosen(ctx)
        loaded?.takeIf { it.first == id }?.let { return it.second }
        return load(ctx, id).also { loaded = id to it }
    }

    /** The rider's picture changed. */
    @Synchronized
    fun forget() { loaded = null }

    fun load(ctx: Context, id: String): Loaded {
        val files = ctx.applicationContext.assets.open("$FOLDER/$id.rsdash").use { unzip(it) }
        val pack = DashPack.parse(String(files.getValue(DashPack.MANIFEST), Charsets.UTF_8))
        val pictures = pack.images.associateWith { name ->
            val bytes = files.getValue(name)
            requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) { "$name is not a picture" }
        }
        return Loaded(pack, pictures).let { if (id == DashPhoto.ID) over(it, DashPhoto.load(ctx)) else it }
    }

    /** The design over [photo]; as it is without one. */
    fun over(design: Loaded, photo: DashPhoto.Photo?): Loaded {
        if (photo == null) return design
        val grounds = listOf(true, false).mapNotNull { with(DashPack) { design.pack.backdrop(it) }?.src }
        val nothing = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        return Loaded(design.pack, design.bitmaps + grounds.associateWith { nothing }, photo)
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
