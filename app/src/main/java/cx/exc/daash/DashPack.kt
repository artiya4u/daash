// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

/**
 * Dashboards as data ("dash packs", `.rsdash`): a zip with `dash.json` and its pictures. From RideScreen AA 3.1;
 * here only the bundled designs are used ([DashDesign]), there is no import. **Data only, never code**: the app draws a pack with [DashPackRenderer], so a pack
 * can't do anything a dashboard can't.
 *
 * Pure (org.json only, no Android types) so it runs in unit tests. Everything coming from a file is checked here:
 * unknown layer types, fonts, bindings or picture names make the whole pack invalid with a short reason, so a
 * half-drawn dashboard never reaches the bike.
 */
object DashPack {
    const val FORMAT = 1
    const val MANIFEST = "dash.json"
    /** The design space every pack is drawn in . */
    const val W = 800f
    const val H = 416f

    const val MAX_JSON_BYTES = 512 * 1024
    const val MAX_LAYERS = 200
    const val MAX_LAMPS = 64
    const val MAX_TEXT = 40
    /** Smallest side of a "screen" layer, in design units: below this Android Auto can't be read or touched. */
    const val MIN_SCREEN = 60

    private val ID = Regex("^[a-z0-9][a-z0-9-]{0,39}$")
    private val IMAGE_NAME = Regex("^[a-z0-9_-]{1,48}(/[a-z0-9_-]{1,48})?\\.(png|webp|jpg|jpeg)$")
    private val MONTH_DAY = Regex("^(\\d{2})-(\\d{2})$")

    /** What a layer can show. Phone readings are null without a fix or a trip, like on the built-in designs. */
    val BINDS = setOf(
        "speed", "rpm", "coolant", "throttle", "volt", "load", "intake", "baro", "absolute_load", "relative_throttle",
        "clock", "trip_km", "avg_kmh", "max_kmh", "phone_battery", "altitude", "heading", "next_turn_m",
        "odo", "trip_bike", "fuel", "econ", "econ_kml", "tpms_front", "tpms_rear", "tpms_front_t", "tpms_rear_t", "engine_on",
    )
    /** Readings of a group ride, new in format 2: missing without an active group. */
    val GROUP_BINDS = setOf("group_count", "group_last_km", "group_first_km", "group_stop_km")
    /** What the phone works out about the ride, new in format 3. */
    val RIDE_BINDS = setOf("ride_min", "stopped_min", "volt_low", "volt_high", "phone_temp", "gps_m", "sunset",
        "turn", "turn_near", "turn_near_m", "turn_m", "turn_km", "turn_exit", "day_km", "daylight",
        // Worked out from the others, so a design can change with what matters: there only while it is so.
        "turn_near_exit", "turn_soon", "speed_nav", "clock_nav", "clock_revs", "road", "volt_red", "volt_yellow", "volt_green",
        "speed_high", "speed_top", "rpm_high", "rpm_top", "coolant_high", "coolant_top",
        "tpms_front_low", "tpms_rear_low", "phone_low", "bike_low", "alert", "break_due", "daylight_low",
        // The gear, on a bike that has them and tells; the second only with a route.
        "gear", "gear_nav")
    /** Minutes, shown as HH:mm. */
    private val TIMES = setOf("clock", "clock_nav", "clock_revs", "ride_min", "break_due", "stopped_min", "sunset", "daylight", "daylight_low")
    /** 0 is neutral, shown as N. */
    private val GEARS = setOf("gear", "gear_nav")
    /** The newest format this app reads. Format 2 adds [GROUP_BINDS] and the "group_list" layer, format 3 [RIDE_BINDS]. */
    const val FORMAT_MAX = 3
    /** Fonts a pack may use: the ones this app ships (a pack can't bring its own). */
    val FONTS = setOf(
        "archivo-black", "archivo-extrabold", "archivo-semibold", "archivo-medium", "archivo-regular", "share-tech-mono",
        "barlow-bold",
    )

