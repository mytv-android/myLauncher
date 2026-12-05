package com.github.mytv.opt.localadb

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.io.encoding.Base64

/** The key material an ADB host presents to adbd. */
interface AdbSigner {
    /** RSA PKCS#1 v1.5 over SHA-1 DigestInfo prefix + the 20-byte token, which is what adbd verifies. */
    fun sign(token: ByteArray): ByteArray

    /** Base64(mincrypt RSAPublicKey) + comment + NUL, sent with AUTH(RSAPUBLICKEY). */
    fun adbPublicKey(): ByteArray
}

/** Encodes an RSA-2048 public key the way adbd and the "Allow USB debugging?" dialog expect it. */
object AdbPublicKeyCodec {
    const val DEFAULT_COMMENT = " mylauncher@tv"
    const val WORDS = 64
    const val STRUCT_SIZE = 4 + 4 + WORDS * 4 + WORDS * 4 + 4

    /** ASN.1 DigestInfo header for SHA-1; adbd checks PKCS#1 v1.5 over this prefix + token. */
    val SHA1_DIGEST_INFO: ByteArray = byteArrayOf(
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
    )

    private val TWO_32: BigInteger = BigInteger.ONE.shiftLeft(32)

    /** len, n0inv, n[64], rr[64], exponent; all little-endian 32-bit words. */
    fun struct(modulus: BigInteger, exponent: Int): ByteArray {
        require(modulus.signum() > 0 && modulus.bitLength() <= WORDS * 32 && modulus.testBit(0)) { "RSA-2048 modulus" }
        val n0 = modulus.mod(TWO_32)
        val n0inv = TWO_32.subtract(n0.modInverse(TWO_32)).mod(TWO_32).toInt()
        val rr = BigInteger.ONE.shiftLeft(WORDS * 64).mod(modulus)
        return ByteBuffer.allocate(STRUCT_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(WORDS)
            .putInt(n0inv)
            .put(littleEndian(modulus))
            .put(littleEndian(rr))
            .putInt(exponent)
            .array()
    }

    /** Full AUTH(RSAPUBLICKEY) payload including the trailing NUL. */
    fun encode(modulus: BigInteger, exponent: Int, comment: String = DEFAULT_COMMENT): ByteArray =
        (Base64.Default.encode(struct(modulus, exponent)) + comment + "\u0000").toByteArray(Charsets.UTF_8)

    /** MD5 of the decoded struct, uppercase hex with colons, as the system dialog shows it. */
    fun fingerprint(struct: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(struct)
            .joinToString(":") { HEX[(it.toInt() shr 4) and 0xf].toString() + HEX[it.toInt() and 0xf] }

    private const val HEX = "0123456789ABCDEF"

    private fun littleEndian(value: BigInteger): ByteArray {
        val be = value.toByteArray()
        val out = ByteArray(WORDS * 4)
        for (i in out.indices) {
            val j = be.size - 1 - i
            if (j < 0) break
            out[i] = be[j]
        }
        return out
    }
}
