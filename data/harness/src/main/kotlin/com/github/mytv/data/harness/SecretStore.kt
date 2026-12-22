package com.github.mytv.data.harness

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecretStore(context: Context) {
    private val directory = File(context.applicationContext.noBackupFilesDir, "harness-secrets").apply { mkdirs() }

    @Synchronized
    fun save(endpointId: String, secret: String) {
        require(secret.isNotBlank()) { "SECRET_REQUIRED" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ciphertext = cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        require(iv.size <= 255) { "IV_TOO_LARGE" }
        val target = file(endpointId)
        val temporary = File(target.parentFile, "${target.name}.tmp")
        temporary.outputStream().buffered().use { output ->
            output.write(iv.size)
            output.write(iv)
            output.write(ciphertext)
        }
        if (!temporary.renameTo(target)) {
            temporary.delete()
            throw IllegalStateException("SECRET_SAVE_FAILED")
        }
    }

    @Synchronized
    fun read(endpointId: String): String? {
        val bytes = file(endpointId).takeIf { it.isFile }?.readBytes() ?: return null
        require(bytes.size > 14) { "SECRET_CORRUPT" }
        val ivLength = bytes[0].toInt() and 0xFF
        require(ivLength >= 12 && bytes.size > 1 + ivLength) { "SECRET_CORRUPT" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 1, ivLength))
        val plaintext = cipher.doFinal(bytes, 1 + ivLength, bytes.size - 1 - ivLength)
        return String(plaintext, Charsets.UTF_8).also { plaintext.fill(0) }
    }

    @Synchronized
    fun delete(endpointId: String) {
        file(endpointId).delete()
    }

    fun exists(endpointId: String): Boolean = file(endpointId).isFile

    private fun file(endpointId: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(endpointId.toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { "%02x".format(it) }
        return File(directory, "$name.aes")
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    fun redact(text: String, secrets: Collection<String>): String = secrets.fold(text) { result, secret ->
        if (secret.length >= 4) result.replace(secret, "[redacted]") else result
    }

    companion object {
        private const val ALIAS = "myharness.secret.v1"
    }
}