    class Invalid(message: String) : Exception(message)

    enum class Align { LEFT, CENTER, RIGHT }
    enum class Dir { RIGHT, UP }

    data class Glow(val color: Int, val radius: Float)
    data class Stroke(val color: Int, val width: Float)
    data class Dot(val color: Int, val radius: Float, val glow: Glow?)

    /** Month and day, both ends included; `from` after `until` wraps over New Year (Christmas: 12-01 to 01-06). */
    data class Window(val fromMonth: Int, val fromDay: Int, val untilMonth: Int, val untilDay: Int) {
        fun contains(month: Int, day: Int): Boolean {
            val d = month * 100 + day
            val a = fromMonth * 100 + fromDay
            val b = untilMonth * 100 + untilDay
            return if (a <= b) d in a..b else d >= a || d <= b
        }
        fun label(): String = String.format(Locale.US, "%02d-%02d…%02d-%02d", fromMonth, fromDay, untilMonth, untilDay)
    }

    /**
     * Gauges marked with a scale use the bike's full scale ([BikeScale]: 140–260 km/h, 9,000–14,000 rpm)
     * instead of their own [max].
     */
    enum class Scale(val id: String) { SPEED("speed"), RPM("rpm") }

    /** The reading a layer shows, if any. */
    fun bindOf(l: Layer): String? = when (l) {
        is Layer.Text -> l.bind
        is Layer.Arc -> l.bind
        is Layer.Bar -> l.bind
        is Layer.Needle -> l.bind
        is Layer.Lamps -> l.bind
        is Layer.Ticks -> l.bind
        else -> null
    }

    /** The top of a gauge: the bike's scale when it follows one, else its own. */
    fun maxOf(own: Double, scale: Scale?, speedMax: Int, rpmMax: Int): Double = when (scale) {
        Scale.SPEED -> speedMax.toDouble()
        Scale.RPM -> rpmMax.toDouble()
        null -> own
    }

    /** Label step for a dial up to [top] (already divided): the smallest round step that gives at most 7 labels. */
    fun labelStep(top: Double): Double =
        listOf(1.0, 2.0, 5.0, 10.0, 20.0, 40.0, 50.0, 100.0, 200.0, 500.0, 1000.0).firstOrNull { top / it <= 7.0 } ?: (top / 7.0)

    /** The step a dial draws: the design's own, unless it asks for so many marks that drawing them would stop the dash. */
    fun tickStep(top: Double, every: Double): Double = if (every > 0 && top / every <= MAX_TICKS) every else labelStep(top)
    const val MAX_TICKS = 60

    /** A text or bar drawn turned by [deg] round ([x], [y]) (a tilted label). */
    data class Turn(val deg: Float, val x: Float, val y: Float)

    sealed class Layer {
        /** Drawn in the cached static pass when false; every frame when true. */
        abstract val live: Boolean
        open val turn: Turn? get() = null
        open val scale: Scale? get() = null

        data class Image(val src: String, val x: Float, val y: Float, val w: Float, val h: Float, val alpha: Float) : Layer() {
            override val live get() = false
        }

        /** Fixed text, or a reading ([bind]) formatted with [decimals] after dividing by [div]. [y] is the baseline. */
        data class Text(
            val x: Float, val y: Float, val literal: String?, val bind: String?, val decimals: Int, val div: Double,
            val unit: String, val missing: String, val size: Float, val font: String, val color: Int?,
            val gradient: IntArray?, val align: Align, val skew: Float, val spacing: Float,
            val stroke: Stroke?, val glow: Glow?, val alpha: Float,
            /** Where each [gradient] colour sits, 0 (cap height) to 1 (baseline); null = evenly spread. */
            val stops: FloatArray? = null,
            /** The unit in a smaller size right after the value; null = same size. */
            val unitSize: Float? = null,
            override val turn: Turn? = null,
            /** Wider than this (value and unit together), the text is drawn smaller to fit; null = no limit. */
            val maxWidth: Float? = null,
        ) : Layer() {
            override val live get() = bind != null
        }

