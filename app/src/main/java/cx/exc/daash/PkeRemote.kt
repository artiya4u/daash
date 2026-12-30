// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * BYOK (Bring Your Own Key) offline emergency remote for Zontes PKE 3.0 keyless boxes over BLE.
 *
 * Ships with **no** keys or secrets. The bike owner supplies their own per-bike 16-byte base key
 * (32 hex chars) — or their bike's MCU ID (32 hex chars) and master key (16 ASCII chars), from which
 * only the derived 16-byte base key is kept. The key is encrypted at rest with Android Keystore
 * (AES-256-GCM) inside `pke_box.xml` (excluded from backups and transfers) and is never logged.
 *
 * Handshake over Nordic UART (shared with [PkeBattery]):
 *  1. `*BT,<pkeCode>,10,008#` → `*AT,…,…,008,<4-byte hex challenge>[,<volts×10>]#`
 *  2. `session = base` with `session[12..15] ^= challenge[0..3]`
 *  3. `token = hex(AES-ECB/NoPadding(ascii(pkeCode[0..14]) || 0x00, session))`
 *  4. `*BT,<pkeCode>,10,001,<action>,<token>#` → `*AT,…,…,(001|7),…#` (last field `0` = rejected)
 */
object PkeRemote {
    private const val KEY_BASE_ENC = "remote_base_enc"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEYSTORE_ALIAS = "daash_pke_remote_wrap"
    private const val GCM_IV_LEN = 12
    private const val GCM_TAG_BITS = 128

    enum class Action(val code: Int, val logName: String) {
        LOCK(1, "lock"),
        UNLOCK(2, "unlock"),
        FUEL(5, "fuel cap"),
        SEAT(6, "seat"),
    }

    enum class Failure {
        NO_CODE,
        BAD_CODE_LENGTH,
        NO_KEY,
        KEYSTORE_ERROR,
        NO_PERMISSION,
        BLUETOOTH_OFF,
        NOT_FOUND,
        NO_LINK,
        NO_CHALLENGE,
        WRITE_FAILED,
        NO_REPLY,
        REJECTED,
    }

    data class Reply(val ok: Boolean, val state: Int? = null)

    data class PairingQr(val pkeCode: String?, val mcuId: String?, val source: String = "")

    data class Result(
        val ok: Boolean,
        val state: Int? = null,
        val volts: Float? = null,
        val failure: Failure? = null,
    )

    private fun log(s: String) = LogBus.log("[PKE] $s")

    // ── pure protocol & crypto (unit-tested, no Android Keystore dependency)

    /** Strip separators and uppercase; valid only if 32 hex chars (16 bytes). */
    internal fun cleanHex32(raw: String?): String =
        raw.orEmpty().filter { it.isLetterOrDigit() }.uppercase()

    internal fun parseHex16(raw: String?): ByteArray? {
        val h = cleanHex32(raw)
        if (h.length != 32) return null
        return hexToBytes(h)
    }

    /** Derive per-bike 16-byte base key: `AES-ECB/NoPadding(hexBytes(mcuId), ascii(masterKey))`. */
    internal fun deriveBaseKey(mcuIdHex: String, masterKeyAscii: String): ByteArray? {
        val mcu = parseHex16(mcuIdHex) ?: return null
        if (masterKeyAscii.length != 16 || masterKeyAscii.any { it.code !in 0x20..0x7E }) return null
        val master = masterKeyAscii.toByteArray(Charsets.US_ASCII)
        return try {
            aesEcbEncrypt(mcu, master)
        } finally {
            mcu.fill(0)
            master.fill(0)
        }
    }

