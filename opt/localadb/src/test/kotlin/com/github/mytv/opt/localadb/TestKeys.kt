package com.github.mytv.opt.localadb

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.interfaces.RSAPublicKey
import java.security.Signature
import javax.crypto.Cipher
import org.junit.Assert.assertArrayEquals

object TestKeys {
    val pair: KeyPair by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
    val other: KeyPair by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }

    /** Proves the signature is PKCS#1 v1.5 (block type 1) over SHA-1 DigestInfo + token, as adbd checks it. */
    fun assertAdbSignature(public: PublicKey, token: ByteArray, signature: ByteArray) {
        val recovered = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
            init(Cipher.DECRYPT_MODE, public)
            doFinal(signature)
        }
        assertArrayEquals(AdbPublicKeyCodec.SHA1_DIGEST_INFO + token, recovered)
    }

    fun verifies(public: PublicKey, token: ByteArray, signature: ByteArray): Boolean = try {
        assertAdbSignature(public, token, signature)
        true
    } catch (e: Throwable) {
        false
    }
}

/** JVM stand-in for AdbKey, signing the same way through NONEwithRSA. */
class JvmSigner(private val pair: KeyPair = TestKeys.pair) : AdbSigner {
    override fun sign(token: ByteArray): ByteArray = Signature.getInstance("NONEwithRSA").run {
        initSign(pair.private)
        update(AdbPublicKeyCodec.SHA1_DIGEST_INFO)
        update(token)
        sign()
    }

    override fun adbPublicKey(): ByteArray {
        val pub = pair.public as RSAPublicKey
        return AdbPublicKeyCodec.encode(pub.modulus, pub.publicExponent.toInt())
    }
}