        /** Arc gauge. Angles as on Android: 0° = east, clockwise. [track] is static; the lit part is live. */
        data class Arc(
            val cx: Float, val cy: Float, val r: Float, val width: Float, val start: Float, val sweep: Float,
            val bind: String, val min: Double, val max: Double, val colors: IntArray, val track: Int?,
            val round: Boolean, val glow: Glow?, val core: Stroke?, val dot: Dot?, override val scale: Scale? = null,
        ) : Layer() {
            override val live get() = true
        }

        /** Bar filled by a reading: a colour, or a picture revealed from the left ([Dir.RIGHT]) or the bottom ([Dir.UP]). */
        data class Bar(
            val x: Float, val y: Float, val w: Float, val h: Float, val bind: String, val min: Double, val max: Double,
            val dir: Dir, val src: String?, val color: Int?, val track: Int?, val radius: Float, val steps: Int,
            val glow: Glow?, override val turn: Turn? = null, override val scale: Scale? = null,
        ) : Layer() {
            override val live get() = true
        }

        /** Pointer turning round ([cx], [cy]): a picture whose pivot is ([pivotX], [pivotY]) in pack units, or a drawn line. */
        data class Needle(
            val cx: Float, val cy: Float, val bind: String, val min: Double, val max: Double,
            val start: Float, val sweep: Float, val src: String?, val w: Float, val h: Float,
            val pivotX: Float, val pivotY: Float, val length: Float, val tail: Float, val width: Float,
            val color: Int, val glow: Glow?, override val scale: Scale? = null,
        ) : Layer() {
            override val live get() = true
        }

        /** A row of lamps (shift lights, bulbs): [Lamp.off] in the static pass, the first N [Lamp.on] live. */
        data class Lamps(
            val bind: String, val min: Double, val max: Double, val items: List<Lamp>, override val scale: Scale? = null,
        ) : Layer() {
            override val live get() = true
        }

        /**
         * The numbers (and marks) of a dial, following the bike's scale: along an arc from [start] over [sweep], a label
         * every [every] (0 = chosen so there are at most 7), with major [tick] marks at the labels and [minor] ones
         * [minorPer] times between them. Static (redrawn when the scale changes), or there only while [bind] has a value.
         */
        data class Ticks(
            override val scale: Scale, val cx: Float, val cy: Float, val r: Float, val start: Float, val sweep: Float,
            val every: Double, val div: Double, val size: Float, val font: String, val color: Int, val glow: Glow?,
            val tick: Mark?, val minor: Mark?, val minorPer: Int, val bind: String? = null,
        ) : Layer() {
            override val live get() = bind != null
        }

        /**
         * Where the projected screen goes (Android Auto on Android): a rectangle of the design the app fills with the live
         * picture, on top of everything else of the pack that falls inside it. At most one per variant. [cover] fills
         * the whole rectangle (the picture is cut where it does not fit); otherwise the picture is fitted like in the
         * built-in window design. [color] is what shows while there is no picture, and in the bars of a fitted one.
         */
        data class Screen(val x: Float, val y: Float, val w: Float, val h: Float, val cover: Boolean, val color: Int) : Layer() {
            override val live get() = false
        }

        /**
         * Format 2 · the riders of the group (never me), a row each: colour and initials, nickname, state, ahead or
         * behind, distance. [row] / [rowEmpty] are pictures behind a taken / a free row; [empty] fills the whole
         * rectangle while there is no group. At most one per variant; drawn in the live pass.
         */
        data class GroupList(
            val x: Float, val y: Float, val w: Float, val h: Float, val rows: Int, val gap: Float,
            val font: String, val numFont: String, val color: Int, val numColor: Int, val aheadColor: Int,
            val behindColor: Int, val dim: Int, val row: String?, val rowEmpty: String?, val empty: String?,
        ) : Layer() {
            override val live get() = true
        }