    /**
     * Fold the keyless Bluetooth password into the base key, in place.
     *
     * The official control path (`MotorCtrlFragment` → `vf9.a()`) XORs the first up-to-3 bytes of the hex-decoded
     * password into bytes `[0..2]` of the session key (`j()`), while the challenge is XORed into bytes `[12..15]`
     * (`K()`). Those ranges are disjoint, so pre-folding the password into the stored base key is identical to
     * applying it fresh on every send, and leaves [computeToken] unchanged. Empty/blank password is a no-op.
     * Non-hex characters stop the decode (mirrors `vf9.N`, which decodes `length/2` pairs).
     */
    internal fun foldKeylessPassword(baseKey: ByteArray, password: String) {
        val p = password.trim().removePrefix("0x")
        if (baseKey.size != 16) return
        var i = 0
        while (i + 1 < p.length && i / 2 < 3) {
            val hi = Character.digit(p[i], 16)
            val lo = Character.digit(p[i + 1], 16)
            if (hi < 0 || lo < 0) break
            baseKey[i / 2] = (baseKey[i / 2].toInt() xor ((hi shl 4) or lo)).toByte()
            i += 2
        }
    }

    /** Extract the 4-byte hex challenge from a `008` reply (`*AT,…,…,008,<8-hex>[,<volts>]#`). */
    internal fun challengeFrom(reply: String): ByteArray? {
        val p = reply.trim().removeSuffix("#").split(",")
        if (p.firstOrNull() != "*AT") return null
        val i = p.indexOf("008").takeIf { it >= 1 } ?: return null
        val hex = p.getOrNull(i + 1)?.trim() ?: return null
        if (hex.length != 8) return null
        return hexToBytes(hex)
    }

    /** Compute the 32-hex-char AES-ECB response token for a 15-digit [pkeCode]. */
    internal fun computeToken(pkeCode: String, baseKey: ByteArray, challenge: ByteArray): String? {
        if (pkeCode.length != 15 || pkeCode.any { it.code !in 0x20..0x7E }) return null
        if (baseKey.size != 16 || challenge.size != 4) return null
        val session = baseKey.copyOf()
        val plaintext = ByteArray(16)
        return try {
            for (k in 0..3) {
                session[12 + k] = (baseKey[12 + k].toInt() xor challenge[k].toInt()).toByte()
            }
            val codeBytes = pkeCode.toByteArray(Charsets.US_ASCII)
            System.arraycopy(codeBytes, 0, plaintext, 0, 15)
            plaintext[15] = 0
            val enc = aesEcbEncrypt(plaintext, session)
            bytesToLowerHex(enc)
        } finally {
            session.fill(0)
            plaintext.fill(0)
        }
    }

    internal fun actionFrame(pkeCode: String, action: Action, token: String): ByteArray =
        "*BT,$pkeCode,10,001,${action.code},$token#".toByteArray(Charsets.US_ASCII)

    /**
     * Parse the bike's reply to a `001` command.
     * Group is `001` or `7` (in field index 2 or 3). Last field `0` means the operation failed.
     */
    internal fun parseActionReply(reply: String): Reply? {
        val p = reply.trim().removeSuffix("#").split(",").map { it.trim() }
        if (p.firstOrNull() != "*AT" || p.size < 4) return null
        val groupIdx = p.indexOfFirst { it == "001" || it == "7" }
        if (groupIdx !in 2..3) return null
        val last = p.lastOrNull() ?: return null
        if (last == "0") return Reply(ok = false)
        val state = last.toIntOrNull()?.takeIf { it == 1 || it == 2 }
        return Reply(ok = true, state = state)
    }

