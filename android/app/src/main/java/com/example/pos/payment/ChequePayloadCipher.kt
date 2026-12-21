package com.example.pos.payment

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Protects cheque instrument metadata at rest in offline source documents.
 * The key is device-local and never exported; loss of the key fails closed
 * and leaves the sale visible as a permanent sync rejection for recovery.
 */
interface ChequePayloadProtector {
    fun encrypt(plaintext: String): String
    fun decrypt(payload: String): String
}

object ChequePayloadCipher : ChequePayloadProtector {
    private const val KEY_ALIAS = "hisab.cheque.payload.v1"
    private const val PREFIX = "enc:v1:"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    override fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.encodeToString(iv + ciphertext, Base64.NO_WRAP)
    }

    override fun decrypt(payload: String): String = try {
        require(payload.startsWith(PREFIX)) { "Cheque payload is not encrypted" }
        val packed = Base64.decode(payload.removePrefix(PREFIX), Base64.NO_WRAP)
        require(packed.size > 12 + 16) { "Cheque payload is malformed" }
        val iv = packed.copyOfRange(0, 12)
        val ciphertext = packed.copyOfRange(12, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
    } catch (error: Exception) {
        throw PayloadException(error)
    }

    class PayloadException(cause: Throwable) : Exception("Encrypted cheque details cannot be read", cause)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }
}