        /** A radial mark from [r1] to [r2]. */
        data class Mark(val r1: Float, val r2: Float, val width: Float, val color: Int)

        data class Lamp(val x: Float, val y: Float, val w: Float, val h: Float, val rot: Float, val on: String, val off: String?)
    }

    /** The first layer when it is a picture covering the whole design space: it also fills a wider dash's sides. */
    fun Pack.backdrop(day: Boolean): Layer.Image? =
        (layers(day).firstOrNull() as? Layer.Image)?.takeIf { it.x <= 0f && it.y <= 0f && it.x + it.w >= W && it.y + it.h >= H }

    data class Pack(
        val id: String, val name: String, val names: Map<String, String>, val author: String, val version: Int,
        val window: Window?, val night: List<Layer>, val day: List<Layer>?, val images: Set<String>,
        /** How far down the readings go: what is under it is only decoration, and can be left out to make the rest bigger. */
        val content: Float = H,
        val format: Int = FORMAT,
    ) {
        fun layers(day: Boolean): List<Layer> = if (day) this.day ?: night else night
        /** The projected-screen rectangle of this variant, if the design has one. */
        fun screen(day: Boolean): Layer.Screen? = layers(day).firstNotNullOfOrNull { it as? Layer.Screen }
        fun displayName(lang: String): String = names[lang] ?: name
    }

    // ── reading values ──────────────────────────────────────────────────────────────────────

    /** Where the value sits between [min] and [max], 0..1; null when there is no reading. */
    fun fraction(v: Double?, min: Double, max: Double): Float? {
        if (v == null || v.isNaN() || max == min) return null
        return ((v - min) / (max - min)).toFloat().coerceIn(0f, 1f)
    }

    /** How many of [n] lamps are lit (a lamp lights once the value reaches its share). */
    fun litCount(fraction: Float?, n: Int): Int = if (fraction == null) 0 else (fraction * n + 1e-4f).toInt().coerceIn(0, n)

    /** Fill of a bar in [steps] whole steps (0 = smooth). */
    fun stepped(fraction: Float, steps: Int): Float = if (steps <= 0) fraction else (fraction * steps).toInt() / steps.toFloat()

    /** Text of a reading. The [TIMES] are in minutes and show as HH:mm; of the [GEARS], 0 is N. */
    fun format(bind: String, v: Double?, decimals: Int, div: Double, missing: String): String {
        if (v == null || v.isNaN()) return missing
        if (bind in TIMES) {
            val m = v.toInt().coerceIn(0, 24 * 60 - 1)
            return String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
        }
        if (bind in GEARS && v == 0.0) return "N"
        return String.format(Locale.US, "%.${decimals.coerceIn(0, 3)}f", v / div)
    }

    // ── parsing ─────────────────────────────────────────────────────────────────────────────

    /** The format of the design being read (parse is synchronized): what is new in 2 is refused in 1. */
    private var parsingFormat = FORMAT

    @Synchronized
    fun parse(json: String): Pack {
        if (json.length > MAX_JSON_BYTES) throw Invalid("dash.json is too big")
        val o = try { JSONObject(json) } catch (e: Exception) { throw Invalid("dash.json is not valid JSON") }
        val format = o.optInt("format", -1)
        if (format !in FORMAT..FORMAT_MAX) throw Invalid("unsupported format $format (this app reads formats $FORMAT to $FORMAT_MAX)")
        parsingFormat = format
        val id = o.optString("id")
        if (!ID.matches(id)) throw Invalid("bad id \"$id\" (a-z, 0-9 and -, up to 40)")
        val name = o.optString("name").trim()
        if (name.isEmpty() || name.length > MAX_TEXT) throw Invalid("name missing or longer than $MAX_TEXT")
        val names = HashMap<String, String>()
        o.optJSONObject("names")?.let { n ->
            for (k in n.keys()) {
                val v = n.optString(k).trim()
                if (k.length in 2..5 && v.isNotEmpty() && v.length <= MAX_TEXT) names[k] = v
            }
        }
        val author = o.optString("author").trim().take(MAX_TEXT)
        val version = o.optInt("version", 1).coerceAtLeast(1)
        val window = o.optJSONObject("available")?.let { a -> window(a.optString("from"), a.optString("until")) }
        val images = HashSet<String>()
        val night = variant(o.optJSONObject("night") ?: throw Invalid("\"night\" is required"), images)
        val day = o.optJSONObject("day")?.let { variant(it, images) }
        val content = o.optDouble("content", H.toDouble()).toFloat()
        if (!(content >= H / 2 && content <= H)) throw Invalid("\"content\" must be between ${H / 2} and $H")
        return Pack(id, name, names, author, version, window, night, day, images, content, format)
    }

