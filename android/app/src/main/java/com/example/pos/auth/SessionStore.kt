package com.example.pos.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keystore-backed persistence for a revocable named session.
 *
 * The bearer is encrypted at rest with an app-local AES-GCM key. Passwords are
 * never stored, and logout removes the ciphertext. This is only a session
 * resume mechanism; the server expiry/revocation remains authoritative.
 */
object SessionStore {
    private const val KEY_ALIAS = "hisab.named-session"
    private const val PREFS = "named-session"
    private const val VALUE = "encrypted"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    fun save(context: Context, session: SessionAuthPolicy.Session) {
        runCatching {
            val plaintext = JSONObject().apply {
                put("token", session.token)
                put("user", JSONObject().apply {
                    put("id", session.userId)
                    put("username", session.username)
                    put("role", session.role)
                    put("display_name", session.displayName)
                })
                put("lookup_id", session.lookupId)
                put("entities", JSONArray().apply {
                    session.entities.forEach { entity ->
                        put(JSONObject().apply {
                            put("id", entity.id)
                            put("company_id", entity.companyId)
                            put("legal_name", entity.legalName)
                            put("role_name", entity.roleName)
                            put("role_key", entity.roleKey)
                        })
                    }
                })
                session.selectedEntity?.let { entity ->
                    put("selected_entity", JSONObject().apply {
                        put("id", entity.id)
                        put("company_id", entity.companyId)
                        put("legal_name", entity.legalName)
                        put("role_name", entity.roleName)
                        put("role_key", entity.roleKey)
                    })
                }
            }.toString().toByteArray(StandardCharsets.UTF_8)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val encrypted = cipher.iv + cipher.doFinal(plaintext)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(VALUE, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .apply()
        }
    }

    fun load(context: Context): SessionAuthPolicy.Session? = runCatching {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(VALUE, null) ?: return null
        val encrypted = Base64.decode(encoded, Base64.NO_WRAP)
        if (encrypted.size <= IV_BYTES) return null
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(
            Cipher.DECRYPT_MODE,
            key(),
            GCMParameterSpec(128, encrypted.copyOfRange(0, IV_BYTES)),
        )
        val root = JSONObject(
            String(
                cipher.doFinal(encrypted.copyOfRange(IV_BYTES, encrypted.size)),
                StandardCharsets.UTF_8,
            ),
        )
        val session = SessionAuthPolicy.withLookupId(
            SessionAuthPolicy.parseLogin(root.toString()) ?: return null,
            root.optString("lookup_id", null),
        )
        val selected = root.optJSONObject("selected_entity") ?: return session
        val selection = SessionAuthPolicy.parseSelectionContext(
            JSONObject().put("entity", selected).toString(),
        ) ?: return session
        session.withSelectedEntity(selection)
    }.getOrNull()

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(VALUE)
            .apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build(),
                )
            }
            .generateKey()
    }
}
