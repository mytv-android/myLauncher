package com.github.mytv.opt.localadb

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey

/** RSA-2048 key in AndroidKeyStore; the private key never leaves the keystore. */
class AdbKey(private val alias: String = "localadb") : AdbSigner {

    fun exists(): Boolean = store().containsAlias(alias)

    fun ensure() {
        if (exists()) return
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, PROVIDER).run {
            initialize(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setKeySize(2048)
                    .setDigests(KeyProperties.DIGEST_NONE)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .build(),
            )
            generateKeyPair()
        }
    }

    fun fingerprint(): String = AdbPublicKeyCodec.fingerprint(struct())

    fun destroy() {
        store().deleteEntry(alias)
    }

    override fun sign(token: ByteArray): ByteArray = Signature.getInstance("NONEwithRSA").run {
        initSign(store().getKey(alias, null) as PrivateKey)
        update(AdbPublicKeyCodec.SHA1_DIGEST_INFO)
        update(token)
        sign()
    }

    override fun adbPublicKey(): ByteArray {
        val key = publicKey()
        return AdbPublicKeyCodec.encode(key.modulus, exponent(key))
    }

    private fun struct(): ByteArray {
        val key = publicKey()
        return AdbPublicKeyCodec.struct(key.modulus, exponent(key))
    }

    private fun publicKey(): RSAPublicKey =
        checkNotNull(store().getCertificate(alias)) { "no key $alias" }.publicKey as RSAPublicKey

    private fun exponent(key: RSAPublicKey): Int {
        check(key.publicExponent.bitLength() < 32) { "exponent" }
        return key.publicExponent.toInt()
    }

    private fun store(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
    }
}