    private fun window(from: String, until: String): Window {
        val a = MONTH_DAY.matchEntire(from) ?: throw Invalid("available.from must be MM-DD")
        val b = MONTH_DAY.matchEntire(until) ?: throw Invalid("available.until must be MM-DD")
        val w = Window(a.groupValues[1].toInt(), a.groupValues[2].toInt(), b.groupValues[1].toInt(), b.groupValues[2].toInt())
        if (w.fromMonth !in 1..12 || w.untilMonth !in 1..12 || w.fromDay !in 1..31 || w.untilDay !in 1..31) {
            throw Invalid("available: month or day out of range")
        }
        return w
    }

    private fun variant(v: JSONObject, images: MutableSet<String>): List<Layer> {
        val arr = v.optJSONArray("layers") ?: throw Invalid("a variant needs \"layers\"")
        if (arr.length() == 0) throw Invalid("no layers")
        if (arr.length() > MAX_LAYERS) throw Invalid("more than $MAX_LAYERS layers")
        return (0 until arr.length()).map { i ->
            val l = arr.optJSONObject(i) ?: throw Invalid("layer $i is not an object")
            try { layer(l, images) } catch (e: Invalid) { throw Invalid("layer $i (${l.optString("type")}): ${e.message}") }
        }.also { layers ->
            if (layers.count { it is Layer.Screen } > 1) throw Invalid("only one \"screen\" layer per variant")
            if (layers.count { it is Layer.GroupList } > 1) throw Invalid("only one \"group_list\" layer per variant")
        }
    }

