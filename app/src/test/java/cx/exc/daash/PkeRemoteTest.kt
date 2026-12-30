package cx.exc.daash

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class PkeRemoteTest {

    // Synthetic test vectors only — never a real bike's PKE code, MCU ID, or master key.
    private val testPke = "123456789012345"
    private val testMcuHex = "00112233445566778899AABBCCDDEEFF"
    private val testMaster = "0123456789ABCDEF"
    private val testChallenge = byteArrayOf(0xA1.toByte(), 0xB2.toByte(), 0xC3.toByte(), 0xD4.toByte())

    private fun jceAesEcb(data: ByteArray, key: ByteArray): ByteArray =
        Cipher.getInstance("AES/ECB/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
            doFinal(data)
        }

    @Test fun derivesBaseKeyWithAesEcbNoPadding() {
        val derived = PkeRemote.deriveBaseKey(testMcuHex, testMaster)
        assertNotNull(derived)
        val expected = jceAesEcb(
            PkeRemote.hexToBytes(testMcuHex)!!,
            testMaster.toByteArray(Charsets.US_ASCII),
        )
        assertArrayEquals(expected, derived)
        // Whitespace / separators in MCU ID are tolerated.
        assertArrayEquals(expected, PkeRemote.deriveBaseKey("0011-2233 4455 6677 8899 aabb ccdd eeff", testMaster))
        // Invalid lengths / characters rejected.
        assertNull(PkeRemote.deriveBaseKey("001122", testMaster))
        assertNull(PkeRemote.deriveBaseKey("ZZZZ2233445566778899AABBCCDDEEFF", testMaster))
        assertNull(PkeRemote.deriveBaseKey(testMcuHex, "short"))
        assertNull(PkeRemote.deriveBaseKey(testMcuHex, "0123456789ABCDE\n"))
    }

    @Test fun computesSessionKeyAndTokenPerSpec() {
        val base = PkeRemote.deriveBaseKey(testMcuHex, testMaster)!!
        val token = PkeRemote.computeToken(testPke, base, testChallenge)
        assertNotNull(token)
        assertEquals(32, token!!.length)

        // Independent check: session[0..11] = base[0..11], session[12..15] = base[12..15] XOR challenge.
        val expectedSession = base.copyOf()
        for (i in 0..3) {
            expectedSession[12 + i] = (base[12 + i].toInt() xor testChallenge[i].toInt()).toByte()
        }
        val expectedPlain = (testPke.toByteArray(Charsets.US_ASCII) + byteArrayOf(0))
        val expectedToken = PkeRemote.bytesToLowerHex(jceAesEcb(expectedPlain, expectedSession))
        assertEquals(expectedToken, token)

        // Invalid inputs return null.
        assertNull(PkeRemote.computeToken("12345", base, testChallenge))
        assertNull(PkeRemote.computeToken(testPke, ByteArray(15), testChallenge))
        assertNull(PkeRemote.computeToken(testPke, base, ByteArray(3)))
    }

    @Test fun foldsKeylessPasswordIntoFirstThreeBytes() {
        // Synthetic test vector only: XOR of hex-decoded password into bytes [0..2]; [3..15] untouched.
        val key = PkeRemote.hexToBytes("a0b1c2d3e4f5061728394a5b6c7d8e9f")!!
        PkeRemote.foldKeylessPassword(key, "123456")
        assertEquals("b28594d3e4f5061728394a5b6c7d8e9f", PkeRemote.bytesToLowerHex(key))

        // Blank password is a no-op; "0x" prefix tolerated; non-hex stops the decode.
        val k2 = PkeRemote.hexToBytes("00112233445566778899aabbccddeeff")!!
        val orig = k2.copyOf()
        PkeRemote.foldKeylessPassword(k2, "   ")
        assertArrayEquals(orig, k2)
        PkeRemote.foldKeylessPassword(k2, "0x12")
        assertEquals(0x12 xor 0x00, k2[0].toInt() and 0xFF)

        // End-to-end synthetic check matching `MotorCtrlFragment -> vf9.a()`: password XOR [0..2] + challenge XOR [12..15].
        val synthBase = PkeRemote.deriveBaseKey(testMcuHex, testMaster)!!
        val expectedSession = synthBase.copyOf()
        val pswBytes = byteArrayOf(0x12, 0x34, 0x56)
        for (i in 0..2) expectedSession[i] = (expectedSession[i].toInt() xor pswBytes[i].toInt()).toByte()
        for (i in 0..3) expectedSession[12 + i] = (expectedSession[12 + i].toInt() xor testChallenge[i].toInt()).toByte()
        val expectedToken = PkeRemote.bytesToLowerHex(
            jceAesEcb(testPke.toByteArray(Charsets.US_ASCII) + byteArrayOf(0), expectedSession),
        )

        PkeRemote.foldKeylessPassword(synthBase, "123456")
        val actualToken = PkeRemote.computeToken(testPke, synthBase, testChallenge)
        assertEquals(expectedToken, actualToken)
    }

    @Test fun extractsChallengeWithOrWithoutTrailingVoltage() {
        assertArrayEquals(testChallenge, PkeRemote.challengeFrom("*AT,$testPke,10,008,A1B2C3D4#"))
        assertArrayEquals(testChallenge, PkeRemote.challengeFrom("*AT,$testPke,10,008,a1b2c3d4,129#"))
        assertArrayEquals(testChallenge, PkeRemote.challengeFrom("*AT,$testPke,10,008,A1B2C3D4,129,1#"))
        assertNull(PkeRemote.challengeFrom("*AT,$testPke,10,008,SHORT#"))
        assertNull(PkeRemote.challengeFrom("*AT,$testPke,10,008,ZZZZZZZZ#"))
        assertNull(PkeRemote.challengeFrom("*BT,$testPke,10,008#"))
        assertNull(PkeRemote.challengeFrom("garbage"))
    }

    @Test fun buildsActionFrames() {
        val tok = "0123456789ABCDEF0123456789ABCDEF"
        assertEquals("*BT,$testPke,10,001,1,$tok#", String(PkeRemote.actionFrame(testPke, PkeRemote.Action.LOCK, tok)))
        assertEquals("*BT,$testPke,10,001,2,$tok#", String(PkeRemote.actionFrame(testPke, PkeRemote.Action.UNLOCK, tok)))
        assertEquals("*BT,$testPke,10,001,5,$tok#", String(PkeRemote.actionFrame(testPke, PkeRemote.Action.FUEL, tok)))
        assertEquals("*BT,$testPke,10,001,6,$tok#", String(PkeRemote.actionFrame(testPke, PkeRemote.Action.SEAT, tok)))
    }

    @Test fun parsesActionReplies() {
        assertEquals(PkeRemote.Reply(ok = true, state = 2), PkeRemote.parseActionReply("*AT,$testPke,10,001,2,2#"))
        assertEquals(PkeRemote.Reply(ok = true, state = 1), PkeRemote.parseActionReply("*AT,$testPke,10,7,1,1#"))
        assertEquals(PkeRemote.Reply(ok = true, state = null), PkeRemote.parseActionReply("*AT,$testPke,10,001,5,5#"))
        assertEquals(PkeRemote.Reply(ok = false, state = null), PkeRemote.parseActionReply("*AT,$testPke,10,001,2,0#"))
        assertEquals(PkeRemote.Reply(ok = false, state = null), PkeRemote.parseActionReply("*AT,$testPke,10,001,0#"))
        // Unrelated frames ignored.
        assertNull(PkeRemote.parseActionReply("*AT,$testPke,10,008,A1B2C3D4,129#"))
        assertNull(PkeRemote.parseActionReply("*BT,$testPke,10,001,2,DEADBEEF#"))
        assertNull(PkeRemote.parseActionReply("garbage"))
    }

    @Test fun redactsTokensAndChallengesInLogRedactor() {
        val tok = "0123456789ABCDEF0123456789ABCDEF"
        val r1 = LogRedactor.redact("→ *BT,123456789012345,10,001,2,$tok#")
        assertFalse(r1.contains(tok))
        assertTrue(r1.contains(",001,2,"))

        val r2 = LogRedactor.redact("← *AT,123456789012345,10,008,A1B2C3D4,129#")
        assertFalse(r2.contains("A1B2C3D4"))
        assertTrue(r2.contains("129"))
    }

    @Test fun parsesPairingQrFormats() {
        val fakeKeys = "11111111222222223333333344444444"
        // JSON
        val j = PkeRemote.parsePairingQr("""{"pkeCode":"$testPke","McuID":"${testMcuHex.lowercase()}"}""")
        assertEquals(testPke, j?.pkeCode)
        assertEquals(testMcuHex, j?.mcuId)
        // URL / key=value
        val u = PkeRemote.parsePairingQr("https://example.invalid/bind?pkeCode=$testPke&McuID=$testMcuHex")
        assertEquals(testPke, u?.pkeCode)
        assertEquals(testMcuHex, u?.mcuId)
        // Comma-delimited (0x44 order: pke, key1..4, mcuId, imsi)
        val c = PkeRemote.parsePairingQr("$testPke,$fakeKeys,$testMcuHex,460001234567890,ABCD")
        assertEquals(testPke, c?.pkeCode)
        assertEquals(testMcuHex, c?.mcuId)
        // Semicolon-delimited (pke + mcuId only)
        val sc = PkeRemote.parsePairingQr("$testPke;$testMcuHex")
        assertEquals(testPke, sc?.pkeCode)
        assertEquals(testMcuHex, sc?.mcuId)
        // Concatenated fixed-width (0x44 order)
        val f = PkeRemote.parsePairingQr("$testPke$fakeKeys$testMcuHex" + "460001234567890")
        assertEquals(testPke, f?.pkeCode)
        assertEquals(testMcuHex, f?.mcuId)
        assertNull(PkeRemote.parsePairingQr("not a pairing qr"))
    }

    @Test fun qrShapeRevealsNoSecrets() {
        val shape = PkeRemote.qrShape("$testPke,$testMcuHex,460001234567890")
        assertFalse(shape.contains(testPke))
        assertFalse(shape.contains(testMcuHex))
        assertTrue(shape.contains("15d"))
        assertTrue(shape.contains("32h"))
    }
}
