package com.example.pos.auth

import android.content.Context
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/**
 * Small platform-only encrypted session store.
 *
 * The session token is a credential. It is encrypted with an Android Keystore
 * AES key; SharedPreferences contains only ciphertext and the GCM nonce.
 * Restoring a session creates a new local lookup identity so a previous process
 * cannot reuse a customer selection after restart.
 */
class SessionCredentialStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    data class SavedSession(
        val token: String,
        val userId: Int,
        val username: String,
        val role: String,
        val displayName: String,
        val companyId: String,
        val refreshToken: String? = null,
    )

    fun save(session: SavedSession) {
        val plain = listOf(
            session.token,
            session.userId.toString(),
            session.username,
            session.role,
            session.displayName,
            session.companyId,
            session.refreshToken.orEmpty(),
        ).joinToString(DELIMITER)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        prefs.edit()
            .putString(KEY_NONCE, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(KEY_PAYLOAD, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .apply()
    }

    fun load(): SavedSession? = runCatching {
        val nonce = prefs.getString(KEY_NONCE, null) ?: return null
        val payload = prefs.getString(KEY_PAYLOAD, null) ?: return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            key(),
            GCMParameterSpec(GCM_TAG_BITS, Base64.decode(nonce, Base64.DEFAULT)),
        )
        val fields = String(
            cipher.doFinal(Base64.decode(payload, Base64.DEFAULT)),
            StandardCharsets.UTF_8,
        ).split(DELIMITER)
        if (fields.size !in 6..7) return null
        SavedSession(
            token = fields[0],
            userId = fields[1].toInt(),
            username = fields[2],
            role = fields[3],
            displayName = fields[4],
            companyId = fields[5],
            refreshToken = fields.getOrNull(6)?.takeIf(String::isNotBlank),
        )
    }.getOrNull()

    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setUserAuthenticationRequired(false)
                    .build(),
            )
        }.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "hisab.session.aes"
        const val PREFERENCES = "hisab.encrypted_session"
        const val KEY_NONCE = "nonce"
        const val KEY_PAYLOAD = "payload"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val DELIMITER = "\u001f"
    }
}