    private fun layer(l: JSONObject, images: MutableSet<String>): Layer {
        fun img(key: String): String {
            val s = l.optString(key)
            if (!IMAGE_NAME.matches(s)) throw Invalid("bad picture name \"$s\"")
            images += s
            return s
        }
        fun optImg(key: String): String? = if (l.has(key)) img(key) else null
        return when (val type = l.optString("type")) {
            "image" -> Layer.Image(img("src"), num(l, "x"), num(l, "y"), pos(l, "w"), pos(l, "h"), alpha(l))
            "text" -> {
                val bind = l.optString("bind").takeIf { it.isNotEmpty() }?.also { checkBind(it) }
                val literal = if (bind == null) l.optString("text").takeIf { it.isNotEmpty() }
                    ?: throw Invalid("needs \"text\" or \"bind\"") else null
                if ((literal?.length ?: 0) > MAX_TEXT) throw Invalid("text longer than $MAX_TEXT")
                val font = l.optString("font", "archivo-black")
                if (font !in FONTS) throw Invalid("unknown font \"$font\"")
                val gradient = l.optJSONArray("gradient")?.let { colors(it) }
                val stops = l.optJSONArray("stops")?.let { a ->
                    if (gradient == null || a.length() != gradient.size) throw Invalid("\"stops\" needs one per gradient colour")
                    FloatArray(a.length()) { a.optDouble(it, -1.0).toFloat().also { v -> if (v !in 0f..1f) throw Invalid("stops go from 0 to 1") } }
                        .also { st -> for (i in 1 until st.size) if (st[i] < st[i - 1]) throw Invalid("stops must not go down") }
                }
                val color = if (l.has("color")) color(l.optString("color")) else null
                if (color == null && gradient == null && !l.has("stroke")) throw Invalid("needs a color, gradient or stroke")
                Layer.Text(
                    num(l, "x"), num(l, "y"), literal, bind, l.optInt("decimals", 0).coerceIn(0, 3),
                    l.optDouble("div", 1.0).takeIf { it != 0.0 && !it.isNaN() } ?: 1.0,
                    l.optString("unit").take(8), l.optString("missing", "—").take(8),
                    pos(l, "size").coerceAtMost(400f), font, color, gradient,
                    when (l.optString("align", "left")) {
                        "left" -> Align.LEFT; "center" -> Align.CENTER; "right" -> Align.RIGHT
                        else -> throw Invalid("align must be left, center or right")
                    },
                    l.optDouble("skew", 0.0).toFloat().coerceIn(-1f, 1f),
                    l.optDouble("spacing", 0.0).toFloat().coerceIn(-0.2f, 1f),
                    stroke(l.optJSONObject("stroke")), glow(l.optJSONObject("glow")), alpha(l),
                    stops, if (l.has("unitSize")) pos(l, "unitSize").coerceAtMost(400f) else null, turn(l),
                    if (l.has("maxWidth")) pos(l, "maxWidth") else null,
                )
            }
            "arc" -> {
                val colors = l.optJSONArray("colors")?.let { colors(it) } ?: intArrayOf(color(l.optString("color")))
                Layer.Arc(
                    num(l, "cx"), num(l, "cy"), pos(l, "r"), pos(l, "width"), num(l, "start"),
                    num(l, "sweep").also { if (it == 0f || kotlin.math.abs(it) > 360f) throw Invalid("sweep must be ±1..360") },
                    bind(l), num(l, "min", 0f).toDouble(), max(l), colors,
                    if (l.has("track")) color(l.optString("track")) else null,
                    l.optString("cap", "round") == "round", glow(l.optJSONObject("glow")),
                    stroke(l.optJSONObject("core")), l.optJSONObject("dot")?.let {
                        Dot(color(it.optString("color")), pos(it, "r"), glow(it.optJSONObject("glow")))
                    }, scale(l),
                )
            }
            "bar" -> {
                val src = optImg("src")
                val color = if (l.has("color")) color(l.optString("color")) else null
                if (src == null && color == null) throw Invalid("needs \"src\" or \"color\"")
                Layer.Bar(
                    num(l, "x"), num(l, "y"), pos(l, "w"), pos(l, "h"), bind(l), num(l, "min", 0f).toDouble(),
                    max(l),
                    when (l.optString("dir", "right")) { "right" -> Dir.RIGHT; "up" -> Dir.UP; else -> throw Invalid("dir must be right or up") },
                    src, color, if (l.has("track")) color(l.optString("track")) else null,
                    l.optDouble("radius", 0.0).toFloat().coerceIn(0f, 200f), l.optInt("steps", 0).coerceIn(0, 100),
                    glow(l.optJSONObject("glow")), turn(l), scale(l),
                )
            }
            "needle" -> {
                val src = optImg("src")
                Layer.Needle(
                    num(l, "cx"), num(l, "cy"), bind(l), num(l, "min", 0f).toDouble(), max(l),
                    num(l, "start"), num(l, "sweep"), src,
                    if (src != null) pos(l, "w") else 0f, if (src != null) pos(l, "h") else 0f,
                    num(l, "pivotX", 0f), num(l, "pivotY", 0f),
                    if (src == null) pos(l, "length") else 0f, num(l, "tail", 0f),
                    if (src == null) pos(l, "width") else 0f,
                    if (src == null) color(l.optString("color")) else 0, glow(l.optJSONObject("glow")), scale(l),
                )
            }
            "lamps" -> {
                val arr = l.optJSONArray("items") ?: throw Invalid("needs \"items\"")
                if (arr.length() !in 1..MAX_LAMPS) throw Invalid("1 to $MAX_LAMPS lamps")
                val items = (0 until arr.length()).map { i ->
                    val it = arr.optJSONObject(i) ?: throw Invalid("lamp $i is not an object")
                    fun lampImg(key: String): String {
                        val s = it.optString(key)
                        if (!IMAGE_NAME.matches(s)) throw Invalid("lamp $i: bad picture name \"$s\"")
                        images += s
                        return s
                    }
                    Layer.Lamp(num(it, "x"), num(it, "y"), pos(it, "w"), pos(it, "h"), it.optDouble("rot", 0.0).toFloat(),
                        lampImg("on"), if (it.has("off")) lampImg("off") else null)
                }
                Layer.Lamps(bind(l), num(l, "min", 0f).toDouble(), max(l), items, scale(l))
            }
            "ticks" -> {
                val font = l.optString("font", "archivo-extrabold")
                if (font !in FONTS) throw Invalid("unknown font \"$font\"")
                fun mark(o: JSONObject?) = o?.let { Layer.Mark(num(it, "r1"), num(it, "r2"), pos(it, "width").coerceAtMost(20f), color(it.optString("color"))) }
                Layer.Ticks(
                    scale(l) ?: throw Invalid("needs \"scale\" (speed or rpm)"), num(l, "cx"), num(l, "cy"), pos(l, "r"),
                    num(l, "start"), num(l, "sweep").also { if (it == 0f || abs(it) > 360f) throw Invalid("sweep must be ±1..360") },
                    l.optDouble("every", 0.0).takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0,
                    l.optDouble("div", 1.0).takeIf { it != 0.0 && !it.isNaN() } ?: 1.0,
                    pos(l, "size").coerceAtMost(200f), font, color(l.optString("color")), glow(l.optJSONObject("glow")),
                    mark(l.optJSONObject("tick")), mark(l.optJSONObject("minor")), l.optInt("minorPer", 0).coerceIn(0, 9),
                    l.optString("bind").takeIf { it.isNotEmpty() }?.also { checkBind(it) },
                )
            }
            "screen" -> {
                val w = pos(l, "w"); val h = pos(l, "h")
                if (w < MIN_SCREEN || h < MIN_SCREEN) throw Invalid("a screen is at least $MIN_SCREEN units each way")
                Layer.Screen(
                    num(l, "x"), num(l, "y"), w, h,
                    when (l.optString("fit", "contain")) { "contain" -> false; "cover" -> true; else -> throw Invalid("fit must be contain or cover") },
                    if (l.has("color")) color(l.optString("color")) else 0xFF000000.toInt(),
                )
            }
            "group_list" -> {
                if (parsingFormat < 2) throw Invalid("\"group_list\" needs \"format\": 2")
                val w = pos(l, "w"); val h = pos(l, "h")
                val rows = l.optInt("rows", 0)
                if (rows !in 1..8) throw Invalid("rows must be 1 to 8")
                val gap = num(l, "gap", 4f)
                if (gap < 0f) throw Invalid("gap must be 0 or more")
                if (w < 160f) throw Invalid("a group list is at least 160 units wide")
                if ((h - gap * (rows - 1)) / rows < 24f) throw Invalid("each row of a group list is at least 24 units high")
                fun fontOf(key: String, def: String): String =
                    l.optString(key, def).also { if (it !in FONTS) throw Invalid("unknown font \"$it\"") }
                fun pic(key: String): String? = l.optJSONObject(key)?.let { o ->
                    val s = o.optString("src")
                    if (!IMAGE_NAME.matches(s)) throw Invalid("bad picture name \"$s\"")
                    images += s
                    s
                }
                val text = if (l.has("color")) color(l.optString("color")) else 0xFFFFFFFF.toInt()
                val number = if (l.has("numColor")) color(l.optString("numColor")) else text
                Layer.GroupList(
                    num(l, "x"), num(l, "y"), w, h, rows, gap, fontOf("font", "archivo-extrabold"), fontOf("numFont", "archivo-black"),
                    text, number,
                    if (l.has("aheadColor")) color(l.optString("aheadColor")) else number,
                    if (l.has("behindColor")) color(l.optString("behindColor")) else number,
                    if (l.has("dim")) color(l.optString("dim")) else 0x80FFFFFF.toInt(),
                    pic("row"), pic("rowEmpty"), pic("empty"),
                )
            }
            else -> throw Invalid("unknown type \"$type\"")
        }
    }

