// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
// Adapted from ionutradu252/open-cflink.
package cx.exc.daash

/**
 * Strips secrets out of log lines when written (so Share Logs / problem reports are safe by default).
 *
 * Masks Wi‑Fi / EasyConn / OTA passwords, shortens vehicle serials and keeps only the last two bytes of Bluetooth and
 * Wi‑Fi addresses. SSID and model id are kept. Where the rider goes must not be logged in the first place.
 * Bypass via [AppSettings.includeSecretsInLogs] for local debugging only.
 */
object LogRedactor {

    private const val MASK = "«redacted»"

    private val JSON_SECRET = Regex(
        """("(?:password|pwd|passphrase|psk|btPin)"\s*:\s*)"[^"]*"""",
        RegexOption.IGNORE_CASE,
    )
    private val URL_SECRET = Regex(
        """\b(pwd|password|pass|psk|passphrase)=([^&\s"]*)""",
        RegexOption.IGNORE_CASE,
    )
    private val JSON_SERIAL = Regex(
        """("(?:HUID|sn|uuid|carHuid)"\s*:\s*)"([^"]*)"""",
        RegexOption.IGNORE_CASE,
    )
    private val BARE_SERIAL = Regex(
        """\b(carHuid|HUID|sn)=([A-Za-z0-9]{6,})""",
        RegexOption.IGNORE_CASE,
    )

    private val MAC = Regex("""(?<![0-9A-Fa-f:-])(?:[0-9A-Fa-f]{2}[:-]){4}([0-9A-Fa-f]{2}[:-][0-9A-Fa-f]{2})(?![0-9A-Fa-f:-])""")
    private val BARE_MAC = Regex("""\b(mac)=[0-9A-F]{8}([0-9A-F]{4})\b""", RegexOption.IGNORE_CASE)
    private val PKE_TOKEN = Regex("""(\*BT,[^,\s]+,\d+,001,\d+,)([0-9A-Fa-f]{8,})(#?)""")
    private val PKE_CHAL = Regex("""(\*AT,[^,\s]+,[^,\s]+,008,)([0-9A-Fa-f]{6,})([,#]?)""")

    /** Lines of versions that still logged destinations, road names and whole QR codes. */
    private val OLD_LINES = listOf(
        Regex("""(\[search] AA: ).*"""),
        Regex("""(\[NAV] → navigating to ).*"""),
        Regex("""(\[NAV] next: [A-Z_]+(?: exit \d+)?) .*"""),
        Regex("""(QR raw: ).*"""),
    )

    /** What goes into a shared file: also covers earlier sessions and crash reports, written by any version. */
    fun forSharing(text: String, includeSecrets: Boolean): String {
        val s = OLD_LINES.fold(text) { all, old -> old.replace(all) { m -> m.groupValues[1] + MASK } }
        return if (includeSecrets) s else redact(s)
    }

    private val QR_KEYS = setOf(
        "ssid", "pwd", "password", "pass", "auth", "mac", "name", "action", "modelid", "sn", "channel", "ap",
        "wifi", "machineid", "productid",
    )
    private val QR_PART = Regex("""[^;:,&#?=/\s]+""")

    /**
     * How a QR code is built, without what it says: "http://host/‹8›?ssid=‹10›&pwd=‹8›". Every maker puts the password
     * somewhere else, so nothing but the host and the known names is shown.
     */
    fun qrShape(raw: String): String {
        val host = Regex("""^https?://[^/?#\s]+""", RegexOption.IGNORE_CASE).find(raw)?.value.orEmpty()
        val rest = raw.substring(host.length)
        return host.substringBefore("://", "").let { if (it.isEmpty()) "" else "$it://" } + host.substringAfter("://").substringAfterLast('@') +
            QR_PART.replace(rest) { m ->
                val key = rest.getOrNull(m.range.last + 1) == '=' && m.value.lowercase() in QR_KEYS
                if (key) m.value else "‹${m.value.length}›"
            }
    }

    fun redact(line: String): String {
        var s = line
        s = JSON_SECRET.replace(s) { m -> m.groupValues[1] + "\"$MASK\"" }
        s = URL_SECRET.replace(s) { m -> m.groupValues[1] + "=" + MASK }
        s = JSON_SERIAL.replace(s) { m -> m.groupValues[1] + "\"" + maskTail(m.groupValues[2]) + "\"" }
        s = BARE_SERIAL.replace(s) { m -> m.groupValues[1] + "=" + maskTail(m.groupValues[2]) }
        s = MAC.replace(s) { m -> "…" + m.groupValues[1] }
        s = BARE_MAC.replace(s) { m -> m.groupValues[1] + "=…" + m.groupValues[2] }
        s = PKE_TOKEN.replace(s) { m -> m.groupValues[1] + MASK + m.groupValues[3] }
        s = PKE_CHAL.replace(s) { m -> m.groupValues[1] + MASK + m.groupValues[3] }
        return s
    }

    private fun maskTail(v: String): String =
        if (v.length <= 4) v else v.take(4) + "…" + "*".repeat((v.length - 4).coerceAtMost(8))
}
