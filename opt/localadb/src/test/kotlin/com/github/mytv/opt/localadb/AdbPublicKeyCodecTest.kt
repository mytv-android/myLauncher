package com.github.mytv.opt.localadb

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.interfaces.RSAPublicKey
import kotlin.io.encoding.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbPublicKeyCodecTest {
    private val pub = TestKeys.pair.public as RSAPublicKey
    private val n = pub.modulus
    private val struct = AdbPublicKeyCodec.struct(n, pub.publicExponent.toInt())
    private val words = ByteBuffer.wrap(struct).order(ByteOrder.LITTLE_ENDIAN)
    private val mask = 0xFFFFFFFFL

    private fun word(i: Int): Long = words.getInt(i * 4).toLong() and mask

    private fun number(fromWord: Int): BigInteger {
        var v = BigInteger.ZERO
        for (i in 63 downTo 0) v = v.shiftLeft(32).add(BigInteger.valueOf(word(fromWord + i)))
        return v
    }

    @Test
    fun structLayout() {
        assertEquals(524, struct.size)
        assertEquals(64L, word(0))
        assertEquals(mask, (word(1) * (n.toLong() and mask)) and mask)
        assertEquals(n, number(2))
        assertEquals(BigInteger.ONE.shiftLeft(4096).mod(n), number(66))
        assertEquals(65537L, word(130))
    }

    @Test
    fun encodeIsBase64StructWithCommentAndNul() {
        val text = String(AdbPublicKeyCodec.encode(n, 65537), Charsets.UTF_8)
        assertTrue(text.endsWith(" mylauncher@tv\u0000"))
        val b64 = text.substringBefore(' ')
        assertArrayEquals(struct, Base64.Default.decode(b64))
    }

    /** Golden vector from the Python reference (selfadb_probe.py android_pubkey) that a real adbd accepted. */
    @Test
    fun matchesReferenceImplementation() {
        val golden = BigInteger("ab".repeat(256), 16)
        val s = AdbPublicKeyCodec.struct(golden, 65537)
        assertEquals("1B:FC:3B:23:FC:19:04:51:31:B1:1B:97:57:90:1C:5C", AdbPublicKeyCodec.fingerprint(s))
        assertTrue(String(AdbPublicKeyCodec.encode(golden, 65537)).startsWith("QAAAAP0I7iOrq6urq6ur"))
    }

    @Test
    fun fingerprintIsColonSeparatedUppercaseMd5() {
        val fp = AdbPublicKeyCodec.fingerprint(struct)
        assertTrue(fp, Regex("^([0-9A-F]{2}:){15}[0-9A-F]{2}$").matches(fp))
        val md5 = java.security.MessageDigest.getInstance("MD5").digest(struct)
        assertEquals(md5.joinToString(":") { "%02X".format(it) }, fp)
    }
}