    private fun turn(l: JSONObject): Turn? {
        if (!l.has("rot")) return null
        val deg = num(l, "rot")
        if (abs(deg) > 360f) throw Invalid("rot must be -360..360")
        return if (deg == 0f) null else Turn(deg, num(l, "rx"), num(l, "ry"))
    }

    private fun scale(l: JSONObject): Scale? {
        if (!l.has("scale")) return null
        val id = l.optString("scale")
        return Scale.entries.firstOrNull { it.id == id } ?: throw Invalid("scale must be speed or rpm")
    }

    /** "max" is required, unless the gauge follows the bike's scale (then it is only the editor's preview value). */
    private fun max(l: JSONObject): Double = when {
        l.has("max") -> num(l, "max").toDouble()
        l.has("scale") -> if (l.optString("scale") == "rpm") 14_000.0 else 240.0
        else -> throw Invalid("\"max\" is required")
    }

    private fun checkBind(b: String) {
        if (b in GROUP_BINDS) { if (parsingFormat < 2) throw Invalid("bind \"$b\" needs \"format\": 2"); return }
        if (b in RIDE_BINDS) { if (parsingFormat < 3) throw Invalid("bind \"$b\" needs \"format\": 3"); return }
        if (b !in BINDS) throw Invalid("unknown bind \"$b\"")
    }
    private fun bind(l: JSONObject): String = l.optString("bind").also { checkBind(it) }