    private fun aesEcbEncrypt(data16: ByteArray, key16: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key16, "AES"))
        return cipher.doFinal(data16)
    }

    /**
     * Extract a 15-digit PKE code and/or 32-hex MCU ID from a Zontes keyless pairing QR string.
     * Supports JSON objects, key=value / URL query strings, delimited field lists, and fixed-width
     * concatenated strings matching the dash's `0x44` PKE packet layout (pke, key1..4, mcuId, imsi).
     */
    internal fun parsePairingQr(raw: String): PairingQr? {
        val s = raw.trim()
        if (s.isEmpty()) return null

        // 1. JSON object: {"pkeCode":"...","McuID":"..."}
        if (s.startsWith("{") && s.endsWith("}")) {
            runCatching {
                val obj = org.json.JSONObject(s)
                val map = HashMap<String, String>()
                val it = obj.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    map[k.lowercase()] = obj.optString(k, "")
                }
                val pke = firstPke(map["pkecode"], map["pke"], map["pke_code"], map["sn"], map["serial"])
                val mcu = firstMcu(map["mcuid"], map["mcu_id"], map["mcu"])
                if (pke != null || mcu != null) return PairingQr(pke, mcu, "json")
            }
        }

        // 2. key=value pairs (URL query, semicolon, comma, or whitespace separated)
        if ('=' in s) {
            val query = s.substringAfter('?', s)
            val map = HashMap<String, String>()
            for (part in query.split('&', ';', ',', '\n', '\r', ' ')) {
                val eq = part.indexOf('=')
                if (eq <= 0) continue
                val k = part.substring(0, eq).trim().lowercase()
                val v = part.substring(eq + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) map[k] = v
            }
            val pke = firstPke(map["pkecode"], map["pke"], map["pke_code"], map["sn"], map["serial"])
            val mcu = firstMcu(map["mcuid"], map["mcu_id"], map["mcu"])
            if (pke != null || mcu != null) return PairingQr(pke, mcu, "kv")
        }

        // 3. Delimited fields: comma / semicolon / pipe / whitespace
        val parts = s.split(',', ';', '|', '\n', '\r', '\t', ' ').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size >= 2) {
            val pke = parts.firstNotNullOfOrNull { exactPke(it) }
            val hex32s = parts.mapNotNull { exactHex32(it) }
            // In 0x44 packet order, key1..4 (32 hex) precedes McuID (32 hex); pick the 2nd if two are present.
            val mcu = when {
                hex32s.size >= 2 -> hex32s[1]
                hex32s.size == 1 -> hex32s[0]
                else -> null
            }
            if (pke != null || mcu != null) return PairingQr(pke, mcu, "delim(${hex32s.size}x32h)")
        }

        // 4. Fixed-width concatenated string without delimiters (0x44 order: 15-digit PKE + [32-hex keys] + 32-hex MCU)
        val compact = s.filter { !it.isWhitespace() }
        if (compact.length >= 47 && compact.substring(0, 15).all { it.isDigit() }) {
            val pke = compact.substring(0, 15)
            val rest = compact.substring(15)
            if (rest.length >= 64 && rest.substring(0, 64).all { it.digitToIntOrNull(16) != null }) {
                return PairingQr(pke, rest.substring(32, 64).uppercase(), "fixed64")
            }
            if (rest.length >= 32 && rest.substring(0, 32).all { it.digitToIntOrNull(16) != null }) {
                return PairingQr(pke, rest.substring(0, 32).uppercase(), "fixed32")
            }
        }

        return null
    }

    /** Redacted structural summary of a QR string (key names, lengths & char classes only; zero secrets). */
    internal fun qrShape(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return "empty"
        fun valClass(t: String): String = when {
            t.isEmpty() -> "empty"
            t.all { it.isDigit() } -> "${t.length}d"
            t.all { it.digitToIntOrNull(16) != null } -> "${t.length}h"
            else -> "${t.length}s"
        }
        if (s.startsWith("{") && s.endsWith("}")) {
            runCatching {
                val obj = org.json.JSONObject(s)
                val desc = ArrayList<String>()
                val it = obj.keys()
                while (it.hasNext() && desc.size < 16) {
                    val k = it.next()
                    desc += "$k:${valClass(obj.optString(k, "").trim())}"
                }
                return "${s.length}c json(${desc.joinToString(",")})"
            }
        }
        if ('=' in s) {
            val q = s.substringAfter('?', s)
            val desc = q.split('&', ';', ',', '\n', '\r', ' ').take(16).mapNotNull { part ->
                val eq = part.indexOf('=')
                if (eq <= 0) null else "${part.substring(0, eq).trim()}:${valClass(part.substring(eq + 1).trim())}"
            }
            if (desc.isNotEmpty()) return "${s.length}c kv(${desc.joinToString(",")})"
        }
        val delim = listOf(',', ';', '|', '&', '\n', ' ').firstOrNull { it in s }
        if (delim != null) {
            val parts = s.split(delim).take(16).map { valClass(it.trim()) }
            val label = if (delim == '\n') "\\n" else delim.toString()
            return "${s.length}c split('$label'): ${parts.joinToString(",")}"
        }
        return "${s.length}c ${valClass(s)}"
    }

    private fun exactPke(v: String?): String? =
        v?.trim()?.takeIf { it.length == 15 && it.all { c -> c.isDigit() } }

    private fun exactHex32(v: String?): String? =
        cleanHex32(v).takeIf { it.length == 32 && it.all { c -> c.digitToIntOrNull(16) != null } }

    private fun firstPke(vararg vals: String?): String? =
        vals.firstNotNullOfOrNull { v -> PkeBattery.cleanCode(v).takeIf { it.length == 15 } }

    private fun firstMcu(vararg vals: String?): String? =
        vals.firstNotNullOfOrNull { exactHex32(it) }

    internal fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = hex[i * 2].digitToIntOrNull(16) ?: return null
            val lo = hex[i * 2 + 1].digitToIntOrNull(16) ?: return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    internal fun bytesToLowerHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            append(HEX_LOWER[v ushr 4])
            append(HEX_LOWER[v and 0x0F])
        }
    }

    private const val HEX_LOWER = "0123456789abcdef"

    // ── Keystore-backed per-bike storage (excluded from backup via pke_box.xml)

    fun hasKey(ctx: Context, raw: String? = BikeMemory.lastRaw(ctx)): Boolean =
        !PkeBattery.prefs(ctx).getString(PkeBattery.key(KEY_BASE_ENC, raw), null).isNullOrEmpty()

    /** True when the bike has both a 15-digit PKE code and a saved BYOK key. */
    fun isConfigured(ctx: Context, raw: String? = BikeMemory.lastRaw(ctx)): Boolean =
        PkeBattery.code(ctx, raw).length == 15 && hasKey(ctx, raw)

    /** Save a bike's 16-byte base key encrypted with Android Keystore AES-256-GCM. */
    fun saveBaseKey(ctx: Context, baseKey: ByteArray, raw: String? = BikeMemory.lastRaw(ctx)): Boolean {
        if (baseKey.size != 16) return false
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
            val iv = cipher.iv
            val ct = cipher.doFinal(baseKey)
            val blob = ByteArray(iv.size + ct.size)
            System.arraycopy(iv, 0, blob, 0, iv.size)
            System.arraycopy(ct, 0, blob, iv.size, ct.size)
            val encoded = Base64.encodeToString(blob, Base64.NO_WRAP)
            PkeBattery.prefs(ctx).edit().putString(PkeBattery.key(KEY_BASE_ENC, raw), encoded).apply()
            true
        } catch (e: Exception) {
            log("couldn't protect remote key: ${e.javaClass.simpleName}")
            false
        }
    }

    fun clearKey(ctx: Context, raw: String? = BikeMemory.lastRaw(ctx)) {
        PkeBattery.prefs(ctx).edit().remove(PkeBattery.key(KEY_BASE_ENC, raw)).apply()
    }

    private fun loadBaseKey(ctx: Context, raw: String?): ByteArray? {
        val encoded = PkeBattery.prefs(ctx).getString(PkeBattery.key(KEY_BASE_ENC, raw), null) ?: return null
        return try {
            val blob = Base64.decode(encoded, Base64.NO_WRAP)
            if (blob.size <= GCM_IV_LEN) return null
            val iv = blob.copyOfRange(0, GCM_IV_LEN)
            val ct = blob.copyOfRange(GCM_IV_LEN, blob.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(ct).takeIf { it.size == 16 }
        } catch (e: Exception) {
            log("couldn't unlock stored remote key: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    // ── BLE execution (blocking: call off the main thread)

    fun send(ctx: Context, action: Action, raw: String? = BikeMemory.lastRaw(ctx)): Result {
        val pkeCode = PkeBattery.code(ctx, raw)
        if (pkeCode.isEmpty()) return Result(ok = false, failure = Failure.NO_CODE)
        if (pkeCode.length != 15) return Result(ok = false, failure = Failure.BAD_CODE_LENGTH)
        if (!hasKey(ctx, raw)) return Result(ok = false, failure = Failure.NO_KEY)
        val baseKey = loadBaseKey(ctx, raw) ?: return Result(ok = false, failure = Failure.KEYSTORE_ERROR)
        try {
            val (res, linkFail) = PkeBattery.withLink(ctx, raw, "emergency remote (${action.logName})") { pke, link ->
                val challengeReply = PkeBattery.ask(link, pke, 6_000)
                    ?: return@withLink Result(ok = false, failure = Failure.NO_CHALLENGE)
                val volts = PkeBattery.voltsFrom(challengeReply)?.also { PkeBattery.recordVolts(ctx, raw, it) }
                val challenge = challengeFrom(challengeReply)
                    ?: return@withLink Result(ok = false, volts = volts, failure = Failure.NO_CHALLENGE)
                val chalField = challengeReply.trim().removeSuffix("#").split(",").let { f ->
                    val i = f.indexOf("008")
                    if (i >= 1) f.getOrNull(i + 1)?.trim().orEmpty() else ""
                }
                val chalCase = when {
                    chalField.any { it in 'a'..'f' } && chalField.any { it in 'A'..'F' } -> "mixed"
                    chalField.any { it in 'a'..'f' } -> "lower"
                    chalField.any { it in 'A'..'F' } -> "upper"
                    else -> "digits"
                }
                log("challenge ${chalField.length}c ($chalCase)")
                val token = computeToken(pke, baseKey, challenge)
                    ?: return@withLink Result(ok = false, volts = volts, failure = Failure.BAD_CODE_LENGTH)
                link.replies.clear()
                if (!PkeBattery.writeFrame(link, actionFrame(pke, action, token), pke)) {
                    return@withLink Result(ok = false, volts = volts, failure = Failure.WRITE_FAILED)
                }
                val reply = waitActionReply(link, 6_000)
                    ?: return@withLink Result(ok = false, volts = volts, failure = Failure.NO_REPLY)
                if (!reply.ok) {
                    log("remote ${action.logName} rejected by bike")
                    return@withLink Result(ok = false, volts = volts, failure = Failure.REJECTED)
                }
                log("remote ${action.logName} acknowledged${reply.state?.let { " (state=$it)" }.orEmpty()}")
                Result(ok = true, state = reply.state, volts = volts)
            }
            if (linkFail != null) return Result(ok = false, failure = mapLinkFailure(linkFail))
            return res ?: Result(ok = false, failure = Failure.NO_REPLY)
        } finally {
            baseKey.fill(0)
        }
    }

    private fun waitActionReply(link: PkeBattery.Link, timeoutMs: Long): Reply? {
        val until = System.currentTimeMillis() + timeoutMs
        while (true) {
            val left = until - System.currentTimeMillis()
            if (left <= 0) { log("no reply to remote command"); return null }
            val r = link.replies.poll(left, TimeUnit.MILLISECONDS) ?: continue
            parseActionReply(r)?.let { return it }
        }
    }

    private fun mapLinkFailure(f: PkeBattery.Failure): Failure = when (f) {
        PkeBattery.Failure.NO_CODE -> Failure.NO_CODE
        PkeBattery.Failure.NO_PERMISSION -> Failure.NO_PERMISSION
        PkeBattery.Failure.BLUETOOTH_OFF -> Failure.BLUETOOTH_OFF
        PkeBattery.Failure.NOT_FOUND -> Failure.NOT_FOUND
        PkeBattery.Failure.NO_LINK -> Failure.NO_LINK
        PkeBattery.Failure.NO_ANSWER -> Failure.NO_CHALLENGE
    }
}