    private fun num(o: JSONObject, key: String, def: Float? = null): Float {
        if (!o.has(key)) return def ?: throw Invalid("\"$key\" is required")
        val v = o.optDouble(key)
        if (v.isNaN() || v.isInfinite() || kotlin.math.abs(v) > 100_000) throw Invalid("\"$key\" is not a number")
        return v.toFloat()
    }

    private fun pos(o: JSONObject, key: String): Float = num(o, key).also { if (it <= 0f) throw Invalid("\"$key\" must be > 0") }
    private fun alpha(o: JSONObject): Float = o.optDouble("alpha", 1.0).toFloat().coerceIn(0f, 1f)

    private fun glow(o: JSONObject?): Glow? = o?.let { Glow(color(it.optString("color")), pos(it, "radius").coerceAtMost(60f)) }
    private fun stroke(o: JSONObject?): Stroke? = o?.let { Stroke(color(it.optString("color")), pos(it, "width").coerceAtMost(60f)) }

    private fun colors(a: JSONArray): IntArray {
        if (a.length() !in 1..16) throw Invalid("1 to 16 colours")
        return IntArray(a.length()) { color(a.optString(it)) }
    }

    /** `#RRGGBB` or `#AARRGGBB`. */
    fun color(s: String): Int {
        val hex = s.removePrefix("#")
        if (!s.startsWith("#") || (hex.length != 6 && hex.length != 8) || hex.any { it !in "0123456789abcdefABCDEF" }) {
            throw Invalid("bad colour \"$s\" (use #RRGGBB or #AARRGGBB)")
        }
        val v = hex.toLong(16)
        return (if (hex.length == 6) v or 0xFF000000L else v).toInt()
    }

    fun isAllowedEntry(name: String): Boolean = name == MANIFEST || IMAGE_NAME.matches(name)
}
